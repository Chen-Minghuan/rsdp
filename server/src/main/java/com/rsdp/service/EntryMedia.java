package com.rsdp.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.EntryTaskRequest;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.ImageAssets;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.util.IdGenerator;
import com.rsdp.service.vector.ProductVectorProfile;
import com.rsdp.service.vector.ProductVectorStore;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 在组事务内确定封面、登记任务，提交后才投递。规格图仍保留原用途与所有关联。 */
@Service
@RequiredArgsConstructor
class EntryMedia {
    private final ImageAssetsMapper images;
    private final AsyncTaskMapper tasks;
    private final EntryMediaProcessor processor;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final ProductVectorStore vectors;

    private ImageAssets current(String target) {
        return images.selectOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<ImageAssets>()
            .eq("rspu_id",target).eq("is_primary",true).orderByAsc("image_id").last("LIMIT 1"));
    }

    boolean hasCover(String target) {
        return current(target)!=null;
    }

    boolean finish(UUID draft,String target,EntryTaskRequest form) {
        ImageAssets cover=current(target);
        if (cover==null) {
            var candidates=images.selectCoverCandidates(List.of(target));
            if (candidates.isEmpty()) return false;
            cover=candidates.getFirst();
            // 款式封面和规格主图独立。沿用规格图作展示封面，不改变原图及规格主图优先级。
            db.update("UPDATE image_assets SET is_primary=true WHERE image_id=? AND rspu_id=? AND deleted_at IS NULL",
                cover.getImageId(),target);
            db.update("""
                UPDATE product_image_binding SET is_primary=true
                WHERE image_id=? AND rspu_id=? AND role='style' AND variant_id IS NULL
                """,cover.getImageId(),target);
        }
        if (form.recognize() || form.vectorize()) {
            enqueue(draft,target,cover,form.recognize(),form.vectorize(),"initial",null,SecurityOperatorContext.currentUsername());
        }
        return true;
    }

    // 调用者持有商品行锁。补跑只处理本次明确指定、且当前封面尚未完成的步骤。
    boolean missing(UUID draft,String target,boolean recognize,boolean vectorize,String operator) {
        var cover=current(target);
        if (cover==null) return false;
        String image=cover.getImageId();
        long revision=cover.getContentRevision();
        if (Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS (SELECT FROM async_task WHERE task_type IN ('entry_media','product_entry')
              AND status IN ('pending','processing') AND input_data->>'rspuId'=?)
            """,Boolean.class,target))) return false;
        var last=db.queryForList("""
            SELECT task_id FROM async_task WHERE task_type='entry_media' AND input_data->>'entryDraft'=?
              AND input_data->>'rspuId'=? AND input_data->>'imageId'=? AND input_data->>'revision'=?
              AND result_data->>'visionReady'='true' ORDER BY created_at DESC, task_id DESC LIMIT 1
            """,String.class,draft.toString(),target,image,Long.toString(revision));
        boolean done=!last.isEmpty() || (Boolean.TRUE.equals(cover.getAiProcessed()) && Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS (SELECT FROM ai_recognition a JOIN async_task t ON a.task_id=t.task_id
                WHERE a.rspu_id=? AND a.image_id=? AND a.status='success' AND t.task_type='product_entry'
                  AND (t.result_data->>'imageRevision'=? OR t.result_data->>'imageRevision' IS NULL))
            """,Boolean.class,target,image,Long.toString(revision))));
        var existing=vectors.findExisting(List.of(image)).get(image);
        boolean encoded=existing!=null && existing.sourceRevision()==revision && ProductVectorProfile.CURRENT.equals(existing.profileId());
        if ((!recognize || done) && (!vectorize || encoded)) return false;
        enqueue(draft,target,cover,recognize && !done,vectorize && !encoded,
            UUID.randomUUID().toString(),last.isEmpty()?null:last.getFirst(),operator);
        return true;
    }

    private void enqueue(UUID draft,String target,ImageAssets cover,boolean recognize,boolean vectorize,
                         String attempt,String previous,String operator) {
        String channel=db.queryForObject("""
            SELECT t.source_kind FROM product_entry_task t JOIN product_entry_draft d USING(task_id) WHERE d.draft_id=?
            """,String.class,draft);
        var input=json.createObjectNode().put("source","pdf".equals(channel)?"pdf_entry":"single".equals(channel)?"single_entry":"excel_import").put("entryDraft",draft.toString())
            .put("rspuId",target).put("imageId",cover.getImageId()).put("objectKey",cover.getStoragePath())
            .put("revision",cover.getContentRevision()).put("recognize",recognize).put("vectorize",vectorize);
        if (previous!=null) input.put("previousTask",previous);
        var task=new AsyncTask();
        task.setTaskType("entry_media");
        task.setTaskId(IdGenerator.taskId());
        task.setStatus("pending");
        task.setProgress(0);
        task.setInputData(input.toString());
        task.setCreatedBy(operator);
        task.setCreatedAt(LocalDateTime.now());
        task.setIdempotencyKey("entry-media:"+draft+":"+attempt);
        tasks.insert(task);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            /** 只有本组提交成功后才能发送图片，队列拒绝不能倒置商品成功状态。 */
            @Override public void afterCommit() {
                try {
                    processor.run(task.getTaskId());
                } catch (org.springframework.core.task.TaskRejectedException ex) {
                    processor.reject(task.getTaskId());
                }
            }
        });
    }

    List<Map<String,Object>> jobs(String batch) {
        return jobs(batch,null);
    }

    private List<Map<String,Object>> jobs(String batch, UUID draft) {
        var rows=db.queryForList("""
            SELECT DISTINCT ON (d.draft_id) d.draft_id AS draft, d.target_id AS "rspuId", p.product_name AS name,
              p.rspu_code AS code, t.result_data::text AS prediction,
              (i.image_id IS NOT NULL AND p.category_code=t.result_data->>'categoryCode'
                AND i.content_revision::text=t.result_data->>'imageRevision') AS current_image,
              (nullif(trim(p.product_type_code),'') IS NULL AND coalesce(p.six_dim_tags,'{}'::jsonb)='{}'::jsonb) AS unmarked,
              (coalesce(trim(p.positioning_label),'') IN ('','待识别','TBD')
                AND NOT EXISTS (SELECT FROM rspu_style s WHERE s.rspu_id=p.rspu_id)) AS missing_style,
              p.manual_override_fields::text AS overrides, i.ai_processed AS processed,
              t.task_id AS "taskId", t.input_data->>'imageId' AS "imageId", t.status, t.progress,
              t.error_message AS "errorMessage",
              EXISTS (SELECT FROM product_image_embedding v WHERE v.image_id=i.image_id
                AND v.source_revision=i.content_revision AND v.profile_id=?) AS "vectorReady",
              t.result_data->>'visionReady'='true' AS "visionReady",
              t.input_data->>'recognize'='true' AS recognize,t.input_data->>'vectorize'='true' AS vectorize
            FROM product_entry_draft d JOIN rspu_master p ON p.rspu_id=d.target_id AND p.deleted_at IS NULL
            JOIN async_task t ON t.input_data->>'entryDraft'=d.draft_id::text AND t.input_data->>'rspuId'=d.target_id
            LEFT JOIN image_assets i ON i.rspu_id=p.rspu_id AND i.image_id=t.input_data->>'imageId'
              AND i.deleted_at IS NULL AND i.is_primary AND i.content_revision::text=t.input_data->>'revision'
            WHERE d.task_id=? AND d.state='done' AND t.task_type='entry_media'
              AND (?::uuid IS NULL OR d.draft_id=?)
            ORDER BY d.draft_id,t.created_at DESC,t.task_id DESC
            """,ProductVectorProfile.CURRENT,batch,draft,draft);
        for (var row:rows) {
            boolean current=Boolean.TRUE.equals(row.remove("current_image"));
            boolean unmarked=Boolean.TRUE.equals(row.remove("unmarked"));
            // 标记过的字段即使已人工清空，也不能重新预选。
            var protectedFields=com.rsdp.util.ManualOverrideFields.activePointers((String)row.remove("overrides"));
            boolean protectedReview=protectedFields.stream().anyMatch(
                field->List.of("/productTypeCode","/sixDimTags").contains(field));
            boolean fillStyle=Boolean.TRUE.equals(row.remove("missing_style")) && !protectedFields.contains("/positioningLabel");
            row.put("fillStyle",fillStyle);
            boolean processed=Boolean.TRUE.equals(row.remove("processed"));
            String data=(String)row.remove("prediction");
            if (!Boolean.TRUE.equals(row.get("visionReady"))) {
                if (processed && !Boolean.TRUE.equals(row.get("recognize"))) row.put("alreadyRecognized",true);
                continue;
            }
            try {
                var result=json.readTree(data);
                var tags=com.rsdp.util.SixDimTags.read(result.path("sixDimSuggestions").toString());
                row.put("tags",tags);
                row.put("style",result.path("style").asText(""));
                row.put("styleCode",result.path("suggestedStyle").asText(""));
                row.put("typeCode",result.path("suggestedType").asText(""));
                row.put("typeName",result.path("suggestedTypeName").asText(""));
                // predict 已校验并按证据优先级选出主选。同一维度允许多个兼容标签，不混入备选。
                var dimensions=List.of("A","B","C","D","E","F");
                var levels=result.path("sixDimCertainty");
                var inferred=dimensions.stream().filter(key->"inferred".equals(levels.path(key).asText())).toList();
                row.put("inferredDimensions",inferred);
                boolean complete=dimensions.stream().allMatch(key->!tags.getOrDefault(key,List.of()).isEmpty()
                    && ("clear".equals(levels.path(key).asText()) || inferred.contains(key)));
                if (!current) row.put("reviewReason","主图或品类已变化");
                else if (!unmarked) row.put("reviewReason","已有标注");
                else if (protectedReview) row.put("reviewReason","已人工修订");
                else if (result.hasNonNull("sixDimWarning")) row.put("reviewReason","标签存在冲突");
                else if (!complete || (fillStyle && row.get("styleCode").toString().isBlank()) || row.get("typeCode").toString().isBlank())
                    row.put("reviewReason","缺少有效建议");
                else if (List.of("done","partial_success").contains(row.get("status"))) row.put("canAdopt",true);
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                row.put("reviewReason","建议数据异常");
            }
        }
        return rows;
    }

    // 从服务端重新取最新建议，客户端不能注入标签，也不能提交旧封面或覆盖已有标注。
    com.rsdp.dto.request.ProductUpdateRequest suggestion(String batch,UUID draft,String taskId,String target) {
        var rows=jobs(batch,draft);
        if (rows.isEmpty()) throw new BusinessException("未找到识别建议");
        var row=rows.getFirst();
        if (!taskId.equals(row.get("taskId")) || !target.equals(row.get("rspuId"))
                || !Boolean.TRUE.equals(row.get("canAdopt"))) throw new BusinessException("建议已变更或缺少有效信息，请核对");
        var request=new com.rsdp.dto.request.ProductUpdateRequest();
        if (Boolean.TRUE.equals(row.get("fillStyle"))) request.setStyleCodes(List.of(row.get("styleCode").toString()));
        request.setProductTypeCode(row.get("typeCode").toString());
        request.setSixDimTags(json.convertValue(row.get("tags"),new com.fasterxml.jackson.core.type.TypeReference<Map<String,List<String>>>() {}));
        return request;
    }

    void retry(UUID draft,String target,String previous) {
        var rows=db.queryForList("""
            SELECT task_id FROM async_task WHERE task_type='entry_media' AND input_data->>'entryDraft'=?
              AND input_data->>'rspuId'=? ORDER BY created_at DESC,task_id DESC LIMIT 1 FOR UPDATE
            """,String.class,draft.toString(),target);
        if (rows.isEmpty() || !rows.getFirst().equals(previous)) throw new BusinessException("任务已变化，请刷新");
        var task=tasks.selectById(previous);
        if (!List.of("failed","partial_success").contains(task.getStatus()))
            throw new BusinessException("只能重试失败项");
        var cover=current(target);
        try {
            var input=json.readTree(task.getInputData());
            if (cover==null || !cover.getImageId().equals(input.path("imageId").asText())
                    || cover.getContentRevision()!=input.path("revision").asLong())
                throw new BusinessException("主图已改变，请重新核对商品");
            enqueue(draft,target,cover,input.path("recognize").asBoolean(),input.path("vectorize").asBoolean(),
                previous,previous,SecurityOperatorContext.currentUsername());
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new BusinessException("无法读取原识别任务");
        }
    }
}
