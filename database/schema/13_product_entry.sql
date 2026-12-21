-- 统一录入。业务 ID 与来源行页分离，原文、用户修订和报价一起加密。
CREATE TABLE IF NOT EXISTS product_entry_task (
    task_id varchar(64) PRIMARY KEY,
    owner_id varchar(64) NOT NULL,
    source_kind varchar(16) NOT NULL,
    excel_batch_id varchar(64) UNIQUE REFERENCES excel_import_batch(batch_id),
    factory_code varchar(16) REFERENCES factory_master(factory_code),
    revision bigint NOT NULL DEFAULT 1,
    settings_cipher text NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_entry_owner ON product_entry_task(owner_id,updated_at DESC);

CREATE TABLE IF NOT EXISTS product_entry_draft (
    draft_id uuid PRIMARY KEY,
    task_id varchar(64) NOT NULL REFERENCES product_entry_task(task_id),
    source_rows integer[] NOT NULL,
    payload_cipher text NOT NULL,
    state varchar(16) NOT NULL CHECK (state IN ('ready','blocked','done','failed','excluded')),
    note text,
    target_id varchar(64) REFERENCES rspu_master(rspu_id),
    attempts integer NOT NULL DEFAULT 0,
    UNIQUE(task_id,source_rows),
    CHECK ((state='done') = (target_id IS NOT NULL))
);

-- 画册候选在联合任务内独占，撤销关联或放弃 Excel 草稿时释放未完成项。
ALTER TABLE product_entry_draft ADD COLUMN IF NOT EXISTS joined_by varchar(64) REFERENCES product_entry_task(task_id);
CREATE INDEX IF NOT EXISTS idx_entry_joined_by ON product_entry_draft(joined_by) WHERE joined_by IS NOT NULL;

CREATE TABLE IF NOT EXISTS product_entry_confirmation (
    token uuid PRIMARY KEY,
    task_id varchar(64) NOT NULL REFERENCES product_entry_task(task_id),
    revision bigint NOT NULL,
    selection uuid[] NOT NULL,
    snapshot_cipher text NOT NULL,
    expires_at timestamptz NOT NULL,
    request_id uuid,
    status varchar(16) NOT NULL DEFAULT 'preview',
    UNIQUE(task_id, request_id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_entry_active ON product_entry_confirmation(task_id) WHERE status='running';
CREATE TABLE IF NOT EXISTS product_entry_outcome (
    token uuid REFERENCES product_entry_confirmation(token),
    draft_id uuid REFERENCES product_entry_draft(draft_id),
    target_id varchar(64) REFERENCES rspu_master(rspu_id),
    note text,
    PRIMARY KEY(token,draft_id)
);

ALTER TABLE rspu_master ADD COLUMN IF NOT EXISTS series_id varchar(64);
ALTER TABLE rspu_master ADD COLUMN IF NOT EXISTS default_plan_preset jsonb;
-- 只对新版录入创建的商品启用含税出厂价倍率，历史商品保留目录售价。
ALTER TABLE rspu_master ADD COLUMN IF NOT EXISTS derived_pricing boolean NOT NULL DEFAULT false;


CREATE TABLE IF NOT EXISTS image_occurrence (
    occurrence_id uuid PRIMARY KEY,
    draft_id uuid NOT NULL REFERENCES product_entry_draft(draft_id),
    image_id varchar(64) NOT NULL REFERENCES image_assets(image_id),
    source_locator jsonb NOT NULL
);
CREATE TABLE IF NOT EXISTS product_image_binding (
    binding_id uuid PRIMARY KEY,
    image_id varchar(64) NOT NULL REFERENCES image_assets(image_id),
    rspu_id varchar(64) NOT NULL REFERENCES rspu_master(rspu_id),
    variant_id varchar(64),
    role varchar(20) NOT NULL CHECK(role IN ('style','variant','module','bundle','scene','dimension','factory')),
    is_primary boolean NOT NULL DEFAULT false,
    FOREIGN KEY(rspu_id,variant_id) REFERENCES rspu_variant(rspu_id,variant_id) DEFERRABLE INITIALLY DEFERRED,
    UNIQUE NULLS NOT DISTINCT(image_id,rspu_id,variant_id,role)
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_entry_main_image ON product_image_binding(rspu_id,coalesce(variant_id,'')) WHERE is_primary;

-- PDF 源文件、页图与原位图按任务内内容寻址。页码、绘制矩阵和文本另存加密任务。
CREATE TABLE IF NOT EXISTS entry_pdf_asset (
    asset_id uuid PRIMARY KEY,
    task_id varchar(64) NOT NULL REFERENCES product_entry_task(task_id) ON DELETE CASCADE,
    content_hash varchar(64) NOT NULL,
    kind varchar(12) NOT NULL CHECK (kind IN ('pdf','image')),
    payload bytea NOT NULL,
    detection_cipher text,
    UNIQUE(task_id,kind,content_hash)
);
ALTER TABLE product_image_binding DROP CONSTRAINT IF EXISTS product_image_binding_role_check;
ALTER TABLE product_image_binding ADD CONSTRAINT product_image_binding_role_check
    CHECK(role IN ('style','variant','module','bundle','scene','dimension','factory','detail'));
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
CREATE UNIQUE INDEX IF NOT EXISTS uk_supply_factory_variant ON rsku_supply(rsku_id,factory_code,variant_id);
CREATE TABLE IF NOT EXISTS supply_bundle (
    bundle_id uuid PRIMARY KEY,
    factory_code varchar(16) NOT NULL REFERENCES factory_master(factory_code),
    variant_id varchar(64) NOT NULL REFERENCES rspu_variant(variant_id),
    rsku_id varchar(64),
    pricing_mode varchar(12) NOT NULL CHECK (pricing_mode IN ('whole','components')),
    version integer NOT NULL DEFAULT 1,
    UNIQUE (bundle_id,factory_code),
    UNIQUE NULLS NOT DISTINCT (variant_id,factory_code,rsku_id),
    FOREIGN KEY (rsku_id,factory_code,variant_id) REFERENCES rsku_supply(rsku_id,factory_code,variant_id),
    CHECK ((pricing_mode='whole') = (rsku_id IS NOT NULL))
);
CREATE TABLE IF NOT EXISTS supply_bundle_item (
    bundle_id uuid NOT NULL,
    factory_code varchar(16) NOT NULL,
    position integer NOT NULL CHECK (position>=1),
    variant_id varchar(64) NOT NULL,
    rsku_id varchar(64) NOT NULL,
    quantity integer NOT NULL CHECK (quantity BETWEEN 1 AND 999),
    PRIMARY KEY (bundle_id,position),
    UNIQUE (bundle_id,rsku_id),
    FOREIGN KEY (bundle_id,factory_code) REFERENCES supply_bundle(bundle_id,factory_code) ON DELETE CASCADE,
    FOREIGN KEY (rsku_id,factory_code,variant_id) REFERENCES rsku_supply(rsku_id,factory_code,variant_id)
);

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
    corrected_model varchar(128),
    resolved_by varchar(64),
    resolved_at timestamptz,
    PRIMARY KEY(rspu_id,factory_code,raw_model)
);
CREATE INDEX IF NOT EXISTS idx_entry_review_factory ON entry_model_review(factory_code);

-- 公开目录筛选只读取换算后的起售价，避免在目录请求拼接成本取值 SQL。
CREATE OR REPLACE VIEW entry_catalog_sale AS
SELECT p.rspu_id, round(ps.min_factory_price * coalesce(pr.markup_multiplier,
    (SELECT nullif(trim(config_value),'')::numeric FROM sys_config WHERE config_key='pricing.markup.global'),2.5),2) AS sale_price
FROM rspu_master p
JOIN rspu_price_summary ps ON ps.rspu_id=p.rspu_id
LEFT JOIN pricing_rule pr ON pr.category_code=p.category_code
WHERE p.derived_pricing AND p.deleted_at IS NULL AND ps.min_factory_price > 0;

-- 仅保存单品临时原图、裁剪坐标和可选建议。正式图片在确认事务内创建。
CREATE TABLE IF NOT EXISTS entry_single_media (
    media_id uuid PRIMARY KEY,
    owner_id varchar(64) NOT NULL,
    content_hash varchar(64) NOT NULL,
    content_type varchar(32) NOT NULL,
    pixels bytea NOT NULL,
    locator jsonb NOT NULL,
    suggestion_cipher text,
    expires_at timestamptz NOT NULL DEFAULT now() + interval '30 days'
);
CREATE INDEX IF NOT EXISTS idx_single_media_expiry ON entry_single_media(expires_at);
CREATE INDEX IF NOT EXISTS idx_single_media_owner ON entry_single_media(owner_id, content_hash);
