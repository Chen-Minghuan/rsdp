package com.rsdp.service.entry;

import com.rsdp.service.dictionary.DictResolverService;
import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.product.ProductQueryService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.ProductUpdateRequest;
import com.rsdp.exception.BusinessException;
import com.rsdp.service.vector.ProductVectorProfile;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.*;

/** 详情、清单、产品库和异步采纳复用同一份服务端判定。任务状态与可采纳建议独立，后续失败不遮蔽同版封面的有效建议。 */
@Component
@RequiredArgsConstructor
public class ProductAiReview {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final DictResolverService dicts;
    private final DictService dictionaries;
    private final SmartAdoption smart;
    private final EntryTagChoices choices;
    private final ProductQueryService products;
    @org.springframework.beans.factory.annotation.Value("${rsdp.ai.mock.enabled:false}")
    private boolean mock;
    static final List<String> AXES=List.of("A","B","C","D","E","F");

    // 仅取这个封面版本上实际请求过相应步骤的最后一次任务，避免一次补跑掩盖另一步的失败。
    private static String latestStep(String flag,String alias) {
        boolean vector=flag.equals("vectorize");
        return """
            LEFT JOIN LATERAL (
              SELECT a.task_id,a.task_type,coalesce(a.result_data->>'%sError',a.error_message) AS error_message,
                CASE WHEN a.task_type='product_entry' THEN a.status='failed' OR (%s AND a.status='partial_success')
                     ELSE a.status IN ('failed','partial_success') AND a.result_data->>'%sReady' IS DISTINCT FROM 'true'
                END AS failed
              FROM async_task a WHERE a.task_type IN ('entry_media','product_entry')
                AND a.input_data->>'rspuId'=p.rspu_id AND a.input_data->>'imageId'=i.image_id
                AND ((a.task_type='entry_media' AND a.input_data->>'revision'=i.content_revision::text
                      AND a.input_data->>'%s'='true')
                  OR (a.task_type='product_entry' AND (a.result_data->>'imageRevision'=i.content_revision::text
                      OR (a.result_data->>'imageRevision' IS NULL AND i.content_revision=1))))
              ORDER BY a.created_at DESC,a.task_id DESC LIMIT 1
            ) %s ON true
            """.formatted(vector?"vector":"vision",vector,vector?"vector":"vision",flag,alias);
    }

    // 旧模拟任务用配置中的真实模型名，必须同时核对识别原文内的固定模拟标记。
    private static final String REAL_RECOGNITION = """
        coalesce(ar.output_data#>>'{ocr,otherInfo,notes}',ar.parsed_ocr#>>'{otherInfo,notes}','') <> 'AI Mock 数据'
        AND coalesce(ar.output_data->>'mock','false') <> 'true'
        AND lower(coalesce(ar.model_name,'')) <> 'mock'
        """;

    static final String PRIMARY_IMAGE = """
        LEFT JOIN LATERAL (
          SELECT * FROM image_assets img WHERE img.rspu_id=p.rspu_id AND img.is_primary AND img.deleted_at IS NULL
          ORDER BY img.image_id LIMIT 1
        ) i ON true
        """;

    // 统计和采纳共用来源校验。二级类型的适用性仅限制当前建议，不抹去纠正前的评测。
    static final String VISION_ON_COVER = """
          a.task_type IN ('entry_media','product_entry') AND a.status IN ('done','partial_success')
            AND a.input_data->>'rspuId'=p.rspu_id AND a.input_data->>'imageId'=i.image_id
            AND ((a.task_type='entry_media' AND a.input_data->>'revision'=i.content_revision::text
                    AND a.input_data->>'recognize' IS DISTINCT FROM 'false'
                    AND a.result_data->>'visionReady'='true')
              OR (a.task_type='product_entry' AND i.ai_processed IS TRUE
                    AND jsonb_typeof(a.result_data->'sixDimSuggestions')='object'
                    AND EXISTS (SELECT FROM ai_recognition r WHERE r.task_id=a.task_id AND r.status='success'
                                AND r.image_id=i.image_id AND r.rspu_id=p.rspu_id)))
            AND coalesce(a.result_data->>'mock','false') <> 'true'
            AND lower(coalesce(a.result_data->>'model','')) <> 'mock'
            AND coalesce(a.result_data#>>'{ocr,otherInfo,notes}','') <> 'AI Mock 数据'
            AND NOT EXISTS (SELECT FROM ai_recognition ar WHERE ar.task_id=a.task_id AND NOT (%s))
            AND a.result_data->>'categoryCode'=p.category_code
            AND a.result_data->>'imageRevision'=i.content_revision::text
        """.formatted(REAL_RECOGNITION);

