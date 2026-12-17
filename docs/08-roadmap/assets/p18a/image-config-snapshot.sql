-- 只读导出。通过 psql -X -qAt 输出单个 JSON 数组，包含本地相对路径，仅限本机复核。
-- 审计只取唯一 CREATE 的原始款式主键。批次不同的同一行号不能当作唯一来源。
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL statement_timeout = '30s';
WITH origins AS (
    SELECT table_name, record_id,
           CASE WHEN count(*) = 1 THEN min(new_value->>'rspuId') END AS original
    FROM audit_log
    WHERE table_name IN ('image_assets','rspu_variant') AND action = 'CREATE'
    GROUP BY table_name, record_id
), imports AS (
    SELECT generated_variant_id, array_agg(DISTINCT excel_row_number ORDER BY excel_row_number) AS rows,
           count(DISTINCT batch_id) AS batches
    FROM excel_import_row WHERE status = 'success' AND generated_variant_id IS NOT NULL
    GROUP BY generated_variant_id
), history AS (
    -- 合并前同源变体可能已停用或软删。保留全部候选，不能当成图片和行的直接外键。
    SELECT a.original, json_agg(json_build_object(
        'variant', v.variant_id, 'active', v.deleted_at IS NULL AND v.status = 'active',
        'row', e.excel_row_number, 'extracted', e.extracted_image_count,
        'batch', e.batch_id
    ) ORDER BY v.variant_id, e.batch_id, e.excel_row_number, e.row_id) AS traces
    FROM origins a
    JOIN rspu_variant v ON v.variant_id = a.record_id
    JOIN excel_import_row e ON e.generated_variant_id = v.variant_id AND e.status = 'success'
    WHERE a.table_name = 'rspu_variant' AND a.original IS NOT NULL
    GROUP BY a.original
), variants AS (
    SELECT v.rspu_id, json_agg(json_build_object(
        'id', v.variant_id, 'origin', a.original, 'name', v.display_name, 'dims', v.dimensions,
        'rows', e.rows, 'batches', e.batches
    ) ORDER BY v.variant_id) AS variants
    FROM rspu_variant v
    LEFT JOIN origins a ON a.table_name = 'rspu_variant' AND a.record_id = v.variant_id
    LEFT JOIN imports e ON e.generated_variant_id = v.variant_id
    WHERE v.deleted_at IS NULL AND v.status = 'active'
    GROUP BY v.rspu_id
), source_rows AS (
    -- 未提取到图片的行也要保留，不能从现存图片反推是否缺图。
    SELECT v.rspu_id, json_agg(json_build_object(
        'variant', v.variant_id, 'row', e.excel_row_number, 'batch', e.batch_id,
        'extracted', e.extracted_image_count
    ) ORDER BY v.variant_id, e.batch_id, e.excel_row_number, e.row_id) AS sources
    FROM rspu_variant v JOIN excel_import_row e ON e.generated_variant_id = v.variant_id
    WHERE v.deleted_at IS NULL AND v.status = 'active' AND e.status = 'success'
    GROUP BY v.rspu_id
), pictures AS (
    SELECT i.rspu_id, json_agg(json_build_object(
        'id', i.image_id, 'origin', a.original, 'file', i.storage_path,
        'variant', i.variant_id, 'supply', i.rsku_id, 'primary', i.is_primary,
        'revision', i.content_revision, 'hash', i.content_hash, 'kind', i.image_type,
        'traces', coalesce(h.traces, '[]'::json), 'vectorRevision', emb.source_revision,
        'recognitions', (SELECT count(*) FROM ai_recognition ai WHERE ai.image_id = i.image_id),
        'shadows', (SELECT count(*) FROM ai_category_shadow_result sh WHERE sh.image_id = i.image_id),
        'orderItems', (SELECT count(*) FROM design_order_item d WHERE d.image_id = i.image_id)
    ) ORDER BY i.created_at, i.image_id) AS photos
    FROM image_assets i
    LEFT JOIN origins a ON a.table_name = 'image_assets' AND a.record_id = i.image_id
    LEFT JOIN history h ON h.original = a.original
    LEFT JOIN product_image_embedding emb ON emb.image_id = i.image_id
    WHERE i.deleted_at IS NULL
    GROUP BY i.rspu_id
)
SELECT coalesce(json_agg(json_build_object(
    'id', m.rspu_id, 'code', m.rspu_code, 'category', m.category_code,
    'type', m.product_type_code, 'tags', m.six_dim_tags,
    'variants', coalesce(v.variants, '[]'::json), 'photos', coalesce(p.photos, '[]'::json),
    'sources', coalesce(s.sources, '[]'::json)
) ORDER BY m.rspu_code, m.rspu_id), '[]'::json)
FROM rspu_master m LEFT JOIN variants v USING(rspu_id) LEFT JOIN pictures p USING(rspu_id)
LEFT JOIN source_rows s USING(rspu_id)
WHERE m.deleted_at IS NULL;
ROLLBACK;
