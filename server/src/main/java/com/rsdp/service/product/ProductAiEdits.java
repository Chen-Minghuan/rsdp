package com.rsdp.service.product;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.entity.RspuMaster;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.util.SixDimTags;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.*;

/** 关联正式采纳后的人工变更。只记事实，不替用户作对错判定。 */
@Component
@RequiredArgsConstructor
class ProductAiEdits {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    void record(RspuMaster before,RspuMaster after) {
        var fields=new ArrayList<String>();
        if (!Objects.equals(before.getProductTypeCode(),after.getProductTypeCode())) fields.add("type");
        if (!Objects.equals(before.getPositioningLabel(),after.getPositioningLabel())) fields.add("style");
        if (!Objects.equals(before.getColorPrimaryName(),after.getColorPrimaryName())) fields.add("color");
        if (!equalTags(before.getMaterialTags(),after.getMaterialTags())) fields.add("material");
        if (!equalTags(before.getFabricTags(),after.getFabricTags())) fields.add("fabric");
        if (!equalTags(before.getSceneTags(),after.getSceneTags())) fields.add("scene");
        fields.addAll(changedAxes(before,after));
        if (fields.isEmpty()) return;

        // 同一主图版本、同一品类、逐字段最近的一次保存。重识别未保存不能抢走原采纳的归属。
        db.update("""
            WITH changed AS (
              SELECT DISTINCT ON (f.key) a.task_id,f.key,
                CASE f.key WHEN 'type' THEN to_jsonb(p.product_type_code)
                  WHEN 'style' THEN to_jsonb(p.positioning_label) WHEN 'color' THEN to_jsonb(p.color_primary_name)
                  WHEN 'material' THEN p.material_tags WHEN 'fabric' THEN p.fabric_tags WHEN 'scene' THEN p.scene_tags
                  ELSE p.six_dim_tags->f.key END AS val
              FROM rspu_master p JOIN image_assets i ON i.rspu_id=p.rspu_id AND i.is_primary AND i.deleted_at IS NULL
              JOIN async_task a ON a.input_data->>'rspuId'=p.rspu_id AND a.input_data->>'imageId'=i.image_id
                AND a.task_type IN ('entry_media','product_entry') AND a.status IN ('done','partial_success')
                AND a.result_data->>'imageRevision'=i.content_revision::text AND a.result_data->>'categoryCode'=p.category_code
              CROSS JOIN jsonb_each(a.result_data->'fieldSaves') f
              WHERE p.rspu_id=? AND f.key=ANY(?)
              ORDER BY f.key,(f.value->>'at')::timestamptz DESC,a.task_id
            ), updates AS (
              SELECT task_id,jsonb_object_agg(key,jsonb_build_object(
                'value',val,'at',clock_timestamp(),'actor',?::text,
                'kind',CASE WHEN val IS NULL OR val IN ('null'::jsonb,'[]'::jsonb,'""'::jsonb)
                  THEN 'cleared' ELSE 'edited' END)) AS edits FROM changed GROUP BY task_id
            )
            UPDATE async_task a SET result_data=jsonb_set(a.result_data,'{fieldEdits}',
              coalesce(a.result_data->'fieldEdits','{}'::jsonb) || u.edits)
            FROM updates u WHERE a.task_id=u.task_id
            """,after.getRspuId(),fields.toArray(String[]::new),SecurityOperatorContext.currentUsername());
    }

    static List<String> changedAxes(RspuMaster before, RspuMaster after) {
        if (Objects.equals(before.getSixDimTags(),after.getSixDimTags())) return List.of();
        var old = SixDimTags.read(before.getSixDimTags());
        var next = SixDimTags.read(after.getSixDimTags());
        return List.of("A","B","C","D","E","F").stream()
            .filter(key -> !Objects.equals(old.get(key),next.get(key))).toList();
    }

    private boolean equalTags(String a,String b) {
        if (Objects.equals(a,b)) return true;
        try {
            return json.readTree(a==null?"[]":a).equals(json.readTree(b==null?"[]":b));
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            return false;
        }
    }
}