    static final String COVER = PRIMARY_IMAGE + """
        LEFT JOIN LATERAL (
          SELECT * FROM async_task a WHERE a.task_type IN ('entry_media','product_entry')
            AND a.input_data->>'rspuId'=p.rspu_id
          ORDER BY a.created_at DESC,a.task_id DESC LIMIT 1
        ) t ON true
        LEFT JOIN LATERAL (
          SELECT a.task_id,a.input_data,a.result_data,a.completed_at,a.task_type
          FROM async_task a WHERE %s
            AND (a.task_type<>'product_entry' OR a.result_data->>'productTypeCode' IS NOT DISTINCT FROM p.product_type_code)
            AND (a.result_data->>'knownType' IS NULL OR a.result_data->>'knownType'=p.product_type_code)
            AND (nullif(p.product_type_code,'') IS NULL OR coalesce(a.result_data->>'knownType',
                a.result_data->>'suggestedType',a.result_data->>'productTypeCode')=p.product_type_code)
          ORDER BY a.created_at DESC,a.task_id DESC LIMIT 1
        ) advice ON true
        """.formatted(VISION_ON_COVER)
        + latestStep("recognize","vision_step") + latestStep("vectorize","vector_step");
    static boolean usableColor(String color) {
        return color!=null && !color.isBlank() && color.length()<=64
            && !color.strip().matches("(?i)/|-|未知|无|不确定|无法判断|待识别|null|unknown|N/A");
    }

    static final String READY = "advice.task_id IS NOT NULL";
    static final String AUTO_WAIT = "正在核对自动采纳条件";
    static final int AUTO_SECONDS = 120;
    static final String RUNNING = """
        EXISTS (SELECT FROM async_task a WHERE a.task_type IN ('entry_media','product_entry')
            AND a.input_data->>'rspuId'=p.rspu_id AND a.status IN ('pending','processing'))
        """;
    private static final String MISSING_AXIS = """
        SELECT FROM unnest(ARRAY['A','B','C','D','E','F']) dim
        WHERE coalesce(p.six_dim_tags->dim,'null'::jsonb) IN ('null'::jsonb,'[]'::jsonb,'""'::jsonb)
        """;
    static final String SAVED = "NOT EXISTS (" + MISSING_AXIS + ")";
    static final String EDITABLE = """
        coalesce(p.manual_override_fields->'/sixDimTags'->>'active','false') <> 'true'
        AND EXISTS (%s AND coalesce(p.manual_override_fields->('/sixDimTags/' || dim)->>'active','false') <> 'true')
        """.formatted(MISSING_AXIS);
    static final String FAILED = "(coalesce(vision_step.failed,false) OR coalesce(vector_step.failed,false))";
    static final String LEGACY = """
        (i.ai_processed IS TRUE AND EXISTS (SELECT FROM ai_recognition ar JOIN async_task prior ON prior.task_id=ar.task_id
           WHERE ar.rspu_id=p.rspu_id AND ar.image_id=i.image_id AND ar.status='success'
           AND prior.task_type='product_entry' AND (%s)
           AND coalesce(prior.result_data->>'mock','false') <> 'true'
           AND lower(coalesce(prior.result_data->>'model','')) <> 'mock'
           AND coalesce(prior.result_data#>>'{ocr,otherInfo,notes}','') <> 'AI Mock 数据'
           AND (prior.result_data->>'categoryCode' IS NULL OR prior.result_data->>'categoryCode'=p.category_code)
           AND ((prior.result_data->>'imageRevision' IS NULL AND i.content_revision=1)
             OR prior.result_data->>'imageRevision'=i.content_revision::text)))
        """.formatted(REAL_RECOGNITION);

