-- 上传时按完整工作簿确定来源，同一文件的所有工作表共用工厂。
ALTER TABLE excel_import_batch ADD COLUMN IF NOT EXISTS entry_file_hash varchar(64);
CREATE TABLE IF NOT EXISTS entry_file_factory (
    file_hash varchar(64) PRIMARY KEY,
    factory_code varchar(16) NOT NULL REFERENCES factory_master(factory_code)
);
-- 变体迁移时跟随款式，保留历史任务中的原 ID，不阻断历史商品彻底清理。
ALTER TABLE product_image_binding DROP CONSTRAINT IF EXISTS product_image_binding_rspu_id_variant_id_fkey;
ALTER TABLE product_image_binding ADD CONSTRAINT product_image_binding_rspu_id_variant_id_fkey
    FOREIGN KEY(rspu_id,variant_id) REFERENCES rspu_variant(rspu_id,variant_id)
    ON UPDATE CASCADE DEFERRABLE INITIALLY DEFERRED;
ALTER TABLE product_entry_draft DROP CONSTRAINT IF EXISTS product_entry_draft_target_id_fkey;
ALTER TABLE product_entry_outcome DROP CONSTRAINT IF EXISTS product_entry_outcome_target_id_fkey;
