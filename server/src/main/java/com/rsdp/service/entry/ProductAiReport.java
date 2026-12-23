package com.rsdp.service.entry;

import com.rsdp.service.ai.AiCallLedger;

import com.rsdp.common.PageResult;
import com.rsdp.dto.request.AiReportQuery;
import com.rsdp.dto.response.AiReport;
import com.rsdp.exception.BusinessException;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScope;
import com.rsdp.security.datascope.DataScopeContext;
import com.rsdp.service.vector.ProductVectorProfile;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.*;

/** 先限制到有权维护的主档。商品、HTTP 尝试与人工评测各自聚合，避免多对多放大。 */
@Service
@RequiredArgsConstructor
class ProductAiReport {
    private final NamedParameterJdbcTemplate db;
    private final DataScopeContext scope;
    private final AiCallLedger ledger;

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    AiReport report(AiReportQuery q) {
        if (q.from()!=null && q.to()!=null && q.from().isAfter(q.to())) throw new BusinessException("起止日期顺序有误");
        boolean staff=SecurityOperatorContext.isPlatformStaff();
        var params=new HashMap<String,Object>();
        String where="p.deleted_at IS NULL";
        if (!staff) {
            if (scope.currentDataScope()!=DataScope.FACTORY_LIST || scope.currentFactoryCodes().isEmpty())
                throw new BusinessException("没有可维护的商品范围");
            params.put("owners",scope.currentFactoryCodes());
            where+=" AND p.owner_type='FACTORY' AND p.owner_verified AND p.owner_factory_code IN (:owners)";
        }
        if (StringUtils.hasText(q.factory())) {
            if (!staff && !scope.currentFactoryCodes().contains(q.factory())) throw new BusinessException("无权筛选该工厂");
            where+=" AND EXISTS (SELECT FROM rspu_factory_mapping m WHERE m.rspu_id=p.rspu_id AND m.factory_code=:factory AND m.status='active')";
            params.put("factory",q.factory());
        }
        if (StringUtils.hasText(q.batch())) {
            if (!SecurityOperatorContext.hasAuthority("product:import") || SecurityOperatorContext.currentUserId()==null)
                throw new BusinessException("无权筛选录入批次");
            where+="""
                 AND EXISTS (SELECT FROM product_entry_draft d JOIN product_entry_task e USING(task_id)
                    WHERE d.target_id=p.rspu_id AND d.state='done' AND e.task_id=:batch AND e.owner_id=:owner)
                """;
            params.put("batch",q.batch());
            params.put("owner",SecurityOperatorContext.currentUserId());
        }
        if (StringUtils.hasText(q.category())) {
            where+=" AND p.category_code=:category";
            params.put("category",q.category());
        }
        if (StringUtils.hasText(q.keyword())) {
            where+=" AND strpos(lower(concat_ws(' ',p.product_name,p.rspu_code,p.rspu_id)),lower(:keyword))>0";
            params.put("keyword",q.keyword());
        }
        params.put("profile",ProductVectorProfile.CURRENT);
        params.put("offset",(q.page()-1)*q.size());
        params.put("size",q.size());
        String base="WITH visible AS (SELECT p.* FROM rspu_master p WHERE "+where+") ";
        String state=switch(Objects.toString(q.state(),"")) {
            case "", "all" -> "true";
            case "pending" -> "pending";
            case "missing" -> "NOT saved";
            case "unrecognized" -> "has_image AND NOT recognized AND NOT running";
            case "recognized" -> "recognized";
            case "noImage" -> "NOT has_image";
            case "running" -> "running";
            case "failed" -> "failed AND NOT running";
            case "vector" -> "has_image AND NOT encoded AND NOT running";
            case "style","type","color","material","fabric","scene" -> "empty_"+q.state();
            default -> throw new BusinessException("不支持的筛选条件");
        };
        var counts=db.queryForList(base+"""
            , facts AS (
              SELECT p.rspu_id,p.category_code,i.image_id IS NOT NULL AS has_image,
                (%s) AS running,coalesce((%s),false) AS failed,(%s) AS saved,
                advice.task_id IS NOT NULL AS suggested,
                (advice.task_id IS NOT NULL OR %s) AS recognized,
                (advice.result_data->>'automatic'='true' OR advice.result_data->'adoptedFields' IS NOT NULL) AS adopted,
                coalesce(p.manual_override_fields->'/sixDimTags'->>'active','false')<>'true' AS editable,
                EXISTS (SELECT FROM product_image_embedding v WHERE v.image_id=i.image_id
                   AND v.source_revision=i.content_revision AND v.profile_id=:profile) AS encoded,
                (nullif(trim(p.product_type_code),'') IS NULL) AS empty_type,
                (coalesce(trim(p.positioning_label),'') IN ('','待识别','TBD')
                  AND NOT EXISTS (SELECT FROM rspu_style s WHERE s.rspu_id=p.rspu_id)) AS empty_style,
                (coalesce(trim(p.color_primary_name),'') IN ('','/','未知','待识别') AND p.color_primary_hsv IS NULL) AS empty_color,
                (coalesce(p.material_tags,'[]'::jsonb)='[]'::jsonb) AS empty_material,
                (coalesce(p.fabric_tags,'[]'::jsonb)='[]'::jsonb) AS empty_fabric,
                (coalesce(p.scene_tags,'[]'::jsonb)='[]'::jsonb AND NOT EXISTS
                  (SELECT FROM rspu_scene sc WHERE sc.rspu_id=p.rspu_id)) AS empty_scene
              FROM visible p %s
            ), snapshot AS (
              SELECT *,suggested AND NOT running AND NOT saved AND editable AS pending FROM facts
            )
            SELECT grouping(category_code) AS overall,category_code AS category,count(*) AS total,
              count(*) FILTER (WHERE recognized) AS recognized,count(*) FILTER (WHERE NOT has_image) AS no_image,
              count(*) FILTER (WHERE has_image AND NOT recognized AND NOT running) AS unrecognized,
              count(*) FILTER (WHERE running) AS running,count(*) FILTER (WHERE failed AND NOT running) AS failed,
              count(*) FILTER (WHERE pending) AS pending,count(*) FILTER (WHERE saved) AS complete,
              count(*) FILTER (WHERE suggested) AS suggested,count(*) FILTER (WHERE adopted) AS adopted,
              count(*) FILTER (WHERE encoded) AS encoded,count(*) FILTER (WHERE empty_type) AS type,
              count(*) FILTER (WHERE empty_style) AS style,count(*) FILTER (WHERE empty_material) AS material,
              count(*) FILTER (WHERE empty_color) AS color,count(*) FILTER (WHERE empty_fabric) AS fabric,
              count(*) FILTER (WHERE empty_scene) AS scene,count(*) FILTER (WHERE %s) AS matches,
              CASE WHEN grouping(category_code)=1 THEN
                (SELECT string_agg(x.rspu_id,',' ORDER BY x.rspu_id) FROM
                  (SELECT rspu_id FROM snapshot WHERE %s ORDER BY rspu_id LIMIT :size OFFSET :offset) x) END AS ids
            FROM snapshot GROUP BY GROUPING SETS ((),(category_code)) ORDER BY overall DESC,total DESC,category
            """.formatted(ProductAiReview.RUNNING,ProductAiReview.FAILED,ProductAiReview.SAVED,
                ProductAiReview.LEGACY,ProductAiReview.COVER,state,state),params);
        var summary=counts.getFirst();
        var ids=(String)summary.remove("ids");
        var page=PageResult.of(((Number)summary.get("matches")).longValue(),q.page(),q.size(),
            ids==null ? List.<String>of() : List.of(ids.split(",")));

        // 非商品调用仅平台可见。批次筛选限定本人任务，工厂费用按调用时可唯一归属的工厂计。
        String calls="EXISTS (SELECT FROM visible p WHERE p.rspu_id=c.rspu_id)";
        if (staff && !params.containsKey("keyword")) {
            // 全库预算含未绑定商品的定位和文字调用，以及后来被移除的商品。品类按当次请求快照查询。
            calls=params.containsKey("category")?"c.category_code=:category":"true";
        }
        if (params.containsKey("factory")) calls+=" AND c.factory_code=:factory";
        if (!staff) calls+=" AND (c.factory_code IS NULL OR c.factory_code IN (:owners))";
        if (params.containsKey("batch"))
            calls+=" AND c.batch_id=:batch AND EXISTS (SELECT FROM product_entry_task e WHERE e.task_id=c.batch_id AND e.owner_id=:owner)";
        String filter="";
        if (StringUtils.hasText(q.model())) {
            params.put("model",q.model());
            filter+=" AND c.model=:model";
        }
        if (q.from()!=null) {
            params.put("firstDay",q.from());
            filter+=" AND c.%s >= cast(:firstDay AS timestamp) AT TIME ZONE 'Asia/Shanghai'";
        }
        if (q.to()!=null) {
            params.put("lastDay",q.to());
            filter+=" AND c.%s < (cast(:lastDay AS timestamp)+interval '1 day') AT TIME ZONE 'Asia/Shanghai'";
        }
        var usage=db.queryForList(base+"""
            SELECT (c.started_at AT TIME ZONE 'Asia/Shanghai')::date AS day,c.model,c.operation,c.source,
              count(*) FILTER (WHERE status<>'blocked') AS calls,
              count(*) FILTER (WHERE status='failed') AS failed,count(*) FILTER (WHERE status='blocked') AS blocked,
              count(*) FILTER (WHERE status='running') AS running,
              count(*) FILTER (WHERE attempt>0 AND status<>'blocked') AS retries,
              sum(duration_ms) AS millis,sum(input_tokens) AS inputs,sum(output_tokens) AS outputs,
              sum(total_tokens) AS tokens,sum(image_count) AS images,
              sum(actual_cny) AS actual,
              sum(estimated_cny) FILTER (WHERE actual_cny IS NULL AND status<>'blocked') AS estimate,
              count(*) FILTER (WHERE actual_cny IS NULL AND estimated_cny IS NULL AND status<>'blocked') AS unknown
            FROM ai_call_log c WHERE
            """+calls+filter.replace("%s","started_at")+" GROUP BY 1,2,3,4 ORDER BY 1 DESC,2,3,4",params);
        // 同一款可以被多个录入批次复用。评价仅归属原视觉任务实际引用的已完成草稿。
        String reviewBatch=params.containsKey("batch") ? """
            AND EXISTS (SELECT FROM async_task a
                JOIN product_entry_draft d ON d.draft_id::text=a.input_data->>'entryDraft'
                JOIN product_entry_task e ON e.task_id=d.task_id
                WHERE a.task_id=c.task_id AND a.input_data->>'rspuId'=c.rspu_id
                  AND d.target_id=c.rspu_id AND d.state='done' AND e.task_id=:batch AND e.owner_id=:owner)
            """ : "";
        // 每个原视觉任务独立计数。二级类型纠正和后续重识别都不能遮蔽原任务，补跑副本不重复计数。
        var quality=db.queryForList(base+"""
            , original_advice AS (
              SELECT p.rspu_id,p.category_code,a.completed_at,a.result_data AS result,a.task_id
              FROM visible p %s
              JOIN async_task a ON %s
              WHERE coalesce(a.result_data->>'visionTaskId',a.input_data->>'previousTask',a.task_id)=a.task_id
            """.formatted(ProductAiReview.PRIMARY_IMAGE,ProductAiReview.VISION_ON_COVER)+"""
            ), fields AS (
              SELECT p.*,k.field_name,v.verdict,coalesce(p.result->>'model',v.model,'unknown') AS model,
                jsonb_exists(p.result->'fieldSuggestions',k.field_name) AS generated,
                p.result->'fieldSaves'->k.field_name AS saved,p.result->'fieldEdits'->k.field_name->>'kind' AS edit
              FROM original_advice p CROSS JOIN LATERAL (
                SELECT jsonb_object_keys(p.result->'fieldSuggestions') AS field_name
                UNION SELECT field_name FROM ai_field_review r WHERE r.task_id=p.task_id AND r.rspu_id=p.rspu_id
                  AND r.category_code=p.category_code
              ) k LEFT JOIN ai_field_review v ON v.task_id=p.task_id AND v.rspu_id=p.rspu_id
                AND v.category_code=p.category_code AND v.field_name=k.field_name
            )
            SELECT c.model,c.category_code AS category,c.field_name AS field,count(c.verdict) AS reviewed,
              count(*) FILTER (WHERE c.verdict='correct') AS correct,
              count(*) FILTER (WHERE c.verdict='corrected') AS corrected,
              count(*) FILTER (WHERE c.generated) AS suggested,
              count(*) FILTER (WHERE c.generated AND c.saved IS NOT NULL) AS adopted,
              count(*) FILTER (WHERE c.saved->>'mode'='automatic') AS automatic,
              count(*) FILTER (WHERE c.edit='edited') AS edited,
              count(*) FILTER (WHERE c.edit='cleared') AS cleared
            FROM fields c WHERE true
            """+reviewBatch+filter.replace("%s","completed_at")+" GROUP BY 1,2,3 ORDER BY 1,2,3",params);
        return new AiReport(summary,counts.subList(1,counts.size()),page,usage,quality,
            staff?ledger.budget():null,staff?ledger.spent():null);
    }
}