    /** 生成商品列表的识别状态筛选条件。 */
    public static String filter(String value) {
        String clause=switch (value) {
            case "missing" -> "NOT ("+SAVED+")";
            case "running" -> RUNNING;
            case "failed" -> FAILED+" AND NOT "+RUNNING;
            case "pending" -> READY+" AND NOT "+RUNNING+" AND "+EDITABLE;
            case "noImage" -> "i.image_id IS NULL";
            case "unrecognized" -> "i.image_id IS NOT NULL AND NOT "+RUNNING+" AND advice.task_id IS NULL AND NOT "+LEGACY;
            default -> throw new BusinessException("不支持的识别状态");
        };
        return "EXISTS (SELECT FROM rspu_master p "+COVER+" WHERE p.rspu_id=rspu_master.rspu_id AND "+clause+")";
    }

    private enum View { SUMMARY, DETAIL, AUTOMATIC }

    List<Map<String,Object>> batch(String batch) {
        return query(View.SUMMARY,"""
            p.rspu_id IN (SELECT target_id FROM product_entry_draft WHERE task_id=? AND state='done')
            AND d.task_id=? AND (t.task_type='entry_media' OR advice.task_id IS NOT NULL)
            """,batch,batch);
    }

    Map<String,Object> one(String target) {
        return query(View.SUMMARY,"p.rspu_id=?",target).stream().findFirst().orElseThrow(()->new BusinessException("商品已变更"));
    }

    Map<String,Object> forAutomatic(String target) {
        return query(View.AUTOMATIC,"p.rspu_id=?",target).stream().findFirst().orElseThrow(()->new BusinessException("商品已变更"));
    }

    List<Map<String,Object>> catalog(List<String> targets) {
        if (targets.isEmpty()) return List.of();
        return query(targets.size()==1 ? View.DETAIL : View.SUMMARY,
            "p.rspu_id IN ("+String.join(",",Collections.nCopies(targets.size(),"?"))+")",targets.toArray());
    }

