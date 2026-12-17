-- P1.8A.7 只读复核。候选来源码是本轮两库的差集，后续发布前须重新对账。
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
WITH stock AS (
    SELECT m.category_code, m.product_type_code, m.six_dim_tags AS tags,
           coalesce(m.six_dim_tags->'E', '[]'::jsonb) AS sources,
           i.images, i.primaries
    FROM rspu_master m
    CROSS JOIN LATERAL (
        SELECT count(*) AS images,
               count(*) FILTER (WHERE is_primary AND variant_id IS NULL AND rsku_id IS NULL) AS primaries
        FROM image_assets
        WHERE rspu_id = m.rspu_id AND deleted_at IS NULL
    ) i
    WHERE m.deleted_at IS NULL
)
SELECT coalesce(category_code, 'TOTAL') AS category, count(*) AS styles,
       count(product_type_code) AS typed, sum(images) AS images,
       count(*) FILTER (WHERE primaries > 0) AS with_primary,
       count(*) FILTER (WHERE primaries > 1) AS multi_primary,
       count(*) FILTER (WHERE NOT EXISTS (
           SELECT FROM unnest(ARRAY['A','B','C','D','E','F']) AS axis(k)
           WHERE jsonb_typeof(tags->k) IS DISTINCT FROM 'array' OR tags->k = '[]'::jsonb
       )) AS six_nonempty,
       count(*) FILTER (WHERE sources ? 'material:FABRIC') AS fabric,
       count(*) FILTER (WHERE sources ? 'material:PLASTIC') AS plastic,
       count(*) FILTER (WHERE sources ?| ARRAY['material:FABRIC','material:PLASTIC',
                                                'material:MESH','material:PB']) AS affected
FROM stock
GROUP BY ROLLUP(category_code)
ORDER BY category_code;

-- 四项历史材质码在 E 与独立材质字段的引用。每款只计一次，不能直接相加。
WITH stock AS (
    SELECT category_code,
           coalesce(six_dim_tags->'E' ?| ARRAY['material:FABRIC','material:PLASTIC',
                                                'material:MESH','material:PB'], false) AS in_e,
           coalesce(material_tags ?| ARRAY['FABRIC','PLASTIC','MESH','PB'], false) AS in_material,
           material_tags ? 'MESH' AND fabric_tags ? 'WB' AS both_mesh
    FROM rspu_master
    WHERE deleted_at IS NULL
)
SELECT coalesce(category_code, 'TOTAL') AS category,
       count(*) FILTER (WHERE in_e) AS e_styles,
       count(*) FILTER (WHERE in_material) AS material_styles,
       count(*) FILTER (WHERE in_e AND in_material) AS shared_styles,
       count(*) FILTER (WHERE in_e OR in_material) AS affected_styles,
       count(*) FILTER (WHERE both_mesh) AS both_mesh
FROM stock
GROUP BY ROLLUP(category_code)
ORDER BY category_code;

-- 变体与供应按记录计数。只查编码，不取供应商、单价或商品明细。
WITH codes(code) AS (VALUES ('FABRIC'), ('PLASTIC'), ('MESH'), ('PB'))
SELECT code,
       (SELECT count(*) FROM rspu_master WHERE deleted_at IS NULL
          AND six_dim_tags->'E' ? ('material:' || code)) AS e_styles,
       (SELECT count(*) FROM rspu_master WHERE deleted_at IS NULL AND material_tags ? code) AS material_styles,
       (SELECT count(*) FROM rspu_variant WHERE deleted_at IS NULL
          AND (material_code = code OR material_mix ? code)) AS variants,
       (SELECT count(*) FROM rsku_supply WHERE deleted_at IS NULL AND material_code = code) AS supplies,
       (SELECT count(*) FROM factory_product_capability WHERE material_code = code) AS capabilities
FROM codes;
ROLLBACK;
