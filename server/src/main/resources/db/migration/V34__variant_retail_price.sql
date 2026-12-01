ALTER TABLE rspu_variant ADD COLUMN IF NOT EXISTS retail_price NUMERIC(14,2);
COMMENT ON COLUMN rspu_variant.retail_price IS '变体独立销售价，空时沿用款式销售价';