    private List<Map<String,Object>> query(View view,String where,Object... values) {
        var params=new ArrayList<Object>();
        params.add(ProductVectorProfile.CURRENT);
        Collections.addAll(params,values);
        var rows=db.queryForList("""
            SELECT d.draft_id AS draft,d.task_id AS batch,p.rspu_id AS "rspuId",p.product_name AS name,
              p.rspu_code AS code,p.category_code AS category,advice.result_data::text AS prediction,
              advice.task_id AS "suggestionTaskId",advice.task_type AS advice_type,
              coalesce(advice.result_data->>'visionTaskId',advice.input_data->>'previousTask',advice.task_id) AS "visionTaskId",
              (SELECT jsonb_object_agg(f.field_name,f.verdict)::text FROM ai_field_review f
                 WHERE f.task_id=coalesce(advice.result_data->>'visionTaskId',advice.input_data->>'previousTask',advice.task_id)
                   AND f.rspu_id=p.rspu_id) AS verdict_data,
              p.six_dim_tags::text AS originals,
              (coalesce(p.material_tags,'[]'::jsonb)='[]'::jsonb) AS empty_material,
              (advice.completed_at > clock_timestamp() - make_interval(secs => %d)) AS within_window,
              (%s) AS running,(%s) AS saved,(%s) AS failed,(%s) AS legacy,
              (nullif(trim(p.product_type_code),'') IS NULL) AS empty_type,
              (p.product_type_code=coalesce(advice.result_data->>'knownType',advice.result_data->>'suggestedType',advice.result_data->>'productTypeCode')) AS same_type,
              vision_step.task_id AS last_vision,vision_step.failed AS vision_failed,vector_step.failed AS vector_failed,
              vector_step.task_type='product_entry' AS legacy_vector,
              CASE WHEN vision_step.task_type='entry_media' THEN vision_step.error_message END AS vision_error,
              CASE WHEN vector_step.task_type='entry_media' THEN vector_step.error_message END AS vector_error,
              (nullif(trim(p.color_primary_name),'') IS NULL AND p.color_primary_hsv IS NULL) AS empty_color,
              (coalesce(p.fabric_tags,'[]'::jsonb)='[]'::jsonb) AS empty_fabric,
              (coalesce(p.scene_tags,'[]'::jsonb)='[]'::jsonb AND NOT EXISTS
                (SELECT FROM rspu_scene sc WHERE sc.rspu_id=p.rspu_id)) AS empty_scene,
              (coalesce(trim(p.positioning_label),'') IN ('','待识别','TBD')
                AND NOT EXISTS (SELECT FROM rspu_style s WHERE s.rspu_id=p.rspu_id)) AS missing_style,
              p.manual_override_fields::text AS overrides,
              ar.model_name AS stored_model,ar.confidence AS stored_confidence,
              t.task_id AS "taskId",i.image_id AS "imageId",i.content_revision::bigint AS revision,t.status,t.progress,t.task_type AS "taskType",
              CASE WHEN t.task_id IS NULL THEN NULL
                WHEN coalesce(t.input_data->>'reviewMode',advice.input_data->>'reviewMode')='smart'
                THEN 'smart' ELSE 'manual' END AS mode,
              EXISTS (SELECT FROM product_image_embedding v WHERE v.image_id=i.image_id
                AND v.source_revision=i.content_revision AND v.profile_id=?) AS "vectorReady",
              (%s) AS "visionReady",t.input_data->>'recognize'='true' AS recognize,
              t.input_data->>'vectorize'='true' AS vectorize
            FROM rspu_master p
            %s
            LEFT JOIN LATERAL (
              SELECT prior.model_name,prior.confidence FROM ai_recognition prior
              WHERE prior.rspu_id=p.rspu_id AND prior.image_id=i.image_id AND prior.status='success'
                AND prior.task_id IN (advice.task_id,advice.input_data->>'previousTask',advice.result_data->>'visionTaskId')
              ORDER BY prior.created_at DESC LIMIT 1
            ) ar ON true
            LEFT JOIN LATERAL (
              SELECT candidate.draft_id,candidate.task_id,count(*) OVER () AS matches FROM product_entry_draft candidate
              JOIN product_entry_task source ON source.task_id=candidate.task_id
              WHERE candidate.target_id=p.rspu_id AND candidate.state='done'
                AND (candidate.draft_id::text=t.input_data->>'entryDraft'
                  OR (t.input_data->>'entryDraft' IS NULL AND source.source_kind='excel'
                      AND coalesce(candidate.note,'') NOT LIKE '已复用本厂单品%%'
                      AND EXISTS (SELECT FROM rspu_factory_mapping fm WHERE fm.rspu_id=p.rspu_id
                        AND fm.factory_code=source.factory_code AND fm.status='active')))
              LIMIT 1
            ) d ON d.matches=1
            WHERE p.deleted_at IS NULL AND %s ORDER BY p.rspu_id
            """.formatted(AUTO_SECONDS,RUNNING,SAVED,FAILED,LEGACY,READY,COVER,where),params.toArray());
        var activeCodes=new HashMap<String,Set<String>>();
        for (var row:rows) {
            var verdictData=(String)row.remove("verdict_data");
            boolean current=Boolean.TRUE.equals(row.get("visionReady"));
            boolean oldAdvice="product_entry".equals(row.remove("advice_type"));
            var originals=com.rsdp.util.SixDimTags.read((String)row.remove("originals"));
            row.put("current",current);
            boolean sameType=Boolean.TRUE.equals(row.remove("same_type"));
            boolean emptyType=Boolean.TRUE.equals(row.remove("empty_type"));
            // 标记过的字段即使已人工清空，也不能重新预选。
            var protectedFields=com.rsdp.util.ManualOverrideFields.activePointers((String)row.remove("overrides"));
            var pendingAxes=AXES.stream().filter(axis -> originals.getOrDefault(axis,List.of()).isEmpty()
                && !protectedFields.contains("/sixDimTags/"+axis) && !protectedFields.contains("/sixDimTags")).toList();
            row.put("pendingDimensions",pendingAxes);
            row.put("fillType",emptyType);
            boolean fillStyle=Boolean.TRUE.equals(row.remove("missing_style")) && !protectedFields.contains("/positioningLabel");
            row.put("fillStyle",fillStyle);
            boolean withinWindow=Boolean.TRUE.equals(row.remove("within_window"));
            var lastVision=row.remove("last_vision");
            boolean historical=current && (oldAdvice || !Objects.equals(row.get("visionTaskId"),lastVision));
            row.put("historical",historical);
            boolean visionFailed=Boolean.TRUE.equals(row.remove("vision_failed"));
            boolean vectorFailed=Boolean.TRUE.equals(row.remove("vector_failed"));
            boolean legacyVector=Boolean.TRUE.equals(row.remove("legacy_vector"));
            String visionError=(String)row.remove("vision_error");
            String vectorError=(String)row.remove("vector_error");
            var errors=new LinkedHashSet<String>();
            if (visionFailed) errors.add(visionError==null?"视觉识别失败":visionError);
            if (vectorFailed) errors.add(vectorError==null?"向量步骤失败":vectorError);
            if (!errors.isEmpty()) row.put("errorMessage",String.join("，",errors));
            boolean retryVision=visionFailed && !current && !Boolean.TRUE.equals(row.get("legacy"));
            // 向量已由并发任务补齐时仅核验，不再请求模型。旧任务仍只补缺失向量。
            boolean retryVector=vectorFailed && (!Boolean.TRUE.equals(row.get("vectorReady")) || !legacyVector);
            boolean failed=Boolean.TRUE.equals(row.get("failed")) && !Boolean.TRUE.equals(row.get("running"));
            row.put("retryVision",failed && retryVision);
            row.put("retryVector",failed && retryVector);
            row.put("retryable",failed && (retryVision || retryVector));
            String data=(String)row.remove("prediction");
            if (!current) {
                if (Boolean.TRUE.equals(row.get("legacy"))) row.put("alreadyRecognized",true);
                continue;
            }
            if (mock) {
                row.put("reviewBlocked",true);
                row.put("reviewReason","模拟模式下不能采纳或抽检");
                continue;
            }
            try {
                var verdicts=verdictData==null?json.createObjectNode():json.readTree(verdictData);
                row.put("verdicts",verdicts);
                var result=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(data);
                boolean smartTask="smart".equals(row.get("mode")) && !historical && !Boolean.TRUE.equals(row.get("running"));
                boolean automatic=view==View.AUTOMATIC && smartTask;
                if (automatic && !pendingAxes.isEmpty()) {
                    row.put("autoPatch",choices.prepare(row,result,originals,true));
                } else if (view==View.DETAIL && !historical && !result.has("alternatives") && !result.path("ambiguousDimensions").isEmpty()) {
                    choices.prepare(row,result,originals,false);
                }
                if (!historical && result.path("alternatives").isObject()) row.put("alternatives",result.get("alternatives"));
                if (oldAdvice) {
                    result.put("suggestedStyle",dicts.resolveCodeByName("style",result.path("style").asText("")));
                    result.put("color",result.path("colorPrimaryName").asText(""));
                    for (String key:List.of("material","fabric","scene")) {
                        var names=new ArrayList<String>();
                        result.path(key+"Tags").forEach(item->{ if (item.isTextual()) names.add(item.asText()); });
                        result.set(key,json.valueToTree(dicts.resolveCodesByNames(key,names)));
                    }
                }
                var suggestions=ProductAiFields.suggestions(result);
                row.put("fieldSuggestions",suggestions);
                for (String info:List.of("fieldSaves","fieldEdits"))
                    if (result.path(info).isObject()) {
                        var history=(com.fasterxml.jackson.databind.node.ObjectNode)result.path(info);
                        history.forEach(record->{ if (record.isObject()) ((com.fasterxml.jackson.databind.node.ObjectNode)record).remove("actor"); });
                        row.put(info,history);
                    }
                var rejected=suggestions.keySet().stream().filter(key->verdicts.has(key)
                    && !"correct".equals(verdicts.path(key).asText())).toList();
                row.put("adopted",result.hasNonNull("adoptedFields") || result.path("automatic").asBoolean());
                var tags=new LinkedHashMap<>(suggestions);
                tags.keySet().retainAll(AXES);
                if (result.has("ambiguousDimensions")) row.put("ambiguousDimensions",result.get("ambiguousDimensions"));
                // 后续 Excel 更新可能没有 fieldEdits，只有仍与采纳记录一致的值才标为自动保存。
                row.put("automaticDimensions",AXES.stream().filter(axis -> {
                    var saved=result.path("fieldSaves").path(axis);
                    var actual=originals.getOrDefault(axis,List.of());
                    return "automatic".equals(saved.path("mode").asText()) && !result.path("fieldEdits").has(axis)
                        && !actual.isEmpty() && saved.path("value").equals(json.valueToTree(actual));
                }).toList());
                row.put("tags",tags);
                var levels=result.path("sixDimCertainty");
                row.put("unknownDimensions",AXES.stream().filter(key -> !tags.containsKey(key)).toList());
                row.put("inferredDimensions",AXES.stream().filter(key -> "inferred".equals(levels.path(key).asText())).toList());
                row.put("automatic",result.path("automatic").asBoolean());
                String note=result.path("autoNote").asText("");
                boolean waiting=AUTO_WAIT.equals(note);
                boolean latest=Objects.equals(row.get("suggestionTaskId"),row.get("taskId"));
                boolean pending=waiting && withinWindow && latest && !historical && "smart".equals(row.get("mode"));
                row.put("autoPending",pending);
                row.put("autoNote",waiting && !pending ? "自动保存已超时" : note);
                row.put("confidence",result.path("confidence").asText(""));
                row.put("model",result.path("model").asText(""));
                if (!result.hasNonNull("model")) {
                    row.put("model",row.get("stored_model"));
                    row.put("confidence",row.get("stored_confidence"));
                }
                if (Boolean.TRUE.equals(row.get("empty_color")) && !protectedFields.contains("/colorPrimaryName")
                    && !protectedFields.contains("/colorPrimaryHsv") && usableColor(result.path("color").asText("")))
                    row.put("color",result.path("color").asText().strip());
                for (String key:List.of("material","fabric","scene")) {
                    if (!Boolean.TRUE.equals(row.get("empty_"+key)) || protectedFields.contains("/"+key+"Tags")
                            || !suggestions.containsKey(key)) continue;
                    // 旧批次可能包含已停用的编码，不能让它们阻断同款其余有效字段的保存。
                    var valid=activeCodes.computeIfAbsent(key,k -> dictionaries.listByType(k).stream()
                        .map(item -> item.getDictCode()).collect(java.util.stream.Collectors.toSet()));
                    var codes=suggestions.get(key).stream().filter(valid::contains).distinct().toList();
                    if (!codes.isEmpty()) row.put(key,codes);
                }
                row.put("style",result.path("style").asText(""));
                row.put("styleCode",result.path("suggestedStyle").asText(""));
                row.put("typeCode",result.path("suggestedType").asText(""));
                row.put("typeName",result.path("suggestedTypeName").asText(""));
                var conflicts=ProductAiFields.conflicts(result);
                var missing=new ArrayList<String>();
                boolean protectedType=emptyType && protectedFields.contains("/productTypeCode");
                if (!Boolean.TRUE.equals(row.get("running")) && (sameType || emptyType)) {
                    if (emptyType && !protectedType) missing.add("type");
                    if (fillStyle) missing.add("style");
                    if (!protectedType && (!emptyType || !rejected.contains("type"))) missing.addAll(pendingAxes);
                    for (String key:List.of("color","material","fabric","scene")) if (row.containsKey(key)) missing.add(key);
                }
                missing.retainAll(suggestions.keySet());
                missing.removeAll(conflicts);
                missing.removeAll(rejected);
                if (SeatEvidence.needsReview(result,tags.get("C")) && (!automatic || "ARMCHAIR".equals(row.get("typeCode")))) {
                    missing.remove("C");
                    if ("ARMCHAIR".equals(row.get("typeCode"))) missing.remove("type");
                }
                row.put("missingFields",pending ? List.of() : missing);
                if (automatic) {
                    boolean needsType=emptyType && suggestions.containsKey("type");
                    row.put("autoFields",smart.select(result,missing,needsType));
                }
                boolean canCompleteAxes=!protectedType
                    && (!emptyType || (!rejected.contains("type") && (!suggestions.containsKey("type") || smart.enabled(result,"type"))))
                    && pendingAxes.stream().anyMatch(key -> !rejected.contains(key) && smart.enabled(result,key)
                        && (suggestions.containsKey(key) || !result.has("alternatives")));
                row.put("canComplete",smartTask && !pending && (canCompleteAxes || !smart.independent(result,missing).isEmpty()));
                if (pending) {
                    row.put("reviewReason",AUTO_WAIT);
                } else if (Boolean.TRUE.equals(row.get("running"))) row.put("reviewReason","新任务处理中");
                else if (Boolean.TRUE.equals(row.get("saved"))) row.put("reviewReason","已有标注");
                else if (pendingAxes.isEmpty()) row.put("reviewReason","已人工修订");
                else if (protectedType) row.put("reviewReason","二级类型已人工清空，请核对剩余维度");
                else if (!rejected.isEmpty()) row.put("reviewReason","抽检判错 "+String.join("、",rejected));
                else if (!emptyType && !sameType) row.put("reviewReason","二级类型已变化");
                else if (!conflicts.isEmpty()) row.put("reviewReason","标签存在冲突");
                else if (pendingAxes.size()!=AXES.size()) row.put("reviewReason","六维部分已填，请人工补齐");
                else if (!missing.containsAll(AXES) || (fillStyle && !missing.contains("style")) || (emptyType && !missing.contains("type")))
                    row.put("reviewReason",missing.isEmpty()?"缺少有效建议":"有部分建议待复核");
                else row.put("canAdopt",true);
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                row.put("reviewReason","建议数据异常");
            }
        }
        for (var row:rows) {
            for (String internal:List.of("empty_material","stored_model","stored_confidence","empty_color","empty_fabric","empty_scene"))
                row.remove(internal);
        }
        return rows;
    }

