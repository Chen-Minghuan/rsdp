-- 公开目录筛选只读取换算后的起售价，避免在目录请求拼接成本取值 SQL。
CREATE OR REPLACE VIEW entry_catalog_sale AS
SELECT p.rspu_id, round(ps.min_factory_price * coalesce(pr.markup_multiplier,
    (SELECT nullif(trim(config_value),'')::numeric FROM sys_config WHERE config_key='pricing.markup.global'),2.5),2) AS sale_price
FROM rspu_master p
JOIN rspu_price_summary ps ON ps.rspu_id=p.rspu_id
LEFT JOIN pricing_rule pr ON pr.category_code=p.category_code
WHERE p.derived_pricing AND p.deleted_at IS NULL AND ps.min_factory_price > 0;
