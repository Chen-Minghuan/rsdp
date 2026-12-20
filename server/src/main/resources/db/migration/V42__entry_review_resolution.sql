-- 供应材质码与变体保持一致，支持 STAINLESS_STEEL 等现有字典值。
ALTER TABLE rsku_supply ALTER COLUMN material_code TYPE varchar(32);
ALTER TABLE entry_model_review ADD COLUMN IF NOT EXISTS corrected_model varchar(128);
ALTER TABLE entry_model_review ADD COLUMN IF NOT EXISTS resolved_by varchar(64);
ALTER TABLE entry_model_review ADD COLUMN IF NOT EXISTS resolved_at timestamptz;