    void fill(Map<String,Object> row,List<String> fields) {
        if (mock || fields==null || fields.isEmpty() || !(row.get("missingFields") instanceof List<?> allowed)
                || !allowed.containsAll(fields) || new HashSet<>(fields).size()!=fields.size())
            throw new BusinessException("可补字段已变化，请重新预览");
        save(row,fields,false);
    }

    boolean saveAutomatic(Map<String,Object> row,String eventOwner) {
        if (mock || !(row.get("autoFields") instanceof List<?> fields) || fields.isEmpty()) return false;
        // 旧批次不追补风格。仅补主色、面料或场景时，保留原六维建议与冲突记录。
        var selected=eventOwner!=null ? fields : fields.stream().filter(key -> !"style".equals(key)).toList();
        boolean tags=selected.stream().anyMatch(AXES::contains);
        if (selected.isEmpty() || (tags && row.get("autoPatch")==null)) return false;
        save(row,selected,true);
        int changed=db.update("""
            UPDATE async_task SET result_data=((CASE WHEN ? THEN result_data-'sixDimWarning'-'conflictDimensions' ELSE result_data END)-'autoNote')
                || ?::jsonb || '{"automatic":true}'::jsonb
            WHERE task_id=? AND input_data->>'reviewMode'='smart'
              AND (?::text IS NULL OR (input_data->>'reviewOwner'=? AND result_data->>'autoNote'=?
                AND completed_at > clock_timestamp()-make_interval(secs => ?)))
            """,tags,tags ? row.get("autoPatch").toString() : "{}",row.get("suggestionTaskId"),eventOwner,eventOwner,AUTO_WAIT,AUTO_SECONDS);
        if (changed!=1) throw new BusinessException("自动保存已过期");
        return true;
    }

