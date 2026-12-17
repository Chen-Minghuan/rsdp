-- 本机 PostgreSQL 复验。结果可能含内部款式主键，留在本地。不得用包装尺寸或同款其他配置填空。
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
WITH live AS (
  SELECT m.rspu_code, m.product_name, v.variant_id, v.dimensions
  FROM rspu_master m JOIN rspu_variant v USING (rspu_id)
  WHERE m.deleted_at IS NULL AND v.deleted_at IS NULL AND v.status = 'active'
), evidence AS (
  SELECT l.*, r.excel_row_number, r.raw_data::jsonb ->> '规格尺寸' AS source_spec,
         r.raw_data::jsonb ->> '包装尺寸' IS NOT NULL AS has_packaging
  FROM live l LEFT JOIN excel_import_row r ON r.generated_variant_id = l.variant_id AND r.status = 'success'
  WHERE NOT (coalesce(l.dimensions->>'w','') ~ '^[0-9]+([.][0-9]+)?$'
             AND coalesce(l.dimensions->>'d','') ~ '^[0-9]+([.][0-9]+)?$')
     OR l.dimensions->>'w' ~ '^0+([.]0+)?$' OR l.dimensions->>'d' ~ '^0+([.]0+)?$'
     OR l.rspu_code ~ '^SF-TBD-(0167|0214|0242|0243|0199|0209|0216|0004)$'
)
SELECT rspu_code, product_name, variant_id, dimensions,
       array_agg(DISTINCT excel_row_number) FILTER (WHERE excel_row_number IS NOT NULL) AS source_rows,
       array_agg(DISTINCT source_spec) FILTER (WHERE source_spec IS NOT NULL) AS specs,
       bool_or(has_packaging) AS has_packaging,
       (SELECT count(*) FROM rsku_supply s WHERE s.variant_id=e.variant_id AND s.deleted_at IS NULL) AS quotes
FROM evidence e GROUP BY rspu_code,product_name,variant_id,dimensions ORDER BY rspu_code,variant_id;

WITH refs(kind, id) AS (
  SELECT 'analysis', image_id FROM floor_plan_analysis
  UNION ALL SELECT 'analysis-preview', preview_image_id FROM floor_plan_analysis
  UNION ALL SELECT 'scene-preview', preview_image_id FROM floor_plan_scene_revision
)
SELECT coalesce(kind,'all') AS reference, count(*) AS dangling_refs, count(DISTINCT id) AS missing_assets
FROM refs LEFT JOIN image_assets i ON i.image_id=refs.id WHERE id IS NOT NULL AND i.image_id IS NULL
GROUP BY GROUPING SETS ((kind), ());
ROLLBACK;
