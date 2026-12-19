-- 既有变体均为普通单件，保持原三维判重。明确结构差异后才区分模块与整套。
ALTER TABLE rspu_variant ADD COLUMN IF NOT EXISTS variant_kind varchar(12) NOT NULL DEFAULT 'single'
    CHECK (variant_kind IN ('single','module','bundle'));
ALTER TABLE rspu_variant ADD COLUMN IF NOT EXISTS structure_label varchar(96);
ALTER TABLE rspu_variant ADD COLUMN IF NOT EXISTS direction_label varchar(48);
CREATE UNIQUE INDEX IF NOT EXISTS uk_variant_attrs_structured ON rspu_variant (
    rspu_id, COALESCE(size_code,size_text,''), COALESCE(color_code,color_text,''),
    COALESCE(material_code,material_text,''), variant_kind, COALESCE(structure_label,''), COALESCE(direction_label,'')
) WHERE deleted_at IS NULL;
DROP INDEX IF EXISTS uk_variant_attrs;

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