    private ProductUpdateRequest changes(Map<String,Object> row,List<?> fields,boolean automatic) {
        var change=new ProductUpdateRequest();
        if (fields.contains("type")) change.setProductTypeCode((String)row.get("typeCode"));
        if (fields.contains("style")) change.setStyleCodes(List.of((String)row.get("styleCode")));
        if (fields.contains("color")) change.setColorPrimaryName((String)row.get("color"));
        if (fields.contains("material")) change.setMaterialTags(values(row,"material"));
        if (fields.contains("fabric")) change.setFabricTags(values(row,"fabric"));
        if (fields.contains("scene")) change.setSceneTags(values(row,"scene"));
        var axes=new LinkedHashMap<String,List<String>>();
        for (String key:AXES) if (fields.contains(key)) axes.put(key,values((Map<?,?>)row.get("tags"),key));
        if (!axes.isEmpty()) {
            if (Boolean.TRUE.equals(row.get("fillType")) && !fields.contains("type")
                    && !(automatic && Objects.toString(row.get("typeCode"),"").isBlank()))
                throw new BusinessException("请先确认六维适用的二级类型");
            change.setSixDimTagChanges(axes);
        }
        return change;
    }

    private List<String> values(Map<?,?> row,String key) {
        return ((List<?>)row.get(key)).stream().map(Object::toString).toList();
    }

