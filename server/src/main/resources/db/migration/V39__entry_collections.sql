-- 联合录入保留每个区段原批次的版本、权限与执行账本。核对证据随来源加密。
CREATE TABLE IF NOT EXISTS entry_source_member (
    batch_id varchar(64) PRIMARY KEY REFERENCES excel_import_batch(batch_id) ON DELETE CASCADE,
    collection_id uuid NOT NULL,
    factory_code varchar(16) NOT NULL REFERENCES factory_master(factory_code),
    checks_cipher text NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_entry_collection ON entry_source_member(collection_id);

-- 厂号有歧义时仅记录原始声明，禁止建立不可靠的唯一映射。
CREATE TABLE IF NOT EXISTS entry_model_review (
    rspu_id varchar(64) NOT NULL REFERENCES rspu_master(rspu_id) ON DELETE CASCADE,
    factory_code varchar(16) NOT NULL REFERENCES factory_master(factory_code),
    raw_model text NOT NULL,
    draft_id uuid NOT NULL REFERENCES product_entry_draft(draft_id),
    PRIMARY KEY(rspu_id,factory_code,raw_model)
);
CREATE INDEX IF NOT EXISTS idx_entry_review_factory ON entry_model_review(factory_code);
