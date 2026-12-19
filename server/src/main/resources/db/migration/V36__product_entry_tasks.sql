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
ALTER TABLE rspu_variant ADD COLUMN IF NOT EXISTS plan_evidence jsonb;
ALTER TABLE rspu_variant ADD COLUMN IF NOT EXISTS plan_preset_override jsonb;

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