    private void save(Map<String,Object> row,List<?> fields,boolean automatic) {
        var change=changes(row,fields,automatic);
        String warning=products.applyRecognition((String)row.get("rspuId"),change,automatic);
        if (warning!=null && !warning.isBlank()) throw new BusinessException("六维建议需逐项核对");
        String fieldNames=json.valueToTree(fields).toString();
        // 在主档事务内读回实际保存值。局部补齐只记录选择的轴，不把合并前的已有值算进采纳。
        int written=db.update("""
            WITH actual AS (
              SELECT a.task_id,jsonb_object_agg(f.key,jsonb_build_object(
                'mode',?::text,'actor',?::text,'at',clock_timestamp(),
                'value',CASE f.key WHEN 'type' THEN to_jsonb(p.product_type_code)
                  WHEN 'style' THEN to_jsonb(p.positioning_label) WHEN 'color' THEN to_jsonb(p.color_primary_name)
                  WHEN 'material' THEN p.material_tags WHEN 'fabric' THEN p.fabric_tags WHEN 'scene' THEN p.scene_tags
                  ELSE p.six_dim_tags->f.key END)) AS saved
              FROM async_task a JOIN rspu_master p ON p.rspu_id=a.input_data->>'rspuId'
              CROSS JOIN jsonb_array_elements_text(?::jsonb) f(key)
              WHERE a.task_id=? GROUP BY a.task_id
            )
            UPDATE async_task a SET result_data=a.result_data || jsonb_build_object(
              'fieldSaves',coalesce(a.result_data->'fieldSaves','{}'::jsonb) || actual.saved,
              'adoptedFields',(SELECT jsonb_agg(DISTINCT k) FROM jsonb_array_elements_text(
                coalesce(a.result_data->'adoptedFields','[]'::jsonb) || ?::jsonb) t(k)))
            FROM actual WHERE a.task_id=actual.task_id
            """,automatic?"automatic":"manual",com.rsdp.security.SecurityOperatorContext.currentUsername(),
            fieldNames,row.get("suggestionTaskId"),fieldNames);
        if (written!=1) throw new BusinessException("建议来源已变化，请刷新");
    }

    void adopt(Map<String,Object> row,String taskId,boolean extras) {
        if (mock || taskId==null || !taskId.equals(row.get("suggestionTaskId")) || !Boolean.TRUE.equals(row.get("canAdopt")))
            throw new BusinessException("建议已变化或缺少有效信息，请核对");
        var fields=new ArrayList<>(AXES);
        if (Boolean.TRUE.equals(row.get("fillStyle"))) fields.add("style");
        if (Boolean.TRUE.equals(row.get("fillType"))) fields.add("type");
        if (extras) for (String key:List.of("color","fabric","scene"))
            if (row.containsKey(key)) fields.add(key);
        fill(row,fields);
    }
}
