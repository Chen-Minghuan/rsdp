-- RSDP 数据库重置脚本（PostgreSQL）
-- 用途：清空当前 rsdp 数据库并重新初始化表结构 + 种子数据
-- 执行方式：在 IDEA 数据库插件的 rsdp@localhost Console 中全选执行

-- 环境守卫：防止误在其他数据库执行
DO $$
BEGIN
    IF current_database() != 'rsdp' THEN
        RAISE EXCEPTION '此脚本只能在 rsdp 数据库中执行，当前数据库: %', current_database();
    END IF;
END $$;

-- =================== 1. 清理旧表 ===================
DROP VIEW IF EXISTS entry_catalog_sale;
DROP TABLE IF EXISTS entry_pdf_asset, entry_single_media, entry_model_review, entry_source_member, supply_bundle_item, supply_bundle, entry_file_factory, product_image_binding, image_occurrence, product_entry_outcome, product_entry_confirmation, product_entry_draft, product_entry_task CASCADE;
DROP TABLE IF EXISTS office_product_review_image CASCADE;
DROP TABLE IF EXISTS office_product_review_item CASCADE;
DROP TABLE IF EXISTS office_product_review_source CASCADE;
DROP TABLE IF EXISTS office_catalog_display_price CASCADE;
DROP TABLE IF EXISTS office_product_review CASCADE;
DROP TABLE IF EXISTS office_product_review_receipt CASCADE;
DROP TABLE IF EXISTS matching_feedback CASCADE;
DROP TABLE IF EXISTS product_style_match CASCADE;
DROP TABLE IF EXISTS style_element CASCADE;
DROP TABLE IF EXISTS style_matching_formula CASCADE;
DROP TABLE IF EXISTS style_case CASCADE;
DROP TABLE IF EXISTS ai_category_shadow_result CASCADE;
DROP TABLE IF EXISTS ai_field_review, ai_call_log CASCADE;
DROP TABLE IF EXISTS ai_recognition CASCADE;
DROP TABLE IF EXISTS product_image_embedding CASCADE;
DROP TABLE IF EXISTS image_assets CASCADE;
DROP TABLE IF EXISTS price_history CASCADE;
DROP TABLE IF EXISTS rspu_price_summary CASCADE;
DROP TABLE IF EXISTS rsku_supply CASCADE;
DROP TABLE IF EXISTS supplier_product_ref CASCADE;
DROP TABLE IF EXISTS excel_import_sensitive_value CASCADE;
DROP TABLE IF EXISTS excel_import_mapping_template CASCADE;
DROP TABLE IF EXISTS excel_import_attempt_item CASCADE;
DROP TABLE IF EXISTS excel_import_attempt CASCADE;
DROP TABLE IF EXISTS excel_import_product_group CASCADE;
DROP TABLE IF EXISTS excel_import_preview_revision CASCADE;
DROP TABLE IF EXISTS excel_import_row CASCADE;
DROP TABLE IF EXISTS factory_lead_time_rule CASCADE;
DROP TABLE IF EXISTS rspu_factory_mapping CASCADE;
DROP TABLE IF EXISTS factory_capacity_assessment CASCADE;
DROP TABLE IF EXISTS factory_variant_capacity CASCADE;
DROP TABLE IF EXISTS factory_warehouse CASCADE;
DROP TABLE IF EXISTS factory_level_capability CASCADE;
DROP TABLE IF EXISTS variant_code_counter CASCADE;
DROP TABLE IF EXISTS rspu_variant CASCADE;
DROP TABLE IF EXISTS rspu_relation CASCADE;
DROP TABLE IF EXISTS factory_master CASCADE;
DROP TABLE IF EXISTS rspu_scene CASCADE;
DROP TABLE IF EXISTS rspu_code_counter CASCADE;
DROP TABLE IF EXISTS rsku_code_counter CASCADE;
DROP TABLE IF EXISTS rspu_style CASCADE;
DROP TABLE IF EXISTS rspu_master CASCADE;
DROP TABLE IF EXISTS excel_import_batch CASCADE;
DROP TABLE IF EXISTS document_import_batch CASCADE;
DROP TABLE IF EXISTS async_task CASCADE;
DROP TABLE IF EXISTS audit_log CASCADE;
DROP TABLE IF EXISTS user_operator CASCADE;
DROP TABLE IF EXISTS knowledge_product_attribute CASCADE;
DROP TABLE IF EXISTS knowledge_product_type CASCADE;
DROP TABLE IF EXISTS category_dict CASCADE;
DROP TABLE IF EXISTS dict_alias CASCADE;
DROP TABLE IF EXISTS dict_unresolved_value CASCADE;
DROP TABLE IF EXISTS six_dim_schema CASCADE;
DROP TABLE IF EXISTS scheme_item CASCADE;
DROP TABLE IF EXISTS scheme CASCADE;
DROP TABLE IF EXISTS scheme_candidate CASCADE;
DROP TABLE IF EXISTS recommendation_score_config CASCADE;
DROP TABLE IF EXISTS designer_profile CASCADE;
DROP TABLE IF EXISTS product_collection_item CASCADE;
DROP TABLE IF EXISTS product_collection CASCADE;
DROP TABLE IF EXISTS user_favorite CASCADE;
DROP TABLE IF EXISTS favorite_folder CASCADE;
DROP TABLE IF EXISTS template_tag CASCADE;
DROP TABLE IF EXISTS platform_banner CASCADE;
DROP TABLE IF EXISTS platform_case CASCADE;
DROP TABLE IF EXISTS platform_content CASCADE;
DROP TABLE IF EXISTS platform_custom_dict CASCADE;
DROP TABLE IF EXISTS platform_customized CASCADE;
DROP TABLE IF EXISTS platform_lead CASCADE;
DROP TABLE IF EXISTS floor_plan_room CASCADE;
DROP TABLE IF EXISTS floor_plan_furniture CASCADE;
DROP TABLE IF EXISTS floor_plan_scene_revision CASCADE;
DROP TABLE IF EXISTS cad_analysis_feedback CASCADE;
DROP TABLE IF EXISTS floor_plan_analysis CASCADE;
DROP TABLE IF EXISTS project CASCADE;
DROP TABLE IF EXISTS design_order_item CASCADE;
DROP TABLE IF EXISTS design_order CASCADE;
DROP TABLE IF EXISTS order_no_counter CASCADE;
DROP TABLE IF EXISTS sys_config CASCADE;
DROP TABLE IF EXISTS pricing_rule CASCADE;
DROP TABLE IF EXISTS factory_product_capability CASCADE;
DROP TABLE IF EXISTS sys_user_factory CASCADE;
DROP TABLE IF EXISTS sys_user_role CASCADE;
DROP TABLE IF EXISTS sys_role_permission CASCADE;
DROP TABLE IF EXISTS sys_permission CASCADE;
DROP TABLE IF EXISTS sys_role CASCADE;
DROP TABLE IF EXISTS invite_record CASCADE;
DROP TABLE IF EXISTS member_group CASCADE;
DROP TABLE IF EXISTS company CASCADE;
DROP TABLE IF EXISTS sys_user CASCADE;

-- =================== 2. 创建字典表 ===================
CREATE TABLE IF NOT EXISTS category_dict (
    dict_type VARCHAR(32) NOT NULL,
    dict_code VARCHAR(32) NOT NULL,
    dict_name VARCHAR(64) NOT NULL,
    dict_name_en VARCHAR(64),
    parent_code VARCHAR(32),
    sort_order INTEGER,
    status VARCHAR(16) DEFAULT 'active',
    aliases TEXT,
    remark TEXT,
    image_id VARCHAR(64),
    PRIMARY KEY (dict_type, dict_code)
);

-- 六维标签维度定义表（V30）：品类 × A-F 维度键 → 标签/说明，替代前后端双写
CREATE TABLE IF NOT EXISTS six_dim_schema (
    id            BIGSERIAL PRIMARY KEY,
    category_code VARCHAR(16)  NOT NULL,
    dim_key       VARCHAR(4)   NOT NULL,
    label         VARCHAR(64)  NOT NULL,
    description   VARCHAR(255) NOT NULL DEFAULT '',
    sort_order    INTEGER      NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_six_dim_schema UNIQUE (category_code, dim_key)
);

-- =================== 3. 创建业务表 ===================

-- RSPU 设计原型主表（款式概念）
CREATE TABLE IF NOT EXISTS rspu_master (
    rspu_id VARCHAR(64) PRIMARY KEY,
    external_code VARCHAR(64),                       -- 外部编码（Excel/ERP 导入用）
    rspu_code VARCHAR(32),                             -- 业务编码，如 FS-MC-001-M（唯一性见 uk_rspu_code_alive 部分索引，V5）
    category_code VARCHAR(16) NOT NULL,
    category_path TEXT NOT NULL,
    positioning_label VARCHAR(64) NOT NULL,
    product_name VARCHAR(256),
    description TEXT,                                -- 长文本描述原文（Excel 导入材质解析/功能配置等，V18 并入）
    retail_price NUMERIC(14,2),                      -- 零售参考价（销售价/含税价，不加密，V18 并入）
    six_dim_tags JSONB,
    color_primary_name VARCHAR(64),
    color_primary_hsv JSONB,
    color_secondary VARCHAR(64),
    material_tags JSONB,
    fabric_tags JSONB DEFAULT '[]',
    scene_tags JSONB,
    reference_price_band VARCHAR(16),
    product_level VARCHAR(16),                     -- 产品档次：经济型/中端/高端/轻奢/豪华
    warranty_years INTEGER,
    key_specs JSONB,
    status VARCHAR(16) DEFAULT 'active',
    aesthetics_confidence VARCHAR(16),
    source_agent_version VARCHAR(64),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    deleted_at TIMESTAMPTZ,
    created_by VARCHAR(64),                        -- 录入人（sys_user.user_id，V3 增量并入；历史未知行留 NULL）
    manual_override_fields JSONB NOT NULL DEFAULT '{}'::jsonb,  -- 字段级人工修正权威标记（v3.3 §34.1，Flyway V14）
    CONSTRAINT ck_rspu_manual_override_fields_object
        CHECK (jsonb_typeof(manual_override_fields) = 'object')
);
-- 录入证据与 Office 商品命令的持久化回执。存量 V28 推断归属保留待核验。
ALTER TABLE rspu_master ADD COLUMN IF NOT EXISTS owner_verified BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE rspu_master ADD COLUMN IF NOT EXISTS source_channel VARCHAR(32);
ALTER TABLE rspu_master ADD COLUMN IF NOT EXISTS entry_provenance JSONB;
COMMENT ON COLUMN rspu_master.owner_verified IS '归属在后端建档时核验或经平台核证；V28 首报价回填仅作线索';
COMMENT ON COLUMN rspu_master.source_channel IS '首次建档渠道，后续编辑不改写';
COMMENT ON COLUMN rspu_master.entry_provenance IS '首次录入的可信主体和请求信息；仅授权接口可读';

CREATE TABLE IF NOT EXISTS office_catalog_receipt (
    factory_code VARCHAR(16) NOT NULL,
    workspace_id VARCHAR(64) NOT NULL,
    actor_id VARCHAR(64) NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    request_sha256 CHAR(64) NOT NULL,
    result_json JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (factory_code, workspace_id, actor_id, request_id)
);

COMMENT ON COLUMN rspu_master.manual_override_fields IS '字段级人工修正权威标记（§34.1）：JSON Pointer → {active, correctedBy, correctedAt, source}；Excel/AI/重试不得覆盖 active 字段';

-- RSPU 多风格关联表
CREATE TABLE IF NOT EXISTS rspu_style (
    rspu_id VARCHAR(64) NOT NULL,
    dict_type VARCHAR(32) NOT NULL DEFAULT 'style',
    style_code VARCHAR(32) NOT NULL,
    is_primary BOOLEAN DEFAULT FALSE,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (rspu_id, style_code),
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id),
    FOREIGN KEY (dict_type, style_code) REFERENCES category_dict(dict_type, dict_code)
);
-- 主风格唯一：每 RSPU 最多一条 is_primary = true（V15）
CREATE UNIQUE INDEX IF NOT EXISTS uk_rspu_style_primary ON rspu_style(rspu_id) WHERE is_primary = true;

-- RSPU 编码流水计数器
CREATE TABLE IF NOT EXISTS rspu_code_counter (
    category_code VARCHAR(16) NOT NULL,
    style_code VARCHAR(16) NOT NULL,
    sequence_value BIGINT NOT NULL DEFAULT 1,
    updated_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (category_code, style_code)
);

-- RSKU 编码流水计数器（V25 起维度为 rspu_code + factory_code，不再含材质）
CREATE TABLE IF NOT EXISTS rsku_code_counter (
    rspu_code VARCHAR(32) NOT NULL,
    factory_code VARCHAR(16) NOT NULL,
    sequence_value BIGINT NOT NULL DEFAULT 1,
    updated_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (rspu_code, factory_code)
);

-- RSPU 多场景关联表
CREATE TABLE IF NOT EXISTS rspu_scene (
    rspu_id VARCHAR(64) NOT NULL,
    dict_type VARCHAR(32) NOT NULL DEFAULT 'scene',
    scene_code VARCHAR(32) NOT NULL,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (rspu_id, scene_code),
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id),
    FOREIGN KEY (dict_type, scene_code) REFERENCES category_dict(dict_type, dict_code)
);

-- RSPU 变体表
-- 建议变体编码使用无业务含义顺序号，如 {rspu_id}-V001，避免尺寸/材质变化导致编码变更
-- 可读名称存入 display_name 字段，尺寸/材质等业务属性存入对应字段
CREATE TABLE IF NOT EXISTS rspu_variant (
    variant_id VARCHAR(64) PRIMARY KEY,            -- 建议格式：{rspu_id}-V001/V002，不嵌入尺寸/材质
    rspu_id VARCHAR(64) NOT NULL,
    display_name VARCHAR(128),                     -- 变体显示名称，如"兰卡沙发 2450mm A级布"
    variant_code VARCHAR(32),
    size_code VARCHAR(32),
    size_text VARCHAR(64),
    dimensions JSONB,
    color_code VARCHAR(32),
    color_text VARCHAR(64),
    material_code VARCHAR(32),
    material_text VARCHAR(128),
    material_mix JSONB,
    reference_price_band VARCHAR(16),
    product_level VARCHAR(8),
    status VARCHAR(16) DEFAULT 'active',
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    deleted_at TIMESTAMPTZ,
    quantity INTEGER,
    manual_override_fields JSONB NOT NULL DEFAULT '{}'::jsonb,  -- 字段级人工修正权威标记（v3.3 §34.1，Flyway V14）
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id),
    -- 组合候选键（v3.3 §15，Flyway V14）：支撑 rsku_supply 组合 FK
    CONSTRAINT uk_rspu_variant_rspu_variant UNIQUE (rspu_id, variant_id),
    CONSTRAINT ck_variant_manual_override_fields_object
        CHECK (jsonb_typeof(manual_override_fields) = 'object')
);
COMMENT ON COLUMN rspu_variant.quantity IS '数量/件数（Excel 导入时携带，可选）';
COMMENT ON COLUMN rspu_variant.manual_override_fields IS '字段级人工修正权威标记（§34.1），同 rspu_master.manual_override_fields';
ALTER TABLE rspu_variant ADD COLUMN IF NOT EXISTS retail_price NUMERIC(14,2);
COMMENT ON COLUMN rspu_variant.retail_price IS '变体独立销售价，空时沿用款式销售价';

-- 变体编码流水计数器（按 RSPU 维度生成变体顺序号）
CREATE TABLE IF NOT EXISTS variant_code_counter (
    rspu_id VARCHAR(64) NOT NULL,
    sequence_value BIGINT NOT NULL DEFAULT 1,
    updated_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (rspu_id),
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id)
);

-- 工厂档案表
CREATE TABLE IF NOT EXISTS factory_master (
    factory_code VARCHAR(16) PRIMARY KEY,
    factory_name VARCHAR(128) NOT NULL,
    factory_level VARCHAR(8) NOT NULL,
    home_commercial_tag VARCHAR(16),
    certification JSONB,
    engineering_cases JSONB,
    region VARCHAR(64),
    address TEXT,
    contact_person VARCHAR(64),
    contact_phone VARCHAR(32),
    first_audit_date DATE,
    next_visit_date DATE,
    notes TEXT,
    -- 规模信息
    factory_area DECIMAL(10,2),
    employee_count INTEGER,
    monthly_capacity INTEGER,
    founded_year INTEGER,
    -- 设备清单
    equipment_list JSONB,
    -- 原料来源
    frame_wood VARCHAR(32),
    sponge_supplier VARCHAR(128),
    leather_fabric_source VARCHAR(128),
    hardware_supplier VARCHAR(128),
    -- 品质控制
    qc_items JSONB,
    qc_staff_count INTEGER,
    -- 物流信息
    shipping_from VARCHAR(128),
    logistics_methods JSONB,
    default_packaging JSONB,
    -- 验厂信息
    auditor_signature VARCHAR(64),
    -- 工厂图片
    factory_images JSONB,
    capacity_tier_score DECIMAL(5,2),                -- 最新综合评分
    last_assessment_period VARCHAR(16),              -- 最近评估周期
    last_assessment_date DATE,                       -- 最近评估日期
    import_batch_source VARCHAR(32),                 -- 首次来源导入批次
    source_type VARCHAR(16) DEFAULT 'manual',        -- manual/excel_import/api_sync
    status VARCHAR(16) DEFAULT 'active',
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    deleted_at TIMESTAMPTZ
);

COMMENT ON COLUMN factory_master.factory_level IS '工厂层级: S级战略厂/A级核心厂/B级合作厂/C级备选厂，由 capacity_tier_score 自动计算或手动指定';

-- 工厂能力等级表
CREATE TABLE IF NOT EXISTS factory_level_capability (
    id BIGSERIAL PRIMARY KEY,
    factory_code VARCHAR(16) NOT NULL,
    level_code VARCHAR(8) NOT NULL,
    is_primary BOOLEAN DEFAULT FALSE,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (factory_code) REFERENCES factory_master(factory_code),
    UNIQUE (factory_code, level_code)
);
-- 主等级唯一：每工厂最多一条 is_primary = true（V15）
CREATE UNIQUE INDEX IF NOT EXISTS uk_factory_level_capability_primary
    ON factory_level_capability(factory_code) WHERE is_primary = true;
-- idx_factory_level_capability_factory 已于 V41 删除：UNIQUE(factory_code, level_code) 左前缀，冗余

-- 工厂仓库表
CREATE TABLE IF NOT EXISTS factory_warehouse (
    warehouse_id VARCHAR(64) PRIMARY KEY,
    factory_code VARCHAR(16) NOT NULL,
    warehouse_name VARCHAR(128),
    province VARCHAR(64),
    city VARCHAR(64),
    district VARCHAR(64),
    address TEXT,
    contact_person VARCHAR(64),
    contact_phone VARCHAR(32),
    is_default BOOLEAN DEFAULT FALSE,
    status VARCHAR(16) DEFAULT 'active',
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    FOREIGN KEY (factory_code) REFERENCES factory_master(factory_code)
);
-- 组合候选键（V15）：支撑归属一致组合外键（工厂不得使用他厂仓库）
CREATE UNIQUE INDEX IF NOT EXISTS uk_factory_warehouse_factory_warehouse
    ON factory_warehouse(factory_code, warehouse_id);
-- 默认仓库唯一：每工厂最多一条 is_default = true（V15）
CREATE UNIQUE INDEX IF NOT EXISTS uk_factory_warehouse_default
    ON factory_warehouse(factory_code) WHERE is_default = true;

-- RSPU-工厂多对多关联表（V2 新增）
CREATE TABLE IF NOT EXISTS rspu_factory_mapping (
    mapping_id BIGSERIAL PRIMARY KEY,
    rspu_id VARCHAR(64) NOT NULL,
    factory_code VARCHAR(16) NOT NULL,
    is_primary BOOLEAN DEFAULT FALSE,
    shipping_warehouse_id VARCHAR(64),
    moq INTEGER,
    base_lead_time_days INTEGER,
    status VARCHAR(16) DEFAULT 'active',
    notes TEXT,
    created_by VARCHAR(64),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id),
    FOREIGN KEY (factory_code) REFERENCES factory_master(factory_code),
    -- 归属一致（V15）：工厂不得使用他厂仓库
    CONSTRAINT fk_rspu_factory_mapping_factory_warehouse
        FOREIGN KEY (factory_code, shipping_warehouse_id)
        REFERENCES factory_warehouse(factory_code, warehouse_id),
    UNIQUE (rspu_id, factory_code)
);
CREATE INDEX IF NOT EXISTS idx_rspu_factory_mapping_rspu ON rspu_factory_mapping(rspu_id, status);
CREATE INDEX IF NOT EXISTS idx_rspu_factory_mapping_factory ON rspu_factory_mapping(factory_code, status);
CREATE INDEX IF NOT EXISTS idx_rspu_factory_mapping_warehouse ON rspu_factory_mapping(shipping_warehouse_id);
CREATE UNIQUE INDEX IF NOT EXISTS uk_rspu_factory_mapping_primary ON rspu_factory_mapping(rspu_id) WHERE is_primary = true;

-- 工厂交期规则表（V2 新增）
CREATE TABLE IF NOT EXISTS factory_lead_time_rule (
    rule_id BIGSERIAL PRIMARY KEY,
    factory_code VARCHAR(16) NOT NULL,
    category_code VARCHAR(16),
    material_grade_code VARCHAR(32),
    process_type VARCHAR(32) DEFAULT 'standard',
    base_days INTEGER NOT NULL DEFAULT 30,
    batch_size_threshold INTEGER,
    batch_extra_days INTEGER DEFAULT 0,
    material_switch_extra_days INTEGER DEFAULT 0,
    priority INTEGER DEFAULT 100,
    status VARCHAR(16) DEFAULT 'active',
    notes TEXT,
    created_by VARCHAR(64),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    FOREIGN KEY (factory_code) REFERENCES factory_master(factory_code)
);
CREATE INDEX IF NOT EXISTS idx_lead_time_rule_factory ON factory_lead_time_rule(factory_code, status);
-- 通配规则唯一约束（V41）：category_code/material_grade_code 可空（NULL=通配），
-- NULLS NOT DISTINCT（PG 15+）让 NULL 参与判重，替代原行内 UNIQUE（NULL 互不相等导致通配规则可重复）
CREATE UNIQUE INDEX IF NOT EXISTS uk_lead_time_rule_match_v2
    ON factory_lead_time_rule (factory_code, category_code, material_grade_code, process_type)
    NULLS NOT DISTINCT;

-- RSKU 供应单元子表
-- v3.3 P0-D（Flyway V14）：Identity = (variant_id, factory_code, supplier_configuration_key)；
-- variant_id NOT NULL + 组合 FK（§32.2/§33）；supplier_configuration_key 无 DEFAULT，Java 侧显式写入（§34）
CREATE TABLE IF NOT EXISTS rsku_supply (
    rsku_id VARCHAR(64) PRIMARY KEY,
    rsku_code VARCHAR(64),                             -- 业务编码，如 FS-MC-001-M-A004-PE-001（唯一性见 uk_rsku_code_alive 部分索引，V5）
    rspu_id VARCHAR(64) NOT NULL,
    variant_id VARCHAR(64) NOT NULL,
    factory_code VARCHAR(16) NOT NULL,
    factory_sku VARCHAR(64),
    factory_price TEXT,
    price_band VARCHAR(16),
    product_level VARCHAR(8),
    material_code VARCHAR(32),
    material_description TEXT,
    lead_time_days INTEGER,
    moq INTEGER,
    warranty_years INTEGER,
    shipping_from VARCHAR(128),
    shipping_warehouse_id VARCHAR(64),
    diff_notes TEXT,
    quote_confidence VARCHAR(16),
    price_updated DATE,
    status VARCHAR(16) NOT NULL DEFAULT 'active',
    currency_code VARCHAR(8) NOT NULL DEFAULT 'CNY',
    tax_included BOOLEAN,
    quote_date DATE,
    effective_from DATE,
    effective_to DATE,
    supplier_material_grade_code VARCHAR(64),
    supplier_material_grade_text VARCHAR(128),
    supplier_configuration_key VARCHAR(192) NOT NULL,
    supplier_configuration_normalizer_version VARCHAR(64) NOT NULL,
    source_batch_id VARCHAR(64),
    source_row_id BIGINT,
    quote_version INTEGER NOT NULL DEFAULT 1,
    manual_override_fields JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    deleted_at TIMESTAMPTZ,
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id),
    CONSTRAINT fk_rsku_rspu_variant
        FOREIGN KEY (rspu_id, variant_id)
        REFERENCES rspu_variant(rspu_id, variant_id)
        ON DELETE RESTRICT DEFERRABLE INITIALLY IMMEDIATE,
    FOREIGN KEY (factory_code) REFERENCES factory_master(factory_code),
    -- 归属一致（V15）：工厂不得使用他厂仓库
    CONSTRAINT fk_rsku_supply_factory_warehouse
        FOREIGN KEY (factory_code, shipping_warehouse_id)
        REFERENCES factory_warehouse(factory_code, warehouse_id),
    CONSTRAINT ck_rsku_moq_positive
        CHECK (moq IS NULL OR moq > 0),
    CONSTRAINT ck_rsku_effective_date
        CHECK (
            effective_from IS NULL
            OR effective_to IS NULL
            OR effective_to >= effective_from
        ),
    CONSTRAINT ck_rsku_quote_version_positive
        CHECK (quote_version > 0),
    CONSTRAINT ck_rsku_status
        CHECK (
            status IS NOT NULL
            AND status IN ('active', 'inactive', 'expired', 'suspended', 'discontinued')
        ),
    CONSTRAINT ck_rsku_manual_override_fields_object
        CHECK (jsonb_typeof(manual_override_fields) = 'object')
);

-- 价格历史表
CREATE TABLE IF NOT EXISTS price_history (
    history_id BIGSERIAL PRIMARY KEY,
    rsku_id VARCHAR(64) NOT NULL,
    old_price TEXT,
    new_price TEXT,
    changed_by VARCHAR(64),
    change_reason TEXT,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (rsku_id) REFERENCES rsku_supply(rsku_id)
);

-- 图片资源表
CREATE TABLE IF NOT EXISTS image_assets (
    image_id VARCHAR(64) PRIMARY KEY,
    rspu_id VARCHAR(64),
    variant_id VARCHAR(64),
    rsku_id VARCHAR(64),
    image_type VARCHAR(32) NOT NULL,
    storage_path TEXT NOT NULL,
    storage_url TEXT,
    file_size BIGINT,
    width INTEGER,
    height INTEGER,
    format VARCHAR(16),
    is_primary BOOLEAN DEFAULT FALSE,
    ai_processed BOOLEAN DEFAULT FALSE,
    content_hash VARCHAR(64),
    content_revision BIGINT NOT NULL DEFAULT 1,
    uploaded_by VARCHAR(64),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id),
    FOREIGN KEY (variant_id) REFERENCES rspu_variant(variant_id),
    -- 归属层级一致（V15）：variant_id 非空时 rspu_id 必须等于变体所属产品
    CONSTRAINT fk_image_assets_rspu_variant
        FOREIGN KEY (rspu_id, variant_id) REFERENCES rspu_variant(rspu_id, variant_id)
        DEFERRABLE INITIALLY IMMEDIATE,
    FOREIGN KEY (rsku_id) REFERENCES rsku_supply(rsku_id)
);

-- RSPU 关系表
CREATE TABLE IF NOT EXISTS rspu_relation (
    relation_id VARCHAR(64) PRIMARY KEY,
    anchor_rspu_id VARCHAR(64) NOT NULL,
    related_rspu_id VARCHAR(64) NOT NULL,
    relation_type VARCHAR(16) NOT NULL,
    reason TEXT,
    sort_order INTEGER DEFAULT 0,
    status VARCHAR(16) DEFAULT 'active',
    created_by VARCHAR(64),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    deleted_at TIMESTAMPTZ,
    FOREIGN KEY (anchor_rspu_id) REFERENCES rspu_master(rspu_id),
    FOREIGN KEY (related_rspu_id) REFERENCES rspu_master(rspu_id)
);
CREATE INDEX IF NOT EXISTS idx_rspu_relation_anchor ON rspu_relation(anchor_rspu_id, relation_type, status);
CREATE INDEX IF NOT EXISTS idx_rspu_relation_related ON rspu_relation(related_rspu_id, relation_type, status);

-- RSPU 疑似同款配对表（V4，决策点②共享主档模型配套：向量同款检测命中落结构化记录，
-- 供合并工具候选队列与闭环追踪）
CREATE TABLE IF NOT EXISTS rspu_duplicate_suspect (
    suspect_id BIGSERIAL PRIMARY KEY,
    rspu_id VARCHAR(64) NOT NULL,                    -- 被标存疑的新品
    matched_rspu_id VARCHAR(64) NOT NULL,            -- 召回命中的疑似同款
    similarity NUMERIC(5,4) NOT NULL,                -- 向量相似度（0~1）
    status VARCHAR(16) DEFAULT 'pending',            -- pending / merged / dismissed
    resolved_by VARCHAR(64),                         -- 处理人（合并/排除操作人 username）
    resolved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (rspu_id, matched_rspu_id),
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id),
    FOREIGN KEY (matched_rspu_id) REFERENCES rspu_master(rspu_id)
);
CREATE INDEX IF NOT EXISTS idx_rspu_dup_suspect_status ON rspu_duplicate_suspect(status, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_rspu_dup_suspect_matched ON rspu_duplicate_suspect(matched_rspu_id);

-- AI 识别记录表
-- 只保存用量和业务标识，不存请求体、响应体、请求头或供应商错误原文。
CREATE TABLE IF NOT EXISTS ai_call_log (
    call_id BIGSERIAL PRIMARY KEY,
    started_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    task_id TEXT,
    rspu_id TEXT,
    batch_id TEXT,
    factory_code TEXT,
    category_code TEXT,
    source TEXT NOT NULL,
    operation TEXT NOT NULL,
    model TEXT NOT NULL,
    attempt INTEGER NOT NULL DEFAULT 0,
    status TEXT NOT NULL CHECK (status IN ('running','success','failed','blocked')),
    duration_ms BIGINT,
    http_status INTEGER,
    input_tokens BIGINT,
    output_tokens BIGINT,
    total_tokens BIGINT,
    image_count BIGINT,
    estimated_cny NUMERIC(18,8),
    actual_cny NUMERIC(18,8)
);
CREATE INDEX IF NOT EXISTS idx_ai_call_time ON ai_call_log(started_at DESC);
CREATE INDEX IF NOT EXISTS idx_ai_call_product ON ai_call_log(rspu_id, started_at DESC);
CREATE INDEX IF NOT EXISTS idx_ai_call_batch ON ai_call_log(batch_id, started_at DESC);

-- 一项人工校对针对一份建议的一个字段，和是否采纳相互独立。
CREATE TABLE IF NOT EXISTS ai_field_review (
    task_id TEXT NOT NULL,
    rspu_id TEXT NOT NULL,
    category_code TEXT NOT NULL,
    model TEXT NOT NULL,
    field_name TEXT NOT NULL,
    verdict TEXT NOT NULL CHECK (verdict IN ('correct','incorrect','corrected')),
    reviewer TEXT NOT NULL,
    reviewed_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (task_id, field_name)
);
CREATE INDEX IF NOT EXISTS idx_ai_field_product ON ai_field_review(rspu_id);

CREATE TABLE IF NOT EXISTS ai_recognition (
    recognition_id VARCHAR(64) PRIMARY KEY,
    image_id VARCHAR(64),
    rspu_id VARCHAR(64),
    task_id VARCHAR(64),
    model_name VARCHAR(64),
    recognition_type VARCHAR(16),
    endpoint TEXT,
    input_data JSONB,
    output_data JSONB,
    parsed_style VARCHAR(64),
    parsed_six_dim JSONB,
    parsed_color_hsv JSONB,
    parsed_scene_tags JSONB,
    parsed_ocr JSONB,
    confidence VARCHAR(16),
    processing_time_ms INTEGER,
    status VARCHAR(16),
    error_message TEXT,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (image_id) REFERENCES image_assets(image_id),
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id)
);

-- 搭配方案主表
CREATE TABLE IF NOT EXISTS scheme (
    scheme_id VARCHAR(64) PRIMARY KEY,
    scheme_name VARCHAR(128) NOT NULL,
    room_type VARCHAR(32),
    budget_limit DECIMAL(18, 2),
    total_price DECIMAL(18, 2),
    factory_count INTEGER,
    max_lead_time_days INTEGER,
    item_count INTEGER,
    status VARCHAR(16) DEFAULT 'active',
    project_id VARCHAR(64),
    is_template BOOLEAN NOT NULL DEFAULT false,
    template_tags TEXT,
    analysis_id VARCHAR(64),
    canvas_layout JSONB,        -- 画布布局（搭配画布，V41 并入）
    share_enabled BOOLEAN NOT NULL DEFAULT false,  -- 方案分享开关（V42 并入）
    share_expire_at TIMESTAMPTZ,  -- 方案分享过期时间（V42 并入，NULL=永久有效）
    created_by VARCHAR(64),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    deleted_at TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS idx_scheme_created_by ON scheme(created_by, status);
CREATE INDEX IF NOT EXISTS idx_scheme_status_created ON scheme(status, created_at DESC) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_scheme_project ON scheme(project_id) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_scheme_template ON scheme(is_template) WHERE is_template = true AND deleted_at IS NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uk_scheme_name_user_active
    ON scheme(scheme_name, created_by)
    WHERE project_id IS NULL AND status = 'active' AND deleted_at IS NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uk_scheme_name_project_active
    ON scheme(scheme_name, project_id)
    WHERE project_id IS NOT NULL AND status = 'active' AND deleted_at IS NULL;

-- 搭配方案项表
CREATE TABLE IF NOT EXISTS scheme_item (
    scheme_item_id BIGSERIAL PRIMARY KEY,
    scheme_id VARCHAR(64) NOT NULL,
    rspu_id VARCHAR(64) NOT NULL,
    rsku_id VARCHAR(64) NOT NULL,
    factory_code VARCHAR(16) NOT NULL,
    factory_price TEXT,
    lead_time_days INTEGER,
    moq INTEGER,
    quantity INTEGER DEFAULT 1,
    sort_order INTEGER DEFAULT 0,
    space_tag VARCHAR(32),
    floor_plan_room_id VARCHAR(64),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    FOREIGN KEY (scheme_id) REFERENCES scheme(scheme_id),
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id),
    FOREIGN KEY (rsku_id) REFERENCES rsku_supply(rsku_id),
    FOREIGN KEY (factory_code) REFERENCES factory_master(factory_code)
);
CREATE INDEX IF NOT EXISTS idx_scheme_item_scheme ON scheme_item(scheme_id);
CREATE INDEX IF NOT EXISTS idx_scheme_item_scheme_sort ON scheme_item(scheme_id, sort_order, scheme_item_id) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_scheme_item_rspu ON scheme_item(rspu_id);

-- 异步任务表
CREATE TABLE IF NOT EXISTS async_task (
    task_id VARCHAR(64) PRIMARY KEY,
    task_type VARCHAR(32) NOT NULL,
    status VARCHAR(16) DEFAULT 'pending',
    progress INTEGER DEFAULT 0,
    input_data JSONB,
    result_data JSONB,
    error_message TEXT,
    created_by VARCHAR(64),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMPTZ,
    idempotency_key VARCHAR(128)                    -- 副作用幂等键（v3.3 §50.3，Flyway V14 追加）
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_async_task_type_idempotency
ON async_task(task_type, idempotency_key)
WHERE idempotency_key IS NOT NULL;
COMMENT ON COLUMN async_task.idempotency_key IS '副作用幂等键（v3.3 §50.3）：Worker 崩溃重试/重复 enqueue 不重复建任务；excel_import 任务键为 excel-import-attempt:<attemptId>';

-- 户型图分析批次表（V36 并入：一次上传一条）
CREATE TABLE IF NOT EXISTS floor_plan_analysis (
    analysis_id      VARCHAR(64) PRIMARY KEY,
    image_id         VARCHAR(64),
    status           VARCHAR(16) NOT NULL DEFAULT 'pending',
    task_id          VARCHAR(64),
    raw_result       JSONB,
    confirmed_rooms  JSONB,
    scale_ratio      DECIMAL(10,4),
    source           VARCHAR(16) NOT NULL DEFAULT 'admin',
    error_message    TEXT,
    created_by       VARCHAR(64),
    created_at       TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at       TIMESTAMPTZ,
    deleted_at       TIMESTAMPTZ,
    preview_image_id VARCHAR(64),
    project_id       VARCHAR(64),
    source_name      VARCHAR(128),
    quality_issues   JSONB,
    active_analysis_revision  INTEGER,
    working_analysis_revision INTEGER,
    latest_analysis_revision  INTEGER,
    cad_object_key     VARCHAR(256),
    input_mode       VARCHAR(16) NOT NULL DEFAULT 'image',
    layout_json      JSONB,
    layout_revision  BIGINT NOT NULL DEFAULT 0,
    FOREIGN KEY (image_id) REFERENCES image_assets(image_id),
    FOREIGN KEY (preview_image_id) REFERENCES image_assets(image_id)
);
CREATE INDEX IF NOT EXISTS idx_fpa_created_by ON floor_plan_analysis(created_by, created_at) WHERE deleted_at IS NULL;
COMMENT ON COLUMN floor_plan_analysis.preview_image_id IS 'CAD 解析生成的规范 PNG 预览（与房间 polygon 共用 drawingBounds）；视觉识别通道为空';
COMMENT ON COLUMN floor_plan_analysis.project_id IS '归属项目（可空：官网匿名/未归属）；FK 见 cross_domain_fk.sql';
COMMENT ON COLUMN floor_plan_analysis.source_name IS '户型名称/备注（如"滨江华府 3-2-1 东边套"），历史列表辨识用';
COMMENT ON COLUMN floor_plan_analysis.quality_issues IS '解析质量提示数组（由 raw_result 冗余提升，落库时写入，支持过滤/统计）';
COMMENT ON COLUMN floor_plan_analysis.active_analysis_revision IS '当前业务正式使用的 Scene Revision（仅 Scene Activation 切换）';
COMMENT ON COLUMN floor_plan_analysis.working_analysis_revision IS '当前正在编辑/确认的工作 Revision，可空';
COMMENT ON COLUMN floor_plan_analysis.latest_analysis_revision IS '已创建的最大 Revision 序号';
COMMENT ON COLUMN floor_plan_analysis.cad_object_key IS 'CAD 原文件存储对象键（target-scene 切换重解析读取用；视觉通道为空）';
COMMENT ON COLUMN floor_plan_analysis.input_mode IS '户型输入模式：image/pdf/cad/manual';
COMMENT ON COLUMN floor_plan_analysis.layout_json IS 'manual 手画布局草稿：画布、空间组成块和主布置区';
COMMENT ON COLUMN floor_plan_analysis.layout_revision IS '手画布局乐观锁版本，每次成功保存递增';
CREATE INDEX IF NOT EXISTS idx_fpa_project ON floor_plan_analysis(project_id, created_at DESC) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_fpa_created ON floor_plan_analysis(created_at DESC) WHERE deleted_at IS NULL;

-- 户型图空间识别明细表（V36 并入；V11 扩 label/polygon/centroid/geometry_source 支持 CAD 几何落库）
CREATE TABLE IF NOT EXISTS floor_plan_room (
    room_id          VARCHAR(64) PRIMARY KEY,
    analysis_id      VARCHAR(64) NOT NULL,
    room_type        VARCHAR(32) NOT NULL,
    bbox             JSONB,
    width_mm         INTEGER,
    depth_mm         INTEGER,
    area_m2          DECIMAL(8,2),
    dimension_source VARCHAR(16),
    dimension_confidence VARCHAR(8) DEFAULT 'low',
    dimension_text   VARCHAR(128),
    sort_order       INTEGER DEFAULT 0,
    deleted_at       TIMESTAMPTZ,
    created_at       TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at       TIMESTAMPTZ,
    label            VARCHAR(128),
    polygon          JSONB,
    centroid         JSONB,
    geometry_source  VARCHAR(32),
    analysis_revision INTEGER NOT NULL DEFAULT 1,
    confirmation_status VARCHAR(16) NOT NULL DEFAULT 'AUTO',
    shape_parts      JSONB,
    placement_zone   JSONB,
    FOREIGN KEY (analysis_id) REFERENCES floor_plan_analysis(analysis_id)
);
COMMENT ON COLUMN floor_plan_room.label IS '空间标签原文（CAD 通道落库；未命名空间为"未命名空间 N"）';
COMMENT ON COLUMN floor_plan_room.polygon IS '房间外环顶点，毫米坐标 [[x,y],...]，CAD 解析通道落库';
COMMENT ON COLUMN floor_plan_room.centroid IS '房间质心 {"x":..,"y":..}（毫米），CAD 解析通道落库';
COMMENT ON COLUMN floor_plan_room.geometry_source IS '几何来源：ai_vision / cad_geometry / manual_geometry';
COMMENT ON COLUMN floor_plan_room.analysis_revision IS '所属 Scene Revision（逻辑键 analysis_id + analysis_revision + room_id）';
COMMENT ON COLUMN floor_plan_room.confirmation_status IS '确认状态：AUTO（自动识别未确认）/ CONFIRMED（已人工确认）';
COMMENT ON COLUMN floor_plan_room.shape_parts IS 'manual_geometry 可编辑矩形组成块；polygon 为其派生并集';
COMMENT ON COLUMN floor_plan_room.placement_zone IS '主布置矩形，必须完全包含在空间 polygon 内';
CREATE INDEX IF NOT EXISTS idx_fpr_analysis ON floor_plan_room(analysis_id) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_fpr_analysis_revision ON floor_plan_room(analysis_id, analysis_revision) WHERE deleted_at IS NULL;

-- Scene Revision 头表（V20，设计文档 V1.2.3 §8.4.4）
CREATE TABLE IF NOT EXISTS floor_plan_scene_revision (
    analysis_id              VARCHAR(64) NOT NULL,
    analysis_revision        INTEGER NOT NULL,
    parent_analysis_revision INTEGER,
    revision_trigger         VARCHAR(32) NOT NULL,
    target_scene_id          VARCHAR(128),
    parse_status             VARCHAR(16),
    revision_status          VARCHAR(24) NOT NULL DEFAULT 'PROCESSING',
    room_revision            INTEGER NOT NULL DEFAULT 1,
    furniture_revision       INTEGER NOT NULL DEFAULT 1,
    room_submit_base         INTEGER,
    room_submit_hash         VARCHAR(64),
    furniture_submit_base    INTEGER,
    furniture_submit_hash    VARCHAR(64),
    parser_version           VARCHAR(64),
    parser_config_hash       VARCHAR(64),
    source_profile_version   VARCHAR(64),
    scene_version            VARCHAR(16),
    unit_resolution          JSONB,
    raw_result               JSONB,
    preview_image_id         VARCHAR(64),
    quality_issues           JSONB,
    target_scene_candidates  JSONB,
    drawing_bounds           JSONB,
    preview_bounds           JSONB,
    created_by               VARCHAR(64),
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    ready_at                 TIMESTAMPTZ,
    confirmed_at             TIMESTAMPTZ,
    activated_at             TIMESTAMPTZ,
    activated_by             VARCHAR(64),
    PRIMARY KEY (analysis_id, analysis_revision),
    FOREIGN KEY (analysis_id) REFERENCES floor_plan_analysis(analysis_id),
    FOREIGN KEY (preview_image_id) REFERENCES image_assets(image_id)
);
COMMENT ON TABLE floor_plan_scene_revision IS '户型 Scene Revision 头表：每个 Analysis Revision 的自动解析快照/指针/对象乐观版本（设计文档 V1.2.3 §8.4.4）';
COMMENT ON COLUMN floor_plan_scene_revision.raw_result IS '本 Revision 不可变自动解析快照（READY 后冻结；不含预览 pngBase64）';
COMMENT ON COLUMN floor_plan_scene_revision.revision_trigger IS 'Revision 来源：INITIAL_PARSE/TARGET_SCENE_SWITCH/MANUAL_EDIT/REPARSE/LEGACY_IMPORT';

-- Revision scoped 家具对象表（V20）
CREATE TABLE IF NOT EXISTS floor_plan_furniture (
    furniture_id           VARCHAR(64) PRIMARY KEY,
    analysis_id            VARCHAR(64) NOT NULL,
    analysis_revision      INTEGER NOT NULL,
    source_kind            VARCHAR(16),
    category               VARCHAR(16),
    semantic_label         VARCHAR(128),
    room_id                VARCHAR(64),
    block_name             VARCHAR(255),
    source_handles         JSONB,
    insert_path            JSONB,
    position               JSONB,
    rotation_deg           NUMERIC(9,2),
    footprint_polygon      JSONB,
    geometry_width_mm      INTEGER,
    geometry_depth_mm      INTEGER,
    annotated_width_mm     INTEGER,
    annotated_depth_mm     INTEGER,
    effective_width_mm     INTEGER,
    effective_depth_mm     INTEGER,
    height_mm              INTEGER,
    dimension_source       VARCHAR(32),
    semantic_source        VARCHAR(32),
    evidence               JSONB,
    quality_flags          JSONB,
    detection_confidence   VARCHAR(8),
    category_confidence    VARCHAR(8),
    confirmation_status    VARCHAR(16) NOT NULL DEFAULT 'AUTO',
    matched_from_object_id VARCHAR(64),
    derived_from_ids       JSONB,
    sort_order             INTEGER NOT NULL DEFAULT 0,
    created_by             VARCHAR(64),
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ,
    deleted_at             TIMESTAMPTZ,
    candidate_status      VARCHAR(16) NOT NULL DEFAULT 'VALID',
    geometry_fingerprint  VARCHAR(16),
    duplicate_group_id    VARCHAR(16),
    duplicate_status      VARCHAR(16),
    duplicate_count       INTEGER,
    vision_group_id       VARCHAR(16),
    vision_confidence     NUMERIC(4,3),
    FOREIGN KEY (analysis_id) REFERENCES floor_plan_analysis(analysis_id)
);
COMMENT ON COLUMN floor_plan_furniture.candidate_status IS 'P1-A 候选清洗状态：VALID / REJECTED（尺寸或几何无效，仅标记不删除）';
COMMENT ON COLUMN floor_plan_furniture.geometry_fingerprint IS 'P1 块定义几何指纹（局部坐标量化哈希），匿名块名碰撞防护';
COMMENT ON COLUMN floor_plan_furniture.duplicate_group_id IS 'P1-B 去重组 ID（同块+同几何+同旋转+同位置网格的多实例成组）';
COMMENT ON COLUMN floor_plan_furniture.duplicate_status IS 'P1-B 组内角色：PRIMARY（代表）/ DUPLICATE（重复副本，抑制展示不删除）';
COMMENT ON COLUMN floor_plan_furniture.duplicate_count IS 'P1-B 组内实例总数';
COMMENT ON COLUMN floor_plan_furniture.vision_group_id IS 'P1-C 视觉语义分组 ID（同块+同尺寸+同指纹，共享一次视觉识别回填全部实例）';
COMMENT ON COLUMN floor_plan_furniture.vision_confidence IS 'P1-C 视觉语义识别置信度（0~1，qwen3-vl-plus 返回）';
COMMENT ON TABLE floor_plan_furniture IS '户型 Scene 家具对象表（Revision scoped；逻辑键 analysis_id + analysis_revision + furniture_id）';
CREATE INDEX IF NOT EXISTS idx_fpf_analysis_revision ON floor_plan_furniture(analysis_id, analysis_revision) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_fpf_analysis_revision_id ON floor_plan_furniture(analysis_id, analysis_revision, furniture_id);
CREATE INDEX IF NOT EXISTS idx_fpf_vision_group ON floor_plan_furniture(analysis_id, analysis_revision, vision_group_id) WHERE deleted_at IS NULL;

-- CAD 分析反馈表（V20，Recognition Diff）
CREATE TABLE IF NOT EXISTS cad_analysis_feedback (
    feedback_id       VARCHAR(64) PRIMARY KEY,
    analysis_id       VARCHAR(64) NOT NULL,
    analysis_revision INTEGER NOT NULL,
    parser_version    VARCHAR(64),
    object_type       VARCHAR(16) NOT NULL,
    object_id         VARCHAR(64),
    field_name        VARCHAR(64),
    predicted_value   TEXT,
    confirmed_value   TEXT,
    feedback_type     VARCHAR(24) NOT NULL,
    detail            JSONB,
    created_by        VARCHAR(64),
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE cad_analysis_feedback IS 'CAD 分析人工校正 Diff 反馈（ADD/DELETE/UPDATE/SPLIT/MERGE），算法改进材料';
CREATE INDEX IF NOT EXISTS idx_caf_analysis_revision ON cad_analysis_feedback(analysis_id, analysis_revision);

-- Excel AI 辅助导入批次表
create table if not exists office_product_review (
    review_id uuid primary key,
    workspace_id varchar(64) not null,
    batch_id uuid not null,
    actor_id varchar(64) not null,
    actor_name varchar(255) not null,
    request_hash varchar(64) not null,
    created_at timestamptz not null default now(),
    unique (workspace_id, batch_id)
);

create table if not exists office_product_review_item (
    item_id uuid primary key,
    review_id uuid not null references office_product_review(review_id),
    office_product_id uuid not null,
    source_revision integer not null check (source_revision > 0),
    snapshot jsonb not null,
    state varchar(16) not null check (state in ('PENDING','ACCEPTED','DECLINED','SUPERSEDED')),
    reviewer_id varchar(64),
    reviewed_at timestamptz,
    reason text,
    rspu_id varchar(64) references rspu_master(rspu_id),
    unique (review_id, office_product_id)
);
create index if not exists idx_office_review_item_product on office_product_review_item(office_product_id, source_revision);
create index if not exists idx_office_review_created on office_product_review(created_at desc, review_id);

create table if not exists office_product_review_image (
    item_id uuid not null references office_product_review_item(item_id),
    image_id uuid not null,
    media_type varchar(32) not null,
    content bytea not null,
    primary key (item_id, image_id)
);

create table if not exists office_product_review_source (
    workspace_id varchar(64) not null,
    office_product_id uuid not null,
    latest_revision integer not null check (latest_revision > 0),
    rspu_id varchar(64) references rspu_master(rspu_id),
    managed boolean not null default false,
    factory_code varchar(16),
    factory_model varchar(64),
    variant_mapping jsonb not null default '{}'::jsonb,
    image_mapping jsonb not null default '{}'::jsonb,
    primary key (workspace_id, office_product_id)
);
create index if not exists idx_office_review_source_model
    on office_product_review_source(factory_code, factory_model) where rspu_id is not null;

create table if not exists office_product_review_receipt (
    review_id uuid primary key,
    workspace_id varchar(64) not null,
    batch_id uuid not null,
    actor_id varchar(64) not null,
    request_hash varchar(64) not null,
    completed_at timestamptz not null,
    purged_at timestamptz not null default now(),
    decisions jsonb not null check (jsonb_typeof(decisions) = 'array'),
    unique (workspace_id, batch_id)
);
create index if not exists idx_office_review_receipt_decisions
    on office_product_review_receipt using gin (decisions jsonb_path_ops);

create table if not exists office_catalog_display_price (
    workspace_id varchar(64) not null,
    variant_id varchar(64) not null references rspu_variant(variant_id) on delete cascade,
    amount numeric(12,2) not null check (amount > 0),
    primary key (workspace_id, variant_id)
);

CREATE TABLE IF NOT EXISTS excel_import_batch (
    batch_id VARCHAR(64) PRIMARY KEY,
    file_name VARCHAR(255) NOT NULL,
    storage_path VARCHAR(512),                      -- 原始 Excel 文件存储路径
    status VARCHAR(20) DEFAULT 'pending',
    total_rows INT DEFAULT 0,
    success_count INT DEFAULT 0,
    failed_count INT DEFAULT 0,
    column_mapping JSONB,
    preview_rows JSONB,
    price_columns JSONB,
    failures JSONB,
    factory_code VARCHAR(16),
    factory_name VARCHAR(128),
    shipping_warehouse_id VARCHAR(64),
    shipping_from VARCHAR(128),
    default_lead_time_days INTEGER,
    default_moq INTEGER,
    category_hint VARCHAR(16),
    header_row_count INTEGER DEFAULT 2,
    data_start_row INTEGER DEFAULT 3,
    import_note TEXT,
    sheet_index INT NOT NULL DEFAULT 0,                 -- 多 Sheet 文件批次解析的工作表索引（V18 并入）
    processed_at TIMESTAMPTZ,
    created_by VARCHAR(64),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    -- P0-B1 Immutable Preview Snapshot / Revision（v3.3 §45，Flyway V14 追加，列顺序与 ALTER 一致）
    preview_revision BIGINT,                            -- 当前最新 Preview Revision 指针
    mapping_hash VARCHAR(64),                           -- 当前 mapping 哈希（§47.1.4）
    normalizer_version VARCHAR(64),                     -- 当前 Normalizer 版本
    confirmed_revision BIGINT,                          -- 已确认 Revision 指针（Confirm 语义 P0-B3 收口）
    confirmed_by VARCHAR(64),
    confirmed_at TIMESTAMPTZ,
    import_policy JSONB,                                -- 导入 Policy UI 草稿（§45/§47.1.5）
    retention_hold BOOLEAN NOT NULL DEFAULT FALSE,      -- 审计/争议保留标记（§44），GC 必须跳过
    snapshot_archive_summary JSONB NOT NULL DEFAULT '{}'::jsonb,  -- 过期归档非敏感摘要（§44/§45），仅受限 GC 函数写入
    header_signature VARCHAR(64)                      -- 表头指纹（V26 映射模板直导）
    -- 外键在 sys_user 表创建后通过 ALTER TABLE 添加；
    -- preview_revision / confirmed_revision 的指针 FK 在 excel_import_preview_revision 建表后追加
);

ALTER TABLE excel_import_batch ADD COLUMN IF NOT EXISTS office_workspace_id VARCHAR(64);
ALTER TABLE excel_import_batch ADD COLUMN IF NOT EXISTS office_actor_id VARCHAR(64);
ALTER TABLE excel_import_batch ADD COLUMN IF NOT EXISTS office_actor_name VARCHAR(128);
CREATE INDEX IF NOT EXISTS idx_excel_import_batch_status ON excel_import_batch(status);
CREATE INDEX IF NOT EXISTS idx_import_batch_stale ON excel_import_batch(updated_at) WHERE status = 'importing';
CREATE INDEX IF NOT EXISTS idx_excel_import_batch_created_by ON excel_import_batch(created_by);

-- Excel 导入映射模板（V26 并入：标准模板直导，表头指纹命中跳过 AI 映射）
CREATE TABLE IF NOT EXISTS excel_import_mapping_template (
    template_id VARCHAR(64) PRIMARY KEY,
    template_name VARCHAR(128) NOT NULL,
    header_signature VARCHAR(64) NOT NULL,
    column_mapping JSONB NOT NULL,
    price_column_roles JSONB,
    created_by VARCHAR(64),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_import_mapping_template_signature
    ON excel_import_mapping_template(header_signature);
CREATE INDEX IF NOT EXISTS idx_excel_import_batch_factory ON excel_import_batch(factory_code);

-- Excel 行级导入记录表（V2 新增）
CREATE TABLE IF NOT EXISTS excel_import_row (
    row_id BIGSERIAL PRIMARY KEY,
    batch_id VARCHAR(64) NOT NULL,
    excel_row_number INTEGER NOT NULL,
    row_type VARCHAR(32) NOT NULL,
    parent_row_id BIGINT,
    raw_data JSONB NOT NULL,
    mapped_fields JSONB,
    selected_price_columns JSONB,
    status VARCHAR(16) DEFAULT 'pending',
    processing_stage VARCHAR(32),
    generated_rspu_id VARCHAR(64),
    generated_variant_id VARCHAR(64),
    generated_rsku_ids JSONB,
    failure_reason TEXT,
    failure_stage VARCHAR(32),
    extracted_image_count INTEGER DEFAULT 0,
    image_asset_ids JSONB,
    override_image_asset_ids JSONB,
    ai_task_id VARCHAR(64),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    FOREIGN KEY (batch_id) REFERENCES excel_import_batch(batch_id),
    FOREIGN KEY (parent_row_id) REFERENCES excel_import_row(row_id),
    FOREIGN KEY (generated_rspu_id) REFERENCES rspu_master(rspu_id),
    FOREIGN KEY (generated_variant_id) REFERENCES rspu_variant(variant_id),
    UNIQUE (batch_id, excel_row_number)
);
CREATE INDEX IF NOT EXISTS idx_import_row_batch ON excel_import_row(batch_id, status);
CREATE INDEX IF NOT EXISTS idx_import_row_type ON excel_import_row(batch_id, row_type);
CREATE INDEX IF NOT EXISTS idx_import_row_rspu ON excel_import_row(generated_rspu_id);
CREATE INDEX IF NOT EXISTS idx_import_row_parent ON excel_import_row(parent_row_id);

-- 文档（PDF）导入批次表（阶段 3.1：PDF 导入异步批次化）
-- 提交即返回 batchId，批处理复用 async_task 体系（task_type=document_import）异步执行；
-- 行级/页级明细收敛在 JSONB 字段（failures/page_results），不新建行表
CREATE TABLE IF NOT EXISTS document_import_batch (
    batch_id VARCHAR(64) PRIMARY KEY,
    file_name VARCHAR(255) NOT NULL,
    storage_path VARCHAR(512),                       -- 原始 PDF 文件存储路径（MinIO/本地磁盘）
    status VARCHAR(20) DEFAULT 'pending',            -- pending/processing/done/partial_success/failed
    total_pages INT DEFAULT 0,
    processed_pages INT DEFAULT 0,                   -- 已处理页数（前端进度轮询）
    product_pages INT DEFAULT 0,
    detected_products INT DEFAULT 0,
    success_count INT DEFAULT 0,
    fail_count INT DEFAULT 0,
    skip_count INT DEFAULT 0,                        -- 图片 contentHash 查重命中跳过建档数
    failures JSONB,                                  -- [{pageIndex, reason}]，含"已存在跳过"明细
    page_results JSONB,                              -- [{pageIndex, pageType, productCount, status}]
    task_ids JSONB,                                  -- 建档 product_entry 任务 ID（与 rspu_ids 一一对应，供前端继续轮询）
    rspu_ids JSONB,
    category_hint VARCHAR(16),
    error_message TEXT,
    created_by VARCHAR(64),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ
    -- created_by 外键在 sys_user 表创建后通过 ALTER TABLE 添加
);
CREATE INDEX IF NOT EXISTS idx_document_import_batch_status ON document_import_batch(status);
CREATE INDEX IF NOT EXISTS idx_document_import_batch_created_by ON document_import_batch(created_by);

-- 供应商商品引用表（v3.3 设计文档 §6，Flyway V14；external_code 迁移 Phase 1 Expand）

CREATE TABLE IF NOT EXISTS supplier_product_ref (
    ref_id BIGSERIAL PRIMARY KEY,

    rspu_id VARCHAR(64) NOT NULL,
    factory_code VARCHAR(16) NOT NULL,

    source_namespace VARCHAR(64) NOT NULL DEFAULT 'default',
    first_seen_source_system VARCHAR(64),
    last_seen_source_system VARCHAR(64),

    source_product_code VARCHAR(128) NOT NULL,
    normalized_source_product_code VARCHAR(128) NOT NULL,
    code_normalizer_version VARCHAR(64) NOT NULL,
    source_product_name VARCHAR(256),

    first_import_batch_id VARCHAR(64),
    last_import_batch_id VARCHAR(64),

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_supplier_product_ref_rspu
        FOREIGN KEY (rspu_id)
        REFERENCES rspu_master(rspu_id)
        ON DELETE RESTRICT,

    CONSTRAINT fk_supplier_product_ref_factory
        FOREIGN KEY (factory_code)
        REFERENCES factory_master(factory_code)
        ON DELETE RESTRICT,

    CONSTRAINT fk_supplier_product_ref_first_batch
        FOREIGN KEY (first_import_batch_id)
        REFERENCES excel_import_batch(batch_id)
        ON DELETE SET NULL,

    CONSTRAINT fk_supplier_product_ref_last_batch
        FOREIGN KEY (last_import_batch_id)
        REFERENCES excel_import_batch(batch_id)
        ON DELETE SET NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_supplier_product_ref
ON supplier_product_ref (
    factory_code,
    source_namespace,
    normalized_source_product_code
);

CREATE INDEX IF NOT EXISTS idx_supplier_product_ref_rspu
ON supplier_product_ref(rspu_id);

COMMENT ON TABLE supplier_product_ref IS '供应商商品引用：工厂命名空间内商品编码到 RSPU 的历史可追溯身份映射（v3.3 §6）';
COMMENT ON COLUMN supplier_product_ref.source_namespace IS '供应商编码命名空间，参与 Identity；本期默认 default，禁止用传输渠道（excel/manual/erp-api）充当 namespace';
COMMENT ON COLUMN supplier_product_ref.first_seen_source_system IS '首次进入系统的来源系统（仅 provenance，不参与 Identity）';
COMMENT ON COLUMN supplier_product_ref.last_seen_source_system IS '最近进入系统的来源系统（仅 provenance，不参与 Identity）';
COMMENT ON COLUMN supplier_product_ref.normalized_source_product_code IS '归一化供应商商品编码，参与唯一键 (factory_code, source_namespace, normalized_source_product_code)';
COMMENT ON COLUMN supplier_product_ref.code_normalizer_version IS '归一化算法版本（v3.3 §7；版本演进须受控迁移，原子更新 normalized_source_product_code + code_normalizer_version）';
-- ============================================================
-- P0-B1：Immutable Preview Snapshot / Revision / Optimistic Lock 底座（Flyway V14）
-- ============================================================

-- Excel 导入 Preview Snapshot Header（v3.3 §20.1）
-- per-sheet（batch）边界的不可变 Revision 元数据；只允许 INSERT 新 Revision（§46）；
-- 应用层 Repository 不暴露 UPDATE / DELETE（§20.1）；生产库 Runtime Role REVOKE + 受限 GC 函数属 §85.2 门禁运维项
CREATE TABLE IF NOT EXISTS excel_import_preview_revision (
    batch_id VARCHAR(64) NOT NULL,
    preview_revision BIGINT NOT NULL,

    source_sheet_index INTEGER NOT NULL,
    source_sheet_name VARCHAR(256),

    category_mode VARCHAR(16),
    category_hint VARCHAR(16),
    candidate_category_codes JSONB NOT NULL DEFAULT '[]'::jsonb,

    mapping_hash VARCHAR(64) NOT NULL,
    normalizer_version VARCHAR(64) NOT NULL,

    hash_version SMALLINT NOT NULL DEFAULT 1,
    snapshot_hash VARCHAR(64) NOT NULL,

    created_by VARCHAR(64),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT pk_import_preview_revision
        PRIMARY KEY(batch_id, preview_revision),

    CONSTRAINT fk_import_preview_revision_batch
        FOREIGN KEY(batch_id)
        REFERENCES excel_import_batch(batch_id)
        ON DELETE CASCADE,

    CONSTRAINT ck_import_preview_category_mode
        CHECK (category_mode IS NULL OR category_mode IN ('SINGLE', 'MIXED')),

    CONSTRAINT ck_import_preview_category_candidates
        CHECK (jsonb_typeof(candidate_category_codes) = 'array'),

    CONSTRAINT ck_import_preview_hash_version
        CHECK (hash_version > 0),

    CONSTRAINT ck_import_preview_category_policy
        CHECK (
            category_mode IS NULL
            OR (
                category_mode = 'SINGLE'
                AND category_hint IS NOT NULL
                AND jsonb_array_length(candidate_category_codes) = 0
            )
            OR (
                category_mode = 'MIXED'
                AND category_hint IS NULL
                AND jsonb_array_length(candidate_category_codes) >= 2
            )
        )
);

COMMENT ON TABLE excel_import_preview_revision IS 'Excel 导入 Preview Snapshot Header（v3.3 §20.1）：per-sheet（batch）边界的不可变 Revision 元数据，固化品类策略 / mapping_hash / normalizer_version / snapshot_hash；只允许 INSERT 新 Revision';
COMMENT ON COLUMN excel_import_preview_revision.preview_revision IS 'Revision 号，batch 内单调递增（§46：任何 Preview 编辑 +1），与 batch_id 复合主键';
COMMENT ON COLUMN excel_import_preview_revision.snapshot_hash IS '对 §47.1.3 SnapshotHashMaterial 的 SHA-256；Material 排除自身与 created_at/created_by，包含按 product_group_key 排序的全部 payload_hash';
COMMENT ON COLUMN excel_import_preview_revision.hash_version IS 'Canonical Hash 协议版本（§47.1.6），协议变更必须升级版本，不得静默改变历史 Hash';

-- Excel 导入 Preview 产品聚合输入（v3.3 §21）：immutable input
-- 执行期状态 / 计数 / Checkpoint / 结果摘要归 §49.2 excel_import_attempt_item（P0-F），本表禁止 runtime 字段（§21.1）
CREATE TABLE IF NOT EXISTS excel_import_product_group (
    group_id VARCHAR(64) PRIMARY KEY,

    batch_id VARCHAR(64) NOT NULL,
    preview_revision BIGINT NOT NULL,

    product_group_key VARCHAR(256) NOT NULL,

    normalized_payload JSONB NOT NULL,

    payload_hash_version SMALLINT NOT NULL DEFAULT 1,
    payload_hash VARCHAR(64) NOT NULL,

    normalizer_version VARCHAR(64) NOT NULL,
    mapping_hash VARCHAR(64) NOT NULL,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_import_product_group_revision
        FOREIGN KEY(batch_id, preview_revision)
        REFERENCES excel_import_preview_revision(batch_id, preview_revision)
        ON DELETE CASCADE,

    CONSTRAINT uk_import_product_group_revision_key
        UNIQUE(batch_id, preview_revision, product_group_key),

    CONSTRAINT uk_import_product_group_revision_id
        UNIQUE(batch_id, preview_revision, group_id),

    CONSTRAINT ck_import_product_group_payload_hash_version
        CHECK(payload_hash_version > 0)
);

COMMENT ON TABLE excel_import_product_group IS 'Excel 导入 Preview 产品聚合输入（v3.3 §21）：某 Revision 下「这个逻辑产品被确认成什么标准化数据」的不可变输入；执行期状态/计数/Checkpoint 归 excel_import_attempt_item（P0-F），本表禁止 runtime 字段';
COMMENT ON COLUMN excel_import_product_group.normalized_payload IS '非敏感/普通级别的标准化数据；采购成本等敏感值只允许以 Sensitive Ref 出现（§24.2 excel_import_sensitive_value，B2/B3 落地）';
COMMENT ON COLUMN excel_import_product_group.payload_hash IS '对 §47.1.2 PayloadHashMaterial 的 SHA-256：payload_hash_version + canonical(payload) + 按 value_path 排序的敏感值 HMAC 条目';

-- excel_import_batch 指针列 COMMENT（§45）
COMMENT ON COLUMN excel_import_batch.preview_revision IS '当前最新 Preview Revision 指针（§45）；真正的不可变策略/版本/哈希在 excel_import_preview_revision';
COMMENT ON COLUMN excel_import_batch.confirmed_revision IS '已确认 Revision 指针（§45）；Confirm 语义在 P0-B3 收口';
COMMENT ON COLUMN excel_import_batch.import_policy IS '导入 Policy 的 UI 草稿（§45/§47.1.5）；执行期不可变 policy_payload/policy_hash 归 excel_import_attempt（P0-F）';
COMMENT ON COLUMN excel_import_batch.retention_hold IS '审计/争议保留标记（§44）：true 时 GC 必须跳过整个 batch，解除须记审计日志';
COMMENT ON COLUMN excel_import_batch.snapshot_archive_summary IS '快照超保留期后的非敏感审计摘要（§44/§45），只能由受限 GC 函数写入；活跃指针为 NULL 且摘要存在时 Confirm/Import 返回 410 snapshot_expired';

-- 指针完整性：有值时必须引用同一 Batch 下真实存在的 Snapshot Revision（§45）
ALTER TABLE excel_import_batch
    DROP CONSTRAINT IF EXISTS fk_excel_import_batch_current_revision;
ALTER TABLE excel_import_batch
    ADD CONSTRAINT fk_excel_import_batch_current_revision
    FOREIGN KEY(batch_id, preview_revision)
    REFERENCES excel_import_preview_revision(batch_id, preview_revision);

ALTER TABLE excel_import_batch
    DROP CONSTRAINT IF EXISTS fk_excel_import_batch_confirmed_revision;
ALTER TABLE excel_import_batch
    ADD CONSTRAINT fk_excel_import_batch_confirmed_revision
    FOREIGN KEY(batch_id, confirmed_revision)
    REFERENCES excel_import_preview_revision(batch_id, preview_revision);
-- ============================================================
-- P0-B2：敏感 Preview 值表（v3.3 §24.2，Flyway V14）
-- ============================================================
CREATE TABLE IF NOT EXISTS excel_import_sensitive_value (
    sensitive_value_id VARCHAR(64) PRIMARY KEY,

    batch_id VARCHAR(64) NOT NULL,
    preview_revision BIGINT NOT NULL,

    group_id VARCHAR(64),

    value_path VARCHAR(512) NOT NULL,

    ciphertext TEXT NOT NULL,
    encryption_key_version INTEGER NOT NULL,

    value_hmac VARCHAR(64) NOT NULL,
    hmac_key_version INTEGER NOT NULL,

    data_classification VARCHAR(32) NOT NULL,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    retention_until TIMESTAMPTZ NOT NULL,

    CONSTRAINT fk_import_sensitive_revision
        FOREIGN KEY(batch_id, preview_revision)
        REFERENCES excel_import_preview_revision(batch_id, preview_revision)
        ON DELETE CASCADE,

    CONSTRAINT fk_import_sensitive_group_revision
        FOREIGN KEY(batch_id, preview_revision, group_id)
        REFERENCES excel_import_product_group(batch_id, preview_revision, group_id)
        ON DELETE CASCADE,

    CONSTRAINT ck_import_sensitive_owner
        CHECK (group_id IS NOT NULL),

    CONSTRAINT ck_import_sensitive_key_version
        CHECK (
            encryption_key_version > 0
            AND hmac_key_version > 0
        )
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_import_sensitive_group_path
ON excel_import_sensitive_value(batch_id, preview_revision, group_id, value_path)
WHERE group_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_import_sensitive_revision
ON excel_import_sensitive_value(batch_id, preview_revision);

COMMENT ON TABLE excel_import_sensitive_value IS '敏感 Preview 值（v3.3 §24.2）：采购成本等敏感值的密文 + HMAC 存储，normalized_payload 中只出现 Sensitive Ref';
COMMENT ON COLUMN excel_import_sensitive_value.value_path IS '敏感值在 payload 中的路径（PayloadHashMaterial 敏感值条目的排序键，§47.1.2）';
COMMENT ON COLUMN excel_import_sensitive_value.value_hmac IS 'HMAC-SHA-256(secret, canonicalSensitiveValue)（§47.1.7）：同一业务值重新加密不造成 Hash 漂移';
COMMENT ON COLUMN excel_import_sensitive_value.retention_until IS '保留期截止（§44）；超期由受限 GC 函数随整个未 hold batch 的快照一并清理';
-- ============================================================
-- P0-F：Import Attempt 执行内核（v3.3 §48-§50，Flyway V14）
-- ============================================================

-- ============================================================
-- 1. §49 excel_import_attempt
-- ============================================================
CREATE TABLE IF NOT EXISTS excel_import_attempt (
    attempt_id VARCHAR(64) PRIMARY KEY,

    batch_id VARCHAR(64) NOT NULL,
    preview_revision BIGINT NOT NULL,

    policy_schema_version SMALLINT NOT NULL DEFAULT 1,
    policy_payload JSONB NOT NULL,
    policy_hash_version SMALLINT NOT NULL DEFAULT 1,
    policy_hash VARCHAR(64) NOT NULL,

    status VARCHAR(16) NOT NULL,
    outcome VARCHAR(32),
    result_summary JSONB NOT NULL DEFAULT '{}'::jsonb,

    task_id VARCHAR(64),

    retry_count INTEGER NOT NULL DEFAULT 0,

    lease_owner VARCHAR(128),
    last_heartbeat_at TIMESTAMPTZ,
    lease_expires_at TIMESTAMPTZ,

    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,

    created_by VARCHAR(64),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    error_code VARCHAR(64),
    error_message TEXT,

    CONSTRAINT fk_import_attempt_revision
        FOREIGN KEY(batch_id, preview_revision)
        REFERENCES excel_import_preview_revision(batch_id, preview_revision)
        ON DELETE RESTRICT,

    CONSTRAINT uk_import_attempt
        UNIQUE(batch_id, preview_revision, policy_hash_version, policy_hash),

    CONSTRAINT uk_import_attempt_revision_id
        UNIQUE(attempt_id, batch_id, preview_revision),

    CONSTRAINT ck_import_attempt_status
        CHECK(status IN ('pending', 'running', 'done', 'failed')),

    CONSTRAINT ck_import_attempt_retry_count
        CHECK(retry_count >= 0),

    CONSTRAINT ck_import_attempt_policy_schema_version
        CHECK(policy_schema_version > 0),

    CONSTRAINT ck_import_attempt_policy_payload
        CHECK(jsonb_typeof(policy_payload) = 'object'),

    CONSTRAINT ck_import_attempt_policy_hash_version
        CHECK(policy_hash_version > 0),

    CONSTRAINT ck_import_attempt_outcome
        CHECK(
            (status = 'done'
                AND outcome IS NOT NULL
                AND outcome IN ('success', 'partial_success', 'business_rejected'))
            OR (status <> 'done' AND outcome IS NULL)
        ),

    CONSTRAINT ck_import_attempt_result_summary
        CHECK(jsonb_typeof(result_summary) = 'object')
);

CREATE INDEX IF NOT EXISTS idx_import_attempt_running_lease
ON excel_import_attempt(status, lease_expires_at)
WHERE status = 'running';

COMMENT ON TABLE excel_import_attempt IS 'Import Attempt（v3.3 §49）：对某一 immutable Preview Revision 使用某一 Import Policy 的一次逻辑执行；policy_payload/policy_hash INSERT 后不可更改，Worker/Recovery 只读本表的 Policy Snapshot（excel_import_batch.import_policy 只是 UI 草稿）';
COMMENT ON COLUMN excel_import_attempt.policy_payload IS '默认值已完整物化的不可变 Policy 正文（§47.1.5 policy_schema_version=1 全字段契约）';
COMMENT ON COLUMN excel_import_attempt.policy_hash IS 'policy_hash_version + policy_schema_version + canonical(policy_payload) 的 SHA-256（§47.1.5）';
COMMENT ON COLUMN excel_import_attempt.outcome IS 'Attempt 业务终态（§49.2.3）：success / partial_success / business_rejected；仅 status=done 时非空（ck_import_attempt_outcome）';
COMMENT ON COLUMN excel_import_attempt.result_summary IS 'done 时同事务物化的结果摘要（§49.2.3）：各终态 Group 计数、Variant/Quote 成功失败计数与结果定位信息，done Replay 原样返回';
COMMENT ON COLUMN excel_import_attempt.lease_owner IS '当前执行 Worker 标识（§49.1）；running + lease_expires_at < now() 时 Recovery 可重新抢占';

-- ============================================================
-- 2. §49.2 excel_import_attempt_item（Runtime 结果与恢复 Checkpoint 唯一载体）
-- ============================================================
CREATE TABLE IF NOT EXISTS excel_import_attempt_item (
    attempt_id VARCHAR(64) NOT NULL,

    batch_id VARCHAR(64) NOT NULL,
    preview_revision BIGINT NOT NULL,
    group_id VARCHAR(64) NOT NULL,

    status VARCHAR(16) NOT NULL DEFAULT 'pending',
    checkpoint VARCHAR(32),

    variant_success_count INTEGER NOT NULL DEFAULT 0,
    variant_failed_count INTEGER NOT NULL DEFAULT 0,
    quote_success_count INTEGER NOT NULL DEFAULT 0,
    quote_failed_count INTEGER NOT NULL DEFAULT 0,

    result_summary JSONB,

    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    PRIMARY KEY(attempt_id, group_id),

    CONSTRAINT fk_import_attempt_item_attempt
        FOREIGN KEY(attempt_id, batch_id, preview_revision)
        REFERENCES excel_import_attempt(attempt_id, batch_id, preview_revision)
        ON DELETE CASCADE,

    CONSTRAINT fk_import_attempt_item_group
        FOREIGN KEY(batch_id, preview_revision, group_id)
        REFERENCES excel_import_product_group(batch_id, preview_revision, group_id)
        ON DELETE RESTRICT,

    CONSTRAINT ck_import_attempt_item_status
        CHECK(
            status IN (
                'pending',
                'running',
                'imported',
                'partial',
                'rejected',
                'failed',
                'skipped'
            )
        ),

    CONSTRAINT ck_import_attempt_item_counts
        CHECK(
            variant_success_count >= 0
            AND variant_failed_count >= 0
            AND quote_success_count >= 0
            AND quote_failed_count >= 0
        )
);

CREATE INDEX IF NOT EXISTS idx_import_attempt_item_status
ON excel_import_attempt_item(attempt_id, status);

CREATE INDEX IF NOT EXISTS idx_import_attempt_item_group
ON excel_import_attempt_item(batch_id, preview_revision, group_id);

COMMENT ON TABLE excel_import_attempt_item IS 'Import AttemptItem（v3.3 §49.2）：一次 Attempt 内一个 ProductGroup 的 Runtime 结果与恢复 Checkpoint；终态 imported/partial/rejected/skipped 与领域写入同一事务落地（§31/§50.2），failed 为可重试技术失败';
COMMENT ON COLUMN excel_import_attempt_item.checkpoint IS '当前 Group 的可恢复执行阶段（§49.2.2：validated/identity_resolved/persisting/committed）；「已完成」判定只依赖 status 终态';


-- 审计日志表
CREATE TABLE IF NOT EXISTS audit_log (
    id BIGSERIAL PRIMARY KEY,
    table_name VARCHAR(64) NOT NULL,
    record_id VARCHAR(64) NOT NULL,
    action VARCHAR(64) NOT NULL,
    old_value JSONB,
    new_value JSONB,
    operator VARCHAR(64),
    ip_address VARCHAR(64),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP
);

-- 二级产品类型知识层（与 RSPU/业务编码解耦）
CREATE TABLE IF NOT EXISTS knowledge_product_type (
    type_code VARCHAR(64) PRIMARY KEY,
    type_name VARCHAR(64) NOT NULL,
    business_category_code VARCHAR(16) NOT NULL,
    schema_category_code VARCHAR(16) NOT NULL,
    parent_type_code VARCHAR(64),
    aliases JSONB NOT NULL DEFAULT '[]'::jsonb,
    room_tags JSONB NOT NULL DEFAULT '[]'::jsonb,
    description TEXT,
    sort_order INTEGER NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'active',
    knowledge_version VARCHAR(16) NOT NULL DEFAULT '1.0',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_product_type_parent FOREIGN KEY (parent_type_code) REFERENCES knowledge_product_type(type_code)
);
CREATE INDEX IF NOT EXISTS idx_product_type_business_category
    ON knowledge_product_type(business_category_code, status, sort_order);
CREATE INDEX IF NOT EXISTS idx_product_type_schema_category
    ON knowledge_product_type(schema_category_code, status);

-- 产品属性定义知识层：只定义语义、值类型及 RSPU/VARIANT/RSKU 归属，不保存产品属性值
ALTER TABLE rspu_master ADD COLUMN IF NOT EXISTS product_type_code VARCHAR(64)
    REFERENCES knowledge_product_type(type_code);
-- 统一录入。业务 ID 与来源行页分离，原文、用户修订和报价一起加密。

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



CREATE TABLE IF NOT EXISTS knowledge_six_dim_profile (
    profile_code VARCHAR(64) NOT NULL,
    product_type_code VARCHAR(64) NOT NULL REFERENCES knowledge_product_type(type_code),
    profile_name VARCHAR(64) NOT NULL,
    dims JSONB NOT NULL,
    layout_note TEXT NOT NULL,
    PRIMARY KEY (product_type_code, profile_code),
    CONSTRAINT chk_six_dim_profile_dims CHECK (jsonb_typeof(dims) = 'object')
);

CREATE TABLE IF NOT EXISTS knowledge_product_attribute (
    attribute_id VARCHAR(96) PRIMARY KEY,
    attribute_code VARCHAR(64) NOT NULL,
    attribute_name VARCHAR(64) NOT NULL,
    category_dict_type VARCHAR(32) NOT NULL DEFAULT 'category',
    category_code VARCHAR(16),
    product_type_code VARCHAR(64),
    value_layer VARCHAR(16) NOT NULL,
    value_type VARCHAR(16) NOT NULL,
    unit VARCHAR(16),
    enum_options JSONB NOT NULL DEFAULT '[]'::jsonb,
    aliases JSONB NOT NULL DEFAULT '[]'::jsonb,
    description TEXT NOT NULL,
    ai_extractable BOOLEAN NOT NULL DEFAULT FALSE,
    required_level VARCHAR(16) NOT NULL DEFAULT 'optional',
    sort_order INTEGER NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'active',
    knowledge_version VARCHAR(16) NOT NULL DEFAULT '1.0',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_product_attribute_product_type
        FOREIGN KEY (product_type_code) REFERENCES knowledge_product_type(type_code),
    CONSTRAINT fk_product_attribute_category
        FOREIGN KEY (category_dict_type, category_code) REFERENCES category_dict(dict_type, dict_code),
    CONSTRAINT chk_product_attribute_scope
        CHECK (category_code IS NULL OR product_type_code IS NULL),
    CONSTRAINT chk_product_attribute_layer
        CHECK (value_layer IN ('RSPU', 'VARIANT', 'RSKU')),
    CONSTRAINT chk_product_attribute_value_type
        CHECK (value_type IN ('text', 'integer', 'decimal', 'boolean', 'enum', 'multi_enum')),
    CONSTRAINT chk_product_attribute_required_level
        CHECK (required_level IN ('optional', 'recommended', 'required'))
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_product_attribute_scope_code
    ON knowledge_product_attribute (
        COALESCE(category_code, ''),
        COALESCE(product_type_code, ''),
        attribute_code
    );
CREATE INDEX IF NOT EXISTS idx_product_attribute_category
    ON knowledge_product_attribute(category_code, status, sort_order);
CREATE INDEX IF NOT EXISTS idx_product_attribute_product_type
    ON knowledge_product_attribute(product_type_code, status, sort_order);
CREATE INDEX IF NOT EXISTS idx_product_attribute_layer
    ON knowledge_product_attribute(value_layer, status);

-- 扩展品类旁路识别结果：只记录 Shadow 预测，不回写 RSPU
CREATE TABLE IF NOT EXISTS ai_category_shadow_result (
    shadow_id BIGSERIAL PRIMARY KEY,
    recognition_id VARCHAR(64) NOT NULL UNIQUE,
    rspu_id VARCHAR(64),
    image_id VARCHAR(64),
    legacy_category VARCHAR(16),
    extended_category VARCHAR(16),
    product_type VARCHAR(64),
    six_dim_result JSONB,
    confidence VARCHAR(16),
    difference_reason TEXT,
    model_version VARCHAR(64),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (recognition_id) REFERENCES ai_recognition(recognition_id) ON DELETE CASCADE,
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id),
    FOREIGN KEY (image_id) REFERENCES image_assets(image_id),
    CONSTRAINT fk_ai_category_shadow_product_type
        FOREIGN KEY (product_type) REFERENCES knowledge_product_type(type_code)
);
CREATE INDEX IF NOT EXISTS idx_ai_category_shadow_rspu ON ai_category_shadow_result(rspu_id, created_at);
CREATE INDEX IF NOT EXISTS idx_ai_category_shadow_category ON ai_category_shadow_result(extended_category, created_at);

-- 风格数据库 Skill 表

-- 案例库：成功/失败的设计案例
CREATE TABLE IF NOT EXISTS style_case (
    case_id VARCHAR(64) PRIMARY KEY,
    case_name VARCHAR(128) NOT NULL,
    dict_type VARCHAR(32) NOT NULL DEFAULT 'style',
    style_code VARCHAR(32) NOT NULL,
    room_type VARCHAR(32),
    is_success BOOLEAN NOT NULL DEFAULT TRUE,
    source_type VARCHAR(32),
    source_url TEXT,
    description TEXT,
    image_url TEXT,
    ai_raw_output JSONB,
    negative_lesson TEXT,
    created_by VARCHAR(64),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    FOREIGN KEY (dict_type, style_code) REFERENCES category_dict(dict_type, dict_code)
);

-- 元素库：从案例中拆解出的标准化元素
CREATE TABLE IF NOT EXISTS style_element (
    element_id VARCHAR(64) PRIMARY KEY,
    case_id VARCHAR(64) NOT NULL,
    element_type VARCHAR(32) NOT NULL,
    element_value VARCHAR(128) NOT NULL,
    normalized_code VARCHAR(64),
    is_primary BOOLEAN DEFAULT FALSE,
    confidence VARCHAR(16),
    notes TEXT,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (case_id) REFERENCES style_case(case_id)
);

-- 搭配公式库：可解释的搭配规则
CREATE TABLE IF NOT EXISTS style_matching_formula (
    formula_id VARCHAR(64) PRIMARY KEY,
    name VARCHAR(256) NOT NULL,
    dict_type VARCHAR(32) NOT NULL DEFAULT 'style',
    style_code VARCHAR(32) NOT NULL,
    room_type VARCHAR(32),
    priority INTEGER DEFAULT 0,
    formula_json JSONB NOT NULL,
    source_case_ids JSONB,
    negative_case_ids JSONB,
    success_count INTEGER DEFAULT 0,
    fail_count INTEGER DEFAULT 0,
    status VARCHAR(16) DEFAULT 'active',
    created_by VARCHAR(64),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    FOREIGN KEY (dict_type, style_code) REFERENCES category_dict(dict_type, dict_code)
);

-- 产品-风格匹配结果：产品录入后自动计算
CREATE TABLE IF NOT EXISTS product_style_match (
    match_id BIGSERIAL PRIMARY KEY,
    rspu_id VARCHAR(64) NOT NULL,
    dict_type VARCHAR(32) NOT NULL DEFAULT 'style',
    style_code VARCHAR(32) NOT NULL,
    element_match JSONB,
    formula_scores JSONB,
    overall_score DECIMAL(5,4),
    confidence VARCHAR(16),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    UNIQUE (rspu_id, style_code),
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id),
    FOREIGN KEY (dict_type, style_code) REFERENCES category_dict(dict_type, dict_code)
);

-- =================== 4. 创建索引 ===================
CREATE INDEX IF NOT EXISTS idx_rspu_category ON rspu_master(category_code, status);
CREATE INDEX IF NOT EXISTS idx_rspu_status_created ON rspu_master(status, created_at DESC) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_rspu_category_status_created ON rspu_master(category_code, status, created_at DESC) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_rspu_positioning ON rspu_master(positioning_label, category_code);
CREATE INDEX IF NOT EXISTS idx_rspu_meta ON rspu_master(category_code, positioning_label, status) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_rspu_external_code ON rspu_master(external_code) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_rspu_created_by ON rspu_master(created_by);
-- uk_rspu_external_code（外部编码部分唯一索引）已于 V16 删除（§9 Phase 5 Contract）：
-- external_code 降为只读历史兼容投影，不再承担全局身份唯一性；列与非唯一索引保留
-- 业务编码部分唯一索引（V5）：与软删兼容（回收站中的产品不占用编码），对齐 external_code 先例
CREATE UNIQUE INDEX IF NOT EXISTS uk_rspu_code_alive ON rspu_master(rspu_code) WHERE deleted_at IS NULL AND rspu_code IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_rspu_style ON rspu_style(style_code);
CREATE INDEX IF NOT EXISTS idx_rspu_scene ON rspu_scene(scene_code);

CREATE INDEX IF NOT EXISTS idx_variant_rspu ON rspu_variant(rspu_id, status);
CREATE INDEX IF NOT EXISTS idx_variant_color ON rspu_variant(color_code);
CREATE INDEX IF NOT EXISTS idx_variant_material ON rspu_variant(material_code);
CREATE INDEX IF NOT EXISTS idx_variant_size ON rspu_variant(size_code);

-- 变体属性组合唯一约束（防并发导入产生重复变体；NULL 归一为空串；仅约束未软删除记录）
-- V19 起改为"码或原文"语义：COALESCE(code, text, '')，有码按码、无码按工厂原文判重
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

CREATE INDEX IF NOT EXISTS idx_rspu_six_dim_gin ON rspu_master USING GIN (six_dim_tags jsonb_path_ops);
CREATE INDEX IF NOT EXISTS idx_rspu_material_tags_gin ON rspu_master USING GIN (material_tags jsonb_path_ops);
-- 座位数筛选（公开端 seatCount 查询）用表达式索引；原 dimensions 全列 GIN 已于 V15 移除
CREATE INDEX IF NOT EXISTS idx_variant_seat_count
    ON rspu_variant ((COALESCE(dimensions->>'seat_count', dimensions->>'seatCount')))
    WHERE deleted_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_factory_warehouse_factory ON factory_warehouse(factory_code, status);

CREATE INDEX IF NOT EXISTS idx_rsku_rspu ON rsku_supply(rspu_id);
CREATE INDEX IF NOT EXISTS idx_rsku_variant ON rsku_supply(variant_id);
CREATE INDEX IF NOT EXISTS idx_rsku_factory ON rsku_supply(factory_code);
CREATE INDEX IF NOT EXISTS idx_rsku_warehouse ON rsku_supply(shipping_warehouse_id);
-- RSKU Identity（v3.3 §32.1/§32.3，Flyway V14）：旧 idx_rsku_unique(rspu_id, variant_id, factory_code) 已由 V14 合并迁移删除
CREATE UNIQUE INDEX IF NOT EXISTS uk_rsku_variant_factory_config_alive
    ON rsku_supply(variant_id, factory_code, supplier_configuration_key)
    WHERE deleted_at IS NULL;
COMMENT ON INDEX uk_rsku_variant_factory_config_alive IS 'RSKU Identity（§32.1）：同一 Factory + 同一 Variant + 同一 Supplier Configuration 只有一个当前有效 RSKU；A/AA/S 等横向等级以不同 supplier_configuration_key 并存、互不覆盖';
-- rsku_code 部分唯一索引（V5）：与软删兼容，对齐 uk_rspu_code_alive
CREATE UNIQUE INDEX IF NOT EXISTS uk_rsku_code_alive ON rsku_supply(rsku_code) WHERE deleted_at IS NULL AND rsku_code IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_price_history ON price_history(rsku_id, created_at);

-- RSPU 价格投影汇总表：每 RSPU 一行，只存业务允许暴露的聚合指标
CREATE TABLE IF NOT EXISTS rspu_price_summary (
    rspu_id            VARCHAR(64) PRIMARY KEY,
    min_factory_price  NUMERIC(14, 2),
    max_factory_price  NUMERIC(14, 2),
    active_rsku_count  INTEGER NOT NULL DEFAULT 0,
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id)
);
CREATE INDEX IF NOT EXISTS idx_rspu_price_summary_min ON rspu_price_summary(min_factory_price);

CREATE EXTENSION IF NOT EXISTS vector;

-- 图片向量表（P0）：与 database/schema/04_image_ai.sql 保持同步

-- 单品图片顺序独立于主图与变体绑定。历史未排序图片保留空值。
ALTER TABLE image_assets ADD COLUMN IF NOT EXISTS display_order integer;

CREATE TABLE IF NOT EXISTS product_image_embedding (
    image_id VARCHAR(64) PRIMARY KEY REFERENCES image_assets(image_id) ON DELETE CASCADE,
    profile_id VARCHAR(64) NOT NULL,
    source_revision BIGINT NOT NULL CHECK (source_revision > 0),
    input_hash VARCHAR(64) NOT NULL,
    embedding vector(1024) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_product_image_embedding_hnsw
    ON product_image_embedding USING hnsw (embedding vector_cosine_ops);

CREATE INDEX IF NOT EXISTS idx_image_rspu ON image_assets(rspu_id, image_type);
CREATE INDEX IF NOT EXISTS idx_image_variant ON image_assets(variant_id, image_type);
CREATE INDEX IF NOT EXISTS idx_image_primary ON image_assets(rspu_id, is_primary);
CREATE INDEX IF NOT EXISTS idx_image_rsku ON image_assets(rsku_id);
CREATE INDEX IF NOT EXISTS idx_image_content_hash ON image_assets(content_hash) WHERE deleted_at IS NULL AND content_hash IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_ai_image ON ai_recognition(image_id, recognition_type);
CREATE INDEX IF NOT EXISTS idx_ai_rspu ON ai_recognition(rspu_id, created_at);
CREATE INDEX IF NOT EXISTS idx_async_product_review
ON async_task ((input_data->>'rspuId'), created_at DESC, task_id DESC)
WHERE task_type IN ('entry_media','product_entry');
CREATE INDEX IF NOT EXISTS idx_ai_recognition_task ON ai_recognition(task_id);

CREATE INDEX IF NOT EXISTS idx_audit_record ON audit_log(table_name, record_id, created_at);
CREATE INDEX IF NOT EXISTS idx_task_status ON async_task(status, created_at);

-- 风格数据库索引
CREATE INDEX IF NOT EXISTS idx_style_case_style ON style_case(style_code, is_success);
CREATE INDEX IF NOT EXISTS idx_style_case_room ON style_case(room_type, is_success);
CREATE INDEX IF NOT EXISTS idx_style_element_case ON style_element(case_id);
CREATE INDEX IF NOT EXISTS idx_style_element_type ON style_element(element_type, normalized_code);
CREATE INDEX IF NOT EXISTS idx_formula_style_room ON style_matching_formula(style_code, room_type, status);
-- idx_product_match_rspu 已于 V15 删除：rspu_id_style_code 组合唯一键左前缀覆盖
CREATE INDEX IF NOT EXISTS idx_product_match_score ON product_style_match(overall_score DESC);

-- 系统用户表
CREATE TABLE IF NOT EXISTS sys_user (
    user_id VARCHAR(64) PRIMARY KEY,
    username VARCHAR(64) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    nickname VARCHAR(64),
    company_name VARCHAR(128),
    group_name VARCHAR(64),
    status VARCHAR(16) DEFAULT 'active',
    token_version INT DEFAULT 0,
    view_full_catalog BOOLEAN NOT NULL DEFAULT false,
    company_id VARCHAR(64),
    group_id VARCHAR(64),
    invite_code VARCHAR(16),
    invited_by VARCHAR(64),
    certified_designer BOOLEAN NOT NULL DEFAULT false,
    last_login_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_sys_user_invite_code ON sys_user(invite_code);
CREATE INDEX IF NOT EXISTS idx_sys_user_company ON sys_user(company_id);

-- 补齐 excel_import_batch 外键（该表在 sys_user 之前创建）
ALTER TABLE excel_import_batch
    DROP CONSTRAINT IF EXISTS fk_excel_import_batch_created_by;
ALTER TABLE excel_import_batch
    ADD CONSTRAINT fk_excel_import_batch_created_by
        FOREIGN KEY (created_by) REFERENCES sys_user(user_id);

-- 补齐 document_import_batch 外键（该表在 sys_user 之前创建）
ALTER TABLE document_import_batch
    DROP CONSTRAINT IF EXISTS fk_document_import_batch_created_by;
ALTER TABLE document_import_batch
    ADD CONSTRAINT fk_document_import_batch_created_by
        FOREIGN KEY (created_by) REFERENCES sys_user(user_id);

-- 补齐 rspu_master 录入人外键（V3，该表在 sys_user 之前创建）
ALTER TABLE rspu_master
    DROP CONSTRAINT IF EXISTS fk_rspu_master_created_by;
ALTER TABLE rspu_master
    ADD CONSTRAINT fk_rspu_master_created_by
        FOREIGN KEY (created_by) REFERENCES sys_user(user_id);

-- 企业表（V13 并入）
CREATE TABLE IF NOT EXISTS company (
    company_id    VARCHAR(64) PRIMARY KEY,
    company_name  VARCHAR(128) NOT NULL,
    logo_image_id VARCHAR(64),
    price_ratio   NUMERIC(5,4) NOT NULL DEFAULT 1,
    owner_id      VARCHAR(64) NOT NULL REFERENCES sys_user(user_id),
    status        VARCHAR(16) NOT NULL DEFAULT 'active',
    deleted_at    TIMESTAMPTZ,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_company_price_ratio CHECK (price_ratio >= 0 AND price_ratio <= 1)
);
CREATE INDEX IF NOT EXISTS idx_company_owner ON company(owner_id);
CREATE INDEX IF NOT EXISTS idx_company_name ON company(company_name) WHERE deleted_at IS NULL;

-- 企业内分组/部门表（V13 并入）
CREATE TABLE IF NOT EXISTS member_group (
    group_id    VARCHAR(64) PRIMARY KEY,
    company_id  VARCHAR(64) NOT NULL REFERENCES company(company_id),
    group_name  VARCHAR(64) NOT NULL,
    enabled     BOOLEAN NOT NULL DEFAULT true,
    deleted_at  TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
-- 组合候选键（V15）：支撑 sys_user 归属一致组合外键
CREATE UNIQUE INDEX IF NOT EXISTS uk_member_group_company_group
    ON member_group(company_id, group_id);
CREATE INDEX IF NOT EXISTS idx_member_group_company ON member_group(company_id) WHERE deleted_at IS NULL;

-- 邀请记录表（V13 并入）
CREATE TABLE IF NOT EXISTS invite_record (
    id          BIGSERIAL PRIMARY KEY,
    inviter_id  VARCHAR(64) NOT NULL REFERENCES sys_user(user_id),
    invitee_id  VARCHAR(64) NOT NULL REFERENCES sys_user(user_id),
    invite_code VARCHAR(16) NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_invite_record_inviter ON invite_record(inviter_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_invite_record_invitee ON invite_record(invitee_id);

-- 补齐 sys_user 企业/邀请外键（company/member_group 在 sys_user 之后创建，循环引用需后置）
ALTER TABLE sys_user DROP CONSTRAINT IF EXISTS fk_sys_user_company;
ALTER TABLE sys_user
    ADD CONSTRAINT fk_sys_user_company FOREIGN KEY (company_id) REFERENCES company(company_id);
ALTER TABLE sys_user DROP CONSTRAINT IF EXISTS fk_sys_user_group;
ALTER TABLE sys_user
    ADD CONSTRAINT fk_sys_user_group FOREIGN KEY (group_id) REFERENCES member_group(group_id);
-- V15 归属一致：用户所属企业必须与群组所属企业一致（组合 FK）
ALTER TABLE sys_user DROP CONSTRAINT IF EXISTS fk_sys_user_company_group;
ALTER TABLE sys_user
    ADD CONSTRAINT fk_sys_user_company_group FOREIGN KEY (company_id, group_id)
    REFERENCES member_group(company_id, group_id);
ALTER TABLE sys_user DROP CONSTRAINT IF EXISTS fk_sys_user_invited_by;
ALTER TABLE sys_user
    ADD CONSTRAINT fk_sys_user_invited_by FOREIGN KEY (invited_by) REFERENCES sys_user(user_id);

-- 角色表
CREATE TABLE IF NOT EXISTS sys_role (
    role_id BIGSERIAL PRIMARY KEY,
    role_code VARCHAR(32) NOT NULL UNIQUE,
    role_name VARCHAR(64) NOT NULL,
    status VARCHAR(16) DEFAULT 'active',
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ
);

-- 权限表
CREATE TABLE IF NOT EXISTS sys_permission (
    permission_id BIGSERIAL PRIMARY KEY,
    permission_code VARCHAR(64) NOT NULL UNIQUE,
    permission_name VARCHAR(128) NOT NULL,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP
);

-- 角色权限关联表
CREATE TABLE IF NOT EXISTS sys_role_permission (
    id BIGSERIAL PRIMARY KEY,
    role_id BIGINT NOT NULL,
    permission_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (role_id, permission_id),
    FOREIGN KEY (role_id) REFERENCES sys_role(role_id),
    FOREIGN KEY (permission_id) REFERENCES sys_permission(permission_id)
);

-- 用户角色关联表
CREATE TABLE IF NOT EXISTS sys_user_role (
    id BIGSERIAL PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    role_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (user_id, role_id),
    FOREIGN KEY (user_id) REFERENCES sys_user(user_id),
    FOREIGN KEY (role_id) REFERENCES sys_role(role_id)
);

-- 用户工厂关联表（用于厂商业务员数据权限）
CREATE TABLE IF NOT EXISTS sys_user_factory (
    id BIGSERIAL PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    factory_code VARCHAR(16) NOT NULL,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (user_id, factory_code),
    FOREIGN KEY (user_id) REFERENCES sys_user(user_id),
    FOREIGN KEY (factory_code) REFERENCES factory_master(factory_code)
);

-- 工厂产品能力档案（用于全产品库去重）
CREATE TABLE IF NOT EXISTS factory_product_capability (
    id BIGSERIAL PRIMARY KEY,
    factory_code VARCHAR(16) NOT NULL,
    category_code VARCHAR(16),
    style_code VARCHAR(16),
    material_code VARCHAR(8),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    CONSTRAINT uk_factory_product_capability_match
        UNIQUE NULLS NOT DISTINCT (factory_code, category_code, style_code, material_code),
    CONSTRAINT ck_factory_capability_no_blank_code
        CHECK ((category_code IS NULL OR category_code <> '')
           AND (style_code IS NULL OR style_code <> '')
           AND (material_code IS NULL OR material_code <> '')),
    FOREIGN KEY (factory_code) REFERENCES factory_master(factory_code)
);
CREATE INDEX IF NOT EXISTS idx_factory_capability_keys ON factory_product_capability(category_code, style_code, material_code);

-- 产品集（管理员维护的主流搭配集合）
CREATE TABLE IF NOT EXISTS product_collection (
    collection_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    collection_code VARCHAR(32) UNIQUE,
    name VARCHAR(100) NOT NULL,
    description TEXT,
    category_codes JSONB,
    style_codes JSONB,
    target_segments JSONB,
    is_featured BOOLEAN DEFAULT false,
    sort_order INT DEFAULT 0,
    status VARCHAR(20) DEFAULT 'ACTIVE',
    created_by VARCHAR(64),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    is_published BOOLEAN NOT NULL DEFAULT false,
    FOREIGN KEY (created_by) REFERENCES sys_user(user_id)
);
COMMENT ON COLUMN product_collection.is_published IS '是否发布到官网（/api/v1/public/collections 仅返回已发布集合；仅平台运营可发布）';
CREATE INDEX IF NOT EXISTS idx_product_collection_status ON product_collection(status);
CREATE INDEX IF NOT EXISTS idx_product_collection_featured ON product_collection(is_featured, sort_order);
CREATE INDEX IF NOT EXISTS idx_product_collection_published ON product_collection(is_published, sort_order);

-- 产品集与 RSPU 关联
CREATE TABLE IF NOT EXISTS product_collection_item (
    id BIGSERIAL PRIMARY KEY,
    collection_id UUID NOT NULL,
    rspu_id VARCHAR(64) NOT NULL,
    sort_order INT DEFAULT 0,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (collection_id, rspu_id),
    FOREIGN KEY (collection_id) REFERENCES product_collection(collection_id) ON DELETE CASCADE,
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id)
);
-- idx_collection_item_collection 已于 V15 删除：collection_id_rspu_id 组合唯一键左前缀覆盖
CREATE INDEX IF NOT EXISTS idx_collection_item_rspu ON product_collection_item(rspu_id);

-- 设计师画像
CREATE TABLE IF NOT EXISTS designer_profile (
    profile_id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL UNIQUE,
    real_name VARCHAR(64),
    avatar_url TEXT,
    specialties JSONB,
    preferred_styles JSONB,
    preferred_categories JSONB,
    price_sensitivity VARCHAR(16),
    location VARCHAR(64),
    company_name VARCHAR(128),
    contact_phone VARCHAR(32),
    bio TEXT,
    default_budget_min DECIMAL(18,2),
    default_budget_max DECIMAL(18,2),
    is_public BOOLEAN DEFAULT false,
    status VARCHAR(16) DEFAULT 'active',
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    FOREIGN KEY (user_id) REFERENCES sys_user(user_id)
);
CREATE INDEX IF NOT EXISTS idx_designer_profile_status ON designer_profile(status);

-- 推荐打分配置
CREATE TABLE IF NOT EXISTS recommendation_score_config (
    config_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    config_key VARCHAR(64) NOT NULL UNIQUE,
    name VARCHAR(128) NOT NULL,
    description TEXT,
    weights JSONB NOT NULL,
    is_default BOOLEAN DEFAULT false,
    is_active BOOLEAN DEFAULT true,
    created_by VARCHAR(64),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    FOREIGN KEY (created_by) REFERENCES sys_user(user_id)
);
CREATE INDEX IF NOT EXISTS idx_recommendation_config_default ON recommendation_score_config(is_default, is_active);

-- AI 推荐候选清单
CREATE TABLE IF NOT EXISTS scheme_candidate (
    candidate_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    recommend_request_id UUID NOT NULL,
    rspu_id VARCHAR(64) NOT NULL,
    rsku_id VARCHAR(64),
    score DECIMAL(5,4),
    ai_reason TEXT,
    match_factors JSONB,
    status VARCHAR(16) DEFAULT 'pending',
    created_by VARCHAR(64),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id),
    FOREIGN KEY (rsku_id) REFERENCES rsku_supply(rsku_id)
);
CREATE INDEX IF NOT EXISTS idx_scheme_candidate_request ON scheme_candidate(recommend_request_id, status);
CREATE INDEX IF NOT EXISTS idx_scheme_candidate_rspu ON scheme_candidate(rspu_id);
CREATE INDEX IF NOT EXISTS idx_scheme_candidate_created_by ON scheme_candidate(created_by, status);

-- 收藏夹（V4 并入）：用户级产品收藏，支持分组
CREATE TABLE IF NOT EXISTS user_favorite (
    favorite_id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL REFERENCES sys_user(user_id),
    rspu_id VARCHAR(64) NOT NULL REFERENCES rspu_master(rspu_id),
    group_name VARCHAR(64),
    folder_id VARCHAR(64),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (user_id, rspu_id)
);
CREATE INDEX IF NOT EXISTS idx_favorite_user ON user_favorite(user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_user_favorite_folder ON user_favorite(folder_id);

-- 收藏夹文件夹（V14 并入）
CREATE TABLE IF NOT EXISTS favorite_folder (
    folder_id   VARCHAR(64) PRIMARY KEY,
    user_id     VARCHAR(64) NOT NULL REFERENCES sys_user(user_id),
    folder_name VARCHAR(64) NOT NULL,
    sort_order  INT NOT NULL DEFAULT 0,
    deleted_at  TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
-- 组合候选键（V15）：支撑 user_favorite 归属一致组合外键
CREATE UNIQUE INDEX IF NOT EXISTS uk_favorite_folder_user_folder
    ON favorite_folder(user_id, folder_id);
CREATE INDEX IF NOT EXISTS idx_favorite_folder_user ON favorite_folder(user_id) WHERE deleted_at IS NULL;

-- 补齐 user_favorite 文件夹外键（favorite_folder 在 user_favorite 之后创建）
ALTER TABLE user_favorite DROP CONSTRAINT IF EXISTS fk_user_favorite_folder;
-- V15 归属一致：升级为（用户 + 文件夹）组合 FK——收藏不得挂到他人文件夹
ALTER TABLE user_favorite DROP CONSTRAINT IF EXISTS fk_user_favorite_user_folder;
ALTER TABLE user_favorite
    ADD CONSTRAINT fk_user_favorite_user_folder FOREIGN KEY (user_id, folder_id)
    REFERENCES favorite_folder(user_id, folder_id);

-- 模板标签（V14 并入）：受控字典，scheme.template_tags 存名称 JSON，以名称为业务键
CREATE TABLE IF NOT EXISTS template_tag (
    tag_id     VARCHAR(64) PRIMARY KEY,
    tag_name   VARCHAR(64) NOT NULL UNIQUE,
    sort_order INT NOT NULL DEFAULT 0,
    enabled    BOOLEAN NOT NULL DEFAULT true,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 设计项目（V4 并入）
CREATE TABLE IF NOT EXISTS project (
    project_id VARCHAR(64) PRIMARY KEY,
    project_name VARCHAR(128) NOT NULL,
    project_type VARCHAR(32),
    company_name VARCHAR(128),
    owner_id VARCHAR(64) NOT NULL REFERENCES sys_user(user_id),
    status VARCHAR(20) NOT NULL DEFAULT 'active',
    remark VARCHAR(512),
    share_enabled BOOLEAN NOT NULL DEFAULT false,
    share_expire_at TIMESTAMPTZ,
    deleted_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_project_owner ON project(owner_id) WHERE deleted_at IS NULL;

-- scheme.project_id 外键（表创建顺序约束，单独补加）
ALTER TABLE scheme DROP CONSTRAINT IF EXISTS fk_scheme_project;
ALTER TABLE scheme ADD CONSTRAINT fk_scheme_project FOREIGN KEY (project_id) REFERENCES project(project_id);

-- floor_plan_analysis.project_id 外键（06 户型域在 07 项目域之前执行，V14 后置补加）
ALTER TABLE floor_plan_analysis DROP CONSTRAINT IF EXISTS fk_floor_plan_analysis_project;
ALTER TABLE floor_plan_analysis
    ADD CONSTRAINT fk_floor_plan_analysis_project FOREIGN KEY (project_id) REFERENCES project(project_id);

-- 订单主表（V5 并入；价格字段 AES 加密 TypeHandler 读写）
CREATE TABLE IF NOT EXISTS design_order (
    order_id VARCHAR(64) PRIMARY KEY,
    order_no VARCHAR(32) NOT NULL UNIQUE,
    project_id VARCHAR(64) REFERENCES project(project_id),
    scheme_id VARCHAR(64) REFERENCES scheme(scheme_id),
    receiver_name VARCHAR(64),
    receiver_phone VARCHAR(32),
    receiver_area VARCHAR(128),
    receiver_address VARCHAR(256),
    original_total_price TEXT,
    price_rate NUMERIC(5, 4) NOT NULL DEFAULT 1 CHECK (price_rate >= 0 AND price_rate <= 1),
    final_total_price TEXT,
    item_count INT NOT NULL DEFAULT 0,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    expected_lead_time INT,
    remark VARCHAR(512),
    invite_token_hash VARCHAR(128),
    invite_expire_at TIMESTAMPTZ,
    invite_confirmed_at TIMESTAMPTZ,
    contract_file_id VARCHAR(64),
    idempotency_key VARCHAR(64),
    created_by VARCHAR(64) NOT NULL REFERENCES sys_user(user_id),
    deleted_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_order_creator ON design_order(created_by) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_order_status ON design_order(status) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_design_order_project ON design_order(project_id) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_design_order_scheme ON design_order(scheme_id) WHERE deleted_at IS NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uk_design_order_idempotency
    ON design_order(created_by, idempotency_key) WHERE deleted_at IS NULL;

-- 订单号每日序号计数器（解决 COUNT+1 在软删除下与唯一索引冲突的问题）
CREATE TABLE IF NOT EXISTS order_no_counter (
    date_part VARCHAR(16) PRIMARY KEY,
    sequence_value BIGINT NOT NULL DEFAULT 1,
    updated_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP
);

-- 订单明细（V5 并入）
CREATE TABLE IF NOT EXISTS design_order_item (
    id BIGSERIAL PRIMARY KEY,
    order_id VARCHAR(64) NOT NULL REFERENCES design_order(order_id),
    rspu_id VARCHAR(64) NOT NULL,
    rsku_id VARCHAR(64),
    variant_id VARCHAR(64),
    product_name VARCHAR(256),
    model VARCHAR(128),
    image_id VARCHAR(64),
    quantity INT NOT NULL DEFAULT 1,
    original_price TEXT,
    final_price TEXT,
    adjust_price TEXT,
    list_price NUMERIC(12,2),                        -- 标准售价快照（明文，对客户可见；区别于上面三列 TEXT 存 AES 密文，V38 并入）
    space_tag VARCHAR(32),                           -- 空间快照（由方案复制冻结，V40 并入）
    factory_code VARCHAR(16),
    snapshot_json JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
COMMENT ON COLUMN design_order_item.list_price IS '标准售价快照（明文 NUMERIC：售价对客户可见不敏感，且便于 SQL 分析；刻意区别于 original_price/final_price/adjust_price 三列 TEXT 存 AES 密文）';
COMMENT ON COLUMN design_order_item.space_tag IS '空间快照（由方案生成订单时从 scheme_item.space_tag 复制冻结；为空=未指定空间/存量订单，邀请页平铺展示兜底）';
CREATE INDEX IF NOT EXISTS idx_order_item_order ON design_order_item(order_id);
CREATE INDEX IF NOT EXISTS idx_order_item_rspu ON design_order_item(rspu_id);
CREATE INDEX IF NOT EXISTS idx_order_item_factory ON design_order_item(factory_code);

-- 轻量配置表（V5 并入）
CREATE TABLE IF NOT EXISTS sys_config (
    config_key VARCHAR(64) PRIMARY KEY,
    config_value TEXT,
    remark VARCHAR(256),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 品类级加价倍率（V39 并入）：标准售价 = 成本 × 品类倍率（retail_price 优先；无规则回退全局 pricing.markup.global）
CREATE TABLE IF NOT EXISTS pricing_rule (
    rule_id VARCHAR(64) PRIMARY KEY,
    category_code VARCHAR(16) NOT NULL,
    markup_multiplier NUMERIC(6,3) NOT NULL CHECK (markup_multiplier > 0),
    remark VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_pricing_rule_category ON pricing_rule(category_code);

-- 公开目录筛选只读取换算后的起售价，避免在目录请求拼接成本取值 SQL。
CREATE OR REPLACE VIEW entry_catalog_sale AS
SELECT p.rspu_id, round(ps.min_factory_price * coalesce(pr.markup_multiplier,
    (SELECT nullif(trim(config_value),'')::numeric FROM sys_config WHERE config_key='pricing.markup.global'),2.5),2) AS sale_price
FROM rspu_master p
JOIN rspu_price_summary ps ON ps.rspu_id=p.rspu_id
LEFT JOIN pricing_rule pr ON pr.category_code=p.category_code
WHERE p.derived_pricing AND p.deleted_at IS NULL AND ps.min_factory_price > 0;


-- 字典别名表（V16 并入）：工厂方言叫法 → 字典码的持久化映射（导入确认后自学习积累）
CREATE TABLE IF NOT EXISTS dict_alias (
    id          BIGSERIAL PRIMARY KEY,
    dict_type   VARCHAR(32) NOT NULL,
    alias_name  VARCHAR(64) NOT NULL,
    dict_code   VARCHAR(16) NOT NULL,
    source      VARCHAR(16) NOT NULL DEFAULT 'ai_confirmed',
    created_by  VARCHAR(64),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_dict_alias UNIQUE (dict_type, alias_name)
);
-- idx_dict_alias_type 已于 V15 删除：uk_dict_alias(dict_type, alias_name) 左前缀覆盖

-- 未归一值采集表（V19 并入）
CREATE TABLE IF NOT EXISTS dict_unresolved_value (
    id BIGSERIAL PRIMARY KEY,
    dict_type VARCHAR(32) NOT NULL,
    raw_value VARCHAR(128) NOT NULL,
    occurrence_count INT NOT NULL DEFAULT 1,
    first_seen_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_batch_id VARCHAR(64),
    last_username VARCHAR(64),
    status VARCHAR(16) NOT NULL DEFAULT 'pending',
    resolved_code VARCHAR(16),
    resolved_by VARCHAR(64),
    resolved_at TIMESTAMPTZ,
    CONSTRAINT uk_dict_unresolved UNIQUE (dict_type, raw_value)
);
CREATE INDEX IF NOT EXISTS idx_dict_unresolved_status ON dict_unresolved_value(status, dict_type);

-- =================== 5. 插入种子数据 ===================

-- 产品类别
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('category', 'FS', '座椅', 1),
('category', 'SF', '沙发', 2),
('category', 'TB', '茶几', 3),
('category', 'FC', '柜类', 4),
('category', 'BS', '吧椅', 5),
('category', 'OF', '办公家具', 6),
('category', 'DT', '餐桌', 7),
('category', 'BD', '床', 8),
('category', 'LT', '灯具', 9)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 品类常用叫法别名（营销 Agent 品类归一：椅子/沙发椅等口语词 → 字典码）
UPDATE category_dict SET aliases = '["椅子","凳子","餐椅","靠背椅","休闲椅"]' WHERE dict_type='category' AND dict_code='FS';
UPDATE category_dict SET aliases = '["吧凳","高脚椅"]' WHERE dict_type='category' AND dict_code='BS';
UPDATE category_dict SET aliases = '["沙发椅","单人沙发"]' WHERE dict_type='category' AND dict_code='SF';

-- 家装风格（扩展为 11 个独立风格 + 6 个基础风格，保留 2 位编码）
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('style', 'MC', '中古风', 1),
('style', 'BA', '包豪斯', 2),
('style', 'IT', '意式', 3),
('style', 'FR', '法式', 4),
('style', 'WJ', '侘寂', 5),
('style', 'NC', '新中式', 6),
('style', 'CR', '奶油风', 7),
('style', 'IN', '工业风', 8),
('style', 'MP', '孟菲斯', 9),
('style', 'IL', '意式极简轻奢', 10),
('style', 'ZS', '新中式宋式', 11),
('style', 'MB', '现代极简包豪斯', 12),
('style', 'MD', '孟菲斯多巴胺', 13),
('style', 'IO', '工业风LOFT', 14),
('style', 'FN', '法式复古南洋', 15),
('style', 'HH', '混搭风', 16),
('style', 'DL', '国外顶尖大牌搭配', 17),
('style', 'TBD', '待识别', 99)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 办公家具职级
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('grade', 'EX', '总裁级', 1),
('grade', 'MG', '经理级', 2),
('grade', 'ST', '职员级', 3),
('grade', 'PU', '公共区', 4),
('grade', 'CO', '会议区', 5)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 材质版本码（精简为 19 个准确大类，覆盖风格百科高频材质）
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('material', 'TN', '真藤/竹编/草编', 1),
('material', 'PE', 'PE仿藤', 2),
('material', 'LE', '皮革', 3),
('material', 'NP', '纳帕皮', 4),
('material', 'SU', '磨砂皮', 5),
('material', 'MA', '马鞍皮', 6),
('material', 'LI', '亚麻/棉麻', 7),
('material', 'SF', '羊羔绒/泰迪绒', 8),
('material', 'VE', '天鹅绒/绒布', 9),
('material', 'WO', '实木', 10),
('material', 'RK', '藤编+实木混血', 11),
('material', 'MT', '金属/不锈钢/黄铜', 12),
('material', 'WL', '羊毛', 13),
('material', 'GL', '玻璃', 14),
('material', 'ST', '天然石材/大理石/洞石/岩板', 15),
('material', 'CE', '水泥/混凝土/微水泥', 16),
('material', 'CL', '陶瓷', 17),
('material', 'GP', '石膏/PU线条', 18),
('material', 'PL', '塑料/亚克力', 19)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 面料类型字典（V22，软体类商品专用；与 material_grade 面料等级区分）
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('fabric', 'LI', '亚麻/棉麻', 1),
('fabric', 'XN', '雪尼尔', 2),
('fabric', 'KJ', '科技布', 3),
('fabric', 'VE', '天鹅绒/绒布', 4),
('fabric', 'SF', '羊羔绒/泰迪绒', 5),
('fabric', 'DX', '灯芯绒', 6),
('fabric', 'ZP', '真皮', 7),
('fabric', 'NP', '纳帕皮', 8),
('fabric', 'MS', '磨砂皮', 9),
('fabric', 'CX', '超纤皮', 10),
('fabric', 'PU', 'PU/PVC革', 11),
('fabric', 'WB', '网布', 12)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 常用材质/面料别名（V22：AI 识别叫法 → 字典标准项）
UPDATE category_dict SET aliases = '["橡木","胡桃木","松木","原木","木头","木质"]' WHERE dict_type='material' AND dict_code='WO';
UPDATE category_dict SET aliases = '["真皮","牛皮","头层牛皮","黄牛皮","皮质"]' WHERE dict_type='material' AND dict_code='LE';
UPDATE category_dict SET aliases = '["棉麻","麻布","亚麻布","棉麻布"]' WHERE dict_type='material' AND dict_code='LI';
UPDATE category_dict SET aliases = '["绒布","丝绒","天鹅绒布"]' WHERE dict_type='material' AND dict_code='VE';
UPDATE category_dict SET aliases = '["羊羔毛","泰迪绒","圈圈绒","羊羔绒"]' WHERE dict_type='material' AND dict_code='SF';
UPDATE category_dict SET aliases = '["不锈钢","黄铜","铁艺","铝合金","金属框架"]' WHERE dict_type='material' AND dict_code='MT';
UPDATE category_dict SET aliases = '["大理石","岩板","洞石","石材"]' WHERE dict_type='material' AND dict_code='ST';
UPDATE category_dict SET aliases = '["仿藤","PE藤","塑料藤"]' WHERE dict_type='material' AND dict_code='PE';
UPDATE category_dict SET aliases = '["藤编","竹编","草编","真藤"]' WHERE dict_type='material' AND dict_code='TN';
UPDATE category_dict SET aliases = '["亚克力","有机玻璃"]' WHERE dict_type='material' AND dict_code='PL';
UPDATE category_dict SET aliases = '["棉麻","麻布","亚麻布","棉麻布"]' WHERE dict_type='fabric' AND dict_code='LI';
UPDATE category_dict SET aliases = '["雪尼尔绒","雪尼尔布"]' WHERE dict_type='fabric' AND dict_code='XN';
UPDATE category_dict SET aliases = '["科技绒","科技皮革","三防布"]' WHERE dict_type='fabric' AND dict_code='KJ';
UPDATE category_dict SET aliases = '["绒布","丝绒","天鹅绒布"]' WHERE dict_type='fabric' AND dict_code='VE';
UPDATE category_dict SET aliases = '["羊羔毛","泰迪绒","圈圈绒","羊羔绒"]' WHERE dict_type='fabric' AND dict_code='SF';
UPDATE category_dict SET aliases = '["灯芯绒布","条绒"]' WHERE dict_type='fabric' AND dict_code='DX';
UPDATE category_dict SET aliases = '["牛皮","头层牛皮","黄牛皮","全皮"]' WHERE dict_type='fabric' AND dict_code='ZP';
UPDATE category_dict SET aliases = '["纳帕真皮","Napa皮","NAPPA皮"]' WHERE dict_type='fabric' AND dict_code='NP';
UPDATE category_dict SET aliases = '["反绒皮","麂皮"]' WHERE dict_type='fabric' AND dict_code='MS';
UPDATE category_dict SET aliases = '["超纤","超纤革"]' WHERE dict_type='fabric' AND dict_code='CX';
UPDATE category_dict SET aliases = '["PU皮","PVC革","人造革","仿皮","西皮"]' WHERE dict_type='fabric' AND dict_code='PU';
UPDATE category_dict SET aliases = '["网眼布","透气网布"]' WHERE dict_type='fabric' AND dict_code='WB';

-- 六维标签字典种子（V29：dict_code = {品类码}-{中文名}，aliases/remark 内联；E 维度不建枚举，统一引用 material/fabric 字典）
-- >>> SIX_DIM_DICT_SEED (generated by scripts/generate_six_dim_dict_seed.js, do not edit manually) >>>
-- 六维 A 维度 × FS 座椅/沙发（12 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_A', 'FS-一字型', '一字型', 'FS', 1, '["直排","直列"]', '正视呈一条直线，无转角无延伸位'),
('six_dim_A', 'FS-L型/转角组合', 'L型/转角组合', 'FS', 2, '["转角沙发","贵妃位","贵妃榻","L形组合"]', '座位向一侧拐出或一端延伸出无靠背长躺位'),
('six_dim_A', 'FS-方盒形', '方盒形', 'FS', 3, '["豆腐块","方块沙发","盒子形"]', '外轮廓方正利落、棱角分明、厚度均匀的体块感'),
('six_dim_A', 'FS-弧形/环抱形', '弧形/环抱形', 'FS', 4, '["圆弧形","月牙形","腰果形","帆船沙发"]', '整体呈弧线或两侧向内环抱的曲线轮廓'),
('six_dim_A', 'FS-低矮阔坐形', '低矮阔坐形', 'FS', 5, '["云朵沙发","低趴沙发","地平线沙发"]', '整体明显低矮、坐面宽大松软、重心贴地'),
('six_dim_A', 'FS-蛋形/球形', '蛋形/球形', 'FS', 6, '["蛋椅","蛋壳椅","球椅","太空舱椅"]', '座椅主体呈蛋/球形壳体，人被包裹在壳内'),
('six_dim_A', 'FS-贝壳/花瓣形', '贝壳/花瓣形', 'FS', 7, '["贝壳椅","扇贝椅","花瓣椅","微笑椅"]', '座面靠背呈展开的扇形/瓣状壳体，边缘上翘'),
('six_dim_A', 'FS-分节柱形', '分节柱形', 'FS', 8, '["毛毛虫沙发","褶皱沙发","Togo式"]', '无外露硬骨架，由横向分节/褶皱段堆叠成低矮长条'),
('six_dim_A', 'FS-外露骨架形', '外露骨架形', 'FS', 9, '["A字架形","骨架外露","框架式"]', '木/金属骨架构成整椅主体轮廓（含靠背扶手），软包嵌挂其间'),
('six_dim_A', 'FS-沙漏形/收腰', '沙漏形/收腰', 'FS', 10, '["收腰","细腰"]', '腰线明显内收，上下两端外张'),
('six_dim_A', 'FS-模块化组合', '模块化组合', 'FS', 11, '["模块沙发","自由组合","积木沙发"]', '可见多个独立相同模块拼接，模块间接缝清晰'),
('six_dim_A', 'FS-异形/其他', '异形/其他', 'FS', 12, '["不规则造型","艺术造型"]', '不属于以上任何一种的雕塑感/不规则轮廓')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 B 维度 × FS 座椅/沙发（12 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_B', 'FS-中高靠背', '中高靠背', 'FS', 1, '["标准靠背","中靠背"]', '靠背顶约在坐姿肩部附近，最常见'),
('six_dim_B', 'FS-低靠背', '低靠背', 'FS', 2, '["矮靠背","半靠背"]', '靠背明显低于肩部，仅及腰背部'),
('six_dim_B', 'FS-高靠背', '高靠背', 'FS', 3, '["高背","带头枕靠背"]', '靠背高过头部，可支撑头颈'),
('six_dim_B', 'FS-翼形包裹靠背', '翼形包裹靠背', 'FS', 4, '["翼背","耳朵靠背","包围式靠背","大象耳朵"]', '靠背两侧向前伸出侧翼，环抱头部'),
('six_dim_B', 'FS-分段靠包', '分段靠包', 'FS', 5, '["多靠枕","分离靠包","面包块靠背","活动靠包"]', '靠背由多个独立可移动靠包排列组成'),
('six_dim_B', 'FS-板面壳体靠背', '板面壳体靠背', 'FS', 6, '["曲木靠背","一体板背","贝壳靠背","塑料壳背"]', '靠背为一整片无分缝的弯曲板/壳体'),
('six_dim_B', 'FS-条形/梳背靠背', '条形/梳背靠背', 'FS', 7, '["竖条靠背","格栅靠背","温莎式","竖棂"]', '靠背由多根竖向细条/梳齿状杆件构成，有间隙'),
('six_dim_B', 'FS-Y形/叉骨靠背', 'Y形/叉骨靠背', 'FS', 8, '["叉骨椅","Y椅","Wishbone"]', '靠背中央为单根 Y 形（叉骨形）支撑构件'),
('six_dim_B', 'FS-编织镂空靠背', '编织镂空靠背', 'FS', 9, '["藤编靠背","绳编靠背","网面靠背"]', '靠背为编织/网状面，可见透空缝隙'),
('six_dim_B', 'FS-无靠背', '无靠背', 'FS', 10, '["无背","榻式"]', '坐面之后无任何靠背构件'),
('six_dim_B', 'FS-可调节/翻折靠背', '可调节/翻折靠背', 'FS', 11, '["可调靠背","活动头枕","档位靠背","可躺靠背"]', '可见铰链/档位结构，或靠背处于明显倾躺状态'),
('six_dim_B', 'FS-异形/其他', '异形/其他', 'FS', 12, NULL, '不属于以上形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 C 维度 × FS 座椅/沙发（11 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_C', 'FS-无扶手', '无扶手', 'FS', 1, '["光杆","无臂"]', '座面两侧无任何扶手构件'),
('six_dim_C', 'FS-标准方扶手', '标准方扶手', 'FS', 2, '["直扶手","方扶手","常规扶手"]', '高度接近靠背、截面方正的常规软包扶手'),
('six_dim_C', 'FS-宽厚扶手', '宽厚扶手', 'FS', 3, '["宽扶手","厚扶手","面包扶手","大软垫扶手"]', '扶手又宽又厚，顶面可置物/坐人'),
('six_dim_C', 'FS-低扶手', '低扶手', 'FS', 4, '["矮扶手","低平扶手"]', '扶手仅略高于座面，明显低于标准高度'),
('six_dim_C', 'FS-卷边外翻扶手', '卷边外翻扶手', 'FS', 5, '["卷扶手","外翻扶手","美式卷臂"]', '扶手顶端向外/向前翻卷成圆卷'),
('six_dim_C', 'FS-斜面/梯形扶手', '斜面/梯形扶手', 'FS', 6, '["斜扶手","楔形扶手"]', '扶手呈内斜面或上窄下宽的楔形'),
('six_dim_C', 'FS-环形/圈形扶手', '环形/圈形扶手', 'FS', 7, '["圈扶手","圆扶手","环抱扶手"]', '扶手与靠背上沿连成连续圆环/半环'),
('six_dim_C', 'FS-细杆金属扶手', '细杆金属扶手', 'FS', 8, '["铁艺扶手","金属细扶手","线条扶手"]', '扶手由细圆管/扁钢线框构成'),
('six_dim_C', 'FS-木面扶手', '木面扶手', 'FS', 9, '["实木扶手","外露木扶手","木框扶手"]', '扶手可见完整木质面（按可见外观判定，不论真实材质）'),
('six_dim_C', 'FS-一体成型扶手', '一体成型扶手', 'FS', 10, '["一体扶手","壳体扶手"]', '扶手与座面/靠背为同一连续壳体，无分缝'),
('six_dim_C', 'FS-异形/其他', '异形/其他', 'FS', 11, NULL, '不属于以上形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 D 维度 × FS 座椅/沙发（12 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_D', 'FS-落地底座', '落地底座', 'FS', 1, '["落地式","无可见腿","贴地"]', '座体底边直接落地，看不到任何腿'),
('six_dim_D', 'FS-实木腿', '实木腿', 'FS', 2, '["木腿","实木脚","锥形木腿"]', '可见四条（或更多）木质腿，常为锥形/斜撑'),
('six_dim_D', 'FS-细金属腿', '细金属腿', 'FS', 3, '["金属细腿","铁艺细腿","细高脚"]', '纤细金属直腿/锥腿，离地间隙大'),
('six_dim_D', 'FS-敦实柱腿', '敦实柱腿', 'FS', 4, '["粗腿","方块脚","矮粗脚"]', '粗短块状或柱状脚，视觉厚重'),
('six_dim_D', 'FS-金属框架底座', '金属框架底座', 'FS', 5, '["铁架底座","外露框架","金属骨架"]', '座面以下由连续钢管/扁钢框架承托，框架外露'),
('six_dim_D', 'FS-雪橇底座', '雪橇底座', 'FS', 6, '["雪橇脚","滑橇底座","弓形架"]', '金属管沿地面形成前后连续滑橇状底架'),
('six_dim_D', 'FS-悬臂底座', '悬臂底座', 'FS', 7, '["悬臂椅","C形架","无后腿"]', '仅前部/单侧支撑，座面后端悬空无后腿'),
('six_dim_D', 'FS-中央柱底座', '中央柱底座', 'FS', 8, '["五星脚","圆盘底座","转椅底座","喇叭底座","郁金香底座"]', '单根中柱下接五星爪/圆盘/喇叭形底座，常可旋转'),
('six_dim_D', 'FS-摇椅底座', '摇椅底座', 'FS', 9, '["摇腿","弧形摇脚","摇摇椅"]', '底部为两根弧形摇杆，可前后摇晃'),
('six_dim_D', 'FS-悬浮底座', '悬浮底座', 'FS', 10, '["悬浮式","内收底座","悬空底座"]', '底座内收/隐藏，正视座体似漂浮（底部有阴影间隙）'),
('six_dim_D', 'FS-滚轮脚', '滚轮脚', 'FS', 11, '["带轮","脚轮","万向轮"]', '腿部末端可见滚轮'),
('six_dim_D', 'FS-异形/其他', '异形/其他', 'FS', 12, NULL, '不属于以上形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 F 维度 × FS 座椅/沙发（10 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_F', 'FS-光面软包', '光面软包', 'FS', 1, '["素面","平整面","无明显工艺"]', '表面平整绷紧，无装饰性缝迹（最常见的默认项）'),
('six_dim_F', 'FS-饱满蓬松软包', '饱满蓬松软包', 'FS', 2, '["饱满填充","羽绒感","云朵感","厚软包"]', '垫体鼓起外溢、边缘松垮下垂、褶皱自然'),
('six_dim_F', 'FS-薄垫紧凑软包', '薄垫紧凑软包', 'FS', 3, '["薄垫","薄软包","贴合坐垫"]', '垫体薄且紧贴框架，轮廓利落'),
('six_dim_F', 'FS-绗缝', '绗缝', 'FS', 4, '["车格子","间棉","菱形格缝线"]', '表面有规则缝线格纹/条纹'),
('six_dim_F', 'FS-拉扣', '拉扣', 'FS', 5, '["纽扣软包","拉点","tufted"]', '表面有规律分布的内凹扣点/纽扣'),
('six_dim_F', 'FS-褶皱/抽褶', '褶皱/抽褶', 'FS', 6, '["抓褶","毛毛虫褶皱","横向褶皱"]', '表面呈规律横向/放射状挤压褶皱'),
('six_dim_F', 'FS-分块面包块', '分块面包块', 'FS', 7, '["面包块","豆腐块分格","块状软包"]', '座面/靠背分成若干饱满凸起的方块或长条块'),
('six_dim_F', 'FS-局部软包', '局部软包', 'FS', 8, '["半软包","仅坐垫软包","座面垫"]', '仅座面（或仅靠背）有软包，其余为裸露框架/硬面'),
('six_dim_F', 'FS-无软包', '无软包', 'FS', 9, '["硬座","裸面","板面"]', '坐靠处为木/塑/金属硬面，无任何软垫'),
('six_dim_F', 'FS-异形/其他', '异形/其他', 'FS', 10, NULL, '不属于以上工艺')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 A 维度 × SF 沙发（同 FS 清单）（12 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_A', 'SF-一字型', '一字型', 'SF', 1, '["直排","直列"]', '正视呈一条直线，无转角无延伸位'),
('six_dim_A', 'SF-L型/转角组合', 'L型/转角组合', 'SF', 2, '["转角沙发","贵妃位","贵妃榻","L形组合"]', '座位向一侧拐出或一端延伸出无靠背长躺位'),
('six_dim_A', 'SF-方盒形', '方盒形', 'SF', 3, '["豆腐块","方块沙发","盒子形"]', '外轮廓方正利落、棱角分明、厚度均匀的体块感'),
('six_dim_A', 'SF-弧形/环抱形', '弧形/环抱形', 'SF', 4, '["圆弧形","月牙形","腰果形","帆船沙发"]', '整体呈弧线或两侧向内环抱的曲线轮廓'),
('six_dim_A', 'SF-低矮阔坐形', '低矮阔坐形', 'SF', 5, '["云朵沙发","低趴沙发","地平线沙发"]', '整体明显低矮、坐面宽大松软、重心贴地'),
('six_dim_A', 'SF-蛋形/球形', '蛋形/球形', 'SF', 6, '["蛋椅","蛋壳椅","球椅","太空舱椅"]', '座椅主体呈蛋/球形壳体，人被包裹在壳内'),
('six_dim_A', 'SF-贝壳/花瓣形', '贝壳/花瓣形', 'SF', 7, '["贝壳椅","扇贝椅","花瓣椅","微笑椅"]', '座面靠背呈展开的扇形/瓣状壳体，边缘上翘'),
('six_dim_A', 'SF-分节柱形', '分节柱形', 'SF', 8, '["毛毛虫沙发","褶皱沙发","Togo式"]', '无外露硬骨架，由横向分节/褶皱段堆叠成低矮长条'),
('six_dim_A', 'SF-外露骨架形', '外露骨架形', 'SF', 9, '["A字架形","骨架外露","框架式"]', '木/金属骨架构成整椅主体轮廓（含靠背扶手），软包嵌挂其间'),
('six_dim_A', 'SF-沙漏形/收腰', '沙漏形/收腰', 'SF', 10, '["收腰","细腰"]', '腰线明显内收，上下两端外张'),
('six_dim_A', 'SF-模块化组合', '模块化组合', 'SF', 11, '["模块沙发","自由组合","积木沙发"]', '可见多个独立相同模块拼接，模块间接缝清晰'),
('six_dim_A', 'SF-异形/其他', '异形/其他', 'SF', 12, '["不规则造型","艺术造型"]', '不属于以上任何一种的雕塑感/不规则轮廓')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 B 维度 × SF 沙发（同 FS 清单）（12 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_B', 'SF-中高靠背', '中高靠背', 'SF', 1, '["标准靠背","中靠背"]', '靠背顶约在坐姿肩部附近，最常见'),
('six_dim_B', 'SF-低靠背', '低靠背', 'SF', 2, '["矮靠背","半靠背"]', '靠背明显低于肩部，仅及腰背部'),
('six_dim_B', 'SF-高靠背', '高靠背', 'SF', 3, '["高背","带头枕靠背"]', '靠背高过头部，可支撑头颈'),
('six_dim_B', 'SF-翼形包裹靠背', '翼形包裹靠背', 'SF', 4, '["翼背","耳朵靠背","包围式靠背","大象耳朵"]', '靠背两侧向前伸出侧翼，环抱头部'),
('six_dim_B', 'SF-分段靠包', '分段靠包', 'SF', 5, '["多靠枕","分离靠包","面包块靠背","活动靠包"]', '靠背由多个独立可移动靠包排列组成'),
('six_dim_B', 'SF-板面壳体靠背', '板面壳体靠背', 'SF', 6, '["曲木靠背","一体板背","贝壳靠背","塑料壳背"]', '靠背为一整片无分缝的弯曲板/壳体'),
('six_dim_B', 'SF-条形/梳背靠背', '条形/梳背靠背', 'SF', 7, '["竖条靠背","格栅靠背","温莎式","竖棂"]', '靠背由多根竖向细条/梳齿状杆件构成，有间隙'),
('six_dim_B', 'SF-Y形/叉骨靠背', 'Y形/叉骨靠背', 'SF', 8, '["叉骨椅","Y椅","Wishbone"]', '靠背中央为单根 Y 形（叉骨形）支撑构件'),
('six_dim_B', 'SF-编织镂空靠背', '编织镂空靠背', 'SF', 9, '["藤编靠背","绳编靠背","网面靠背"]', '靠背为编织/网状面，可见透空缝隙'),
('six_dim_B', 'SF-无靠背', '无靠背', 'SF', 10, '["无背","榻式"]', '坐面之后无任何靠背构件'),
('six_dim_B', 'SF-可调节/翻折靠背', '可调节/翻折靠背', 'SF', 11, '["可调靠背","活动头枕","档位靠背","可躺靠背"]', '可见铰链/档位结构，或靠背处于明显倾躺状态'),
('six_dim_B', 'SF-异形/其他', '异形/其他', 'SF', 12, NULL, '不属于以上形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 C 维度 × SF 沙发（同 FS 清单）（11 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_C', 'SF-无扶手', '无扶手', 'SF', 1, '["光杆","无臂"]', '座面两侧无任何扶手构件'),
('six_dim_C', 'SF-标准方扶手', '标准方扶手', 'SF', 2, '["直扶手","方扶手","常规扶手"]', '高度接近靠背、截面方正的常规软包扶手'),
('six_dim_C', 'SF-宽厚扶手', '宽厚扶手', 'SF', 3, '["宽扶手","厚扶手","面包扶手","大软垫扶手"]', '扶手又宽又厚，顶面可置物/坐人'),
('six_dim_C', 'SF-低扶手', '低扶手', 'SF', 4, '["矮扶手","低平扶手"]', '扶手仅略高于座面，明显低于标准高度'),
('six_dim_C', 'SF-卷边外翻扶手', '卷边外翻扶手', 'SF', 5, '["卷扶手","外翻扶手","美式卷臂"]', '扶手顶端向外/向前翻卷成圆卷'),
('six_dim_C', 'SF-斜面/梯形扶手', '斜面/梯形扶手', 'SF', 6, '["斜扶手","楔形扶手"]', '扶手呈内斜面或上窄下宽的楔形'),
('six_dim_C', 'SF-环形/圈形扶手', '环形/圈形扶手', 'SF', 7, '["圈扶手","圆扶手","环抱扶手"]', '扶手与靠背上沿连成连续圆环/半环'),
('six_dim_C', 'SF-细杆金属扶手', '细杆金属扶手', 'SF', 8, '["铁艺扶手","金属细扶手","线条扶手"]', '扶手由细圆管/扁钢线框构成'),
('six_dim_C', 'SF-木面扶手', '木面扶手', 'SF', 9, '["实木扶手","外露木扶手","木框扶手"]', '扶手可见完整木质面（按可见外观判定，不论真实材质）'),
('six_dim_C', 'SF-一体成型扶手', '一体成型扶手', 'SF', 10, '["一体扶手","壳体扶手"]', '扶手与座面/靠背为同一连续壳体，无分缝'),
('six_dim_C', 'SF-异形/其他', '异形/其他', 'SF', 11, NULL, '不属于以上形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 D 维度 × SF 沙发（同 FS 清单）（12 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_D', 'SF-落地底座', '落地底座', 'SF', 1, '["落地式","无可见腿","贴地"]', '座体底边直接落地，看不到任何腿'),
('six_dim_D', 'SF-实木腿', '实木腿', 'SF', 2, '["木腿","实木脚","锥形木腿"]', '可见四条（或更多）木质腿，常为锥形/斜撑'),
('six_dim_D', 'SF-细金属腿', '细金属腿', 'SF', 3, '["金属细腿","铁艺细腿","细高脚"]', '纤细金属直腿/锥腿，离地间隙大'),
('six_dim_D', 'SF-敦实柱腿', '敦实柱腿', 'SF', 4, '["粗腿","方块脚","矮粗脚"]', '粗短块状或柱状脚，视觉厚重'),
('six_dim_D', 'SF-金属框架底座', '金属框架底座', 'SF', 5, '["铁架底座","外露框架","金属骨架"]', '座面以下由连续钢管/扁钢框架承托，框架外露'),
('six_dim_D', 'SF-雪橇底座', '雪橇底座', 'SF', 6, '["雪橇脚","滑橇底座","弓形架"]', '金属管沿地面形成前后连续滑橇状底架'),
('six_dim_D', 'SF-悬臂底座', '悬臂底座', 'SF', 7, '["悬臂椅","C形架","无后腿"]', '仅前部/单侧支撑，座面后端悬空无后腿'),
('six_dim_D', 'SF-中央柱底座', '中央柱底座', 'SF', 8, '["五星脚","圆盘底座","转椅底座","喇叭底座","郁金香底座"]', '单根中柱下接五星爪/圆盘/喇叭形底座，常可旋转'),
('six_dim_D', 'SF-摇椅底座', '摇椅底座', 'SF', 9, '["摇腿","弧形摇脚","摇摇椅"]', '底部为两根弧形摇杆，可前后摇晃'),
('six_dim_D', 'SF-悬浮底座', '悬浮底座', 'SF', 10, '["悬浮式","内收底座","悬空底座"]', '底座内收/隐藏，正视座体似漂浮（底部有阴影间隙）'),
('six_dim_D', 'SF-滚轮脚', '滚轮脚', 'SF', 11, '["带轮","脚轮","万向轮"]', '腿部末端可见滚轮'),
('six_dim_D', 'SF-异形/其他', '异形/其他', 'SF', 12, NULL, '不属于以上形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 F 维度 × SF 沙发（同 FS 清单）（10 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_F', 'SF-光面软包', '光面软包', 'SF', 1, '["素面","平整面","无明显工艺"]', '表面平整绷紧，无装饰性缝迹（最常见的默认项）'),
('six_dim_F', 'SF-饱满蓬松软包', '饱满蓬松软包', 'SF', 2, '["饱满填充","羽绒感","云朵感","厚软包"]', '垫体鼓起外溢、边缘松垮下垂、褶皱自然'),
('six_dim_F', 'SF-薄垫紧凑软包', '薄垫紧凑软包', 'SF', 3, '["薄垫","薄软包","贴合坐垫"]', '垫体薄且紧贴框架，轮廓利落'),
('six_dim_F', 'SF-绗缝', '绗缝', 'SF', 4, '["车格子","间棉","菱形格缝线"]', '表面有规则缝线格纹/条纹'),
('six_dim_F', 'SF-拉扣', '拉扣', 'SF', 5, '["纽扣软包","拉点","tufted"]', '表面有规律分布的内凹扣点/纽扣'),
('six_dim_F', 'SF-褶皱/抽褶', '褶皱/抽褶', 'SF', 6, '["抓褶","毛毛虫褶皱","横向褶皱"]', '表面呈规律横向/放射状挤压褶皱'),
('six_dim_F', 'SF-分块面包块', '分块面包块', 'SF', 7, '["面包块","豆腐块分格","块状软包"]', '座面/靠背分成若干饱满凸起的方块或长条块'),
('six_dim_F', 'SF-局部软包', '局部软包', 'SF', 8, '["半软包","仅坐垫软包","座面垫"]', '仅座面（或仅靠背）有软包，其余为裸露框架/硬面'),
('six_dim_F', 'SF-无软包', '无软包', 'SF', 9, '["硬座","裸面","板面"]', '坐靠处为木/塑/金属硬面，无任何软垫'),
('six_dim_F', 'SF-异形/其他', '异形/其他', 'SF', 10, NULL, '不属于以上工艺')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 A 维度 × TB 茶几（10 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_A', 'TB-圆形', '圆形', 'TB', 1, '["圆几","大小圆"]', '俯视台面为正圆或近圆'),
('six_dim_A', 'TB-方形', '方形', 'TB', 2, '["方几","正方形茶几"]', '俯视四边近等长、四角分明（含近方矩形）'),
('six_dim_A', 'TB-矩形', '矩形', 'TB', 3, '["长方形茶几","长几"]', '俯视明显长宽不等的直边形'),
('six_dim_A', 'TB-跑道形', '跑道形', 'TB', 4, '["胶囊形","腰果形","长圆形","腰子形"]', '两端半圆+中间直边的拉长圆弧轮廓'),
('six_dim_A', 'TB-鹅卵石形', '鹅卵石形', 'TB', 5, '["蛋形","水滴形","不规则有机形"]', '轮廓为无直边的自由曲线有机形'),
('six_dim_A', 'TB-C形', 'C形', 'TB', 6, '["C型边几","U形边几","沙发边桌","嵌入式边几"]', '侧视呈C字悬臂，底座可插入沙发/床底'),
('six_dim_A', 'TB-鼓形/墩式', '鼓形/墩式', 'TB', 7, '["鼓凳茶几","圆墩茶几","柱墩茶几"]', '整体为一个实心鼓/墩体，无独立细腿'),
('six_dim_A', 'TB-托盘式', '托盘式', 'TB', 8, '["托盘茶几","围边茶几","碟形茶几"]', '俯视整体呈碟形/托盘轮廓且台面围边上翻（围边工艺归 C 维度）'),
('six_dim_A', 'TB-组合套几', '组合套几', 'TB', 9, '["子母茶几","大小组合","套几","高低组合"]', '两张以上大小/高低茶几嵌套或成组出现'),
('six_dim_A', 'TB-异形/其他', '异形/其他', 'TB', 10, '["不规则形","艺术造型"]', '无法归入上述类别的特殊轮廓')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 B 维度 × TB 茶几（7 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_B', 'TB-薄台面', '薄台面', 'TB', 1, '["薄板台面","极简薄边"]', '侧视台面单薄一片（厚度相对台面宽度比例小）'),
('six_dim_B', 'TB-厚台面', '厚台面', 'TB', 2, '["厚板台面","大板面"]', '侧视台面明显厚实有体量感'),
('six_dim_B', 'TB-悬浮台面', '悬浮台面', 'TB', 3, '["悬空台面","漂浮台面"]', '台面与支撑间可见内收/缝隙，似漂浮（支撑形态正常）'),
('six_dim_B', 'TB-内嵌/下沉台面', '内嵌/下沉台面', 'TB', 4, '["内凹台面","嵌入式台面"]', '面心低于边框，形成浅槽或嵌板结构'),
('six_dim_B', 'TB-双层台面', '双层台面', 'TB', 5, '["上下双层","夹层台面"]', '可见上下两层平行台面'),
('six_dim_B', 'TB-异形拼色/拼接台面', '异形拼色/拼接台面', 'TB', 6, '["拼色台面","组合台面"]', '台面由两种以上材质/色块拼接'),
('six_dim_B', 'TB-其他', '其他', 'TB', 7, NULL, '无法归类的台面构造')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 C 维度 × TB 茶几（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_C', 'TB-直边', '直边', 'TB', 1, '["直角边","平边"]', '边缘为垂直利落的直切面'),
('six_dim_C', 'TB-倒角边', '倒角边', 'TB', 2, '["斜边","切角边","斜切边"]', '边缘可见明显斜切坡面/斜面反光带'),
('six_dim_C', 'TB-圆弧边', '圆弧边', 'TB', 3, '["圆角边","R角","磨圆边"]', '边缘倒圆过渡，无棱角'),
('six_dim_C', 'TB-马肚边', '马肚边', 'TB', 4, '["鸭嘴边","法国边","弧腹边"]', '边缘外凸成连续饱满弧线'),
('six_dim_C', 'TB-瀑布边', '瀑布边', 'TB', 5, '["下挂边","垂边","waterfall"]', '台面材质沿侧边垂直下延至支撑/地面'),
('six_dim_C', 'TB-自然边', '自然边', 'TB', 6, '["原木边","树皮边","随形边"]', '边缘保留木材天然起伏/树皮轮廓'),
('six_dim_C', 'TB-围边', '围边', 'TB', 7, '["挡水边","立边","翻边","托盘边"]', '边缘向上凸起一圈挡沿（托盘式茶几的围边工艺归此维度）'),
('six_dim_C', 'TB-水波纹边', '水波纹边', 'TB', 8, '["热熔边","波浪边","熔岩边"]', '边缘呈不规则流动波浪起伏'),
('six_dim_C', 'TB-异形/其他', '异形/其他', 'TB', 9, NULL, '其他边缘处理')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 D 维度 × TB 茶几（11 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_D', 'TB-细直腿', '细直腿', 'TB', 1, '["细腿","直脚","细圆腿"]', '3~4根纤细垂直腿支撑'),
('six_dim_D', 'TB-锥形腿', '锥形腿', 'TB', 2, '["锥形脚","上粗下细腿","斜锥腿"]', '腿自上而下逐渐收细'),
('six_dim_D', 'TB-外八腿', '外八腿', 'TB', 3, '["八字腿","斜腿","A字腿"]', '腿向外倾斜张开呈八字'),
('six_dim_D', 'TB-粗柱腿', '粗柱腿', 'TB', 4, '["敦实柱腿","墩柱腿","象腿","粗圆/方柱"]', '单根或多根粗壮柱状支撑'),
('six_dim_D', 'TB-金属框架', '金属框架', 'TB', 5, '["铁艺框架","口字架","U形架","方框腿"]', '金属管/板构成框式支撑'),
('six_dim_D', 'TB-交叉底座', '交叉底座', 'TB', 6, '["X形底座","交叉腿","剪刀腿"]', '支撑件交叉成X/剪刀形'),
('six_dim_D', 'TB-单柱圆盘底座', '单柱圆盘底座', 'TB', 7, '["郁金香底座","喇叭底座","独柱底盘"]', '中央单柱+落地圆/喇叭盘'),
('six_dim_D', 'TB-悬浮底座', '悬浮底座', 'TB', 8, '["内收底座","隐形底座","亚克力底座"]', '底座明显内收/透明，台面似悬空'),
('six_dim_D', 'TB-落地式', '落地式', 'TB', 9, '["箱式底座","落地围板","满底"]', '支撑为落地箱体/围板，不见腿'),
('six_dim_D', 'TB-无腿墩式', '无腿墩式', 'TB', 10, '["整体墩","实心墩"]', '整器为一落地实心墩体，无腿可辨'),
('six_dim_D', 'TB-异形/其他', '异形/其他', 'TB', 11, NULL, '其他支撑形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 F 维度 × TB 茶几（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_F', 'TB-无功能件', '无功能件', 'TB', 1, '["固定式","纯台面"]', '无任何附加可动/储物结构（默认兜底）'),
('six_dim_F', 'TB-抽屉', '抽屉', 'TB', 2, '["带抽茶几"]', '立面可见抽屉面板/拉手'),
('six_dim_F', 'TB-层板', '层板', 'TB', 3, '["隔板","置物层","开放格"]', '台面下可见开放层板/隔层'),
('six_dim_F', 'TB-升降台面', '升降台面', 'TB', 4, '["升降茶几","Lift-top","可升桌板"]', '台面可抬升，可见铰链/气压杆结构'),
('six_dim_F', 'TB-旋转功能件', '旋转功能件', 'TB', 5, '["旋转台面","转动盘","旋转层"]', '可见可转动圆盘/旋转层结构'),
('six_dim_F', 'TB-折叠', '折叠', 'TB', 6, '["折叠茶几","翻折面"]', '可见折叠铰链/可收折的腿或面'),
('six_dim_F', 'TB-滚轮', '滚轮', 'TB', 7, '["带轮茶几","移动茶几"]', '底部可见脚轮/万向轮'),
('six_dim_F', 'TB-套叠收纳', '套叠收纳', 'TB', 8, '["可叠放","嵌套收纳"]', '小几可完全收入大几之下'),
('six_dim_F', 'TB-其他', '其他', 'TB', 9, NULL, '其他可见功能件')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 A 维度 × DT 餐桌（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_A', 'DT-长桌', '长桌', 'DT', 1, '["长方形餐桌","条桌","长条桌"]', '俯视为长矩形，市场绝对主力'),
('six_dim_A', 'DT-圆桌', '圆桌', 'DT', 2, '["圆餐桌","大圆桌"]', '俯视为正圆'),
('six_dim_A', 'DT-方桌', '方桌', 'DT', 3, '["方餐桌","八仙桌","四人方桌"]', '俯视四边等长'),
('six_dim_A', 'DT-椭圆桌', '椭圆桌', 'DT', 4, '["椭圆形餐桌","蛋形桌"]', '俯视为规则椭圆'),
('six_dim_A', 'DT-跑道形', '跑道形', 'DT', 5, '["胶囊形","腰果形","长圆桌"]', '两端半圆+直边的拉长轮廓'),
('six_dim_A', 'DT-半圆桌', '半圆桌', 'DT', 6, '["半月桌","靠墙半圆"]', '一侧直边靠墙、一侧半圆'),
('six_dim_A', 'DT-岛台一体桌', '岛台一体桌', 'DT', 7, '["岛台餐桌","餐岛一体","中岛台"]', '桌与厨房岛台连成一体的组合形态'),
('six_dim_A', 'DT-吧台桌', '吧台桌', 'DT', 8, '["吧桌","高脚桌","高吧桌"]', '明显高台面（约90cm及以上）配高脚凳'),
('six_dim_A', 'DT-异形/其他', '异形/其他', 'DT', 9, '["不规则桌"]', '其他轮廓')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 B 维度 × DT 餐桌（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_B', 'DT-平板薄面', '平板薄面', 'DT', 1, '["薄边平板","薄板台面"]', '侧视台面单薄平整'),
('six_dim_B', 'DT-厚台面', '厚台面', 'DT', 2, '["厚板","大板台面"]', '侧视台面厚实有分量'),
('six_dim_B', 'DT-悬浮台面', '悬浮台面', 'DT', 3, '["悬空台面"]', '台面与底座间内收/留缝似漂浮'),
('six_dim_B', 'DT-转盘台面', '转盘台面', 'DT', 4, '["带转盘桌面","双层圆面","旋转餐盘"]', '圆桌面中央可见可转动转盘（转盘特征统一归此维度）'),
('six_dim_B', 'DT-翻板台面', '翻板台面', 'DT', 5, '["蝶形翻板","折叠面板"]', '桌面可见翻折板与铰链拼缝'),
('six_dim_B', 'DT-拼缝台面', '拼缝台面', 'DT', 6, '["拼板台面","伸缩缝面"]', '桌面中部可见伸缩拼接缝/轨道线'),
('six_dim_B', 'DT-内嵌台面', '内嵌台面', 'DT', 7, '["嵌板面","框中嵌面"]', '面板嵌入边框，材质混搭'),
('six_dim_B', 'DT-围边台面', '围边台面', 'DT', 8, '["挡边面","托盘面"]', '桌面边缘上翻有围挡'),
('six_dim_B', 'DT-其他', '其他', 'DT', 9, NULL, '其他台面构造')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 C 维度 × DT 餐桌（8 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_C', 'DT-直边', '直边', 'DT', 1, '["直角边","平边"]', '边缘垂直利落'),
('six_dim_C', 'DT-圆角边', '圆角边', 'DT', 2, '["圆弧边","R角","磨圆边"]', '角部/边缘倒圆'),
('six_dim_C', 'DT-倒角边', '倒角边', 'DT', 3, '["斜边","切角边"]', '边缘可见斜切坡面'),
('six_dim_C', 'DT-马肚边', '马肚边', 'DT', 4, '["鸭嘴边","弧腹边","法国边"]', '边缘外凸成饱满连续弧线'),
('six_dim_C', 'DT-瀑布边', '瀑布边', 'DT', 5, '["下挂边","垂边","waterfall edge"]', '台面材质沿侧边垂直下延'),
('six_dim_C', 'DT-自然边', '自然边', 'DT', 6, '["原木边","随形边"]', '保留木材天然轮廓的边缘'),
('six_dim_C', 'DT-裙边/立水', '裙边/立水', 'DT', 7, '["围板","牙板","束腰"]', '台面下沿有一圈可见围板/牙条结构'),
('six_dim_C', 'DT-异形/其他', '异形/其他', 'DT', 8, NULL, '其他边缘/结构')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 D 维度 × DT 餐桌（12 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_D', 'DT-四直腿', '四直腿', 'DT', 1, '["直腿","四方腿","立柱腿"]', '四角各一根垂直腿'),
('six_dim_D', 'DT-外八腿', '外八腿', 'DT', 2, '["八字腿","斜腿","A字腿"]', '腿向外张开呈八字'),
('six_dim_D', 'DT-锥形腿', '锥形腿', 'DT', 3, '["锥形脚","收细腿"]', '腿上粗下细逐渐收分'),
('six_dim_D', 'DT-喇叭/郁金香底座', '喇叭/郁金香底座', 'DT', 4, '["喇叭腿","郁金香脚","独柱圆盘"]', '中央单柱下接喇叭形圆盘'),
('six_dim_D', 'DT-粗柱腿', '粗柱腿', 'DT', 5, '["大象腿","墩柱腿","粗方/圆柱"]', '粗壮柱状腿，体量感强'),
('six_dim_D', 'DT-T形/一字底座', 'T形/一字底座', 'DT', 6, '["T字腿","一字脚架"]', '两端各一T字/一字横脚支撑'),
('six_dim_D', 'DT-工字/H形底座', '工字/H形底座', 'DT', 7, '["工字架","H形腿"]', '侧视呈工/H形的框架支撑'),
('six_dim_D', 'DT-交叉底座', '交叉底座', 'DT', 8, '["X形底座","交叉腿","叉骨腿"]', '支撑交叉成X形'),
('six_dim_D', 'DT-U形/口字框架', 'U形/口字框架', 'DT', 9, '["口字腿","U形架","框式腿"]', '两端各一封闭框式支撑'),
('six_dim_D', 'DT-悬浮/内收底座', '悬浮/内收底座', 'DT', 10, '["悬浮底座","隐形底座"]', '底座深内收或透明，桌面似悬空'),
('six_dim_D', 'DT-落地箱式', '落地箱式', 'DT', 11, '["箱体底座","岛台落地柜"]', '支撑为落地柜体/箱体'),
('six_dim_D', 'DT-异形/其他', '异形/其他', 'DT', 12, NULL, '其他支撑形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 F 维度 × DT 餐桌（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_F', 'DT-固定式', '固定式', 'DT', 1, '["不可伸缩","整板"]', '桌面一整块，无变形结构'),
('six_dim_F', 'DT-伸缩式', '伸缩式', 'DT', 2, '["抽拉伸缩","导轨伸缩","加长桌"]', '桌面可沿导轨拉开加长（可见伸缩缝/导轨）'),
('six_dim_F', 'DT-折叠式', '折叠式', 'DT', 3, '["折叠桌","翻板桌","蝶形折叠"]', '桌板/腿可翻折收合，可见铰链'),
('six_dim_F', 'DT-旋转展开', '旋转展开', 'DT', 4, '["旋转变径","旋转伸缩圆桌"]', '圆桌旋开后拼板展开变大'),
('six_dim_F', 'DT-升降', '升降', 'DT', 5, '["升降餐桌","茶几餐桌两用"]', '桌面高度可调（气压/电动柱可见）'),
('six_dim_F', 'DT-带储物', '带储物', 'DT', 6, '["带抽屉","带柜餐桌"]', '桌体可见抽屉/柜门'),
('six_dim_F', 'DT-带电器件', '带电器件', 'DT', 7, '["电磁炉餐桌","暖菜板桌","火锅桌"]', '桌面可见嵌入式电磁炉/暖菜板/插座面板'),
('six_dim_F', 'DT-带滚轮', '带滚轮', 'DT', 8, '["移动餐桌","带轮岛台"]', '底部可见脚轮'),
('six_dim_F', 'DT-其他', '其他', 'DT', 9, NULL, '其他可见功能')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 A 维度 × FC 柜类（8 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_A', 'FC-矮柜', '矮柜', 'FC', 1, '["地柜","半高柜","矮边柜","低柜"]', '高度齐腰及以下、横长比例的独立柜体'),
('six_dim_A', 'FC-高柜', '高柜', 'FC', 2, '["立柜","通顶柜","到顶柜","一门到顶"]', '高度明显超过人胸/到顶、竖长比例'),
('six_dim_A', 'FC-组合柜', '组合柜', 'FC', 3, '["高低组合柜","模块柜","电视墙柜","满墙柜"]', '多个柜体单元拼接、高低错落或满墙一体'),
('six_dim_A', 'FC-斗柜', '斗柜', 'FC', 4, '["三斗柜","四斗柜","五斗柜","多斗柜"]', '竖向或横向叠放多个等大抽屉、无门或少量门'),
('six_dim_A', 'FC-转角柜', '转角柜', 'FC', 5, '["L型柜","角柜","拐角柜","三角柜"]', '贴合两面墙转角、俯视呈L形或三角形'),
('six_dim_A', 'FC-弧形柜', '弧形柜', 'FC', 6, '["圆弧柜","圆角柜","弧形边柜","拱形柜"]', '侧板或转角为圆弧曲面而非直角'),
('six_dim_A', 'FC-隔断柜', '隔断柜', 'FC', 7, '["博古架柜","双面柜","镂空置物柜"]', '柜体通透双面可用、作空间分隔'),
('six_dim_A', 'FC-其他', '其他', 'FC', 8, NULL, '无法归入以上形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 B 维度 × FC 柜类（11 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_B', 'FC-平板门', '平板门', 'FC', 1, '["光板门","双饰面门","PET门板","肤感门"]', '门面平整无造型、无压线'),
('six_dim_B', 'FC-造型门', '造型门', 'FC', 2, '["吸塑门","模压门","拼框门","法式线条门","回字门"]', '门面带内凹/凸起的框线造型'),
('six_dim_B', 'FC-骨骼线门', '骨骼线门', 'FC', 3, '["骨骼门","外凸线条门","井字/回字线条门"]', '门板表面有外凸装饰木线条且常兼作拉手'),
('six_dim_B', 'FC-格栅门', '格栅门', 'FC', 4, '["竖条纹门","木格栅门","栅格门","长城板门"]', '门面为连续竖向凸条纹或镂空格栅'),
('six_dim_B', 'FC-藤编门', '藤编门', 'FC', 5, '["藤面门","藤编框门","编藤柜门"]', '门框内嵌编织藤面、可见经纬编织纹'),
('six_dim_B', 'FC-长虹玻璃门', '长虹玻璃门', 'FC', 6, '["竖纹玻璃门","瓦楞玻璃门"]', '玻璃面带竖向压花条纹、朦胧透光'),
('six_dim_B', 'FC-玻璃门', '玻璃门', 'FC', 7, '["清玻门","灰玻门","茶玻门","铝框玻璃门"]', '透明/有色平玻璃、柜内物品可见'),
('six_dim_B', 'FC-移门', '移门', 'FC', 8, '["推拉门","趟门","滑门"]', '门板左右滑轨平移开启、有重叠门扇'),
('six_dim_B', 'FC-开放格为主', '开放格为主', 'FC', 9, '["敞口柜","格子柜","无门柜"]', '立面大部分为无门敞口格'),
('six_dim_B', 'FC-抽屉为主', '抽屉为主', 'FC', 10, '["全抽屉柜","多抽柜"]', '立面大部分为抽屉面板'),
('six_dim_B', 'FC-其他', '其他', 'FC', 11, '["百叶门","软包门"]', '百叶门、软包门等少见形式')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 C 维度 × FC 柜类（8 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_C', 'FC-明装拉手', '明装拉手', 'FC', 1, '["外装拉手","明拉手","圆钮/长条/黄铜把手"]', '拉手凸出安装于门板表面'),
('six_dim_C', 'FC-无拉手', '无拉手', 'FC', 2, '["反弹器","按压弹开","碰碰开"]', '门面完全平整无任何拉手/凹槽'),
('six_dim_C', 'FC-铣槽拉手', '铣槽拉手', 'FC', 3, '["凹槽拉手","J型/C型槽","牛角槽","一字槽"]', '门板边或面上铣出同色暗槽作抠手'),
('six_dim_C', 'FC-斜切拉手', '斜切拉手', 'FC', 4, '["45°斜切","斜边拉手","切角拉手"]', '门板上/下沿45°斜切留缝作抠手位'),
('six_dim_C', 'FC-G型拉手', 'G型拉手', 'FC', 5, '["G型/L型/U型金属型材拉手","内嵌型材拉手"]', '柜体层板间嵌金属型材形成通长拉槽'),
('six_dim_C', 'FC-门板下延', '门板下延', 'FC', 6, '["门板下挂","门板加长","上延抠手"]', '门板比柜体长1-2cm，抠延伸边开门'),
('six_dim_C', 'FC-隐形拉手', '隐形拉手', 'FC', 7, '["线性隐形拉手","拇指拉手","嵌入式拉手"]', '门缝处极窄长条、存在感极低'),
('six_dim_C', 'FC-其他', '其他', 'FC', 8, '["皮拉手","旋转拉手"]', '皮拉手、旋转拉手等')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 D 维度 × FC 柜类（7 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_D', 'FC-落地式', '落地式', 'FC', 1, '["落地柜","围板落地","踢脚板底座"]', '柜体直接落地、底部为围板/踢脚线'),
('six_dim_D', 'FC-高脚', '高脚', 'FC', 2, '["细高腿","锥形木脚","实木脚"]', '四只细长脚抬高柜体、底部大空隙'),
('six_dim_D', 'FC-金属支脚', '金属支脚', 'FC', 3, '["金属脚","不锈钢脚","金色细脚","铁艺脚"]', '金属材质细脚或框架脚'),
('six_dim_D', 'FC-矮脚', '矮脚', 'FC', 4, '["小矮脚","方墩脚","离地缝脚"]', '脚高不超过15cm、留缝可过扫地机'),
('six_dim_D', 'FC-悬浮挂墙', '悬浮挂墙', 'FC', 5, '["挂墙柜","壁挂柜","悬空柜","吊柜"]', '柜体固定上墙、底部完全悬空'),
('six_dim_D', 'FC-带轮', '带轮', 'FC', 6, '["万向轮","滑轮柜","移动柜"]', '底部可见滚轮、可移动'),
('six_dim_D', 'FC-其他', '其他', 'FC', 7, '["旋转底座"]', '旋转底座等少见形式')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 F 维度 × FC 柜类（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_F', 'FC-隔层', '隔层', 'FC', 1, '["层板","可调层板","隔板分隔"]', '内部以水平层板分隔空间'),
('six_dim_F', 'FC-抽屉', '抽屉', 'FC', 2, '["内置抽屉","抽内分隔"]', '门内或外露抽屉收纳'),
('six_dim_F', 'FC-设备位', '设备位', 'FC', 3, '["视听位","机顶盒位","走线孔","插座位"]', '可见开放设备格、背板走线孔/插座'),
('six_dim_F', 'FC-酒架杯架', '酒架杯架', 'FC', 4, '["红酒格","酒格","酒杯挂架"]', '可见X/方格酒架或高脚杯倒挂架'),
('six_dim_F', 'FC-鞋柜结构', '鞋柜结构', 'FC', 5, '["斜插鞋架","翻斗鞋柜","翻转鞋架"]', '斜放鞋位或下翻斗门结构'),
('six_dim_F', 'FC-台面功能区', '台面功能区', 'FC', 6, '["操作台","水吧台","轨道插座","咖啡角"]', '中部留空台面+背板插座/管线位'),
('six_dim_F', 'FC-灯带', '灯带', 'FC', 7, '["感应灯","氛围灯带","展示灯"]', '层板下/柜内可见发光灯带'),
('six_dim_F', 'FC-挂物区', '挂物区', 'FC', 8, '["挂衣钩","洞洞板","挂杆"]', '开放挂衣/挂物区'),
('six_dim_F', 'FC-其他', '其他', 'FC', 9, '["旋转鞋架","抽拉台面"]', '旋转鞋架、抽拉台面等')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 A 维度 × BD 床（8 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_A', 'BD-齐边床', '齐边床', 'BD', 1, '["齐边设计","窄边床","省空间床"]', '床边与床垫基本齐平、无外扩床框'),
('six_dim_A', 'BD-内嵌床', '内嵌床', 'BD', 2, '["包边床","宽边床","床垫内嵌床"]', '床垫陷入床框、四周有明显宽床沿'),
('six_dim_A', 'BD-地台床', '地台床', 'BD', 3, '["榻榻米床","落地矮床","无腿床"]', '低矮落地台座、床垫直接置于地台'),
('six_dim_A', 'BD-箱体床', '箱体床', 'BD', 4, '["箱框床","厚床身床","高床体床"]', '床身整体厚实落地、呈箱子轮廓'),
('six_dim_A', 'BD-上下床', '上下床', 'BD', 5, '["高低床","双层床","子母床","上下铺"]', '上下两层床面+爬梯/梯柜'),
('six_dim_A', 'BD-半高床/高架床', '半高床/高架床', 'BD', 6, '["中高床","上床下桌","上床下柜"]', '床面抬高、床下为书桌/柜/活动空间'),
('six_dim_A', 'BD-异形造型床', '异形造型床', 'BD', 7, '["汽车床","房子床","城堡床","圆床"]', '整体为卡通/非常规几何造型'),
('six_dim_A', 'BD-其他', '其他', 'BD', 8, '["折叠床","壁床","墨菲床"]', '折叠床、壁床（墨菲床）等')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 B 维度 × BD 床（12 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_B', 'BD-软包大靠包', '软包大靠包', 'BD', 1, '["大靠枕","双靠包","饱满靠包","分段靠包"]', '床头为1-2个饱满突出的软靠包'),
('six_dim_B', 'BD-拉扣床头', '拉扣床头', 'BD', 2, '["拉点床头","纽扣床头","法式拉扣","铆钉床头"]', '软包表面有规则凹点纽扣拉花'),
('six_dim_B', 'BD-竖琴床头', '竖琴床头', 'BD', 3, '["竖琴床","温莎床","竖条床头","栅栏床屏"]', '床头由竖向细条/立柱排列构成'),
('six_dim_B', 'BD-平板薄床头', '平板薄床头', 'BD', 4, '["超薄床头","极简床屏","直板床头"]', '床头为薄而平整的一整块板/软包面'),
('six_dim_B', 'BD-折耳靠包', '折耳靠包', 'BD', 5, '["大象耳朵","象耳床","翻折耳朵","Baxter象耳"]', '靠包两侧可翻折下垂如大象耳朵'),
('six_dim_B', 'BD-信封床头', '信封床头', 'BD', 6, '["信封床","信封翻折靠头","皮带扣床头"]', '软包如信封翻折、饰皮带/五金扣'),
('six_dim_B', 'BD-云朵床头', '云朵床头', 'BD', 7, '["云朵床","花瓣床头","波浪软包"]', '床屏轮廓为圆润云朵/花瓣曲线'),
('six_dim_B', 'BD-拱形床头', '拱形床头', 'BD', 8, '["拱门床屏","法式拱门","圆弧床头"]', '床屏顶部为拱形/大圆弧线'),
('six_dim_B', 'BD-卡通造型床头', '卡通造型床头', 'BD', 9, '["猫耳床","兔耳床","皇冠床头"]', '床头带动物耳朵/卡通轮廓'),
('six_dim_B', 'BD-功能床头', '功能床头', 'BD', 10, '["置物床头","书架床头","储物床屏"]', '床屏带置物格/开放架/插座夜灯'),
('six_dim_B', 'BD-无床头', '无床头', 'BD', 11, '["无床屏","裸床架","榻榻米床"]', '无床头板、床尾床头同高或靠墙'),
('six_dim_B', 'BD-其他', '其他', 'BD', 12, '["屏风式","超宽屏床头"]', '屏风式、超宽屏床头等')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 C 维度 × BD 床（8 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_C', 'BD-齐边无床尾', '齐边无床尾', 'BD', 1, '["无床尾屏","低床尾","齐平床尾"]', '床尾与床垫齐平或更低、无遮挡'),
('six_dim_C', 'BD-高床尾屏', '高床尾屏', 'BD', 2, '["床尾板","美式床尾","高尾屏"]', '床尾有明显高出的屏板'),
('six_dim_C', 'BD-立柱床尾', '立柱床尾', 'BD', 3, '["罗马柱床","四柱床","床尾柱"]', '床尾带装饰立柱'),
('six_dim_C', 'BD-软包床尾', '软包床尾', 'BD', 4, '["软包尾板","床尾凳一体"]', '床尾为软包面或与床体同面料'),
('six_dim_C', 'BD-宽边床沿', '宽边床沿', 'BD', 5, '["宽床沿","可坐床边","平台床边"]', '床侧床沿宽大可坐可置物'),
('six_dim_C', 'BD-圆角床边', '圆角床边', 'BD', 6, '["圆弧收边","防撞圆边","圆润转角"]', '床边转角为圆弧无棱角'),
('six_dim_C', 'BD-铁艺床尾', '铁艺床尾', 'BD', 7, '["金属管床尾","铁艺花纹床围"]', '床尾为铁艺管材/花纹'),
('six_dim_C', 'BD-其他', '其他', 'BD', 8, '["弧形床尾","船型床尾"]', '弧形床尾、船型床尾等')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 D 维度 × BD 床（7 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_D', 'BD-实木脚', '实木脚', 'BD', 1, '["木腿","锥形木脚","实木床脚"]', '可见木质支脚（含中脚）'),
('six_dim_D', 'BD-金属脚', '金属脚', 'BD', 2, '["金属细脚","不锈钢脚","碳素钢脚","金色脚"]', '可见金属材质支脚'),
('six_dim_D', 'BD-矮脚', '矮脚', 'BD', 3, '["小矮脚","短脚","离地缝脚"]', '床底仅留小缝隙（约5-15cm）'),
('six_dim_D', 'BD-落地无脚', '落地无脚', 'BD', 4, '["全落地","围边落地","床裙落地"]', '床体四周直接落地不见脚'),
('six_dim_D', 'BD-悬浮底座', '悬浮底座', 'BD', 5, '["内收底座","悬浮床脚","灯带底座","悬浮床剪影"]', '支脚内缩视觉悬浮、常配床底灯（悬浮特征统一归此维度）'),
('six_dim_D', 'BD-排骨架床架', '排骨架床架', 'BD', 6, '["排骨架","床条架","卷闸排骨条"]', '床面由横向木条排列构成（无床垫图可见时适用）'),
('six_dim_D', 'BD-其他', '其他', 'BD', 7, '["万向轮脚","气压升降脚"]', '万向轮脚、气压升降脚等')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 F 维度 × BD 床（8 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_F', 'BD-无储物', '无储物', 'BD', 1, '["框架床","空床底","普通床架"]', '床底通透或封闭但无任何储物开启结构'),
('six_dim_F', 'BD-气压上掀储物', '气压上掀储物', 'BD', 2, '["高箱床","气压杆床","液压箱体床","油压床"]', '床板连床垫整体可上掀、床体为大箱仓'),
('six_dim_F', 'BD-床体抽屉', '床体抽屉', 'BD', 3, '["侧抽床","床尾抽屉","三抽储物床"]', '床侧/床尾可见抽屉面板与拉手缝'),
('six_dim_F', 'BD-床头功能区', '床头功能区', 'BD', 4, '["置物床头","充电床头","书架床头","夜灯床头"]', '床屏带格架/插座/灯等可见功能件'),
('six_dim_F', 'BD-床底灯带', '床底灯带', 'BD', 5, '["悬浮灯","感应夜灯","氛围灯"]', '床底沿可见灯带发光'),
('six_dim_F', 'BD-组合功能床', '组合功能床', 'BD', 6, '["上床下桌","梯柜床","床柜一体","榻榻米组合"]', '床与书桌/梯柜/衣柜连成一体'),
('six_dim_F', 'BD-拖床', '拖床', 'BD', 7, '["拖拉子床","抽拉床","子母拖床"]', '主床下藏可拉出的小床'),
('six_dim_F', 'BD-其他', '其他', 'BD', 8, '["电动床架","按摩功能"]', '电动床架、按摩功能等')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 A 维度 × BS 吧椅（7 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_A', 'BS-圆形座', '圆形座', 'BS', 1, '["圆凳面","圆盘座","圆面吧凳"]', '座面俯视呈正圆或椭圆形，无方向性'),
('six_dim_A', 'BS-方形座', '方形座', 'BS', 2, '["方凳面","矩形座","方座"]', '座面俯视呈正方形或矩形，可见直边直角'),
('six_dim_A', 'BS-曲壳座', '曲壳座', 'BS', 3, '["曲木座","弯板座","一体壳座","PP座壳"]', '座面为一体化成型曲面壳体，带人体工学下凹弧度'),
('six_dim_A', 'BS-马鞍座', '马鞍座', 'BS', 4, '["鞍形座","马鞍凳","W形座"]', '座面呈马鞍状前后翘起、中间下凹的W双曲面'),
('six_dim_A', 'BS-镂空铁座', '镂空铁座', 'BS', 5, '["拖拉机座","拖拉机凳","铸铁座","工业风座"]', '金属座面两侧凸起带镂空孔洞，形似老式拖拉机座'),
('six_dim_A', 'BS-马蹄形座', '马蹄形座', 'BS', 6, '["马蹄座","U形座","半圆口座"]', '座面后缘或前缘带U形/马蹄形缺口或轮廓'),
('six_dim_A', 'BS-其他', '其他', 'BS', 7, NULL, '不属于以上任何形态的座面')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 B 维度 × BS 吧椅（8 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_B', 'BS-无靠背', '无靠背', 'BS', 1, '["无背","光凳","吧凳"]', '座面上方完全无竖向支撑结构'),
('six_dim_B', 'BS-低靠背', '低靠背', 'BS', 2, '["半靠背","矮靠背","腰靠"]', '靠背高度仅及腰部，明显低于肩胛'),
('six_dim_B', 'BS-高靠背', '高靠背', 'BS', 3, '["全靠背","高背吧椅"]', '靠背向上延伸至肩胛及以上，形成完整背部支撑面'),
('six_dim_B', 'BS-环抱式靠背', '环抱式靠背', 'BS', 4, '["环绕靠背","一体壳背","天鹅椅式","蝴蝶背"]', '靠背呈弧形向前环抱包覆，与座壳连成有机曲面'),
('six_dim_B', 'BS-竖条靠背', '竖条靠背', 'BS', 5, '["梳背","温莎背","条背"]', '靠背由多根竖向细条排列构成，条间可见缝隙'),
('six_dim_B', 'BS-镂空网格靠背', '镂空网格靠背', 'BS', 6, '["镂空背","铁艺背","网格背","冲孔背"]', '靠背为带规则或不规则镂空图案的板面/网格'),
('six_dim_B', 'BS-编织靠背', '编织靠背', 'BS', 7, '["藤编背","绳编背","编带背"]', '靠背可见藤条/绳/织带交叉编织纹理'),
('six_dim_B', 'BS-其他', '其他', 'BS', 8, NULL, '不属于以上任何形态的靠背')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 C 维度 × BS 吧椅（6 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_C', 'BS-无扶手', '无扶手', 'BS', 1, '["光身","无臂"]', '座面两侧无任何供手臂搭放的结构'),
('six_dim_C', 'BS-双扶手', '双扶手', 'BS', 2, '["两侧扶手","独立扶手","全扶手"]', '座面左右各有一根独立于靠背的扶手杆/板'),
('six_dim_C', 'BS-一体环绕扶手', '一体环绕扶手', 'BS', 3, '["一体扶手","环抱扶手","壳式扶手"]', '扶手与靠背由同一曲面/杆件连续环绕成型，无断点'),
('six_dim_C', 'BS-小扶手', '小扶手', 'BS', 4, '["半扶手","短扶手","半截扶手"]', '扶手长度明显短于座面深度，仅覆盖后半段或呈短柱状'),
('six_dim_C', 'BS-环形扶手', '环形扶手', 'BS', 5, '["圆环扶手","皇冠扶手"]', '扶手为一整圈环形杆件环绕座面上方（低频，注意与座下脚踏圈区分）'),
('six_dim_C', 'BS-其他', '其他', 'BS', 6, NULL, '不属于以上任何形态的扶手')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 D 维度 × BS 吧椅（8 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_D', 'BS-气压升降底座', '气压升降底座', 'BS', 1, '["气压杆","升降底座","气杆圆盘"]', '座下可见单根金属气压柱+圆形平底盘，常带环形脚踏圈'),
('six_dim_D', 'BS-四脚底座', '四脚底座', 'BS', 2, '["四条腿","木脚","四腿架"]', '四根独立椅腿支撑，腿间常有横撑（踏脚撑）'),
('six_dim_D', 'BS-单柱圆盘底座', '单柱圆盘底座', 'BS', 3, '["固定圆盘","喇叭底座","郁金香脚","圆盘脚"]', '单根立柱下接一体成型圆盘/喇叭形盘，不可升降'),
('six_dim_D', 'BS-五星脚底座', '五星脚底座', 'BS', 4, '["五爪脚","五星脚","带轮底座"]', '中心柱下伸出五爪支脚且末端带滚轮'),
('six_dim_D', 'BS-螺旋升降底座', '螺旋升降底座', 'BS', 5, '["螺旋杆","旋转升降","丝杆升降"]', '座面靠螺纹丝杆旋转调节高度，座下可见螺杆结构'),
('six_dim_D', 'BS-雪橇脚底座', '雪橇脚底座', 'BS', 6, '["弓形脚","滑橇脚","钢筋弓架"]', '钢管弯曲成落地滑橇状连贯底架'),
('six_dim_D', 'BS-三脚底座', '三脚底座', 'BS', 7, '["三腿","三角架"]', '三根支腿呈三角分布支撑座面'),
('six_dim_D', 'BS-其他', '其他', 'BS', 8, NULL, '不属于以上任何形态的底座')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 F 维度 × BS 吧椅（6 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_F', 'BS-无软包', '无软包', 'BS', 1, '["硬面","光板","素面"]', '座面/靠背为裸露木、金属、塑料或藤面，无织物皮革覆盖'),
('six_dim_F', 'BS-薄垫', '薄垫', 'BS', 2, '["薄软包","平板垫","贴面垫"]', '座面覆一层扁平垫层，厚度薄、轮廓贴合座面'),
('six_dim_F', 'BS-厚软包', '厚软包', 'BS', 3, '["厚垫","饱满软包","面包座"]', '垫层明显隆起饱满，边缘可见鼓胀体量'),
('six_dim_F', 'BS-绗缝', '绗缝', 'BS', 4, '["车线格纹","菱形格","竖条绗缝","拉线"]', '软包表面有规则缝线分割出的格纹/条纹肌理'),
('six_dim_F', 'BS-拉扣', '拉扣', 'BS', 5, '["拉点","纽扣软包","Chesterfield"]', '软包表面有纽扣下陷形成的均匀凹点与放射褶皱'),
('six_dim_F', 'BS-其他', '其他', 'BS', 6, NULL, '不属于以上任何形态的软包')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 A 维度 × OF 办公家具（11 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_A', 'OF-办公椅', '办公椅', 'OF', 1, '["职员椅","转椅","电脑椅","老板椅","会议椅"]', '带靠背与底座的单人居坐家具'),
('six_dim_A', 'OF-职员桌', '职员桌', 'OF', 2, '["员工桌","电脑桌","开放式工位","办公桌"]', '单人/多人开放式条形工作桌，无围合屏风'),
('six_dim_A', 'OF-屏风工位', '屏风工位', 'OF', 3, '["卡位","卡座","隔断工位","屏风桌"]', '桌面被高于台面的屏风板半围合，形成独立格子间'),
('six_dim_A', 'OF-文件柜', '文件柜', 'OF', 4, '["资料柜","书柜","档案柜","铁皮柜","储物柜"]', '以竖向柜体与门/抽屉为主的储物家具，无工作台面'),
('six_dim_A', 'OF-会议桌', '会议桌', 'OF', 5, '["会议台","洽谈长桌"]', '可供多人围坐的长条/圆形大台面桌'),
('six_dim_A', 'OF-班台', '班台', 'OF', 6, '["大班台","老板桌","总裁桌","大班桌"]', '体量大、台面宽厚、带落地侧板与副柜的独立 executive 桌'),
('six_dim_A', 'OF-主管桌', '主管桌', 'OF', 7, '["经理桌","主管台"]', '体量介于班台与职员桌之间，常带小侧柜'),
('six_dim_A', 'OF-培训折叠桌', '培训折叠桌', 'OF', 8, '["折叠桌","条桌","翻板桌","培训桌"]', '桌腿或台面可折叠/翻转，便于收纳拼接'),
('six_dim_A', 'OF-洽谈桌', '洽谈桌', 'OF', 9, '["洽谈台","小圆桌","谈判桌"]', '小尺度圆/方台面，供2~4人近距离对坐'),
('six_dim_A', 'OF-升降桌', '升降桌', 'OF', 10, '["电动升降桌","站立办公桌"]', '可见粗壮双立柱升降腿，台面高度可调'),
('six_dim_A', 'OF-其他', '其他', 'OF', 11, '["前台接待台","讲台"]', '不属于以上任何品类形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 B 维度 × OF 办公家具（10 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_B', 'OF-一字台面', '一字台面', 'OF', 1, '["平面台面","矩形台面","直台面"]', '工作面为单一矩形平面，无转角无附加板'),
('six_dim_B', 'OF-L型台面', 'L型台面', 'OF', 2, '["转角台面","L台","拐角台面"]', '工作面由两个方向台面垂直相接成L形'),
('six_dim_B', 'OF-弧形台面', '弧形台面', 'OF', 3, '["鸭嘴边","弧边台","异型台缘"]', '台面前缘呈外凸弧线或波浪形而非直线'),
('six_dim_B', 'OF-带挡板', '带挡板', 'OF', 4, '["前挡板","桌挡","屏风挡板"]', '台面前缘下方或上方有竖直挡板遮挡视线'),
('six_dim_B', 'OF-网布靠背', '网布靠背', 'OF', 5, '["网背","透气网背","全网"]', '椅背为绷紧的半透明网状织物，可透见网格纹理'),
('six_dim_B', 'OF-软包靠背', '软包靠背', 'OF', 6, '["皮背","布背","海绵靠背"]', '椅背为皮革/织物包裹海绵的实心软包面'),
('six_dim_B', 'OF-硬壳靠背', '硬壳靠背', 'OF', 7, '["塑壳背","曲木背","一体壳背"]', '椅背为硬质一体成型壳体，无软包无网面'),
('six_dim_B', 'OF-玻璃柜门', '玻璃柜门', 'OF', 8, '["玻璃门书柜","玻门柜"]', '柜体正面为透明/半透明玻璃门扇，可透视内部'),
('six_dim_B', 'OF-封闭柜门', '封闭柜门', 'OF', 9, '["掩门","铁门","木门","实门柜"]', '柜体正面为不透明实体门扇'),
('six_dim_B', 'OF-其他', '其他', 'OF', 10, NULL, '不属于以上任何工作面/背部形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 C 维度 × OF 办公家具（8 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_C', 'OF-落地侧板', '落地侧板', 'OF', 1, '["侧板","封板","台脚板"]', '桌体两侧为从台面直达地面的整板支撑面'),
('six_dim_C', 'OF-副柜侧柜', '副柜侧柜', 'OF', 2, '["副台","附柜","侧柜","活动侧柜"]', '主台侧面依附连接的低柜/窄台面单元'),
('six_dim_C', 'OF-屏风隔断', '屏风隔断', 'OF', 3, '["屏风板","隔断板","卡位屏风"]', '工位之间/边缘竖立的高于台面的分隔板'),
('six_dim_C', 'OF-扶手', '扶手', 'OF', 4, '["椅扶手","升降扶手","固定扶手"]', '椅座两侧供手臂搭放的杆状/面状结构'),
('six_dim_C', 'OF-椅背侧翼', '椅背侧翼', 'OF', 5, '["侧翼","护翼","包围翼"]', '椅背两侧向前包出的翼状凸起'),
('six_dim_C', 'OF-走线槽盒', '走线槽盒', 'OF', 6, '["线槽","线盒","过线盒","走线孔盖"]', '台面或桌下可见的矩形走线槽/翻盖线盒'),
('six_dim_C', 'OF-横梁拉杆', '横梁拉杆', 'OF', 7, '["桌下横撑","拉杆","连接梁"]', '桌腿之间可见的水平连接杆件'),
('six_dim_C', 'OF-其他', '其他', 'OF', 8, NULL, '不属于以上任何侧部/连接特征')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 D 维度 × OF 办公家具（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_D', 'OF-钢架桌腿', '钢架桌腿', 'OF', 1, '["金属桌架","钢架","口字架","钢木腿"]', '金属管材焊接成口字/框形桌架承托台面'),
('six_dim_D', 'OF-板式落地支撑', '板式落地支撑', 'OF', 2, '["落地侧板脚","全落地","板脚"]', '由竖直板材直达地面形成支撑，无独立细腿'),
('six_dim_D', 'OF-实木桌腿', '实木桌腿', 'OF', 3, '["木腿","实木框架脚"]', '木质方/圆腿或木框架支撑'),
('six_dim_D', 'OF-升降立柱腿', '升降立柱腿', 'OF', 4, '["升降柱","电动腿","双柱腿"]', '两条粗壮矩形立柱套筒式桌腿，区别于细管钢架'),
('six_dim_D', 'OF-五星脚底盘', '五星脚底盘', 'OF', 5, '["五爪脚","五星脚","转椅底盘"]', '中心气压柱下伸出五爪支脚并带滚轮'),
('six_dim_D', 'OF-弓形脚', '弓形脚', 'OF', 6, '["悬臂脚","弓字脚","弓架椅"]', '钢管弯成前悬后弓的C/弓形，无后腿'),
('six_dim_D', 'OF-四脚底座', '四脚底座', 'OF', 7, '["四腿","四脚椅腿"]', '四根独立椅腿/桌腿垂直支撑'),
('six_dim_D', 'OF-柜类落地底座', '柜类落地底座', 'OF', 8, '["柜脚","踢脚底","落地柜"]', '柜体直接落地或带矮踢脚/小柜脚'),
('six_dim_D', 'OF-其他', '其他', 'OF', 9, NULL, '不属于以上任何支撑形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 F 维度 × OF 办公家具（10 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_F', 'OF-无功能件', '无功能件', 'OF', 1, '["素体","无附件"]', '整桌/整椅无任何附加功能构件'),
('six_dim_F', 'OF-抽屉', '抽屉', 'OF', 2, '["吊抽","桌斗","斗抽"]', '台面下方或柜体正面可见抽屉面板与拉手'),
('six_dim_F', 'OF-升降机构', '升降机构', 'OF', 3, '["气压杆","升降柱","手摇升降"]', '可见气压杆手柄/电动柱/摇把等调高构件'),
('six_dim_F', 'OF-头枕', '头枕', 'OF', 4, '["头靠","颈枕","可调节头枕"]', '椅背顶部凸出的独立小枕面'),
('six_dim_F', 'OF-腰靠', '腰靠', 'OF', 5, '["腰托","腰枕","撑腰"]', '椅背腰部位置独立凸起或可调的支撑件'),
('six_dim_F', 'OF-脚踏', '脚踏', 'OF', 6, '["搁脚","脚托","躺舒宝"]', '椅座前方可抽出/翻出的腿部承托板'),
('six_dim_F', 'OF-活动柜', '活动柜', 'OF', 7, '["移动推柜","三抽柜","桌下柜"]', '桌下带轮可移动的独立小柜'),
('six_dim_F', 'OF-键盘架', '键盘架', 'OF', 8, '["键盘托","键盘抽"]', '台面下方可抽拉的窄托板'),
('six_dim_F', 'OF-软包坐垫', '软包坐垫', 'OF', 9, '["海绵坐垫","厚坐垫"]', '椅座为明显鼓起的软包垫层（与 B 软包靠背区分：一座一背）'),
('six_dim_F', 'OF-其他', '其他', 'OF', 10, '["杯架","书报架"]', '不属于以上任何功能件')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 A 维度 × LT 灯具（12 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_A', 'LT-球形', '球形', 'LT', 1, '["圆球灯","球泡灯","球体灯"]', '灯体主体为正圆球/半球形发光体'),
('six_dim_A', 'LT-圆盘形', '圆盘形', 'LT', 2, '["飞碟灯","碟形","平板灯","面板灯"]', '灯体为扁平圆盘/薄板状，厚度远小于直径'),
('six_dim_A', 'LT-长条形', '长条形', 'LT', 3, '["线性灯","一字灯","长条吊灯","灯管形"]', '灯体呈细长直线状，长度远大于宽度'),
('six_dim_A', 'LT-环形', '环形', 'LT', 4, '["圈圈灯","圆环灯","光环灯"]', '灯体为一个或多个同心发光圆环'),
('six_dim_A', 'LT-枝形', '枝形', 'LT', 5, '["枝形吊灯","多臂吊灯","烛台吊灯"]', '中心灯柱向外分出多个弯曲灯臂，每臂一端灯'),
('six_dim_A', 'LT-伞形', '伞形', 'LT', 6, '["斗笠灯","草帽灯","伞盖灯"]', '灯罩呈上小下大的伞盖/斗笠轮廓，光向下投'),
('six_dim_A', 'LT-蘑菇形', '蘑菇形', 'LT', 7, '["蘑菇灯"]', '半球伞盖+圆柱灯梗构成蘑菇剪影'),
('six_dim_A', 'LT-分子式', '分子式', 'LT', 8, '["分子灯","魔豆灯","多头球灯","卫星灯"]', '主杆上不规则伸展多支杆，各端带球形灯头'),
('six_dim_A', 'LT-柱形', '柱形', 'LT', 9, '["筒形灯","圆柱灯","直筒灯"]', '灯体为直立圆柱/方柱筒状'),
('six_dim_A', 'LT-笼形', '笼形', 'LT', 10, '["鸟笼灯","铁笼灯","笼式灯"]', '光源被金属条/藤条编织的笼状外壳包围'),
('six_dim_A', 'LT-仿生异形', '仿生异形', 'LT', 11, '["花形灯","云朵灯","艺术造型灯"]', '灯体模拟花朵/云/动植物或呈不规则艺术形态'),
('six_dim_A', 'LT-其他', '其他', 'LT', 12, NULL, '不属于以上任何灯体造型')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 B 维度 × LT 灯具（10 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_B', 'LT-玻璃罩', '玻璃罩', 'LT', 1, '["玻璃灯罩","磨砂玻璃","奶白玻璃罩"]', '透明/磨砂/乳白色玻璃罩体，可见玻璃质感与透光'),
('six_dim_B', 'LT-亚克力罩', '亚克力罩', 'LT', 2, '["亚克力灯罩","导光板","PS罩"]', '白色半透明塑料质感罩体，边缘可见均匀导光面'),
('six_dim_B', 'LT-金属罩', '金属罩', 'LT', 3, '["铁艺罩","金属灯罩","铝罩"]', '不透明金属罩壳，光仅从开口定向射出'),
('six_dim_B', 'LT-布艺罩', '布艺罩', 'LT', 4, '["布罩","麻布灯罩","棉麻罩"]', '织物绷面罩体，可见布纹肌理、边缘包边'),
('six_dim_B', 'LT-无罩裸光源', '无罩裸光源', 'LT', 5, '["裸灯泡","爱迪生灯泡","灯带一体","灯盘"]', '光源（灯泡/灯带/灯珠板）完全外露无罩体遮挡'),
('six_dim_B', 'LT-褶皱罩', '褶皱罩', 'LT', 6, '["百褶灯罩","折纸罩","风琴罩"]', '罩面呈规则放射状打褶的风琴式立体纹理'),
('six_dim_B', 'LT-藤竹编织罩', '藤竹编织罩', 'LT', 7, '["藤编灯罩","竹编罩","草编罩"]', '罩体由藤/竹/草条编织而成，可见编织孔洞与漏光'),
('six_dim_B', 'LT-纸质罩', '纸质罩', 'LT', 8, '["纸灯","和纸灯","羊皮纸罩"]', '纸质半透明罩体，质感轻盈哑光'),
('six_dim_B', 'LT-水晶罩串', '水晶罩串', 'LT', 9, '["水晶灯罩","水晶珠串罩","玻璃串珠"]', '出光部位由水晶/玻璃珠串或切割水晶件构成（看罩体本身）'),
('six_dim_B', 'LT-其他', '其他', 'LT', 10, '["陶瓷罩"]', '不属于以上任何罩体/出光形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 C 维度 × LT 灯具（10 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_C', 'LT-吊线吊杆', '吊线吊杆', 'LT', 1, '["吊线","吊杆","直吊","吊链杆"]', '灯体由单根/多根竖直线缆或刚性杆从顶面垂吊'),
('six_dim_C', 'LT-无臂直连', '无臂直连', 'LT', 2, '["直连","贴装","一体化"]', '灯体直接贴合安装面，中间无任何杆臂结构'),
('six_dim_C', 'LT-多枝灯臂', '多枝灯臂', 'LT', 3, '["分叉灯臂","曲臂","枝臂"]', '多根弯曲/伸展灯臂从中心向外连接各灯头'),
('six_dim_C', 'LT-直杆立杆', '直杆立杆', 'LT', 4, '["灯柱","直杆","落地杆"]', '底座向上延伸一根竖直长杆支撑顶部灯头'),
('six_dim_C', 'LT-弧形悬臂', '弧形悬臂', 'LT', 5, '["钓鱼竿","抛物线臂","钓鱼灯臂"]', '长臂呈大跨度抛物线弧，灯头悬垂于弧端'),
('six_dim_C', 'LT-折叠摇臂', '折叠摇臂', 'LT', 6, '["长臂折叠","摇臂","机械臂","弹簧臂"]', '由关节连接的两段以上杆件，可明显弯折调节'),
('six_dim_C', 'LT-链条悬挂', '链条悬挂', 'LT', 7, '["吊链","链吊"]', '灯体由可见金属链条垂挂'),
('six_dim_C', 'LT-轨道连接', '轨道连接', 'LT', 8, '["轨道","滑轨","磁吸连接"]', '灯头插接/吸附在条形轨道上，可沿轨移动'),
('six_dim_C', 'LT-鹅颈软管', '鹅颈软管', 'LT', 9, '["鹅颈管","万向软管","蛇管"]', '连接段为可任意弯曲定型的金属软管'),
('six_dim_C', 'LT-其他', '其他', 'LT', 10, NULL, '不属于以上任何连接形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 D 维度 × LT 灯具（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_D', 'LT-吊挂式', '吊挂式', 'LT', 1, '["吊装","悬吊","吊灯"]', '整体悬垂于天花板下方，与顶面间有明显空间'),
('six_dim_D', 'LT-吸顶式', '吸顶式', 'LT', 2, '["吸顶灯","贴顶","半吸顶"]', '灯体紧贴天花板安装，无悬垂间隙'),
('six_dim_D', 'LT-桌面台式', '桌面台式', 'LT', 3, '["台灯","桌灯","床头灯"]', '带自重底座放置于桌面，体量小可移动'),
('six_dim_D', 'LT-落地立式', '落地立式', 'LT', 4, '["落地灯","立式灯","地灯"]', '带落地底座（圆盘/大理石/三脚架），整体立于地面'),
('six_dim_D', 'LT-壁挂式', '壁挂式', 'LT', 5, '["壁灯","挂墙灯"]', '灯体固定于墙面，向墙外或上下出光'),
('six_dim_D', 'LT-嵌入式', '嵌入式', 'LT', 6, '["暗装","筒灯","射灯","嵌入灯"]', '灯体埋入吊顶/墙体，仅露出发光面或边框'),
('six_dim_D', 'LT-轨道磁吸式', '轨道磁吸式', 'LT', 7, '["轨道灯","磁吸轨道灯","滑轨灯","无主灯"]', '天花上可见条形轨道及轨道上多个灯头模组（磁吸与普通轨道肉眼难分，合并）'),
('six_dim_D', 'LT-夹持式', '夹持式', 'LT', 8, '["夹子灯","夹灯"]', '以弹簧夹/蟹钳夹固定在桌沿或床头'),
('six_dim_D', 'LT-其他', '其他', 'LT', 9, '["手提便携灯"]', '不属于以上任何安装形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 F 维度 × LT 灯具（10 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_F', 'LT-无装饰', '无装饰', 'LT', 1, '["素面","极简","光身"]', '灯体表面无任何附加装饰构件'),
('six_dim_F', 'LT-水晶挂饰', '水晶挂饰', 'LT', 2, '["水晶吊坠","水晶条","珠帘"]', '灯架下垂挂水晶/玻璃坠子（看挂件，区别于 B 水晶罩串）'),
('six_dim_F', 'LT-金属饰件', '金属饰件', 'LT', 3, '["黄铜件","金属包边","铆钉"]', '灯体上有装饰性金属配件/包边/铆钉点缀'),
('six_dim_F', 'LT-镂空雕花', '镂空雕花', 'LT', 4, '["镂空花纹","雕花投影","冲花"]', '灯罩/灯体上有镂空花纹，透光形成图案投影'),
('six_dim_F', 'LT-流苏穗边', '流苏穗边', 'LT', 5, '["流苏","穗子","草裙摆"]', '罩体下缘垂挂成排流苏/穗条，形似草裙'),
('six_dim_F', 'LT-彩色玻璃', '彩色玻璃', 'LT', 6, '["蒂芙尼","彩玻","镶嵌玻璃"]', '出光面由多色玻璃拼嵌成图案'),
('six_dim_F', 'LT-绳编缠绕', '绳编缠绕', 'LT', 7, '["麻绳灯","绳艺","缠绳"]', '灯体/吊杆上有麻绳或织绳缠绕编织装饰'),
('six_dim_F', 'LT-羽毛装饰', '羽毛装饰', 'LT', 8, '["羽毛灯","羽饰"]', '灯体周圈环绕蓬松羽毛层'),
('six_dim_F', 'LT-木珠串饰', '木珠串饰', 'LT', 9, '["木珠灯","串珠"]', '灯体由木质圆珠成串垂挂构成装饰层'),
('six_dim_F', 'LT-其他', '其他', 'LT', 10, '["陶瓷花饰"]', '不属于以上任何装饰元素')
ON CONFLICT (dict_type, dict_code) DO NOTHING;
-- 六维 A 维度 × DK 书桌/写字台（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_A', 'DK-一字矩形', '一字矩形', 'DK', 1, '["直桌","写字台"]', '俯视为单一直线矩形工作面，无转角延伸'),
('six_dim_A', 'DK-L型转角', 'L型转角', 'DK', 2, '["L桌","拐角书桌"]', '两段桌面垂直或近垂直相接形成转角'),
('six_dim_A', 'DK-双人长桌', '双人长桌', 'DK', 3, '["双人书桌","双工位"]', '桌面明显拉长，可同时布置两个工作位'),
('six_dim_A', 'DK-弧形/曲线', '弧形/曲线', 'DK', 4, '["弧形书桌","曲线桌"]', '桌面外轮廓以连续弧线或曲线构成'),
('six_dim_A', 'DK-窄长壁靠', '窄长壁靠', 'DK', 5, '["窄桌","靠墙桌"]', '桌面深度较小且长边贴墙布置'),
('six_dim_A', 'DK-上架一体', '上架一体', 'DK', 6, '["书架桌","带书架书桌"]', '桌面上方有与桌体连成整体的置物架'),
('six_dim_A', 'DK-柜桌一体', '柜桌一体', 'DK', 7, '["书柜书桌一体","侧柜桌"]', '高柜或侧柜与桌面构成不可分的整体'),
('six_dim_A', 'DK-模块组合', '模块组合', 'DK', 8, '["组合书桌","模块桌"]', '多个可辨识桌、柜或架模块拼接'),
('six_dim_A', 'DK-异形/其他', '异形/其他', 'DK', 9, '["艺术书桌","不规则桌"]', '无法归入以上布局的不规则轮廓')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 B 维度 × DK 书桌/写字台（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_B', 'DK-平板薄面', '平板薄面', 'DK', 1, '["薄台面","极简桌面"]', '侧视桌面为单层薄板，边缘轻薄'),
('six_dim_B', 'DK-厚台面', '厚台面', 'DK', 2, '["厚板桌面","大板桌"]', '侧视台面厚度明显，具有块体感'),
('six_dim_B', 'DK-悬浮台面', '悬浮台面', 'DK', 3, '["漂浮桌面","悬空桌面"]', '台面与下部支撑间有内收或明显缝隙'),
('six_dim_B', 'DK-内嵌/包框台面', '内嵌/包框台面', 'DK', 4, '["嵌板桌面","包边桌面"]', '工作面嵌在可见外框中或被框体包围'),
('six_dim_B', 'DK-双层台面', '双层台面', 'DK', 5, '["上下双层","夹层桌面"]', '可见两层平行台面及中间空隙'),
('six_dim_B', 'DK-抬高层台面', '抬高层台面', 'DK', 6, '["显示器架","抬高层"]', '主桌面上方有局部抬高的第二层板'),
('six_dim_B', 'DK-翻折台面', '翻折台面', 'DK', 7, '["翻板桌","可折桌面"]', '台面有明显铰链、折痕或翻转结构'),
('six_dim_B', 'DK-拼接台面', '拼接台面', 'DK', 8, '["组合桌面","拼板桌面"]', '台面由多块材料或色块拼接，接缝可见'),
('six_dim_B', 'DK-异形/其他', '异形/其他', 'DK', 9, '["不规则台面","艺术桌面"]', '无法归入以上构造的特殊台面')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 C 维度 × DK 书桌/写字台（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_C', 'DK-无明显侧件', '无明显侧件', 'DK', 1, '["无侧板","光身桌"]', '桌面侧部无柜箱、挡板或上架连接件'),
('six_dim_C', 'DK-落地侧板', '落地侧板', 'DK', 2, '["板式侧板","封闭侧板"]', '台面一侧或两侧有直达地面的整板'),
('six_dim_C', 'DK-侧柜/抽屉箱', '侧柜/抽屉箱', 'DK', 3, '["抽屉柜","书桌侧柜"]', '桌面侧下方可见抽屉箱或储物柜体'),
('six_dim_C', 'DK-前挡板', '前挡板', 'DK', 4, '["桌挡","遮腿板"]', '桌面前下方有竖向板面遮挡视线'),
('six_dim_C', 'DK-桌面屏风', '桌面屏风', 'DK', 5, '["桌上隔断","桌屏"]', '台面上方竖立用于分隔的屏风板'),
('six_dim_C', 'DK-走线孔/线盒', '走线孔/线盒', 'DK', 6, '["过线孔","桌面线盒"]', '台面可见圆形过线孔或翻盖式线盒'),
('six_dim_C', 'DK-上架连接', '上架连接', 'DK', 7, '["桌架连接","上置书架"]', '侧部立板或竖杆向上支撑书架'),
('six_dim_C', 'DK-横梁拉杆', '横梁拉杆', 'DK', 8, '["桌下横撑","连接梁"]', '桌腿或侧板之间有可见水平拉杆'),
('six_dim_C', 'DK-异形/其他', '异形/其他', 'DK', 9, '["特殊连接","不规则侧件"]', '无法归入以上类型的侧部结构')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 D 维度 × DK 书桌/写字台（11 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_D', 'DK-四直腿', '四直腿', 'DK', 1, '["四脚桌","直桌腿"]', '桌面下方四角分别由垂直腿支撑'),
('six_dim_D', 'DK-外八/斜腿', '外八/斜腿', 'DK', 2, '["八字腿","A字腿"]', '桌腿自上而下向外倾斜张开'),
('six_dim_D', 'DK-U形/口字框架', 'U形/口字框架', 'DK', 3, '["U形腿","口字桌腿"]', '两侧由金属或木质封闭框架承托'),
('six_dim_D', 'DK-T形底座', 'T形底座', 'DK', 4, '["T字腿","一字横脚"]', '竖向支柱底部连接水平横脚形成T形'),
('six_dim_D', 'DK-板式落地侧板', '板式落地侧板', 'DK', 5, '["板脚","全落地侧板"]', '以宽板从台面直接延伸至地面承重'),
('six_dim_D', 'DK-单侧柜支撑', '单侧柜支撑', 'DK', 6, '["单边柜脚","一侧柜体"]', '一侧以柜体承重，另一侧为桌腿或侧板'),
('six_dim_D', 'DK-双侧柜支撑', '双侧柜支撑', 'DK', 7, '["双柜脚","两侧柜体"]', '桌面两侧均由落地柜体承重'),
('six_dim_D', 'DK-悬浮/壁挂', '悬浮/壁挂', 'DK', 8, '["壁挂书桌","悬空桌"]', '桌面固定于墙体且下方无落地支撑'),
('six_dim_D', 'DK-升降立柱', '升降立柱', 'DK', 9, '["电动升降腿","套筒立柱"]', '可见粗壮套筒式立柱和升降框架'),
('six_dim_D', 'DK-脚轮移动', '脚轮移动', 'DK', 10, '["带轮书桌","移动桌"]', '支撑末端可见脚轮或万向轮'),
('six_dim_D', 'DK-异形/其他', '异形/其他', 'DK', 11, '["艺术底座","特殊桌腿"]', '无法归入以上类型的支撑形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 F 维度 × DK 书桌/写字台（12 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_F', 'DK-无功能件', '无功能件', 'DK', 1, '["纯台面","固定式"]', '除基本桌面和支撑外无可见功能构件'),
('six_dim_F', 'DK-抽屉', '抽屉', 'DK', 2, '["带抽书桌","桌斗"]', '台面下方可见可抽拉的抽屉面板'),
('six_dim_F', 'DK-侧柜', '侧柜', 'DK', 3, '["桌边柜","副柜"]', '主桌一侧带门板或抽屉的储物柜'),
('six_dim_F', 'DK-开放格', '开放格', 'DK', 4, '["置物格","开放层板"]', '桌体上或下方有无门开放收纳格'),
('six_dim_F', 'DK-上置书架', '上置书架', 'DK', 5, '["桌上书架","上架"]', '桌面上方连接多层书架或层板'),
('six_dim_F', 'DK-走线管理', '走线管理', 'DK', 6, '["理线架","过线系统"]', '可见线盒、线槽、穿线孔或桌下理线架'),
('six_dim_F', 'DK-升降', '升降', 'DK', 7, '["电动升降","手摇升降"]', '可见升降立柱、控制器或手摇机构'),
('six_dim_F', 'DK-折叠', '折叠', 'DK', 8, '["折叠书桌","收折桌"]', '桌腿或桌面具有可见铰链与收折节点'),
('six_dim_F', 'DK-插座/USB/无线充电', '插座/USB/无线充电', 'DK', 9, '["桌面插座","无线充"]', '台面可见电源、USB接口或无线充电标识'),
('six_dim_F', 'DK-键盘托', '键盘托', 'DK', 10, '["键盘架","抽拉键盘板"]', '台面下方有窄长可抽拉托板'),
('six_dim_F', 'DK-脚轮', '脚轮', 'DK', 11, '["万向轮","移动轮"]', '桌体底部可见用于移动的轮体'),
('six_dim_F', 'DK-异形/其他', '异形/其他', 'DK', 12, '["其他桌体功能","特殊功能"]', '无法归入以上类型的可见功能')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 A 维度 × MT 床垫（8 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_A', 'MT-薄垫型', '薄垫型', 'MT', 1, '["薄垫","榻榻米垫"]', '整体厚度较小，侧视呈薄片状'),
('six_dim_A', 'MT-标准厚度', '标准厚度', 'MT', 2, '["常规床垫","标准床垫"]', '整体为常规单层矩形厚度，无额外顶层'),
('six_dim_A', 'MT-厚垫型', '厚垫型', 'MT', 3, '["厚床垫","加厚床垫"]', '侧围高度明显较大，呈厚重块体'),
('six_dim_A', 'MT-双层/加厚舒适层', '双层/加厚舒适层', 'MT', 4, '["双层床垫","舒适层"]', '侧视可见上下两层或加厚顶层分界'),
('six_dim_A', 'MT-枕顶型', '枕顶型', 'MT', 5, '["pillow top","欧式枕顶"]', '床垫顶部有一层边缘独立鼓起的枕形舒适层'),
('six_dim_A', 'MT-折叠型', '折叠型', 'MT', 6, '["三折垫","折叠床垫"]', '垫体有明显横向折线并可分段叠合'),
('six_dim_A', 'MT-分体组合型', '分体组合型', 'MT', 7, '["组合床垫","分体垫"]', '由两块以上独立垫体并置或叠置组成'),
('six_dim_A', 'MT-异形/其他', '异形/其他', 'MT', 8, '["不规则床垫","特殊垫体"]', '无法归入以上厚度轮廓的特殊形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 B 维度 × MT 床垫（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_B', 'MT-光面', '光面', 'MT', 1, '["素面顶层","无绗缝"]', '顶面平整，无明显装饰性缝线或分区'),
('six_dim_B', 'MT-菱形绗缝', '菱形绗缝', 'MT', 2, '["钻石格","菱格绗缝"]', '顶面缝线交叉形成连续菱形网格'),
('six_dim_B', 'MT-方格绗缝', '方格绗缝', 'MT', 3, '["棋盘格","方格车线"]', '顶面经纬缝线形成规则方格'),
('six_dim_B', 'MT-横条绗缝', '横条绗缝', 'MT', 4, '["横向车线","条纹绗缝"]', '顶面以平行横向缝线分区'),
('six_dim_B', 'MT-波浪绗缝', '波浪绗缝', 'MT', 5, '["水波纹","曲线绗缝"]', '顶面缝线呈连续波浪或曲线'),
('six_dim_B', 'MT-深拉点/拉扣', '深拉点/拉扣', 'MT', 6, '["拉点","纽扣绗缝"]', '顶面有规则深凹点及放射褶皱'),
('six_dim_B', 'MT-立体花纹针织', '立体花纹针织', 'MT', 7, '["针织花纹","提花面"]', '面料本身具有凸起针织或提花纹理'),
('six_dim_B', 'MT-分区纹理', '分区纹理', 'MT', 8, '["七区纹理","功能分区"]', '顶面用不同缝线或纹理明确分成多个区域'),
('six_dim_B', 'MT-异形/其他', '异形/其他', 'MT', 9, '["特殊绗缝","不规则表层"]', '无法归入以上类型的顶面纹理')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 C 维度 × MT 床垫（7 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_C', 'MT-直边', '直边', 'MT', 1, '["平直围边","素边"]', '顶面与侧围以平直缝线收边'),
('six_dim_C', 'MT-滚边/包边', '滚边/包边', 'MT', 2, '["围边","嵌线包边"]', '上下边缘有连续凸起滚条'),
('six_dim_C', 'MT-双色撞色包边', '双色撞色包边', 'MT', 3, '["撞色滚边","双色围边"]', '包边颜色与顶面或侧围形成明显反差'),
('six_dim_C', 'MT-加厚围边', '加厚围边', 'MT', 4, '["宽围边","厚边条"]', '边缘有宽厚的加固包边带'),
('six_dim_C', 'MT-圆角包边', '圆角包边', 'MT', 5, '["R角围边","圆弧边"]', '床垫四角圆滑过渡，包边沿圆角连续延伸'),
('six_dim_C', 'MT-双层围边', '双层围边', 'MT', 6, '["双道滚边","双线包边"]', '边缘可见上下两道平行围边'),
('six_dim_C', 'MT-异形/其他', '异形/其他', 'MT', 7, '["特殊围边","不规则收边"]', '无法归入以上类型的边缘工艺')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 D 维度 × MT 床垫（8 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_D', 'MT-素面侧围', '素面侧围', 'MT', 1, '["光面侧边","无装饰侧围"]', '侧围为单色平整面，无明显缝线或功能件'),
('six_dim_D', 'MT-绗缝侧围', '绗缝侧围', 'MT', 2, '["侧边车线","绗缝围边"]', '侧围可见规则格纹或条纹缝线'),
('six_dim_D', 'MT-透气网侧围', '透气网侧围', 'MT', 3, '["透气网布","3D网围边"]', '侧围有明显网眼或网格透气带'),
('six_dim_D', 'MT-分段拼接侧围', '分段拼接侧围', 'MT', 4, '["拼色侧围","分区侧边"]', '侧围由不同材料、颜色或纹理分段拼接'),
('six_dim_D', 'MT-带提手', '带提手', 'MT', 5, '["搬运提手","侧提带"]', '侧围可见缝制或固定的环形提手'),
('six_dim_D', 'MT-带拉链外套', '带拉链外套', 'MT', 6, '["可拆拉链","拉链套"]', '侧围或底边可见连续拉链轨迹'),
('six_dim_D', 'MT-加固护边', '加固护边', 'MT', 7, '["护边条","围护加固"]', '侧围边缘有额外加宽或加厚的支撑带'),
('six_dim_D', 'MT-异形/其他', '异形/其他', 'MT', 8, '["特殊侧围","不规则侧边"]', '无法归入以上类型的侧围结构')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 F 维度 × MT 床垫（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_F', 'MT-无明显功能', '无明显功能', 'MT', 1, '["常规床垫","无附加功能"]', '外观与文字中无法确认其他功能结构'),
('six_dim_F', 'MT-可拆洗外套', '可拆洗外套', 'MT', 2, '["可脱卸外套","可洗床垫套"]', '可见环绕拉链或文字明确说明外套可拆洗'),
('six_dim_F', 'MT-可折叠', '可折叠', 'MT', 3, '["三折","收折垫"]', '垫体有可折叠分段和明显软性铰接线'),
('six_dim_F', 'MT-双面可用', '双面可用', 'MT', 4, '["双面睡","两面用"]', '只在图文明确展示两面不同或标注双面可用时判定'),
('six_dim_F', 'MT-独立舒适层/薄垫组合', '独立舒适层/薄垫组合', 'MT', 5, '["子母垫","独立顶垫"]', '主床垫上方有可分离的独立薄垫层'),
('six_dim_F', 'MT-分区标识', '分区标识', 'MT', 6, '["七区承托","分区线"]', '顶面图形或文字明确标出不同承托区'),
('six_dim_F', 'MT-防滑底面', '防滑底面', 'MT', 7, '["防滑布","防移位底"]', '底面可见防滑胶点、粗糙纹理或文字标注'),
('six_dim_F', 'MT-卷包/压缩包装', '卷包/压缩包装', 'MT', 8, '["卷装床垫","压缩床垫"]', '图文明确展示床垫卷曲或真空压缩包装'),
('six_dim_F', 'MT-异形/其他', '异形/其他', 'MT', 9, '["其他床垫功能","特殊功能"]', '只记录图片或明确商品文字可确认的其他功能')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 A 维度 × MR 镜子（10 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_A', 'MR-圆形', '圆形', 'MR', 1, '["圆镜","正圆镜"]', '镜面外轮廓为正圆或近圆'),
('six_dim_A', 'MR-椭圆形', '椭圆形', 'MR', 2, '["椭圆镜","蛋形镜"]', '镜面呈规则椭圆轮廓'),
('six_dim_A', 'MR-矩形', '矩形', 'MR', 3, '["长方镜","方镜"]', '镜面为直边四边形，长宽可不等'),
('six_dim_A', 'MR-拱形', '拱形', 'MR', 4, '["拱门镜","圆拱镜"]', '下部为直边，顶部呈半圆或拱门形'),
('six_dim_A', 'MR-跑道形', '跑道形', 'MR', 5, '["胶囊镜","长圆镜"]', '两端半圆与中间直边构成拉长轮廓'),
('six_dim_A', 'MR-水滴形', '水滴形', 'MR', 6, '["滴水镜","梨形镜"]', '轮廓一端收尖、另一端圆润'),
('six_dim_A', 'MR-不规则有机形', '不规则有机形', 'MR', 7, '["异形镜","云朵镜"]', '镜面边界为非对称自由曲线'),
('six_dim_A', 'MR-全身长镜', '全身长镜', 'MR', 8, '["穿衣镜","落地长镜"]', '镜面高度明显大于宽度，可映照全身'),
('six_dim_A', 'MR-多片组合', '多片组合', 'MR', 9, '["拼镜","组合装饰镜"]', '由两片以上独立镜面拼组成整体'),
('six_dim_A', 'MR-异形/其他', '异形/其他', 'MR', 10, '["艺术镜","特殊轮廓镜"]', '无法归入以上类型的特殊镜面轮廓')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 B 维度 × MR 镜子（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_B', 'MR-无框', '无框', 'MR', 1, '["裸镜","无边框镜"]', '镜面边缘无可见独立边框'),
('six_dim_B', 'MR-超窄框', '超窄框', 'MR', 2, '["极窄框","线框镜"]', '边框宽度极小，正视仅呈细线'),
('six_dim_B', 'MR-标准细框', '标准细框', 'MR', 3, '["细边框","常规框"]', '边框清晰可见但不占据大面积'),
('six_dim_B', 'MR-宽框', '宽框', 'MR', 4, '["粗框","厚边框"]', '边框宽度明显，形成较大装饰面'),
('six_dim_B', 'MR-双层框', '双层框', 'MR', 5, '["内外双框","双圈框"]', '镜面外周可见两道分离或叠层框线'),
('six_dim_B', 'MR-包覆软框', '包覆软框', 'MR', 6, '["软包镜框","皮革包框"]', '边框表面有织物或皮革包覆的软质感'),
('six_dim_B', 'MR-雕塑异形框', '雕塑异形框', 'MR', 7, '["造型镜框","雕塑框"]', '边框以不规则立体块面或雕塑形态构成'),
('six_dim_B', 'MR-装饰雕花框', '装饰雕花框', 'MR', 8, '["雕花镜框","花纹框"]', '边框表面有清晰浮雕、雕花或古典纹样'),
('six_dim_B', 'MR-异形/其他', '异形/其他', 'MR', 9, '["特殊镜框","其他框型"]', '无法归入以上类型的边框形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 C 维度 × MR 镜子（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_C', 'MR-平面直边', '平面直边', 'MR', 1, '["平镜","直切边"]', '镜面平整，边缘无可见斜面或分割'),
('six_dim_C', 'MR-磨边', '磨边', 'MR', 2, '["精磨边","抛光边"]', '镜面边缘可见窄小均匀的磨光带'),
('six_dim_C', 'MR-斜边/车边', '斜边/车边', 'MR', 3, '["斜切镜","车边镜"]', '镜面四周有明显斜面反光边'),
('six_dim_C', 'MR-圆角', '圆角', 'MR', 4, '["R角镜","圆角边"]', '镜面角部以圆弧过渡而非尖角'),
('six_dim_C', 'MR-烟熏/灰镜', '烟熏/灰镜', 'MR', 5, '["灰镜","烟熏镜"]', '镜面整体呈灰色或烟熏色反射'),
('six_dim_C', 'MR-茶色镜', '茶色镜', 'MR', 6, '["茶镜","棕镜"]', '镜面整体呈茶棕色反射'),
('six_dim_C', 'MR-分割拼镜', '分割拼镜', 'MR', 7, '["分格镜","几何拼镜"]', '镜面由多块平面镜以可见接缝拼接'),
('six_dim_C', 'MR-波纹/艺术镜面', '波纹/艺术镜面', 'MR', 8, '["波浪镜","纹理镜"]', '镜面本身有起伏、波纹或故意变形反射'),
('six_dim_C', 'MR-异形/其他', '异形/其他', 'MR', 9, '["特殊镜面工艺","其他边缘"]', '无法归入以上类型的镜面或边缘工艺')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 D 维度 × MR 镜子（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_D', 'MR-壁挂', '壁挂', 'MR', 1, '["挂墙镜","墙镜"]', '镜体贴墙固定，不触地且无独立支架'),
('six_dim_D', 'MR-落地斜靠', '落地斜靠', 'MR', 2, '["斜靠镜","靠墙镜"]', '长镜底部落地，上部直接斜靠墙面'),
('six_dim_D', 'MR-落地自立支架', '落地自立支架', 'MR', 3, '["支架穿衣镜","落地镜架"]', '镜后或两侧有独立支架使其自立'),
('six_dim_D', 'MR-台面摆放', '台面摆放', 'MR', 4, '["台镜","桌面镜"]', '小尺寸镜体通过底座放置在台面'),
('six_dim_D', 'MR-旋转支架', '旋转支架', 'MR', 5, '["翻转镜","旋转台镜"]', '镜体两侧或中轴可见转轴支撑'),
('six_dim_D', 'MR-吊带悬挂', '吊带悬挂', 'MR', 6, '["皮带挂镜","绳挂镜"]', '镜体上方以皮带、绳或链条悬挂'),
('six_dim_D', 'MR-柜体一体', '柜体一体', 'MR', 7, '["镜柜一体","柜门镜"]', '镜面与柜门、收纳柜或梳妆台连成整体'),
('six_dim_D', 'MR-嵌墙', '嵌墙', 'MR', 8, '["嵌入式镜","入墙镜"]', '镜面边缘与墙面平齐或嵌入墙体槽内'),
('six_dim_D', 'MR-异形/其他', '异形/其他', 'MR', 9, '["特殊安装镜","其他支撑"]', '无法归入以上类型的安装或支撑方式')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 F 维度 × MR 镜子（10 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_F', 'MR-无功能', '无功能', 'MR', 1, '["普通镜","纯镜面"]', '除反射成像外无其他可见功能构件'),
('six_dim_F', 'MR-环形灯带', '环形灯带', 'MR', 2, '["环形发光","一圈灯带"]', '镜面周边有连续环形发光带'),
('six_dim_F', 'MR-背光', '背光', 'MR', 3, '["镜后灯","背面发光"]', '光线从镜体背后投向墙面形成光晕'),
('six_dim_F', 'MR-前置灯', '前置灯', 'MR', 4, '["镜前灯","正面灯条"]', '镜体正面或边框上有独立灯头或灯条'),
('six_dim_F', 'MR-储物', '储物', 'MR', 5, '["镜柜","带置物架镜"]', '镜后或侧部有柜体、层板或置物格'),
('six_dim_F', 'MR-可调角度', '可调角度', 'MR', 6, '["俯仰调节","角度可调"]', '可见转轴、紧固旋钮或多档俯仰结构'),
('six_dim_F', 'MR-双面旋转', '双面旋转', 'MR', 7, '["双面镜","翻转双面镜"]', '镜体可绕轴翻转且两面均为镜面'),
('six_dim_F', 'MR-放大镜', '放大镜', 'MR', 8, '["倍率镜","局部放大镜"]', '主镜上或侧部有独立小型放大镜'),
('six_dim_F', 'MR-智能显示', '智能显示', 'MR', 9, '["智能镜","时钟温度显示"]', '镜面可见数字、图标或信息显示区'),
('six_dim_F', 'MR-异形/其他', '异形/其他', 'MR', 10, '["其他镜面功能","特殊功能镜"]', '无法归入以上类型的可见附加功能')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 A 维度 × RG 地毯（8 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_A', 'RG-矩形', '矩形', 'RG', 1, '["长方形地毯","方边毯"]', '外轮廓为四条直边的长方形'),
('six_dim_A', 'RG-方形', '方形', 'RG', 2, '["正方形地毯","方毯"]', '外轮廓为四边近等长的正方形'),
('six_dim_A', 'RG-圆形', '圆形', 'RG', 3, '["圆毯","正圆地毯"]', '外轮廓为正圆或近圆'),
('six_dim_A', 'RG-椭圆形', '椭圆形', 'RG', 4, '["椭圆毯","蛋形地毯"]', '外轮廓为规则椭圆'),
('six_dim_A', 'RG-长条跑道/走廊毯', '长条跑道/走廊毯', 'RG', 5, '["走廊毯","长条毯"]', '轮廓狭长，长度明显大于宽度'),
('six_dim_A', 'RG-不规则有机形', '不规则有机形', 'RG', 6, '["异形地毯","有机形毯"]', '边界为非对称自由曲线'),
('six_dim_A', 'RG-拼接模块', '拼接模块', 'RG', 7, '["方块毯","模块地毯"]', '由多块边界清晰的小毯块拼接'),
('six_dim_A', 'RG-异形/其他', '异形/其他', 'RG', 8, '["特殊轮廓毯","其他形状地毯"]', '无法归入以上类型的特殊轮廓')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 B 维度 × RG 地毯（11 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_B', 'RG-纯色', '纯色', 'RG', 1, '["素色毯","无图案"]', '毯面整体为单一色相或近似色调'),
('six_dim_B', 'RG-几何', '几何', 'RG', 2, '["几何图案","方圆纹样"]', '由直线、圆形、多边形等规则图形构成'),
('six_dim_B', 'RG-条纹', '条纹', 'RG', 3, '["横条毯","竖条毯"]', '毯面以平行或交叉条带为主'),
('six_dim_B', 'RG-抽象', '抽象', 'RG', 4, '["抽象画毯","抽象纹样"]', '图案为非具象的自由色彩与形状组合'),
('six_dim_B', 'RG-色块拼接', '色块拼接', 'RG', 5, '["拼色毯","色块毯"]', '多个边界清晰的大面积色块拼组'),
('six_dim_B', 'RG-渐变', '渐变', 'RG', 6, '["渐变毯","晕染毯"]', '颜色明度或色相在毯面连续过渡'),
('six_dim_B', 'RG-植物/花卉', '植物/花卉', 'RG', 7, '["花卉毯","叶片图案"]', '图案以花朵、枝叶或植物形态为主'),
('six_dim_B', 'RG-东方/古典纹样', '东方/古典纹样', 'RG', 8, '["传统纹样","波斯纹"]', '毯面以中轴对称花纹、回纹或古典章法组成'),
('six_dim_B', 'RG-仿旧纹样', '仿旧纹样', 'RG', 9, '["做旧毯","褪色毯"]', '图案带有故意磨损、断续或褪色效果'),
('six_dim_B', 'RG-无规则艺术纹样', '无规则艺术纹样', 'RG', 10, '["艺术喷洒","自由纹样"]', '图案无明显重复单元，呈自由艺术构图'),
('six_dim_B', 'RG-异形/其他', '异形/其他', 'RG', 11, '["其他地毯图案","特殊纹样"]', '无法归入以上类型的图案构成')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 C 维度 × RG 地毯（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_C', 'RG-直切边', '直切边', 'RG', 1, '["平切边","无装饰边"]', '毯边被平直裁切，无额外装饰'),
('six_dim_C', 'RG-包边', '包边', 'RG', 2, '["包边带","嵌条边"]', '毯边被独立布带或材料条包覆'),
('six_dim_C', 'RG-锁边', '锁边', 'RG', 3, '["机锁边","绕线边"]', '边缘可见密集绕线或锁线针脚'),
('six_dim_C', 'RG-流苏', '流苏', 'RG', 4, '["流苏边","穗子边"]', '毯体端部垂下成排细线束'),
('six_dim_C', 'RG-穗边', '穗边', 'RG', 5, '["粗穗边","手工穗子"]', '边缘有较粗、较短的结绳或穗状束'),
('six_dim_C', 'RG-波浪/花边', '波浪/花边', 'RG', 6, '["波浪边","花瓣边"]', '毯边以规则曲线或花瓣轮廓起伏'),
('six_dim_C', 'RG-自然毛边', '自然毛边', 'RG', 7, '["毛边","未裁切边"]', '边缘保留纤维或毛料自然散开状态'),
('six_dim_C', 'RG-不规则随形边', '不规则随形边', 'RG', 8, '["随形边","有机曲线边"]', '边缘跟随不规则图形连续变化'),
('six_dim_C', 'RG-异形/其他', '异形/其他', 'RG', 9, '["特殊毯边","其他收边"]', '无法归入以上类型的边缘处理')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 D 维度 × RG 地毯（11 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_D', 'RG-平织', '平织', 'RG', 1, '["无绒平织","平面编织"]', '毯面几乎无竖起绒毛，经纬结构清晰'),
('six_dim_D', 'RG-短绒', '短绒', 'RG', 2, '["低绒","短毛毯"]', '绒毛竖起高度较小，表面紧密'),
('six_dim_D', 'RG-中绒', '中绒', 'RG', 3, '["中毛毯","常规绒高"]', '绒毛高度中等，可见柔软但不呈长毛'),
('six_dim_D', 'RG-高绒', '高绒', 'RG', 4, '["厚绒","高毛毯"]', '绒毛明显较高，手感外观蓬松厚实'),
('six_dim_D', 'RG-长毛/Shaggy', '长毛/Shaggy', 'RG', 5, '["Shaggy毯","长绒毯"]', '绒线长且自由倒伏，表面呈明显长毛感'),
('six_dim_D', 'RG-圈绒', '圈绒', 'RG', 6, '["圈毛","毛圈毯"]', '毯面纱线保持闭合环圈，可见小圈结构'),
('six_dim_D', 'RG-割绒', '割绒', 'RG', 7, '["剪绒","平剪绒"]', '纱圈被割开形成整齐竖立绒头'),
('six_dim_D', 'RG-圈割结合', '圈割结合', 'RG', 8, '["混合绒","圈绒割绒"]', '毯面同时可见环圈和割开绒头'),
('six_dim_D', 'RG-编织/辫织', '编织/辫织', 'RG', 9, '["粗编毯","辫绳毯"]', '粗纱或带状材料以编织、辫织结构构成毯面'),
('six_dim_D', 'RG-高低立体纹理', '高低立体纹理', 'RG', 10, '["高低绒","浮雕毯面"]', '不同区域绒高有明显高低差形成立体图案'),
('six_dim_D', 'RG-异形/其他', '异形/其他', 'RG', 11, '["特殊织造表面","其他绒面"]', '无法归入以上类型的织造表面')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 F 维度 × RG 地毯（10 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_F', 'RG-常规固定', '常规固定', 'RG', 1, '["常规毯","无明显工艺功能"]', '图片与文字无法确认特殊工艺或功能'),
('six_dim_F', 'RG-手工簇绒', '手工簇绒', 'RG', 2, '["手工枪刺","簇绒毯"]', '只在背面、工艺图或商品文字明确时判定手工簇绒'),
('six_dim_F', 'RG-手工打结', '手工打结', 'RG', 3, '["手工结毯","手工结织"]', '只在结构细节或文字明确可见手工打结时判定'),
('six_dim_F', 'RG-机织', '机织', 'RG', 4, '["机器织造","机制毯"]', '只在商品文字或工艺标注明确时判定机织'),
('six_dim_F', 'RG-可机洗', '可机洗', 'RG', 5, '["机洗地毯","洗衣机可洗"]', '商品图文明确出现可机洗标识或说明'),
('six_dim_F', 'RG-户外耐候', '户外耐候', 'RG', 6, '["户外毯","防晒防水"]', '商品图文明确标注户外、耐候或防晒用途'),
('six_dim_F', 'RG-防滑底', '防滑底', 'RG', 7, '["止滑背胶","防滑背面"]', '背面可见胶点、橡胶层或防滑纹理'),
('six_dim_F', 'RG-双面可用', '双面可用', 'RG', 8, '["双面毯","正反两用"]', '两面均完整展示或文字明确标注可翻面使用'),
('six_dim_F', 'RG-拼块组合', '拼块组合', 'RG', 9, '["地毯方块","可替换毯块"]', '由标准化小块组合，块间边界可辨识'),
('six_dim_F', 'RG-异形/其他', '异形/其他', 'RG', 10, '["其他地毯工艺","特殊功能毯"]', '只记录图片或明确文字可确认的其他工艺功能')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 A 维度 × PD 屏风/隔断（10 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_A', 'PD-单片直立', '单片直立', 'PD', 1, '["单片屏风","直立隔断"]', '由一片独立面板直立构成'),
('six_dim_A', 'PD-双片折屏', '双片折屏', 'PD', 2, '["两折屏风","双联屏"]', '两片面板以一道铰接线折叠'),
('six_dim_A', 'PD-三片折屏', '三片折屏', 'PD', 3, '["三折屏风","三联屏"]', '三片面板以两道铰接线连接'),
('six_dim_A', 'PD-多片折屏', '多片折屏', 'PD', 4, '["多折屏风","多联屏"]', '四片以上面板连续铰接并可折叠'),
('six_dim_A', 'PD-弧形围合', '弧形围合', 'PD', 5, '["弧形屏风","环抱隔断"]', '整体以弧线或多片折线形成围合'),
('six_dim_A', 'PD-模块拼接', '模块拼接', 'PD', 6, '["组合隔断","模块屏"]', '多个标准面板或单元可重复拼接'),
('six_dim_A', 'PD-滑动隔断', '滑动隔断', 'PD', 7, '["移动隔断","推拉屏"]', '面板沿水平轨道滑动开合'),
('six_dim_A', 'PD-悬挂隔断', '悬挂隔断', 'PD', 8, '["吊挂屏","悬空隔断"]', '隔断从顶部吊挂，底部不落地'),
('six_dim_A', 'PD-架体隔断', '架体隔断', 'PD', 9, '["置物架隔断","格架屏"]', '以开放架体或格子架作为分隔主体'),
('six_dim_A', 'PD-异形/其他', '异形/其他', 'PD', 10, '["艺术隔断","特殊屏风"]', '无法归入以上组合形态的特殊轮廓')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 B 维度 × PD 屏风/隔断（10 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_B', 'PD-实体板', '实体板', 'PD', 1, '["实心屏板","封闭面板"]', '面板为不透空的连续实体表面'),
('six_dim_B', 'PD-格栅', '格栅', 'PD', 2, '["竖格栅","条栅隔断"]', '由平行条杆排列构成，条间可透视'),
('six_dim_B', 'PD-镂空花格', '镂空花格', 'PD', 3, '["花格屏风","雕花隔断"]', '板面开有规则或装饰性镂空图案'),
('six_dim_B', 'PD-藤编/绳编', '藤编/绳编', 'PD', 4, '["藤编屏","绳网隔断"]', '面板由藤条、绳或编带交叉编织'),
('six_dim_B', 'PD-玻璃', '玻璃', 'PD', 5, '["玻璃隔断","透明屏"]', '主要面板为透明、半透明或磨砂玻璃'),
('six_dim_B', 'PD-布艺软包', '布艺软包', 'PD', 6, '["软包屏风","布面隔断"]', '面板表面有织物包覆和可见填充厚度'),
('six_dim_B', 'PD-声学吸音面', '声学吸音面', 'PD', 7, '["吸音屏","声学隔断"]', '面板有声学毛毡、微孔或商品文字明确标注吸音'),
('six_dim_B', 'PD-开放置物架', '开放置物架', 'PD', 8, '["层架隔断","书架屏风"]', '主体为多层开放格，可放置物品'),
('six_dim_B', 'PD-混合拼接', '混合拼接', 'PD', 9, '["多材料屏","实虚组合"]', '同一面板明显由两种以上结构或材料分区拼接'),
('six_dim_B', 'PD-异形/其他', '异形/其他', 'PD', 10, '["特殊面板","其他屏面"]', '无法归入以上类型的面板结构')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 C 维度 × PD 屏风/隔断（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_C', 'PD-无连接单片', '无连接单片', 'PD', 1, '["单片无铰","独立屏"]', '单片面板无与其他面板的可见连接件'),
('six_dim_C', 'PD-合页铰接', '合页铰接', 'PD', 2, '["合页折屏","金属合页"]', '相邻面板以可见合页连接并可折叠'),
('six_dim_C', 'PD-转轴连接', '转轴连接', 'PD', 3, '["立轴连接","旋转轴"]', '面板沿竖向转轴转动，轴线结构可见'),
('six_dim_C', 'PD-插接模块', '插接模块', 'PD', 4, '["卡槽拼接","插槽连接"]', '模块通过槽口、卡扣或插销可拆拼接'),
('six_dim_C', 'PD-金属连接杆', '金属连接杆', 'PD', 5, '["连接管","金属拉杆"]', '面板之间以外露金属杆或管件连接'),
('six_dim_C', 'PD-轨道连接', '轨道连接', 'PD', 6, '["滑轨隔断","导轨连接"]', '面板顶部或底部嵌入连续滑轨'),
('six_dim_C', 'PD-绳索/吊线连接', '绳索/吊线连接', 'PD', 7, '["吊线屏","绳挂隔断"]', '独立单元由绳索、钢索或吊线串联'),
('six_dim_C', 'PD-隐藏连接', '隐藏连接', 'PD', 8, '["无缝连接","暗铰"]', '面板间可活动或拼接，但正面看不到明显连接件'),
('six_dim_C', 'PD-异形/其他', '异形/其他', 'PD', 9, '["特殊连接","其他铰接"]', '无法归入以上类型的连接结构')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 D 维度 × PD 屏风/隔断（10 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_D', 'PD-落地宽脚', '落地宽脚', 'PD', 1, '["宽底座","板式底脚"]', '面板底部有明显加宽的落地脚或底板'),
('six_dim_D', 'PD-T形脚', 'T形脚', 'PD', 2, '["T字底脚","一字横脚"]', '竖向支柱底部连接水平横脚形成T形'),
('six_dim_D', 'PD-金属框架脚', '金属框架脚', 'PD', 3, '["金属底架","管状框架"]', '底部由金属管或扁钢框架承托'),
('six_dim_D', 'PD-脚轮移动', '脚轮移动', 'PD', 4, '["移动屏风","带轮隔断"]', '底座下方可见脚轮或万向轮'),
('six_dim_D', 'PD-顶天立地', '顶天立地', 'PD', 5, '["顶地撑","张紧立柱"]', '立柱同时抵住地面与顶面形成张紧固定'),
('six_dim_D', 'PD-墙面固定', '墙面固定', 'PD', 6, '["靠墙隔断","壁装屏"]', '隔断通过连接件固定在墙面'),
('six_dim_D', 'PD-吊顶悬挂', '吊顶悬挂', 'PD', 7, '["顶吊屏","吊挂隔断"]', '隔断重量主要由顶部吊件承担'),
('six_dim_D', 'PD-地轨滑动', '地轨滑动', 'PD', 8, '["地轨屏","推拉地轨"]', '底部嵌入或运行于地面导轨'),
('six_dim_D', 'PD-无明显底座', '无明显底座', 'PD', 9, '["隐藏底座","无脚屏"]', '正视无法看到独立脚、底板或轨道'),
('six_dim_D', 'PD-异形/其他', '异形/其他', 'PD', 10, '["特殊安装","其他底座"]', '无法归入以上类型的安装或底座形态')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 F 维度 × PD 屏风/隔断（10 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_F', 'PD-无功能', '无功能', 'PD', 1, '["纯分隔","普通屏风"]', '除空间分隔外无其他可见功能构件'),
('six_dim_F', 'PD-可折叠', '可折叠', 'PD', 2, '["折屏","可收折屏风"]', '多片面板可沿铰接点折叠收拢'),
('six_dim_F', 'PD-可移动', '可移动', 'PD', 3, '["移动隔断","带轮屏"]', '可见脚轮、手柄或其他专用移动结构'),
('six_dim_F', 'PD-置物/书架', '置物/书架', 'PD', 4, '["置物屏风","书架隔断"]', '隔断上设有可放物的层板或开放格'),
('six_dim_F', 'PD-挂衣', '挂衣', 'PD', 5, '["挂衣隔断","衣钩屏"]', '面板或架体上可见挂钩、挂杆或衣帽架'),
('six_dim_F', 'PD-声学吸音', '声学吸音', 'PD', 6, '["吸音隔断","降噪屏"]', '只在吸音材料结构可见或商品文字明确时判定'),
('six_dim_F', 'PD-白板/展示', '白板/展示', 'PD', 7, '["书写屏","展板隔断"]', '面板可书写、磁吸或张贴展示内容'),
('six_dim_F', 'PD-绿植组合', '绿植组合', 'PD', 8, '["植物隔断","花槽屏风"]', '隔断与花槽、种植盒或绿植支架连成整体'),
('six_dim_F', 'PD-灯光', '灯光', 'PD', 9, '["发光隔断","灯带屏风"]', '面板或框架可见集成灯带或发光模块'),
('six_dim_F', 'PD-异形/其他', '异形/其他', 'PD', 10, '["其他隔断功能","特殊功能屏"]', '无法归入以上类型的可见附加功能')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 A 维度 × CW 窗帘/窗饰（10 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_A', 'CW-布艺开合帘', '布艺开合帘', 'CW', 1, '["布帘","对开帘"]', '织物帘身沿水平轨道或帘杆左右开合'),
('six_dim_A', 'CW-纱帘', '纱帘', 'CW', 2, '["窗纱","透光纱帘"]', '帘身轻薄半透明，可透光且可见细密网纹'),
('six_dim_A', 'CW-罗马帘', '罗马帘', 'CW', 3, '["折叠罗马帘","上收布帘"]', '帘身向上收起时形成水平层叠'),
('six_dim_A', 'CW-卷帘', '卷帘', 'CW', 4, '["上卷帘","滚轴帘"]', '平整帘布绕顶部卷管上下收卷'),
('six_dim_A', 'CW-百叶帘', '百叶帘', 'CW', 5, '["横百叶","百叶窗"]', '多片平行叶片水平排列并可调角度'),
('six_dim_A', 'CW-垂直帘', '垂直帘', 'CW', 6, '["竖百叶","垂直叶片帘"]', '多片竖向长条叶片并排悬挂'),
('six_dim_A', 'CW-蜂巢帘', '蜂巢帘', 'CW', 7, '["风琴帘","蜂窝帘"]', '侧视可见连续中空蜂巢或风琴褶结构'),
('six_dim_A', 'CW-柔纱帘', '柔纱帘', 'CW', 8, '["调光帘","斑马帘"]', '透纱与不透光条带交替，通过错位调光'),
('six_dim_A', 'CW-面板帘', '面板帘', 'CW', 9, '["日式面板帘","滑动布板"]', '多片平整宽幅布板沿多轨水平滑动'),
('six_dim_A', 'CW-异形/其他', '异形/其他', 'CW', 10, '["特殊窗饰","其他帘类"]', '无法归入以上类型的窗口遮挡结构')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 B 维度 × CW 窗帘/窗饰（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_B', 'CW-挂钩打褶', '挂钩打褶', 'CW', 1, '["普通挂钩","打褶帘头"]', '帘布顶部以挂钩固定并形成规则褶皱'),
('six_dim_B', 'CW-四爪/多褶', '四爪/多褶', 'CW', 2, '["四爪钩","多倍褶"]', '每个挂点附近被集中收成四爪或多道立褶'),
('six_dim_B', 'CW-波浪帘', '波浪帘', 'CW', 3, '["S形帘头","蛇形帘"]', '顶部沿轨道形成连续等距S形波浪'),
('six_dim_B', 'CW-穿杆', '穿杆', 'CW', 4, '["杆袋帘","套杆帘"]', '帘布顶部缝成连续套袋，帘杆从中穿过'),
('six_dim_B', 'CW-打孔环', '打孔环', 'CW', 5, '["罗马圈","孔环帘"]', '帘布顶部排列大型金属或塑料环孔'),
('six_dim_B', 'CW-轨道带', '轨道带', 'CW', 6, '["挂轨带","帘头轨带"]', '顶部缝有连续窄带并以滑轮挂接轨道'),
('six_dim_B', 'CW-明装帘头', '明装帘头', 'CW', 7, '["装饰帘头","帘楣"]', '主帘上方有独立可见的短帘或装饰帘楣'),
('six_dim_B', 'CW-盒式帘头', '盒式帘头', 'CW', 8, '["帘盒","窗帘盒"]', '轨道和帘布顶部被硬质盒体遮挡'),
('six_dim_B', 'CW-异形/其他', '异形/其他', 'CW', 9, '["特殊帘头","其他上部结构"]', '无法归入以上类型的帘头或上部构造')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 C 维度 × CW 窗帘/窗饰（8 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_C', 'CW-单层', '单层', 'CW', 1, '["单帘","单层窗帘"]', '窗口只有一层帘身或叶片系统'),
('six_dim_C', 'CW-双层布纱', '双层布纱', 'CW', 2, '["布纱双层","遮光帘加纱帘"]', '同一窗口前后并置遮光布帘与透光纱帘'),
('six_dim_C', 'CW-左右对开', '左右对开', 'CW', 3, '["双开帘","对开窗帘"]', '两幅帘身从中央分开并向左右收拢'),
('six_dim_C', 'CW-单边开合', '单边开合', 'CW', 4, '["单开帘","一侧收帘"]', '整幅帘身统一向左或向右一侧收拢'),
('six_dim_C', 'CW-连续波浪', '连续波浪', 'CW', 5, '["S形褶","等距波形"]', '帘身从顶到底保持连续等距波形褶皱'),
('six_dim_C', 'CW-平面垂落', '平面垂落', 'CW', 6, '["平帘","无褶垂帘"]', '帘身展开时为平整平面，几乎无立体褶皱'),
('six_dim_C', 'CW-分幅拼接', '分幅拼接', 'CW', 7, '["多幅拼帘","拼色帘身"]', '帘身由多个布幅或色块以可见缝线拼接'),
('six_dim_C', 'CW-异形/其他', '异形/其他', 'CW', 8, '["特殊褶型","其他帘身组合"]', '无法归入以上类型的帘身褶型或组合')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 D 维度 × CW 窗帘/窗饰（9 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_D', 'CW-窗帘杆', '窗帘杆', 'CW', 1, '["明杆","罗马杆"]', '帘体悬挂于可见圆杆或装饰杆'),
('six_dim_D', 'CW-壁装轨道', '壁装轨道', 'CW', 2, '["墙装滑轨","侧装轨道"]', '轨道通过支架固定在窗上方墙面'),
('six_dim_D', 'CW-顶装轨道', '顶装轨道', 'CW', 3, '["顶装滑轨","天花轨道"]', '轨道直接固定于顶面或窗洞顶部'),
('six_dim_D', 'CW-隐藏轨道', '隐藏轨道', 'CW', 4, '["暗轨","帘盒内轨道"]', '轨道藏于帘盒或吊顶槽内，正面不可见'),
('six_dim_D', 'CW-窗框内装', '窗框内装', 'CW', 5, '["内嵌安装","窗洞内装"]', '帘体与机构整体安装在窗框内侧'),
('six_dim_D', 'CW-手拉', '手拉', 'CW', 6, '["手动开合","直接拉帘"]', '直接用手拉动帘身，无可见拉珠或电机'),
('six_dim_D', 'CW-拉珠/拉绳', '拉珠/拉绳', 'CW', 7, '["珠链拉绳","循环拉珠"]', '窗侧可见珠链、拉绳或拉带操作件'),
('six_dim_D', 'CW-电动轨道', '电动轨道', 'CW', 8, '["电机帘","智能窗帘轨"]', '可见电机端头、电源线或图文明确标注电动'),
('six_dim_D', 'CW-异形/其他', '异形/其他', 'CW', 9, '["特殊安装窗饰","其他驱动"]', '无法归入以上类型的安装或驱动方式')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 六维 F 维度 × CW 窗帘/窗饰（11 项）
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark) VALUES
('six_dim_F', 'CW-普通遮光', '普通遮光', 'CW', 1, '["常规遮光","日常窗帘"]', '只在图文标注普通遮光或无更高等级时选择'),
('six_dim_F', 'CW-高遮光', '高遮光', 'CW', 2, '["高遮光帘","80%遮光"]', '商品图文明确标注高遮光或较高遮光率'),
('six_dim_F', 'CW-全遮光', '全遮光', 'CW', 3, '["全黑窗帘","blackout"]', '商品图文明确标注全遮光、百分百遮光或 blackout'),
('six_dim_F', 'CW-透光不透人', '透光不透人', 'CW', 4, '["隐私纱","采光纱帘"]', '帘身允许日光透过，同时图文标注保护隐私'),
('six_dim_F', 'CW-纯装饰', '纯装饰', 'CW', 5, '["装饰帘","帘楣装饰"]', '主要用于视觉装饰，无明显遮光或隐私功能'),
('six_dim_F', 'CW-隔热', '隔热', 'CW', 6, '["保温窗帘","隔热帘"]', '图文明确标注隔热、保温或反射热能'),
('six_dim_F', 'CW-吸音', '吸音', 'CW', 7, '["吸音窗帘","降噪帘"]', '图文明确标注声学吸音或降噪性能'),
('six_dim_F', 'CW-电动', '电动', 'CW', 8, '["智能开合","电机驱动"]', '可见电机或图文明确标注遥控、智能电动'),
('six_dim_F', 'CW-阻燃', '阻燃', 'CW', 9, '["防火窗帘","阻燃布"]', '只在图文或规格明确标注阻燃等级时判定'),
('six_dim_F', 'CW-可水洗', '可水洗', 'CW', 10, '["水洗窗帘","可洗帘"]', '洗涤标识或商品文字明确说明可水洗'),
('six_dim_F', 'CW-异形/其他', '异形/其他', 'CW', 11, '["其他窗饰功能","特殊功能帘"]', '只记录图片或明确商品文字可确认的其他功能')
ON CONFLICT (dict_type, dict_code) DO NOTHING;
-- <<< SIX_DIM_DICT_SEED <<<

-- >>> SIX_DIM_SCHEMA_SEED (V30, do not edit manually) >>>
INSERT INTO six_dim_schema (category_code, dim_key, label, description, sort_order) VALUES
-- FS 座椅/沙发
('FS','A','轮廓形态','整体造型，如弧形、方盒形、蛋形、模块化组合',1),
('FS','B','靠背/背部特征','靠背高度、包裹性、编织镂空等',2),
('FS','C','扶手特征','扶手形态，如无扶手、环形扶手、实木扶手',3),
('FS','D','腿部/底座特征','腿部形态，如细腿、落地底座、金属框架',4),
('FS','E','表面材质','实木、皮革、布艺、金属等表面材质',5),
('FS','F','软包填充形态','软包饱满度、绗缝、拉扣等填充形态',6),
-- SF 沙发
('SF','A','轮廓形态','整体造型，如L型、弧形、一字型、模块化组合',1),
('SF','B','靠背/背部特征','靠背高度、倾斜角度、包裹性',2),
('SF','C','扶手特征','扶手形态，如无扶手、低扶手、宽厚扶手',3),
('SF','D','腿部/底座特征','落地式、细腿、金属脚、悬浮底座',4),
('SF','E','表面材质','皮革、布艺、羊羔绒、天鹅绒等',5),
('SF','F','软包填充形态','坐垫/靠背填充饱满度、绗缝、拉扣',6),
-- TB 茶几
('TB','A','整体造型/轮廓','茶几整体形态，如圆形、方形、异形、组合式',1),
('TB','B','台面形态','台面形状、厚度、悬浮/内嵌设计',2),
('TB','C','台面边缘/连接部','台面边缘处理、与支撑结构的连接方式',3),
('TB','D','桌腿/底座','桌腿形态，如细腿、敦实柱腿、金属框架、悬浮底座',4),
('TB','E','表面材质','大理石、玻璃、实木、金属等台面/框架材质',5),
('TB','F','收纳/功能件','抽屉、层板、旋转功能件等附加功能',6),
-- FC 柜类
('FC','A','整体造型/轮廓','柜体整体形态，如高柜、矮柜、组合柜、悬浮柜',1),
('FC','B','门板/抽屉特征','门板分割方式、抽屉排列、开放格/封闭格比例',2),
('FC','C','拉手/五金特征','拉手形态，如无拉手、明装拉手、隐藏拉手、金属拉手',3),
('FC','D','底座/支脚','落地式、高脚、金属支脚、悬浮挂墙',4),
('FC','E','表面材质','实木、板材、岩板、藤编、烤漆等表面材质',5),
('FC','F','内部结构/功能分区','内部隔层、抽屉、灯带、视听设备位等功能分区',6),
-- BS 吧椅
('BS','A','座面轮廓','座面形状，如圆形、方形、马蹄形',1),
('BS','B','靠背/背部特征','靠背高度、包裹性，无靠背/低靠背/高靠背',2),
('BS','C','扶手特征','扶手形态，如无扶手、小扶手、环形扶手',3),
('BS','D','底座/升降杆','固定底座、三脚/四脚底座、气压升降杆',4),
('BS','E','表面材质','皮革、金属、实木、塑料等',5),
('BS','F','软包填充形态','座面/靠背软包形态、厚度、绗缝',6),
-- OF 办公家具
('OF','A','整体造型/轮廓','家具整体形态，如班台、职员桌、会议桌、文件柜',1),
('OF','B','工作面/背部特征','台面/工作面形态，或柜类背板/门板特征',2),
('OF','C','侧部/连接部','侧板、挡板、线槽、扶手/侧翼结构',3),
('OF','D','支撑/底座','桌腿、桌架、柜脚、人体工学底盘',4),
('OF','E','表面材质','实木皮、板材、金属、网布、皮革等',5),
('OF','F','功能件/软包','抽屉、线槽、升降机构、坐垫软包等功能件',6),
-- DT 餐桌
('DT','A','造型','餐桌整体俯视轮廓，如长桌、圆桌、方桌、跑道形、岛台一体桌',1),
('DT','B','台面形态','台面厚度与构造，如平板薄面、厚台面、悬浮台面、转盘台面',2),
('DT','C','边缘/结构','台面边缘工艺与附属结构，如直边、马肚边、瀑布边、裙边/立水',3),
('DT','D','桌腿/底座','支撑形态，如四直腿、外八腿、喇叭/郁金香底座、落地箱式',4),
('DT','E','表面材质','岩板、实木、玻璃、大理石等台面/框架材质',5),
('DT','F','功能/展开方式','固定式、伸缩、折叠、旋转展开、升降、储物等',6),
-- BD 床
('BD','A','整体造型','床体整体形态，如齐边床、内嵌床、地台床、箱体床、上下床',1),
('BD','B','床头','床头/床屏形态（识别置信度最高维度），如软包大靠包、拉扣床头、平板薄床头、拱形床头',2),
('BD','C','床尾/床边','床尾屏板与床沿形态，如齐边无床尾、高床尾屏、宽边床沿',3),
('BD','D','床脚/底座','支脚与底座形态，如实木脚、金属脚、落地无脚、悬浮底座',4),
('BD','E','表面材质','真皮、布艺、实木、绒布等床体表面材质',5),
('BD','F','储物/功能','气压上掀储物、床体抽屉、床头功能区、床底灯带等',6),
-- LT 灯具
('LT','A','灯体造型','灯体整体剪影，如球形、长条形、枝形、分子式',1),
('LT','B','灯罩/出光','灯罩形态与出光方式，如玻璃罩、布艺罩、无罩裸光源',2),
('LT','C','灯臂/连接','灯体与安装面的连接结构，如吊线吊杆、弧形悬臂、折叠摇臂',3),
('LT','D','安装/底座','安装方式与底座形态，如吊挂式、吸顶式、落地立式、壁挂式',4),
('LT','E','表面材质','金属、玻璃、亚克力、藤竹、布艺等灯体材质',5),
('LT','F','装饰元素','附加装饰构件，如水晶挂饰、流苏穗边、彩色玻璃',6),
-- GENERIC 通用兜底
('GENERIC','A','整体造型/轮廓','产品整体外观形态',1),
('GENERIC','B','上部/背部特征','座椅靠背、柜类背板/门板、桌类台面',2),
('GENERIC','C','侧部/连接部','扶手、侧板、台面边缘、连接结构',3),
('GENERIC','D','支撑/底座','腿部、底座、支脚、底盘',4),
('GENERIC','E','表面材质','主要表面材质与纹理',5),
('GENERIC','F','功能/填充件','软包填充、抽屉、层板等功能件',6)
ON CONFLICT (category_code, dim_key) DO NOTHING;
-- <<< SIX_DIM_SCHEMA_SEED <<<

-- >>> PRODUCT_TAXONOMY_SEED (generated by scripts/generate_six_dim_dict_seed.js, do not edit manually) >>>
-- 扩展一级业务品类（Feature Flag 默认关闭，种子存在不代表进入正式业务候选集）
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order, aliases, remark) VALUES
('category', 'DK', '书桌/写字台', 10, '["书桌","写字台","家庭办公桌","电脑桌"]', '家庭、酒店与书房使用的工作桌，不含 OF 办公职级语义'),
('category', 'MT', '床垫', 11, '["床垫","睡垫","弹簧床垫","乳胶床垫"]', '独立于床架的睡眠承托产品，内部结构仅在剖面或文字可见时判定'),
('category', 'MR', '镜子', 12, '["镜子","落地镜","穿衣镜","装饰镜"]', '以镜面、边框和安装支撑方式为主要结构的反射类家居产品'),
('category', 'RG', '地毯', 13, '["地毯","块毯","客厅毯","床边毯"]', '铺设于地面的织物或编织产品，以轮廓、图案、边缘和织造表面区分'),
('category', 'PD', '屏风/隔断', 14, '["屏风","隔断","折屏","空间分隔"]', '非柜类的空间分隔结构，包括折屏、滑动、悬挂与声学隔断'),
('category', 'CW', '窗帘/窗饰', 15, '["窗帘","窗饰","卷帘","百叶帘","罗马帘"]', '布艺开合帘、卷帘、百叶等窗口软装及其可见安装结构')
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 二级产品类型知识层：独立旁路，不关联 rspu_master，不参与编码/报价/订单/同款
INSERT INTO knowledge_product_type
    (type_code, type_name, business_category_code, schema_category_code, aliases, room_tags, description, sort_order) VALUES
('DINING_CHAIR', '餐椅', 'FS', 'FS', '["餐桌椅","吃饭椅"]'::jsonb, '["DINING_ROOM"]'::jsonb, '用于餐桌周边的单人座椅', 1),
('LOUNGE_CHAIR', '休闲椅', 'FS', 'FS', '["休闲单椅","主人椅"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '以放松坐姿为主的单人椅', 2),
('ARMCHAIR', '扶手椅', 'FS', 'FS', '["有扶手椅","扶手单椅"]'::jsonb, '["LIVING_ROOM","STUDY"]'::jsonb, '两侧具有明确扶手的单人椅', 3),
('ACCENT_CHAIR', '装饰单椅', 'FS', 'FS', '["造型椅","点缀椅"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '以空间视觉点缀为主的单椅', 4),
('ROCKING_CHAIR', '摇椅', 'FS', 'FS', '["摇摇椅","弧底椅"]'::jsonb, '["LIVING_ROOM","BALCONY"]'::jsonb, '底部具有弧形摇杆或摇摆机构的座椅', 5),
('FOLDING_CHAIR', '折叠椅', 'FS', 'FS', '["可折椅","收折椅"]'::jsonb, '["DINING_ROOM","BALCONY"]'::jsonb, '框架可折叠收纳的座椅', 6),
('HANGING_CHAIR', '吊椅', 'FS', 'FS', '["秋千椅","悬挂椅"]'::jsonb, '["BALCONY","LIVING_ROOM"]'::jsonb, '座体通过吊链或吊绳悬挂的椅类', 7),
('BENCH', '长凳/床尾凳', 'FS', 'FS', '["长凳","床尾凳","换鞋凳"]'::jsonb, '["BEDROOM","ENTRYWAY","DINING_ROOM"]'::jsonb, '可容纳两人以上或用于床尾的长条座具', 8),
('OTTOMAN', '脚踏', 'FS', 'FS', '["脚凳","搁脚凳"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '与沙发或单椅配套的无靠背脚踏', 9),
('POUF', '坐墩', 'FS', 'FS', '["蒲团","软坐墩"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '低矮、多为软体的无靠背坐具', 10),
('STOOL', '矮凳', 'FS', 'FS', '["小凳子","无背凳"]'::jsonb, '["DINING_ROOM","ENTRYWAY"]'::jsonb, '低高度的无靠背单人凳', 11),
('CHAIR_LOUNGER', '单人躺椅', 'FS', 'FS', '["躺椅","贵妃椅"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '可支撑腿部伸展的单人躺坐具', 12),
('LOVESEAT', '双人沙发', 'SF', 'SF', '["二人位沙发","情侣沙发"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '主要容纳两人的小型沙发', 13),
('STRAIGHT_SOFA', '直排沙发', 'SF', 'SF', '["一字沙发","直线沙发"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '座位沿单一直线排列的沙发', 14),
('SECTIONAL_SOFA', '转角沙发', 'SF', 'SF', '["L型沙发","转角组合"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '座位在转角处连续延伸的沙发', 15),
('MODULAR_SOFA', '模块沙发', 'SF', 'SF', '["组合沙发","积木沙发"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '由多个可重组座位模块构成', 16),
('SOFA_BED', '沙发床', 'SF', 'SF', '["可睡沙发","折叠沙发床"]'::jsonb, '["LIVING_ROOM","GUEST_ROOM"]'::jsonb, '可展开或翻折为睡眠面的沙发', 17),
('RECLINER_SOFA', '功能沙发', 'SF', 'SF', '["电动沙发","伸展沙发"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '座位可躺倒或展开脚托的功能沙发', 18),
('CURVED_SOFA', '弧形沙发', 'SF', 'SF', '["弯沙发","月牙沙发"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '座位整体沿弧线排列的沙发', 19),
('CHAISE_SOFA', '贵妃/躺榻组合', 'SF', 'SF', '["贵妃沙发","躺位沙发"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '直排座位与长躺位组合的沙发', 20),
('COFFEE_TABLE', '茶几', 'TB', 'TB', '["客厅中心几","大茶几"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '用于沙发区中心的低桌', 21),
('SIDE_TABLE', '边几', 'TB', 'TB', '["沙发边几","小边桌"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '放置于沙发或座椅侧边的小几', 22),
('END_TABLE', '角几', 'TB', 'TB', '["角桌","端几"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '放置于沙发端部或墙角的小几', 23),
('C_TABLE', 'C形沙发边桌', 'TB', 'TB', '["C形边几","嵌入式边桌"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '底座可插入沙发或床下的C形小桌', 24),
('NESTING_TABLE', '子母/套几', 'TB', 'TB', '["套几","组合几"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '大小多张可嵌套收纳的小几组', 25),
('DRUM_TABLE', '鼓形几', 'TB', 'TB', '["鼓几","墩式边几"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '整体呈鼓或实心墩体的小几', 26),
('PEDESTAL_TABLE', '柱式小几', 'TB', 'TB', '["独柱几","圆盘底边几"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '由中央单柱支撑小台面的几类', 27),
('CONSOLE_TABLE', '玄关台/窄边桌', 'TB', 'TB', '["玄关桌","靠墙窄桌"]'::jsonb, '["ENTRYWAY","LIVING_ROOM"]'::jsonb, '靠墙摆放的窄长高台，过渡归入 TB', 28),
('TV_STAND', '电视柜', 'FC', 'FC', '["视听柜","地柜"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '用于承放电视与视听设备的低柜', 29),
('SIDEBOARD', '餐边柜', 'FC', 'FC', '["餐厅边柜","餐具柜"]'::jsonb, '["DINING_ROOM"]'::jsonb, '放置于餐厅用于餐具与餐酒收纳的柜体', 30),
('CREDENZA', '边柜', 'FC', 'FC', '["矮边柜","靠墙柜"]'::jsonb, '["LIVING_ROOM","DINING_ROOM"]'::jsonb, '靠墙摆放的通用横向矮柜', 31),
('NIGHTSTAND', '床头柜', 'FC', 'FC', '["床边柜","床头小柜"]'::jsonb, '["BEDROOM"]'::jsonb, '放置于床侧的小型收纳柜', 32),
('DRESSER', '斗柜', 'FC', 'FC', '["抽屉柜","五斗柜"]'::jsonb, '["BEDROOM","LIVING_ROOM"]'::jsonb, '以多层水平抽屉为主的柜体', 33),
('WARDROBE', '衣柜', 'FC', 'FC', '["大衣橱","衣帽柜"]'::jsonb, '["BEDROOM","CLOAKROOM"]'::jsonb, '用于挂放与叠放衣物的高柜', 34),
('BOOKCASE', '书柜', 'FC', 'FC', '["书架柜","藏书柜"]'::jsonb, '["STUDY","LIVING_ROOM"]'::jsonb, '以层板收纳书籍的柜体', 35),
('DISPLAY_CABINET', '展示柜', 'FC', 'FC', '["陈列柜","玻璃展柜"]'::jsonb, '["LIVING_ROOM","DINING_ROOM"]'::jsonb, '具有透明门或开放展示面的柜体', 36),
('SHOE_CABINET', '鞋柜', 'FC', 'FC', '["玄关鞋柜","换鞋柜"]'::jsonb, '["ENTRYWAY"]'::jsonb, '用于收纳鞋履的玄关柜体', 37),
('WINE_CABINET', '酒柜', 'FC', 'FC', '["餐酒柜","葡萄酒柜"]'::jsonb, '["DINING_ROOM","LIVING_ROOM"]'::jsonb, '用于存放或展示酒瓶酒具的柜体', 38),
('ENTRY_CABINET', '玄关柜', 'FC', 'FC', '["入户柜","门厅柜"]'::jsonb, '["ENTRYWAY"]'::jsonb, '位于入户区的综合收纳柜', 39),
('MOBILE_CART', '移动柜/推车', 'FC', 'FC', '["带轮柜","收纳推车"]'::jsonb, '["DINING_ROOM","LIVING_ROOM"]'::jsonb, '底部带轮可移动的小柜或推车', 40),
('BAR_STOOL', '吧凳', 'BS', 'BS', '["高凳","无背吧凳"]'::jsonb, '["BAR","KITCHEN"]'::jsonb, '吧台高度的无靠背或低靠背凳', 41),
('BAR_CHAIR', '吧椅', 'BS', 'BS', '["高脚椅","有背吧椅"]'::jsonb, '["BAR","KITCHEN"]'::jsonb, '具有明确靠背的吧台高座椅', 42),
('COUNTER_STOOL', '中岛凳', 'BS', 'BS', '["厨岛凳","柜台凳"]'::jsonb, '["KITCHEN","DINING_ROOM"]'::jsonb, '匹配厨房中岛或柜台高度的高凳', 43),
('ADJUSTABLE_STOOL', '升降吧椅', 'BS', 'BS', '["气压吧椅","可调高吧凳"]'::jsonb, '["BAR","KITCHEN"]'::jsonb, '高度可通过气压或螺旋机构调节的吧椅', 44),
('BACKLESS_STOOL', '无靠背高凳', 'BS', 'BS', '["无背吧凳","高脚凳"]'::jsonb, '["BAR","KITCHEN"]'::jsonb, '无任何靠背构件的高凳', 45),
('TASK_CHAIR', '办公椅', 'OF', 'OF', '["职员椅","任务椅"]'::jsonb, '["OFFICE"]'::jsonb, '日常工位使用的人体工学办公椅', 46),
('EXECUTIVE_CHAIR', '班椅/高管椅', 'OF', 'OF', '["老板椅","总裁椅"]'::jsonb, '["OFFICE"]'::jsonb, '靠背较高、体量较大的高管办公椅', 47),
('GUEST_CHAIR', '访客椅', 'OF', 'OF', '["接待椅","会客椅"]'::jsonb, '["OFFICE"]'::jsonb, '用于办公接待或桌前访客的椅类', 48),
('STAFF_DESK', '职员桌', 'OF', 'OF', '["员工桌","办公桌"]'::jsonb, '["OFFICE"]'::jsonb, '单人或并列职员工位用办公桌', 49),
('EXECUTIVE_DESK', '班台', 'OF', 'OF', '["大班台","总裁桌"]'::jsonb, '["OFFICE"]'::jsonb, '体量大、台面宽厚的高管办公桌', 50),
('MANAGER_DESK', '主管桌', 'OF', 'OF', '["经理桌","主管台"]'::jsonb, '["OFFICE"]'::jsonb, '体量介于班台与职员桌之间的办公桌', 51),
('WORKSTATION', '屏风工位', 'OF', 'OF', '["卡位","格子间工位"]'::jsonb, '["OFFICE"]'::jsonb, '桌面与屏风组成的单人或多人工位系统', 52),
('CONFERENCE_TABLE', '会议桌', 'OF', 'OF', '["会议台","多人会议桌"]'::jsonb, '["OFFICE","MEETING_ROOM"]'::jsonb, '供多人围坐会议的大尺寸桌台', 53),
('TRAINING_TABLE', '培训桌', 'OF', 'OF', '["培训折叠桌","条桌"]'::jsonb, '["OFFICE","TRAINING_ROOM"]'::jsonb, '可并排、收折或翻板的培训用桌', 54),
('HEIGHT_ADJUSTABLE_DESK', '升降办公桌', 'OF', 'OF', '["站立办公桌","电动升降桌"]'::jsonb, '["OFFICE"]'::jsonb, '台面高度可调的办公桌', 55),
('FILING_CABINET', '文件柜', 'OF', 'OF', '["档案柜","资料柜"]'::jsonb, '["OFFICE"]'::jsonb, '用于文件档案分类收纳的办公柜', 56),
('OFFICE_BOOKCASE', '办公书柜', 'OF', 'OF', '["办公室书柜","文件书柜"]'::jsonb, '["OFFICE"]'::jsonb, '办公空间使用的书籍与资料柜', 57),
('OFFICE_CREDENZA', '办公边柜', 'OF', 'OF', '["班台副柜","办公矮柜"]'::jsonb, '["OFFICE"]'::jsonb, '与办公桌或会议区配套的低柜', 58),
('DINING_TABLE', '餐桌', 'DT', 'DT', '["家用餐桌","饭桌"]'::jsonb, '["DINING_ROOM"]'::jsonb, '常规家用或商用用餐桌', 59),
('ROUND_DINING_TABLE', '圆餐桌', 'DT', 'DT', '["圆桌","圆形饭桌"]'::jsonb, '["DINING_ROOM"]'::jsonb, '台面为圆形的餐桌', 60),
('EXTENDABLE_DINING_TABLE', '伸缩餐桌', 'DT', 'DT', '["可延长餐桌","拉伸桌"]'::jsonb, '["DINING_ROOM"]'::jsonb, '台面可通过拉伸、翻板等方式扩展的餐桌', 61),
('BANQUET_TABLE', '宴会桌', 'DT', 'DT', '["宴会长桌","酒店餐桌"]'::jsonb, '["BANQUET_HALL","DINING_ROOM"]'::jsonb, '宴会与酒店多人就餐使用的桌台', 62),
('BAR_TABLE', '吧台桌', 'DT', 'DT', '["高脚桌","吧桌"]'::jsonb, '["BAR","DINING_ROOM"]'::jsonb, '台面高度较高、与吧椅配套的桌台', 63),
('KITCHEN_ISLAND_TABLE', '岛台餐桌', 'DT', 'DT', '["餐岛一体桌","中岛桌"]'::jsonb, '["KITCHEN","DINING_ROOM"]'::jsonb, '与厨房岛台连接或一体化的餐桌', 64),
('UPHOLSTERED_BED', '软包床', 'BD', 'BD', '["布艺床","皮床"]'::jsonb, '["BEDROOM"]'::jsonb, '床头或床体大面积采用软包的床', 65),
('PLATFORM_BED', '平台床', 'BD', 'BD', '["地台床","低平台床"]'::jsonb, '["BEDROOM"]'::jsonb, '床垫承托面较低且床边呈平台形的床', 66),
('STORAGE_BED', '储物床', 'BD', 'BD', '["箱体床","高箱床"]'::jsonb, '["BEDROOM"]'::jsonb, '床下具有上揀或抽屉储物空间的床', 67),
('BUNK_BED', '上下床', 'BD', 'BD', '["双层床","高低床"]'::jsonb, '["KIDS_ROOM","DORMITORY"]'::jsonb, '两个睡眠面上下叠置的床', 68),
('LOFT_BED', '高架床', 'BD', 'BD', '["阁楼床","上床下桌"]'::jsonb, '["KIDS_ROOM","DORMITORY"]'::jsonb, '睡眠面抬高，下方留出桌柜或活动空间的床', 69),
('CANOPY_BED', '四柱床', 'BD', 'BD', '["帷幔床","天蓬床"]'::jsonb, '["BEDROOM"]'::jsonb, '四角立柱向上延伸并可悬挂帷幔的床', 70),
('DAY_BED', '日间床', 'BD', 'BD', '["贵妃床","沙发床榻"]'::jsonb, '["LIVING_ROOM","GUEST_ROOM"]'::jsonb, '白天可坐卧、夜间可睡眠的单人床榻', 71),
('KIDS_BED', '儿童床', 'BD', 'BD', '["小孩床","童床"]'::jsonb, '["KIDS_ROOM"]'::jsonb, '尺寸、护栏或造型为儿童使用设计的床', 72),
('PENDANT_LIGHT', '吊灯', 'LT', 'LT', '["单头吊灯","悬吊灯"]'::jsonb, '["LIVING_ROOM","DINING_ROOM"]'::jsonb, '由吊线或吊杆从顶部悬吊的灯具', 73),
('CHANDELIER', '枝形吊灯', 'LT', 'LT', '["水晶吊灯","多臂吊灯"]'::jsonb, '["LIVING_ROOM","DINING_ROOM"]'::jsonb, '具有多灯臂或装饰性大型悬吊结构的灯具', 74),
('CEILING_LIGHT', '吸顶灯', 'LT', 'LT', '["贴顶灯","半吸顶灯"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '紧贴顶面安装的照明灯具', 75),
('FLOOR_LAMP', '落地灯', 'LT', 'LT', '["立灯","地灯"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '带落地底座与长灯杆的可移动灯具', 76),
('TABLE_LAMP', '台灯', 'LT', 'LT', '["桌灯","床头灯"]'::jsonb, '["STUDY","BEDROOM"]'::jsonb, '放置于桌面或柜面的小型灯具', 77),
('WALL_LIGHT', '壁灯', 'LT', 'LT', '["墙灯","床头壁灯"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '固定在墙面的灯具', 78),
('TRACK_LIGHT', '轨道灯', 'LT', 'LT', '["导轨射灯","磁吸轨道灯"]'::jsonb, '["LIVING_ROOM","COMMERCIAL"]'::jsonb, '灯头安装在条形轨道上的灯具系统', 79),
('RECESSED_LIGHT', '嵌入式灯', 'LT', 'LT', '["筒灯","嵌入射灯"]'::jsonb, '["LIVING_ROOM","COMMERCIAL"]'::jsonb, '灯体嵌入吊顶或墙体、仅露出光口的灯具', 80),
('CLAMP_LIGHT', '夹式灯', 'LT', 'LT', '["夹子灯","夹灯"]'::jsonb, '["STUDY","BEDROOM"]'::jsonb, '通过弹簧夹固定于桌沿或床头的灯具', 81),
('DECORATIVE_LIGHT', '装饰灯', 'LT', 'LT', '["造型灯","艺术灯"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '以造型与氛围装饰为主的灯具', 82),
('WRITING_DESK', '写字台', 'DK', 'DK', '["书桌","写字桌"]'::jsonb, '["STUDY","BEDROOM"]'::jsonb, '以阅读与书写为主的家用桌', 83),
('COMPUTER_DESK', '电脑桌', 'DK', 'DK', '["PC桌","家庭办公桌"]'::jsonb, '["STUDY","BEDROOM"]'::jsonb, '以电脑设备与走线管理为主的书桌', 84),
('CORNER_DESK', '转角书桌', 'DK', 'DK', '["L型书桌","拐角桌"]'::jsonb, '["STUDY","OFFICE"]'::jsonb, '两段工作面构成转角的书桌', 85),
('SECRETARY_DESK', '翻板书桌', 'DK', 'DK', '["秘书柜桌","柜桌"]'::jsonb, '["STUDY","LIVING_ROOM"]'::jsonb, '柜体前板翻下后形成工作面的桌', 86),
('WALL_DESK', '壁挂书桌', 'DK', 'DK', '["悬浮书桌","折叠壁桌"]'::jsonb, '["STUDY","BEDROOM"]'::jsonb, '固定于墙面的悬空或折叠桌', 87),
('SPRING_MATTRESS', '弹簧床垫', 'MT', 'MT', '["弹簧垫","袋装弹簧床垫"]'::jsonb, '["BEDROOM"]'::jsonb, '仅在剖面或商品文字明确时判定的弹簧结构床垫', 88),
('FOAM_MATTRESS', '海绵床垫', 'MT', 'MT', '["泡棉床垫","记忆棉床垫"]'::jsonb, '["BEDROOM"]'::jsonb, '仅在剖面或文字明确时判定的泡棉类床垫', 89),
('LATEX_MATTRESS', '乳胶床垫', 'MT', 'MT', '["天然乳胶垫","乳胶睡垫"]'::jsonb, '["BEDROOM"]'::jsonb, '仅在剖面或文字明确时判定的乳胶床垫', 90),
('HYBRID_MATTRESS', '混合床垫', 'MT', 'MT', '["复合床垫","弹簧海绵混合床垫"]'::jsonb, '["BEDROOM"]'::jsonb, '仅在剖面或文字明确多种承托层组合时判定', 91),
('FOLDING_MATTRESS', '折叠床垫', 'MT', 'MT', '["三折床垫","便携睡垫"]'::jsonb, '["BEDROOM","GUEST_ROOM"]'::jsonb, '具有明显分段折线的可折叠床垫', 92),
('WALL_MIRROR', '壁挂镜', 'MR', 'MR', '["挂墙镜","墙镜"]'::jsonb, '["ENTRYWAY","BATHROOM","BEDROOM"]'::jsonb, '固定在墙面的镜子', 93),
('FLOOR_MIRROR', '落地镜', 'MR', 'MR', '["穿衣镜","全身镜"]'::jsonb, '["BEDROOM","ENTRYWAY"]'::jsonb, '落地摆放或斜靠的全身长镜', 94),
('VANITY_MIRROR', '梳妆镜', 'MR', 'MR', '["化妆镜","台镜"]'::jsonb, '["BEDROOM","BATHROOM"]'::jsonb, '配合梳妆台或台面使用的镜子', 95),
('DECORATIVE_MIRROR', '装饰镜', 'MR', 'MR', '["艺术镜","造型镜"]'::jsonb, '["LIVING_ROOM","ENTRYWAY"]'::jsonb, '以异形、拼组或装饰边框为主的镜子', 96),
('AREA_RUG', '块毯', 'RG', 'RG', '["区域地毯","客厅毯"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '用于覆盖局部地面区域的地毯', 97),
('RUNNER_RUG', '长条毯', 'RG', 'RG', '["走廊毯","走道毯"]'::jsonb, '["HALLWAY","ENTRYWAY"]'::jsonb, '用于走廊或床侧的狭长地毯', 98),
('ROUND_RUG', '圆形地毯', 'RG', 'RG', '["圆毯","圆形块毯"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '外轮廓为圆形的区域地毯', 99),
('OUTDOOR_RUG', '户外地毯', 'RG', 'RG', '["防水地毯","阳台毯"]'::jsonb, '["BALCONY","OUTDOOR"]'::jsonb, '图文明确标注耐候或户外用途的地毯', 100),
('FOLDING_SCREEN', '折屏', 'PD', 'PD', '["折叠屏风","多联屏风"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '多片面板铰接并可折叠的屏风', 101),
('ROOM_DIVIDER', '空间隔断', 'PD', 'PD', '["房间分隔","隔断屏"]'::jsonb, '["LIVING_ROOM","OFFICE"]'::jsonb, '用于划分空间且非柜体的直立分隔', 102),
('SLIDING_PARTITION', '滑动隔断', 'PD', 'PD', '["移动隔墙","推拉隔断"]'::jsonb, '["LIVING_ROOM","OFFICE"]'::jsonb, '面板沿轨道滑动开合的隔断', 103),
('ACOUSTIC_PARTITION', '声学隔断', 'PD', 'PD', '["吸音屏风","降噪隔断"]'::jsonb, '["OFFICE","COMMERCIAL"]'::jsonb, '图文明确具有吸音或降噪性能的隔断', 104),
('DRAPE_CURTAIN', '布艺窗帘', 'CW', 'CW', '["布帘","开合帘"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '沿帘杆或轨道水平开合的布艺帘', 105),
('SHEER_CURTAIN', '纱帘', 'CW', 'CW', '["窗纱帘","透光帘"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '以半透明纱料制成的窗帘', 106),
('ROLLER_BLIND', '卷帘', 'CW', 'CW', '["卷布帘","上卷帘"]'::jsonb, '["STUDY","OFFICE"]'::jsonb, '帘布绕卷管上下收卷的窗饰', 107),
('ROMAN_SHADE', '罗马帘', 'CW', 'CW', '["折叠帘","上收布帘"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '向上收起时形成水平层叠的布帘', 108),
('VENETIAN_BLIND', '百叶帘', 'CW', 'CW', '["横百叶","百叶窗"]'::jsonb, '["STUDY","OFFICE"]'::jsonb, '由多片可调角度水平叶片构成的窗饰', 109),
('CELLULAR_SHADE', '蜂巢帘', 'CW', 'CW', '["风琴帘","蜂窝帘"]'::jsonb, '["BEDROOM","STUDY"]'::jsonb, '截面呈中空蜂巢结构的折叠窗饰', 110)
ON CONFLICT (type_code) DO NOTHING;

-- 扩展品类 A-F Schema；E 维只声明语义，枚举继续复用 material/fabric
INSERT INTO six_dim_schema (category_code, dim_key, label, description, sort_order) VALUES
('DK', 'A', '整体布局/轮廓', '桌体俯视与整体布局', 1),
('DK', 'B', '台面形态', '工作台面的厚薄、层级与构造', 2),
('DK', 'C', '侧部/连接结构', '侧柜、挡板、走线与上架连接', 3),
('DK', 'D', '桌腿/支撑', '桌面以下的承重结构', 4),
('DK', 'E', '表面材质', '统一引用 material/fabric 字典', 5),
('DK', 'F', '收纳/功能', '抽屉、升降、充电、折叠等可见功能', 6),
('MT', 'A', '整体厚度/轮廓', '床垫整体厚度、层级与可见轮廓', 1),
('MT', 'B', '顶面绗缝/表层', '顶面缝线、花纹与可见分区', 2),
('MT', 'C', '边缘工艺', '床垫上下边缘的包边与收口工艺', 3),
('MT', 'D', '侧围结构', '侧围纹理、拼接、提手与拉链结构', 4),
('MT', 'E', '表层材质', '统一引用 material/fabric 字典', 5),
('MT', 'F', '可见功能/结构特征', '仅记录图片或明确商品文字可确认的功能', 6),
('MR', 'A', '镜面整体轮廓', '镜面主体的几何轮廓与组合方式', 1),
('MR', 'B', '边框形态', '边框宽度、层级、包覆与装饰形态', 2),
('MR', 'C', '镜面/边缘工艺', '镜面颜色、分割与磨边、车边等工艺', 3),
('MR', 'D', '安装/支撑', '壁挂、落地、台面、悬挂与嵌墙方式', 4),
('MR', 'E', '边框/主体材质', '统一引用 material/fabric 字典', 5),
('MR', 'F', '附加功能', '灯光、储物、角度调节与智能显示等', 6),
('RG', 'A', '外轮廓', '地毯平面外轮廓与模块组合方式', 1),
('RG', 'B', '图案构成', '毯面主要图案、色块与构图类型', 2),
('RG', 'C', '边缘处理', '直切、包边、锁边、流苏与随形边', 3),
('RG', 'D', '绒高/织造表面', '平织、绒高、圈割结构与立体纹理', 4),
('RG', 'E', '材质', '统一引用 material/fabric 字典', 5),
('RG', 'F', '工艺/功能', '可确认的织造工艺、洗护、耐候与防滑功能', 6),
('PD', 'A', '整体组合形态', '屏风片数、围合、滑动、悬挂与架体形态', 1),
('PD', 'B', '面板结构', '实体板、格栅、镂空、编织、玻璃与声学面', 2),
('PD', 'C', '连接结构', '合页、转轴、插接、轨道与吊线等面板连接', 3),
('PD', 'D', '安装/底座', '落地脚、脚轮、顶地支撑、壁固、吊装与地轨', 4),
('PD', 'E', '表面材质', '统一引用 material/fabric 字典', 5),
('PD', 'F', '附加功能', '折叠、移动、置物、挂衣、吸音、展示与绿植等', 6),
('CW', 'A', '窗饰类型', '开合帘、纱帘、罗马帘、卷帘、百叶等主体类型', 1),
('CW', 'B', '帘头/上部结构', '挂钩、波浪、穿杆、孔环、轨道带与帘盒', 2),
('CW', 'C', '帘身褶型/组合', '单双层、开合方向、波浪褶与分幅拼接', 3),
('CW', 'D', '安装/驱动', '帘杆、壁装/顶装轨道、内装、手动与电动驱动', 4),
('CW', 'E', '面料/主体材质', '统一引用 material/fabric 字典', 5),
('CW', 'F', '遮光/功能', '遮光、隐私、隔热、吸音、电动、阻燃与洗护功能', 6)
ON CONFLICT (category_code, dim_key) DO NOTHING;
-- <<< PRODUCT_TAXONOMY_SEED <<<

-- >>> PRODUCT_ATTRIBUTE_KNOWLEDGE_SEED (generated by scripts/generate_product_attribute_seed.js, do not edit manually) >>>
-- 旧九类一级品类元数据：保留既有兼容别名，并补齐分类边界说明
UPDATE category_dict SET aliases = '["椅子","凳子","单椅","餐椅","靠背椅","休闲椅","扶手椅","长凳","床尾凳","脚踏","坐墩","矮凳"]', remark = '供坐卧但不具备典型多人沙发结构的座具；排除吧椅、办公职级椅和床。凳子、单人沙发等歧义词需结合座高、体量和结构复核。'
WHERE dict_type = 'category' AND dict_code = 'FS';
UPDATE category_dict SET aliases = '["沙发","沙发椅","单人沙发","多人沙发","双人沙发","三人沙发","转角沙发","组合沙发","模块沙发","沙发床","贵妃榻"]', remark = '以连续软包坐面、多人尺度或沙发式模块为主要特征；单人沙发与扶手椅边界需结合整体体量、连续底座和软包结构判定。'
WHERE dict_type = 'category' AND dict_code = 'SF';
UPDATE category_dict SET aliases = '["茶几","咖啡桌","客厅几","边几","角几","套几","子母几","沙发边桌","玄关台"]', remark = '客厅或休闲区使用的低桌和辅助桌；排除餐桌、书桌、办公桌及以收纳为主的柜类。'
WHERE dict_type = 'category' AND dict_code = 'TB';
UPDATE category_dict SET aliases = '["柜类","柜子","收纳柜","电视柜","餐边柜","床头柜","斗柜","衣柜","书柜","鞋柜","展示柜"]', remark = '以封闭或半封闭收纳、陈列为主要功能的柜体；排除只有开放工作台面的桌台类。'
WHERE dict_type = 'category' AND dict_code = 'FC';
UPDATE category_dict SET aliases = '["吧椅","吧凳","高脚椅","高脚凳","中岛凳","升降吧椅"]', remark = '明显高于普通座椅、面向吧台或厨房中岛使用的座具；需结合座高与脚踏结构区别于 FS 普通座椅。'
WHERE dict_type = 'category' AND dict_code = 'BS';
UPDATE category_dict SET aliases = '["办公家具","办公桌","办公椅","班台","班椅","工位","会议桌","培训桌","文件柜"]', remark = '具有明确办公场景、工位系统或职级语义的家具；家庭书房桌优先归入 DK，通用餐桌归入 DT。'
WHERE dict_type = 'category' AND dict_code = 'OF';
UPDATE category_dict SET aliases = '["餐桌","饭桌","圆餐桌","长餐桌","伸缩餐桌","宴会桌","吧台桌","岛台餐桌"]', remark = '以用餐高度和多人围坐为主要特征的桌台；排除茶几、书桌、办公会议桌和独立厨房岛柜。'
WHERE dict_type = 'category' AND dict_code = 'DT';
UPDATE category_dict SET aliases = '["床","床架","软包床","平台床","储物床","上下床","高架床","儿童床"]', remark = '指床架和完整床体，不包含独立床垫；独立床垫归入 MT，日间坐卧家具需结合是否具有正式睡眠承托结构判断。'
WHERE dict_type = 'category' AND dict_code = 'BD';
UPDATE category_dict SET aliases = '["灯具","灯饰","吊灯","吸顶灯","壁灯","落地灯","台灯","轨道灯","筒灯","射灯"]', remark = '具有独立照明功能及灯体、光源或安装结构的产品；排除仅发光但主要用途不是照明的装饰物。'
WHERE dict_type = 'category' AND dict_code = 'LT';

-- 补充二级产品类型：知识层旁路，不关联 RSPU，不参与编码/报价/订单/同款
INSERT INTO knowledge_product_type
    (type_code, type_name, business_category_code, schema_category_code, parent_type_code, aliases, room_tags, description, sort_order) VALUES
('DINING_BENCH', '餐凳', 'FS', 'FS', 'BENCH', '["餐桌长凳","餐厅长凳"]'::jsonb, '["DINING_ROOM"]'::jsonb, '与餐桌配套的多人长条座具', 1001),
('SHOE_BENCH', '换鞋凳', 'FS', 'FS', 'BENCH', '["玄关凳","鞋柜凳"]'::jsonb, '["ENTRYWAY"]'::jsonb, '供入户换鞋使用的凳类', 1002),
('WINDOW_BENCH', '窗边凳', 'FS', 'FS', 'BENCH', '["飘窗凳","窗台凳"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '靠窗或飘窗区域使用的长凳', 1003),
('VANITY_STOOL', '梳妆凳', 'FS', 'FS', 'STOOL', '["化妆凳","妆凳"]'::jsonb, '["BEDROOM"]'::jsonb, '与梳妆台配套的低凳', 1004),
('BATHROOM_VANITY', '浴室柜', 'FC', 'FC', NULL, '["洗手台柜","卫浴柜"]'::jsonb, '["BATHROOM"]'::jsonb, '与洗手盆组合的浴室收纳柜', 1005),
('LINEN_CABINET', '布草柜', 'FC', 'FC', NULL, '["毛巾柜","床品柜"]'::jsonb, '["BATHROOM","BEDROOM"]'::jsonb, '用于收纳毛巾、床品等布草的柜体', 1006),
('KIDS_STORAGE_CABINET', '儿童收纳柜', 'FC', 'FC', NULL, '["玩具柜","儿童柜"]'::jsonb, '["KIDS_ROOM"]'::jsonb, '适合儿童高度和安全要求的收纳柜', 1007),
('CRIB', '婴儿床', 'BD', 'BD', NULL, '["宝宝床","围栏婴儿床"]'::jsonb, '["KIDS_ROOM"]'::jsonb, '四周具有防护围栏的婴幼儿睡眠床', 1008),
('MURPHY_BED', '壁床/墨菲床', 'BD', 'BD', NULL, '["翻板床","隐藏床"]'::jsonb, '["BEDROOM","GUEST_ROOM"]'::jsonb, '可向墙柜方向翻起收纳的床', 1009),
('ADJUSTABLE_BED', '电动调节床', 'BD', 'BD', NULL, '["护理床","升降床"]'::jsonb, '["BEDROOM"]'::jsonb, '床面角度或高度可电动调节的床', 1010),
('VANITY_LIGHT', '镜前灯', 'LT', 'LT', NULL, '["浴室镜灯","化妆镜灯"]'::jsonb, '["BATHROOM","BEDROOM"]'::jsonb, '安装于镜面周边或上方的局部照明灯', 1011),
('CABINET_LIGHT', '柜内灯', 'LT', 'LT', NULL, '["橱柜灯","层板灯"]'::jsonb, '["KITCHEN","CLOAKROOM"]'::jsonb, '安装于柜内或层板下方的辅助灯具', 1012),
('OUTDOOR_LIGHT', '户外灯', 'LT', 'LT', NULL, '["户外壁灯","防水灯"]'::jsonb, '["OUTDOOR","BALCONY"]'::jsonb, '具备户外耐候用途的照明灯具', 1013),
('GARDEN_LIGHT', '庭院灯', 'LT', 'LT', NULL, '["草坪灯","景观灯"]'::jsonb, '["OUTDOOR"]'::jsonb, '用于庭院、步道或草坪的景观照明', 1014),
('DRESSING_TABLE', '梳妆台', 'DK', 'DK', NULL, '["化妆台","妆台"]'::jsonb, '["BEDROOM"]'::jsonb, '以梳妆、化妆和小件收纳为主的桌台', 1015),
('DRAFTING_TABLE', '绘图桌', 'DK', 'DK', NULL, '["制图桌","画图桌"]'::jsonb, '["STUDY","STUDIO"]'::jsonb, '台面角度可调或适合绘图制图的工作桌', 1016),
('GAMING_DESK', '游戏桌', 'DK', 'DK', NULL, '["电竞桌","电竞电脑桌"]'::jsonb, '["STUDY","BEDROOM"]'::jsonb, '面向电脑游戏设备、走线和外设布置的桌台', 1017),
('KIDS_STUDY_DESK', '儿童学习桌', 'DK', 'DK', NULL, '["学生桌","成长书桌"]'::jsonb, '["KIDS_ROOM","STUDY"]'::jsonb, '适合儿童身高并常带高度调节的学习桌', 1018),
('MATTRESS_TOPPER', '床垫薄垫/保护层', 'MT', 'MT', NULL, '["床褥","床垫加垫"]'::jsonb, '["BEDROOM"]'::jsonb, '铺设于主床垫上方的较薄舒适层', 1019),
('AIR_MATTRESS', '充气床垫', 'MT', 'MT', NULL, '["气垫床","充气床"]'::jsonb, '["GUEST_ROOM","OUTDOOR"]'::jsonb, '通过充气形成承托结构的便携床垫', 1020),
('KIDS_MATTRESS', '儿童床垫', 'MT', 'MT', NULL, '["婴儿床垫","青少年床垫"]'::jsonb, '["KIDS_ROOM"]'::jsonb, '适配婴童或儿童床规格的床垫', 1021),
('TABLE_MIRROR', '台镜', 'MR', 'MR', NULL, '["桌面镜","折叠台镜"]'::jsonb, '["BEDROOM","BATHROOM"]'::jsonb, '依靠底座放置于桌面的可移动镜子', 1022),
('LIGHTED_MIRROR', '灯光镜', 'MR', 'MR', NULL, '["发光镜","LED镜"]'::jsonb, '["BATHROOM","BEDROOM"]'::jsonb, '镜面或边框集成照明的镜子', 1023),
('IRREGULAR_RUG', '异形地毯', 'RG', 'RG', 'AREA_RUG', '["不规则地毯","造型毯"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '外轮廓为自由曲线或非规则几何形的区域毯', 1024),
('CARPET_TILE', '拼块地毯', 'RG', 'RG', NULL, '["方块地毯","地毯砖"]'::jsonb, '["OFFICE","COMMERCIAL"]'::jsonb, '由标准化小块拼铺的地毯系统', 1025),
('WALL_TO_WALL_CARPET', '满铺地毯', 'RG', 'RG', NULL, '["工程地毯","整屋地毯"]'::jsonb, '["BEDROOM","OFFICE"]'::jsonb, '按房间边界连续铺设的地毯', 1026),
('HIDE_RUG', '皮毛毯', 'RG', 'RG', NULL, '["牛皮毯","羊皮毯"]'::jsonb, '["LIVING_ROOM","BEDROOM"]'::jsonb, '保留动物皮张或仿皮毛自然轮廓的地毯', 1027),
('HANGING_DIVIDER', '悬挂隔断', 'PD', 'PD', NULL, '["吊挂隔断","吊屏"]'::jsonb, '["LIVING_ROOM","COMMERCIAL"]'::jsonb, '由顶部吊挂、底部不落地的空间隔断', 1028),
('GRILLE_PARTITION', '格栅隔断', 'PD', 'PD', NULL, '["木格栅","竖条隔断"]'::jsonb, '["LIVING_ROOM","ENTRYWAY"]'::jsonb, '由重复条杆构成的半通透隔断', 1029),
('FIXED_SCREEN', '固定屏风', 'PD', 'PD', NULL, '["固定隔断","落地固定屏"]'::jsonb, '["LIVING_ROOM","OFFICE"]'::jsonb, '固定于地面、墙面或顶面的非活动屏风', 1030),
('VERTICAL_BLIND', '垂直帘', 'CW', 'CW', NULL, '["竖百叶","垂直百叶"]'::jsonb, '["OFFICE","LIVING_ROOM"]'::jsonb, '由多片竖向叶片并排悬挂的窗饰', 1031),
('ZEBRA_BLIND', '斑马帘/柔纱帘', 'CW', 'CW', NULL, '["柔纱帘","调光帘"]'::jsonb, '["LIVING_ROOM","STUDY"]'::jsonb, '透纱和遮光条带交替错位调光的卷帘', 1032),
('BAMBOO_BLIND', '竹帘', 'CW', 'CW', NULL, '["竹卷帘","木织帘"]'::jsonb, '["STUDY","BALCONY"]'::jsonb, '以竹木条片或天然纤维编织的窗饰', 1033)
ON CONFLICT (type_code) DO UPDATE SET
    type_name = EXCLUDED.type_name,
    business_category_code = EXCLUDED.business_category_code,
    schema_category_code = EXCLUDED.schema_category_code,
    parent_type_code = EXCLUDED.parent_type_code,
    aliases = EXCLUDED.aliases,
    room_tags = EXCLUDED.room_tags,
    description = EXCLUDED.description,
    sort_order = EXCLUDED.sort_order,
    updated_at = CURRENT_TIMESTAMP;

-- 产品属性定义：只定义语义与归属层，不自动回写任何现有产品数据
INSERT INTO knowledge_product_attribute
    (attribute_id, attribute_code, attribute_name, category_code, product_type_code, value_layer, value_type, unit, enum_options, aliases, description, ai_extractable, required_level, sort_order) VALUES
('ATTR-GENERIC-INDOOR_OUTDOOR', 'INDOOR_OUTDOOR', '使用环境', NULL, NULL, 'RSPU', 'enum', NULL, '[{"code":"INDOOR","name":"室内"},{"code":"OUTDOOR","name":"户外"},{"code":"BOTH","name":"室内外通用"}]'::jsonb, '["室内外","户外适用","使用环境"]'::jsonb, '产品设计适用的环境范围，不以单张场景图推断', true, 'recommended', 1),
('ATTR-GENERIC-TARGET_USERS', 'TARGET_USERS', '适用人群', NULL, NULL, 'RSPU', 'multi_enum', NULL, '[{"code":"ADULT","name":"成人"},{"code":"KIDS","name":"儿童"},{"code":"ELDERLY","name":"适老"},{"code":"ACCESSIBLE","name":"无障碍"}]'::jsonb, '["适用对象","人群"]'::jsonb, '产品设计明确面向的人群，可多选', false, 'optional', 2),
('ATTR-GENERIC-INSTALL_METHOD', 'INSTALL_METHOD', '安装方式', NULL, NULL, 'RSPU', 'multi_enum', NULL, '[{"code":"FLOOR","name":"落地"},{"code":"WALL","name":"壁挂"},{"code":"CEILING","name":"吊装"},{"code":"RECESSED","name":"嵌入"},{"code":"HANGING","name":"悬挂"}]'::jsonb, '["固定方式","安装类型"]'::jsonb, '产品设计要求的主要安装或放置方式', true, 'recommended', 3),
('ATTR-GENERIC-MODULARITY', 'MODULARITY', '组合方式', NULL, NULL, 'RSPU', 'enum', NULL, '[{"code":"FIXED","name":"固定单体"},{"code":"MODULAR","name":"模块化"},{"code":"SET","name":"成套组合"}]'::jsonb, '["模块化","组合形式"]'::jsonb, '款式是固定单体、可重组模块还是成套销售组合', true, 'optional', 4),
('ATTR-GENERIC-FUNCTION_TAGS', 'FUNCTION_TAGS', '功能标签', NULL, NULL, 'RSPU', 'multi_enum', NULL, '[{"code":"STORAGE","name":"储物"},{"code":"FOLDING","name":"折叠"},{"code":"EXTENDABLE","name":"伸缩"},{"code":"HEIGHT_ADJUSTABLE","name":"升降"},{"code":"SWIVEL","name":"旋转"},{"code":"RECLINING","name":"躺倒"},{"code":"MOBILE","name":"移动"}]'::jsonb, '["功能","特性"]'::jsonb, '跨品类的稳定功能集合，只有图片或文字明确时记录', true, 'optional', 5),
('ATTR-GENERIC-CARE_METHOD', 'CARE_METHOD', '清洁维护方式', NULL, NULL, 'RSPU', 'multi_enum', NULL, '[{"code":"WIPE_CLEAN","name":"擦拭清洁"},{"code":"DRY_CLEAN","name":"干洗"},{"code":"HAND_WASH","name":"手洗"},{"code":"MACHINE_WASH","name":"机洗"},{"code":"PROFESSIONAL","name":"专业维护"}]'::jsonb, '["洗护","保养方式"]'::jsonb, '商品说明明确给出的清洁维护要求', false, 'optional', 6),
('ATTR-GENERIC-ASSEMBLY_MODE', 'ASSEMBLY_MODE', '交付组装方式', NULL, NULL, 'RSKU', 'enum', NULL, '[{"code":"ASSEMBLED","name":"整装"},{"code":"PARTIAL","name":"部分组装"},{"code":"KNOCK_DOWN","name":"拆装包装"},{"code":"PROFESSIONAL","name":"专业安装"}]'::jsonb, '["安装服务","组装要求"]'::jsonb, '具体供应单元的包装交付和安装要求', false, 'optional', 7),
('ATTR-GENERIC-CERTIFICATION_TAGS', 'CERTIFICATION_TAGS', '认证标签', NULL, NULL, 'RSKU', 'multi_enum', NULL, '[{"code":"FSC","name":"FSC"},{"code":"BSCI","name":"BSCI"},{"code":"GREENGUARD","name":"GREENGUARD"},{"code":"CE","name":"CE"},{"code":"ROHS","name":"RoHS"},{"code":"OTHER","name":"其他"}]'::jsonb, '["资质","认证"]'::jsonb, '工厂或具体供应单元可提供证明材料的认证', false, 'optional', 8),
('ATTR-FS-SEAT_COUNT', 'SEAT_COUNT', '座位数', 'FS', NULL, 'RSPU', 'integer', 'seat', '[]'::jsonb, '["几人位","座数"]'::jsonb, '正常坐姿下的设计座位数量', true, 'recommended', 1),
('ATTR-FS-SEAT_HEIGHT_MM', 'SEAT_HEIGHT_MM', '座高', 'FS', NULL, 'VARIANT', 'decimal', 'mm', '[]'::jsonb, '["坐高","座面高"]'::jsonb, '地面至主要座面的垂直高度', false, 'recommended', 2),
('ATTR-FS-MAX_LOAD_KG', 'MAX_LOAD_KG', '最大承重', 'FS', NULL, 'VARIANT', 'decimal', 'kg', '[]'::jsonb, '["承重","载重"]'::jsonb, '有测试或规格依据的最大静态承重', false, 'optional', 3),
('ATTR-FS-STACKABLE', 'STACKABLE', '可堆叠', 'FS', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["叠放","可摞放"]'::jsonb, '椅凳是否设计为可稳定堆叠收纳', true, 'optional', 4),
('ATTR-FS-SWIVEL', 'SWIVEL', '可旋转', 'FS', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["转椅","旋转底座"]'::jsonb, '座面或底座是否具备旋转机构', true, 'optional', 5),
('ATTR-FS-RECLINING', 'RECLINING', '可躺调节', 'FS', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["躺倒","靠背调节"]'::jsonb, '靠背或脚托是否具备躺倒调节功能', true, 'optional', 6),
('ATTR-SF-SEAT_COUNT', 'SEAT_COUNT', '座位数', 'SF', NULL, 'RSPU', 'integer', 'seat', '[]'::jsonb, '["几人位","座数"]'::jsonb, '沙发正常坐姿下的设计座位数量', true, 'recommended', 1),
('ATTR-SF-SEAT_HEIGHT_MM', 'SEAT_HEIGHT_MM', '座高', 'SF', NULL, 'VARIANT', 'decimal', 'mm', '[]'::jsonb, '["坐高","座面高"]'::jsonb, '地面至主要座面的垂直高度', false, 'optional', 2),
('ATTR-SF-SECTION_COUNT', 'SECTION_COUNT', '模块/分段数', 'SF', NULL, 'VARIANT', 'integer', 'piece', '[]'::jsonb, '["模块数","组合件数"]'::jsonb, '当前组合变体包含的独立沙发模块或分段数量', true, 'optional', 3),
('ATTR-SF-RECLINING', 'RECLINING', '功能躺位', 'SF', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["电动躺位","脚托"]'::jsonb, '是否具有可展开脚托或靠背躺倒机构', true, 'optional', 4),
('ATTR-TB-TABLETOP_HEIGHT_MM', 'TABLETOP_HEIGHT_MM', '台面高度', 'TB', NULL, 'VARIANT', 'decimal', 'mm', '[]'::jsonb, '["几高","桌面高"]'::jsonb, '地面至主要台面的高度', false, 'recommended', 1),
('ATTR-TB-NESTING_COUNT', 'NESTING_COUNT', '套几件数', 'TB', NULL, 'VARIANT', 'integer', 'piece', '[]'::jsonb, '["组合数量","几件套"]'::jsonb, '套几或组合几包含的单体数量', true, 'optional', 2),
('ATTR-TB-MOBILE', 'MOBILE', '可移动', 'TB', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["带轮","移动茶几"]'::jsonb, '是否设计有脚轮或专用移动结构', true, 'optional', 3),
('ATTR-FC-DOOR_COUNT', 'DOOR_COUNT', '门扇数', 'FC', NULL, 'VARIANT', 'integer', 'piece', '[]'::jsonb, '["柜门数","门数"]'::jsonb, '当前变体可开启的柜门数量', true, 'optional', 1),
('ATTR-FC-DRAWER_COUNT', 'DRAWER_COUNT', '抽屉数', 'FC', NULL, 'VARIANT', 'integer', 'piece', '[]'::jsonb, '["斗数","抽数"]'::jsonb, '当前变体独立抽屉数量', true, 'optional', 2),
('ATTR-FC-SHELF_COUNT', 'SHELF_COUNT', '层板数', 'FC', NULL, 'VARIANT', 'integer', 'piece', '[]'::jsonb, '["隔板数","层数"]'::jsonb, '当前变体可用层板数量', false, 'optional', 3),
('ATTR-FC-MOUNTING_TYPE', 'MOUNTING_TYPE', '柜体安装类型', 'FC', NULL, 'RSPU', 'enum', NULL, '[{"code":"FREESTANDING","name":"独立落地"},{"code":"WALL_MOUNTED","name":"壁挂"},{"code":"BUILT_IN","name":"嵌入/固定"}]'::jsonb, '["柜体固定方式","落地壁挂"]'::jsonb, '柜体主要安装方式', true, 'recommended', 4),
('ATTR-FC-TV_SIZE_INCH', 'TV_SIZE_INCH', '适配电视尺寸', 'FC', NULL, 'VARIANT', 'decimal', 'inch', '[]'::jsonb, '["电视英寸","适配屏幕"]'::jsonb, '电视柜明确标注可适配的最大电视尺寸', false, 'optional', 5),
('ATTR-BS-SEAT_HEIGHT_MM', 'SEAT_HEIGHT_MM', '座高', 'BS', NULL, 'VARIANT', 'decimal', 'mm', '[]'::jsonb, '["吧椅高度","坐高"]'::jsonb, '地面至座面的垂直高度，是区分吧椅与普通座椅的关键值', false, 'required', 1),
('ATTR-BS-HEIGHT_ADJUSTABLE', 'HEIGHT_ADJUSTABLE', '高度可调', 'BS', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["升降","可调高"]'::jsonb, '座面高度是否可调', true, 'optional', 2),
('ATTR-BS-HAS_FOOTREST', 'HAS_FOOTREST', '带脚踏', 'BS', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["脚踏环","搁脚"]'::jsonb, '是否具有脚踏环或横向搁脚杆', true, 'optional', 3),
('ATTR-BS-SWIVEL', 'SWIVEL', '可旋转', 'BS', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["旋转吧椅","转动"]'::jsonb, '座面是否可围绕中柱旋转', true, 'optional', 4),
('ATTR-BS-MAX_LOAD_KG', 'MAX_LOAD_KG', '最大承重', 'BS', NULL, 'VARIANT', 'decimal', 'kg', '[]'::jsonb, '["承重","载重"]'::jsonb, '有测试或规格依据的最大静态承重', false, 'optional', 5),
('ATTR-OF-COMMERCIAL_GRADE', 'COMMERCIAL_GRADE', '商用强度等级', 'OF', NULL, 'RSKU', 'enum', NULL, '[{"code":"HOME","name":"家用"},{"code":"LIGHT_COMMERCIAL","name":"轻商用"},{"code":"COMMERCIAL","name":"商用"},{"code":"CONTRACT","name":"工程级"}]'::jsonb, '["结构等级","商用等级"]'::jsonb, '具体供应单元可验证的使用强度等级', false, 'optional', 1),
('ATTR-OF-CABLE_MANAGEMENT', 'CABLE_MANAGEMENT', '走线管理', 'OF', NULL, 'RSPU', 'multi_enum', NULL, '[{"code":"GROMMET","name":"过线孔"},{"code":"CABLE_TRAY","name":"走线槽"},{"code":"CABLE_BOX","name":"线盒"},{"code":"VERTICAL_CHANNEL","name":"竖向走线"}]'::jsonb, '["线孔","走线槽"]'::jsonb, '桌台可见或规格明确的线缆管理结构', true, 'optional', 2),
('ATTR-OF-HEIGHT_ADJUSTABLE', 'HEIGHT_ADJUSTABLE', '高度可调', 'OF', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["升降办公桌","升降椅"]'::jsonb, '桌面或座面高度是否可调，需结合 product_type 理解', true, 'optional', 3),
('ATTR-OF-WORKSTATION_CAPACITY', 'WORKSTATION_CAPACITY', '工位人数', 'OF', NULL, 'VARIANT', 'integer', 'seat', '[]'::jsonb, '["几人位工位","工位数"]'::jsonb, '工位系统当前组合可容纳的人数', false, 'optional', 4),
('ATTR-DT-TABLETOP_HEIGHT_MM', 'TABLETOP_HEIGHT_MM', '台面高度', 'DT', NULL, 'VARIANT', 'decimal', 'mm', '[]'::jsonb, '["餐桌高","桌面高"]'::jsonb, '地面至主要用餐台面的高度', false, 'recommended', 1),
('ATTR-DT-SEATING_CAPACITY', 'SEATING_CAPACITY', '建议用餐人数', 'DT', NULL, 'VARIANT', 'integer', 'seat', '[]'::jsonb, '["几人桌","容纳人数"]'::jsonb, '当前尺寸变体建议同时用餐的人数', false, 'recommended', 2),
('ATTR-DT-EXTENDABLE', 'EXTENDABLE', '可伸缩', 'DT', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["延长桌","拉伸桌"]'::jsonb, '台面是否可通过拉伸、翻板等方式扩展', true, 'optional', 3),
('ATTR-BD-MATTRESS_SIZE', 'MATTRESS_SIZE', '适配床垫规格', 'BD', NULL, 'VARIANT', 'text', NULL, '[]'::jsonb, '["床垫尺寸","床规格"]'::jsonb, '床架适配的标准或原始床垫尺寸表达', false, 'required', 1),
('ATTR-BD-SLEEPING_CAPACITY', 'SLEEPING_CAPACITY', '睡眠人数', 'BD', NULL, 'VARIANT', 'integer', 'person', '[]'::jsonb, '["单人双人","容纳人数"]'::jsonb, '当前尺寸变体设计容纳的睡眠人数', false, 'optional', 2),
('ATTR-BD-UNDERBED_STORAGE', 'UNDERBED_STORAGE', '床下储物', 'BD', NULL, 'RSPU', 'enum', NULL, '[{"code":"NONE","name":"无"},{"code":"DRAWER","name":"抽屉储物"},{"code":"LIFT_UP","name":"掀床储物"},{"code":"OPEN","name":"开放置物"}]'::jsonb, '["高箱床","床下抽屉"]'::jsonb, '床下储物的主要结构形式', true, 'optional', 3),
('ATTR-BD-HEADBOARD_HEIGHT_MM', 'HEADBOARD_HEIGHT_MM', '床头高度', 'BD', NULL, 'VARIANT', 'decimal', 'mm', '[]'::jsonb, '["靠背高","床屏高度"]'::jsonb, '地面至床头最高点的垂直高度', false, 'optional', 4),
('ATTR-LT-LIGHT_SOURCE', 'LIGHT_SOURCE', '光源类型', 'LT', NULL, 'VARIANT', 'enum', NULL, '[{"code":"INTEGRATED_LED","name":"集成 LED"},{"code":"REPLACEABLE_BULB","name":"可更换灯泡"},{"code":"LIGHT_STRIP","name":"灯带"},{"code":"OTHER","name":"其他"}]'::jsonb, '["灯芯","光源"]'::jsonb, '当前灯具变体使用的主要光源形式', false, 'recommended', 1),
('ATTR-LT-BULB_BASE', 'BULB_BASE', '灯头接口', 'LT', NULL, 'VARIANT', 'text', NULL, '[]'::jsonb, '["灯口","灯座"]'::jsonb, '如 E27、E14、GU10 等标准灯头接口', false, 'optional', 2),
('ATTR-LT-POWER_W', 'POWER_W', '功率', 'LT', NULL, 'VARIANT', 'decimal', 'W', '[]'::jsonb, '["瓦数","额定功率"]'::jsonb, '当前灯具变体的额定功率', false, 'optional', 3),
('ATTR-LT-COLOR_TEMPERATURE_K', 'COLOR_TEMPERATURE_K', '色温', 'LT', NULL, 'VARIANT', 'integer', 'K', '[]'::jsonb, '["光色","开尔文"]'::jsonb, '当前灯具变体标注的色温', false, 'optional', 4),
('ATTR-LT-DIMMABLE', 'DIMMABLE', '可调光', 'LT', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["调光","亮度调节"]'::jsonb, '是否支持亮度调节', false, 'optional', 5),
('ATTR-LT-VOLTAGE_V', 'VOLTAGE_V', '额定电压', 'LT', NULL, 'VARIANT', 'text', 'V', '[]'::jsonb, '["电压","输入电压"]'::jsonb, '当前灯具变体适用的电压范围', false, 'optional', 6),
('ATTR-LT-IP_RATING', 'IP_RATING', '防护等级', 'LT', NULL, 'RSKU', 'text', NULL, '[]'::jsonb, '["防水等级","IP等级"]'::jsonb, '具体供应单元具备检测或规格依据的 IP 防护等级', false, 'optional', 7),
('ATTR-DK-TABLETOP_HEIGHT_MM', 'TABLETOP_HEIGHT_MM', '台面高度', 'DK', NULL, 'VARIANT', 'decimal', 'mm', '[]'::jsonb, '["桌面高","书桌高"]'::jsonb, '地面至主要工作台面的高度', false, 'recommended', 1),
('ATTR-DK-CABLE_MANAGEMENT', 'CABLE_MANAGEMENT', '走线管理', 'DK', NULL, 'RSPU', 'multi_enum', NULL, '[{"code":"GROMMET","name":"过线孔"},{"code":"CABLE_TRAY","name":"走线槽"},{"code":"CABLE_BOX","name":"线盒"},{"code":"VERTICAL_CHANNEL","name":"竖向走线"}]'::jsonb, '["线孔","走线槽"]'::jsonb, '可见或规格明确的线缆管理结构', true, 'optional', 2),
('ATTR-DK-HEIGHT_ADJUSTABLE', 'HEIGHT_ADJUSTABLE', '高度可调', 'DK', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["成长桌","升降桌"]'::jsonb, '工作台面高度是否可调', true, 'optional', 3),
('ATTR-DK-TILT_ADJUSTABLE', 'TILT_ADJUSTABLE', '台面角度可调', 'DK', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["斜面调节","绘图桌角度"]'::jsonb, '台面是否可改变倾斜角度', true, 'optional', 4),
('ATTR-MT-THICKNESS_MM', 'THICKNESS_MM', '床垫厚度', 'MT', NULL, 'VARIANT', 'decimal', 'mm', '[]'::jsonb, '["垫厚","总厚度"]'::jsonb, '床垫当前变体的整体厚度', false, 'required', 1),
('ATTR-MT-FIRMNESS', 'FIRMNESS', '软硬度', 'MT', NULL, 'VARIANT', 'enum', NULL, '[{"code":"SOFT","name":"偏软"},{"code":"MEDIUM_SOFT","name":"中软"},{"code":"MEDIUM","name":"适中"},{"code":"MEDIUM_FIRM","name":"中硬"},{"code":"FIRM","name":"偏硬"}]'::jsonb, '["硬度","睡感"]'::jsonb, '以工厂或品牌规格为依据的软硬度，不从外观猜测', false, 'recommended', 2),
('ATTR-MT-CORE_STRUCTURE', 'CORE_STRUCTURE', '内芯结构', 'MT', NULL, 'VARIANT', 'multi_enum', NULL, '[{"code":"SPRING","name":"弹簧"},{"code":"FOAM","name":"泡棉"},{"code":"LATEX","name":"乳胶"},{"code":"COIR","name":"椰棕"},{"code":"AIR","name":"充气"}]'::jsonb, '["内材","承托层"]'::jsonb, '仅依据剖面图或明确文字记录的内部承托结构', false, 'optional', 3),
('ATTR-MT-REVERSIBLE', 'REVERSIBLE', '双面可用', 'MT', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["双面睡感","正反两用"]'::jsonb, '床垫是否明确支持翻面使用', false, 'optional', 4),
('ATTR-MT-REMOVABLE_COVER', 'REMOVABLE_COVER', '外套可拆洗', 'MT', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["可拆套","拉链外套"]'::jsonb, '外层套是否可拆卸清洗', true, 'optional', 5),
('ATTR-MR-MOUNTING_TYPE', 'MOUNTING_TYPE', '镜子安装方式', 'MR', NULL, 'RSPU', 'enum', NULL, '[{"code":"WALL","name":"壁挂"},{"code":"FLOOR","name":"落地"},{"code":"TABLE","name":"台面"},{"code":"RECESSED","name":"嵌入"}]'::jsonb, '["支撑方式","挂装方式"]'::jsonb, '镜子的主要安装或支撑方式', true, 'recommended', 1),
('ATTR-MR-LIGHTING', 'LIGHTING', '集成灯光', 'MR', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["LED镜","发光镜"]'::jsonb, '镜体是否集成照明', true, 'optional', 2),
('ATTR-MR-ANTI_FOG', 'ANTI_FOG', '防雾', 'MR', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["除雾","电加热防雾"]'::jsonb, '是否具有明确的防雾或除雾功能', false, 'optional', 3),
('ATTR-MR-MAGNIFICATION', 'MAGNIFICATION', '放大倍率', 'MR', NULL, 'VARIANT', 'decimal', 'x', '[]'::jsonb, '["放大镜倍率","倍数"]'::jsonb, '化妆镜等产品明确标注的放大倍率', false, 'optional', 4),
('ATTR-RG-PILE_HEIGHT_MM', 'PILE_HEIGHT_MM', '绒高', 'RG', NULL, 'VARIANT', 'decimal', 'mm', '[]'::jsonb, '["毛高","绒毛高度"]'::jsonb, '地毯表面绒毛的标称高度', false, 'optional', 1),
('ATTR-RG-WEAVE_METHOD', 'WEAVE_METHOD', '织造方式', 'RG', NULL, 'RSPU', 'enum', NULL, '[{"code":"HAND_KNOTTED","name":"手工打结"},{"code":"HAND_TUFTED","name":"手工簇绒"},{"code":"MACHINE_WOVEN","name":"机织"},{"code":"FLAT_WOVEN","name":"平织"},{"code":"BRAIDED","name":"编织"}]'::jsonb, '["工艺","织法"]'::jsonb, '仅依据工艺图或明确文字记录的织造方式', false, 'optional', 2),
('ATTR-RG-BACKING_TYPE', 'BACKING_TYPE', '背衬类型', 'RG', NULL, 'VARIANT', 'text', NULL, '[]'::jsonb, '["毯底","背胶"]'::jsonb, '地毯背面的基布、防滑层或背胶描述', false, 'optional', 3),
('ATTR-RG-MACHINE_WASHABLE', 'MACHINE_WASHABLE', '可机洗', 'RG', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["洗衣机可洗","机洗毯"]'::jsonb, '商品说明是否明确允许机洗', false, 'optional', 4),
('ATTR-RG-AREA_SQM', 'AREA_SQM', '面积', 'RG', NULL, 'VARIANT', 'decimal', 'sqm', '[]'::jsonb, '["平方米","覆盖面积"]'::jsonb, '当前地毯变体的标称覆盖面积', false, 'optional', 5),
('ATTR-RG-CUSTOM_SIZE', 'CUSTOM_SIZE', '支持定制尺寸', 'RG', NULL, 'RSKU', 'boolean', NULL, '[]'::jsonb, '["尺寸定制","可裁切"]'::jsonb, '具体工厂供应是否接受非标准尺寸定制', false, 'optional', 6),
('ATTR-PD-PANEL_COUNT', 'PANEL_COUNT', '面板数量', 'PD', NULL, 'VARIANT', 'integer', 'piece', '[]'::jsonb, '["几联","片数"]'::jsonb, '当前隔断变体包含的独立面板数量', true, 'optional', 1),
('ATTR-PD-FOLDABLE', 'FOLDABLE', '可折叠', 'PD', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["折屏","收折"]'::jsonb, '面板是否通过铰接结构折叠收拢', true, 'optional', 2),
('ATTR-PD-MOBILE', 'MOBILE', '可移动', 'PD', NULL, 'RSPU', 'boolean', NULL, '[]'::jsonb, '["带轮隔断","移动屏风"]'::jsonb, '是否设计有脚轮或其他移动结构', true, 'optional', 3),
('ATTR-PD-ACOUSTIC_RATING', 'ACOUSTIC_RATING', '声学指标', 'PD', NULL, 'RSKU', 'text', NULL, '[]'::jsonb, '["吸音系数","降噪等级"]'::jsonb, '具体供应单元有检测或规格依据的声学性能指标', false, 'optional', 4),
('ATTR-CW-FINISHED_WIDTH_MM', 'FINISHED_WIDTH_MM', '成品宽度', 'CW', NULL, 'VARIANT', 'decimal', 'mm', '[]'::jsonb, '["帘宽","成品宽"]'::jsonb, '当前窗饰成品展开后的标称宽度', false, 'required', 1),
('ATTR-CW-FINISHED_DROP_MM', 'FINISHED_DROP_MM', '成品高度/帘长', 'CW', NULL, 'VARIANT', 'decimal', 'mm', '[]'::jsonb, '["帘高","帘长","下垂高度"]'::jsonb, '当前窗饰成品的标称垂直尺寸', false, 'required', 2),
('ATTR-CW-OPENING_MODE', 'OPENING_MODE', '开合方式', 'CW', NULL, 'RSPU', 'enum', NULL, '[{"code":"LEFT_RIGHT","name":"左右开合"},{"code":"UP_DOWN","name":"上下收放"},{"code":"ROTATE","name":"叶片旋转"},{"code":"FIXED","name":"固定"}]'::jsonb, '["开启方式","收帘方式"]'::jsonb, '窗饰主体的主要开合运动方式', true, 'optional', 3),
('ATTR-CW-BLACKOUT_LEVEL', 'BLACKOUT_LEVEL', '遮光等级', 'CW', NULL, 'VARIANT', 'enum', NULL, '[{"code":"SHEER","name":"透光"},{"code":"LIGHT_FILTERING","name":"半遮光"},{"code":"HIGH_BLACKOUT","name":"高遮光"},{"code":"BLACKOUT","name":"全遮光"}]'::jsonb, '["遮光率","透光性"]'::jsonb, '以检测或商品明确说明为依据的遮光等级', false, 'recommended', 4),
('ATTR-CW-MOTOR_CONTROL', 'MOTOR_CONTROL', '电机控制方式', 'CW', NULL, 'RSKU', 'multi_enum', NULL, '[{"code":"REMOTE","name":"遥控器"},{"code":"APP","name":"App"},{"code":"VOICE","name":"语音"},{"code":"WALL_SWITCH","name":"墙面开关"},{"code":"SMART_HOME","name":"智能家居接入"}]'::jsonb, '["智能控制","电动窗帘控制"]'::jsonb, '具体供应单元支持的电机控制与智能接入方式', false, 'optional', 5)
ON CONFLICT (attribute_id) DO UPDATE SET
    attribute_code = EXCLUDED.attribute_code,
    attribute_name = EXCLUDED.attribute_name,
    category_code = EXCLUDED.category_code,
    product_type_code = EXCLUDED.product_type_code,
    value_layer = EXCLUDED.value_layer,
    value_type = EXCLUDED.value_type,
    unit = EXCLUDED.unit,
    enum_options = EXCLUDED.enum_options,
    aliases = EXCLUDED.aliases,
    description = EXCLUDED.description,
    ai_extractable = EXCLUDED.ai_extractable,
    required_level = EXCLUDED.required_level,
    sort_order = EXCLUDED.sort_order,
    updated_at = CURRENT_TIMESTAMP;
-- <<< PRODUCT_ATTRIBUTE_KNOWLEDGE_SEED <<<

-- 工厂等级
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('factory_level', 'S', 'S级战略厂', 1),
('factory_level', 'A', 'A级核心厂', 2),
('factory_level', 'B', 'B级合作厂', 3),
('factory_level', 'C', 'C级备选厂', 4)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 报价置信度
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('quote_confidence', 'high', '高', 1),
('quote_confidence', 'mid', '中', 2),
('quote_confidence', 'low', '低', 3)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 尺寸码
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('size', 'S', '小号', 1),
('size', 'M', '中号', 2),
('size', 'L', '大号', 3),
('size', 'SINGLE', '单人位', 4),
('size', 'DOUBLE', '双人位', 5),
('size', 'TRIPLE', '三人位', 6)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 颜色码（精简为 15 个准确色系，覆盖风格百科高频颜色）
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('color', 'CARAMEL', '焦糖棕', 1),
('color', 'BEIGE', '米白/奶油白/燕麦色', 2),
('color', 'CA', '驼色/奶咖色', 3),
('color', 'DB', '深棕/胡桃木色', 4),
('color', 'NATURAL', '原木色', 5),
('color', 'BLACK', '黑色', 6),
('color', 'GRAY', '灰色', 7),
('color', 'NAVY', '藏青/蓝色系', 8),
('color', 'GN', '绿色系', 9),
('color', 'PR', '紫色系', 10),
('color', 'RD', '红色系', 11),
('color', 'OR', '橙色系', 12),
('color', 'PK', '粉色系', 13),
('color', 'YE', '黄色系', 14),
('color', 'WT', '白色', 15)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 场景标签
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('scene', 'LIVING', '客厅', 1),
('scene', 'STUDY', '书房', 2),
('scene', 'BEDROOM', '卧室', 3),
('scene', 'CAFE', '咖啡厅', 4),
('scene', 'OFFICE', '办公室', 5),
('scene', 'HOTEL', '酒店', 6)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 设备类型
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('equipment_type', 'CNC', 'CNC五轴加工中心', 1),
('equipment_type', 'CUTTING', '自动裁皮机', 2),
('equipment_type', 'SEWING', '数控缝纫机', 3),
('equipment_type', 'HOT_PRESS', '热压机', 4),
('equipment_type', 'PAINTING', '喷漆房', 5),
('equipment_type', 'DRYING', '烘干房', 6),
('equipment_type', 'OTHER', '其他', 7)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 物流方式
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('logistics_method', 'SPECIAL', '专线物流', 1),
('logistics_method', 'DEPPON', '德邦', 2),
('logistics_method', 'SF', '顺丰', 3),
('logistics_method', 'SELF', '自提', 4)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 包装类型
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('packaging_type', 'CARTON', '纸箱', 1),
('packaging_type', 'WOODEN', '木架', 2),
('packaging_type', 'WOVEN', '编织袋', 3)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 木材类型
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('wood_type', 'PINE', '进口松木', 1),
('wood_type', 'OAK', '橡木', 2),
('wood_type', 'MIXED', '杂木', 3),
('wood_type', 'OTHER', '其他', 4)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 空间类型（风格数据库 case 用）
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('room_type', 'LIVING_ROOM', '客厅', 1),
('room_type', 'BEDROOM', '卧室', 2),
('room_type', 'DINING_ROOM', '餐厅', 3),
('room_type', 'STUDY_ROOM', '书房', 4),
('room_type', 'OFFICE_EXECUTIVE', '总裁办公室', 5),
('room_type', 'OFFICE_STAFF', '职员办公区', 6),
('room_type', 'OFFICE_MEETING', '会议室', 7),
('room_type', 'CAFE', '咖啡厅', 8),
('room_type', 'HOTEL_ROOM', '酒店客房', 9),
('room_type', 'BAR', '酒吧', 10),
('room_type', 'OUTDOOR', '户外', 11)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- =================== V2 新增字典（工厂模块 + 导入增强） ===================

-- 材质等级字典（对应Excel中的价格列名）
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('material_grade', 'FABRIC_A', 'A级布', 1),
('material_grade', 'FABRIC_AA', 'AA级布', 2),
('material_grade', 'FABRIC_S', 'S级布', 3),
('material_grade', 'FABRIC_SS', 'SS级进口布', 4),
('material_grade', 'LEATHER_HALF', '半皮', 10),
('material_grade', 'LEATHER_A', 'A级全皮', 11),
('material_grade', 'LEATHER_AA', 'AA级全皮', 12),
('material_grade', 'LEATHER_S', 'S级全皮', 13),
('material_grade', 'LEATHER_SS', 'SS级全皮', 14)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 工艺类型字典
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('process_type', 'STANDARD', '标准工艺', 1),
('process_type', 'MODULAR', '模块化组合', 2),
('process_type', 'CUSTOM', '非标定制', 3),
('process_type', 'IRREGULAR', '异形/特殊', 4),
('process_type', 'QUICK', '快单/现货', 5)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 导入行状态字典
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('import_row_status', 'PENDING', '待处理', 1),
('import_row_status', 'PROCESSING', '处理中', 2),
('import_row_status', 'SUCCESS', '成功', 3),
('import_row_status', 'FAILED', '失败', 4),
('import_row_status', 'SKIPPED', '已跳过', 5)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 映射状态字典
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('mapping_status', 'ACTIVE', '生效中', 1),
('mapping_status', 'PAUSED', '暂停', 2),
('mapping_status', 'DISCONTINUED', '已终止', 3)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 工厂来源类型字典
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('factory_source_type', 'MANUAL', '手动录入', 1),
('factory_source_type', 'EXCEL_IMPORT', 'Excel导入', 2),
('factory_source_type', 'API_SYNC', '接口同步', 3)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 导入行类型字典
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('import_row_type', 'PRODUCT', '产品型号行', 1),
('import_row_type', 'MODULE', '模块行', 2),
('import_row_type', 'HEADER', '表头行', 3),
('import_row_type', 'UNKNOWN', '未知', 4)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- ============================================================
-- RBAC 与开发测试账号种子（同步自 database/schema/zz_seed.sql）
-- 注意：缺少本段会导致重置后所有角色零权限，登录后全部接口 403。
-- ============================================================

-- 角色
INSERT INTO sys_role (role_code, role_name) VALUES
('ADMIN', '系统管理员'),
('EDITOR', '编辑员'),
('FACTORY_ADMIN', '工厂管理员'),
('DESIGNER', '设计师'),
('USER', '普通用户')
ON CONFLICT (role_code) DO NOTHING;

-- 权限
INSERT INTO sys_permission (permission_code, permission_name) VALUES
('product:read', '查看产品'),
('product:create', '创建商品'),
('product:update', '编辑产品元数据'),
('product:delete', '删除产品'),
('product:import', '批量导入产品'),
('factory:read', '查看工厂'),
('factory:create', '创建工厂'),
('factory:update', '编辑工厂'),
('factory:delete', '删除工厂'),
('rsku:read', '查看报价'),
('rsku:create', '新增报价'),
('rsku:update', '编辑报价'),
('rsku:delete', '删除报价'),
('quote:read', '查看报价单'),
('quote:generate', '生成报价单'),
('quote:export', '导出报价单'),
('scheme:read', '查看搭配方案'),
('scheme:create', '创建搭配方案'),
('scheme:update', '编辑搭配方案'),
('scheme:delete', '删除搭配方案'),
('dict:create', '创建字典项'),
('dict:update', '编辑字典项'),
('pricing:update', '定价规则管理'),
('user:read', '查看用户'),
('user:create', '创建用户'),
('user:update', '编辑用户'),
('user:delete', '删除用户'),
('user:reset-password', '重置密码'),
('admin:async-metrics', '查看异步线程池指标'),
('admin:vector-backfill', '向量回填'),
('collection:read', '查看产品集'),
('collection:create', '创建产品集'),
('collection:update', '编辑产品集'),
('collection:delete', '删除产品集'),
('capability:read', '查看工厂产品能力'),
('capability:create', '创建工厂产品能力'),
('capability:update', '编辑工厂产品能力'),
('capability:delete', '删除工厂产品能力'),
('designer:profile:read', '查看设计师画像'),
('designer:profile:update', '编辑设计师画像'),
('recommendation:score:config:read', '查看推荐打分配置'),
('recommendation:score:config:update', '编辑推荐打分配置'),
('scheme:candidate:read', '查看 AI 推荐候选'),
('scheme:candidate:create', '创建 AI 推荐候选'),
('scheme:candidate:update', '编辑 AI 推荐候选'),
('scheme:candidate:delete', '删除 AI 推荐候选')
ON CONFLICT (permission_code) DO NOTHING;

-- ADMIN 拥有所有权限
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.role_id, p.permission_id
FROM sys_role r, sys_permission p
WHERE r.role_code = 'ADMIN'
ON CONFLICT DO NOTHING;

-- EDITOR：除用户管理和高级 admin 外的全部权限
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.role_id, p.permission_id
FROM sys_role r, sys_permission p
WHERE r.role_code = 'EDITOR'
  AND p.permission_code NOT IN ('user:read', 'user:create', 'user:update', 'user:delete', 'user:reset-password', 'admin:async-metrics', 'admin:vector-backfill', 'recommendation:score:config:read', 'recommendation:score:config:update', 'pricing:update')
ON CONFLICT DO NOTHING;

-- FACTORY_ADMIN：自己工厂产品 + 工厂资料维护 + 报价相关 + 导入 + 只读
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.role_id, p.permission_id
FROM sys_role r, sys_permission p
WHERE r.role_code = 'FACTORY_ADMIN'
  AND p.permission_code IN ('product:read', 'product:create', 'product:update', 'product:import', 'factory:read', 'factory:update', 'rsku:read', 'rsku:create', 'rsku:update', 'rsku:delete', 'capability:read')
ON CONFLICT DO NOTHING;

-- DESIGNER：方案/报价 + 产品集自建 + 只读
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.role_id, p.permission_id
FROM sys_role r, sys_permission p
WHERE r.role_code = 'DESIGNER'
  AND p.permission_code IN ('product:read', 'factory:read', 'rsku:read', 'quote:read', 'quote:generate', 'quote:export', 'scheme:read', 'scheme:create', 'scheme:update', 'scheme:delete', 'collection:read', 'collection:create', 'collection:update', 'collection:delete', 'capability:read', 'designer:profile:read', 'designer:profile:update', 'scheme:candidate:read', 'scheme:candidate:create', 'scheme:candidate:update', 'scheme:candidate:delete')
ON CONFLICT DO NOTHING;

-- USER：只读
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.role_id, p.permission_id
FROM sys_role r, sys_permission p
WHERE r.role_code = 'USER'
  AND p.permission_code IN ('product:read', 'factory:read', 'rsku:read', 'quote:read', 'scheme:read', 'collection:read', 'capability:read')
ON CONFLICT DO NOTHING;

-- 项目类型字典（V4 并入）
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('project_type', 'whole_house', '全屋', 1),
('project_type', 'space', '单空间', 2),
('project_type', 'custom', '定制', 3)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 项目权限（V4 并入；ADMIN 全量与 EDITOR 排除式映射自动覆盖）
INSERT INTO sys_permission (permission_code, permission_name) VALUES
('project:read', '查看设计项目'),
('project:create', '创建设计项目'),
('project:update', '编辑设计项目'),
('project:delete', '删除设计项目')
ON CONFLICT (permission_code) DO NOTHING;

-- DESIGNER：项目全量权限
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.role_id, p.permission_id
FROM sys_role r, sys_permission p
WHERE r.role_code = 'DESIGNER'
  AND p.permission_code LIKE 'project:%'
ON CONFLICT DO NOTHING;

-- ADMIN / EDITOR：项目全量权限（通用映射先于本权限插入执行，需显式补插）
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.role_id, p.permission_id
FROM sys_role r, sys_permission p
WHERE r.role_code IN ('ADMIN', 'EDITOR')
  AND p.permission_code LIKE 'project:%'
ON CONFLICT DO NOTHING;

-- USER：项目只读
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.role_id, p.permission_id
FROM sys_role r, sys_permission p
WHERE r.role_code = 'USER'
  AND p.permission_code = 'project:read'
ON CONFLICT DO NOTHING;

-- 订单全局折扣率（V5 并入）
INSERT INTO sys_config (config_key, config_value, remark) VALUES
('order.price_rate', '1', '订单全局折扣率')
ON CONFLICT (config_key) DO NOTHING;

-- 全局加价倍率（V38 并入）
INSERT INTO sys_config (config_key, config_value, remark) VALUES
('pricing.markup.global', '2.5', '全局加价倍率：标准售价 = 成本 × 倍率（RSPU 已录入建议销售价 retail_price 时优先）；仅影响新订单/新报价')
ON CONFLICT (config_key) DO NOTHING;

-- 订单状态字典（V5 并入）
INSERT INTO category_dict (dict_type, dict_code, dict_name, sort_order) VALUES
('design_order_status', 'PENDING', '待确认', 1),
('design_order_status', 'CONFIRMED', '已确认', 2),
('design_order_status', 'PRODUCING', '生产中', 3),
('design_order_status', 'COMPLETED', '已完成', 4),
('design_order_status', 'CANCELLED', '已取消', 5)
ON CONFLICT (dict_type, dict_code) DO NOTHING;

-- 订单权限（V5 并入；方案约定 ADMIN + DESIGNER 授予，显式补插）
INSERT INTO sys_permission (permission_code, permission_name) VALUES
('order:read', '查看订单'),
('order:create', '创建订单'),
('order:update', '编辑订单'),
('order:delete', '删除订单')
ON CONFLICT (permission_code) DO NOTHING;

INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.role_id, p.permission_id
FROM sys_role r, sys_permission p
WHERE r.role_code IN ('ADMIN', 'DESIGNER')
  AND p.permission_code LIKE 'order:%'
ON CONFLICT DO NOTHING;

-- 收藏夹权限（V9 并入）：所有登录角色均可管理自己的收藏
INSERT INTO sys_permission (permission_code, permission_name) VALUES
('favorite:read', '查看我的收藏'),
('favorite:write', '管理我的收藏')
ON CONFLICT (permission_code) DO NOTHING;

INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.role_id, p.permission_id
FROM sys_role r, sys_permission p
WHERE p.permission_code IN ('favorite:read', 'favorite:write')
ON CONFLICT DO NOTHING;

-- =================== 开发测试账号（仅在开发/演示环境使用） ===================

-- 测试工厂
INSERT INTO factory_master (factory_code, factory_name, factory_level, region, status) VALUES
('TEST', '测试工厂', 'A', '广东', 'active')
ON CONFLICT (factory_code) DO NOTHING;

-- 开发/演示环境测试账号（密码均为：rsdp-dev-2026!）
-- 生产环境部署后应立即通过管理后台修改或删除这些账号。
-- DefaultAdminInitializer 仅在新库且无用户时生成随机密码。
-- 注意：ON CONFLICT 必须 DO NOTHING —— 重复执行时绝不能覆盖用户已修改的密码（认证回退风险）。
INSERT INTO sys_user (user_id, username, password_hash, nickname, company_name, group_name, status, view_full_catalog) VALUES
('USER-ADMIN-00000001', 'admin', '$2a$10$sxt6z8NitIDSWB7BJQS0VeZIP52b35tsDpL7RDWGMhqB42X85cp/6', '系统管理员', 'RSDP 平台', '平台运营组', 'active', true),
('USER-EDITOR-00000001', 'editor', '$2a$10$sxt6z8NitIDSWB7BJQS0VeZIP52b35tsDpL7RDWGMhqB42X85cp/6', '编辑员', 'RSDP 平台', '内容编辑组', 'active', true),
('USER-DESIGNER-00000001', 'designer', '$2a$10$sxt6z8NitIDSWB7BJQS0VeZIP52b35tsDpL7RDWGMhqB42X85cp/6', '设计师', '示例设计工作室', '方案一组', 'active', false),
('USER-FACTORY-00000001', 'factory', '$2a$10$sxt6z8NitIDSWB7BJQS0VeZIP52b35tsDpL7RDWGMhqB42X85cp/6', '工厂管理员', '测试家具工厂', '销售部', 'active', false),
('USER-USER-00000001', 'user', '$2a$10$sxt6z8NitIDSWB7BJQS0VeZIP52b35tsDpL7RDWGMhqB42X85cp/6', '普通用户', '示例设计工作室', '方案二组', 'active', false)
ON CONFLICT (username) DO NOTHING;

-- 测试用户角色关联
INSERT INTO sys_user_role (user_id, role_id)
SELECT u.user_id, r.role_id
FROM sys_user u, sys_role r
WHERE u.username IN ('admin', 'editor', 'designer', 'factory', 'user')
  AND r.role_code = CASE u.username
    WHEN 'admin' THEN 'ADMIN'
    WHEN 'editor' THEN 'EDITOR'
    WHEN 'designer' THEN 'DESIGNER'
    WHEN 'factory' THEN 'FACTORY_ADMIN'
    WHEN 'user' THEN 'USER'
  END
ON CONFLICT (user_id, role_id) DO NOTHING;

-- 工厂管理员绑定测试工厂
INSERT INTO sys_user_factory (user_id, factory_code)
SELECT u.user_id, 'TEST'
FROM sys_user u
WHERE u.username = 'factory'
ON CONFLICT (user_id, factory_code) DO NOTHING;

-- 企业实体迁移（V13 并入，幂等）：company_name/group_name 文本 → 实体（同名企业合并）
INSERT INTO company (company_id, company_name, owner_id)
SELECT 'COM-' || gen_random_uuid()::text,
       dc.company_name,
       (SELECT u.user_id FROM sys_user u
        WHERE u.company_name = dc.company_name
        ORDER BY u.created_at ASC NULLS LAST, u.user_id ASC
        LIMIT 1)
FROM (SELECT DISTINCT company_name FROM sys_user
      WHERE company_name IS NOT NULL AND btrim(company_name) <> '') dc
WHERE NOT EXISTS (SELECT 1 FROM company c WHERE c.company_name = dc.company_name);

UPDATE sys_user u SET company_id = c.company_id
FROM company c
WHERE u.company_id IS NULL AND u.company_name = c.company_name;

INSERT INTO member_group (group_id, company_id, group_name)
SELECT 'GRP-' || gen_random_uuid()::text, c.company_id, dg.group_name
FROM (SELECT DISTINCT company_name, group_name FROM sys_user
      WHERE company_name IS NOT NULL AND btrim(company_name) <> ''
        AND group_name IS NOT NULL AND btrim(group_name) <> '') dg
JOIN company c ON c.company_name = dg.company_name
WHERE NOT EXISTS (SELECT 1 FROM member_group g
                  WHERE g.company_id = c.company_id AND g.group_name = dg.group_name);

UPDATE sys_user u SET group_id = g.group_id
FROM company c
JOIN member_group g ON g.company_id = c.company_id
WHERE u.group_id IS NULL
  AND u.company_name = c.company_name
  AND u.group_name = g.group_name;


-- ============================================================
-- 自增序列对齐（接入自 database/V3__align_sequences.sql）
-- 背景：以下 8 张表的主键实体已改为 IdType.AUTO，由数据库自增序列生成主键。
--       本段保证重置后序列与当前 MAX(id) 一致，避免后续自增值与已有主键冲突。
--       幂等：可重复执行；空表对齐到 1，非空表对齐到 MAX(id)。
-- ============================================================
SELECT setval('sys_role_role_id_seq',                 COALESCE((SELECT MAX(role_id) FROM sys_role), 1),                 (SELECT MAX(role_id) IS NOT NULL FROM sys_role));
SELECT setval('sys_permission_permission_id_seq',     COALESCE((SELECT MAX(permission_id) FROM sys_permission), 1),     (SELECT MAX(permission_id) IS NOT NULL FROM sys_permission));
SELECT setval('sys_role_permission_id_seq',           COALESCE((SELECT MAX(id) FROM sys_role_permission), 1),           (SELECT MAX(id) IS NOT NULL FROM sys_role_permission));
SELECT setval('sys_user_role_id_seq',                 COALESCE((SELECT MAX(id) FROM sys_user_role), 1),                 (SELECT MAX(id) IS NOT NULL FROM sys_user_role));
SELECT setval('sys_user_factory_id_seq',              COALESCE((SELECT MAX(id) FROM sys_user_factory), 1),              (SELECT MAX(id) IS NOT NULL FROM sys_user_factory));
SELECT setval('rspu_factory_mapping_mapping_id_seq',  COALESCE((SELECT MAX(mapping_id) FROM rspu_factory_mapping), 1),  (SELECT MAX(mapping_id) IS NOT NULL FROM rspu_factory_mapping));
SELECT setval('factory_lead_time_rule_rule_id_seq',   COALESCE((SELECT MAX(rule_id) FROM factory_lead_time_rule), 1),   (SELECT MAX(rule_id) IS NOT NULL FROM factory_lead_time_rule));
SELECT setval('excel_import_row_row_id_seq',          COALESCE((SELECT MAX(row_id) FROM excel_import_row), 1),          (SELECT MAX(row_id) IS NOT NULL FROM excel_import_row));
SELECT setval('supplier_product_ref_ref_id_seq',      COALESCE((SELECT MAX(ref_id) FROM supplier_product_ref), 1),      (SELECT MAX(ref_id) IS NOT NULL FROM supplier_product_ref));
SELECT setval('dict_alias_id_seq',                    COALESCE((SELECT MAX(id) FROM dict_alias), 1),                    (SELECT MAX(id) IS NOT NULL FROM dict_alias));
SELECT setval('dict_unresolved_value_id_seq',         COALESCE((SELECT MAX(id) FROM dict_unresolved_value), 1),         (SELECT MAX(id) IS NOT NULL FROM dict_unresolved_value));

-- ============================================================
-- 收藏夹文件夹/模板标签迁移（V14 并入，幂等；重置后一般为空库，迁移为 no-op）
-- ============================================================
INSERT INTO favorite_folder (folder_id, user_id, folder_name)
SELECT 'FAVD-' || gen_random_uuid()::text, d.user_id, d.group_name
FROM (SELECT DISTINCT user_id, group_name FROM user_favorite
      WHERE group_name IS NOT NULL AND btrim(group_name) <> '') d
WHERE NOT EXISTS (SELECT 1 FROM favorite_folder f
                  WHERE f.user_id = d.user_id AND f.folder_name = d.group_name);

UPDATE user_favorite uf SET folder_id = f.folder_id
FROM favorite_folder f
WHERE uf.folder_id IS NULL
  AND uf.user_id = f.user_id
  AND uf.group_name = f.folder_name;

INSERT INTO template_tag (tag_id, tag_name)
SELECT 'TAG-' || gen_random_uuid()::text, t.tag_name
FROM (
    SELECT DISTINCT jsonb_array_elements_text(s.template_tags::jsonb) AS tag_name
    FROM scheme s
    WHERE s.template_tags IS NOT NULL AND s.template_tags ~ '^\s*\['
) t
WHERE btrim(t.tag_name) <> ''
ON CONFLICT (tag_name) DO NOTHING;

-- ============================================================
-- 官网 CMS（V15 并入）：Banner / 落地案例 / 内容配置 / 自定义字典 / 产品定制
-- ============================================================
CREATE TABLE IF NOT EXISTS platform_banner (
    banner_id   VARCHAR(64) PRIMARY KEY,
    position    VARCHAR(32) NOT NULL DEFAULT 'home_top',
    title       VARCHAR(128),
    image_id    VARCHAR(64) NOT NULL,
    link_type   VARCHAR(16) NOT NULL DEFAULT 'none',
    link_value  VARCHAR(512),
    sort_order  INT NOT NULL DEFAULT 0,
    status      VARCHAR(16) NOT NULL DEFAULT 'active',
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_platform_banner_position ON platform_banner(position, status, sort_order);

CREATE TABLE IF NOT EXISTS platform_case (
    case_id        VARCHAR(64) PRIMARY KEY,
    title          VARCHAR(128) NOT NULL,
    cover_image_id VARCHAR(64),
    content        TEXT,
    sort_order     INT NOT NULL DEFAULT 0,
    status         VARCHAR(16) NOT NULL DEFAULT 'active',
    created_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_platform_case_status ON platform_case(status, sort_order);

CREATE TABLE IF NOT EXISTS platform_content (
    content_id   VARCHAR(64) PRIMARY KEY,
    code         VARCHAR(64) NOT NULL UNIQUE,
    title        VARCHAR(128),
    content_type VARCHAR(16) NOT NULL DEFAULT 'rich_text',
    content      TEXT,
    status       VARCHAR(16) NOT NULL DEFAULT 'active',
    created_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS platform_custom_dict (
    dict_id    VARCHAR(64) PRIMARY KEY,
    dict_name  VARCHAR(64) NOT NULL,
    dict_type  VARCHAR(32) NOT NULL,
    status     VARCHAR(16) NOT NULL DEFAULT 'active',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (dict_type, dict_name)
);

CREATE TABLE IF NOT EXISTS platform_customized (
    customized_id  VARCHAR(64) PRIMARY KEY,
    title          VARCHAR(128) NOT NULL,
    cover_image_id VARCHAR(64),
    description    VARCHAR(512),
    link_value     VARCHAR(512),
    sort_order     INT NOT NULL DEFAULT 0,
    status         VARCHAR(16) NOT NULL DEFAULT 'active',
    created_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_platform_customized_status ON platform_customized(status, sort_order);

-- 官网留资线索表（V34 并入）：用户端 CTA/表单/AI 搭配入口留资，管理端分配跟进
CREATE TABLE IF NOT EXISTS platform_lead (
    lead_id     VARCHAR(64) PRIMARY KEY,
    name        VARCHAR(64)  NOT NULL,
    phone       VARCHAR(32)  NOT NULL,
    source      VARCHAR(32)  NOT NULL,
    intent      TEXT,
    budget      VARCHAR(32),
    status      VARCHAR(16)  NOT NULL DEFAULT 'pending',
    assignee    VARCHAR(64),
    follow_log  JSONB,
    created_at  TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    designer_id VARCHAR(64)
);
COMMENT ON COLUMN platform_lead.designer_id IS '归属设计师（sys_user.user_id，官网设计师分享链接带入，可空；弱关联不加外键）';
CREATE INDEX IF NOT EXISTS idx_platform_lead_status ON platform_lead(status, created_at);
CREATE INDEX IF NOT EXISTS idx_platform_lead_source ON platform_lead(source, created_at);
CREATE INDEX IF NOT EXISTS idx_platform_lead_designer ON platform_lead(designer_id, created_at);

-- 官网内容种子（V15 并入）：服务协议 + 客服咨询（占位文案，运营可在管理端修改）
INSERT INTO platform_content (content_id, code, title, content_type, content) VALUES
('CONT-USER-AGREEMENT', 'platform_user_agreement', '服务协议', 'rich_text',
 '<h3>RSDP 家居全案平台服务协议</h3><p>欢迎使用 RSDP 家居全案平台。请您在使用本平台前仔细阅读本协议。</p><p>1. 本平台提供的产品信息、价格信息仅供参考，实际以双方确认的订单为准。</p><p>2. 您应当妥善保管账号信息，因账号保管不善造成的损失由您自行承担。</p><p>3. 未经许可，不得将平台数据用于任何商业用途。</p><p>（本内容为占位文案，请在管理端「官网内容-内容管理」中替换为正式协议。）</p>'),
('CONT-CONSULTING-SERVICE', 'platform_consulting_service', '客服咨询', 'rich_text',
 '<h3>联系客服</h3><p>如需产品咨询、报价或售后服务，请通过以下方式联系我们：</p><p>工作时间：周一至周五 9:00 - 18:00</p><p>（本内容为占位文案，请在管理端「官网内容-内容管理」中配置真实联系方式。）</p>'),
-- 官网首页区块 4/5 内容（V37 并入）：必逛好物 + 服务卡，JSON 数组，与 website 首页静态兜底一致
('CONT-HOME-TRIO-CARDS', 'home_trio_cards', '首页必逛好物', 'rich_text',
 '[{"title":"大减价","desc":"百余款商品 5 折起 · 即日至 8 月 31 日"},{"title":"当季新品","desc":"秋冬系列全新上市 · 探索新材质"},{"title":"更低价格","desc":"同样的设计 · 更可持续的价格"}]'),
('CONT-HOME-SERVICE-CARDS', 'home_service_cards', '首页服务卡', 'rich_text',
 '[{"title":"送货服务","desc":"珠三角 48 小时达，全国物流可追踪"},{"title":"安装服务","desc":"专业师傅上门，安装完毕清理现场"},{"title":"退换保障","desc":"30 天无理由退换（定制款除外）"},{"title":"免费设计","desc":"AI 户型搭配 + 设计师 1v1 复核"}]')
ON CONFLICT (code) DO NOTHING;


CREATE TABLE IF NOT EXISTS factory_product_entry_receipt (
    factory_code VARCHAR(16) NOT NULL,
    actor_id VARCHAR(64) NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    request_sha256 CHAR(64) NOT NULL,
    result_json JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (factory_code, actor_id, request_id)
);

-- Dedicated role for the Office catalog connection. The deployment switches the account after read verification.
INSERT INTO sys_role (role_code, role_name)
VALUES ('OFFICE_CATALOG_READER', 'Office 目录读取服务')
ON CONFLICT (role_code) DO NOTHING;

INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.role_id, p.permission_id
FROM sys_role r
CROSS JOIN sys_permission p
WHERE r.role_code = 'OFFICE_CATALOG_READER'
  AND p.permission_code = 'product:read'
ON CONFLICT DO NOTHING;

-- BEGIN REVIEWED SIX DIM CATALOG
-- Generated from scripts/six_dim_catalog by generate_six_dim_catalog.js.

UPDATE category_dict d SET aliases = p.aliases FROM (VALUES
('six_dim_A', 'FS-L型/转角组合', '["转角沙发","贵妃位","贵妃榻","L形组合"]', '["L形组合","转角组合座"]'),
('six_dim_A', 'FS-方盒形', '["豆腐块","方块沙发","盒子形"]', '["豆腐块","方块座","盒子形"]'),
('six_dim_A', 'FS-弧形/环抱形', '["圆弧形","月牙形","腰果形","帆船沙发"]', '["圆弧形","月牙形","腰果形"]'),
('six_dim_A', 'FS-低矮阔坐形', '["云朵沙发","低趴沙发","地平线沙发"]', '["低位宽座","低矮宽座"]'),
('six_dim_A', 'FS-分节柱形', '["毛毛虫沙发","褶皱沙发","Togo式"]', '["褶皱分节座","分节软座"]'),
('six_dim_A', 'FS-模块化组合', '["模块沙发","自由组合","积木沙发"]', '["模块座椅","自由组合座"]'),
('six_dim_B', 'FS-可调节/翻折靠背', '["可调靠背","活动头枕","档位靠背","可躺靠背"]', '["可调靠背","档位靠背","可躺靠背"]'),
('six_dim_D', 'FS-中央柱底座', '["五星脚","圆盘底座","转椅底座","喇叭底座","郁金香底座"]', '["转椅中柱","单根中柱","单柱支撑"]'),
('six_dim_B', 'TB-双层台面', '["上下双层","夹层台面"]', '["上下双层","夹层台面","上下叠面"]'),
('six_dim_C', 'TB-围边', '["挡水边","立边","翻边","托盘边"]', '["挡水边","立边","翻边","托盘边","桌面围挡"]'),
('six_dim_F', 'TB-滚轮', '["带轮茶几","移动茶几"]', '["带轮茶几","移动茶几","移动脚轮","轮式移位"]'),
('six_dim_A', 'DT-圆桌', '["圆餐桌","大圆桌"]', '["圆餐桌","大圆桌","圆形"]'),
('six_dim_F', 'DT-带滚轮', '["移动餐桌","带轮岛台"]', '["移动餐桌","带轮岛台","轮式移位"]'),
('six_dim_F', 'FC-隔层', '["层板","可调层板","隔板分隔"]', '["层板","隔板分隔"]'),
('six_dim_B', 'BS-无靠背', '["无背","光凳","吧凳"]', '["无背","光凳","无背座面"]'),
('six_dim_B', 'BS-环抱式靠背', '["环绕靠背","一体壳背","天鹅椅式","蝴蝶背"]', '["环绕靠背","一体壳背","天鹅椅式","蝴蝶背","围背"]'),
('six_dim_D', 'BS-雪橇脚底座', '["弓形脚","滑橇脚","钢筋弓架"]', '["弓形脚","滑橇脚","钢筋弓架","雪橇脚"]'),
('six_dim_B', 'OF-硬壳靠背', '["塑壳背","曲木背","一体壳背"]', '["塑壳背","曲木背"]'),
('six_dim_B', 'OF-玻璃柜门', '["玻璃门书柜","玻门柜"]', '["玻璃门书柜","玻门柜","玻璃门"]'),
('six_dim_C', 'OF-扶手', '["椅扶手","升降扶手","固定扶手"]', '["椅扶手","座椅扶手"]'),
('six_dim_F', 'OF-抽屉', '["吊抽","桌斗","斗抽"]', '["桌斗","斗抽"]'),
('six_dim_F', 'OF-升降机构', '["气压杆","升降柱","手摇升降"]', '["气压杆","升降装置"]'),
('six_dim_F', 'OF-头枕', '["头靠","颈枕","可调节头枕"]', '["头靠","颈枕"]'),
('six_dim_F', 'OF-键盘架', '["键盘托","键盘抽"]', '["键盘托","键盘抽","键盘托板"]'),
('six_dim_F', 'DK-升降', '["电动升降","手摇升降"]', '["高度可调","可调高"]'),
('six_dim_C', 'MT-圆角包边', '["R角围边","圆弧边"]', '["R角围边","圆弧边","圆角拼边"]'),
('six_dim_F', 'MT-可拆洗外套', '["可脱卸外套","可洗床垫套"]', '["可脱卸外套","可洗床垫套","可拆洗"]'),
('six_dim_F', 'MT-可折叠', '["三折","收折垫"]', '["三折","收折垫","折叠"]'),
('six_dim_F', 'MT-双面可用', '["双面睡","两面用"]', '["双面睡","两面用","双面"]'),
('six_dim_F', 'MT-防滑底面', '["防滑布","防移位底"]', '["防滑布","防移位底","防滑"]'),
('six_dim_A', 'MR-跑道形', '["胶囊镜","长圆镜"]', '["胶囊镜","长圆镜","胶囊"]'),
('six_dim_B', 'MR-双层框', '["内外双框","双圈框"]', '["内外双框","双圈框","内外双层框"]'),
('six_dim_B', 'MR-包覆软框', '["软包镜框","皮革包框"]', '["软包镜框","皮革包框","包边软框"]'),
('six_dim_D', 'MR-落地斜靠', '["斜靠镜","靠墙镜"]', '["斜靠镜","靠墙镜","落地软靠"]'),
('six_dim_D', 'MR-嵌墙', '["嵌入式镜","入墙镜"]', '["嵌入式镜","入墙镜","嵌入墙腔"]'),
('six_dim_F', 'MR-前置灯', '["镜前灯","正面灯条"]', '["镜前灯","正面灯条","前照"]'),
('six_dim_D', 'RG-圈割结合', '["混合绒","圈绒割绒"]', '["混合绒","圈绒割绒","毛圈与割绒混合"]'),
('six_dim_F', 'RG-防滑底', '["止滑背胶","防滑背面"]', '["止滑背胶","防滑背面","防滑"]'),
('six_dim_D', 'PD-脚轮移动', '["移动屏风","带轮隔断"]', '["移动屏风","带轮隔断","滚轮底座"]'),
('six_dim_F', 'PD-可折叠', '["折屏","可收折屏风"]', '["折屏","可收折屏风","折叠"]'),
('six_dim_F', 'PD-可移动', '["移动隔断","带轮屏"]', '["移动隔断","带轮屏","移动"]'),
('six_dim_C', 'CW-左右对开', '["双开帘","对开窗帘"]', '["双开帘","对开窗帘","左右开拼"]'),
('six_dim_D', 'CW-窗框内装', '["内嵌安装","窗洞内装"]', '["内嵌安装","窗洞内装","内装"]'),
('six_dim_F', 'CW-电动', '["智能开合","电机驱动"]', '["智能开合","电机驱动","电机"]'),
('material', 'MT', '["不锈钢","黄铜","铁艺","铝合金","金属框架"]', '["黄铜","铁艺","金属框架","金属"]'),
('material', 'ST', '["大理石","岩板","洞石","石材"]', '["大理石","洞石","石材"]')
) p(t,c,previous,aliases) WHERE d.dict_type=p.t AND d.dict_code=p.c AND d.aliases=p.previous AND p.previous<>p.aliases;

WITH plan(dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark, status, previous_name, previous_aliases, previous_hash) AS (VALUES
('six_dim_A', 'FS-圆片座', '圆片座', 'FS', 1000, '["圆座","圆座面","圆形坐面"]', '俯视坐面近圆，纵横跨度相近，外缘连续成弧。不要用底盘形状代替坐面。', 'active', '圆片座', '[]', '183d4195b7f5134589dd25aa48653674'),
('six_dim_A', 'FS-椭圆座', '椭圆座', 'FS', 1001, '["椭圆坐面","椭圆形座面"]', '俯视坐面长短轴分明，周边连续弯曲。斜拍的圆座不能仅凭照片比例判断。', 'active', '椭圆座', '[]', '183d4195b7f5134589dd25aa48653674'),
('six_dim_A', 'FS-马鞍座', '马鞍座', 'FS', 1002, '["鞍形座","马鞍形坐面","鞍座"]', '坐面中脊隆起，两侧向大腿内侧下斜，形成跨坐区。普通坐窝或前缘下弯不算。', 'active', '马鞍座', '["鞍形座"]', '29b117412c2ec25f6447488f7a8132a6'),
('six_dim_A', 'FS-斗式包围座', '斗式包围座', 'FS', 1003, '["桶形座","斗形座","包围式坐壳"]', '靠背两侧向前围住髋部，前方敞开。只有两根独立扶手不算。', 'active', '斗式包围座', '[]', '29b117412c2ec25f6447488f7a8132a6'),
('six_dim_A', 'FS-贴地折背形', '贴地折背形', 'FS', 1004, '["地板折背座","贴地靠背座"]', '座垫近地，背板在后缘明显折起。是否可折叠需看转轴或收起图。', 'active', '贴地折背形', '[]', '183d4195b7f5134589dd25aa48653674'),
('six_dim_A', 'FS-长躺面', '长躺面', 'FS', 1005, '["躺椅长座面","长躺式座面"]', '承托面从背部沿坐深方向延至小腿，可伸腿躺卧。单独脚凳不算。', 'active', '长躺面', '[]', '183d4195b7f5134589dd25aa48653674'),
('six_dim_B', 'FS-一体注塑壳背', '一体注塑壳背', 'FS', 1006, '["注塑一体背","一体注塑靠背"]', '座背为连续模制壳，注塑工艺查规格。', 'active', '一体注塑壳背', '[]', '0bbd9e08656865ad6d7a3739bb07152c'),
('six_dim_B', 'FS-张拉网面', '张拉网面', 'FS', 1007, '["绷网面","张紧网面"]', '网布绷紧在边框内直接承托，无实板衬底。', 'active', '张拉网面', '[]', '0bbd9e08656865ad6d7a3739bb07152c'),
('six_dim_B', 'FS-圆弧半围背', '圆弧半围背', 'FS', 1008, '["半环背"]', '背板沿圆弧从背后伸向两侧，留出前半圈。', 'active', '圆弧半围背', '[]', '0bbd9e08656865ad6d7a3739bb07152c'),
('six_dim_B', 'FS-低围背', '低围背', 'FS', 1009, '["低矮围背"]', '低靠沿座后部转向左右，围到腰胯。', 'active', '低围背', '[]', '0bbd9e08656865ad6d7a3739bb07152c'),
('six_dim_B', 'FS-可调高背', '高度可调高背', 'FS', 1010, '["升降高靠背"]', '背板上缘超过肩部且能上下移动。仅头枕伸缩或靠背可后仰不算。', 'active', '可调高背', '[]', '0bbd9e08656865ad6d7a3739bb07152c'),
('six_dim_B', 'FS-分档躺背', '分档躺背', 'FS', 1011, '["多档躺靠","多段后仰靠背"]', '靠背后倾可在多个角度停住，核对档位。', 'active', '分档躺背', '[]', '0bbd9e08656865ad6d7a3739bb07152c'),
('six_dim_C', 'FS-外伸写字板', '外伸写字板', 'FS', 1012, '["外接写字板"]', '书写板从座侧伸至坐者前方。', 'active', '外伸写字板', '[]', '884e55d36964fc4b5184ca2702461257'),
('six_dim_C', 'FS-可拆托盘', '可拆托盘', 'FS', 1013, '["可卸托盘"]', '托盘可独立从支点卸下，翻起仍相连不算。', 'active', '可拆托盘', '[]', '884e55d36964fc4b5184ca2702461257'),
('six_dim_C', 'FS-翻转扶手', '翻转扶手', 'FS', 1014, '["上翻扶手","可翻扶手"]', '扶手绕支点翻起让出进出通道。', 'active', '翻转扶手', '[]', '884e55d36964fc4b5184ca2702461257'),
('six_dim_C', 'FS-双侧突出翼', '双侧突出翼', 'FS', 1015, '["双翼侧板"]', '靠背两侧各有向前突出的翼片。', 'active', '双侧突出翼', '[]', '884e55d36964fc4b5184ca2702461257'),
('six_dim_C', 'FS-并排连接件', '并排连接件', 'FS', 1016, '["并椅连接件"]', '相邻椅架侧面可相互固定，需见连接件。', 'active', '并排连接件', '[]', '884e55d36964fc4b5184ca2702461257'),
('six_dim_D', 'FS-实心圆盘转座', '整圆盘转座', 'FS', 1017, '["整盘式转座"]', '圆盘完整无辐条，上部有可转动的轴座。内部是否实心需看剖面。', 'active', '实心圆盘转座', '[]', '53fcda2de5b37c79a4ae76976848b7d4'),
('six_dim_D', 'FS-四星脚垫', '四星脚垫', 'FS', 1018, '["四爪固定脚"]', '四根辐脚末端是固定脚垫，未装轮。', 'active', '四星脚垫', '[]', '53fcda2de5b37c79a4ae76976848b7d4'),
('six_dim_D', 'FS-五星滚轮', '五星滚轮', 'FS', 1019, '["五星脚轮底座","五爪带轮脚"]', '五根支腿从中心放射展开，每个末端装轮。脚垫固定或仅四根支腿另选。', 'active', '五星滚轮', '[]', '53fcda2de5b37c79a4ae76976848b7d4'),
('six_dim_D', 'FS-独立吊椅架', '独立吊椅架', 'FS', 1020, '["自立吊架"]', '自带落地吊架，椅体离地悬挂。', 'active', '独立吊椅架', '[]', '53fcda2de5b37c79a4ae76976848b7d4'),
('six_dim_D', 'FS-双点悬挂', '双点悬挂', 'FS', 1021, '["双吊点","两点吊挂"]', '椅体由两个分开的吊点承重。', 'active', '双点悬挂', '[]', '53fcda2de5b37c79a4ae76976848b7d4'),
('six_dim_D', 'FS-贴地滑轨', '贴地滑轨', 'FS', 1022, '["落地滑轨"]', '贴近地面的一对轨道约束前后滑动。', 'active', '贴地滑轨', '[]', '53fcda2de5b37c79a4ae76976848b7d4'),
('six_dim_D', 'FS-折叠交叉架', '折叠交叉架', 'FS', 1023, '["X形折架","交叉折叠架"]', '两组斜杆交叉，交点可转动收合。', 'active', '折叠交叉架', '[]', '53fcda2de5b37c79a4ae76976848b7d4'),
('six_dim_F', 'FS-叠放', '叠放', 'FS', 1024, '["上下堆叠","可堆叠","垂直叠放"]', '一件放在另一件上方，沿高度方向逐件堆起。', 'active', '叠放', '[]', 'c87be50bf3dbde47a2cb1e9e8eda0700'),
('six_dim_F', 'FS-套叠', '套叠', 'FS', 1025, '["嵌套收纳","套入式收纳"]', '前后推入或大小相嵌，部分占地重合，区别向上堆高。', 'active', '套叠', '[]', '3a710dee606b201965b0cead7e3d5d0d'),
('six_dim_F', 'FS-折叠', '折叠', 'FS', 1026, '["可折收","可折叠"]', '主体通过关节收合减小占地，整件可拆不算。', 'active', '折叠', '[]', '3a710dee606b201965b0cead7e3d5d0d'),
('six_dim_F', 'FS-旋转', '旋转', 'FS', 1027, '["可转动","回转"]', '部件相对固定座绕轴转动，需明确轴向及部件。', 'active', '旋转', '[]', 'c87be50bf3dbde47a2cb1e9e8eda0700'),
('six_dim_F', 'FS-前倾', '前倾', 'FS', 1028, '["座面前倾","前倾位"]', '座面可向前下方倾转，固定斜面另判。', 'active', '前倾', '[]', '3a710dee606b201965b0cead7e3d5d0d'),
('six_dim_F', 'FS-分档后仰', '分档后仰', 'FS', 1029, '["多档后仰","分段仰躺"]', '靠背向后倾斜后可在多档锁定。', 'active', '分档后仰', '[]', '3a710dee606b201965b0cead7e3d5d0d'),
('six_dim_F', 'FS-可拆洗套', '可拆洗套', 'FS', 1030, '["可洗椅套","可拆洗外套"]', '外套可取下且允许清洗，核对洗标。', 'active', '可拆洗套', '[]', '3a710dee606b201965b0cead7e3d5d0d'),
('six_dim_F', 'FS-坐垫可拆', '坐垫可拆', 'FS', 1031, '["活动坐垫"]', '坐垫本体可从座架取下，区别仅拆外套。', 'active', '坐垫可拆', '[]', '3a710dee606b201965b0cead7e3d5d0d'),
('six_dim_F', 'FS-抽箱储物', '抽箱储物', 'FS', 1032, '["抽屉式收纳"]', '坐面下方有可抽出的储物箱。', 'active', '抽箱储物', '[]', '3a710dee606b201965b0cead7e3d5d0d'),
('six_dim_F', 'FS-套叠推车收纳', '套叠推车收纳', 'FS', 1033, '["套叠车收纳"]', '成组套入后可由专用推车承托，核对配套型号。', 'active', '套叠推车收纳', '[]', '3a710dee606b201965b0cead7e3d5d0d'),
('six_dim_F', 'FS-前倾位', '前倾位', 'FS', 1034, '[]', '与「前倾」合并。座面可向前下方倾转，固定斜面另判。', 'disabled', '前倾位', '[]', '3a710dee606b201965b0cead7e3d5d0d'),
('six_dim_A', 'SF-U形', 'U形', 'SF', 1035, '["U型","U字形"]', '中段两头同向转出，三边围成一面开口。', 'active', 'U形', '["U 形"]', 'cfbac93ef86c568c9317ca570bc8703d'),
('six_dim_A', 'SF-S形', 'S形', 'SF', 1036, '["S型","蛇形排座"]', '坐席路径连续两次反向弯曲。', 'active', 'S形', '["S 形"]', '94e0c206b2a6bcb9a12be3cb95dc89b6'),
('six_dim_A', 'SF-双向岛', '双向岛', 'SF', 1037, '["双面坐岛","背靠背岛式","双面岛"]', '同一沙发岛两侧座位朝外，共用中部或底架，区别隔桌相向的卡座。', 'active', '双向岛', '[]', '94e0c206b2a6bcb9a12be3cb95dc89b6'),
('six_dim_A', 'SF-开放转角', '开放转角', 'SF', 1038, '["敞开式转角"]', '座列转折后末端无高扶挡，侧向可进入。', 'active', '开放转角', '[]', '94e0c206b2a6bcb9a12be3cb95dc89b6'),
('six_dim_A', 'SF-圆弧扇段', '圆弧扇段', 'SF', 1039, '["弧段模块"]', '内外边为同向弧线，两端沿半径截断。', 'active', '圆弧扇段', '[]', '94e0c206b2a6bcb9a12be3cb95dc89b6'),
('six_dim_A', 'SF-对坐围合', '对坐围合', 'SF', 1040, '["面对面卡座"]', '两列座位相向，中间留交流区。', 'active', '对坐围合', '[]', 'cfbac93ef86c568c9317ca570bc8703d'),
('six_dim_A', 'SF-端头长躺位', '端头长躺位', 'SF', 1041, '["端头贵妃位"]', '座列一端向前延长至可承腿，区别转向坐席。', 'active', '端头长躺位', '[]', '94e0c206b2a6bcb9a12be3cb95dc89b6'),
('six_dim_B', 'SF-一体长靠', '一体长靠', 'SF', 1042, '["整条靠背"]', '单件靠背横跨多个坐席，中间无模块接头。', 'active', '一体长靠', '[]', '509bdc7e920bcde26c56a4916c2df866'),
('six_dim_B', 'SF-靠包可移动', '靠包可移动', 'SF', 1043, '["可移靠垫"]', '靠垫未固定，可在座上改变停放位置。', 'active', '靠包可移动', '[]', '509bdc7e920bcde26c56a4916c2df866'),
('six_dim_B', 'SF-双向靠背', '双向靠背', 'SF', 1044, '["双面靠背"]', '同一背部两侧分别承托相反朝向的坐者。', 'active', '双向靠背', '[]', '4ee1bed9b7918ce7d107fd43a16fd554'),
('six_dim_B', 'SF-高屏围背', '高屏围背', 'SF', 1045, '["高屏风背"]', '屏板自靠背上方升起并向座侧包围。', 'active', '高屏围背', '[]', '4ee1bed9b7918ce7d107fd43a16fd554'),
('six_dim_B', 'SF-无背模块', '无背模块', 'SF', 1046, '["无靠背单元"]', '独立座块没有竖起的背部支承。', 'active', '无背模块', '[]', '509bdc7e920bcde26c56a4916c2df866'),
('six_dim_B', 'SF-头靠翻起', '头靠翻起', 'SF', 1047, '["翻折头靠"]', '上缘头垫绕轴从折伏位向上翻起。', 'active', '头靠翻起', '[]', '509bdc7e920bcde26c56a4916c2df866'),
('six_dim_B', 'SF-靠背两档高度', '靠背两档高度', 'SF', 1048, '["双档靠背"]', '同一背部有两个可固定的高度，非两档倾角。', 'active', '靠背两档高度', '[]', '509bdc7e920bcde26c56a4916c2df866'),
('six_dim_C', 'SF-端几', '端几', 'SF', 1049, '["端头几"]', '小几位于座列尽头，常与端部固定。', 'active', '端几', '[]', 'e0456dfda2913d6b64d80c8919a65ca3'),
('six_dim_C', 'SF-无扶连接端', '无扶连接端', 'SF', 1050, '["无扶拼接端"]', '模块端面无扶手且有继续拼接的界面。', 'active', '无扶连接端', '[]', 'e0456dfda2913d6b64d80c8919a65ca3'),
('six_dim_C', 'SF-内外弧连接边', '内外弧连接边', 'SF', 1051, '[]', '内凹和外凸是不同拼接面，按部件分别选择内弧接边或外弧接边。', 'disabled', '内外弧连接边', '[]', 'e0456dfda2913d6b64d80c8919a65ca3'),
('six_dim_C', 'SF-开放式贵妃端', '开放式贵妃端', 'SF', 1052, '["敞开式贵妃位","开放贵妃端件"]', '末端坐垫向前延至腿部，外侧未设封闭扶挡。', 'active', '开放式贵妃端', '[]', 'e0456dfda2913d6b64d80c8919a65ca3'),
('six_dim_C', 'SF-组合卡扣', '组合卡扣', 'SF', 1053, '["沙发拼接扣"]', '模块之间由可扣合的五金件固定。', 'active', '组合卡扣', '[]', '8d6ada5a8411d26d2c66eb5529cab59f'),
('six_dim_C', 'SF-无扶中间件', '无扶中间件', 'SF', 1054, '["无扶中位"]', '左右均留拼接面，中间座无扶手。', 'active', '无扶中间件', '[]', 'e0456dfda2913d6b64d80c8919a65ca3'),
('six_dim_C', 'SF-斜接楔形角件', '斜接楔形角件', 'SF', 1055, '["楔形转角件"]', '两接边夹角形成楔形，改变相邻模块方向。', 'active', '斜接楔形角件', '[]', 'e0456dfda2913d6b64d80c8919a65ca3'),
('six_dim_C', 'SF-开放贵妃端件', '开放贵妃端件', 'SF', 1056, '[]', '与「开放式贵妃端」合并。末端坐垫向前延至腿部，外侧未设封闭扶挡。', 'disabled', '开放贵妃端件', '[]', 'e0456dfda2913d6b64d80c8919a65ca3'),
('six_dim_C', 'SF-回转端件', '回转端件', 'SF', 1057, '["旋转端座"]', '端部座块能绕竖轴转向，区别固定的转角块。', 'active', '回转端件', '[]', 'e0456dfda2913d6b64d80c8919a65ca3'),
('six_dim_D', 'SF-模块独立底脚', '模块独立底脚', 'SF', 1058, '["单元独立脚"]', '每块有完整支脚，分开后仍能独立支撑。', 'active', '模块独立底脚', '[]', 'dbea7e5c39a6d71215485a84b0827c02'),
('six_dim_D', 'SF-共享框架底座', '共享框架底座', 'SF', 1059, '["共架底座"]', '多个座块置于同一副承重框架上。', 'active', '共享框架底座', '[]', 'dbea7e5c39a6d71215485a84b0827c02'),
('six_dim_D', 'SF-抬升底盘', '架高式底盘', 'SF', 1060, '["架高底盘"]', '固定底架把坐箱整体架离地面，底部有连续净空。活动升降另记。', 'active', '抬升底盘', '[]', '556e2dd88d0e3f44b4f22f74320c7e41'),
('six_dim_D', 'SF-隐藏滑轨', '隐藏滑轨', 'SF', 1061, '["内藏滑道"]', '滑轨藏在底框内侧，展开后才能看见。', 'active', '隐藏滑轨', '[]', '556e2dd88d0e3f44b4f22f74320c7e41'),
('six_dim_D', 'SF-转向底盘', '转向底盘', 'SF', 1062, '["回转底盘"]', '上座可相对底盘改变朝向，核对转轴位置。', 'active', '转向底盘', '[]', '556e2dd88d0e3f44b4f22f74320c7e41'),
('six_dim_F', 'SF-储物箱', '储物箱', 'SF', 1063, '["座下箱"]', '座下有成箱的储物空腔，核对开口方式。', 'active', '储物箱', '[]', '8d4b17caa344c3f2000143cade504acd'),
('six_dim_F', 'SF-抽拉卧面', '抽拉卧面', 'SF', 1064, '["抽拉床面"]', '附加卧面从座底沿轨道拉出。', 'active', '抽拉卧面', '[]', '8d4b17caa344c3f2000143cade504acd'),
('six_dim_F', 'SF-整座翻床', '整座翻床', 'SF', 1065, '["翻转沙发床"]', '座架整体翻转后形成睡面，非仅放平靠背。', 'active', '整座翻床', '[]', '8d4b17caa344c3f2000143cade504acd'),
('six_dim_F', 'SF-伸展脚托', '伸展脚托', 'SF', 1066, '["伸缩腿托"]', '承腿托板从座前向外上方展开。', 'active', '伸展脚托', '[]', '8d4b17caa344c3f2000143cade504acd'),
('six_dim_F', 'SF-头靠调节', '头靠调节', 'SF', 1067, '["头枕调节","头靠可调"]', '头颈垫的高低、前后或角度可改变。', 'active', '头靠调节', '[]', '8d4b17caa344c3f2000143cade504acd'),
('six_dim_F', 'SF-可拆洗套', '可拆洗套', 'SF', 1068, '["可洗沙发套","可拆洗外套","拆洗"]', '外套可取下且允许清洗，核对洗标。', 'active', '可拆洗套', '[]', '8d4b17caa344c3f2000143cade504acd'),
('six_dim_F', 'SF-模块重组', '模块重组', 'SF', 1069, '["自由重组"]', '模块拆开后能重排为另一有效组合。', 'active', '模块重组', '[]', '8529d5c08bcd50b7f9f7c5b06e8d3465'),
('six_dim_F', 'SF-侧电源', '侧电源', 'SF', 1070, '[]', '侧面有可用电源口，接口位置记侧边供电，能力记供电。', 'disabled', '侧电源', '[]', '8d4b17caa344c3f2000143cade504acd'),
('six_dim_F', 'SF-手动调节', '手动调节', 'SF', 1071, '["手动操控"]', '人手直接施力或释放机械机构改变姿态。', 'active', '手动调节', '[]', '8d4b17caa344c3f2000143cade504acd'),
('six_dim_F', 'SF-电动调节', '电动调节', 'SF', 1072, '["电动操控"]', '电机驱动调节部件，只有充电口不算。', 'active', '电动调节', '[]', '8d4b17caa344c3f2000143cade504acd'),
('six_dim_A', 'TB-半圆靠墙', '半圆靠墙', 'TB', 1073, '["半圆贴墙式"]', '一条直径边可贴墙，其余为半圆弧。', 'active', '半圆靠墙', '[]', '66674e2c21de7255ccb5ae3985c3c106'),
('six_dim_A', 'TB-D形', 'D形', 'TB', 1074, '["D型","D字形"]', '主边为直线，对边为弧面，核对两端是否留直段。', 'active', 'D形', '["D 形"]', '66674e2c21de7255ccb5ae3985c3c106'),
('six_dim_A', 'TB-椭圆', '椭圆', 'TB', 1075, '["椭圆形"]', '长短轴不同，周边连续弯曲无平行直段。', 'active', '椭圆', '[]', '66674e2c21de7255ccb5ae3985c3c106'),
('six_dim_A', 'TB-弧边三角', '弧边三角', 'TB', 1076, '["曲边三角"]', '三个角点之间以曲线相连，区别仅做圆角。', 'active', '弧边三角', '[]', '66674e2c21de7255ccb5ae3985c3c106'),
('six_dim_A', 'TB-有机拼组', '有机拼组', 'TB', 1077, '["异形组合几"]', '多个不规则圆润单元依轮廓拼成总形。', 'active', '有机拼组', '[]', '66674e2c21de7255ccb5ae3985c3c106'),
('six_dim_B', 'TB-可取托盘', '可取托盘', 'TB', 1078, '["可卸盘面"]', '有围沿的托盘可整体离开下方支架。', 'active', '可取托盘', '[]', '58f0b0fe2b3c5713a726c50f6574f127'),
('six_dim_B', 'TB-上下叠面', '上下叠面', 'TB', 1079, '[]', '与「双层台面」合并。可见上下两层平行台面。', 'disabled', '上下叠面', '[]', '58f0b0fe2b3c5713a726c50f6574f127'),
('six_dim_B', 'TB-可升起桌面', '可升起桌面', 'TB', 1080, '["升起式台面"]', '台面由机构托起后高于原位，支腿高度可不变。', 'active', '可升起桌面', '[]', '58f0b0fe2b3c5713a726c50f6574f127'),
('six_dim_B', 'TB-可滑移面', '可滑移面', 'TB', 1081, '["滑动面板"]', '板面沿平面滑开，露出下层或扩展区。', 'active', '可滑移面', '[]', '58f0b0fe2b3c5713a726c50f6574f127'),
('six_dim_B', 'TB-半开收纳面', '半开收纳面', 'TB', 1082, '["半开放储物面"]', '部分搁物区外露，其余由固定面板覆盖。打开一半的滑盖不算。', 'active', '半开收纳面', '[]', '58f0b0fe2b3c5713a726c50f6574f127'),
('six_dim_C', 'TB-前伸托臂', '前伸托臂', 'TB', 1083, '["前挑托臂"]', '支臂从侧柱向使用者方向伸出承托台面。', 'active', '前伸托臂', '[]', 'd7cfb32bd4fe55cd66ec26c4493a1651'),
('six_dim_C', 'TB-横向连接扣', '横向连接扣', 'TB', 1084, '[]', '与「拼桌连接扣」合并。相邻台面下方有锁紧拼缝的连接扣。', 'disabled', '横向连接扣', '[]', 'd7cfb32bd4fe55cd66ec26c4493a1651'),
('six_dim_C', 'TB-桌面围挡', '桌面围挡', 'TB', 1085, '[]', '与「围边」合并。边缘向上凸起一圈挡沿（托盘式茶几的围边工艺归此维度）。', 'disabled', '桌面围挡', '[]', 'd7cfb32bd4fe55cd66ec26c4493a1651'),
('six_dim_C', 'TB-并桌拼边', '并桌拼边', 'TB', 1086, '["并台对接边"]', '两张桌的边线可贴合成连续台面。', 'active', '并桌拼边', '[]', 'd7cfb32bd4fe55cd66ec26c4493a1651'),
('six_dim_C', 'TB-靠墙固定边', '靠墙固定边', 'TB', 1087, '["固墙桌边"]', '贴墙的一边设螺孔或连接件，核对是否承重。', 'active', '靠墙固定边', '[]', 'd7cfb32bd4fe55cd66ec26c4493a1651'),
('six_dim_D', 'TB-可插入底座', '可插入底座', 'TB', 1088, '["插入式底脚"]', '低薄底脚可伸入其他家具下方，立柱偏置。', 'active', '可插入底座', '[]', 'ae1d2014016a18f2d0d033b73e073176'),
('six_dim_D', 'TB-外伸十字脚', '外伸十字脚', 'TB', 1089, '["十字底脚"]', '四个支臂由中心向正交方向伸出。', 'active', '外伸十字脚', '[]', 'ae1d2014016a18f2d0d033b73e073176'),
('six_dim_D', 'TB-线框底座', '线框底座', 'TB', 1090, '["线架底座"]', '细杆围合成通透的立体骨架支承桌面。', 'active', '线框底座', '[]', 'ae1d2014016a18f2d0d033b73e073176'),
('six_dim_D', 'TB-储物箱支撑', '储物箱支撑', 'TB', 1091, '["箱体支撑底座"]', '储物箱本身托住主面，区别外挂抽屉。', 'active', '储物箱支撑', '[]', 'ae1d2014016a18f2d0d033b73e073176'),
('six_dim_D', 'TB-嵌套错高脚架', '嵌套错高脚架', 'TB', 1092, '["错层套架"]', '多副支架错高错宽，可相互穿入收起。', 'active', '嵌套错高脚架', '[]', 'ae1d2014016a18f2d0d033b73e073176'),
('six_dim_F', 'TB-分摆/嵌套', '分摆/嵌套', 'TB', 1093, '[]', '能拆开独用与可相互套入是两项能力，分别选分体独用和套叠收纳。', 'disabled', '分摆/嵌套', '[]', '3dd7ccd0f4ca9a228b662853a0c9d578'),
('six_dim_F', 'TB-托盘可取', '托盘可取', 'TB', 1094, '["可端取托盘"]', '托盘可整体端离支架，取下后能单独盛放物品。固定围边不算。', 'active', '托盘可取', '[]', '3dd7ccd0f4ca9a228b662853a0c9d578'),
('six_dim_F', 'TB-升起后储物', '升起后储物', 'TB', 1095, '["掀面收纳"]', '台面抬起后才能取用下方储物腔。', 'active', '升起后储物', '[]', '3dd7ccd0f4ca9a228b662853a0c9d578'),
('six_dim_F', 'TB-推拉台面', '推拉台面', 'TB', 1096, '["滑动桌面"]', '台面可水平推拉，区别沿竖向抬起。', 'active', '推拉台面', '[]', '3dd7ccd0f4ca9a228b662853a0c9d578'),
('six_dim_F', 'TB-桌面旋转', '桌面旋转', 'TB', 1097, '["转动台面"]', '面板绕底架的轴转动，区别整桌转向。', 'active', '桌面旋转', '[]', '3dd7ccd0f4ca9a228b662853a0c9d578'),
('six_dim_F', 'TB-收脚折叠', '收脚折叠', 'TB', 1098, '["收腿折叠"]', '支脚向桌面下折回，收起后厚度降低。', 'active', '收脚折叠', '[]', '3dd7ccd0f4ca9a228b662853a0c9d578'),
('six_dim_F', 'TB-移动脚轮', '移动脚轮', 'TB', 1099, '[]', '与「滚轮」合并。底部可见脚轮/万向轮。', 'disabled', '移动脚轮', '[]', '3dd7ccd0f4ca9a228b662853a0c9d578'),
('six_dim_F', 'TB-交叉架抬升', '交叉架抬升', 'TB', 1100, '["剪叉升降"]', '交叉杆开合改变台面高度，区分剪叉结构与升降功能。', 'active', '交叉架抬升', '[]', '3dd7ccd0f4ca9a228b662853a0c9d578'),
('six_dim_F', 'TB-茶几与餐桌两用', '茶几与餐桌两用', 'TB', 1101, '["茶餐两用"]', '同件可在低茶几和用餐工况间转换，需查两种净高。', 'active', '茶几与餐桌两用', '[]', '3dd7ccd0f4ca9a228b662853a0c9d578'),
('six_dim_F', 'TB-增板扩展', '增板扩展', 'TB', 1102, '["加板延长"]', '加入附加板后桌面使用面积增加。', 'active', '增板扩展', '[]', '3dd7ccd0f4ca9a228b662853a0c9d578'),
('six_dim_A', 'DT-船形', '船形', 'DT', 1103, '["船型台面","船型","船形桌面"]', '两条长边向中部外鼓，两端较窄且有端边，区别直边跑道形。', 'active', '船形', '[]', '65412e8d197842b4b2fe5bf4fc1df955'),
('six_dim_A', 'DT-梯形组合', '梯形组合', 'DT', 1104, '["梯形拼桌"]', '多块梯形单元以斜边相接，核对拼后总外形。', 'active', '梯形组合', '[]', '65412e8d197842b4b2fe5bf4fc1df955'),
('six_dim_A', 'DT-八角', '八角', 'DT', 1105, '["八边形"]', '外沿有八段明确直边，圆角不单独计边。', 'active', '八角', '[]', '65412e8d197842b4b2fe5bf4fc1df955'),
('six_dim_A', 'DT-自由曲线', '自由曲线', 'DT', 1106, '["自由曲面轮廓"]', '边界以不规则连续曲线转折，无固定几何对称要求。', 'active', '自由曲线', '[]', '65412e8d197842b4b2fe5bf4fc1df955'),
('six_dim_A', 'DT-D形靠墙', 'D形靠墙', 'DT', 1107, '["D型靠墙"]', '一侧为可贴墙直边，外侧弧凸，区别仅倒圆角。', 'active', 'D形靠墙', '["D 形靠墙"]', '65412e8d197842b4b2fe5bf4fc1df955'),
('six_dim_A', 'DT-圆转椭圆', '圆转椭圆', 'DT', 1108, '[]', '收合呈圆形，展开向一轴延长。实际展开外形按桌面边缘判定。', 'disabled', '圆转椭圆', '[]', '65412e8d197842b4b2fe5bf4fc1df955'),
('six_dim_A', 'DT-方转矩形', '方转矩形', 'DT', 1109, '[]', '收合为方形，展开沿一轴延长，分状态记录轮廓和尺寸。', 'disabled', '方转矩形', '[]', '65412e8d197842b4b2fe5bf4fc1df955'),
('six_dim_B', 'DT-中插板', '中插板', 'DT', 1110, '["中间加板"]', '主面从中间分开，中央插入补长板。', 'active', '中插板', '[]', '6f83c6718f14fe81f20e27ca77f2dfe4'),
('six_dim_B', 'DT-单侧翻板', '单侧翻板', 'DT', 1111, '["单边折页"]', '仅一边有可绕铰链翻起的台板。', 'active', '单侧翻板', '[]', '6f83c6718f14fe81f20e27ca77f2dfe4'),
('six_dim_B', 'DT-双侧翻板', '双侧翻板', 'DT', 1112, '["双边折页"]', '两侧各有一块能绕边缘翻起的面板。', 'active', '双侧翻板', '[]', '6f83c6718f14fe81f20e27ca77f2dfe4'),
('six_dim_B', 'DT-嵌套拉出', '嵌套拉出', 'DT', 1113, '["内藏抽拉面"]', '副面平时叠在主板下，沿导向拉出补面。', 'active', '嵌套拉出', '[]', '6f83c6718f14fe81f20e27ca77f2dfe4'),
('six_dim_B', 'DT-分片转动台面', '分片转动台面', 'DT', 1114, '["旋展台面"]', '多片桌板绕轴转位后组成新台面。', 'active', '分片转动台面', '[]', '6f83c6718f14fe81f20e27ca77f2dfe4'),
('six_dim_B', 'DT-可拆独立增板', '可拆独立增板', 'DT', 1115, '["独立加长板"]', '扩展板与桌体分离，安装时另取。', 'active', '可拆独立增板', '[]', '6f83c6718f14fe81f20e27ca77f2dfe4'),
('six_dim_B', 'DT-中位隐藏增板', '中位隐藏增板', 'DT', 1116, '["中藏叶板"]', '加长板收在主面中段下方，展开后补中缝。', 'active', '中位隐藏增板', '[]', '6f83c6718f14fe81f20e27ca77f2dfe4'),
('six_dim_B', 'DT-单端拉伸面', '单端拉伸面', 'DT', 1117, '["单头拉伸面"]', '仅一端有可拉出的增面段。', 'active', '单端拉伸面', '[]', '6f83c6718f14fe81f20e27ca77f2dfe4'),
('six_dim_B', 'DT-双端拉伸面', '双端拉伸面', 'DT', 1118, '["双头拉伸面"]', '相对两端都有向外延展的台面段。', 'active', '双端拉伸面', '[]', '6f83c6718f14fe81f20e27ca77f2dfe4'),
('six_dim_C', 'DT-墙面铰接', '墙面铰接', 'DT', 1119, '["靠墙合页"]', '桌板靠墙长边由铰链连接，转轴沿墙设置。', 'active', '墙面铰接', '[]', '8c4085ae1b7ae8109f6ceb98b4078ffe'),
('six_dim_C', 'DT-门腿转开', '门腿转开', 'DT', 1120, '["旋开门腿"]', '支腿绕竖轴侧摆到翻板下方，观察展开路径。', 'active', '门腿转开', '[]', '8c4085ae1b7ae8109f6ceb98b4078ffe'),
('six_dim_C', 'DT-连体凳支架', '连体凳支架', 'DT', 1121, '["桌凳连接架","连体坐凳支架"]', '刚性支架同时连接座凳和桌体，两者不能单独移位。', 'active', '连体凳支架', '[]', '8c4085ae1b7ae8109f6ceb98b4078ffe'),
('six_dim_C', 'DT-增节端', '加长板连接端', 'DT', 1122, '["增板接入端"]', '桌端有接合孔或对位槽供附加桌板接入，普通封边不算。', 'active', '增节端', '[]', '8c4085ae1b7ae8109f6ceb98b4078ffe'),
('six_dim_C', 'DT-桌下藏板', '桌下藏板', 'DT', 1123, '["台下储板位"]', '桌面下有专用空间或卡件存放加长板。', 'active', '桌下藏板', '[]', '8c4085ae1b7ae8109f6ceb98b4078ffe'),
('six_dim_C', 'DT-拼桌连接扣', '拼桌连接扣', 'DT', 1124, '["并桌扣具"]', '相邻台面下方有锁紧拼缝的连接扣。', 'active', '拼桌连接扣', '[]', '033aaca7e990b72bcf4281ab37c054c0'),
('six_dim_D', 'DT-折叠支架', '折叠支架', 'DT', 1125, '["折合支架"]', '支架关节可折起，展开后支承台面。', 'active', '折叠支架', '[]', '62b2251279e7c674fcb9e2cc410b4f8f'),
('six_dim_D', 'DT-门腿', '门腿', 'DT', 1126, '["旋开桌腿"]', '竖框像门扇转出，落地托住下垂桌翼。', 'active', '门腿', '[]', '62b2251279e7c674fcb9e2cc410b4f8f'),
('six_dim_D', 'DT-壁挂三角支架', '壁挂三角支架', 'DT', 1127, '["墙装三角托"]', '墙板和斜撑组成承力三角，外端托住桌面。', 'active', '壁挂三角支架', '[]', '62b2251279e7c674fcb9e2cc410b4f8f'),
('six_dim_D', 'DT-可移底脚', '可移底脚', 'DT', 1128, '["移动式桌脚"]', '扩展桌面时底脚位置可改变，区别整桌带轮。', 'active', '可移底脚', '[]', '62b2251279e7c674fcb9e2cc410b4f8f'),
('six_dim_D', 'DT-外伸底脚', '外伸底脚', 'DT', 1129, '["外挑底脚"]', '脚端超出台面垂直投影，需计入占地。', 'active', '外伸底脚', '[]', '62b2251279e7c674fcb9e2cc410b4f8f'),
('six_dim_D', 'DT-固定连凳底座', '固定连凳底座', 'DT', 1130, '["桌凳共底架"]', '桌柱和凳腿固定在同一套底架上。', 'active', '固定连凳底座', '[]', '84115fdcafaffc523d213495b4deb9d7'),
('six_dim_F', 'DT-单端加长', '单端加长', 'DT', 1131, '["单向延长"]', '只从一端增加有效台面长度。', 'active', '单端加长', '[]', '445ce7e4f4b96482329c71c558393e83'),
('six_dim_F', 'DT-双端加长', '双端加长', 'DT', 1132, '["两端延伸"]', '两端都可增加长度，联动与否另核。', 'active', '双端加长', '[]', '445ce7e4f4b96482329c71c558393e83'),
('six_dim_F', 'DT-导轨伸缩', '导轨伸缩', 'DT', 1133, '[]', '与「伸缩式」合并。桌面可沿导轨拉开加长（可见伸缩缝/导轨）。', 'disabled', '导轨伸缩', '[]', '445ce7e4f4b96482329c71c558393e83'),
('six_dim_F', 'DT-折页展开', '折页展开', 'DT', 1134, '["翻页展开"]', '附板绕铰线翻到与主板同平面。', 'active', '折页展开', '[]', '445ce7e4f4b96482329c71c558393e83'),
('six_dim_F', 'DT-台面升高', '台面升高', 'DT', 1135, '["桌面抬升"]', '用餐面可抬高，区别只增加面积。', 'active', '台面升高', '[]', '445ce7e4f4b96482329c71c558393e83'),
('six_dim_F', 'DT-折起贴墙', '折起贴墙', 'DT', 1136, '["靠墙折收"]', '面板可收至近乎贴墙的竖直位置。', 'active', '折起贴墙', '[]', '445ce7e4f4b96482329c71c558393e83'),
('six_dim_F', 'DT-座位连体', '座位连体', 'DT', 1137, '["桌座一体"]', '座位固定连在桌架上，按整组搬动或布置。', 'active', '座位连体', '[]', '445ce7e4f4b96482329c71c558393e83'),
('six_dim_A', 'BS-梯形座', '梯形座', 'BS', 1138, '["梯形坐面"]', '座面前后宽度不同，两侧直边收拢。', 'active', '梯形座', '[]', '2d2cc1af7146dd5b3b587096526a7ba7'),
('six_dim_A', 'BS-椭圆座', '椭圆座', 'BS', 1139, '["椭圆坐面","椭圆形座面"]', '俯视坐面一轴明显更长，四周连续弯曲。两侧有平直段时另核跑道形。', 'active', '椭圆座', '[]', '2d2cc1af7146dd5b3b587096526a7ba7'),
('six_dim_A', 'BS-斗式一体座', '斗式一体座', 'BS', 1140, '[]', '与「斗式包围座」合并。靠背向两侧连续前伸，围住髋部，前方敞开。仅两根独立扶手不算。', 'disabled', '斗式一体座', '[]', '2d2cc1af7146dd5b3b587096526a7ba7'),
('six_dim_A', 'BS-长凳型', '长凳型', 'BS', 1141, '[]', '与「长条座」合并。一条连续坐板沿左右方向延伸，通常跨越多个站位，区别分立高凳。', 'disabled', '长凳型', '[]', '2d2cc1af7146dd5b3b587096526a7ba7'),
('six_dim_B', 'BS-腰托低背', '腰托低背', 'BS', 1142, '["低腰靠","腰撑矮背"]', '低靠背在腰部形成向前托起的弧面。', 'active', '腰托低背', '[]', 'edde63d28c1ed08b62dbc9073e57154b'),
('six_dim_B', 'BS-围背', '围背', 'BS', 1143, '[]', '与「环抱式靠背」合并。靠背呈弧形向前环抱包覆，与座壳连成有机曲面。', 'disabled', '围背', '[]', 'edde63d28c1ed08b62dbc9073e57154b'),
('six_dim_B', 'BS-可翻背', '可翻背', 'BS', 1144, '["翻转椅背"]', '背板有转轴可翻转，核对收折方向。', 'active', '可翻背', '[]', 'edde63d28c1ed08b62dbc9073e57154b'),
('six_dim_B', 'BS-可拆背', '可拆背', 'BS', 1145, '["可拆靠背"]', '靠背可完整拆离座架，区别翻倒。', 'active', '可拆背', '[]', 'edde63d28c1ed08b62dbc9073e57154b'),
('six_dim_B', 'BS-张拉网背', '张拉网背', 'BS', 1146, '["绷网靠背","张紧网背"]', '网布绷在背框间承力，区别硬板上的网状纹。', 'active', '张拉网背', '[]', 'edde63d28c1ed08b62dbc9073e57154b'),
('six_dim_C', 'BS-脚踏环', '脚踏环', 'BS', 1147, '["踏脚圈","脚踏圈","脚圈"]', '座下横向环绕成圈，脚可从多方向踩踏。', 'active', '脚踏环', '[]', 'dc81f7d87eb1f102335a09f453fd9f47'),
('six_dim_C', 'BS-前横杆踏脚', '前横杆踏脚', 'BS', 1148, '["前脚踏杆"]', '前两支腿之间有供脚踩的横杆。', 'active', '前横杆踏脚', '[]', '99d8f4673a8efc9e041e0b022c6303be'),
('six_dim_C', 'BS-围框踏脚', '围框踏脚', 'BS', 1149, '["框形脚踏"]', '踏脚沿多边连接成框，区别单根前横杆。', 'active', '围框踏脚', '[]', '99d8f4673a8efc9e041e0b022c6303be'),
('six_dim_C', 'BS-扶手前伸', '扶手前伸', 'BS', 1150, '["前伸式扶手"]', '扶手的前端明显向座前方伸出，记录突出量。', 'active', '扶手前伸', '[]', '99d8f4673a8efc9e041e0b022c6303be'),
('six_dim_C', 'BS-折叠锁扣', '折叠锁扣', 'BS', 1151, '["折架锁扣"]', '关节附近有防止折架自行开合的锁扣。', 'active', '折叠锁扣', '[]', '99d8f4673a8efc9e041e0b022c6303be'),
('six_dim_D', 'BS-锁止四脚', '锁止四脚', 'BS', 1152, '["四腿定位支架"]', '四脚展开后由卡销或扣件固定角度，区别脚轮刹车。', 'active', '锁止四脚', '[]', '794c3756565060ff7e9a3fa71ffeeee6'),
('six_dim_D', 'BS-折叠交叉架', '折叠交叉架', 'BS', 1153, '["X形折架","交叉折叠架"]', '两组斜杆交叉，交点可转动收合。', 'active', '折叠交叉架', '[]', '794c3756565060ff7e9a3fa71ffeeee6'),
('six_dim_D', 'BS-带脚圈五星底', '带脚圈五星底', 'BS', 1154, '["五星脚带踏圈"]', '五星底架中柱另装一圈脚踏。', 'active', '带脚圈五星底', '[]', '794c3756565060ff7e9a3fa71ffeeee6'),
('six_dim_D', 'BS-固定地装底盘', '固定地装底盘', 'BS', 1155, '["地固底盘"]', '底盘以螺栓等固定在地面，区别自由放置。', 'active', '固定地装底盘', '[]', '794c3756565060ff7e9a3fa71ffeeee6'),
('six_dim_D', 'BS-旋转盘底', '旋转盘底', 'BS', 1156, '[]', '与「圆盘转座」合并。圆形底盘上有可转向座架，区别普通圆盘支承。', 'disabled', '旋转盘底', '[]', '794c3756565060ff7e9a3fa71ffeeee6'),
('six_dim_F', 'BS-旋转', '旋转', 'BS', 1157, '["可转动","回转"]', '坐面相对底座绕竖轴转动，自动回位另核。', 'active', '旋转', '[]', '8144c2c8fdf13f734ea7676fa11ff0cd'),
('six_dim_F', 'BS-自动回位', '自动回位', 'BS', 1158, '["自动复位"]', '离座后转动部件自动回到预定方向，核对演示。', 'active', '自动回位', '[]', 'a87f3204820fc043cfc8dfcc1dcee5c0'),
('six_dim_F', 'BS-折叠', '折叠', 'BS', 1159, '["可折收","可折叠"]', '主体通过关节收合减小占地，整件可拆不算。', 'active', '折叠', '[]', 'a87f3204820fc043cfc8dfcc1dcee5c0'),
('six_dim_F', 'BS-叠放', '叠放', 'BS', 1160, '["上下堆叠","垂直叠放","可堆叠"]', '一件放在另一件上方，沿高度方向逐件堆起。', 'active', '叠放', '[]', '61b19cdbb5644ecf1b048f59fd3bfe3f'),
('six_dim_F', 'BS-升降', '升降', 'BS', 1161, '["坐高可调","座高调节","调高"]', '座面相对地面可上下调位，仅脚圈改变高度不算。', 'active', '升降', '[]', '61b19cdbb5644ecf1b048f59fd3bfe3f'),
('six_dim_F', 'BS-脚踏高度可调', '脚踏高度可调', 'BS', 1162, '["踏圈调高"]', '脚踏相对座位的竖向距离可改变。', 'active', '脚踏高度可调', '[]', 'e73e176e3880e15c690dd1258563678c'),
('six_dim_F', 'BS-坐垫可拆洗', '坐垫可拆洗', 'BS', 1163, '["可洗坐垫"]', '坐垫或套可拆且可洗，明确水洗范围。', 'active', '坐垫可拆洗', '[]', 'a87f3204820fc043cfc8dfcc1dcee5c0'),
('six_dim_F', 'BS-分档回位', '分档回位', 'BS', 1164, '["分级复位"]', '转动件释放后可回到指定档位，区别只在当前位置锁住。', 'active', '分档回位', '[]', 'a87f3204820fc043cfc8dfcc1dcee5c0'),
('six_dim_F', 'BS-脚圈同步升降，按型号资料确认', '脚圈随座升降', 'BS', 1165, '["脚圈联动升降","随座升降脚环"]', '脚圈随坐面一起升降，两者间距不变。看不同高度的照片或规格表。', 'active', '脚圈同步升降，按型号资料确认', '[]', 'a87f3204820fc043cfc8dfcc1dcee5c0'),
('six_dim_A', 'FC-低长柜', '低长柜', 'FC', 1166, '["长矮柜"]', '柜体高度较低，宽度明显大于高度。', 'active', '低长柜', '[]', 'e8e555911915dee394d8720a88582d4c'),
('six_dim_A', 'FC-对角转角', '对角转角', 'FC', 1167, '["斜角柜"]', '转角正面以斜边跨接相邻两侧，区别 L 形直角。', 'active', '对角转角', '[]', 'e8e555911915dee394d8720a88582d4c'),
('six_dim_A', 'FC-L形', 'L形', 'FC', 1168, '["L型柜组","L形转角"]', '柜体两翼依相邻两面布置，有内直角，区别斜切角柜。', 'active', 'L形', '["L 形转角"]', 'e8e555911915dee394d8720a88582d4c'),
('six_dim_A', 'FC-凹位嵌入', '凹位嵌入', 'FC', 1169, '["凹槽嵌柜"]', '柜身嵌入墙面或柜组凹位，正面接近齐平。', 'active', '凹位嵌入', '[]', 'e8e555911915dee394d8720a88582d4c'),
('six_dim_A', 'FC-上下组合', '上下组合', 'FC', 1170, '["叠柜组合"]', '上柜与下柜垂直叠装，存在真实单元分界。', 'active', '上下组合', '[]', 'e8e555911915dee394d8720a88582d4c'),
('six_dim_A', 'FC-双面柜组', '双面柜组', 'FC', 1171, '["双向取用柜"]', '前后都有可操作的开口或门面，区别背面装饰。', 'active', '双面柜组', '[]', 'e8e555911915dee394d8720a88582d4c'),
('six_dim_A', 'FC-带高低落差组合', '带高低落差组合', 'FC', 1172, '[]', '与「高低组合」合并。相邻模块高度不同，顶部有明显阶差。', 'disabled', '带高低落差组合', '[]', 'e8e555911915dee394d8720a88582d4c'),
('six_dim_B', 'FC-单掩门', '单掩门', 'FC', 1173, '["单扇平开门","单开门"]', '单扇门绕一侧竖铰轴向外开启。', 'active', '单掩门', '[]', '43c4e3e72ceb3cfd7af9a214b4536d0c'),
('six_dim_B', 'FC-双掩门', '双掩门', 'FC', 1174, '["双扇平开门","对开门"]', '两扇门从中间分开，各绕外侧铰轴开启。', 'active', '双掩门', '[]', '43c4e3e72ceb3cfd7af9a214b4536d0c'),
('six_dim_B', 'FC-向上翻', '向上翻', 'FC', 1175, '["上翻门"]', '门板下沿外抬，向上方翻开。', 'active', '向上翻', '[]', '43c4e3e72ceb3cfd7af9a214b4536d0c'),
('six_dim_B', 'FC-向下翻', '向下翻', 'FC', 1176, '["下翻门"]', '门板上沿外落，绕下缘翻开。', 'active', '向下翻', '[]', '43c4e3e72ceb3cfd7af9a214b4536d0c'),
('six_dim_B', 'FC-折叠上翻', '折叠上翻', 'FC', 1177, '["上折门"]', '门面分段折合后向上抬起。', 'active', '折叠上翻', '[]', '43c4e3e72ceb3cfd7af9a214b4536d0c'),
('six_dim_B', 'FC-侧收平移', '侧收平移', 'FC', 1178, '["侧滑收门"]', '门板保持竖立并平移至柜侧隐藏，区别普通前后错轨移门。', 'active', '侧收平移', '[]', '43c4e3e72ceb3cfd7af9a214b4536d0c'),
('six_dim_B', 'FC-卷帘', '卷帘', 'FC', 1179, '["卷帘门","卷门"]', '柔性帘片沿槽卷起或转入柜内，区别刚性移门。', 'active', '卷帘', '[]', '43c4e3e72ceb3cfd7af9a214b4536d0c'),
('six_dim_B', 'FC-内抽', '内抽', 'FC', 1180, '["门内抽屉"]', '抽屉藏在柜门后，开门才能抽出。', 'active', '内抽', '[]', '43c4e3e72ceb3cfd7af9a214b4536d0c'),
('six_dim_B', 'FC-箱格组合', '箱格组合', 'FC', 1181, '["多格箱面"]', '正面划分出多个独立箱格，开闭方式另核。', 'active', '箱格组合', '[]', '43c4e3e72ceb3cfd7af9a214b4536d0c'),
('six_dim_C', 'FC-转角连柜', '转角连柜', 'FC', 1182, '["角部并柜"]', '相邻柜体在转角处通过拼装件连接。', 'active', '转角连柜', '[]', 'aec86fab5198e4dc902c8bd4bb64caf6'),
('six_dim_C', 'FC-墙挂横条', '墙挂横条', 'FC', 1183, '["挂柜条"]', '墙侧固定一根水平挂条，柜背与之扣合。', 'active', '墙挂横条', '[]', 'ec0ffde37703adcc458e0e3d5799c01c'),
('six_dim_C', 'FC-侧收袋', '侧收袋', 'FC', 1184, '["侧藏门袋","内藏门单/双侧收纳袋"]', '柜侧双层板之间留出能容纳整扇门的夹腔，开启后门扇藏入其中。', 'active', '侧收袋', '[]', 'ec0ffde37703adcc458e0e3d5799c01c'),
('six_dim_C', 'FC-封板/踢脚填板', '封板/踢脚填板', 'FC', 1185, '[]', '侧缘补缝和底部收口分开判断，分别选侧封板或踢脚填板。', 'disabled', '封板/踢脚填板', '[]', 'ec0ffde37703adcc458e0e3d5799c01c'),
('six_dim_C', 'FC-铭牌槽', '铭牌槽', 'FC', 1186, '["标签插槽"]', '条槽可插入名称或编号牌。', 'active', '铭牌槽', '[]', 'd510890e68649e2e25b152d83274f41b'),
('six_dim_C', 'FC-模块连接', '模块连接', 'FC', 1187, '["单元拼接"]', '独立单元通过专门接口拼成一体，说明接口位置。', 'active', '模块连接', '[]', 'ec0ffde37703adcc458e0e3d5799c01c'),
('six_dim_C', 'FC-预留走线口', '预留走线口', 'FC', 1188, '["边缘出线口"]', '边角留有供线缆通过的开放缺口，四周封闭的孔选走线孔。', 'active', '预留走线口', '[]', 'ec0ffde37703adcc458e0e3d5799c01c'),
('six_dim_C', 'FC-内藏门单/双侧收纳袋', '内藏门单/双侧收纳袋', 'FC', 1189, '[]', '与「侧收袋」合并。柜侧双层板之间留出能容纳整扇门的夹腔，开启后门扇藏入其中。', 'disabled', '内藏门单/双侧收纳袋', '[]', 'ec0ffde37703adcc458e0e3d5799c01c'),
('six_dim_C', 'FC-折滑滑架', '折滑滑架', 'FC', 1190, '["折门滑架"]', '滑架承接折叠后的门扇并沿轨道移动。', 'active', '折滑滑架', '[]', 'ec0ffde37703adcc458e0e3d5799c01c'),
('six_dim_C', 'FC-转角柜拉篮联动', '转角柜拉篮联动', 'FC', 1191, '["联动转角篮"]', '开门或拉出前篮会带动转角内篮移位。', 'active', '转角柜拉篮联动', '[]', 'ec0ffde37703adcc458e0e3d5799c01c'),
('six_dim_D', 'FC-可调平踢脚架', '可调平踢脚架', 'FC', 1192, '["可调踢脚底架"]', '踢脚架内部可分点调高以找平柜体。', 'active', '可调平踢脚架', '[]', '009091dd9f4d79667dc779c814ca842f'),
('six_dim_D', 'FC-箱式落地', '箱式落地', 'FC', 1193, '["落地箱式底座","落地柜体"]', '箱体底部连续接地并传递载荷，未露出独立支腿。', 'active', '箱式落地', '[]', '5a1452bf6b4acd070f58d2d9c6f0862b'),
('six_dim_D', 'FC-共享底框', '共享底框', 'FC', 1194, '["共用底架"]', '多个柜单元共用一套连续底部框架。', 'active', '共享底框', '[]', 'c1a59cd0883ce46d627c3b1dd498fe1d'),
('six_dim_D', 'FC-墙面挂轨', '墙面挂轨', 'FC', 1195, '["挂墙导轨"]', '承重挂件扣入固定在墙上的横轨。', 'active', '墙面挂轨', '[]', 'c1a59cd0883ce46d627c3b1dd498fe1d'),
('six_dim_D', 'FC-地面定位型', '地面定位底座', 'FC', 1196, '["地面限位底座"]', '柜底借定位销或限位槽对准固定位置，未必锚固在地面上。', 'active', '地面定位型', '[]', '009091dd9f4d79667dc779c814ca842f'),
('six_dim_D', 'FC-重型脚轮', '重型脚轮', 'FC', 1197, '["重载脚轮"]', '脚轮额定载荷适配重载，不能按轮径判。', 'active', '重型脚轮', '[]', '009091dd9f4d79667dc779c814ca842f'),
('six_dim_F', 'FC-软关', '软关', 'FC', 1198, '["缓闭","阻尼闭合","缓冲关门"]', '门或抽屉在闭合末段被阻尼减速。', 'active', '软关', '[]', '70dc00d63b3500744b4d6da3a5cd236a'),
('six_dim_F', 'FC-反弹开启', '反弹开启', 'FC', 1199, '["按压开启","按弹开门"]', '按压门面后弹开，不能由无拉手直接推断。', 'active', '反弹开启', '[]', '70dc00d63b3500744b4d6da3a5cd236a'),
('six_dim_F', 'FC-全拉出', '全拉出', 'FC', 1200, '["全展抽拉"]', '抽屉可拉到后部也露出，核对实际行程。', 'active', '全拉出', '[]', '70dc00d63b3500744b4d6da3a5cd236a'),
('six_dim_F', 'FC-防倾倒', '防倾倒', 'FC', 1201, '["防倾装置"]', '有防倾装置或相应配置证明，明确固定件或互锁方式。', 'active', '防倾倒', '[]', '70dc00d63b3500744b4d6da3a5cd236a'),
('six_dim_F', 'FC-内置照明', '内置照明', 'FC', 1202, '["柜内灯","内嵌柜灯"]', '灯具装于柜内照亮储物空间。', 'active', '内置照明', '[]', '70dc00d63b3500744b4d6da3a5cd236a'),
('six_dim_F', 'FC-抽屉互锁', '抽屉互锁', 'FC', 1203, '["抽屉联锁","单抽互锁"]', '一个抽屉打开时机构限制其他抽屉同时打开。', 'active', '抽屉互锁', '[]', '70dc00d63b3500744b4d6da3a5cd236a'),
('six_dim_F', 'FC-先翻再滑的收门', '先翻再滑的收门', 'FC', 1204, '["翻滑收门"]', '门扇先翻转再沿滑道藏入柜体。', 'active', '先翻再滑的收门', '[]', '70dc00d63b3500744b4d6da3a5cd236a'),
('six_dim_F', 'FC-内置旋篮', '内置旋篮', 'FC', 1205, '["旋转篮"]', '柜内篮体绕轴转动，区别平移拉篮。', 'active', '内置旋篮', '[]', '70dc00d63b3500744b4d6da3a5cd236a'),
('six_dim_F', 'FC-外拉篮', '外拉篮', 'FC', 1206, '["抽拉篮"]', '储物篮沿轨道拉到柜体外侧。', 'active', '外拉篮', '[]', '70dc00d63b3500744b4d6da3a5cd236a'),
('six_dim_F', 'FC-两段全拉', '两段全拉', 'FC', 1207, '["两段式全展"]', '导轨分两段伸出，完全打开时能从上方取用屉内最深处的物品。', 'active', '两段全拉', '[]', '70dc00d63b3500744b4d6da3a5cd236a'),
('six_dim_A', 'BD-横向翻床', '横向翻床', 'BD', 1208, '["侧翻床"]', '转轴沿床的长边，床侧翻向墙面。', 'active', '横向翻床', '[]', '26444107a29f3d03d7e46e86443d4a0f'),
('six_dim_A', 'BD-纵向翻床', '纵向翻床', 'BD', 1209, '["竖翻床"]', '转轴沿床的短边，床尾或床头向上翻收。', 'active', '纵向翻床', '[]', '26444107a29f3d03d7e46e86443d4a0f'),
('six_dim_A', 'BD-并列分体', '并列分体', 'BD', 1210, '["分体并床"]', '两床体左右并列，各有独立边框和支撑。', 'active', '并列分体', '[]', '26444107a29f3d03d7e46e86443d4a0f'),
('six_dim_A', 'BD-上下错位', '上下错位', 'BD', 1211, '["错层床"]', '上下两层在平面有偏移，投影不完全重叠。', 'active', '上下错位', '[]', '26444107a29f3d03d7e46e86443d4a0f'),
('six_dim_A', 'BD-带边台延伸床架', '带边台延伸床架', 'BD', 1212, '["带侧台床框"]', '床侧向外延展成搁台，核对与另放床头柜的接缝。', 'active', '带边台延伸床架', '[]', '26444107a29f3d03d7e46e86443d4a0f'),
('six_dim_B', 'BD-可调床头', '可调床头', 'BD', 1213, '["活动床头"]', '床头承靠部可改变高度或角度，核对调节方向。', 'active', '可调床头', '[]', 'bcd175722bbc44f049927492f8da3a57'),
('six_dim_B', 'BD-靠背分片', '靠背分片', 'BD', 1214, '["分段床靠"]', '头部靠背分成独立片块，区别装饰压线。', 'active', '靠背分片', '[]', 'bcd175722bbc44f049927492f8da3a57'),
('six_dim_B', 'BD-连体床头柜', '连体床头柜', 'BD', 1215, '["一体床头柜"]', '床头侧柜与床架或背板有固定连接。', 'active', '连体床头柜', '[]', 'bcd175722bbc44f049927492f8da3a57'),
('six_dim_B', 'BD-床围全包', '床围全包', 'BD', 1216, '["全周围板"]', '床垫四周均有连续围板包住下缘，区别只在两侧设床帮。', 'active', '床围全包', '[]', 'bcd175722bbc44f049927492f8da3a57'),
('six_dim_B', 'BD-射灯床头', '射灯床头', 'BD', 1217, '["带射灯床头"]', '床头板上集成可定向照明的灯头。', 'active', '射灯床头', '[]', 'bcd175722bbc44f049927492f8da3a57'),
('six_dim_C', 'BD-护栏开口', '护栏开口', 'BD', 1218, '["护栏出入口"]', '护栏中间留出供人上下的通道。', 'active', '护栏开口', '[]', 'cd73f513546b7ee7c159efd9ced73336'),
('six_dim_C', 'BD-床尾抽拉', '床尾抽拉', 'BD', 1219, '["床尾拉出式"]', '活动件沿床长方向从尾端拉出，区分抽屉与子床。', 'active', '床尾抽拉', '[]', 'cd73f513546b7ee7c159efd9ced73336'),
('six_dim_C', 'BD-侧抽', '侧抽', 'BD', 1220, '["侧向抽拉"]', '活动件沿床宽方向向侧面拉出。', 'active', '侧抽', '[]', 'cd73f513546b7ee7c159efd9ced73336'),
('six_dim_C', 'BD-同轴铰接', '同轴铰接', 'BD', 1221, '["共轴铰接"]', '多个铰接点共用同一条旋转轴线。', 'active', '同轴铰接', '[]', 'cd73f513546b7ee7c159efd9ced73336'),
('six_dim_C', 'BD-墙箱连接', '墙箱连接', 'BD', 1222, '["壁柜连接点"]', '床架通过连接件接入墙侧收纳柜箱。', 'active', '墙箱连接', '[]', 'cd73f513546b7ee7c159efd9ced73336'),
('six_dim_C', 'BD-左右围板', '左右围板', 'BD', 1223, '["双侧床帮","左右床帮"]', '床头至床尾两侧各有连续床帮，区别仅在床头向前短伸的翼板。', 'active', '左右围板', '[]', 'cd73f513546b7ee7c159efd9ced73336'),
('six_dim_D', 'BD-板条床基', '板条床基', 'BD', 1224, '["条板床基"]', '间隔板条横跨两侧床框，直接托住床垫。排骨架属于这种结构。', 'active', '板条床基', '[]', '4594c8e5259a382d31448138ab0ea537'),
('six_dim_D', 'BD-网面承托', '网面承托', 'BD', 1225, '["网状床基"]', '张网或网格面跨过床框承托床垫。', 'active', '网面承托', '[]', '4594c8e5259a382d31448138ab0ea537'),
('six_dim_D', 'BD-分区电动底座', '分区电动底座', 'BD', 1226, '["电动分段床基"]', '床基分段有电动推杆，核对独立驱动区。', 'active', '分区电动底座', '[]', '4594c8e5259a382d31448138ab0ea537'),
('six_dim_D', 'BD-柜体铰接支撑', '柜体铰接支撑', 'BD', 1227, '["柜床转轴座"]', '床架通过承力铰座与柜箱相接。', 'active', '柜体铰接支撑', '[]', '4594c8e5259a382d31448138ab0ea537'),
('six_dim_D', 'BD-隐藏滑出脚', '隐藏滑出脚', 'BD', 1228, '["抽出式床脚"]', '支脚收进床架内，使用时滑出承重。', 'active', '隐藏滑出脚', '[]', '4594c8e5259a382d31448138ab0ea537'),
('six_dim_D', 'BD-单体床基', '单体床基', 'BD', 1229, '["整幅床基"]', '一副整体床基跨全床宽，区别左右双基。', 'active', '单体床基', '[]', '4594c8e5259a382d31448138ab0ea537'),
('six_dim_D', 'BD-左右分体独立床基', '左右分体独立床基', 'BD', 1230, '["双床基"]', '左右各有完整支承单元，调节联动另查。', 'active', '左右分体独立床基', '[]', '4594c8e5259a382d31448138ab0ea537'),
('six_dim_D', 'BD-可换腿安装档位', '多档床腿安装位', 'BD', 1231, '["多档腿座"]', '底框预留多组腿座孔位，可改变安装位置，区别伸缩调高。', 'active', '可换腿安装档位', '[]', '4594c8e5259a382d31448138ab0ea537'),
('six_dim_F', 'BD-抽拉睡位', '抽拉睡位', 'BD', 1232, '["抽拉子床"]', '床下可拉出完整睡眠承托面，区别储物抽屉。', 'active', '抽拉睡位', '[]', '98189d55fe5794928c671be8ef89680f'),
('six_dim_F', 'BD-翻墙收纳', '翻墙收纳', 'BD', 1233, '["翻收壁床"]', '床面能翻起收入靠墙箱体，区别上掀取物。', 'active', '翻墙收纳', '[]', '98189d55fe5794928c671be8ef89680f'),
('six_dim_F', 'BD-上掀储物', '上掀储物', 'BD', 1234, '["掀床储物"]', '床板向上掀起露出箱内储物空间，助力方式另核。', 'active', '上掀储物', '[]', '98189d55fe5794928c671be8ef89680f'),
('six_dim_F', 'BD-分区调节', '分区调节', 'BD', 1235, '["分段调节"]', '床面不同区域可分别调整，核对头脚或左右分区。', 'active', '分区调节', '[]', '98189d55fe5794928c671be8ef89680f'),
('six_dim_F', 'BD-可拆护栏', '可拆护栏', 'BD', 1236, '["活动可卸床栏"]', '护栏能无损卸下，区别仅可升降。', 'active', '可拆护栏', '[]', '98189d55fe5794928c671be8ef89680f'),
('six_dim_F', 'BD-床下照明', '床下照明', 'BD', 1237, '["床底照明"]', '灯具装在床沿下方，出光照向床下或地面。', 'active', '床下照明', '[]', '98189d55fe5794928c671be8ef89680f'),
('six_dim_F', 'BD-通风基座', '通风基座', 'BD', 1238, '["透气床基"]', '承托面有贯通孔或间隔通道供空气从下方流通，透气性能需资料。', 'active', '通风基座', '[]', '98189d55fe5794928c671be8ef89680f'),
('six_dim_A', 'MT-圆形', '圆形', 'MT', 1239, '["正圆形","圆型"]', '各方向直径相近，周边曲率均匀，区别椭圆形。', 'active', '圆形', '[]', 'd41c5e81f8bd3fe316b563bd785aa5a7'),
('six_dim_A', 'MT-圆角矩形', '圆角矩形', 'MT', 1240, '["圆角长方形"]', '四条平直边在角部以小段圆弧相接，区别两端半圆的胶囊。', 'active', '圆角矩形', '[]', 'd41c5e81f8bd3fe316b563bd785aa5a7'),
('six_dim_A', 'MT-切角异形', '切角异形', 'MT', 1241, '["削角床垫"]', '外沿有指定角被截去，区别四角常规圆弧。', 'active', '切角异形', '[]', 'd41c5e81f8bd3fe316b563bd785aa5a7'),
('six_dim_A', 'MT-双拼', '双拼', 'MT', 1242, '["并排双垫"]', '两个独立垫体并排成完整睡面，区别单垫分区。', 'active', '双拼', '[]', 'd41c5e81f8bd3fe316b563bd785aa5a7'),
('six_dim_A', 'MT-三折', '三折', 'MT', 1243, '["三段折垫"]', '垫面由两道折线分成三段，能叠成三层。区别四边折角。', 'active', '三折', '[]', 'd41c5e81f8bd3fe316b563bd785aa5a7'),
('six_dim_A', 'MT-上下复合垫', '上下复合垫', 'MT', 1244, '["双层叠垫"]', '两层垫体上下叠合形成承托面，侧边可见水平分层，区别左右拼垫。', 'active', '上下复合垫', '[]', 'd41c5e81f8bd3fe316b563bd785aa5a7'),
('six_dim_B', 'MT-针织光面', '针织光面', 'MT', 1245, '["平面针织面"]', '针织表面平整无明显高低绗纹，织法需标签。', 'active', '针织光面', '[]', 'e62127bc36f0d17dc1be74bd34712696'),
('six_dim_B', 'MT-立体分区面', '立体分区面', 'MT', 1246, '["分区立体纹面"]', '不同承托区表面纹理或厚度有明显立体变化。', 'active', '立体分区面', '[]', 'e62127bc36f0d17dc1be74bd34712696'),
('six_dim_B', 'MT-可拆上层罩', '可拆上层罩', 'MT', 1247, '["可卸顶罩"]', '顶部罩层可与主套分离，核对拉链或扣件。', 'active', '可拆上层罩', '[]', 'e62127bc36f0d17dc1be74bd34712696'),
('six_dim_B', 'MT-绗缝分片', '绗缝分片', 'MT', 1248, '["分块绗缝"]', '线迹穿过填充层把表面分成多个区块。', 'active', '绗缝分片', '[]', 'e62127bc36f0d17dc1be74bd34712696'),
('six_dim_B', 'MT-抓绒冬面', '抓绒冬面', 'MT', 1249, '["冬用绒面"]', '一面覆有短密刷绒，触面蓬松。冬季使用以面料标识为准。', 'active', '抓绒冬面', '[]', 'e62127bc36f0d17dc1be74bd34712696'),
('six_dim_B', 'MT-网眼夏面', '网眼夏面', 'MT', 1250, '["夏用网面"]', '一面采用有规则透孔的网眼布，夏用标识需看资料。', 'active', '网眼夏面', '[]', 'e62127bc36f0d17dc1be74bd34712696'),
('six_dim_C', 'MT-双拼接缝', '双拼接缝', 'MT', 1251, '["并垫接缝"]', '左右两垫相邻处形成实缝，区别绗线。', 'active', '双拼接缝', '[]', 'bddb8da29efbc1d357bf02629eef3568'),
('six_dim_C', 'MT-圆角拼边', '圆角拼边', 'MT', 1252, '[]', '与「圆角包边」合并。床垫四角圆滑过渡，包边沿圆角连续延伸。', 'disabled', '圆角拼边', '[]', 'bddb8da29efbc1d357bf02629eef3568'),
('six_dim_C', 'MT-硬边支撑', '硬边支撑', 'MT', 1253, '["边缘加强"]', '边缘有加硬支承层，需截面或规格证据。', 'active', '硬边支撑', '[]', 'bddb8da29efbc1d357bf02629eef3568'),
('six_dim_C', 'MT-外层独立包边', '外层独立包边', 'MT', 1254, '["独立外包边"]', '外罩和内垫各有独立的收口边。', 'active', '外层独立包边', '[]', 'bddb8da29efbc1d357bf02629eef3568'),
('six_dim_C', 'MT-折点铰拼', '折点铰拼', 'MT', 1255, '["折缝连接"]', '垫段在折线处通过柔性连接或铰接件相连。', 'active', '折点铰拼', '[]', 'bddb8da29efbc1d357bf02629eef3568'),
('six_dim_C', 'MT-全长两片分缝', '全长两片分缝', 'MT', 1256, '["全长分体缝"]', '拼缝沿头端到脚端全长贯通。', 'active', '全长两片分缝', '[]', 'bddb8da29efbc1d357bf02629eef3568'),
('six_dim_C', 'MT-局部上半分缝，按订购规格取实际分缝尺寸', '头部局部分缝', 'MT', 1257, '["半幅开缝","头端分缝"]', '分缝从头端延伸到床垫中途，脚端仍连成整体，记录实际开缝长度。', 'active', '局部上半分缝，按订购规格取实际分缝尺寸', '[]', 'bddb8da29efbc1d357bf02629eef3568'),
('six_dim_D', 'MT-一体围边', '一体围边', 'MT', 1258, '["整圈侧围"]', '侧围沿四周连续，未分上下层。', 'active', '一体围边', '[]', '1bed0986be3d580fd2bddf096c000ac8'),
('six_dim_D', 'MT-双层侧围', '双层侧围', 'MT', 1259, '["双层围带"]', '垫体侧面上下各有一圈独立围布，区别单层围布上印出的色带。', 'active', '双层侧围', '[]', '1bed0986be3d580fd2bddf096c000ac8'),
('six_dim_D', 'MT-分区侧围', '分区侧围', 'MT', 1260, '["分段围带"]', '沿床长不同区段有独立侧围拼片。', 'active', '分区侧围', '[]', '1bed0986be3d580fd2bddf096c000ac8'),
('six_dim_D', 'MT-网眼透气带', '网眼透气带', 'MT', 1261, '["透气网带"]', '侧围嵌有连续网孔带，区别印刷纹路。', 'active', '网眼透气带', '[]', '1bed0986be3d580fd2bddf096c000ac8'),
('six_dim_D', 'MT-围边独立拉链', '围边独立拉链', 'MT', 1262, '["围边拉锁"]', '沿侧围设独立拉链，可单独打开某一层。', 'active', '围边独立拉链', '[]', '1bed0986be3d580fd2bddf096c000ac8'),
('six_dim_F', 'MT-可拆洗', '可拆洗', 'MT', 1263, '[]', '与「可拆洗外套」合并。可见环绕拉链或文字明确说明外套可拆洗。', 'disabled', '可拆洗', '[]', '6d6aa20ea31ac6851066501153be1146'),
('six_dim_F', 'MT-双面', '双面', 'MT', 1264, '[]', '与「双面可用」合并。只在图文明确展示两面不同或标注双面可用时判定。', 'disabled', '双面', '[]', '6d6aa20ea31ac6851066501153be1146'),
('six_dim_F', 'MT-分区独立', '纵向独立调节', 'MT', 1265, '["纵向独立分区"]', '头、腰、腿等区段能独立调整承托，只有表面纹路分段不算。', 'active', '分区独立', '[]', '6d6aa20ea31ac6851066501153be1146'),
('six_dim_F', 'MT-折叠', '折叠', 'MT', 1266, '[]', '与「可折叠」合并。垫体有可折叠分段和明显软性铰接线。', 'disabled', '折叠', '[]', '6d6aa20ea31ac6851066501153be1146'),
('six_dim_F', 'MT-充气', '充气', 'MT', 1267, '["气囊充气"]', '充气阀连通承托气腔，床面靠充气成形。', 'active', '充气', '[]', '6d6aa20ea31ac6851066501153be1146'),
('six_dim_F', 'MT-床基定位', '床基定位', 'MT', 1268, '["固床连接"]', '底面设有与床架连接的扣带或卡位，防止床垫移位，区别仅增加摩擦的防滑底。', 'active', '床基定位', '[]', '6d6aa20ea31ac6851066501153be1146'),
('six_dim_F', 'MT-防滑', '防滑', 'MT', 1269, '[]', '与「防滑底面」合并。底面可见防滑胶点、粗糙纹理或文字标注。', 'disabled', '防滑', '[]', '6d6aa20ea31ac6851066501153be1146'),
('six_dim_F', 'MT-可替换舒适层', '可替换舒适层', 'MT', 1270, '["可换垫层"]', '舒适层可从承托芯上单独卸换。', 'active', '可替换舒适层', '[]', '6d6aa20ea31ac6851066501153be1146'),
('six_dim_F', 'MT-左右独立支撑区域', '左右独立支撑区域', 'MT', 1271, '["双区承托"]', '左右各有独立的承托单元，核对是否实物分体。', 'active', '左右独立支撑区域', '[]', '6d6aa20ea31ac6851066501153be1146'),
('six_dim_F', 'MT-独立半幅与同步床基适配', '独立半幅与同步床基适配', 'MT', 1272, '[]', '分别查证独立半幅工作与同步床架联动兼容性。', 'disabled', '独立半幅与同步床基适配', '[]', '6d6aa20ea31ac6851066501153be1146'),
('six_dim_A', 'DK-半圆靠墙', '半圆靠墙', 'DK', 1273, '["半圆贴墙式"]', '一条直径边可贴墙，其余为半圆弧。', 'active', '半圆靠墙', '[]', '4d5575de816b2814bb051979f88add07'),
('six_dim_A', 'DK-U形', 'U形', 'DK', 1274, '["U型","U字形"]', '中段两头同向转出，三边围成一面开口。', 'active', 'U形', '["U 形"]', '4d5575de816b2814bb051979f88add07'),
('six_dim_A', 'DK-狭长翻板', '狭长翻板', 'DK', 1275, '["窄翻板桌"]', '长度明显大于进深，窄桌板能沿长边翻收。', 'active', '狭长翻板', '[]', '4d5575de816b2814bb051979f88add07'),
('six_dim_A', 'DK-书桌书柜组合', '书桌书柜组合', 'DK', 1276, '["书柜连桌"]', '书桌与有独立储书空间的柜体连为整体。', 'active', '书桌书柜组合', '[]', '4d5575de816b2814bb051979f88add07'),
('six_dim_B', 'DK-倾斜绘图面', '倾斜绘图面', 'DK', 1277, '["斜绘图板"]', '绘图板相对水平面倾斜，核对前沿挡条。', 'active', '倾斜绘图面', '[]', 'e5d4057ab5929b5ded2f5a810a8e72d3'),
('six_dim_B', 'DK-分区可倾面', '分区可倾面', 'DK', 1278, '["局部翻斜面"]', '仅局部工作板可倾转，旁边有固定平面。', 'active', '分区可倾面', '[]', 'e5d4057ab5929b5ded2f5a810a8e72d3'),
('six_dim_B', 'DK-带副屏抬高区', '带副屏抬高区', 'DK', 1279, '["显示器增高区"]', '主桌面上另有抬高的屏幕承放区，屏幕数量另核。', 'active', '带副屏抬高区', '[]', 'e5d4057ab5929b5ded2f5a810a8e72d3'),
('six_dim_B', 'DK-翻出工作面', '翻出工作面', 'DK', 1280, '["翻开式桌板"]', '板面从柜体或墙侧转出，展开形成工作台。', 'active', '翻出工作面', '[]', 'e5d4057ab5929b5ded2f5a810a8e72d3'),
('six_dim_B', 'DK-抽拉键盘工作面', '抽拉键盘工作面', 'DK', 1281, '["抽拉键盘板"]', '键盘工作面可沿滑轨从主桌面下拉出。', 'active', '抽拉键盘工作面', '[]', 'e5d4057ab5929b5ded2f5a810a8e72d3'),
('six_dim_C', 'DK-悬挂轨', '悬挂轨', 'DK', 1282, '["吊挂轨条"]', '附件通过卡钩悬在连续轨条上。', 'active', '悬挂轨', '[]', '06f6a893195707467b8796431c58a570'),
('six_dim_C', 'DK-铰接柜门', '铰接柜门', 'DK', 1283, '["合页柜门"]', '柜门与柜侧由合页连接，转动开合。', 'active', '铰接柜门', '[]', '06f6a893195707467b8796431c58a570'),
('six_dim_C', 'DK-挡书条', '挡书条', 'DK', 1284, '["书挡条"]', '搁板边缘有阻挡书本滑落的条材。', 'active', '挡书条', '[]', '06f6a893195707467b8796431c58a570'),
('six_dim_C', 'DK-双面连接', '双面连接', 'DK', 1285, '["双面接板"]', '中央连接件两侧各接一块工作板，形成相向的操作区。', 'active', '双面连接', '[]', '06f6a893195707467b8796431c58a570'),
('six_dim_C', 'DK-附桌灯平台', '附桌灯平台', 'DK', 1286, '["桌灯托台"]', '桌侧或上架有独立托面承放灯具。', 'active', '附桌灯平台', '[]', '06f6a893195707467b8796431c58a570'),
('six_dim_C', 'DK-可拆下桌上架', '可拆下桌上架', 'DK', 1287, '["可卸上架"]', '上架与桌板用可拆紧固件连接。', 'active', '可拆下桌上架', '[]', '06f6a893195707467b8796431c58a570'),
('six_dim_D', 'DK-梯架靠墙支撑', '梯架靠墙支撑', 'DK', 1288, '["斜靠梯架"]', '倾斜梯架上端靠墙，下端落地支撑。', 'active', '梯架靠墙支撑', '[]', '3cdcf4b45652e91ff103d56553289a4b'),
('six_dim_D', 'DK-墙铰链', '墙铰链', 'DK', 1289, '["墙装合页"]', '桌面通过墙侧合页转动并传力。', 'active', '墙铰链', '[]', '3cdcf4b45652e91ff103d56553289a4b'),
('six_dim_D', 'DK-柜内抽出支撑', '柜内抽出支撑', 'DK', 1290, '["抽拉式支撑架"]', '支承件从柜内沿滑道伸出托住工作板。', 'active', '柜内抽出支撑', '[]', '3cdcf4b45652e91ff103d56553289a4b'),
('six_dim_D', 'DK-双升降柱', '双升降柱', 'DK', 1291, '["双柱升降架"]', '两根可伸缩立柱共同承托桌面。', 'active', '双升降柱', '[]', '3cdcf4b45652e91ff103d56553289a4b'),
('six_dim_D', 'DK-箱体落地', '箱体落地', 'DK', 1292, '["箱体支承"]', '箱状柜体直接接地并支撑桌板。', 'active', '箱体落地', '[]', '3cdcf4b45652e91ff103d56553289a4b'),
('six_dim_D', 'DK-柜内侧收翻板', '侧收翻板支架', 'DK', 1293, '["侧藏翻板架"]', '工作板翻转后滑入柜内侧槽，展开时由侧向滑架托住。', 'active', '柜内侧收翻板', '[]', '3cdcf4b45652e91ff103d56553289a4b'),
('six_dim_D', 'DK-前缘可拆夹支架', '前缘可拆夹支架', 'DK', 1294, '["前沿夹架"]', '可拆夹具夹住桌板前沿支承外接件。', 'active', '前缘可拆夹支架', '[]', '3cdcf4b45652e91ff103d56553289a4b'),
('six_dim_D', 'DK-桌底导轨', '桌底导轨', 'DK', 1295, '["台下滑轨"]', '桌板下方固定轨条，供托板前后运动。', 'active', '桌底导轨', '[]', '3cdcf4b45652e91ff103d56553289a4b'),
('six_dim_F', 'DK-手动或电动升降', '手动或电动升降', 'DK', 1296, '[]', '升降不代表驱动方式。分别按摇柄或电机证据选择手动升降、电动升降。', 'disabled', '手动或电动升降', '[]', '1997e6796aec42a1c5dd62eb140e1d39'),
('six_dim_F', 'DK-翻出', '翻出', 'DK', 1297, '["外翻展开"]', '工作板绕铰链向外翻至可用位置。', 'active', '翻出', '[]', '1997e6796aec42a1c5dd62eb140e1d39'),
('six_dim_F', 'DK-插座', '插座', 'DK', 1298, '["电源插口"]', '有可接插头的电源口，区别仅有走线孔。', 'active', '插座', '[]', '1997e6796aec42a1c5dd62eb140e1d39'),
('six_dim_F', 'DK-桌面开孔', '附件安装开孔', 'DK', 1299, '["桌板安装孔"]', '桌板有贯穿孔供附件嵌装或固定。仅导线通过的小孔选走线孔。', 'active', '桌面开孔', '[]', '1997e6796aec42a1c5dd62eb140e1d39'),
('six_dim_F', 'DK-显示器臂接口', '显示器臂接口', 'DK', 1300, '["屏幕臂安装位"]', '有承接支臂的指定夹位或预制安装孔。', 'active', '显示器臂接口', '[]', '1997e6796aec42a1c5dd62eb140e1d39'),
('six_dim_F', 'DK-隐藏桌面', '隐藏桌面', 'DK', 1301, '["隐形桌板"]', '桌面收起后隐藏在柜门或面板内部。', 'active', '隐藏桌面', '[]', '1997e6796aec42a1c5dd62eb140e1d39'),
('six_dim_F', 'DK-独立托板升降', '独立托板升降', 'DK', 1302, '["托板单独调高"]', '托板高度可独立于主桌面变化。', 'active', '独立托板升降', '[]', '1997e6796aec42a1c5dd62eb140e1d39'),
('six_dim_F', 'DK-屏幕与键盘分别联动或独立调节', '屏幕与键盘分别联动或独立调节', 'DK', 1303, '[]', '屏幕与键盘可单独定位或同步运动，分别记录实装机构。', 'disabled', '屏幕与键盘分别联动或独立调节', '[]', '1997e6796aec42a1c5dd62eb140e1d39'),
('six_dim_A', 'LT-细线框', '细线框', 'LT', 1304, '["线框灯体"]', '细长灯条围合出中空边框。', 'active', '细线框', '[]', '7948939825e4c4a8304423f3958a71d3'),
('six_dim_A', 'LT-矩阵组灯', '矩阵组灯', 'LT', 1305, '["阵列灯组"]', '多个光源单元沿横纵方向重复排列。', 'active', '矩阵组灯', '[]', '7948939825e4c4a8304423f3958a71d3'),
('six_dim_A', 'LT-非对称弧形', '非对称弧形', 'LT', 1306, '["偏弧灯体"]', '灯体沿弧线偏向一侧，两端跨度不同。', 'active', '非对称弧形', '[]', '7948939825e4c4a8304423f3958a71d3'),
('six_dim_A', 'LT-细长墙洗形', '细长洗墙形', 'LT', 1307, '["线形洗墙灯体"]', '灯体呈细长直条，出光口偏向墙面一侧。洗墙范围以配光图为准。', 'active', '细长墙洗形', '[]', '7948939825e4c4a8304423f3958a71d3'),
('six_dim_A', 'LT-层叠环', '层叠环', 'LT', 1308, '["多层环形"]', '多个环体沿高度或深度分层重合。', 'active', '层叠环', '[]', '7948939825e4c4a8304423f3958a71d3'),
('six_dim_A', 'LT-点线组合', '点线组合', 'LT', 1309, '["点线混合"]', '独立点状灯头与线状发光段共同构图。', 'active', '点线组合', '[]', '7948939825e4c4a8304423f3958a71d3'),
('six_dim_A', 'LT-轨道模组轮廓', '轨道分段灯组', 'LT', 1310, '["轨道灯组"]', '多个独立灯单元沿同一轨道分段分布，区别整根连续灯带。', 'active', '轨道模组轮廓', '[]', '7948939825e4c4a8304423f3958a71d3'),
('six_dim_B', 'LT-扩散罩', '扩散罩', 'LT', 1311, '["漫射罩"]', '罩面透光并使点光源铺散，核对实物出光。', 'active', '扩散罩', '[]', 'd25c9507b761bf12378a4f9e66b8369c'),
('six_dim_B', 'LT-透镜', '透镜', 'LT', 1312, '["光学透镜"]', '光源前方有成形光学元件控制光束。', 'active', '透镜', '[]', 'd25c9507b761bf12378a4f9e66b8369c'),
('six_dim_B', 'LT-格栅防眩', '格栅防眩', 'LT', 1313, '["遮光格栅"]', '格栅内凹遮挡侧向直视光源，防眩等级需资料。', 'active', '格栅防眩', '[]', 'd25c9507b761bf12378a4f9e66b8369c'),
('six_dim_B', 'LT-反射间接光', '反射间接光', 'LT', 1314, '["反射出光"]', '光线先照反射面，再进入使用区域。', 'active', '反射间接光', '[]', 'd25c9507b761bf12378a4f9e66b8369c'),
('six_dim_B', 'LT-双向出光', '双向出光', 'LT', 1315, '["双向发光"]', '灯体有朝向两个方向的出光口。', 'active', '双向出光', '[]', 'd25c9507b761bf12378a4f9e66b8369c'),
('six_dim_B', 'LT-可换透光片', '可换透光片', 'LT', 1316, '["可换扩散片"]', '透光板可单独取下换装，区别整灯更换。', 'active', '可换透光片', '[]', 'd25c9507b761bf12378a4f9e66b8369c'),
('six_dim_C', 'LT-偏心吊点', '偏心吊点', 'LT', 1317, '["偏置吊点"]', '悬挂点偏离灯体几何中心。', 'active', '偏心吊点', '[]', '86cdc22351e8b8fbd2cf03615479860b'),
('six_dim_C', 'LT-双吊点', '双吊点', 'LT', 1318, '["双点悬吊"]', '两处分离的吊点共同悬挂灯体。', 'active', '双吊点', '[]', '86cdc22351e8b8fbd2cf03615479860b'),
('six_dim_C', 'LT-摆臂', '摆臂', 'LT', 1319, '["活动灯臂"]', '灯头借刚性臂绕关节摆动。', 'active', '摆臂', '[]', '86cdc22351e8b8fbd2cf03615479860b'),
('six_dim_C', 'LT-轨道转接', '轨道转接', 'LT', 1320, '["轨道接头"]', '转接头将灯体固定到轨道接口。', 'active', '轨道转接', '[]', '86cdc22351e8b8fbd2cf03615479860b'),
('six_dim_C', 'LT-模组拼接', '模组拼接', 'LT', 1321, '["灯段拼接"]', '两个照明单元通过端部接口相接。', 'active', '模组拼接', '[]', '86cdc22351e8b8fbd2cf03615479860b'),
('six_dim_C', 'LT-外置电源仓', '外置电源仓', 'LT', 1322, '["独立驱动盒"]', '驱动电源置于灯体外的独立壳体。', 'active', '外置电源仓', '[]', '86cdc22351e8b8fbd2cf03615479860b'),
('six_dim_C', 'LT-轨道转角', '轨道转角', 'LT', 1323, '["弯角接头"]', '转角件使直线灯轨改变走向。', 'active', '轨道转角', '[]', '86cdc22351e8b8fbd2cf03615479860b'),
('six_dim_C', 'LT-端头接口', '端头接口', 'LT', 1324, '["端部接口"]', '灯段末端有供接线或续接的接口。', 'active', '端头接口', '[]', '86cdc22351e8b8fbd2cf03615479860b'),
('six_dim_C', 'LT-单点转接或低压导轨供电', '单点转接或低压导轨供电', 'LT', 1325, '[]', '转接位置与供电条件分开，单点转接归连接，低压轨道供电归功能。', 'disabled', '单点转接或低压导轨供电', '[]', '86cdc22351e8b8fbd2cf03615479860b'),
('six_dim_D', 'LT-嵌入孔', '嵌入孔', 'LT', 1326, '["开孔嵌装"]', '灯体安装到预先切出的孔内。', 'active', '嵌入孔', '[]', 'b8dd2b6095f40bea37615f24b4e55912'),
('six_dim_D', 'LT-表装底座', '表装底座', 'LT', 1327, '["明装底盘","明装灯座"]', '底盘固定在墙面或顶面外侧，侧视能看到盘身厚度。嵌入孔内仅露饰圈另判。', 'active', '表装底座', '[]', 'b8dd2b6095f40bea37615f24b4e55912'),
('six_dim_D', 'LT-吊顶线盒', '吊顶线盒', 'LT', 1328, '["顶棚接线盒"]', '吊顶内有接线盒供灯具接入，是否承担重量要看安装图。', 'active', '吊顶线盒', '[]', 'b8dd2b6095f40bea37615f24b4e55912'),
('six_dim_D', 'LT-墙面支架', '墙面支架', 'LT', 1329, '["壁装托架"]', '支臂或托板从墙面伸出承托灯体。', 'active', '墙面支架', '[]', 'b8dd2b6095f40bea37615f24b4e55912'),
('six_dim_D', 'LT-桌边夹', '桌边夹', 'LT', 1330, '["桌沿夹","桌板夹"]', '夹具上下夹紧桌板边缘，无需穿透板面。', 'active', '桌边夹', '[]', 'b8dd2b6095f40bea37615f24b4e55912'),
('six_dim_D', 'LT-配重底盘', '配重底盘', 'LT', 1331, '["加重底座"]', '底部用集中自重抵抗偏心，查配重结构。', 'active', '配重底盘', '[]', 'b8dd2b6095f40bea37615f24b4e55912'),
('six_dim_D', 'LT-地面插杆', '地面插杆', 'LT', 1332, '["地插杆","插地灯杆"]', '主体靠下端尖杆插入土层定位，区别压在地面的配重脚盘。', 'active', '地面插杆', '[]', 'b8dd2b6095f40bea37615f24b4e55912'),
('six_dim_D', 'LT-嵌顶轨', '嵌顶轨', 'LT', 1333, '["嵌入式灯轨","暗装灯轨"]', '轨身藏在顶面的预留槽内，下方只露轨口。整根轨身凸出顶面时另判。', 'active', '嵌顶轨', '[]', 'b8dd2b6095f40bea37615f24b4e55912'),
('six_dim_D', 'LT-表装轨', '表装轨', 'LT', 1334, '["明装灯轨"]', '轨条直接装在顶面外，侧壁可见。', 'active', '表装轨', '[]', 'b8dd2b6095f40bea37615f24b4e55912'),
('six_dim_D', 'LT-吊挂轨及单点嵌装底座', '吊挂轨及单点嵌装底座', 'LT', 1335, '[]', '连续悬吊灯轨与独立嵌入座的承力位置不同，分别选择。', 'disabled', '吊挂轨及单点嵌装底座', '[]', 'b8dd2b6095f40bea37615f24b4e55912'),
('six_dim_F', 'LT-调光', '调光', 'LT', 1336, '["亮度调节","可调光"]', '可改变光源亮度或明暗档位，只有开关证据不足，原别名包含恒亮应拆开。', 'active', '调光', '["恒亮/可调光"]', '53729ef14d43d3029df98b9782ca24dd'),
('six_dim_F', 'LT-可转向', '可转向', 'LT', 1337, '["可调照射方向"]', '出光方向可随灯头转动改变。', 'active', '可转向', '[]', '53729ef14d43d3029df98b9782ca24dd'),
('six_dim_F', 'LT-可调焦', '可调焦', 'LT', 1338, '["可变焦"]', '光束角或光斑大小可调，区别整体转向。', 'active', '可调焦', '[]', '53729ef14d43d3029df98b9782ca24dd'),
('six_dim_F', 'LT-可充电', '可充电', 'LT', 1339, '["充电式"]', '内置储能单元可反复充电，核对充电端。', 'active', '可充电', '[]', '53729ef14d43d3029df98b9782ca24dd'),
('six_dim_F', 'LT-应急供电', '应急供电', 'LT', 1340, '["应急电源"]', '主电源失效时支持备用照明，按型号资料确认。', 'active', '应急供电', '[]', '53729ef14d43d3029df98b9782ca24dd'),
('six_dim_F', 'LT-模块更换', '模块更换', 'LT', 1341, '["可替换模组"]', '发光或驱动模组可单独更换，指明可换件。', 'active', '模块更换', '[]', '53729ef14d43d3029df98b9782ca24dd'),
('six_dim_F', 'LT-可调吊长', '可调吊长', 'LT', 1342, '["吊高可调"]', '吊线或吊杆可调整灯体悬垂高度。', 'active', '可调吊长', '[]', '53729ef14d43d3029df98b9782ca24dd'),
('six_dim_A', 'MR-圆角矩形', '圆角矩形', 'MR', 1343, '["圆角长方形"]', '四条平直边在角部以小段圆弧相接，区别两端半圆的胶囊。', 'active', '圆角矩形', '[]', '78709d853e01ff5059c7a32c08c35a30'),
('six_dim_A', 'MR-胶囊', '胶囊', 'MR', 1344, '[]', '与「跑道形」合并。两端半圆与中间直边构成拉长轮廓。', 'disabled', '胶囊', '[]', '78709d853e01ff5059c7a32c08c35a30'),
('six_dim_A', 'MR-窄长拱', '窄长拱', 'MR', 1345, '["窄幅拱顶"]', '两条长直侧边在顶部由拱弧相连，底边平直。', 'active', '窄长拱', '[]', '78709d853e01ff5059c7a32c08c35a30'),
('six_dim_A', 'MR-扇形', '扇形', 'MR', 1346, '["扇面形"]', '两条边向一个角收拢，外缘以圆弧相接。', 'active', '扇形', '[]', '78709d853e01ff5059c7a32c08c35a30'),
('six_dim_A', 'MR-不对称自由形', '不对称自由形', 'MR', 1347, '["非对称异形"]', '镜片两侧轮廓明显不对称，无规则长短轴。装饰框的不对称不代表镜片异形。', 'active', '不对称自由形', '[]', '78709d853e01ff5059c7a32c08c35a30'),
('six_dim_A', 'MR-预排多片组合', '预排多片组合', 'MR', 1348, '["预设拼镜组"]', '多块镜片有固定相对位置，区别自由拼放。', 'active', '预排多片组合', '[]', '78709d853e01ff5059c7a32c08c35a30'),
('six_dim_B', 'MR-包边软框', '包边软框', 'MR', 1349, '[]', '与「包覆软框」合并。边框表面有织物或皮革包覆的软质感。', 'disabled', '包边软框', '[]', '7d66044676ca2ba6398c7b708e2ae93c'),
('six_dim_B', 'MR-双料拼框', '双料拼框', 'MR', 1350, '["双材质框"]', '框条有两种材料拼接，双色涂装不能单独证明。', 'active', '双料拼框', '[]', '7d66044676ca2ba6398c7b708e2ae93c'),
('six_dim_B', 'MR-外露撑框', '外露撑框', 'MR', 1351, '["外露支承框"]', '承重支架外露并参与镜体外轮廓。', 'active', '外露撑框', '[]', '7d66044676ca2ba6398c7b708e2ae93c'),
('six_dim_B', 'MR-隐藏背板框', '隐藏背板框', 'MR', 1352, '["背藏式镜架"]', '支撑框位于镜片后侧，从正面看不到框边。', 'active', '隐藏背板框', '[]', '7d66044676ca2ba6398c7b708e2ae93c'),
('six_dim_B', 'MR-内外双层框', '内外双层框', 'MR', 1353, '[]', '与「双层框」合并。镜面外周可见两道分离或叠层框线。', 'disabled', '内外双层框', '[]', '7d66044676ca2ba6398c7b708e2ae93c'),
('six_dim_C', 'MR-单片平镜', '单片平镜', 'MR', 1354, '["整片平面镜"]', '一整片平面反射面，无拼接线。', 'active', '单片平镜', '[]', '72404cc1721a38a72340bbb033424c98'),
('six_dim_C', 'MR-折角拼镜', '折角拼镜', 'MR', 1355, '["夹角拼镜"]', '相邻镜面以非平角相接，反射方向不同。', 'active', '折角拼镜', '[]', '72404cc1721a38a72340bbb033424c98'),
('six_dim_C', 'MR-组合分缝', '组合分缝', 'MR', 1356, '["镜片拼缝"]', '多块镜片之间有实体拼缝，区别蚀刻分格。', 'active', '组合分缝', '[]', '72404cc1721a38a72340bbb033424c98'),
('six_dim_C', 'MR-双面镜', '双面镜', 'MR', 1357, '["正反双面镜"]', '同一镜体正反面都能成像，倍率另核。', 'active', '双面镜', '[]', '72404cc1721a38a72340bbb033424c98'),
('six_dim_C', 'MR-翻镜门', '翻镜门', 'MR', 1358, '["翻开式镜门"]', '镜面兼门扇且可绕铰轴翻开，确认轴向。', 'active', '翻镜门', '[]', '72404cc1721a38a72340bbb033424c98'),
('six_dim_C', 'MR-铰接边', '铰接边', 'MR', 1359, '["合页边"]', '镜边有转动合页，开门方向另记。', 'active', '铰接边', '[]', '72404cc1721a38a72340bbb033424c98'),
('six_dim_C', 'MR-镜柜左铰或右铰', '镜柜左铰或右铰', 'MR', 1360, '[]', '面向关闭的柜门，以合页所在侧分别选择左铰或右铰。', 'disabled', '镜柜左铰或右铰', '[]', '72404cc1721a38a72340bbb033424c98'),
('six_dim_C', 'MR-拼柜侧饰板，镜柜主档沿用FC', '拼柜侧饰板', 'MR', 1361, '["镜柜侧饰板"]', '镜体与相邻柜体拼接处设外露侧饰板。独立储物镜柜按柜类登记。', 'active', '拼柜侧饰板，镜柜主档沿用FC', '["拼柜侧饰板，镜柜主档沿用 FC"]', '72404cc1721a38a72340bbb033424c98'),
('six_dim_D', 'MR-壁挂单轴', '壁挂单轴', 'MR', 1362, '["单轴壁镜架"]', '固定墙座到镜体只有一条主要转动轴线。', 'active', '壁挂单轴', '[]', '6f3ab1efc40294c825f58cde6963d098'),
('six_dim_D', 'MR-壁挂双折臂', '壁挂双折臂', 'MR', 1363, '["双节折臂壁架"]', '墙座与镜体间有两段可收折臂。', 'active', '壁挂双折臂', '[]', '6f3ab1efc40294c825f58cde6963d098'),
('six_dim_D', 'MR-落地软靠', '落地软靠', 'MR', 1364, '[]', '与「落地斜靠」合并。长镜底部落地，上部直接斜靠墙面。', 'disabled', '落地软靠', '[]', '6f3ab1efc40294c825f58cde6963d098'),
('six_dim_D', 'MR-自立三脚', '自立三脚', 'MR', 1365, '["三脚镜架"]', '三处支脚独立支撑，离墙也能站立。', 'active', '自立三脚', '[]', '6f3ab1efc40294c825f58cde6963d098'),
('six_dim_D', 'MR-穿衣镜A架', '穿衣镜A架', 'MR', 1366, '["人字落地架"]', '前镜架和后撑打开后侧视成 A 字。', 'active', '穿衣镜A架', '["穿衣镜 A 架"]', '6f3ab1efc40294c825f58cde6963d098'),
('six_dim_D', 'MR-台面配重底座', '台面配重底座', 'MR', 1367, '["加重台座"]', '台面上的独立重底座抵消镜面偏心。', 'active', '台面配重底座', '[]', '6f3ab1efc40294c825f58cde6963d098'),
('six_dim_D', 'MR-明装突出', '明装突出', 'MR', 1368, '["墙面明装"]', '镜体或柜箱整体凸出墙饰面。', 'active', '明装突出', '[]', '6f3ab1efc40294c825f58cde6963d098'),
('six_dim_D', 'MR-嵌入墙腔', '嵌入墙腔', 'MR', 1369, '[]', '与「嵌墙」合并。镜面边缘与墙面平齐或嵌入墙体槽内。', 'disabled', '嵌入墙腔', '[]', '6f3ab1efc40294c825f58cde6963d098'),
('six_dim_D', 'MR-与镜柜独立组合', '镜柜分离安装', 'MR', 1370, '["柜镜分装"]', '镜面单独固定于墙或支架上，与相邻柜体可分别拆卸。', 'active', '与镜柜独立组合', '[]', '6f3ab1efc40294c825f58cde6963d098'),
('six_dim_F', 'MR-伸缩', '伸缩', 'MR', 1371, '["前后伸缩"]', '支臂使镜面可前伸和回收，区分单纯转向。', 'active', '伸缩', '[]', 'fe6fb1423f44f683a21029ff6796fbb3'),
('six_dim_F', 'MR-旋转', '旋转', 'MR', 1372, '["转动镜面"]', '镜体相对支架绕转轴转动，双面与倍率另查。', 'active', '旋转', '[]', 'fe6fb1423f44f683a21029ff6796fbb3'),
('six_dim_F', 'MR-防雾', '防雾', 'MR', 1373, '["除雾","防雾功能"]', '有除雾装置或明确防雾规格，灯光不作证据。', 'active', '防雾', '[]', 'fe6fb1423f44f683a21029ff6796fbb3'),
('six_dim_F', 'MR-前照', '前照', 'MR', 1374, '[]', '与「前置灯」合并。镜体正面或边框上有独立灯头或灯条。', 'disabled', '前照', '[]', 'fe6fb1423f44f683a21029ff6796fbb3'),
('six_dim_F', 'MR-触控', '触控', 'MR', 1375, '["触摸控制","触摸开关"]', '触碰感应区可操作功能，图标本身待核。', 'active', '触控', '[]', 'fe6fb1423f44f683a21029ff6796fbb3'),
('six_dim_F', 'MR-放大', '主镜放大', 'MR', 1376, '["放大成像"]', '主镜面有明确大于一倍的成像倍率，区别另附小型放大镜。', 'active', '放大', '[]', 'fe6fb1423f44f683a21029ff6796fbb3'),
('six_dim_F', 'MR-挂物', '挂物', 'MR', 1377, '["附挂功能"]', '镜框或支架带挂钩等悬挂部位。', 'active', '挂物', '[]', 'fe6fb1423f44f683a21029ff6796fbb3'),
('six_dim_F', 'MR-双面使用', '双面使用', 'MR', 1378, '["正反可用"]', '两面均可用于照镜，翻转机构另核。', 'active', '双面使用', '[]', 'fe6fb1423f44f683a21029ff6796fbb3'),
('six_dim_A', 'RG-半圆门垫', '半圆门垫', 'RG', 1379, '["半圆地垫"]', '入门处直边靠门槛，外缘呈半圆弧。', 'active', '半圆门垫', '[]', 'c805eaab5c1f981f2091447f1f73d944'),
('six_dim_A', 'RG-切角', '切角', 'RG', 1380, '["斜切角"]', '毯角沿一段斜直线截去，区别自然曲边。', 'active', '切角', '[]', 'c805eaab5c1f981f2091447f1f73d944'),
('six_dim_A', 'RG-L型通道', 'L型通道', 'RG', 1381, '["转角通道毯"]', '两个狭长铺设区近直角相接，核对内角位置。', 'active', 'L型通道', '["L 型通道"]', 'c805eaab5c1f981f2091447f1f73d944'),
('six_dim_A', 'RG-长条拼块', '长条拼块', 'RG', 1382, '["条形毯块"]', '单块为明显狭长矩形，有重复拼铺边界。', 'active', '长条拼块', '[]', 'c805eaab5c1f981f2091447f1f73d944'),
('six_dim_A', 'RG-圆拼块', '圆拼块', 'RG', 1383, '["圆形毯块"]', '单个拼铺单元为圆片，区别整张圆毯。', 'active', '圆拼块', '[]', 'c805eaab5c1f981f2091447f1f73d944'),
('six_dim_A', 'RG-可沿轮廓裁切', '可沿轮廓裁切', 'RG', 1384, '["随形裁切"]', '覆盖面可按柱角或墙体现场裁成随形外缘，成品外形需看裁切图。', 'active', '可沿轮廓裁切', '[]', 'c805eaab5c1f981f2091447f1f73d944'),
('six_dim_B', 'RG-方向条纹', '方向条纹', 'RG', 1385, '["定向条纹"]', '条纹有一致可辨的延伸方向。', 'active', '方向条纹', '[]', 'acc991c1cfba6eb497d5d419d75fb64d'),
('six_dim_B', 'RG-重复几何', '重复几何', 'RG', 1386, '["几何连续纹"]', '同一几何单元按规律重复铺陈。', 'active', '重复几何', '[]', 'acc991c1cfba6eb497d5d419d75fb64d'),
('six_dim_B', 'RG-中心图案', '中心图案', 'RG', 1387, '["中央纹样"]', '视觉主体集中在毯面中央区域。', 'active', '中心图案', '[]', 'acc991c1cfba6eb497d5d419d75fb64d'),
('six_dim_B', 'RG-边框带', '边框带', 'RG', 1388, '["围边纹"]', '边缘沿周界有区别于中心的连续纹饰带。', 'active', '边框带', '[]', 'acc991c1cfba6eb497d5d419d75fb64d'),
('six_dim_B', 'RG-混色块', '混色块', 'RG', 1389, '["分区混色"]', '多种颜色在局部斑块中交融，区别边界清晰的整块拼色。', 'active', '混色块', '[]', 'acc991c1cfba6eb497d5d419d75fb64d'),
('six_dim_B', 'RG-接缝色带', '接缝色带', 'RG', 1390, '["接缝饰带"]', '色带与实际拼块接缝位置一致。', 'active', '接缝色带', '[]', 'acc991c1cfba6eb497d5d419d75fb64d'),
('six_dim_B', 'RG-同向重复', '同向重复', 'RG', 1391, '["顺向重复纹"]', '相邻拼块图案保持同一朝向并重复。', 'active', '同向重复', '[]', 'acc991c1cfba6eb497d5d419d75fb64d'),
('six_dim_B', 'RG-反向错铺', '反向错铺', 'RG', 1392, '["反向错缝"]', '相邻毯块纹理方向相反且边缝错开，仅颜色明暗变化不算。', 'active', '反向错铺', '[]', 'acc991c1cfba6eb497d5d419d75fb64d'),
('six_dim_B', 'RG-深浅交替', '深浅交替', 'RG', 1393, '["明暗相间"]', '深色和浅色区域按次序轮换出现。', 'active', '深浅交替', '[]', 'acc991c1cfba6eb497d5d419d75fb64d'),
('six_dim_B', 'RG-人字拼接的视觉成形', '人字拼接的视觉成形', 'RG', 1394, '["人字纹"]', '长条相接形成连续人字图案，区别印花和实铺。', 'active', '人字拼接的视觉成形', '[]', 'acc991c1cfba6eb497d5d419d75fb64d'),
('six_dim_C', 'RG-斜切收边', '斜切收边', 'RG', 1395, '["斜坡边"]', '边缘厚度向外渐薄形成斜坡，区别平面削角。', 'active', '斜切收边', '[]', '5aade5774d05b91d2b13c88a90c7b50a'),
('six_dim_C', 'RG-压条边', '压条边', 'RG', 1396, '["压边条收口"]', '边缘由独立条材压住固定。', 'active', '压条边', '[]', '5aade5774d05b91d2b13c88a90c7b50a'),
('six_dim_C', 'RG-隐藏拼接边', '隐藏拼接边', 'RG', 1397, '["暗拼边"]', '拼缝藏入绒面或接合层，表面不显接边。', 'active', '隐藏拼接边', '[]', '5aade5774d05b91d2b13c88a90c7b50a'),
('six_dim_C', 'RG-可裁边', '可裁边', 'RG', 1398, '["可修剪边"]', '边缘允许按尺寸二次裁切，裁后是否需要封边看工艺说明。', 'active', '可裁边', '[]', '5aade5774d05b91d2b13c88a90c7b50a'),
('six_dim_C', 'RG-楼梯包边', '楼梯包边', 'RG', 1399, '["梯级包边"]', '沿台阶前沿从踏面折到立面收边。', 'active', '楼梯包边', '[]', '5aade5774d05b91d2b13c88a90c7b50a'),
('six_dim_D', 'RG-毛圈与割绒混合', '毛圈与割绒混合', 'RG', 1400, '[]', '与「圈割结合」合并。毯面同时可见环圈和割开绒头。', 'disabled', '毛圈与割绒混合', '[]', '5181b5691646ce7e84e42c79e2248d7c'),
('six_dim_D', 'RG-平织双面', '平织双面', 'RG', 1401, '["双面平织"]', '无明显绒头的平织面两侧均可用，织法和功能分记。', 'active', '平织双面', '[]', '5181b5691646ce7e84e42c79e2248d7c'),
('six_dim_D', 'RG-块毯胶背', '块毯胶背', 'RG', 1402, '["胶背方块毯"]', '块毯背面有连续胶质层，胶料种类查规格。', 'active', '块毯胶背', '[]', '5181b5691646ce7e84e42c79e2248d7c'),
('six_dim_D', 'RG-拼块独立背衬', '拼块独立背衬', 'RG', 1403, '["单块背衬"]', '每块均带自身背衬，区别整铺共用衬垫。', 'active', '拼块独立背衬', '[]', '5181b5691646ce7e84e42c79e2248d7c'),
('six_dim_D', 'RG-编织增厚背', '编织增厚背', 'RG', 1404, '["加厚编织底"]', '背层可见编织结构并增加厚度，核对截面。', 'active', '编织增厚背', '[]', '5181b5691646ce7e84e42c79e2248d7c'),
('six_dim_F', 'RG-防滑', '防滑', 'RG', 1405, '[]', '与「防滑底」合并。背面可见胶点、橡胶层或防滑纹理。', 'disabled', '防滑', '[]', '22da5f620327607260396df6c2bb1901'),
('six_dim_F', 'RG-可局部换片', '可局部换片', 'RG', 1406, '["单块替换"]', '损坏单元可单独取出补换，周围毯块保留。', 'active', '可局部换片', '[]', '22da5f620327607260396df6c2bb1901'),
('six_dim_F', 'RG-同向拼铺', '同向拼铺', 'RG', 1407, '["同向铺装","单向通铺"]', '相邻拼块背面箭头朝向一致，区别相邻块交替转向。无方向标识时查铺装图。', 'active', '同向拼铺', '[]', '22da5f620327607260396df6c2bb1901'),
('six_dim_F', 'RG-交错铺装', '交错铺装', 'RG', 1408, '["错缝铺设"]', '相邻行的接缝互相错开，区别对缝直铺，规则半幅错缝可选砖式交错。', 'active', '交错铺装', '[]', '22da5f620327607260396df6c2bb1901'),
('six_dim_F', 'RG-单向通铺', '单向通铺', 'RG', 1409, '[]', '与「同向拼铺」合并。拼块方向标记一致。', 'disabled', '单向通铺', '[]', '22da5f620327607260396df6c2bb1901'),
('six_dim_F', 'RG-砖式交错', '砖式交错', 'RG', 1410, '["砖式错缝"]', '相邻行沿同一轴错缝排列，区别人字转向。', 'active', '砖式交错', '[]', '22da5f620327607260396df6c2bb1901'),
('six_dim_F', 'RG-人字铺装', '人字铺装', 'RG', 1411, '["人字拼铺"]', '长边与另一块短边相接，连续折转成人字。', 'active', '人字铺装', '[]', '22da5f620327607260396df6c2bb1901'),
('six_dim_F', 'RG-非定向', '非定向', 'RG', 1412, '["无方向铺设"]', '厂方允许任意转向拼装，不能只看无图案。', 'active', '非定向', '[]', '22da5f620327607260396df6c2bb1901'),
('six_dim_A', 'PD-L形落地', 'L形落地', 'PD', 1413, '[]', '与「L形」合并。两段分隔线相接成一个直角，使用时有一个内转角。安装方式另记。', 'disabled', 'L形落地', '["L 形落地"]', '7da62b9514ca478172278cb4dff64165'),
('six_dim_A', 'PD-U形围合', 'U形围合', 'PD', 1414, '[]', '与「U形」合并。中段两端向同一侧转出，形成三面围合，一侧开敞。', 'disabled', 'U形围合', '["U 形围合"]', '7da62b9514ca478172278cb4dff64165'),
('six_dim_A', 'PD-起伏形', '顶边起伏形', 'PD', 1415, '["波浪顶屏"]', '隔断顶边随板片高度起落，侧视呈高低变化。平面弯曲另选弧形。', 'active', '起伏形', '[]', '7da62b9514ca478172278cb4dff64165'),
('six_dim_A', 'PD-成对滑动', '成对滑动', 'PD', 1416, '[]', '两片屏体联动移位，主形看展开轮廓，滑动归功能。', 'disabled', '成对滑动', '[]', '7da62b9514ca478172278cb4dff64165'),
('six_dim_A', 'PD-收拢侧仓', '收拢侧仓', 'PD', 1417, '[]', '活动片收入一侧储板仓，按侧仓安装与收纳方式记录。', 'disabled', '收拢侧仓', '[]', '7da62b9514ca478172278cb4dff64165'),
('six_dim_A', 'PD-连续轨道形', '连续轨道形', 'PD', 1418, '[]', '长轨贯通只说明连续性，按轴线改选直轨、折线或曲线。', 'disabled', '连续轨道形', '[]', '7da62b9514ca478172278cb4dff64165'),
('six_dim_B', 'PD-单玻', '单玻', 'PD', 1419, '["单层玻璃屏"]', '一层玻璃构成屏面，层数查边部截面。', 'active', '单玻', '[]', 'eb0c286e9b409f347c347d397d465d1f'),
('six_dim_B', 'PD-双面饰板', '双面饰板', 'PD', 1420, '["双面饰面板","双面装饰面"]', '正背两面各有独立饰面板，区别仅正面装饰、背部露出骨架。', 'active', '双面饰板', '[]', 'eb0c286e9b409f347c347d397d465d1f'),
('six_dim_B', 'PD-PET吸声毡', 'PET吸声毡', 'PD', 1421, '["聚酯吸音毡面"]', '板面以聚酯纤维毡构成，需材料说明确认。吸声表现不能按外观推断。', 'active', 'PET吸声毡', '["PET 吸声毡"]', 'eb0c286e9b409f347c347d397d465d1f'),
('six_dim_B', 'PD-织物包面', '织物包面', 'PD', 1422, '["布面包覆"]', '表面覆织物，软垫及吸声能力另查。', 'active', '织物包面', '[]', 'eb0c286e9b409f347c347d397d465d1f'),
('six_dim_B', 'PD-可写面', '可写面', 'PD', 1423, '["可书写面"]', '表面可直接书写，能否擦除另核。', 'active', '可写面', '[]', 'eb0c286e9b409f347c347d397d465d1f'),
('six_dim_B', 'PD-格栅和镂空复合', '格栅和镂空复合', 'PD', 1424, '["格栅镂空拼面"]', '规则栅条与成片镂空图形共同构成屏面。', 'active', '格栅和镂空复合', '[]', 'eb0c286e9b409f347c347d397d465d1f'),
('six_dim_C', 'PD-磁吸', '磁吸', 'PD', 1425, '["磁力连接"]', '磁力使相邻连接面吸合，查接合位置。', 'active', '磁吸', '[]', '0152dc791739d76c0f82741511350533'),
('six_dim_C', 'PD-T接', 'T接', 'PD', 1426, '["T形连接"]', '一支在另一连续段中部垂直接入，形成三向节点。', 'active', 'T接', '["T 接"]', '0152dc791739d76c0f82741511350533'),
('six_dim_C', 'PD-套轨', '套轨', 'PD', 1427, '["伸缩套轨"]', '内轨可在外轨中滑动套合，区别两条平行安装的独立轨道。', 'active', '套轨', '[]', '31f4df6e756c00584c04e783b98375a4'),
('six_dim_C', 'PD-墙端锁扣', '墙端锁扣', 'PD', 1428, '["墙边锁扣"]', '端片闭合时与墙边扣座锁合。', 'active', '墙端锁扣', '[]', 'a2ee8d15c8298023a94891165f778d6c'),
('six_dim_C', 'PD-片间铰链', '片间铰链', 'PD', 1429, '["屏片合页"]', '相邻片沿竖边用合页相接，可相对转动。', 'active', '片间铰链', '[]', '159b4c783c77191555163a23b3f41647'),
('six_dim_C', 'PD-顶地双导向', '顶地双导向', 'PD', 1430, '["上下双导向"]', '上轨和下轨共同约束板片移动，承重轨另核。', 'active', '顶地双导向', '[]', 'a2ee8d15c8298023a94891165f778d6c'),
('six_dim_C', 'PD-转弯接头', '转弯接头', 'PD', 1431, '["弯轨接头"]', '轨道改变方向处有独立转接件。', 'active', '转弯接头', '[]', 'a2ee8d15c8298023a94891165f778d6c'),
('six_dim_C', 'PD-轨道侧仓', '轨道侧仓', 'PD', 1432, '["轨旁收板仓"]', '主轨分出支路通向侧边储板仓。', 'active', '轨道侧仓', '[]', '31f4df6e756c00584c04e783b98375a4'),
('six_dim_C', 'PD-端片回转', '端片回转', 'PD', 1433, '["末片旋转"]', '最外侧板片可绕端轴转动。', 'active', '端片回转', '[]', '31f4df6e756c00584c04e783b98375a4'),
('six_dim_C', 'PD-中线与偏心折叠连接', '中线与偏心折叠连接', 'PD', 1434, '[]', '按折轴位于板片中线还是偏离中线选中线铰接或偏心铰接。', 'disabled', '中线与偏心折叠连接', '[]', '31f4df6e756c00584c04e783b98375a4'),
('six_dim_D', 'PD-配重盘', '配重盘', 'PD', 1435, '["重盘底脚"]', '加重盘面接地，靠自重稳定屏体。', 'active', '配重盘', '[]', '3bc0ab2281316c3b6eb61c1bf6a8b16e'),
('six_dim_D', 'PD-脚轮并排底脚', '脚轮并排底脚', 'PD', 1436, '["并列轮脚"]', '同一底脚并列安装多个轮，核对排列方向。', 'active', '脚轮并排底脚', '[]', '46d020b1552b986f7351625e3425142d'),
('six_dim_D', 'PD-桌边夹', '桌边夹', 'PD', 1437, '["桌沿夹","桌板夹"]', '夹具上下夹紧桌板边缘，无需穿透板面。', 'active', '桌边夹', '[]', '46d020b1552b986f7351625e3425142d'),
('six_dim_D', 'PD-壁面轨道', '壁面轨道', 'PD', 1438, '["墙装轨道"]', '轨道由墙面托住，区别顶轨和地轨。', 'active', '壁面轨道', '[]', '46d020b1552b986f7351625e3425142d'),
('six_dim_D', 'PD-顶轨侧收', '顶轨侧收', 'PD', 1439, '["侧收吊轨"]', '上部导轨承托屏片并延伸至侧面停放区，地面另有导向时分别记录。', 'active', '顶轨侧收', '[]', '46d020b1552b986f7351625e3425142d'),
('six_dim_D', 'PD-内嵌收纳区', '内嵌收纳区', 'PD', 1440, '["嵌入式收屏位"]', '墙体或柜体预留与屏片厚度对应的凹位，收起后屏片嵌入其中。', 'active', '内嵌收纳区', '[]', '46d020b1552b986f7351625e3425142d'),
('six_dim_F', 'PD-移动', '移动', 'PD', 1441, '[]', '与「可移动」合并。可见脚轮、手柄或其他专用移动结构。', 'disabled', '移动', '[]', '2004e3f7d3c64a12ca3c4ab784865bb5'),
('six_dim_F', 'PD-折叠', '折叠', 'PD', 1442, '[]', '与「可折叠」合并。多片面板可沿铰接点折叠收拢。', 'disabled', '折叠', '[]', 'c8cf3232353634677e50f5db0e7240d2'),
('six_dim_F', 'PD-滑移', '滑移', 'PD', 1443, '["平移滑动"]', '屏片沿轨道平移，区别铰链折转。', 'active', '滑移', '[]', '91cad5fe15f8c3868e285eaa7aca14a2'),
('six_dim_F', 'PD-侧堆叠', '侧堆叠', 'PD', 1444, '["侧边叠放","侧向堆叠"]', '屏片移至边侧后平行成叠，核对停放位置与各片朝向。铰链相连折起另记折叠。', 'active', '侧堆叠', '[]', '91cad5fe15f8c3868e285eaa7aca14a2'),
('six_dim_F', 'PD-白板', '白板', 'PD', 1445, '[]', '白板表面可供书写，板材结构和书写能力应分开。', 'disabled', '白板', '[]', 'db73eddfe39169f47ded5f2a5ef17bda'),
('six_dim_F', 'PD-收纳', '附带储物', 'PD', 1446, '["隔断储物"]', '隔断附有实际储物格或层板，屏片本身折合不算储物。', 'active', '收纳', '[]', 'db73eddfe39169f47ded5f2a5ef17bda'),
('six_dim_F', 'PD-居中收拢', '居中收拢', 'PD', 1447, '["中间收叠"]', '活动片由两端向中间集中停放。', 'active', '居中收拢', '[]', 'db73eddfe39169f47ded5f2a5ef17bda'),
('six_dim_F', 'PD-侧向收拢', '侧向收拢', 'PD', 1448, '["侧收"]', '活动板沿轨道移到侧端停放，区别在轨道中间聚拢。', 'active', '侧向收拢', '[]', 'db73eddfe39169f47ded5f2a5ef17bda'),
('six_dim_F', 'PD-叠放点转换', '叠放点转换', 'PD', 1449, '["多点停放"]', '同一组板可切换停靠位置，需轨道平面图。', 'active', '叠放点转换', '[]', 'db73eddfe39169f47ded5f2a5ef17bda'),
('six_dim_A', 'CW-单跨直线', '单跨直线', 'CW', 1450, '["一字窗轨"]', '单段轨道沿一面直窗连续铺设，不绕角。', 'active', '单跨直线', '[]', 'a660fc562dee2d2166ae1c3033ac7de8'),
('six_dim_A', 'CW-L形', 'L形', 'CW', 1451, '["直角转弯窗轨","L形窗轨"]', '从室内俯视，窗轨沿相邻两面墙转一次直角。', 'active', 'L形', '["L 形转角"]', 'a660fc562dee2d2166ae1c3033ac7de8'),
('six_dim_A', 'CW-U形飘窗', 'U形飘窗', 'CW', 1452, '["U型窗轨"]', '主窗两端各有一道回折侧窗，形成三面覆盖。', 'active', 'U形飘窗', '["U 形飘窗"]', 'a660fc562dee2d2166ae1c3033ac7de8'),
('six_dim_A', 'CW-弧形', '弧形', 'CW', 1453, '["弧线形","圆弧型"]', '窗洞或已安装轨道平滑转弯，区别直轨上垂挂的波浪褶。', 'active', '弧形', '[]', 'a660fc562dee2d2166ae1c3033ac7de8'),
('six_dim_A', 'CW-斜顶/异形窗', '斜顶/异形窗', 'CW', 1454, '[]', '上缘单向倾斜用斜顶窗，拱形等不规则覆盖另选异形窗。', 'disabled', '斜顶/异形窗', '[]', 'a660fc562dee2d2166ae1c3033ac7de8'),
('six_dim_A', 'CW-重叠面板组', '重叠面板组', 'CW', 1455, '["叠片帘组"]', '多片平幅帘片相邻边沿前后相叠，非波浪褶。', 'active', '重叠面板组', '[]', 'a660fc562dee2d2166ae1c3033ac7de8'),
('six_dim_B', 'CW-明装卷筒', '明装卷筒', 'CW', 1456, '["外露卷筒"]', '卷轴及卷起的帘布在外可见。', 'active', '明装卷筒', '[]', '18292455b7e1b59bd43f6b30e2a0628c'),
('six_dim_B', 'CW-内装卷筒', '卷筒内藏', 'CW', 1457, '["暗藏卷轴"]', '卷轴包在顶盒内，外面只能看到出帘缝，区别整套卷帘装在窗框内。', 'active', '内装卷筒', '[]', '18292455b7e1b59bd43f6b30e2a0628c'),
('six_dim_B', 'CW-带侧槽盒', '带侧槽盒', 'CW', 1458, '["连侧轨帘盒"]', '顶部罩盒两端连续接入侧边导槽，布边沿槽上下运行。', 'active', '带侧槽盒', '[]', '18292455b7e1b59bd43f6b30e2a0628c'),
('six_dim_B', 'CW-顶藏盒', '顶藏盒', 'CW', 1459, '["暗藏顶盒"]', '上部盒体藏在顶面预留空间内。', 'active', '顶藏盒', '[]', '18292455b7e1b59bd43f6b30e2a0628c'),
('six_dim_B', 'CW-单层帘头', '单层帘头', 'CW', 1460, '["单层帘首"]', '顶部只有一层帘布或装饰头，层数需说明对象。', 'active', '单层帘头', '[]', '18292455b7e1b59bd43f6b30e2a0628c'),
('six_dim_B', 'CW-双轨帘头', '双轨帘头', 'CW', 1461, '["双轨挂帘头"]', '两幅帘头沿前后两条轨道分别悬挂。单轨上的双层面料不算。', 'active', '双轨帘头', '[]', '18292455b7e1b59bd43f6b30e2a0628c'),
('six_dim_C', 'CW-单扇左收', '单扇左收', 'CW', 1462, '["左侧收帘"]', '单幅帘全开时停在室内面向窗的左边。', 'active', '单扇左收', '[]', '40c1969c66817371d279f0519fac275b'),
('six_dim_C', 'CW-单扇右收', '单扇右收', 'CW', 1463, '["右侧收帘"]', '单幅帘全开时停在室内面向窗的右边。', 'active', '单扇右收', '[]', '40c1969c66817371d279f0519fac275b'),
('six_dim_C', 'CW-双向对收', '双向对收', 'CW', 1464, '[]', '分开确认两幅从中间对开还是向中央聚拢，方向不明时保留待核。', 'disabled', '双向对收', '[]', '40c1969c66817371d279f0519fac275b'),
('six_dim_C', 'CW-中部重叠', '中部重叠', 'CW', 1465, '["中缝搭接"]', '闭合时左右帘片在中线前后搭接。', 'active', '中部重叠', '[]', '40c1969c66817371d279f0519fac275b'),
('six_dim_C', 'CW-分幅串轨', '分幅串轨', 'CW', 1466, '["串联帘幅"]', '多片帘幅由依次牵引的滑车串接，拉动首片可逐片带动。', 'active', '分幅串轨', '[]', '40c1969c66817371d279f0519fac275b'),
('six_dim_C', 'CW-左右开拼', '左右开拼', 'CW', 1467, '[]', '与「左右对开」合并。两幅帘身从中央分开并向左右收拢。', 'disabled', '左右开拼', '[]', '40c1969c66817371d279f0519fac275b'),
('six_dim_C', 'CW-多层布纱', '三层及以上布纱', 'CW', 1468, '["三层及以上帘组"]', '同一窗位前后悬挂至少三层布帘与纱帘。仅一布一纱选双层布纱，左右分幅不计层数。', 'active', '多层布纱', '[]', '40c1969c66817371d279f0519fac275b'),
('six_dim_C', 'CW-单边布堆', '单边布堆', 'CW', 1469, '["单侧堆帘"]', '所有帘片开启后叠放于同侧，左右另记。', 'active', '单边布堆', '[]', '40c1969c66817371d279f0519fac275b'),
('six_dim_C', 'CW-双边分堆', '双边分堆', 'CW', 1470, '["两侧堆帘"]', '开启后两端各形成一叠帘布。', 'active', '双边分堆', '[]', '40c1969c66817371d279f0519fac275b'),
('six_dim_C', 'CW-双轨两层独立收拢', '双轨两层独立收拢', 'CW', 1471, '["双轨独立开合"]', '两层各有轨道，能只收其中一层。', 'active', '双轨两层独立收拢', '[]', '40c1969c66817371d279f0519fac275b'),
('six_dim_C', 'CW-弧轨转角接头', '弧轨转角接头', 'CW', 1472, '["弯轨连接件"]', '两段帘轨在转角通过弧段平顺连通。', 'active', '弧轨转角接头', '[]', '40c1969c66817371d279f0519fac275b'),
('six_dim_D', 'CW-顶装', '顶装', 'CW', 1473, '["顶面安装"]', '固定件从轨道上方向顶面受力。', 'active', '顶装', '[]', 'b58bf85ffce25a39544ce271e616014a'),
('six_dim_D', 'CW-壁装', '壁装', 'CW', 1474, '["墙装"]', '托架固定在竖墙面，横向伸出托轨。', 'active', '壁装', '[]', 'b58bf85ffce25a39544ce271e616014a'),
('six_dim_D', 'CW-内装', '内装', 'CW', 1475, '[]', '与「窗框内装」合并。帘体与机构整体安装在窗框内侧。', 'disabled', '内装', '[]', 'b58bf85ffce25a39544ce271e616014a'),
('six_dim_D', 'CW-嵌入帘盒', '嵌入帘盒', 'CW', 1476, '["暗装帘轨"]', '轨体藏入预留帘盒，仅下方留帘布通道。', 'active', '嵌入帘盒', '[]', 'b58bf85ffce25a39544ce271e616014a'),
('six_dim_D', 'CW-对角连接', '斜角接轨', 'CW', 1477, '["斜向过角接头"]', '两段轨之间由斜直段跨过墙角，区别平滑弯曲的弧形接头。', 'active', '对角连接', '[]', 'b58bf85ffce25a39544ce271e616014a'),
('six_dim_D', 'CW-弯曲轨道', '弯曲轨道', 'CW', 1478, '["弧轨"]', '轨道轴线平滑弯曲，区别直段折角。', 'active', '弯曲轨道', '[]', 'b58bf85ffce25a39544ce271e616014a'),
('six_dim_D', 'CW-侧导轨', '侧导轨', 'CW', 1479, '["侧边滑轨"]', '窗框侧面设纵向轨条，滑件沿轨运行，限制帘片偏摆。', 'active', '侧导轨', '[]', 'b58bf85ffce25a39544ce271e616014a'),
('six_dim_D', 'CW-底部固定', '底部固定', 'CW', 1480, '["下端固接"]', '下端用扣座、索或压条固定，核对实际约束。', 'active', '底部固定', '[]', 'b58bf85ffce25a39544ce271e616014a'),
('six_dim_D', 'CW-导帘侧槽', '导帘侧槽', 'CW', 1481, '["侧导槽"]', '帘布边缘直接嵌入沿窗侧布置的长槽，区别只约束滑车的轨条。', 'active', '导帘侧槽', '[]', 'b58bf85ffce25a39544ce271e616014a'),
('six_dim_D', 'CW-卷帘槽盒', '卷帘槽盒', 'CW', 1482, '["卷帘罩盒"]', '上部盒体容纳卷轴与卷起的帘布。', 'active', '卷帘槽盒', '[]', 'b58bf85ffce25a39544ce271e616014a'),
('six_dim_D', 'CW-独立重叠双轨与藏轨安装', '独立重叠双轨与藏轨安装', 'CW', 1483, '[]', '前后重叠的双轨和暗藏轨道分别记录，不能互相推定。', 'disabled', '独立重叠双轨与藏轨安装', '[]', 'b58bf85ffce25a39544ce271e616014a'),
('six_dim_F', 'CW-单/双向收帘', '单/双向收帘', 'CW', 1484, '[]', '按开启后帘布向一侧或两侧移动，分别选择单向收帘、双向收帘。', 'disabled', '单/双向收帘', '[]', 'e6964de639c431c27aa1662b8793eaec'),
('six_dim_F', 'CW-日夜双层', '日夜双层', 'CW', 1485, '["昼夜双层"]', '两层遮光或透光程度不同，可切换日夜效果。', 'active', '日夜双层', '[]', 'e6964de639c431c27aa1662b8793eaec'),
('six_dim_F', 'CW-顶部/底部可调', '顶部/底部可调', 'CW', 1486, '[]', '上缘可下移和下缘可上移分开记录，双向调节时两项均可选。', 'disabled', '顶部/底部可调', '[]', 'e6964de639c431c27aa1662b8793eaec'),
('six_dim_F', 'CW-电机', '电机', 'CW', 1487, '[]', '与「电动」合并。可见电机或图文明确标注遥控、智能电动。', 'disabled', '电机', '[]', 'e6964de639c431c27aa1662b8793eaec'),
('six_dim_F', 'CW-手拉', '手拉', 'CW', 1488, '["手动拉帘"]', '用手直接牵引帘布开合，区别拉珠或电机。', 'active', '手拉', '[]', 'e6964de639c431c27aa1662b8793eaec'),
('six_dim_F', 'CW-侧导', '侧导', 'CW', 1489, '["侧向导引"]', '升降时有两侧导向装置防止摆动，支持导索或轨道。', 'active', '侧导', '[]', 'e6964de639c431c27aa1662b8793eaec'),
('six_dim_F', 'CW-防遮光缝', '防遮光缝', 'CW', 1490, '["侧缝遮光"]', '用边槽、搭接或挡片减少缝隙漏光，不能推出全遮光。', 'active', '防遮光缝', '[]', 'e6964de639c431c27aa1662b8793eaec'),
('six_dim_F', 'CW-快拆清洁', '快拆清洁', 'CW', 1491, '["快卸清洁"]', '帘体有便于拆下清理的释放件，清洗方式另查。', 'active', '快拆清洁', '[]', 'e6964de639c431c27aa1662b8793eaec'),
('six_dim_A', 'OF-直线', '直线', 'OF', 1492, '["一字直线","直线型"]', '主工作面沿一条直轴延伸，两端没有转向的返台或侧翼。', 'active', '直线', '[]', '11ccd098cb5147ea7af453afd351b8a2'),
('six_dim_A', 'OF-圆角直线', '圆角直线', 'OF', 1493, '["圆角直桌","圆角一字形"]', '主面沿单轴延伸，端角有连续圆弧过渡，区别整条弧边。', 'active', '圆角直线', '[]', 'ac66f7d31e22f8aa5ac3bc2da5908adb'),
('six_dim_A', 'OF-L形', 'L形', 'OF', 1494, '["L型","L转角","直角转角"]', '两段工作面在端部近直角相接，形成单一内角。只有侧柜且工作面未转折不算。', 'active', 'L形', '["L转角"]', 'f72e01815bbba91a6e74b8f58fedd09e'),
('six_dim_A', 'OF-120°扇形', '120°扇形', 'OF', 1495, '["120度工位单元","120度扇形"]', '两个工作翼呈约 120° 的开角，需看平面图或尺寸标注，区别直角工位。', 'active', '120°扇形', '[]', 'af803d3c8c34b4c83e8cb5d663d11601'),
('six_dim_A', 'OF-半岛端头', '半岛端头', 'OF', 1496, '["半岛式端部"]', '一端接主体，另一端凸出且多侧可接近。', 'active', '半岛端头', '[]', 'ac66f7d31e22f8aa5ac3bc2da5908adb'),
('six_dim_B', 'OF-薄平板', '薄平板', 'OF', 1497, '["薄台板"]', '板面平整且边缘截面薄，核实际板厚。', 'active', '薄平板', '[]', 'f1a812bb53566a6c79f80b41d58f4d1c'),
('six_dim_B', 'OF-厚板', '厚板', 'OF', 1498, '["厚台板"]', '台板截面较厚，区分加厚封边和全厚板。', 'active', '厚板', '[]', '3e20561b3d439d61cdd0bea5c3a6265c'),
('six_dim_B', 'OF-双层台面', '双层台面', 'OF', 1499, '["双层桌面"]', '上下两层板面都有使用空间，区别夹层加厚。', 'active', '双层台面', '[]', '757dfa1fecf8e7c8674e9e5d33ecaa36'),
('six_dim_B', 'OF-分片台面', '分片台面', 'OF', 1500, '["分段桌面","分块台面"]', '主面由可辨认的独立板块组成，区别装饰分缝。', 'active', '分片台面', '[]', 'feab3b1bf137c754d22d8f4fd22c9681'),
('six_dim_B', 'OF-前缘座位凹口', '前缘座位凹口', 'OF', 1501, '["坐席凹位"]', '使用者一侧边缘向内凹，让座位靠近。', 'active', '前缘座位凹口', '[]', '049839a71b4e5cc9ea583a4fe3973f77'),
('six_dim_B', 'OF-拼接副台', '拼接副台', 'OF', 1502, '["拼接附台"]', '次级台面接入主台边缘形成附加工作区。', 'active', '拼接副台', '[]', '3e20561b3d439d61cdd0bea5c3a6265c'),
('six_dim_C', 'OF-无固定侧柜', '无固定侧柜', 'OF', 1503, '["不带固定副柜"]', '桌两侧均无固定柜，另配可推走的柜子不计。', 'active', '无固定侧柜', '[]', '4bc2a9853b887acb6c054da138c79e55'),
('six_dim_C', 'OF-桌下挂柜', '桌下挂柜', 'OF', 1504, '["悬挂桌下柜"]', '柜体悬在桌板下方，底部不接地。', 'active', '桌下挂柜', '[]', '4bc2a9853b887acb6c054da138c79e55'),
('six_dim_C', 'OF-承重落地副柜', '承重落地副柜', 'OF', 1505, '["支撑副柜"]', '柜体落地并替代一侧桌腿支撑台面。', 'active', '承重落地副柜', '[]', 'e5965befb58126d0a3ffa9e58caadea8'),
('six_dim_C', 'OF-非承重侧柜', '非承重侧柜', 'OF', 1506, '["独立侧柜"]', '侧柜独立放置，桌面另有完整承重支架。', 'active', '非承重侧柜', '[]', '397f36e10fca71058fa5f3ba4a927531'),
('six_dim_C', 'OF-桌装屏风', '桌装屏风', 'OF', 1507, '["桌面挡屏"]', '挡屏通过夹座或孔位固定在桌体上。', 'active', '桌装屏风', '[]', 'daab61a367509d0bcd4bbc7acb040781'),
('six_dim_C', 'OF-端屏', '端屏', 'OF', 1508, '["端部屏风"]', '工位组末端的竖屏，区别工位中线隔屏。', 'active', '端屏', '[]', '8c44b0c5e4ba2486cd95304032bfbd69'),
('six_dim_C', 'OF-末端板', '末端板', 'OF', 1509, '["末端封板"]', '位于模块排列尽头的收口侧板。', 'active', '末端板', '[]', '4bc2a9853b887acb6c054da138c79e55'),
('six_dim_C', 'OF-串接点', '串接点', 'OF', 1510, '["续接位"]', '预留给下一单元继续连接的节点。', 'active', '串接点', '[]', '4bc2a9853b887acb6c054da138c79e55'),
('six_dim_D', 'OF-口字闭框', '口字闭框', 'OF', 1511, '["口字脚","闭合框脚"]', '侧看四边闭合成框，底边连续接地。', 'active', '口字闭框', '[]', '1dbfb0f39d7c22febe3c0a9d21135d01'),
('six_dim_D', 'OF-门字U框', '门字U框', 'OF', 1512, '["门形脚","倒U脚"]', '两立腿由顶梁相连，底部开口，区分口字框。', 'active', '门字U框', '[]', '3fa0d8dc4396f55d67893149bf0215fd'),
('six_dim_D', 'OF-外八腿', '外八腿', 'OF', 1513, '["外撇脚"]', '腿脚向外倾，落地点比上端更分散。', 'active', '外八腿', '[]', '1dbfb0f39d7c22febe3c0a9d21135d01'),
('six_dim_D', 'OF-宽扁斜脚', '宽扁斜脚', 'OF', 1514, '["斜板脚"]', '腿部为宽扁截面，轴线相对竖直方向倾斜。', 'active', '宽扁斜脚', '[]', '03f00cb9ce427ae786a5c7e584857c3e'),
('six_dim_D', 'OF-弓形框', '弓形框', 'OF', 1515, '["弓形脚架"]', '侧框弯成弓形连续承托，核实底部开闭。', 'active', '弓形框', '[]', '1dbfb0f39d7c22febe3c0a9d21135d01'),
('six_dim_D', 'OF-梁式支撑', '梁式支撑', 'OF', 1516, '["承重梁架"]', '横向长梁承托面板并把受力传至支点。', 'active', '梁式支撑', '[]', '1dbfb0f39d7c22febe3c0a9d21135d01'),
('six_dim_D', 'OF-四直腿', '四直腿', 'OF', 1517, '["四直脚","四根直腿"]', '四条近竖直的腿各自落地。', 'active', '四直腿', '[]', '805530915f3f22540573d3a8bf4197ad'),
('six_dim_D', 'OF-板脚', '板脚', 'OF', 1518, '[]', '与「板式落地支撑」合并。由竖直板材直达地面形成支撑，无独立细腿。', 'disabled', '板脚', '[]', '5019e87636ea66d3ed345844833a47aa'),
('six_dim_D', 'OF-柜体承重', '柜体承重', 'OF', 1519, '["独立柜体承重"]', '柜顶接触主台面并分担重量，区别可推走的柜。', 'active', '柜体承重', '[]', 'd3e0b037bc0013e62510c5c34cabc6eb'),
('six_dim_D', 'OF-独脚补撑', '独脚补撑', 'OF', 1520, '["附加单腿"]', '主架外另设一根腿支住伸出段。', 'active', '独脚补撑', '[]', '1dbfb0f39d7c22febe3c0a9d21135d01'),
('six_dim_D', 'OF-共享纵梁', '共享纵梁', 'OF', 1521, '["共用纵梁"]', '多个工作位共用沿长度方向的承重梁。', 'active', '共享纵梁', '[]', 'b23f6362b4956fd1ec67b3074dcb04ed'),
('six_dim_D', 'OF-附墙支撑', '附墙支撑', 'OF', 1522, '["墙侧辅助支撑"]', '墙上固定件分担部分载荷，另有落地支点。', 'active', '附墙支撑', '[]', '1dbfb0f39d7c22febe3c0a9d21135d01'),
('six_dim_F', 'OF-线盒', '线盒', 'OF', 1523, '["桌面线盒","走线盒"]', '局部盒体集中容纳线头或插口，区别单孔和长槽。', 'active', '线盒', '[]', 'e8dcdf036e23f73ff4c5ca4322df64ac'),
('six_dim_F', 'OF-理线槽', '理线槽', 'OF', 1524, '["走线槽","线缆槽","理线槽盒"]', '沿一段路径承放或约束线缆的长槽。', 'active', '理线槽', '[]', 'c72585bf46049f4b8b5f404cfe179376'),
('six_dim_F', 'OF-挡板', '挡板', 'OF', 1525, '["桌下挡板"]', '桌板下另装隔挡，用于遮挡腿部或桌下设备，区别立在桌面的屏风。', 'active', '挡板', '[]', 'fcb38db5a4c087262e2219fb94a63e34'),
('six_dim_F', 'OF-主机托', '主机托', 'OF', 1526, '["电脑主机架","主机托架"]', '有独立托架固定电脑主机，区别放在地面。', 'active', '主机托', '[]', 'fcb38db5a4c087262e2219fb94a63e34'),
('six_dim_F', 'OF-吊抽', '吊抽', 'OF', 1527, '["悬挂抽屉","桌下吊屉"]', '抽屉直接悬装在台面下，屉箱不接地，区别带轮活动柜。', 'active', '吊抽', '[]', '4b44af3b0988c081976b32ddea39ddec'),
('six_dim_F', 'OF-键盘托', '键盘托', 'OF', 1528, '[]', '与「键盘架」合并。台面下方可抽拉的窄托板。', 'disabled', '键盘托', '[]', 'fcb38db5a4c087262e2219fb94a63e34'),
('six_dim_F', 'OF-可开启线盖', '可开启线盖', 'OF', 1529, '["活动线盖"]', '走线开口有能掀开或滑开的盖片。', 'active', '可开启线盖', '[]', 'fcb38db5a4c087262e2219fb94a63e34'),
('six_dim_F', 'OF-可拆副台', '可拆副台', 'OF', 1530, '["可卸附台"]', '副工作台可单独拆离，主台仍可使用。', 'active', '可拆副台', '[]', '4b44af3b0988c081976b32ddea39ddec'),
('six_dim_A', 'OF-直线围屏', '直线围屏', 'OF', 1531, '["一字围屏"]', '屏板沿工位直边连续展开，两端无明显回折。', 'active', '直线围屏', '[]', '4f14c8ed95e52d355211a27e33867add'),
('six_dim_A', 'OF-三面围合', '三面围合', 'OF', 1532, '["三侧围合"]', '背面与左右两侧均有界面，使用者一侧开敞。', 'active', '三面围合', '[]', '10bb64efddfd8efae1ec6f1ef661b193'),
('six_dim_B', 'OF-直边台面', '直边台面', 'OF', 1533, '["平直桌沿"]', '使用侧边线平直，无内凹工作口。', 'active', '直边台面', '[]', '24f45821858f5383a3c463a48108025c'),
('six_dim_B', 'OF-弧口台面', '弧口台面', 'OF', 1534, '["内弧工作面"]', '使用侧向内弯成明确弧口。', 'active', '弧口台面', '[]', '24f45821858f5383a3c463a48108025c'),
('six_dim_B', 'OF-分块台面', '分块台面', 'OF', 1535, '[]', '与「分片台面」合并。主面由可辨认的独立板块组成，区别装饰分缝。', 'disabled', '分块台面', '[]', '24f45821858f5383a3c463a48108025c'),
('six_dim_B', 'OF-台面延伸', '台面延伸', 'OF', 1536, '["加长台面"]', '主工作面在边端接出使用段，查固定或伸缩。', 'active', '台面延伸', '[]', '24f45821858f5383a3c463a48108025c'),
('six_dim_B', 'OF-连体上架', '连体上架', 'OF', 1537, '["一体上架"]', '桌面上方有与主体固定的架体。', 'active', '连体上架', '[]', '36e54991b9eb764a40602fecdf36df27'),
('six_dim_C', 'OF-中央屏', '中央屏', 'OF', 1538, '["中隔屏"]', '相对座位之间共用的中线屏板。', 'active', '中央屏', '[]', '9612e2bff513b84b10981ae226d1e618'),
('six_dim_C', 'OF-侧屏', '侧屏', 'OF', 1539, '["侧隔屏"]', '沿使用者左侧或右侧布置的屏板。', 'active', '侧屏', '[]', 'ef76e45cd5391f643ff57ce572e45893'),
('six_dim_C', 'OF-全高侧屏', '全高侧屏', 'OF', 1540, '["落地高侧屏"]', '侧板从近地面一直延伸到桌面上方，区别只安装在桌面上的矮屏。', 'active', '全高侧屏', '[]', '9612e2bff513b84b10981ae226d1e618'),
('six_dim_C', 'OF-直连', '直连', 'OF', 1541, '["一字连接"]', '两段沿同一直线首尾相连。', 'active', '直连', '[]', '9612e2bff513b84b10981ae226d1e618'),
('six_dim_C', 'OF-L接', 'L接', 'OF', 1542, '["L形连接"]', '两直段在各自端点近直角相接，形成两向节点。', 'active', 'L接', '[]', '9612e2bff513b84b10981ae226d1e618'),
('six_dim_C', 'OF-T接', 'T接', 'OF', 1543, '["T形连接"]', '一支在另一连续段中部垂直接入，形成三向节点。', 'active', 'T接', '[]', '9612e2bff513b84b10981ae226d1e618'),
('six_dim_C', 'OF-十字接', '十字接', 'OF', 1544, '["四向连接"]', '四个方向在同一节点相交。', 'active', '十字接', '[]', '9612e2bff513b84b10981ae226d1e618'),
('six_dim_D', 'OF-屏风承重', '屏风承重', 'OF', 1545, '["承重屏架"]', '工作板通过托件挂在承力屏体上，确认屏体带载。', 'active', '屏风承重', '[]', 'fbb88e6132dda3d65ab698f9781a6330'),
('six_dim_D', 'OF-自承桌架', '自承桌架', 'OF', 1546, '["独立桌架"]', '桌架独立落地，拆掉屏风仍有完整受力路径。', 'active', '自承桌架', '[]', 'fbb88e6132dda3d65ab698f9781a6330'),
('six_dim_D', 'OF-混合承重', '混合承重', 'OF', 1547, '["联合支撑"]', '桌板由不同结构共同支撑，如一端接屏风，另一端落在桌腿上。', 'active', '混合承重', '[]', '0cfcb8baa172ca7af88f8ce7d2b5b9c3'),
('six_dim_D', 'OF-屏面托臂', '屏面托臂', 'OF', 1548, '["屏风托臂"]', '托臂固定在屏风结构上并向外挑出。', 'active', '屏面托臂', '[]', '0cfcb8baa172ca7af88f8ce7d2b5b9c3'),
('six_dim_D', 'OF-壁侧挂装', '壁侧挂装', 'OF', 1549, '["侧壁挂装"]', '主体侧部通过挂件固定于墙面或壁侧架。', 'active', '壁侧挂装', '[]', '0cfcb8baa172ca7af88f8ce7d2b5b9c3'),
('six_dim_F', 'OF-走线桥', '走线桥', 'OF', 1550, '["跨位线桥"]', '桥架跨接相邻工位，形成连续线缆通道。', 'active', '走线桥', '[]', 'f3906fb1ea84afd7c5393cf9d3df6e9f'),
('six_dim_F', 'OF-工位插座', '工位插座', 'OF', 1551, '["工位电源口"]', '具体工作位有可接电器的插座，区别空线盒。', 'active', '工位插座', '[]', 'e8a945a9dca17bd2bc71bb8cd5291520'),
('six_dim_F', 'OF-置物架', '置物架', 'OF', 1552, '["搁物架"]', '附加架体提供可放置物品的水平层面。', 'active', '置物架', '[]', 'f3906fb1ea84afd7c5393cf9d3df6e9f'),
('six_dim_F', 'OF-挂件轨道', '挂件轨道', 'OF', 1553, '["挂件导轨"]', '附件能沿一条轨道挂接或换位。', 'active', '挂件轨道', '[]', 'f3906fb1ea84afd7c5393cf9d3df6e9f'),
('six_dim_F', 'OF-共享储物', '共享储物', 'OF', 1554, '["共用储物"]', '多名使用者能从公共位置取用同一收纳区。', 'active', '共享储物', '[]', 'e8a945a9dca17bd2bc71bb8cd5291520'),
('six_dim_F', 'OF-线缆穿屏', '线缆穿屏', 'OF', 1555, '["屏内过线"]', '线缆经屏风开口或内腔穿至另一工位。', 'active', '线缆穿屏', '[]', 'f3906fb1ea84afd7c5393cf9d3df6e9f'),
('six_dim_F', 'OF-可换屏片', '可换屏片', 'OF', 1556, '["可替换屏板"]', '屏片可从框体单独卸换，区别整体更换屏风。', 'active', '可换屏片', '[]', 'f3906fb1ea84afd7c5393cf9d3df6e9f'),
('six_dim_A', 'OF-对坐连体', '对坐连体', 'OF', 1557, '["对向连体桌"]', '两面工作位相向且共用架体，区别两桌靠放。', 'active', '对坐连体', '[]', '01ed838cce4f4195a1f5ee2b45b4056f'),
('six_dim_A', 'OF-转角附翼', '转角附翼', 'OF', 1558, '["侧翼转角桌"]', '主面转角外接短侧翼，配件拆下后核对主面轮廓。', 'active', '转角附翼', '[]', '01ed838cce4f4195a1f5ee2b45b4056f'),
('six_dim_B', 'OF-独立升降主面', '独立升降主面', 'OF', 1559, '["主台独立升降"]', '主面可独自升降而副面不动。', 'active', '独立升降主面', '[]', '2d2685209329b827bc34543d3727dfd2'),
('six_dim_B', 'OF-双独立升降面', '双独立升降面', 'OF', 1560, '["双面独立调高"]', '两个工作面能分别停在不同高度。', 'active', '双独立升降面', '[]', '2d2685209329b827bc34543d3727dfd2'),
('six_dim_B', 'OF-分段副台', '分段副台', 'OF', 1561, '["分段附台"]', '副工作面分成两段以上，查实际接缝。', 'active', '分段副台', '[]', '2d2685209329b827bc34543d3727dfd2'),
('six_dim_B', 'OF-翻盖线槽', '翻盖线槽', 'OF', 1562, '["翻盖走线槽","翻盖式理线槽"]', '槽盖与槽身有铰接边，可翻开检修布线。整块提起的盖板不属于翻盖。', 'active', '翻盖线槽', '[]', '2d2685209329b827bc34543d3727dfd2'),
('six_dim_C', 'OF-侧接副台', '侧接副台', 'OF', 1563, '["侧连附台"]', '副工作面由主桌侧边接入。', 'active', '侧接副台', '[]', '6e76f9d3a80ceb7e154a54f848e3543f'),
('six_dim_C', 'OF-线束导链', '线束导链', 'OF', 1564, '["走线拖链"]', '多节可弯导槽随升降带动线束。', 'active', '线束导链', '[]', '6e76f9d3a80ceb7e154a54f848e3543f'),
('six_dim_D', 'OF-T形升降柱', 'T形升降柱', 'OF', 1565, '["T型升降腿"]', '侧看伸缩柱在长底脚中部，两端均伸出。', 'active', 'T形升降柱', '[]', 'f9bb0c04697bf0bb88527f7bebdc928f'),
('six_dim_D', 'OF-C形升降柱', 'C形升降柱', 'OF', 1566, '["C型升降腿"]', '侧看伸缩柱偏向底脚一端，下脚向另一侧伸出。', 'active', 'C形升降柱', '[]', 'f9bb0c04697bf0bb88527f7bebdc928f'),
('six_dim_D', 'OF-板式升降柱', '板式升降柱', 'OF', 1567, '["板形升降腿"]', '宽板形外壳包围升降机构，随桌面伸缩，固定承重侧板不算。', 'active', '板式升降柱', '[]', 'f9bb0c04697bf0bb88527f7bebdc928f'),
('six_dim_D', 'OF-隐藏式升降柱', '隐藏式升降柱', 'OF', 1568, '["内藏升降柱"]', '外罩包住伸缩立柱，靠结构图核实。', 'active', '隐藏式升降柱', '[]', 'f9bb0c04697bf0bb88527f7bebdc928f'),
('six_dim_D', 'OF-联动多柱', '联动多柱', 'OF', 1569, '["同步升降柱组"]', '多根立柱同步动作支撑同一工作面，查联动配置。', 'active', '联动多柱', '[]', 'f9bb0c04697bf0bb88527f7bebdc928f'),
('six_dim_F', 'OF-电动升降', '电动升降', 'OF', 1570, '["电控升降","电动调高"]', '电机带动承托面升降，核实驱动配置。', 'active', '电动升降', '[]', '81ac2b6651784e1a645f05146680420c'),
('six_dim_F', 'OF-手摇升降', '手摇升降', 'OF', 1571, '["摇柄调高","手摇调高"]', '转动摇柄产生升降行程，区别电动和气压。', 'active', '手摇升降', '[]', 'b106a60462a7127b5fe568664c966601'),
('six_dim_F', 'OF-记忆位', '记忆位', 'OF', 1572, '["高度记忆","记忆档位"]', '可保存并调用预设高度或位置，查控制器说明。', 'active', '记忆位', '[]', 'b106a60462a7127b5fe568664c966601'),
('six_dim_F', 'OF-遇阻回退', '遇阻回退', 'OF', 1573, '["遇阻反向退回"]', '升降受阻后反向退回，区别单纯停止，需型号证据。', 'active', '遇阻回退', '[]', 'b106a60462a7127b5fe568664c966601'),
('six_dim_A', 'OF-回字围合', '回字围合', 'OF', 1574, '["回形桌组","回字形"]', '四边首尾闭合，中央留空，区别开口 U 形。', 'active', '回字围合', '[]', '4a6e54b39f0ad11b3962495dffbdb053'),
('six_dim_A', 'OF-弧形前缘', '弧形前缘', 'OF', 1575, '["弧边前沿"]', '仅使用者一侧前沿连续弯曲，区别整桌弧形。', 'active', '弧形前缘', '[]', '4a6e54b39f0ad11b3962495dffbdb053'),
('six_dim_A', 'OF-非对称延伸', '非对称延伸', 'OF', 1576, '["偏侧伸展"]', '主面一侧比另一侧伸出更远，明确正面基准。', 'active', '非对称延伸', '[]', '4a6e54b39f0ad11b3962495dffbdb053'),
('six_dim_B', 'OF-悬浮台面', '悬浮台面', 'OF', 1577, '["悬空台板"]', '台板与下方柜架间有可见退让空隙。', 'active', '悬浮台面', '[]', '973e86f2bec8e67f4e9aa5c17e05f25f'),
('six_dim_B', 'OF-内嵌写字面', '内嵌写字面', 'OF', 1578, '["嵌入书写板"]', '主板中嵌入专门的书写区域。', 'active', '内嵌写字面', '[]', '973e86f2bec8e67f4e9aa5c17e05f25f'),
('six_dim_C', 'OF-桌前挡板', '桌前挡板', 'OF', 1579, '["桌下前挡"]', '桌面以下遮住腿部前方的竖板，区别台上屏风。', 'active', '桌前挡板', '[]', '0779f99af1622cbde4796c432f05ea6d'),
('six_dim_C', 'OF-外接后柜', '外接后柜', 'OF', 1580, '["后置连柜"]', '后柜与主桌有实际连接，区别靠后摆放。', 'active', '外接后柜', '[]', '0779f99af1622cbde4796c432f05ea6d'),
('six_dim_D', 'OF-悬浮内收支撑', '悬浮内收支撑', 'OF', 1581, '["内缩支撑"]', '支点远离外沿形成悬挑，区别完全壁挂。', 'active', '悬浮内收支撑', '[]', '33b390f8856881df855dd838a6192b9f'),
('six_dim_F', 'OF-设备储存', '设备储存', 'OF', 1582, '["设备收纳"]', '有适配设备的专用存放区，区别普通抽屉。', 'active', '设备储存', '[]', '9830a59e7c7367e2e18ec53d5d94c83a'),
('six_dim_F', 'OF-隐藏式收纳', '隐藏式收纳', 'OF', 1583, '["暗藏储物"]', '储物入口关闭后融入外表面，无外露开放格。', 'active', '隐藏式收纳', '[]', 'e1556c04e0888009981105535cd09148'),
('six_dim_A', 'OF-矩形', '矩形', 'OF', 1584, '["长方形","长方型"]', '四边相邻近直角，保留直线侧边。与方形并列时选长宽不等的矩形。', 'active', '矩形', '[]', '423ec22c1db53cd24572c3b7c199ffe8'),
('six_dim_A', 'OF-圆形', '圆形', 'OF', 1585, '["正圆形","圆型"]', '各方向直径相近，周边曲率均匀，区别椭圆形。', 'active', '圆形', '[]', '86dcacc821048bbc2b7fb9f1ff9c246f'),
('six_dim_A', 'OF-椭圆形', '椭圆形', 'OF', 1586, '["椭圆台面","椭圆型"]', '长轴大于短轴，四周连续弯曲无平直段。', 'active', '椭圆形', '[]', '9d673cdbe8ebe712ed3ecaee509d2e5e'),
('six_dim_A', 'OF-船形', '船形', 'OF', 1587, '["船型台面","船型","船形桌面"]', '两条长边中段向外鼓，两端收窄并保留短端边。跑道形两条长边平行。', 'active', '船形', '[]', '067861778947ebc74790cff9243b43ca'),
('six_dim_A', 'OF-跑道形', '跑道形', 'OF', 1588, '["跑道型","腰圆形","两端半圆形"]', '两条平行直边接两端半圆，区别全曲线椭圆。', 'active', '跑道形', '[]', '86dcacc821048bbc2b7fb9f1ff9c246f'),
('six_dim_A', 'OF-U形', 'U形', 'OF', 1589, '["U型","U字形"]', '中段两头同向转出，三边围成一面开口。', 'active', 'U形', '[]', 'fee170adbd9be494d9b6756986fa3bc8'),
('six_dim_A', 'OF-V形', 'V形', 'OF', 1590, '["V型","V字形"]', '两段斜向相接形成尖角，向开口侧持续张开。', 'active', 'V形', '[]', '067861778947ebc74790cff9243b43ca'),
('six_dim_A', 'OF-拼接环形', '拼接环形', 'OF', 1591, '["环形拼桌"]', '多个独立桌段首尾相接围出中空环带。', 'active', '拼接环形', '[]', '9d673cdbe8ebe712ed3ecaee509d2e5e'),
('six_dim_B', 'OF-整块台面', '整块台面', 'OF', 1592, '["一片式台面"]', '主使用面连续完整，无独立拼接段。材质层压另计。', 'active', '整块台面', '[]', '3e472601de3250a661696e55fc06ed26'),
('six_dim_B', 'OF-拼缝台面', '拼缝台面', 'OF', 1593, '["拼合台面"]', '相邻台板边界有真实接缝，排除饰面纹。', 'active', '拼缝台面', '[]', '96e16f4f756b75cf2f23badd11d74e47'),
('six_dim_B', 'OF-中央设备槽', '中央设备槽', 'OF', 1594, '["中置设备带"]', '台面中部留连续设备安装槽。', 'active', '中央设备槽', '[]', '0f527218dba3fdb8c8c670db579ab20a'),
('six_dim_B', 'OF-可换端板', '可换端板', 'OF', 1595, '["可拆换端板"]', '末端面板可卸下更换或接续。', 'active', '可换端板', '[]', '96e16f4f756b75cf2f23badd11d74e47'),
('six_dim_C', 'OF-首续连接', '首续连接', 'OF', 1596, '["起始段续接"]', '首段与续接段通过共用接口拼长。', 'active', '首续连接', '[]', '0e9428466aefaa0adc42d0a5d8931e09'),
('six_dim_C', 'OF-拼桌连接扣', '拼桌连接扣', 'OF', 1597, '["并桌扣具","并桌扣"]', '相邻台面下方有锁紧拼缝的连接扣。', 'active', '拼桌连接扣', '[]', '0e9428466aefaa0adc42d0a5d8931e09'),
('six_dim_C', 'OF-端板', '端板', 'OF', 1598, '["端部封板"]', '桌组端头的封闭板件，核对末端板与承重板脚。', 'active', '端板', '[]', 'e93a8114fa1086956c9798a40a4abb29'),
('six_dim_C', 'OF-独立媒体端', '独立媒体端', 'OF', 1599, '["独立视讯端"]', '桌组端部有独立承装显示或通信设备的单元。', 'active', '独立媒体端', '[]', '9f3bfb4380d1588307f8efbdffcad647'),
('six_dim_D', 'OF-中央柱底座', '中央柱底座', 'OF', 1600, '["中柱支撑","单柱式底座"]', '主体荷载经单根居中立柱下传，盘或爪另记。', 'active', '中央柱底座', '[]', '3f73c77f14a523e97ae0311aa7b3a8e6'),
('six_dim_F', 'OF-供电', '供电', 'OF', 1601, '["电源输出"]', '有实际电源输出端供外接设备取电。预留线盒和空穿线孔不代表通电。', 'active', '供电', '[]', 'b8a182d99e6f2d5f8b12a02f42b75031'),
('six_dim_F', 'OF-线缆检修', '线缆检修', 'OF', 1602, '["线槽检修"]', '有可开启检修口便于触达线缆。', 'active', '线缆检修', '[]', '41f7beeb38a924624edee0f23a5f567c'),
('six_dim_F', 'OF-桌面扩展', '桌面扩展', 'OF', 1603, '["扩展桌面"]', '可增加有效工作面积，需说明侧接、拉伸或加板。', 'active', '桌面扩展', '[]', '41f7beeb38a924624edee0f23a5f567c'),
('six_dim_F', 'OF-重组', '重组', 'OF', 1604, '["重新组合","可重组"]', '单元可重新连接成不同布置。', 'active', '重组', '[]', '41f7beeb38a924624edee0f23a5f567c'),
('six_dim_A', 'OF-梯形', '梯形', 'OF', 1605, '["梯形台面"]', '两端平行且宽度不同，侧边为直线。', 'active', '梯形', '[]', '35caedf5a0eba67f4ffd1f0f6ee36261'),
('six_dim_A', 'OF-半圆形', '半圆形', 'OF', 1606, '["半圆台面","半圆型"]', '直径边与半周圆弧闭合，区别扇形双直边。', 'active', '半圆形', '[]', 'f62ad6cc4481125ed07afd853b0e0983'),
('six_dim_A', 'OF-扇形', '扇形', 'OF', 1607, '["扇面形"]', '两侧直边向同一点收拢，外端为圆弧。区别两边平行的梯形。', 'active', '扇形', '[]', 'f62ad6cc4481125ed07afd853b0e0983'),
('six_dim_A', 'OF-弧边拼组', '弧边拼组', 'OF', 1608, '["弧边组合"]', '若干带弧边的桌块按接口接成组合轮廓。', 'active', '弧边拼组', '[]', 'f62ad6cc4481125ed07afd853b0e0983'),
('six_dim_B', 'OF-翻转台面', '翻转台面', 'OF', 1609, '["整板翻转"]', '整块台面绕轴转至竖立，区别局部折页。', 'active', '翻转台面', '[]', '61efb2304a5e8e820483617f41189444'),
('six_dim_B', 'OF-折页台面', '折页台面', 'OF', 1610, '["铰接折面"]', '面板沿内部分缝折合，区别整板转动。', 'active', '折页台面', '[]', '61efb2304a5e8e820483617f41189444'),
('six_dim_B', 'OF-可写面', '可写面', 'OF', 1611, '["书写台面"]', '桌板表面可直接落笔书写，核对是否支持擦除。', 'active', '可写面', '[]', '61efb2304a5e8e820483617f41189444'),
('six_dim_C', 'OF-并桌扣', '并桌扣', 'OF', 1612, '[]', '与「拼桌连接扣」合并。相邻台面下方有锁紧拼缝的连接扣。', 'disabled', '并桌扣', '[]', '7b6d0503b0ccd147baa72dc6f69b5234'),
('six_dim_C', 'OF-活动挡板', '活动挡板', 'OF', 1613, '["活动前挡"]', '前挡板可翻动、移位或卸下，须明确动作。', 'active', '活动挡板', '[]', '7b6d0503b0ccd147baa72dc6f69b5234'),
('six_dim_C', 'OF-连排件', '连排件', 'OF', 1614, '["联桌件"]', '连接相邻桌体使其排成连续一列。', 'active', '连排件', '[]', '7b6d0503b0ccd147baa72dc6f69b5234'),
('six_dim_C', 'OF-首末端板', '首末端板', 'OF', 1615, '["两端封板"]', '长排两头分别有收口板，单侧有板时只记端板。', 'active', '首末端板', '[]', '7b6d0503b0ccd147baa72dc6f69b5234'),
('six_dim_D', 'OF-脚轮框架', '脚轮框架', 'OF', 1616, '["带轮底架","脚轮底架"]', '承重框架下直接装轮，核对轮位。', 'active', '脚轮框架', '[]', 'd8d6fe24d34f185da103d5af2774dead'),
('six_dim_D', 'OF-折叠交叉架', '折叠交叉架', 'OF', 1617, '["X形折架","交叉折叠架"]', '两组斜杆交叉，交点可转动收合。', 'active', '折叠交叉架', '[]', '4f5455cf907f00b8d2c0bff48fffbac1'),
('six_dim_D', 'OF-T形脚', 'T形脚', 'OF', 1618, '["T型底脚"]', '竖杆落在横向长脚中部，不能据此判可升降。', 'active', 'T形脚', '[]', '1efd80ba8f7f3338d0fa6431cf32bec4'),
('six_dim_D', 'OF-雪橇脚', '雪橇脚', 'OF', 1619, '["滑橇脚"]', '两侧底杆分别沿前后方向连续贴地，区别独立点式支脚。', 'active', '雪橇脚', '[]', 'aef0b93de695bd85076cff84aab5bf15'),
('six_dim_F', 'OF-翻板', '翻板', 'OF', 1620, '["台面翻立"]', '工作板能沿铰轴翻到竖起位置以收纳，桌腿可否折叠另记。', 'active', '翻板', '[]', 'a43f7b2156d04206d691183444319eca'),
('six_dim_F', 'OF-移动', '移动', 'OF', 1621, '["可移动","可移位"]', '整体可借助轮、滑脚等移位，区分部件滑动。', 'active', '移动', '[]', '3b7f657699bb64e3a11dc9ae3b9dda8a'),
('six_dim_F', 'OF-套叠', '套叠', 'OF', 1622, '["嵌套收纳","套入式收纳"]', '前后推入或大小相嵌，部分占地重合，区别向上堆高。', 'active', '套叠', '[]', 'd4aee18b86a1a922034f518599ce9755'),
('six_dim_F', 'OF-折叠', '折叠', 'OF', 1623, '["可折收","可折叠"]', '主体通过关节收合减小占地，整件可拆不算。', 'active', '折叠', '[]', 'd4aee18b86a1a922034f518599ce9755'),
('six_dim_F', 'OF-锁止', '锁止', 'OF', 1624, '["位置锁定"]', '活动部件能在使用位置固定，解除锁定后才能继续运动。', 'active', '锁止', '[]', 'a43f7b2156d04206d691183444319eca'),
('six_dim_A', 'OF-方形', '方形', 'OF', 1625, '["正方形"]', '台面四边近等长，四角近直角，区别明显有长短边的矩形。', 'active', '方形', '[]', 'c0353c2fabd570e9978df748b20be1fd'),
('six_dim_A', 'OF-D形靠墙', 'D形靠墙', 'OF', 1626, '["D型靠墙"]', '一侧为可贴墙直边，外侧弧凸，区别仅倒圆角。', 'active', 'D形靠墙', '[]', '3e80808b1a2ceb82ae77c9b5d9da9e88'),
('six_dim_A', 'OF-弧边三角', '弧边三角', 'OF', 1627, '["曲边三角"]', '三个角点之间以曲线相连，区别仅做圆角。', 'active', '弧边三角', '[]', 'c0353c2fabd570e9978df748b20be1fd'),
('six_dim_C', 'OF-媒体端连接', '媒体端连接', 'OF', 1628, '["媒体端接头"]', '桌体端部有连接显示或影音模块的接口。', 'active', '媒体端连接', '[]', 'd717ac11a178cf5c473249dead67ea30'),
('six_dim_C', 'OF-墙面接边', '墙面接边', 'OF', 1629, '["贴墙接边"]', '一侧边缘与墙接合，是否锚固另核。', 'active', '墙面接边', '[]', 'fba948a033cc633b4a8324a6cd32ea81'),
('six_dim_C', 'OF-桌边导线口', '桌边导线口', 'OF', 1630, '["桌沿出线口"]', '线缆由台面边缘缺口导出，区别板中穿孔。', 'active', '桌边导线口', '[]', 'd717ac11a178cf5c473249dead67ea30'),
('six_dim_D', 'OF-圆盘底座', '圆盘底座', 'OF', 1631, '["盘式底座","圆形底盘"]', '接地轮廓为完整圆盘，转动能力另核。', 'active', '圆盘底座', '[]', '03d79a7280caf339b9d5bb75cfeffbed'),
('six_dim_F', 'OF-升降', '升降', 'OF', 1632, '["可升降"]', '主使用部件能上下变位，工位台面、座面、支臂需明确各自对象。', 'active', '升降', '[]', '665b50f1f526a1bc5348773d446632c1'),
('six_dim_A', 'DT-圆形', '圆形', 'DT', 1633, '[]', '与「圆桌」合并。俯视为正圆。', 'disabled', '圆形', '[]', '94286b664e93bc2c2c117dc62787eaad'),
('six_dim_A', 'DT-矩形', '矩形', 'DT', 1634, '["长方桌面","长方形"]', '桌面四角近直角，长宽不同，四边平直。区别长边向外鼓出的船形。', 'active', '矩形', '[]', '94286b664e93bc2c2c117dc62787eaad'),
('six_dim_A', 'DT-长条形', '长条形', 'DT', 1635, '["窄长形"]', '长度显著大于宽度，主体沿同一轴延伸。', 'active', '长条形', '[]', '94286b664e93bc2c2c117dc62787eaad'),
('six_dim_A', 'DT-半岛端头', '半岛端头', 'DT', 1636, '["半岛式端部"]', '一端接主体，另一端凸出且多侧可接近。', 'active', '半岛端头', '[]', '94286b664e93bc2c2c117dc62787eaad'),
('six_dim_B', 'DT-高位台面', '高位台面', 'DT', 1637, '["高台面"]', '工作区台面明显高于配套主面，独立高桌查尺寸。', 'active', '高位台面', '[]', '849236312b1e45d7ad562381aadb258d'),
('six_dim_B', 'DT-双层台面', '双层台面', 'DT', 1638, '["双层桌面"]', '上下两层板面都有使用空间，区别夹层加厚。', 'active', '双层台面', '[]', '849236312b1e45d7ad562381aadb258d'),
('six_dim_B', 'DT-拼接副台', '拼接副台', 'DT', 1639, '["拼接附台"]', '次级台面接入主台边缘形成附加工作区。', 'active', '拼接副台', '[]', '849236312b1e45d7ad562381aadb258d'),
('six_dim_C', 'DT-站靠边', '站靠边', 'DT', 1640, '["倚靠台沿"]', '台边预留身体贴近的位置，边下有站立净空。仅台面较高不够。', 'active', '站靠边', '[]', '58c77cd8b50faccd78ccf53d9269ea10'),
('six_dim_C', 'DT-墙面接边', '墙面接边', 'DT', 1641, '["贴墙接边"]', '一侧边缘与墙接合，是否锚固另核。', 'active', '墙面接边', '[]', '2581dcf32bda098169e237e6dc841ffb'),
('six_dim_D', 'DT-中央柱底座', '中央柱底座', 'DT', 1642, '["中柱支撑","单柱式底座"]', '主体荷载经单根居中立柱下传，盘或爪另记。', 'active', '中央柱底座', '[]', '78b2302495b2614234a7961f7c7f62a6'),
('six_dim_D', 'DT-框架脚', '框架脚', 'DT', 1643, '["框式桌脚"]', '支腿与横杆连成整框，区别单独四脚。', 'active', '框架脚', '[]', '78b2302495b2614234a7961f7c7f62a6'),
('six_dim_D', 'DT-落地箱体', '落地箱体', 'DT', 1644, '["箱式落地支撑"]', '箱体下沿直接接地承担载荷，无明显独立腿。', 'active', '落地箱体', '[]', '78b2302495b2614234a7961f7c7f62a6'),
('six_dim_F', 'DT-供电', '供电', 'DT', 1645, '["电源输出"]', '有电源输出给外部用电设备，充电协议另核。', 'active', '供电', '[]', 'de92acad2a2fdbabb049c267b033742d'),
('six_dim_F', 'DT-轮式移位', '轮式移位', 'DT', 1646, '[]', '与「带滚轮」合并。底部可见脚轮。', 'disabled', '轮式移位', '[]', 'de92acad2a2fdbabb049c267b033742d'),
('six_dim_F', 'DT-可拼接', '可拼接', 'DT', 1647, '["可拼组"]', '有相容的边或接口可与另一件拼组。', 'active', '可拼接', '[]', 'de92acad2a2fdbabb049c267b033742d'),
('six_dim_F', 'DT-脚踏', '脚踏', 'DT', 1648, '["搁脚件"]', '桌下有供坐者搁脚的横杆或板面，区别仅用于加固的横撑。', 'active', '脚踏', '[]', 'de92acad2a2fdbabb049c267b033742d'),
('six_dim_A', 'TB-长条形', '长条形', 'TB', 1649, '["窄长形"]', '长度显著大于宽度，主体沿同一轴延伸。', 'active', '长条形', '[]', '94286b664e93bc2c2c117dc62787eaad'),
('six_dim_A', 'TB-半岛端头', '半岛端头', 'TB', 1650, '["半岛式端部"]', '一端接主体，另一端凸出且多侧可接近。', 'active', '半岛端头', '[]', '94286b664e93bc2c2c117dc62787eaad'),
('six_dim_B', 'TB-高位台面', '高位台面', 'TB', 1651, '["高台面"]', '工作区台面明显高于配套主面，独立高桌查尺寸。', 'active', '高位台面', '[]', '849236312b1e45d7ad562381aadb258d'),
('six_dim_B', 'TB-拼接副台', '拼接副台', 'TB', 1652, '["拼接附台"]', '次级台面接入主台边缘形成附加工作区。', 'active', '拼接副台', '[]', '849236312b1e45d7ad562381aadb258d'),
('six_dim_C', 'TB-站靠边', '站靠边', 'TB', 1653, '["倚靠台沿"]', '台边预留身体贴近的位置，边下有站立净空。仅台面较高不够。', 'active', '站靠边', '[]', '58c77cd8b50faccd78ccf53d9269ea10'),
('six_dim_C', 'TB-墙面接边', '墙面接边', 'TB', 1654, '["贴墙接边"]', '一侧边缘与墙接合，是否锚固另核。', 'active', '墙面接边', '[]', '58c77cd8b50faccd78ccf53d9269ea10'),
('six_dim_C', 'TB-拼桌连接扣', '拼桌连接扣', 'TB', 1655, '["并桌扣具","横向连接扣"]', '相邻台面下方有锁紧拼缝的连接扣。', 'active', '拼桌连接扣', '[]', '58c77cd8b50faccd78ccf53d9269ea10'),
('six_dim_D', 'TB-中央柱底座', '中央柱底座', 'TB', 1656, '["中柱支撑","单柱式底座"]', '单根中柱承托桌面，若下接完整圆盘可进一步选择单柱圆盘底座。', 'active', '中央柱底座', '[]', '78b2302495b2614234a7961f7c7f62a6'),
('six_dim_D', 'TB-四直腿', '四直腿', 'TB', 1657, '["四直脚","四根直腿"]', '四条近竖直的腿各自落地。', 'active', '四直腿', '[]', '78b2302495b2614234a7961f7c7f62a6'),
('six_dim_D', 'TB-框架脚', '框架脚', 'TB', 1658, '["框式桌脚"]', '支腿与横杆连成整框，区别单独四脚。', 'active', '框架脚', '[]', '78b2302495b2614234a7961f7c7f62a6'),
('six_dim_D', 'TB-落地箱体', '落地箱体', 'TB', 1659, '["箱式落地支撑"]', '箱体下沿直接接地承担载荷，无明显独立腿。', 'active', '落地箱体', '[]', '78b2302495b2614234a7961f7c7f62a6'),
('six_dim_F', 'TB-供电', '供电', 'TB', 1660, '["电源输出"]', '有电源输出给外部用电设备，充电协议另核。', 'active', '供电', '[]', 'de92acad2a2fdbabb049c267b033742d'),
('six_dim_F', 'TB-轮式移位', '轮式移位', 'TB', 1661, '[]', '与「滚轮」合并。底部可见脚轮/万向轮。', 'disabled', '轮式移位', '[]', 'de92acad2a2fdbabb049c267b033742d'),
('six_dim_F', 'TB-可拼接', '可拼接', 'TB', 1662, '["可拼组"]', '有相容的边或接口可与另一件拼组。', 'active', '可拼接', '[]', 'de92acad2a2fdbabb049c267b033742d'),
('six_dim_F', 'TB-脚踏', '脚踏', 'TB', 1663, '["搁脚件"]', '桌下有供坐者搁脚的横杆或板面，区别仅用于加固的横撑。', 'active', '脚踏', '[]', 'de92acad2a2fdbabb049c267b033742d'),
('six_dim_A', 'OF-弧形', '弧形', 'OF', 1664, '["弧线形","圆弧型"]', '主轮廓连续向同一侧弯曲，无折角。', 'active', '弧形', '[]', '42b4cd49efea6b160a7edc25ccfa04b9'),
('six_dim_A', 'OF-圆弧围合', '圆弧围合', 'OF', 1665, '["弧面环围"]', '面客侧沿弧线环绕操作区，两端向内回转，区别单段弧形前缘。', 'active', '圆弧围合', '[]', '42b4cd49efea6b160a7edc25ccfa04b9'),
('six_dim_B', 'OF-双高低服务面', '双高低服务面', 'OF', 1666, '["高低接待面"]', '面客一侧同时有两个服务标高。', 'active', '双高低服务面', '[]', '8af10b45b1810fe969005549f7a0010f'),
('six_dim_B', 'OF-低位服务面', '低位服务面', 'OF', 1667, '["低位接待段"]', '面客台有明显降低的服务区。', 'active', '低位服务面', '[]', '8af10b45b1810fe969005549f7a0010f'),
('six_dim_B', 'OF-整块操作面', '整块操作面', 'OF', 1668, '["整板操作台"]', '操作区为整块连续板，没有分段接缝。', 'active', '整块操作面', '[]', '8af10b45b1810fe969005549f7a0010f'),
('six_dim_B', 'OF-后台内嵌面', '后台内嵌面', 'OF', 1669, '["内侧操作台"]', '接待人员工作板嵌在面客挡板以内。', 'active', '后台内嵌面', '[]', '8af10b45b1810fe969005549f7a0010f'),
('six_dim_C', 'OF-前挡面', '前挡面', 'OF', 1670, '["接待台前板"]', '朝访客一面有连续遮挡面，区别工作侧腿挡。', 'active', '前挡面', '[]', '1feee4ff90c04f8d77d5774f571b801e'),
('six_dim_C', 'OF-侧返台', '侧返台', 'OF', 1671, '["侧向返台"]', '接待台一端向操作侧折回形成侧台。', 'active', '侧返台', '[]', '1feee4ff90c04f8d77d5774f571b801e'),
('six_dim_C', 'OF-入口端', '入口端', 'OF', 1672, '["通行端口"]', '柜台一端留有进入工作区的通行口，左右方向按面客侧观察。', 'active', '入口端', '[]', '1feee4ff90c04f8d77d5774f571b801e'),
('six_dim_C', 'OF-设备开口', '侧板设备开口', 'OF', 1673, '["柜台侧开孔"]', '柜台侧面或挡板留有接入设备的开口，区别台面嵌装孔。', 'active', '设备开口', '[]', '1feee4ff90c04f8d77d5774f571b801e'),
('six_dim_C', 'OF-拼接外角', '拼接外角', 'OF', 1674, '["外转角拼件"]', '两个台段拼接形成外凸角，记录夹角。', 'active', '拼接外角', '[]', '1feee4ff90c04f8d77d5774f571b801e'),
('six_dim_D', 'OF-落地箱体', '落地箱体', 'OF', 1675, '[]', '与「箱式落地」合并。箱体底部连续接地并传递载荷，未露出独立支腿。', 'disabled', '落地箱体', '[]', 'f9786d5fbfea2baaded95c920af792de'),
('six_dim_D', 'OF-踢脚内收', '踢脚内收', 'OF', 1676, '["内缩踢脚"]', '踢脚板相对柜面向内退让，底部形成凹位。', 'active', '踢脚内收', '[]', 'f872ed791e16f2b9c3a0533ff8e4a63b'),
('six_dim_D', 'OF-可调地脚', '可调地脚', 'OF', 1677, '["调平脚","可调脚垫"]', '脚端可微调高低以补偿不平地面。', 'active', '可调地脚', '[]', '5596f6f1eceb5c63826882b222306bb9'),
('six_dim_D', 'OF-独立柜体承重', '独立柜体承重', 'OF', 1678, '[]', '与「柜体承重」合并。柜顶接触主台面并分担重量，区别可推走的柜。', 'disabled', '独立柜体承重', '[]', 'dc93150988a076fb4d410870d16bb657'),
('six_dim_F', 'OF-嵌入照明', '嵌入照明', 'OF', 1679, '["内嵌灯"]', '发光组件嵌入台体、挡板或凹槽中。', 'active', '嵌入照明', '[]', '8aae8f89fa950e6fd35e80f370b3639e'),
('six_dim_F', 'OF-检修', '检修', 'OF', 1680, '["检修通道"]', '有专供维护人员打开的盖板或可拆面板，能直接触达内部部件。', 'active', '检修', '[]', 'c28710b34dd4aefab0a1c54de660fbc9'),
('six_dim_A', 'OF-前宽后窄', '屏幕端宽桌形', 'OF', 1681, '["屏幕端加宽"]', '以屏幕端为前端，面向屏幕的一端更宽，沿桌长向后收窄。', 'active', '前宽后窄', '[]', '17293fa337b99e53814d1318d47acecb'),
('six_dim_B', 'OF-连续工作面', '连续工作面', 'OF', 1682, '["通长操作台"]', '相邻工作位可沿同一平面连续使用，可有拼缝。', 'active', '连续工作面', '[]', '3e7a5e11d893f282474cbf9fd48b11ad'),
('six_dim_B', 'OF-摄像端设备面', '摄像端设备面', 'OF', 1683, '["摄像设备端台"]', '摄像设备所在端有独立安装或放置平面。', 'active', '摄像端设备面', '[]', '3e7a5e11d893f282474cbf9fd48b11ad'),
('six_dim_B', 'OF-设备嵌入口', '设备嵌入口', 'OF', 1684, '["设备嵌孔"]', '台面开口与设备外廓相配，用于嵌装。', 'active', '设备嵌入口', '[]', '3e7a5e11d893f282474cbf9fd48b11ad'),
('six_dim_C', 'OF-双侧走线口', '双侧走线口', 'OF', 1685, '["两侧出线孔"]', '左右两边各有出线位置，区别同侧双孔。', 'active', '双侧走线口', '[]', '9f428ca06a61ab5aea9f2887ceebb81b'),
('six_dim_C', 'OF-显示器挂接', '显示器挂接', 'OF', 1686, '["屏幕挂接"]', '显示器背部与挂架扣合或螺接，规格另核。', 'active', '显示器挂接', '[]', '6b3ce69e4d613a7240d9a1aa4ec37bdf'),
('six_dim_C', 'OF-拼接端屏', '拼接端屏', 'OF', 1687, '["拼装端屏"]', '端部屏板通过接口与相邻单元拼合。', 'active', '拼接端屏', '[]', '9f428ca06a61ab5aea9f2887ceebb81b'),
('six_dim_D', 'OF-壁挂配套', '配套显示壁架', 'OF', 1688, '["配套壁架"]', '显示设备由配套墙架承托，桌架独立支撑工作面。', 'active', '壁挂配套', '[]', '92e5256e7f9c1bba564c36686208b374'),
('six_dim_F', 'OF-视频接入', '视频接入', 'OF', 1689, '["视频输入"]', '有视频信号输入或连接能力，按端口规格确认。', 'active', '视频接入', '[]', '16b7b77307c3169ee4e1c4fa760126e4'),
('six_dim_A', 'OF-连排单格', '连排单格', 'OF', 1690, '["连排分格"]', '同一长排按侧隔板分成相邻独立单元。', 'active', '连排单格', '[]', 'e910a02a88990f753c9ab4ddba49fb2a'),
('six_dim_B', 'OF-独立工作面', '独立工作面', 'OF', 1691, '["分席桌面"]', '每个工位都有独立边界的工作板。', 'active', '独立工作面', '[]', '82a76a8062d4d52439fd52a5ed2c4933'),
('six_dim_C', 'OF-高背围屏', '高背围屏', 'OF', 1692, '["高位围屏"]', '屏体从身后向侧面包围并高过工作区。', 'active', '高背围屏', '[]', '212602a94e62fb4c0572ae620b9b91bf'),
('six_dim_C', 'OF-桌灯接口', '桌灯接口', 'OF', 1693, '["灯具安装位"]', '桌边有与灯座配合的孔位或卡槽，普通走线缺口不算。', 'active', '桌灯接口', '[]', '212602a94e62fb4c0572ae620b9b91bf'),
('six_dim_D', 'OF-墙面托臂', '墙面托臂', 'OF', 1694, '["壁装承托臂"]', '墙侧固定臂向外挑出支承台面。', 'active', '墙面托臂', '[]', '26f0607c3a0885659ae8a4b3c7508a7a'),
('six_dim_F', 'OF-照明', '照明', 'OF', 1695, '["带灯"]', '配有实际发光组件，核对照明部位。', 'active', '照明', '[]', 'fb4cae7a002ae18b2542d4a03a0fc02d'),
('six_dim_A', 'OF-连续弧形', '连续弧形', 'OF', 1696, '["连弧台组"]', '多段操作台连续转弯，段间无明显折点。', 'active', '连续弧形', '[]', '0946f0ce5f72e21208b39198dd068bb0'),
('six_dim_A', 'OF-折线连续组', '折线连续组', 'OF', 1697, '["多折线台组"]', '多个直段以不同角度连续转折，区别平滑弧线。', 'active', '折线连续组', '[]', '0946f0ce5f72e21208b39198dd068bb0'),
('six_dim_B', 'OF-分层设备台面', '分层设备台面', 'OF', 1698, '["分级设备台"]', '设备承放区分别位于不同标高。', 'active', '分层设备台面', '[]', '4a653542de97f7e7141e3a2742db569b'),
('six_dim_B', 'OF-操作面', '主操作台面', 'OF', 1699, '["主操作板"]', '操作者能直接使用的主台板，区别后方加高的设备搁板。', 'active', '操作面', '[]', '4a653542de97f7e7141e3a2742db569b'),
('six_dim_B', 'OF-设备开口', '台面设备开口', 'OF', 1700, '["操作面设备孔"]', '工作板上留出与设备外形相配的安装开口，区别普通过线孔。', 'active', '设备开口', '[]', '4a653542de97f7e7141e3a2742db569b'),
('six_dim_B', 'OF-升降主面', '升降主面', 'OF', 1701, '["升降工作板"]', '主操作面可沿竖向调位，区别只升显示器。', 'active', '升降主面', '[]', '4a653542de97f7e7141e3a2742db569b'),
('six_dim_C', 'OF-后开检修', '后开检修', 'OF', 1702, '["后置检修门"]', '从背侧开启维护盖板或门。', 'active', '后开检修', '[]', '8ef928fd4b4b48f122584140cdab150e'),
('six_dim_C', 'OF-柜侧连接', '柜侧连接', 'OF', 1703, '["侧板联接"]', '连接件设置在柜体侧板与相邻台架之间。', 'active', '柜侧连接', '[]', '8ef928fd4b4b48f122584140cdab150e'),
('six_dim_C', 'OF-拼接端头', '拼接端头', 'OF', 1704, '["续拼端头"]', '末端可与下一操作台段对位拼接。', 'active', '拼接端头', '[]', '8ef928fd4b4b48f122584140cdab150e'),
('six_dim_D', 'OF-机架承重', '机架承重', 'OF', 1705, '["机架支承"]', '设备框架直接承载操作面或设备层。', 'active', '机架承重', '[]', 'f7ecba73308407f58a60fd33e599e2f0'),
('six_dim_D', 'OF-升降立柱', '升降立柱', 'OF', 1706, '["伸缩支柱"]', '主支柱由可相对伸缩的套管构成，只有线缆盖板或装饰套不算。', 'active', '升降立柱', '[]', 'f7ecba73308407f58a60fd33e599e2f0'),
('six_dim_F', 'OF-走线', '走线', 'OF', 1707, '["布线通道"]', '主体内有连续布线路径，区别单一穿孔。', 'active', '走线', '[]', 'c486bb77c1bf70a07f83a62ca1263fd6'),
('six_dim_F', 'OF-散热', '散热', 'OF', 1708, '["散热结构"]', '有通风道、散热片或风扇等散热结构，性能查资料。', 'active', '散热', '[]', 'c486bb77c1bf70a07f83a62ca1263fd6'),
('six_dim_F', 'OF-设备升降', '设备升降', 'OF', 1709, '["设备调高"]', '升降机构带动屏幕等设备，区别整桌升降。', 'active', '设备升降', '[]', 'c486bb77c1bf70a07f83a62ca1263fd6'),
('six_dim_A', 'OF-长凳围桌', '长凳围桌', 'OF', 1710, '["条凳围桌"]', '连续长凳沿桌边排列，确认是否与桌共架。', 'active', '长凳围桌', '[]', 'e7c5abb07ebbe077cfb4497adb913e0b'),
('six_dim_A', 'OF-圆桌连凳', '圆桌连凳', 'OF', 1711, '["圆台连座"]', '圆台面外围的座位用支架连到桌体。', 'active', '圆桌连凳', '[]', 'e7c5abb07ebbe077cfb4497adb913e0b'),
('six_dim_A', 'OF-并列连体', '并列连体', 'OF', 1712, '["平行连座"]', '座凳与台面平行排布并共用连接框架。', 'active', '并列连体', '[]', 'e7c5abb07ebbe077cfb4497adb913e0b'),
('six_dim_A', 'OF-车架折叠', '车架折叠', 'OF', 1713, '[]', '整组框架可收起，改用车架折收和实际桌凳轮廓。', 'disabled', '车架折叠', '[]', 'e7c5abb07ebbe077cfb4497adb913e0b'),
('six_dim_B', 'OF-连体坐板', '连体坐板', 'OF', 1714, '["连体凳面"]', '坐板与桌体共架，位置随框架固定。', 'active', '连体坐板', '[]', '25839b60b9f06aae54cbc02458ba0af3'),
('six_dim_C', 'OF-连体坐凳支架', '连体坐凳支架', 'OF', 1715, '["桌凳连架"]', '凳座通过支架接入桌架，区别并摆的独立座凳。', 'active', '连体坐凳支架', '[]', 'b0cc389067fe93553a8cc6f01fe03110'),
('six_dim_C', 'OF-凳桌联动铰链', '凳桌联动铰链', 'OF', 1716, '["桌凳联动合页"]', '铰链使桌与凳在收合时同步转动。', 'active', '凳桌联动铰链', '[]', 'b0cc389067fe93553a8cc6f01fe03110'),
('six_dim_D', 'OF-跨梁承重', '跨梁承重', 'OF', 1717, '["跨接梁支承"]', '横梁跨过两支点，承接中部载荷。', 'active', '跨梁承重', '[]', '7fe8bd9e83ba64b49747939f544b1216'),
('six_dim_D', 'OF-固定连凳底座', '固定连凳底座', 'OF', 1718, '["桌凳共底架"]', '桌柱和凳腿固定在同一套底架上。', 'active', '固定连凳底座', '[]', '7fe8bd9e83ba64b49747939f544b1216'),
('six_dim_F', 'OF-整组折叠', '整组折叠', 'OF', 1719, '["整体折收"]', '桌面与座架一起折成收纳状态，区别只折桌板。', 'active', '整组折叠', '[]', 'b779d7116ae8ef69a8e11f18967925cb'),
('six_dim_F', 'OF-座位翻转', '座位翻转', 'OF', 1720, '["翻座"]', '坐面绕轴翻至竖起或收纳位置。', 'active', '座位翻转', '[]', 'b779d7116ae8ef69a8e11f18967925cb'),
('six_dim_F', 'OF-收纳锁定', '收纳锁定', 'OF', 1721, '["折收锁扣"]', '收起后有锁扣保持闭合，区别使用时锁止。', 'active', '收纳锁定', '[]', 'b779d7116ae8ef69a8e11f18967925cb'),
('six_dim_A', 'DT-长凳围桌', '长凳围桌', 'DT', 1722, '["条凳围桌"]', '连续长凳沿桌边排列，确认是否与桌共架。', 'active', '长凳围桌', '[]', 'e7c5abb07ebbe077cfb4497adb913e0b'),
('six_dim_A', 'DT-圆桌连凳', '圆桌连凳', 'DT', 1723, '["圆台连座"]', '圆台面外围的座位用支架连到桌体。', 'active', '圆桌连凳', '[]', 'e7c5abb07ebbe077cfb4497adb913e0b'),
('six_dim_A', 'DT-并列连体', '并列连体', 'DT', 1724, '["平行连座"]', '座凳与台面平行排布并共用连接框架。', 'active', '并列连体', '[]', 'e7c5abb07ebbe077cfb4497adb913e0b'),
('six_dim_A', 'DT-车架折叠', '车架折叠', 'DT', 1725, '[]', '带轮桌架能折合，功能选车架折收，主形按桌凳展开状态判断。', 'disabled', '车架折叠', '[]', 'e7c5abb07ebbe077cfb4497adb913e0b'),
('six_dim_B', 'DT-整块台面', '整块台面', 'DT', 1726, '["一片式台面"]', '主使用面连续完整，无独立拼接段。材质层压另计。', 'active', '整块台面', '[]', '25839b60b9f06aae54cbc02458ba0af3'),
('six_dim_B', 'DT-分片台面', '分片台面', 'DT', 1727, '["分段桌面"]', '主面由可辨认的独立板块组成，区别装饰分缝。', 'active', '分片台面', '[]', '25839b60b9f06aae54cbc02458ba0af3'),
('six_dim_B', 'DT-连体坐板', '连体坐板', 'DT', 1728, '["连体凳面"]', '坐板与桌体共架，位置随框架固定。', 'active', '连体坐板', '[]', '25839b60b9f06aae54cbc02458ba0af3'),
('six_dim_C', 'DT-连体坐凳支架', '连体坐凳支架', 'DT', 1729, '[]', '与「连体凳支架」合并。刚性支架同时连接座凳和桌体，两者不能单独移位。', 'disabled', '连体坐凳支架', '[]', 'b0cc389067fe93553a8cc6f01fe03110'),
('six_dim_C', 'DT-凳桌联动铰链', '凳桌联动铰链', 'DT', 1730, '["桌凳联动合页"]', '铰链使桌与凳在收合时同步转动。', 'active', '凳桌联动铰链', '[]', 'b0cc389067fe93553a8cc6f01fe03110'),
('six_dim_D', 'DT-跨梁承重', '跨梁承重', 'DT', 1731, '["跨接梁支承"]', '横梁跨过两支点，承接中部载荷。', 'active', '跨梁承重', '[]', '7fe8bd9e83ba64b49747939f544b1216'),
('six_dim_D', 'DT-折叠交叉架', '折叠交叉架', 'DT', 1732, '["X形折架","交叉折叠架"]', '两组斜杆交叉，交点可转动收合。', 'active', '折叠交叉架', '[]', '7fe8bd9e83ba64b49747939f544b1216'),
('six_dim_D', 'DT-脚轮框架', '脚轮框架', 'DT', 1733, '["带轮底架","脚轮底架"]', '承重框架下直接装轮，核对轮位。', 'active', '脚轮框架', '[]', '7fe8bd9e83ba64b49747939f544b1216'),
('six_dim_F', 'DT-整组折叠', '整组折叠', 'DT', 1734, '["整体折收"]', '桌面与座架一起折成收纳状态，区别只折桌板。', 'active', '整组折叠', '[]', 'b779d7116ae8ef69a8e11f18967925cb'),
('six_dim_F', 'DT-座位翻转', '座位翻转', 'DT', 1735, '["翻座"]', '坐面绕轴翻至竖起或收纳位置。', 'active', '座位翻转', '[]', 'b779d7116ae8ef69a8e11f18967925cb'),
('six_dim_F', 'DT-移动', '移动', 'DT', 1736, '["可移动"]', '桌凳能整组改变位置，区别仅移动桌腿或滑动台面。已知脚轮时可选带滚轮。', 'active', '移动', '[]', 'b779d7116ae8ef69a8e11f18967925cb'),
('six_dim_F', 'DT-收纳锁定', '收纳锁定', 'DT', 1737, '["折收锁扣"]', '收起后有锁扣保持闭合，区别使用时锁止。', 'active', '收纳锁定', '[]', 'b779d7116ae8ef69a8e11f18967925cb'),
('six_dim_A', 'OF-常规单座', '开放式单座', 'OF', 1738, '["开放单座","敞开式单座"]', '坐板左右敞开，背部不连续向前包围髋部。独立扶手不影响判断。', 'active', '常规单座', '[]', '585833621a52798cfa4ec58c73ba3acc'),
('six_dim_A', 'OF-斗式包围座', '斗式包围座', 'OF', 1739, '["桶形座","斗形座","包围式坐壳"]', '靠背向两侧连续前伸，围住髋部，前方敞开。仅两根独立扶手不算。', 'active', '斗式包围座', '[]', '585833621a52798cfa4ec58c73ba3acc'),
('six_dim_A', 'OF-分体独立背', '分体独立背', 'OF', 1740, '[]', '背板与坐板独立安装，背部构造归主面，主形优先看坐面。', 'disabled', '分体独立背', '[]', 'd412afacb0427aeb6b8e70bb6b1734ea'),
('six_dim_A', 'OF-马鞍座', '马鞍座', 'OF', 1741, '["鞍形座","马鞍形坐面","鞍座"]', '座面中部隆起，两侧向大腿内侧下斜，形成跨坐区。普通凹面坐垫不算。', 'active', '马鞍座', '["鞍形座"]', '0ffa413440a68034b7624f2b9e1784ea'),
('six_dim_B', 'OF-张拉网背', '张拉网背', 'OF', 1742, '["绷网靠背","张紧网背"]', '网布绷在背框之间直接承托背部，区别贴在实心背板上的网状面料。', 'active', '张拉网背', '[]', '275022c11f5c3b2c148e70b15c597d7c'),
('six_dim_B', 'OF-一体壳背', '一体壳背', 'OF', 1743, '["一体壳靠背"]', '整片壳体从腰部延伸至背部，中间不分段。硬度和软垫覆盖另判。', 'active', '一体壳背', '[]', '32623ee09a419734192ae95bea80aaaa'),
('six_dim_B', 'OF-分体腰背', '分体腰背', 'OF', 1744, '["腰背分离"]', '腰托与上背支撑之间有独立分界。', 'active', '分体腰背', '[]', '91d486d93ca6edd9a4afedf68891b99c'),
('six_dim_B', 'OF-可调高背', '高度可调高背', 'OF', 1745, '["升降高靠背"]', '背板上缘超过肩部且能上下移动。仅头枕伸缩或靠背可后仰不算。', 'active', '可调高背', '[]', '91d486d93ca6edd9a4afedf68891b99c'),
('six_dim_C', 'OF-无扶手', '无扶手', 'OF', 1746, '["无扶","无臂"]', '两边均无承托前臂的构件，遮挡时留空。', 'active', '无扶手', '[]', 'd6b35956061c83fd120bb9872f3b1360'),
('six_dim_C', 'OF-固定扶手', '固定扶手', 'OF', 1747, '["固定式扶手","不可调扶手"]', '扶手与座架固定，无可调关节，需核对型号。', 'active', '固定扶手', '[]', 'd6b35956061c83fd120bb9872f3b1360'),
('six_dim_C', 'OF-升降扶手', '升降扶手', 'OF', 1748, '["可升降扶手","上下调节扶手"]', '扶手上托面可上下调位，区别整椅升降。', 'active', '升降扶手', '[]', '05bf28d1ddd0bbd51cb4c687da005fc2'),
('six_dim_C', 'OF-翻转扶手', '翻转扶手', 'OF', 1749, '["上翻扶手","可翻扶手"]', '扶手绕支点翻起让出进出通道。', 'active', '翻转扶手', '[]', '05bf28d1ddd0bbd51cb4c687da005fc2'),
('six_dim_C', 'OF-可调扶手', '多向可调扶手', 'OF', 1750, '["多向活动扶手"]', '能调角度、横向位置或前后距离。若仅能升降，选升降扶手。', 'active', '可调扶手', '[]', '1ac718ed9675b44499e762ce33711fc0'),
('six_dim_D', 'OF-五星滚轮', '五星滚轮', 'OF', 1751, '["五星脚轮底座","五爪带轮脚"]', '中心向外伸出五条辐脚，五个末端都装滚轮。固定脚垫另选。', 'active', '五星滚轮', '[]', '73a05ef76ed95bde2634e8a83d7b4def'),
('six_dim_D', 'OF-五星固定脚垫', '五星固定脚垫', 'OF', 1752, '["五星固定脚"]', '五条辐脚末端均为不滚动的脚垫，区别脚轮带刹车。', 'active', '五星固定脚垫', '[]', 'e06106f22c5a602957ff9ed6f5146642'),
('six_dim_D', 'OF-圆盘转座', '圆盘转座', 'OF', 1753, '["圆底旋转座","转盘底座"]', '圆形底盘上有可转向座架，区别普通圆盘支承。', 'active', '圆盘转座', '[]', 'e06106f22c5a602957ff9ed6f5146642'),
('six_dim_F', 'OF-座深调节', '座深调节', 'OF', 1754, '["坐深调节","座深可调"]', '座面相对靠背前后位移，改变有效坐深。', 'active', '座深调节', '[]', '7c998eb2cd1e0f3c2686ed415128fc90'),
('six_dim_F', 'OF-后仰锁定', '后仰锁定', 'OF', 1755, '["倾仰锁止"]', '后仰到指定角度能锁定，区别仅有阻力调节。', 'active', '后仰锁定', '[]', '87402484f14cfe63c851745861fdc064'),
('six_dim_F', 'OF-座高调节', '座高调节', 'OF', 1756, '["坐高调节","坐高升降","座高升降","座高可调"]', '坐面可相对地面上下调位，只有脚踏或靠背升降不算。', 'active', '座高调节', '[]', '7c998eb2cd1e0f3c2686ed415128fc90'),
('six_dim_F', 'OF-前倾', '前倾', 'OF', 1757, '["坐面前倾"]', '椅座支持向前倾转，需确认可活动，区别固定站靠姿态。', 'active', '前倾', '[]', '7c998eb2cd1e0f3c2686ed415128fc90'),
('six_dim_A', 'OF-高背包围座', '高背包围座', 'OF', 1758, '["高背围合座"]', '靠背高过肩区且两侧向前延伸，形成上身包围。', 'active', '高背包围座', '[]', '8f32e38a26b7d07071a71c64e6b4561a'),
('six_dim_A', 'OF-方形厚座', '方形厚座', 'OF', 1759, '["厚方座"]', '坐箱四面平直，厚实的坐垫与下方座框形成明显方块轮廓。', 'active', '方形厚座', '[]', '8f32e38a26b7d07071a71c64e6b4561a'),
('six_dim_A', 'OF-翼式包围座', '翼式包围座', 'OF', 1760, '["翼背座"]', '靠背上段向两侧伸出独立翼片包住肩侧。', 'active', '翼式包围座', '[]', '8f32e38a26b7d07071a71c64e6b4561a'),
('six_dim_A', 'OF-流线一体座', '流线一体座', 'OF', 1761, '["连体曲线座"]', '侧看座面到靠背连续转折，外壳无明显拼断。', 'active', '流线一体座', '[]', '8f32e38a26b7d07071a71c64e6b4561a'),
('six_dim_B', 'OF-整体软包', '整体软包', 'OF', 1762, '["整面软包"]', '连续软包覆盖主承靠面，无独立垫块。', 'active', '整体软包', '[]', '4d681e24d5a4f304fd4c5a1818aa2eb3'),
('six_dim_B', 'OF-分块软包', '分块软包', 'OF', 1763, '["分段软垫"]', '多块独立软垫分区排列，区别单面绗线。', 'active', '分块软包', '[]', '4d681e24d5a4f304fd4c5a1818aa2eb3'),
('six_dim_B', 'OF-头颈分段背', '头颈分段背', 'OF', 1764, '["头背分段"]', '头颈支承段与背面之间有明确接缝。', 'active', '头颈分段背', '[]', '4d681e24d5a4f304fd4c5a1818aa2eb3'),
('six_dim_B', 'OF-薄壳背', '薄壳背', 'OF', 1765, '["薄壳靠背"]', '背板为薄壁曲面壳，是否加软垫另记。', 'active', '薄壳背', '[]', '4d681e24d5a4f304fd4c5a1818aa2eb3'),
('six_dim_C', 'OF-全包扶手', '全包覆扶手', 'OF', 1766, '["全软包扶手"]', '扶手顶面与两侧均有连续包覆层，支架藏于包覆层内。', 'active', '全包扶手', '[]', '304029cd1b916d3b573db6cab8ec2a2f'),
('six_dim_C', 'OF-外露扶手', '外露框架扶手', 'OF', 1767, '["明架扶手"]', '扶手承力杆或框架露在软包外，区别仅扶手顶垫外露。', 'active', '外露扶手', '[]', '304029cd1b916d3b573db6cab8ec2a2f'),
('six_dim_C', 'OF-环形扶手', '环形扶手', 'OF', 1768, '["闭环扶手"]', '扶手支杆首尾连接成闭环，区别单杆挑臂。', 'active', '环形扶手', '[]', '304029cd1b916d3b573db6cab8ec2a2f'),
('six_dim_C', 'OF-外露侧翼', '外露侧翼', 'OF', 1769, '["外伸翼片"]', '背部两侧翼片独立向外伸出，区别独立扶手。', 'active', '外露侧翼', '[]', '304029cd1b916d3b573db6cab8ec2a2f'),
('six_dim_F', 'OF-联动倾仰', '联动倾仰', 'OF', 1770, '["同步倾仰","座背联动"]', '靠背后仰时座盘按机构关系同步运动。', 'active', '联动倾仰', '[]', '8675b50a2a971a394f9bbf3822832345'),
('six_dim_F', 'OF-旋转', '旋转', 'OF', 1771, '["可转动","回转"]', '部件绕支点转动，分别核对底盘转向、屏面转动和托架收回。', 'active', '旋转', '[]', '4c6298442006c02501c5a973c7ba36b3'),
('six_dim_A', 'OF-轻薄壳座', '轻薄壳座', 'OF', 1772, '["薄壳座椅"]', '座背边缘薄，壳面连续弯曲，区别厚软包。', 'active', '轻薄壳座', '[]', '3a222c555c62d35906e0749b7ecda74a'),
('six_dim_A', 'OF-长条排座', '长条排座', 'OF', 1773, '["条形排椅"]', '多席沿一条长轴排列，查共梁或连体座板。', 'active', '长条排座', '[]', '3a222c555c62d35906e0749b7ecda74a'),
('six_dim_B', 'OF-穿孔壳背', '穿孔壳背', 'OF', 1774, '["镂孔壳背"]', '硬壳板身分布穿透孔，区别张紧网布。', 'active', '穿孔壳背', '[]', 'f390d8866ba6cc4965749290905d372f'),
('six_dim_C', 'OF-翻转写字板', '翻转写字板', 'OF', 1775, '["翻折写字板"]', '写字板可绕侧部关节翻到使用位或收起。', 'active', '翻转写字板', '[]', 'ab2e23c5f8dd81b4427d93d4269d752b'),
('six_dim_C', 'OF-排联扣', '排联扣', 'OF', 1776, '["联椅卡扣"]', '邻座通过侧扣锁成连续座列。', 'active', '排联扣', '[]', 'ab2e23c5f8dd81b4427d93d4269d752b'),
('six_dim_C', 'OF-组合挂件', '椅架附件挂件', 'OF', 1777, '["椅架挂件"]', '挂钩或挂片把附属件接到椅架上，区别相邻座位之间的排联扣。', 'active', '组合挂件', '[]', 'ab2e23c5f8dd81b4427d93d4269d752b'),
('six_dim_F', 'OF-叠放', '叠放', 'OF', 1778, '["上下堆叠","垂直叠放","可堆叠"]', '一件放在另一件上方，沿高度方向逐件堆起。', 'active', '叠放', '[]', '81dd45868c7c4a84f2e7e60ffd11e0dd'),
('six_dim_A', 'FS-长条座', '长条座', 'FS', 1779, '["条凳式座面","长凳面","通长座面"]', '连续坐面沿左右方向延伸，横向明显长于坐深。分开的并排单椅不算。', 'active', '长条座', '[]', '88e50dab8d0a8da876a7d9a015ff09d3'),
('six_dim_A', 'FS-低矮躺座', '低矮躺座', 'FS', 1780, '["低位斜躺座","低座躺椅"]', '座位接近地面，靠背明显向后倾，重心后移。仅座面宽或坐垫厚不算。', 'active', '低矮躺座', '[]', '88e50dab8d0a8da876a7d9a015ff09d3'),
('six_dim_A', 'FS-高座单体', '高座单体', 'FS', 1781, '[]', '座位较高且只有一席，无法单凭高度分辨坐面形状。记录实际轮廓和座高。', 'disabled', '高座单体', '[]', '88e50dab8d0a8da876a7d9a015ff09d3'),
('six_dim_B', 'FS-全软包', '全软包', 'FS', 1782, '["整体软包"]', '座、背等主体外表连续覆软垫面料。', 'active', '全软包', '[]', '8e30da6c0ee6d232e5cee0af2487d8ed'),
('six_dim_B', 'FS-写字托面', '写字托面', 'FS', 1783, '["书写板面"]', '座侧小板展开后朝上形成书写面，连接臂与翻转动作另记。', 'active', '写字托面', '[]', '8e30da6c0ee6d232e5cee0af2487d8ed'),
('six_dim_B', 'FS-开放条板', '开放条板', 'FS', 1784, '["间隙条板"]', '若干条板平行承托，条间缝隙贯通。', 'active', '开放条板', '[]', '8e30da6c0ee6d232e5cee0af2487d8ed'),
('six_dim_B', 'FS-薄壳背', '薄壳背', 'FS', 1785, '["薄壳靠背"]', '背板为薄壁曲面壳，边缘能看出薄截面。', 'active', '薄壳背', '[]', '8e30da6c0ee6d232e5cee0af2487d8ed'),
('six_dim_B', 'FS-高围靠背', '高围靠背', 'FS', 1786, '["高围背"]', '高靠背上缘及两翼包住肩颈侧后方。', 'active', '高围靠背', '[]', '8e30da6c0ee6d232e5cee0af2487d8ed'),
('six_dim_C', 'FS-连排扣', '连排扣', 'FS', 1787, '["排椅扣"]', '用卡扣将相邻座椅扣为一排，区别螺栓固定。', 'active', '连排扣', '[]', '041eada4434029eb933914bd7cca94cd'),
('six_dim_C', 'FS-侧置小几', '侧置小几', 'FS', 1788, '["附椅边几"]', '小台面固定在座侧，可随座椅整体移动。', 'active', '侧置小几', '[]', '041eada4434029eb933914bd7cca94cd'),
('six_dim_C', 'FS-扶手', '扶手', 'FS', 1789, '["椅扶手","座侧扶手"]', '座侧有承托前臂的部件，形状和调节方式看不清时选此项。', 'active', '扶手', '[]', '041eada4434029eb933914bd7cca94cd'),
('six_dim_C', 'FS-脚踏环', '脚踏环', 'FS', 1790, '["踏脚圈","脚踏圈","脚圈"]', '座下横向环绕成圈，脚可从多方向踩踏。', 'active', '脚踏环', '[]', '041eada4434029eb933914bd7cca94cd'),
('six_dim_D', 'FS-四直腿', '四直腿', 'FS', 1791, '["四直脚","四根直腿"]', '四条近竖直的腿各自落地。', 'active', '四直腿', '[]', '89e906ff139f21bef7669ba04cd3a5fc'),
('six_dim_D', 'FS-雪橇脚', '雪橇脚', 'FS', 1792, '[]', '与「雪橇底座」合并。金属管沿地面形成前后连续滑橇状底架。', 'disabled', '雪橇脚', '[]', '89e906ff139f21bef7669ba04cd3a5fc'),
('six_dim_D', 'FS-长梁承重', '长梁承重', 'FS', 1793, '["共梁支承"]', '多个座位的荷载集中传给同一根长梁。', 'active', '长梁承重', '[]', '89e906ff139f21bef7669ba04cd3a5fc'),
('six_dim_D', 'FS-圆盘底座', '圆盘底座', 'FS', 1794, '["圆形底盘","盘式底脚"]', '接地面为完整圆盘，无分叉辐脚。中柱、转动机构分别判断。', 'active', '圆盘底座', '[]', '89e906ff139f21bef7669ba04cd3a5fc'),
('six_dim_F', 'FS-移动', '移动', 'FS', 1795, '["可移动"]', '整体可借助轮、滑脚等移位，区分部件滑动。', 'active', '移动', '[]', 'b8b94c191dafb7a0e650ae9abd5a5ae2'),
('six_dim_F', 'FS-升降', '座高调节', 'FS', 1796, '["坐高调节","坐高升降","座高升降","座高可调"]', '坐面高度相对地面可变，区别仅脚踏或扶手升降。', 'active', '升降', '[]', 'b8b94c191dafb7a0e650ae9abd5a5ae2'),
('six_dim_F', 'FS-储物', '储物', 'FS', 1797, '["收纳功能"]', '主体内有专门容纳物品的空间，区别临时搁放。', 'active', '储物', '[]', 'b8b94c191dafb7a0e650ae9abd5a5ae2'),
('six_dim_A', 'BS-斗式包围座', '斗式包围座', 'BS', 1798, '["桶形座","斗形座","斗式一体座"]', '靠背向两侧连续前伸，围住髋部，前方敞开。仅两根独立扶手不算。', 'active', '斗式包围座', '[]', '88e50dab8d0a8da876a7d9a015ff09d3'),
('six_dim_A', 'BS-长条座', '长条座', 'BS', 1799, '["长凳面","横向长坐板","长凳型"]', '一条连续坐板沿左右方向延伸，通常跨越多个站位，区别分立高凳。', 'active', '长条座', '[]', '88e50dab8d0a8da876a7d9a015ff09d3'),
('six_dim_A', 'BS-低矮躺座', '低矮躺座', 'BS', 1800, '[]', '低坐后倾的休闲坐姿，先核实是否属于高座吧椅。', 'disabled', '低矮躺座', '[]', '88e50dab8d0a8da876a7d9a015ff09d3'),
('six_dim_A', 'BS-高座单体', '高座单体', 'BS', 1801, '[]', '独立高脚单席，坐面仍需按实物选择圆形、方形或鞍形。', 'disabled', '高座单体', '[]', '4f30d90e7070fd193c01e8110c9a6a3a'),
('six_dim_B', 'BS-全软包', '全软包', 'BS', 1802, '["整体软包"]', '座、背等主体外表连续覆软垫面料。', 'active', '全软包', '[]', '8e30da6c0ee6d232e5cee0af2487d8ed'),
('six_dim_B', 'BS-写字托面', '写字托面', 'BS', 1803, '["书写板面"]', '座侧小板展开后朝上形成书写面，连接臂与翻转动作另记。', 'active', '写字托面', '[]', '8e30da6c0ee6d232e5cee0af2487d8ed'),
('six_dim_B', 'BS-开放条板', '开放条板', 'BS', 1804, '["间隙条板"]', '若干条板平行承托，条间缝隙贯通。', 'active', '开放条板', '[]', '8e30da6c0ee6d232e5cee0af2487d8ed'),
('six_dim_B', 'BS-薄壳背', '薄壳背', 'BS', 1805, '["薄壳靠背"]', '背板为薄壁曲面壳，边缘能看出薄截面。', 'active', '薄壳背', '[]', '8e30da6c0ee6d232e5cee0af2487d8ed'),
('six_dim_B', 'BS-高围靠背', '高围靠背', 'BS', 1806, '["高围背"]', '高靠背上缘及两翼包住肩颈侧后方。', 'active', '高围靠背', '[]', '8e30da6c0ee6d232e5cee0af2487d8ed'),
('six_dim_C', 'BS-连排扣', '连排扣', 'BS', 1807, '["排椅扣"]', '用卡扣将相邻座椅扣为一排，区别螺栓固定。', 'active', '连排扣', '[]', '041eada4434029eb933914bd7cca94cd'),
('six_dim_C', 'BS-侧置小几', '侧置小几', 'BS', 1808, '["附椅边几"]', '小台面固定在座侧，可随座椅整体移动。', 'active', '侧置小几', '[]', '041eada4434029eb933914bd7cca94cd'),
('six_dim_C', 'BS-扶手', '扶手', 'BS', 1809, '["椅扶手"]', '座侧有承托前臂的部件，形状和调节方式看不清时选此项。', 'active', '扶手', '[]', '83d03c4b52dda2eb8ba541b2cec0e069'),
('six_dim_D', 'BS-中央柱底座', '中央柱底座', 'BS', 1810, '["中柱支撑","单柱式底座"]', '主体荷载经单根居中立柱下传，盘或爪另记。', 'active', '中央柱底座', '[]', '89e906ff139f21bef7669ba04cd3a5fc'),
('six_dim_D', 'BS-四直腿', '四直腿', 'BS', 1811, '["四直脚","四根直腿"]', '四条近竖直的腿各自落地。', 'active', '四直腿', '[]', '89e906ff139f21bef7669ba04cd3a5fc'),
('six_dim_D', 'BS-雪橇脚', '雪橇脚', 'BS', 1812, '[]', '与「雪橇脚底座」合并。钢管弯曲成落地滑橇状连贯底架。', 'disabled', '雪橇脚', '[]', '89e906ff139f21bef7669ba04cd3a5fc'),
('six_dim_D', 'BS-长梁承重', '长梁承重', 'BS', 1813, '["共梁支承"]', '多个座位的荷载集中传给同一根长梁。', 'active', '长梁承重', '[]', '89e906ff139f21bef7669ba04cd3a5fc'),
('six_dim_D', 'BS-圆盘底座', '圆盘底座', 'BS', 1814, '["圆底盘"]', '圆盘直接接地，盘面上方是中柱还是框架另看连接结构。', 'active', '圆盘底座', '[]', '89e906ff139f21bef7669ba04cd3a5fc'),
('six_dim_F', 'BS-移动', '移动', 'BS', 1815, '["可移动"]', '整体可借助轮、滑脚等移位，区分部件滑动。', 'active', '移动', '[]', 'b8b94c191dafb7a0e650ae9abd5a5ae2'),
('six_dim_F', 'BS-储物', '储物', 'BS', 1816, '["收纳功能"]', '主体内有专门容纳物品的空间，区别临时搁放。', 'active', '储物', '[]', 'b8b94c191dafb7a0e650ae9abd5a5ae2'),
('six_dim_A', 'SF-直排', '直排', 'SF', 1817, '[]', '与「一字型」合并。正视呈一条直线，无转角无延伸位。', 'disabled', '直排', '[]', '244473511863623d93274342aae4418d'),
('six_dim_A', 'SF-L形', 'L形', 'SF', 1818, '["L型","L转角","直角转角"]', '两段主体近直角相接，形成一个内角。', 'active', 'L形', '[]', '244473511863623d93274342aae4418d'),
('six_dim_A', 'SF-弧形', '弧形', 'SF', 1819, '["弧线形","圆弧型"]', '主轮廓连续向同一侧弯曲，无折角。', 'active', '弧形', '[]', '244473511863623d93274342aae4418d'),
('six_dim_A', 'SF-双面岛', '双面岛', 'SF', 1820, '[]', '与「双向岛」合并。同一沙发岛两侧座位朝外，共用中部或底架，区别隔桌相向的卡座。', 'disabled', '双面岛', '[]', '244473511863623d93274342aae4418d'),
('six_dim_B', 'SF-连续靠背', '连续靠背', 'SF', 1821, '["连贯式靠背"]', '多个靠背段相接形成不中断的承靠线。', 'active', '连续靠背', '[]', 'cc27658f9b5f2fc84c39546ebcc36bbb'),
('six_dim_C', 'SF-侧置小几', '侧置小几', 'SF', 1822, '["附连边几"]', '小几固定在沙发模块侧部，核对端几与中间几的位置。', 'active', '侧置小几', '[]', '9ce8be53ebf3d07ea959975e903feee9'),
('six_dim_C', 'SF-端挡', '端挡', 'SF', 1823, '["端部挡板"]', '座列终点的侧挡限制物件或坐垫滑出。', 'active', '端挡', '[]', '9ce8be53ebf3d07ea959975e903feee9'),
('six_dim_C', 'SF-中央连接件', '中央连接件', 'SF', 1824, '["中间拼接件"]', '两段主体从中线处由独立配件相接。', 'active', '中央连接件', '[]', '9ce8be53ebf3d07ea959975e903feee9'),
('six_dim_C', 'SF-侧边供电', '侧边供电', 'SF', 1825, '["侧置电源口"]', '沙发侧面设有可用的电源插口，开孔或走线缝本身不算。', 'active', '侧边供电', '[]', '9ce8be53ebf3d07ea959975e903feee9'),
('six_dim_D', 'SF-内收底脚', '内收底脚', 'SF', 1826, '["内缩脚"]', '支脚向主体投影内部退让，边缘形成挑出。', 'active', '内收底脚', '[]', '4f93e5aff86266946a446e9efc52570e'),
('six_dim_D', 'SF-落地箱体', '落地箱体', 'SF', 1827, '["箱式落地支撑"]', '箱体下沿直接接地承担载荷，无明显独立腿。', 'active', '落地箱体', '[]', '4f93e5aff86266946a446e9efc52570e'),
('six_dim_F', 'SF-储物', '储物', 'SF', 1828, '["收纳功能"]', '主体内有专门容纳物品的空间，区别临时搁放。', 'active', '储物', '[]', 'f4b9fc040f5d6b8283b354caae8348d3'),
('six_dim_F', 'SF-置物', '置物', 'SF', 1829, '["搁物"]', '有开放搁板或平台供物件摆放。', 'active', '置物', '[]', 'f4b9fc040f5d6b8283b354caae8348d3'),
('six_dim_F', 'SF-供电', '供电', 'SF', 1830, '["电源输出"]', '有电源输出给外部用电设备，充电协议另核。', 'active', '供电', '[]', 'f4b9fc040f5d6b8283b354caae8348d3'),
('six_dim_F', 'SF-拆洗', '拆洗', 'SF', 1831, '[]', '与「可拆洗套」合并。外套可取下且允许清洗，核对洗标。', 'disabled', '拆洗', '[]', 'f4b9fc040f5d6b8283b354caae8348d3'),
('six_dim_A', 'OF-直排', '直排', 'OF', 1832, '["一字排座"]', '一组坐席沿同一条直线排布，共用座梁另记 D。', 'active', '直排', '[]', '80018f825558fc0b5a95314a79641f52'),
('six_dim_A', 'OF-转角排', '转角排', 'OF', 1833, '["折角排椅"]', '同排坐席在角件处改变方向。', 'active', '转角排', '[]', '80018f825558fc0b5a95314a79641f52'),
('six_dim_A', 'OF-弧形排', '弧形排', 'OF', 1834, '["弧排座","弧线排椅"]', '沿横梁看各座位中心连成弧线，朝向逐席改变。仅靠背弯曲不算。', 'active', '弧形排', '[]', '80018f825558fc0b5a95314a79641f52'),
('six_dim_A', 'OF-背靠背排', '背靠背排', 'OF', 1835, '["背向双排"]', '两排靠背内向相邻，使用者朝外。', 'active', '背靠背排', '[]', '80018f825558fc0b5a95314a79641f52'),
('six_dim_B', 'OF-独立座面', '独立座面', 'OF', 1836, '["分席座板"]', '每席有单独座板，相邻座面之间有断点。', 'active', '独立座面', '[]', 'cb39ea6a1542dbac87538367c9a5e1c1'),
('six_dim_B', 'OF-连续长凳', '连续长凳', 'OF', 1837, '["通长凳面"]', '多席共用通长凳面，无独立座板分隔。', 'active', '连续长凳', '[]', 'cb39ea6a1542dbac87538367c9a5e1c1'),
('six_dim_B', 'OF-软包坐面', '软包坐面', 'OF', 1838, '["软垫座面"]', '坐板上方有包覆面料的软垫层。', 'active', '软包坐面', '[]', '43b192fd89bcb656a56d78dfbe9c7072'),
('six_dim_C', 'OF-共享扶手', '共享扶手', 'OF', 1839, '["座间共用扶手"]', '两个相邻座位共用中间一只扶手。', 'active', '共享扶手', '[]', 'a98e8d61ee5cc6fc3da6f02688d1bd54'),
('six_dim_C', 'OF-端扶手', '端扶手', 'OF', 1840, '["排端扶手"]', '扶手位于整排最外端，区别席间共用件。', 'active', '端扶手', '[]', '5f394cfee44553462ea0336aaa8898f4'),
('six_dim_C', 'OF-侧置小几', '侧置小几', 'OF', 1841, '["附椅边几"]', '小台面固定在座侧，可随座椅整体移动。', 'active', '侧置小几', '[]', '5f394cfee44553462ea0336aaa8898f4'),
('six_dim_C', 'OF-串排连接', '串排连接', 'OF', 1842, '["同排续接"]', '座模块沿同一排依次续接。', 'active', '串排连接', '[]', '5f394cfee44553462ea0336aaa8898f4'),
('six_dim_D', 'OF-横梁落地腿', '横梁落地腿', 'OF', 1843, '["排椅梁腿"]', '落地支腿仅在部分节点支撑通长座梁。', 'active', '横梁落地腿', '[]', '5ae2c67c5f15c7db1d5ce2a62cc68071'),
('six_dim_D', 'OF-地面锚固', '地面锚固', 'OF', 1844, '["地脚锚接","地面固定"]', '底座通过锚栓与地坪固定，需看固定孔位及安装图。配重压地另判。', 'active', '地面锚固', '[]', '06d9be155c6952dcb260d72eec6a2c4d'),
('six_dim_D', 'OF-配重底盘', '配重底盘', 'OF', 1845, '["加重底座"]', '底部用集中自重抵抗偏心，查配重结构。', 'active', '配重底盘', '[]', '2ed0a01f86f08fbc4cb42d56db3fd3a8'),
('six_dim_D', 'OF-壁挂承重', '壁挂承重', 'OF', 1846, '["墙挂支承"]', '主要竖向载荷由墙体承受，区别防倾拉件。', 'active', '壁挂承重', '[]', '5ae2c67c5f15c7db1d5ce2a62cc68071'),
('six_dim_F', 'OF-座面翻起', '座面翻起', 'OF', 1847, '["翻座收起"]', '坐面能绕后部轴翻起，区别整椅折叠。', 'active', '座面翻起', '[]', 'b380b93a1310fbb6b4f2bdf8ae301b8e'),
('six_dim_F', 'OF-扶手快换', '扶手快换', 'OF', 1848, '["扶手快拆换装"]', '扶手总成有快速更换接口，区别只调位置。', 'active', '扶手快换', '[]', 'b380b93a1310fbb6b4f2bdf8ae301b8e'),
('six_dim_F', 'OF-串接扩展', '串接扩展', 'OF', 1849, '["续接加座"]', '可续接座单元延长整排，区别仅临时并放。', 'active', '串接扩展', '[]', 'b380b93a1310fbb6b4f2bdf8ae301b8e'),
('six_dim_F', 'OF-独立检修', '独立检修', 'OF', 1850, '["单元独立维护"]', '单元能在不拆除整组时维护，明确可更换部位。', 'active', '独立检修', '[]', 'a21669dac2cc710aa9503b221f7bb7b2'),
('six_dim_A', 'OF-直线联排', '直线联排', 'OF', 1851, '["直行排座","直排联座"]', '相邻固定席沿同一直线连续排布，核对端部与连接梁。散椅临时排成一行不算。', 'active', '直线联排', '[]', '974ef8926d5d4829f8c2c73a695efbb3'),
('six_dim_A', 'OF-弧线联排', '弧线联排', 'OF', 1852, '["弧形联座"]', '相邻固定席朝向沿弧线渐变。', 'active', '弧线联排', '[]', '974ef8926d5d4829f8c2c73a695efbb3'),
('six_dim_A', 'OF-阶梯布置', '阶梯布置', 'OF', 1853, '[]', '依次升高的是多排座位的场地标高，单席形状与看台总成分别记录。', 'disabled', '阶梯布置', '[]', '974ef8926d5d4829f8c2c73a695efbb3'),
('six_dim_A', 'OF-伸缩看台组', '伸缩看台组', 'OF', 1854, '["可收看台"]', '多层坐席台架可逐层套收，按总成记录轮廓。', 'active', '伸缩看台组', '[]', '974ef8926d5d4829f8c2c73a695efbb3'),
('six_dim_B', 'OF-翻折座面', '翻折座面', 'OF', 1855, '["翻起座板"]', '坐板装有转轴，可翻向靠背收起。', 'active', '翻折座面', '[]', '3c4bc4354c29f137b6ab6379874326c3'),
('six_dim_B', 'OF-固定靠背', '固定靠背', 'OF', 1856, '["定背"]', '靠背与座架刚性连接，确认没有可调转轴。', 'active', '固定靠背', '[]', '3c4bc4354c29f137b6ab6379874326c3'),
('six_dim_B', 'OF-伸缩层台', '伸缩层台', 'OF', 1857, '["伸缩平台"]', '多级平台可相互套入，查总成展开状态。', 'active', '伸缩层台', '[]', '3c4bc4354c29f137b6ab6379874326c3'),
('six_dim_C', 'OF-排间连接', '排间连接', 'OF', 1858, '["排距连接"]', '相邻两排之间有前后连接件，区别排内并接。', 'active', '排间连接', '[]', '03e172bbd870437e7fec2d1a3e726b00'),
('six_dim_C', 'OF-连排端板', '连排端板', 'OF', 1859, '["排端侧板"]', '封住整排座椅最外侧的竖板。', 'active', '连排端板', '[]', '03e172bbd870437e7fec2d1a3e726b00'),
('six_dim_C', 'OF-座位编号板', '座位编号板', 'OF', 1860, '["座号牌"]', '独立小板标明席位号码，区别号码本身。', 'active', '座位编号板', '[]', '03e172bbd870437e7fec2d1a3e726b00'),
('six_dim_D', 'OF-踏步侧装', '踏步侧装', 'OF', 1861, '["台阶侧装"]', '座架固定在台阶竖直侧面，区别水平踏面安装。', 'active', '踏步侧装', '[]', '6a3c208218811028a854501f51ad0ce8'),
('six_dim_D', 'OF-看台伸缩底架', '看台伸缩底架', 'OF', 1862, '["套叠看台架"]', '多层底架前后错高套合，承托可收看台。', 'active', '看台伸缩底架', '[]', '6a3c208218811028a854501f51ad0ce8'),
('six_dim_F', 'OF-座面回弹', '座面回弹', 'OF', 1863, '["座板自复位"]', '离座卸载后坐板自行翻回初始位，区别手动翻起。', 'active', '座面回弹', '[]', 'd80f491ea54a694fd293c7a5dc5b3b8c'),
('six_dim_F', 'OF-整排收拢', '整排收拢', 'OF', 1864, '["整排折收"]', '同排多个座位成组收起，区别单席回弹。', 'active', '整排收拢', '[]', 'd80f491ea54a694fd293c7a5dc5b3b8c'),
('six_dim_F', 'OF-看台伸缩', '看台伸缩', 'OF', 1865, '["看台展收"]', '多级平台前后伸出或套回，区别座面折叠。', 'active', '看台伸缩', '[]', 'd80f491ea54a694fd293c7a5dc5b3b8c'),
('six_dim_F', 'OF-编号', '编号', 'OF', 1866, '["位置编码"]', '有可识别的格位或席位号，区别仅有空号牌。', 'active', '编号', '[]', '8f337589ad7bce11783b6c0096d87950'),
('six_dim_A', 'OF-高座单体', '高座单体', 'OF', 1867, '[]', '高位单席只说明座高与人数，主形改看承托面外缘。', 'disabled', '高座单体', '[]', '8f4dfc2929ab805e38a20daa9164013f'),
('six_dim_A', 'OF-前倾站靠', '前倾站靠', 'OF', 1868, '["站坐倚靠式"]', '小座面前下倾，供半坐半站倚靠，核对使用图。', 'active', '前倾站靠', '[]', '8f4dfc2929ab805e38a20daa9164013f'),
('six_dim_A', 'OF-窄背壳座', '窄背壳座', 'OF', 1869, '["窄靠背壳座"]', '靠背为窄幅曲壳，侧边没有大面积外扩。', 'active', '窄背壳座', '[]', '8f4dfc2929ab805e38a20daa9164013f'),
('six_dim_B', 'OF-无背座面', '无背座面', 'OF', 1870, '["无背坐板"]', '坐面后缘没有竖起的承靠部件，低矮腰托仍算有背。', 'active', '无背座面', '[]', '68d18df65c787ac0e74b79daaa3de2be'),
('six_dim_B', 'OF-低腰靠', '低腰靠', 'OF', 1871, '["低位腰托"]', '靠背上缘在腰部附近结束，肩胛区没有背板支撑。', 'active', '低腰靠', '[]', '68d18df65c787ac0e74b79daaa3de2be'),
('six_dim_B', 'OF-可倾座面', '可倾座面', 'OF', 1872, '["倾角可调坐面"]', '坐面相对支架能改变倾角，区别靠背后仰。', 'active', '可倾座面', '[]', '68d18df65c787ac0e74b79daaa3de2be'),
('six_dim_C', 'OF-脚踏环', '脚踏环', 'OF', 1873, '["踏脚圈","脚踏圈","脚圈"]', '座下横向环绕成圈，脚可从多方向踩踏。', 'active', '脚踏环', '[]', '085f26c50f31801e1a7d258fe01c8fd1'),
('six_dim_C', 'OF-侧把手', '侧把手', 'OF', 1874, '["侧握把"]', '侧面设握持件，确认抓持对象是柜体、座体还是平台。', 'active', '侧把手', '[]', '990bc55942706476af8aa674bdeb0bad'),
('six_dim_D', 'OF-摇摆底盘', '摇摆底盘', 'OF', 1875, '["摇动底座"]', '底盘允许座体向周围倾摆，区别单纯绕轴旋转。', 'active', '摇摆底盘', '[]', '13e4a7e45085ded7efa27d64dd0bafc4'),
('six_dim_F', 'OF-调高', '调高', 'OF', 1876, '[]', '仅说明高度可调，需核实是坐面、椅背、脚踏、扶手还是工作台面。按部件选取对应动作。', 'disabled', '调高', '[]', '4928c6d92d8ebf1a2270e916eb849845'),
('six_dim_F', 'OF-坐站过渡', '坐站过渡', 'OF', 1877, '["坐站切换"]', '可在坐姿与半站倚靠之间变换，查座高和使用图。', 'active', '坐站过渡', '[]', '4928c6d92d8ebf1a2270e916eb849845'),
('six_dim_F', 'OF-脚踏高度可调', '脚踏高度可调', 'OF', 1878, '["踏圈调高"]', '脚踏相对座位的竖向距离可改变。', 'active', '脚踏高度可调', '[]', '4928c6d92d8ebf1a2270e916eb849845'),
('six_dim_A', 'BS-前倾站靠', '前倾站靠', 'BS', 1879, '["站坐倚靠式"]', '小座面前下倾，供半坐半站倚靠，核对使用图。', 'active', '前倾站靠', '[]', '8f4dfc2929ab805e38a20daa9164013f'),
('six_dim_A', 'BS-窄背壳座', '窄背壳座', 'BS', 1880, '["窄靠背壳座"]', '靠背为窄幅曲壳，侧边没有大面积外扩。', 'active', '窄背壳座', '[]', '8f4dfc2929ab805e38a20daa9164013f'),
('six_dim_B', 'BS-无背座面', '无背座面', 'BS', 1881, '[]', '与「无靠背」合并。座面上方完全无竖向支撑结构。', 'disabled', '无背座面', '[]', '68d18df65c787ac0e74b79daaa3de2be'),
('six_dim_B', 'BS-低腰靠', '低腰靠', 'BS', 1882, '[]', '与「腰托低背」合并。低靠背在腰部形成向前托起的弧面。', 'disabled', '低腰靠', '[]', '68d18df65c787ac0e74b79daaa3de2be'),
('six_dim_B', 'BS-可倾座面', '可倾座面', 'BS', 1883, '["倾角可调坐面"]', '坐面相对支架能改变倾角，区别靠背后仰。', 'active', '可倾座面', '[]', '68d18df65c787ac0e74b79daaa3de2be'),
('six_dim_B', 'BS-软包坐面', '软包坐面', 'BS', 1884, '["软垫座面"]', '坐板上方有包覆面料的软垫层。', 'active', '软包坐面', '[]', '68d18df65c787ac0e74b79daaa3de2be'),
('six_dim_C', 'BS-侧把手', '侧把手', 'BS', 1885, '["侧提手"]', '侧面有可抓握的把位，区分扶手和推杆。', 'active', '侧把手', '[]', '085f26c50f31801e1a7d258fe01c8fd1'),
('six_dim_D', 'BS-五星固定脚垫', '五星固定脚垫', 'BS', 1886, '["五星固定脚"]', '五条辐脚末端均为固定脚垫，区别脚轮。', 'active', '五星固定脚垫', '[]', '13e4a7e45085ded7efa27d64dd0bafc4'),
('six_dim_D', 'BS-五星滚轮', '五星滚轮', 'BS', 1887, '["五星脚轮底座","五爪带轮脚"]', '五根支腿从中心放射展开，每个末端装轮。脚垫固定或仅四根支腿另选。', 'active', '五星滚轮', '[]', '13e4a7e45085ded7efa27d64dd0bafc4'),
('six_dim_D', 'BS-圆盘转座', '圆盘转座', 'BS', 1888, '["圆底旋转座","转盘底座","旋转盘底"]', '圆形底盘上有可转向座架，区别普通圆盘支承。', 'active', '圆盘转座', '[]', '13e4a7e45085ded7efa27d64dd0bafc4'),
('six_dim_D', 'BS-摇摆底盘', '摇摆底盘', 'BS', 1889, '["摇动底座"]', '底盘允许座体向周围倾摆，区别单纯绕轴旋转。', 'active', '摇摆底盘', '[]', '13e4a7e45085ded7efa27d64dd0bafc4'),
('six_dim_F', 'BS-调高', '调高', 'BS', 1890, '[]', '与「升降」合并。座面相对地面可上下调位，仅脚圈改变高度不算。', 'disabled', '调高', '[]', '4928c6d92d8ebf1a2270e916eb849845'),
('six_dim_F', 'BS-坐站过渡', '坐站过渡', 'BS', 1891, '["坐站切换"]', '可在坐姿与半站倚靠之间变换，查座高和使用图。', 'active', '坐站过渡', '[]', '4928c6d92d8ebf1a2270e916eb849845'),
('six_dim_A', 'OF-竖高方柜', '竖高方柜', 'OF', 1892, '["高立柜","立式方柜"]', '直角柜身竖向明显高于横向，区别沿墙横向展开的低柜。', 'active', '竖高方柜', '[]', '993cd4b8b3b2e6addd380be270487c41'),
('six_dim_A', 'OF-横向低柜', '横向低柜', 'OF', 1893, '["低横柜","低式方柜","低长柜"]', '柜面横向延伸且高度较低。', 'active', '横向低柜', '[]', '993cd4b8b3b2e6addd380be270487c41'),
('six_dim_A', 'OF-多屉方柜', '多屉方柜', 'OF', 1894, '["方形多屉柜"]', '外廓为方正箱体，前部按多个抽屉纵向叠排，区别多扇柜门。', 'active', '多屉方柜', '[]', '993cd4b8b3b2e6addd380be270487c41'),
('six_dim_A', 'OF-长排组合', '长排组合', 'OF', 1895, '["长列柜组"]', '多个独立文件柜沿同一轴成组排列，柜间有完整竖向分界。', 'active', '长排组合', '[]', '993cd4b8b3b2e6addd380be270487c41'),
('six_dim_B', 'OF-单掩门', '单掩门', 'OF', 1896, '["单扇平开门","单开门"]', '单扇门绕一侧竖铰轴向外开启。', 'active', '单掩门', '[]', '349fba915ccf7f7990505cc8609db29d'),
('six_dim_B', 'OF-双掩门', '双掩门', 'OF', 1897, '["双扇平开门","对开门"]', '两扇门从中间分开，各绕外侧铰轴开启。', 'active', '双掩门', '[]', '3f19899fd6fb8440b4c53129515fbe59'),
('six_dim_B', 'OF-卷帘', '卷帘', 'OF', 1898, '["卷帘门","卷门"]', '柔性帘片沿槽卷起或转入柜内，区别刚性移门。', 'active', '卷帘', '[]', '349fba915ccf7f7990505cc8609db29d'),
('six_dim_B', 'OF-内抽', '内抽', 'OF', 1899, '["门内抽屉"]', '抽屉藏在柜门后，开门才能抽出。', 'active', '内抽', '[]', '349fba915ccf7f7990505cc8609db29d'),
('six_dim_B', 'OF-悬挂文件抽', '悬挂文件抽', 'OF', 1900, '["吊挂文件抽屉"]', '屉内设导轨或横杆承挂文件夹。', 'active', '悬挂文件抽', '[]', '349fba915ccf7f7990505cc8609db29d'),
('six_dim_C', 'OF-铭牌槽', '铭牌槽', 'OF', 1901, '["标签插槽"]', '条槽可插入名称或编号牌。', 'active', '铭牌槽', '[]', '6a57a09d7b8be1f4d774a36410d03f89'),
('six_dim_C', 'OF-挂轨', '挂轨', 'OF', 1902, '["吊挂导轨"]', '有连续轨条可卡入吊挂附件，核对挂载对象。', 'active', '挂轨', '[]', '3ae618ca3a5a73cba66d664f7f647285'),
('six_dim_C', 'OF-抽屉拉手', '抽屉拉手', 'OF', 1903, '["抽屉把手"]', '屉面另装可握持的拉件，区别内凹槽。', 'active', '抽屉拉手', '[]', '3ae618ca3a5a73cba66d664f7f647285'),
('six_dim_C', 'OF-并柜接口', '并柜接口', 'OF', 1904, '["柜间连接位"]', '柜侧有对位孔或连接件，可固定相邻柜体。', 'active', '并柜接口', '[]', '6a57a09d7b8be1f4d774a36410d03f89'),
('six_dim_D', 'OF-地面定位', '地面定位', 'OF', 1905, '["地面限位"]', '柜底有定位件限制横向移位，区别用锚栓永久固定。', 'active', '地面定位', '[]', '9d743a3fa4f51d4675ded1146edb7df1'),
('six_dim_D', 'OF-可锁脚轮', '可锁脚轮', 'OF', 1906, '["带刹车脚轮","锁止轮"]', '轮上有制动件可限制滚动或转向，查锁定范围。', 'active', '可锁脚轮', '[]', '8468aea0bae1e90d5c56c6aeebb3db52'),
('six_dim_F', 'OF-门锁', '门锁', 'OF', 1907, '["门用锁具"]', '柜门或舱门有能锁住门扇的机构，锁型另判。', 'active', '门锁', '[]', 'cf52c34d74c4dff9e779f650c823df2f'),
('six_dim_F', 'OF-抽屉互锁', '抽屉互锁', 'OF', 1908, '["抽屉联锁","单抽互锁"]', '一个抽屉打开时机构限制其他抽屉同时打开。', 'active', '抽屉互锁', '[]', '0a235f5539fad981817faabf04ee246a'),
('six_dim_F', 'OF-防倾倒', '防倾倒', 'OF', 1909, '["防倾装置"]', '有防倾装置或相应配置证明，明确固定件或互锁方式。', 'active', '防倾倒', '[]', '0a235f5539fad981817faabf04ee246a'),
('six_dim_F', 'OF-分类索引', '分类索引', 'OF', 1910, '["分类标识"]', '有可用于定位内容物的分区编号或标签索引。', 'active', '分类索引', '[]', 'd9b903eb0534ebc7f21e0e47ca4409c8'),
('six_dim_A', 'OF-开放架', '开放架', 'OF', 1911, '["敞开层架"]', '各层直接敞开可取，无完整门面遮挡。', 'active', '开放架', '[]', 'f57887f9aee607a0d6c063503340074f'),
('six_dim_A', 'OF-组合高柜', '组合高柜', 'OF', 1912, '["高柜组合"]', '多个高柜单元横向接合，区别单体多门柜。', 'active', '组合高柜', '[]', 'f57887f9aee607a0d6c063503340074f'),
('six_dim_A', 'OF-通顶模块', '通顶模块', 'OF', 1913, '["到顶柜单元"]', '单元从地面延伸至顶面，需核对实际安装高度。', 'active', '通顶模块', '[]', 'f57887f9aee607a0d6c063503340074f'),
('six_dim_A', 'OF-双面陈列', '双面陈列', 'OF', 1914, '["双面展示架"]', '从相反两侧均可浏览展示内容，核对可否两面取用。', 'active', '双面陈列', '[]', 'f57887f9aee607a0d6c063503340074f'),
('six_dim_B', 'OF-开放层板', '开放层板', 'OF', 1915, '["敞开搁板"]', '层板前方无门遮挡，可直接取放。', 'active', '开放层板', '[]', '592e13239fef08a3962f0700df639c5d'),
('six_dim_B', 'OF-玻璃门', '玻璃门', 'OF', 1916, '[]', '与「玻璃柜门」合并。柜体正面为透明/半透明玻璃门扇，可透视内部。', 'disabled', '玻璃门', '[]', '0adeeb93eb924e17bef711c870248286'),
('six_dim_B', 'OF-串接展示格', '串接展示格', 'OF', 1917, '["连排展格"]', '多个展示格首尾接续形成连续展示面。', 'active', '串接展示格', '[]', 'c2acf8dfd4e91b684dfffd70f2dfcdf2'),
('six_dim_C', 'OF-转角连柜', '转角连柜', 'OF', 1918, '["角部并柜"]', '相邻柜体在转角处通过拼装件连接。', 'active', '转角连柜', '[]', '09e5302fe0723fa66e1cc4ffe9171563'),
('six_dim_C', 'OF-壁面固定', '壁面固定', 'OF', 1919, '["柜墙连接"]', '柜侧或背部设连接墙体的固定件。防倾连接与整柜壁挂承重分别判断。', 'active', '壁面固定', '[]', '09e5302fe0723fa66e1cc4ffe9171563'),
('six_dim_C', 'OF-层板挂点', '层板挂点', 'OF', 1920, '["搁板托孔"]', '内侧有供层板托销或挂钩插入的定位点。', 'active', '层板挂点', '[]', '09e5302fe0723fa66e1cc4ffe9171563'),
('six_dim_C', 'OF-门铰', '门铰', 'OF', 1921, '[]', '与「柜门铰链」合并。铰链连接门扇和柜侧，门扇绕固定轴开合，区别平移滑门。', 'disabled', '门铰', '[]', '09e5302fe0723fa66e1cc4ffe9171563'),
('six_dim_D', 'OF-箱式落地', '箱式落地', 'OF', 1922, '["落地箱式底座","落地箱体","落地柜体"]', '箱体底部连续接地并传递载荷，未露出独立支腿。', 'active', '箱式落地', '[]', '1eb3e48458e5c52cdf874c0455b13859'),
('six_dim_D', 'OF-墙面挂轨', '墙面挂轨', 'OF', 1923, '["挂墙导轨"]', '承重挂件扣入固定在墙上的横轨。', 'active', '墙面挂轨', '[]', 'fdc422258e7c6f151673744785a76391'),
('six_dim_D', 'OF-共享底框', '共享底框', 'OF', 1924, '["共用底架"]', '多个柜单元共用一套连续底部框架。', 'active', '共享底框', '[]', 'a05de2aa9cf0156836ec6446848fa106'),
('six_dim_F', 'OF-可调层板', '可调层板', 'OF', 1925, '["可调搁板","层高可调","层板调节"]', '托销可换孔位或托架可沿轨调高。固定隔层不算。', 'active', '可调层板', '[]', '62c2ba6e7e3a3b0fdaf2010411665d43'),
('six_dim_F', 'OF-可重组', '可重组', 'OF', 1926, '[]', '与「重组」合并。单元可重新连接成不同布置。', 'disabled', '可重组', '[]', '62c2ba6e7e3a3b0fdaf2010411665d43'),
('six_dim_A', 'FC-开放架', '开放架', 'FC', 1927, '["敞开层架"]', '各层直接敞开可取，无完整门面遮挡。', 'active', '开放架', '[]', 'f57887f9aee607a0d6c063503340074f'),
('six_dim_A', 'FC-组合高柜', '组合高柜', 'FC', 1928, '["高柜组合"]', '多个高柜单元横向接合，区别单体多门柜。', 'active', '组合高柜', '[]', 'f57887f9aee607a0d6c063503340074f'),
('six_dim_A', 'FC-通顶模块', '通顶模块', 'FC', 1929, '["到顶柜单元"]', '单元从地面延伸至顶面，需核对实际安装高度。', 'active', '通顶模块', '[]', 'f57887f9aee607a0d6c063503340074f'),
('six_dim_A', 'FC-双面陈列', '双面陈列', 'FC', 1930, '["双面展示架"]', '从相反两侧均可浏览展示内容，核对可否两面取用。', 'active', '双面陈列', '[]', 'f57887f9aee607a0d6c063503340074f'),
('six_dim_B', 'FC-开放层板', '开放层板', 'FC', 1931, '["敞开搁板"]', '层板前方无门遮挡，可直接取放。', 'active', '开放层板', '[]', '592e13239fef08a3962f0700df639c5d'),
('six_dim_B', 'FC-封闭柜门', '封闭柜门', 'FC', 1932, '["封闭门面"]', '门扇关闭后遮住内部，透明门与实门需分清。', 'active', '封闭柜门', '[]', 'c2acf8dfd4e91b684dfffd70f2dfcdf2'),
('six_dim_B', 'FC-串接展示格', '串接展示格', 'FC', 1933, '["连排展格"]', '多个展示格首尾接续形成连续展示面。', 'active', '串接展示格', '[]', 'c2acf8dfd4e91b684dfffd70f2dfcdf2'),
('six_dim_C', 'FC-壁面固定', '壁面固定', 'FC', 1934, '["柜墙连接"]', '柜侧或背部设连接墙体的固定件。防倾连接与整柜壁挂承重分别判断。', 'active', '壁面固定', '[]', '09e5302fe0723fa66e1cc4ffe9171563'),
('six_dim_C', 'FC-层板挂点', '层板挂点', 'FC', 1935, '["搁板托孔"]', '内侧有供层板托销或挂钩插入的定位点。', 'active', '层板挂点', '[]', '09e5302fe0723fa66e1cc4ffe9171563'),
('six_dim_C', 'FC-门铰', '门铰', 'FC', 1936, '["柜门合页"]', '柜门与柜侧之间有允许门扇绕轴开合的五金。', 'active', '门铰', '[]', '09e5302fe0723fa66e1cc4ffe9171563'),
('six_dim_D', 'FC-可调地脚', '可调地脚', 'FC', 1937, '["调平脚","可调脚垫"]', '脚端可微调高低以补偿不平地面。', 'active', '可调地脚', '[]', '731e892222b162c0449435de1ec11918'),
('six_dim_F', 'FC-可调层板', '可调层板', 'FC', 1938, '["可调搁板","层高可调","层板调节"]', '托销可换孔位或托架可沿轨调高。固定隔层不算。', 'active', '可调层板', '[]', '62c2ba6e7e3a3b0fdaf2010411665d43'),
('six_dim_F', 'FC-照明', '照明', 'FC', 1939, '["带灯"]', '配有实际发光组件，核对照明部位。', 'active', '照明', '[]', '62c2ba6e7e3a3b0fdaf2010411665d43'),
('six_dim_F', 'FC-门锁', '门锁', 'FC', 1940, '["门用锁具"]', '柜门或舱门有能锁住门扇的机构，锁型另判。', 'active', '门锁', '[]', '06bff9ec63e20f778eef110f54e27a1f'),
('six_dim_F', 'FC-可重组', '可重组', 'FC', 1941, '["模块重排"]', '层架或柜体单元能拆开并重新拼成不同布局，移动整柜不算。', 'active', '可重组', '[]', '62c2ba6e7e3a3b0fdaf2010411665d43'),
('six_dim_A', 'OF-低长柜', '低长柜', 'OF', 1942, '[]', '与「横向低柜」合并。柜面横向延伸且高度较低。', 'disabled', '低长柜', '[]', 'bb5f7947979bdaa2d8e473b61b239156'),
('six_dim_A', 'OF-连排柜', '连排柜', 'OF', 1943, '["并排柜组"]', '独立柜体沿同一侧并排续接，区别分格单柜。', 'active', '连排柜', '[]', 'bb5f7947979bdaa2d8e473b61b239156'),
('six_dim_A', 'OF-高低组合', '高低组合', 'OF', 1944, '["错层组合","高低错落"]', '相邻模块高度不同，顶部有明显阶差。', 'active', '高低组合', '[]', 'a1aac9ad51b4c2dbb48f0338adabf250'),
('six_dim_A', 'OF-设备工作面连柜', '设备工作面连柜', 'OF', 1945, '["设备台柜一体"]', '柜顶或一侧连成设备操作台，按柜台总占地核对。', 'active', '设备工作面连柜', '[]', 'bb5f7947979bdaa2d8e473b61b239156'),
('six_dim_B', 'OF-移门', '移门', 'OF', 1946, '["推拉门","滑门"]', '门扇沿轨道侧移，正前方不扫出门幅。', 'active', '移门', '[]', 'edbd7a3b90473c23bb478ec938ae7d2a'),
('six_dim_B', 'OF-抽屉面', '抽屉面', 'OF', 1947, '["屉面板"]', '正面是随抽屉拉出的面板。', 'active', '抽屉面', '[]', 'edbd7a3b90473c23bb478ec938ae7d2a'),
('six_dim_B', 'OF-设备台面', '设备台面', 'OF', 1948, '["设备放置台"]', '设备可直接安放的水平工作板。', 'active', '设备台面', '[]', 'edbd7a3b90473c23bb478ec938ae7d2a'),
('six_dim_B', 'OF-开放格', '开放格', 'OF', 1949, '["开放仓","敞开格"]', '正面无门且格口边界清晰，可直接取物。玻璃门即使透明也属于有门。', 'active', '开放格', '[]', 'edbd7a3b90473c23bb478ec938ae7d2a'),
('six_dim_C', 'OF-线缆开口', '线缆开口', 'OF', 1950, '["布线开口"]', '走线通过边口或预留孔，核对孔口位置。', 'active', '线缆开口', '[]', 'd89116ba61abb53e4cb6375560107278'),
('six_dim_C', 'OF-墙侧封板', '墙侧封板', 'OF', 1951, '[]', '与「靠墙封板」合并。补齐柜体与墙面间隙的封板。', 'disabled', '墙侧封板', '[]', 'd89116ba61abb53e4cb6375560107278'),
('six_dim_C', 'OF-水电接口', '水电接口', 'OF', 1952, '[]', '给水、排水与电源接入各自独立，按柜体实际接口分别记录。', 'disabled', '水电接口', '[]', 'd89116ba61abb53e4cb6375560107278'),
('six_dim_C', 'OF-台面拼缝', '台面拼缝', 'OF', 1953, '["台面接缝"]', '相邻台板在接合边形成线状拼口。', 'active', '台面拼缝', '[]', 'd89116ba61abb53e4cb6375560107278'),
('six_dim_D', 'OF-悬挂底梁', '悬挂底梁', 'OF', 1954, '["悬空底梁"]', '底梁悬离地面并承接柜体，查梁端连接。', 'active', '悬挂底梁', '[]', '089e1cf79c0426ef1b456763e7c341d5'),
('six_dim_F', 'OF-储物', '储物', 'OF', 1955, '["收纳功能"]', '主体内有专门容纳物品的空间，区别临时搁放。', 'active', '储物', '[]', 'dc2b4a50fce1b2ec021d350b9705a4d3'),
('six_dim_F', 'OF-设备检修', '设备检修', 'OF', 1956, '["设备维护"]', '有通向设备本体的维护路径，区别线缆检修。', 'active', '设备检修', '[]', 'dc2b4a50fce1b2ec021d350b9705a4d3'),
('six_dim_A', 'OF-窄方箱', '窄方箱', 'OF', 1957, '["窄体方柜"]', '柜宽明显小于进深，角部方正，查尺寸。', 'active', '窄方箱', '[]', '8e58789f9fd6834a9145221cc2bac503'),
('six_dim_A', 'OF-圆角箱', '圆角箱', 'OF', 1958, '["圆角柜箱"]', '外壳角部有明显圆弧，主边仍直。', 'active', '圆角箱', '[]', '8e58789f9fd6834a9145221cc2bac503'),
('six_dim_A', 'OF-侧开口箱', '侧开口箱', 'OF', 1959, '["侧向敞口柜"]', '一侧有常开取物缺口，区分仅侧面开门。', 'active', '侧开口箱', '[]', '8e58789f9fd6834a9145221cc2bac503'),
('six_dim_A', 'OF-坐垫推柜', '坐垫推柜', 'OF', 1960, '[]', '柜顶设软坐垫，选坐垫顶面，主形按柜箱轮廓判断。', 'disabled', '坐垫推柜', '[]', '8e58789f9fd6834a9145221cc2bac503'),
('six_dim_B', 'OF-多屉面', '多屉面', 'OF', 1961, '["多抽面板"]', '多个屉面在正面可独立辨认。', 'active', '多屉面', '[]', 'fe59ec8877a73de8f28c42bdc77fdf7d'),
('six_dim_B', 'OF-文件抽面', '文件抽面', 'OF', 1962, '["文件屉面板"]', '屉面对应内部文件吊挂轨或文件隔架，只有面板较高不足以确认。', 'active', '文件抽面', '[]', 'fe59ec8877a73de8f28c42bdc77fdf7d'),
('six_dim_B', 'OF-门抽组合', '门抽组合', 'OF', 1963, '["门屉组合"]', '同一柜面兼有门扇和抽屉。', 'active', '门抽组合', '[]', 'fe59ec8877a73de8f28c42bdc77fdf7d'),
('six_dim_B', 'OF-坐垫顶面', '坐垫顶面', 'OF', 1964, '["软垫柜顶"]', '柜顶带软垫覆盖，是否可坐另核。', 'active', '坐垫顶面', '[]', 'fe59ec8877a73de8f28c42bdc77fdf7d'),
('six_dim_C', 'OF-抽屉拉槽', '抽屉拉槽', 'OF', 1965, '["内凹抽手"]', '屉面内收成槽供手指拉开，区别外装拉手。', 'active', '抽屉拉槽', '[]', '5b62f18ecb13d838bf1d6bbaf0569687'),
('six_dim_C', 'OF-桌下定位边', '桌下定位边', 'OF', 1966, '["桌底定位挡边"]', '推柜与桌底贴合处有用于对齐的挡边。', 'active', '桌下定位边', '[]', '5b62f18ecb13d838bf1d6bbaf0569687'),
('six_dim_C', 'OF-附件开口', '附件开口', 'OF', 1967, '["配件安装孔"]', '预留专供外装配件穿入或固定的开口。', 'active', '附件开口', '[]', '5b62f18ecb13d838bf1d6bbaf0569687'),
('six_dim_D', 'OF-隐藏脚轮', '隐藏脚轮', 'OF', 1968, '["暗轮","内藏脚轮"]', '轮体缩在柜底裙边以内，正常视角只见少量轮缘。需从底部确认有轮。', 'active', '隐藏脚轮', '[]', '32c82dc3aace210e7cc61baf9dd1622f'),
('six_dim_D', 'OF-固定底脚', '固定底脚', 'OF', 1969, '["固定支脚"]', '脚端直接稳定接地，区别带轮底脚。', 'active', '固定底脚', '[]', '32c82dc3aace210e7cc61baf9dd1622f'),
('six_dim_D', 'OF-抽屉辅助轮', '抽屉辅助轮', 'OF', 1970, '["抽屉支撑轮"]', '底层抽屉下装轮，随抽屉拉出提供支承。', 'active', '抽屉辅助轮', '[]', '32c82dc3aace210e7cc61baf9dd1622f'),
('six_dim_A', 'OF-单柱', '单列储物格', 'OF', 1971, '["单列格组"]', '一列储物格由下向上叠放，横向不并排，区别支撑用立柱。', 'active', '单柱', '[]', 'cdc92f959d407688e985374b78a69255'),
('six_dim_A', 'OF-并列', '并列', 'OF', 1972, '["多列并排"]', '相邻储物格列并排，核对整体外形。', 'active', '并列', '[]', 'cdc92f959d407688e985374b78a69255'),
('six_dim_A', 'OF-错位格', '错位格', 'OF', 1973, '["错层格柜"]', '相邻列的格门分隔线高度交错。', 'active', '错位格', '[]', 'cdc92f959d407688e985374b78a69255'),
('six_dim_A', 'OF-长排模块', '长排模块', 'OF', 1974, '["模块柜列"]', '标准格柜单元多次横向重复。', 'active', '长排模块', '[]', 'cdc92f959d407688e985374b78a69255'),
('six_dim_B', 'OF-通高格门', '通高格门', 'OF', 1975, '["整高柜门"]', '一扇格门从底部延伸至柜顶。', 'active', '通高格门', '[]', '3e91e8dd591e9b98199555eb18fd5250'),
('six_dim_B', 'OF-分段格门', '分段格门', 'OF', 1976, '["分层格门"]', '同一列沿高度分成多段门扇。', 'active', '分段格门', '[]', '3e91e8dd591e9b98199555eb18fd5250'),
('six_dim_B', 'OF-箱格组合', '箱格组合', 'OF', 1977, '["多格箱面"]', '正面划分出多个独立箱格，开闭方式另核。', 'active', '箱格组合', '[]', '3e91e8dd591e9b98199555eb18fd5250'),
('six_dim_B', 'OF-敞开格', '敞开格', 'OF', 1978, '[]', '与「开放格」合并。正面无门可直接取放。', 'disabled', '敞开格', '[]', '3e91e8dd591e9b98199555eb18fd5250'),
('six_dim_C', 'OF-通风孔', '通风孔', 'OF', 1979, '["散热孔"]', '孔阵或狭缝贯通板面供空气交换，效果另核。', 'active', '通风孔', '[]', '71ddef9e1ae502ea63e4dda051bb2056'),
('six_dim_C', 'OF-柜门铰链', '柜门铰链', 'OF', 1980, '["柜门合页","门铰"]', '铰链连接门扇和柜侧，门扇绕固定轴开合，区别平移滑门。', 'active', '柜门铰链', '[]', '4ea3bb94ea48c601b25793d7b3d4ac3b'),
('six_dim_D', 'OF-底架架高', '底架架高', 'OF', 1981, '["架高底座"]', '独立底架使柜身与地面留出净空。', 'active', '底架架高', '[]', '5a8085b26b2a033d87c99ea774a63a51'),
('six_dim_D', 'OF-墙面固定', '墙面固定', 'OF', 1982, '["固墙安装"]', '柜体与墙体直接固定，注明是否由墙承重。', 'active', '墙面固定', '[]', 'cc1c649c3a29fde2daa9ffdf29201a1d'),
('six_dim_F', 'OF-机械锁', '机械锁', 'OF', 1983, '["机械式门锁"]', '由机械部件完成授权启闭，核实具体锁型。', 'active', '机械锁', '[]', '24830fb091bc1e473d5c562f402f7968'),
('six_dim_F', 'OF-电子锁', '电子锁', 'OF', 1984, '["电子门锁"]', '由电子凭据或控制电路管理启闭，核实型号。', 'active', '电子锁', '[]', '24830fb091bc1e473d5c562f402f7968'),
('six_dim_F', 'OF-衣帽挂接', '衣帽挂接', 'OF', 1985, '[]', '与「挂衣」合并。挂杆或挂钩可悬挂衣物，核对衣帽挂接。', 'disabled', '衣帽挂接', '[]', '24830fb091bc1e473d5c562f402f7968'),
('six_dim_F', 'OF-通风', '通风', 'OF', 1986, '["换气通风"]', '有进排气通路，通风孔与主动风扇分别核对。', 'active', '通风', '[]', 'ca99892233b754824265edc21001a754'),
('six_dim_A', 'OF-立式方柜', '立式方柜', 'OF', 1987, '[]', '与「竖高方柜」合并。柜体竖向明显高于横向，外角方正，核对立式方柜。', 'disabled', '立式方柜', '[]', '1275e87012f97425a649fa47715f4400'),
('six_dim_A', 'OF-低式方柜', '低式方柜', 'OF', 1988, '[]', '与「横向低柜」合并。柜面横向延伸且高度较低。', 'disabled', '低式方柜', '[]', '1275e87012f97425a649fa47715f4400'),
('six_dim_A', 'OF-嵌墙箱体', '嵌墙箱体', 'OF', 1989, '["嵌墙柜"]', '柜箱主要体积收入墙体，核对可见突出量。', 'active', '嵌墙箱体', '[]', '1275e87012f97425a649fa47715f4400'),
('six_dim_A', 'OF-分仓柜', '分仓柜', 'OF', 1990, '["多仓柜"]', '内部或正面有独立仓室，核对是否仅为 B 格门。', 'active', '分仓柜', '[]', '1275e87012f97425a649fa47715f4400'),
('six_dim_B', 'OF-厚门面', '厚门面', 'OF', 1991, '["加厚门板"]', '门扇截面明显加厚，防护性能需规格。', 'active', '厚门面', '[]', '514084abf1aa5d8c65d8071f5e429079'),
('six_dim_B', 'OF-内藏门', '内嵌式柜门', 'OF', 1992, '["内嵌门扇"]', '门板关闭时嵌在柜框以内，正面可见门框四边，区别外盖门。', 'active', '内藏门', '[]', '514084abf1aa5d8c65d8071f5e429079'),
('six_dim_B', 'OF-双层门', '双层门', 'OF', 1993, '["内外双门"]', '外门内侧还有一道独立门扇，区别同一门板由两层材料复合。', 'active', '双层门', '[]', '514084abf1aa5d8c65d8071f5e429079'),
('six_dim_B', 'OF-独立抽面', '独立抽面', 'OF', 1994, '["单屉面板"]', '一格一块独立抽面，可单独向前拉出。', 'active', '独立抽面', '[]', '514084abf1aa5d8c65d8071f5e429079'),
('six_dim_C', 'OF-防护铰链', '防护铰链', 'OF', 1995, '["带护罩门铰"]', '铰链轴或活动缝另有遮挡护件，普通隐藏式铰链不据此认定。', 'active', '防护铰链', '[]', '803712c3e8a8d8d329d62b640dc2700d'),
('six_dim_C', 'OF-地面固定孔', '地面固定孔', 'OF', 1996, '["地脚安装孔"]', '底板为地面紧固件预留的贯穿孔，区别已安装。', 'active', '地面固定孔', '[]', '803712c3e8a8d8d329d62b640dc2700d'),
('six_dim_C', 'OF-墙面锚点', '墙面锚点', 'OF', 1997, '["固墙点"]', '有指定上墙固定点，核实是否已经锚固。', 'active', '墙面锚点', '[]', '803712c3e8a8d8d329d62b640dc2700d'),
('six_dim_C', 'OF-独立锁区', '独立锁区', 'OF', 1998, '["分区上锁位"]', '不同柜仓有各自的锁具控制范围。', 'active', '独立锁区', '[]', '803712c3e8a8d8d329d62b640dc2700d'),
('six_dim_D', 'OF-重型落地', '重型落地', 'OF', 1999, '["重载落地座"]', '加固底板直接落地传力，重载属性需要型号资料佐证。', 'active', '重型落地', '[]', '12c497600fada21374939393df33e7b4'),
('six_dim_D', 'OF-壁柜嵌入', '壁柜嵌入', 'OF', 2000, '["入墙柜安装"]', '柜身嵌入预留墙腔，周边由墙体或嵌框固定，区别挂在墙外。', 'active', '壁柜嵌入', '[]', '12c497600fada21374939393df33e7b4'),
('six_dim_D', 'OF-底架支撑', '底架支撑', 'OF', 2001, '["底架承重"]', '独立底架承托柜底，柜箱与地面之间可见承重框或支腿。', 'active', '底架支撑', '[]', '12c497600fada21374939393df33e7b4'),
('six_dim_F', 'OF-联动锁', '联动锁', 'OF', 2002, '["多点联动锁"]', '一处操作带动多个锁点或柜门，区别抽屉互锁。', 'active', '联动锁', '[]', 'a2074569c748175b5035b54902e88441'),
('six_dim_F', 'OF-密码锁', '密码锁', 'OF', 2003, '["密码开锁"]', '需输入密码开锁，机械与电子方式另记。', 'active', '密码锁', '[]', 'a2074569c748175b5035b54902e88441'),
('six_dim_A', 'OF-单列', '单列', 'OF', 2004, '["单列架"]', '架体只排成一列，列长与层数另记。', 'active', '单列', '[]', '1d725e6dd793231ac069be2459a24f54'),
('six_dim_A', 'OF-双面列', '双面列', 'OF', 2005, '["双面架列"]', '同一排架的前后两面均有储放层。', 'active', '双面列', '[]', '1d725e6dd793231ac069be2459a24f54'),
('six_dim_A', 'OF-多列轨道组', '多列轨道组', 'OF', 2006, '["轨道密集列"]', '多排架体沿轨道相对移动，能改变通道位置。', 'active', '多列轨道组', '[]', '1d725e6dd793231ac069be2459a24f54'),
('six_dim_A', 'OF-转角架组', '转角架组', 'OF', 2007, '["转角层架"]', '架体在角部连接成转向布局，查转角单元。', 'active', '转角架组', '[]', '1d725e6dd793231ac069be2459a24f54'),
('six_dim_B', 'OF-封闭列端', '封闭列端', 'OF', 2008, '["封闭端面"]', '最外列端面由整板封住，区别可取物侧。', 'active', '封闭列端', '[]', '7b1a0e1b1caad704cfc1720728b3c9e0'),
('six_dim_B', 'OF-双面抽架', '双面抽架', 'OF', 2009, '["双侧抽拉架"]', '架列正反两侧都有可独立拉出的储物架，不是同一抽屉双向贯通。', 'active', '双面抽架', '[]', '7b1a0e1b1caad704cfc1720728b3c9e0'),
('six_dim_B', 'OF-标签面', '标签面', 'OF', 2010, '["标识面"]', '正面预留粘贴、插放识别标签的区域。', 'active', '标签面', '[]', '7b1a0e1b1caad704cfc1720728b3c9e0'),
('six_dim_C', 'OF-端板锁', '端板锁', 'OF', 2011, '["列端锁具"]', '列端板位置装有锁具，确认锁住的是列还是端板。', 'active', '端板锁', '[]', 'f9592db8d6eea4f6c2ce85df2a222966'),
('six_dim_C', 'OF-列间连接', '列间连接', 'OF', 2012, '["架列联结"]', '相邻架列之间有联接件，核对能否联动。', 'active', '列间连接', '[]', 'f9592db8d6eea4f6c2ce85df2a222966'),
('six_dim_C', 'OF-轨道端挡', '轨道端挡', 'OF', 2013, '["轨道止挡"]', '轨道末端有阻挡轮组越程的限位块。', 'active', '轨道端挡', '[]', 'f9592db8d6eea4f6c2ce85df2a222966'),
('six_dim_C', 'OF-并列接口', '并列接口', 'OF', 2014, '["架列续接位"]', '侧面留有接入下一列架体的连接位，区别柜箱间并柜连接件。', 'active', '并列接口', '[]', 'f9592db8d6eea4f6c2ce85df2a222966'),
('six_dim_D', 'OF-地轨支撑', '地轨支撑', 'OF', 2015, '["地轨承重"]', '轮组或滑座在地面轨道上传递载荷。', 'active', '地轨支撑', '[]', '939ecf7bb8b77dfeefe5f6639c50e5b7'),
('six_dim_D', 'OF-地面固定', '地面固定', 'OF', 2016, '[]', '与「地面锚固」合并。锚栓把底座与地坪连接。', 'disabled', '地面固定', '[]', '939ecf7bb8b77dfeefe5f6639c50e5b7'),
('six_dim_D', 'OF-重型底盘', '重型底盘', 'OF', 2017, '["重载底盘"]', '底盘设计用于较大载荷，需额定载荷和结构证据。', 'active', '重型底盘', '[]', '939ecf7bb8b77dfeefe5f6639c50e5b7'),
('six_dim_F', 'OF-手轮移位', '手轮移位', 'OF', 2018, '["手摇移列"]', '转动手轮可驱动整列平移。', 'active', '手轮移位', '[]', 'd5b763501d7f3632a92be99621b36b6f'),
('six_dim_F', 'OF-电动移位', '电动移位', 'OF', 2019, '["电动移列"]', '电机驱动柜架列沿轨道移位。', 'active', '电动移位', '[]', 'd5b763501d7f3632a92be99621b36b6f'),
('six_dim_F', 'OF-通道锁', '通道锁', 'OF', 2020, '["通道定位锁"]', '锁定架列使开启的通道保持，区别柜门上锁。', 'active', '通道锁', '[]', 'd5b763501d7f3632a92be99621b36b6f'),
('six_dim_F', 'OF-层板调节', '层板调节', 'OF', 2021, '[]', '与「可调层板」合并。托销可换孔位或托架可沿轨调高。固定隔层不算。', 'disabled', '层板调节', '[]', 'd5b763501d7f3632a92be99621b36b6f'),
('six_dim_A', 'FC-单列', '单列', 'FC', 2022, '["单列架"]', '架体只排成一列，列长与层数另记。', 'active', '单列', '[]', '1d725e6dd793231ac069be2459a24f54'),
('six_dim_A', 'FC-双面列', '双面列', 'FC', 2023, '["双面架列"]', '同一排架的前后两面均有储放层。', 'active', '双面列', '[]', '1d725e6dd793231ac069be2459a24f54'),
('six_dim_A', 'FC-多列轨道组', '多列轨道组', 'FC', 2024, '["轨道密集列"]', '多排架体沿轨道相对移动，能改变通道位置。', 'active', '多列轨道组', '[]', '1d725e6dd793231ac069be2459a24f54'),
('six_dim_A', 'FC-转角架组', '转角架组', 'FC', 2025, '["转角层架"]', '架体在角部连接成转向布局，查转角单元。', 'active', '转角架组', '[]', '1d725e6dd793231ac069be2459a24f54'),
('six_dim_B', 'FC-封闭列端', '封闭列端', 'FC', 2026, '["封闭端面"]', '最外列端面由整板封住，区别可取物侧。', 'active', '封闭列端', '[]', '7b1a0e1b1caad704cfc1720728b3c9e0'),
('six_dim_B', 'FC-双面抽架', '双面抽架', 'FC', 2027, '["双侧抽拉架"]', '架列正反两侧都有可独立拉出的储物架，不是同一抽屉双向贯通。', 'active', '双面抽架', '[]', '7b1a0e1b1caad704cfc1720728b3c9e0'),
('six_dim_B', 'FC-标签面', '标签面', 'FC', 2028, '["标识面"]', '正面预留粘贴、插放识别标签的区域。', 'active', '标签面', '[]', '7b1a0e1b1caad704cfc1720728b3c9e0'),
('six_dim_C', 'FC-端板锁', '端板锁', 'FC', 2029, '["列端锁具"]', '列端板位置装有锁具，确认锁住的是列还是端板。', 'active', '端板锁', '[]', 'f9592db8d6eea4f6c2ce85df2a222966'),
('six_dim_C', 'FC-列间连接', '列间连接', 'FC', 2030, '["架列联结"]', '相邻架列之间有联接件，核对能否联动。', 'active', '列间连接', '[]', 'f9592db8d6eea4f6c2ce85df2a222966'),
('six_dim_C', 'FC-轨道端挡', '轨道端挡', 'FC', 2031, '["轨道止挡"]', '轨道末端有阻挡轮组越程的限位块。', 'active', '轨道端挡', '[]', 'f9592db8d6eea4f6c2ce85df2a222966'),
('six_dim_C', 'FC-并列接口', '并列接口', 'FC', 2032, '["架列续接位"]', '侧面留有接入下一列架体的连接位，区别柜箱间并柜连接件。', 'active', '并列接口', '[]', 'f9592db8d6eea4f6c2ce85df2a222966'),
('six_dim_D', 'FC-地轨支撑', '地轨支撑', 'FC', 2033, '["地轨承重"]', '轮组或滑座在地面轨道上传递载荷。', 'active', '地轨支撑', '[]', '939ecf7bb8b77dfeefe5f6639c50e5b7'),
('six_dim_D', 'FC-地面固定', '地面固定', 'FC', 2034, '["地面固装"]', '底部用紧固件与地面相接。', 'active', '地面固定', '[]', '939ecf7bb8b77dfeefe5f6639c50e5b7'),
('six_dim_D', 'FC-重型底盘', '重型底盘', 'FC', 2035, '["重载底盘"]', '底盘设计用于较大载荷，需额定载荷和结构证据。', 'active', '重型底盘', '[]', '939ecf7bb8b77dfeefe5f6639c50e5b7'),
('six_dim_F', 'FC-手轮移位', '手轮移位', 'FC', 2036, '["手摇移列"]', '转动手轮可驱动整列平移。', 'active', '手轮移位', '[]', 'd5b763501d7f3632a92be99621b36b6f'),
('six_dim_F', 'FC-电动移位', '电动移位', 'FC', 2037, '["电动移列"]', '电机驱动柜架列沿轨道移位。', 'active', '电动移位', '[]', 'd5b763501d7f3632a92be99621b36b6f'),
('six_dim_F', 'FC-通道锁', '通道锁', 'FC', 2038, '["通道定位锁"]', '锁定架列使开启的通道保持，区别柜门上锁。', 'active', '通道锁', '[]', 'd5b763501d7f3632a92be99621b36b6f'),
('six_dim_F', 'FC-层板调节', '层板调节', 'FC', 2039, '[]', '与「可调层板」合并。托销可换孔位或托架可沿轨调高。固定隔层不算。', 'disabled', '层板调节', '[]', 'd5b763501d7f3632a92be99621b36b6f'),
('six_dim_A', 'OF-树形', '树形', 'OF', 2040, '["树枝式衣架"]', '中心立杆向多方向伸出枝状挂臂。', 'active', '树形', '[]', '6c671f4539e7260cf011361186908b41'),
('six_dim_A', 'OF-门框形', '门框形', 'OF', 2041, '["门形挂架"]', '两立杆上端经一根水平挂杆相连。', 'active', '门框形', '[]', '6c671f4539e7260cf011361186908b41'),
('six_dim_A', 'OF-U形架', 'U形架', 'OF', 2042, '["U型挂架"]', '两侧杆在一端由横段连接，另一端开口，注明观察面。', 'active', 'U形架', '[]', '6c671f4539e7260cf011361186908b41'),
('six_dim_A', 'OF-墙靠条形', '墙靠条形', 'OF', 2043, '["壁挂条架"]', '横向窄条沿墙排布挂点，区别独立落地杆架。', 'active', '墙靠条形', '[]', '6c671f4539e7260cf011361186908b41'),
('six_dim_A', 'OF-伞筒形', '伞筒形', 'OF', 2044, '["筒式伞架"]', '围壁竖向成筒，上方留插伞口。', 'active', '伞筒形', '[]', '6c671f4539e7260cf011361186908b41'),
('six_dim_B', 'OF-横挂杆', '横挂杆', 'OF', 2045, '["横向衣杆"]', '两支点间有水平杆供衣架悬挂。', 'active', '横挂杆', '[]', '730f44f19e7c381368d9ce694bf09283'),
('six_dim_B', 'OF-立柱挂头', '立柱挂头', 'OF', 2046, '["柱顶挂头"]', '挂件布置在立柱顶端或侧上方。', 'active', '立柱挂头', '[]', '730f44f19e7c381368d9ce694bf09283'),
('six_dim_B', 'OF-置物层', '置物层', 'OF', 2047, '["置物搁层","置物搁板"]', '架身中部另设水平搁面承放物件，区别底部配重盘和接水盘。', 'active', '置物层', '[]', '730f44f19e7c381368d9ce694bf09283'),
('six_dim_B', 'OF-滴水盘', '滴水盘', 'OF', 2048, '["接水盘","沥水托盘"]', '插伞位下方有带浅围边的承水盘，能接住伞尖滴水，区别平底支撑板。', 'active', '滴水盘', '[]', '730f44f19e7c381368d9ce694bf09283'),
('six_dim_C', 'OF-挂钩', '挂钩', 'OF', 2049, '["挂衣钩"]', '弯曲或突出的单个悬挂件。', 'active', '挂钩', '[]', 'fd2c2a1de612d47bcd6aee0a0d9d9473'),
('six_dim_C', 'OF-伞位隔片', '伞位隔片', 'OF', 2050, '["伞位分隔板","分伞隔板"]', '插伞区内有竖向隔片将相邻伞位分开，区别仅在顶面开孔的整块板。', 'active', '伞位隔片', '[]', 'fd2c2a1de612d47bcd6aee0a0d9d9473'),
('six_dim_C', 'OF-墙锚连接', '墙锚连接', 'OF', 2051, '["墙体锚接"]', '锚固件把架体连接至墙体，核对防倾与承重用途。', 'active', '墙锚连接', '[]', 'fd2c2a1de612d47bcd6aee0a0d9d9473'),
('six_dim_C', 'OF-侧置架', '侧置架', 'OF', 2052, '["侧挂搁架","侧置搁架"]', '主架一侧外接搁架，有独立承放面，区别单个挂钩或侧撑杆。', 'active', '侧置架', '[]', 'fd2c2a1de612d47bcd6aee0a0d9d9473'),
('six_dim_D', 'OF-圆盘配重', '圆盘配重', 'OF', 2053, '["加重圆盘"]', '圆底盘内含加重件，区别普通盘形底座。', 'active', '圆盘配重', '[]', 'c127b5dad754408da25b17c5ccc92583'),
('six_dim_D', 'OF-三脚', '三脚', 'OF', 2054, '["三足支架"]', '三条支腿分布为三个独立接地点。', 'active', '三脚', '[]', 'c127b5dad754408da25b17c5ccc92583'),
('six_dim_D', 'OF-落地框架', '落地框架', 'OF', 2055, '["落地式框架"]', '周边框架落地承力，区别柜箱直接着地。', 'active', '落地框架', '[]', 'c127b5dad754408da25b17c5ccc92583'),
('six_dim_F', 'OF-挂衣', '挂衣', 'OF', 2056, '["衣物悬挂","衣帽挂接"]', '有专用横杆或衣钩可悬挂衣物，不能只根据竖杆造型判断。', 'active', '挂衣', '[]', 'c9af85aa3ee807b66862f5f929764e51'),
('six_dim_F', 'OF-储伞', '储伞', 'OF', 2057, '["雨伞收纳"]', '有容纳雨伞的筒、格或专用挂位。', 'active', '储伞', '[]', 'c9af85aa3ee807b66862f5f929764e51'),
('six_dim_F', 'OF-接水', '接水', 'OF', 2058, '["接滴水"]', '底部有容器接住滴水，区别排到外部。', 'active', '接水', '[]', 'c9af85aa3ee807b66862f5f929764e51'),
('six_dim_A', 'OF-柜式', '柜式', 'OF', 2059, '["箱柜式"]', '主体为包围设备的箱柜，正面通过门或格口取放，区别敞开车架。', 'active', '柜式', '[]', '0d29f55fdd42d5daa1b59a1b0757da58'),
('six_dim_A', 'OF-推车式', '推车式', 'OF', 2060, '["手推车式"]', '以把手、承托层和带轮架体构成移动主体，区别仅带隐轮的柜箱。', 'active', '推车式', '[]', '0d29f55fdd42d5daa1b59a1b0757da58'),
('six_dim_A', 'OF-连排格仓', '连排格仓', 'OF', 2061, '[]', '与「并列格仓」合并。横向排布两列或更多独立小仓，格口朝同一取用面。', 'disabled', '连排格仓', '[]', '0d29f55fdd42d5daa1b59a1b0757da58'),
('six_dim_A', 'OF-墙挂箱体', '墙挂箱体', 'OF', 2062, '["挂墙箱"]', '箱体在墙面悬离地面，安装点另记。', 'active', '墙挂箱体', '[]', '0d29f55fdd42d5daa1b59a1b0757da58'),
('six_dim_B', 'OF-设备托盘', '设备托盘', 'OF', 2063, '["器材托盘"]', '有带边缘或定位件的盘面托住设备。', 'active', '设备托盘', '[]', 'ed0ca21acd06b80f273fd31ac6c68e69'),
('six_dim_B', 'OF-分格门', '分格门', 'OF', 2064, '[]', '与「独立格门」合并。每个格仓有自己的可开启门片。', 'disabled', '分格门', '[]', '9926b6c08b4bd16102809b22b7726cf9'),
('six_dim_B', 'OF-独立抽拉层', '独立抽拉层', 'OF', 2065, '["独立抽板"]', '每层能单独沿导轨拉出，其他层保持原位。', 'active', '独立抽拉层', '[]', '9926b6c08b4bd16102809b22b7726cf9'),
('six_dim_B', 'OF-检修面', '检修面', 'OF', 2066, '["检修板"]', '可单独打开或卸下的维护面板。', 'active', '检修面', '[]', '9926b6c08b4bd16102809b22b7726cf9'),
('six_dim_C', 'OF-设备卡槽', '设备卡槽', 'OF', 2067, '["设备插槽"]', '设备边缘卡入专用槽位固定，区别穿线口。', 'active', '设备卡槽', '[]', '84838d0062f5bb11b87819465730c191'),
('six_dim_C', 'OF-走线孔', '走线孔', 'OF', 2068, '["穿线孔","过线孔"]', '线缆从封闭孔口穿过板面，区别开边缺口。', 'active', '走线孔', '[]', '84838d0062f5bb11b87819465730c191'),
('six_dim_F', 'OF-充电', '充电', 'OF', 2069, '["充电输出"]', '有给设备电池补能的输出，区别仅提供市电。', 'active', '充电', '[]', '9a3bad2337fb39ea668d3b52f9472598'),
('six_dim_A', 'FC-柜式', '柜式', 'FC', 2070, '["箱柜式"]', '主体为包围设备的箱柜，正面通过门或格口取放，区别敞开车架。', 'active', '柜式', '[]', '0d29f55fdd42d5daa1b59a1b0757da58'),
('six_dim_A', 'FC-推车式', '推车式', 'FC', 2071, '["手推车式"]', '以把手、承托层和带轮架体构成移动主体，区别仅带隐轮的柜箱。', 'active', '推车式', '[]', '0d29f55fdd42d5daa1b59a1b0757da58'),
('six_dim_A', 'FC-连排格仓', '连排格仓', 'FC', 2072, '[]', '与「并列格仓」合并。横向排布两列或更多独立小仓，格口朝同一取用面。', 'disabled', '连排格仓', '[]', '0d29f55fdd42d5daa1b59a1b0757da58'),
('six_dim_A', 'FC-墙挂箱体', '墙挂箱体', 'FC', 2073, '["挂墙箱"]', '箱体在墙面悬离地面，安装点另记。', 'active', '墙挂箱体', '[]', '0d29f55fdd42d5daa1b59a1b0757da58'),
('six_dim_B', 'FC-设备托盘', '设备托盘', 'FC', 2074, '["器材托盘"]', '有带边缘或定位件的盘面托住设备。', 'active', '设备托盘', '[]', '9926b6c08b4bd16102809b22b7726cf9'),
('six_dim_B', 'FC-分格门', '分格门', 'FC', 2075, '[]', '与「独立格门」合并。每个格仓有自己的可开启门片。', 'disabled', '分格门', '[]', '9926b6c08b4bd16102809b22b7726cf9'),
('six_dim_B', 'FC-独立抽拉层', '独立抽拉层', 'FC', 2076, '["独立抽板"]', '每层能单独沿导轨拉出，其他层保持原位。', 'active', '独立抽拉层', '[]', '9926b6c08b4bd16102809b22b7726cf9'),
('six_dim_B', 'FC-检修面', '检修面', 'FC', 2077, '["检修板"]', '可单独打开或卸下的维护面板。', 'active', '检修面', '[]', '9926b6c08b4bd16102809b22b7726cf9'),
('six_dim_C', 'FC-设备卡槽', '设备卡槽', 'FC', 2078, '["设备插槽"]', '设备边缘卡入专用槽位固定，区别穿线口。', 'active', '设备卡槽', '[]', '84838d0062f5bb11b87819465730c191'),
('six_dim_C', 'FC-走线孔', '走线孔', 'FC', 2079, '["穿线孔","过线孔"]', '线缆从封闭孔口穿过板面，区别开边缺口。', 'active', '走线孔', '[]', '84838d0062f5bb11b87819465730c191'),
('six_dim_C', 'FC-侧把手', '侧把手', 'FC', 2080, '["侧提手"]', '侧面有可抓握的把位，区分扶手和推杆。', 'active', '侧把手', '[]', '84838d0062f5bb11b87819465730c191'),
('six_dim_C', 'FC-通风孔', '通风孔', 'FC', 2081, '["散热孔"]', '孔阵或狭缝贯通板面供空气交换，效果另核。', 'active', '通风孔', '[]', '84838d0062f5bb11b87819465730c191'),
('six_dim_D', 'FC-可锁脚轮', '可锁脚轮', 'FC', 2082, '["带刹车脚轮","锁止轮"]', '轮上有制动件可限制滚动或转向，查锁定范围。', 'active', '可锁脚轮', '[]', '9d8a82a1d60cbc36ccd09c8fda904c1e'),
('six_dim_D', 'FC-墙面固定', '墙面固定', 'FC', 2083, '["固墙安装"]', '柜体与墙体直接固定，注明是否由墙承重。', 'active', '墙面固定', '[]', 'abd08e330861c57b9ed76055f6307d2e'),
('six_dim_D', 'FC-底架架高', '底架架高', 'FC', 2084, '["架高底座"]', '独立底架使柜身与地面留出净空。', 'active', '底架架高', '[]', '58d22e1aa1b7e053cbd6738c586fbaff'),
('six_dim_F', 'FC-供电', '供电', 'FC', 2085, '["电源输出"]', '有电源输出给外部用电设备，充电协议另核。', 'active', '供电', '[]', '1d62565fd2d602bcc96f10a89ad0c134'),
('six_dim_F', 'FC-充电', '充电', 'FC', 2086, '["充电输出"]', '有给设备电池补能的输出，区别仅提供市电。', 'active', '充电', '[]', '1d62565fd2d602bcc96f10a89ad0c134'),
('six_dim_F', 'FC-通风', '通风', 'FC', 2087, '["换气通风"]', '有进排气通路，通风孔与主动风扇分别核对。', 'active', '通风', '[]', '1d62565fd2d602bcc96f10a89ad0c134'),
('six_dim_F', 'FC-移动', '移动', 'FC', 2088, '["整体移位"]', '柜车可借轮组整体推行，区别每个抽屉移动。', 'active', '移动', '[]', '6b87a20c923d2cbdb8c8f7acc7701403'),
('six_dim_A', 'OF-并列格仓', '并列格仓', 'OF', 2089, '["并排格仓","连排格仓"]', '横向排布两列或更多独立小仓，格口朝同一取用面。', 'active', '并列格仓', '[]', '16415c29cd60d29aae2652011fc8a080'),
('six_dim_A', 'OF-长条分拣台', '长条分拣台', 'OF', 2090, '["条形分拣台"]', '狭长操作台沿长边布置连续分拣位置。', 'active', '长条分拣台', '[]', '16415c29cd60d29aae2652011fc8a080'),
('six_dim_A', 'OF-单列柜', '单列柜', 'OF', 2091, '["单列格柜"]', '格仓沿竖向排成一列，区别多列柜组。', 'active', '单列柜', '[]', '16415c29cd60d29aae2652011fc8a080'),
('six_dim_B', 'OF-开放分拣格', '开放分拣格', 'OF', 2092, '["敞口分拣格"]', '分拣口无门且按不同去向分出多个格子。', 'active', '开放分拣格', '[]', 'c21b3bf398898f564b6c79f6ee66e81f'),
('six_dim_B', 'OF-独立格门', '独立格门', 'OF', 2093, '["一格一门","分格门"]', '每个格仓有自己的可开启门片。', 'active', '独立格门', '[]', 'c21b3bf398898f564b6c79f6ee66e81f'),
('six_dim_B', 'OF-投递面', '投递面', 'OF', 2094, '["投放面板"]', '朝向投放者的操作板面，区别背部取件面。', 'active', '投递面', '[]', 'c21b3bf398898f564b6c79f6ee66e81f'),
('six_dim_B', 'OF-连体台面', '连体台面', 'OF', 2095, '["一体操作台面"]', '操作台与下方柜架固定成一体。', 'active', '连体台面', '[]', 'c21b3bf398898f564b6c79f6ee66e81f'),
('six_dim_C', 'OF-投递槽口', '投递槽口', 'OF', 2096, '["投件口"]', '板面有供信件或物件投入的窄口。', 'active', '投递槽口', '[]', '14d29f6e0776bc988e968ea857678425'),
('six_dim_C', 'OF-靠墙封板', '靠墙封板', 'OF', 2097, '["贴墙收口板","墙侧封板"]', '补齐柜体与墙面间隙的封板。', 'active', '靠墙封板', '[]', '14d29f6e0776bc988e968ea857678425'),
('six_dim_F', 'OF-扫描接入', '扫描接入', 'OF', 2098, '["扫码接入"]', '支持外部扫描设备或扫码模块接入，核对接口和实装。', 'active', '扫描接入', '[]', 'bda2a9f2f86089bc0f02ce14940c398f'),
('six_dim_A', 'FC-并列格仓', '并列格仓', 'FC', 2099, '["并排格仓","连排格仓"]', '横向排布两列或更多独立小仓，格口朝同一取用面。', 'active', '并列格仓', '[]', '16415c29cd60d29aae2652011fc8a080'),
('six_dim_A', 'FC-高低组合', '高低组合', 'FC', 2100, '["错层组合","高低错落","带高低落差组合"]', '相邻模块高度不同，顶部有明显阶差。', 'active', '高低组合', '[]', '16415c29cd60d29aae2652011fc8a080'),
('six_dim_A', 'FC-长条分拣台', '长条分拣台', 'FC', 2101, '["条形分拣台"]', '狭长操作台沿长边布置连续分拣位置。', 'active', '长条分拣台', '[]', '16415c29cd60d29aae2652011fc8a080'),
('six_dim_A', 'FC-单列柜', '单列柜', 'FC', 2102, '["单列格柜"]', '格仓沿竖向排成一列，区别多列柜组。', 'active', '单列柜', '[]', '16415c29cd60d29aae2652011fc8a080'),
('six_dim_B', 'FC-开放分拣格', '开放分拣格', 'FC', 2103, '["敞口分拣格"]', '分拣口无门且按不同去向分出多个格子。', 'active', '开放分拣格', '[]', 'c21b3bf398898f564b6c79f6ee66e81f'),
('six_dim_B', 'FC-独立格门', '独立格门', 'FC', 2104, '["一格一门","分格门"]', '每个格仓有自己的可开启门片。', 'active', '独立格门', '[]', 'c21b3bf398898f564b6c79f6ee66e81f'),
('six_dim_B', 'FC-投递面', '投递面', 'FC', 2105, '["投放面板"]', '朝向投放者的操作板面，区别背部取件面。', 'active', '投递面', '[]', 'c21b3bf398898f564b6c79f6ee66e81f'),
('six_dim_B', 'FC-连体台面', '连体台面', 'FC', 2106, '["一体操作台面"]', '操作台与下方柜架固定成一体。', 'active', '连体台面', '[]', 'c21b3bf398898f564b6c79f6ee66e81f'),
('six_dim_C', 'FC-投递槽口', '投递槽口', 'FC', 2107, '["投件口"]', '板面有供信件或物件投入的窄口。', 'active', '投递槽口', '[]', '14d29f6e0776bc988e968ea857678425'),
('six_dim_C', 'FC-并柜接口', '并柜接口', 'FC', 2108, '["柜间连接位"]', '柜侧有对位孔或连接件，可固定相邻柜体。', 'active', '并柜接口', '[]', '14d29f6e0776bc988e968ea857678425'),
('six_dim_C', 'FC-靠墙封板', '靠墙封板', 'FC', 2109, '["贴墙收口板"]', '补齐柜体与墙面间隙的封板。', 'active', '靠墙封板', '[]', '14d29f6e0776bc988e968ea857678425'),
('six_dim_D', 'FC-踢脚内收', '踢脚内收', 'FC', 2110, '["内缩踢脚"]', '踢脚板相对柜面向内退让，底部形成凹位。', 'active', '踢脚内收', '[]', '40084dd337e0224db429744fd1c9dde3'),
('six_dim_D', 'FC-脚轮框架', '脚轮框架', 'FC', 2111, '["带轮底架","脚轮底架"]', '承重框架下直接装轮，核对轮位。', 'active', '脚轮框架', '[]', '40084dd337e0224db429744fd1c9dde3'),
('six_dim_F', 'FC-编号', '编号', 'FC', 2112, '["位置编码"]', '有可识别的格位或席位号，区别仅有空号牌。', 'active', '编号', '[]', 'bda2a9f2f86089bc0f02ce14940c398f'),
('six_dim_F', 'FC-扫描接入', '扫描接入', 'FC', 2113, '["扫码接入"]', '支持外部扫描设备或扫码模块接入，核对接口和实装。', 'active', '扫描接入', '[]', 'bda2a9f2f86089bc0f02ce14940c398f'),
('six_dim_F', 'FC-独立检修', '独立检修', 'FC', 2114, '["单元检修"]', '单元能在不拆除整组时维护，明确可更换部位。', 'active', '独立检修', '[]', 'bda2a9f2f86089bc0f02ce14940c398f'),
('six_dim_A', 'PD-直线', '直线', 'PD', 2115, '["一字直线","直线型"]', '各段沿同一轴延伸，未在端部形成明显折转。', 'active', '直线', '["一字落地"]', 'f62917b4fb74ca95794dbc1e5bb63daa'),
('six_dim_A', 'PD-L形', 'L形', 'PD', 2116, '["L型","直角屏组","L形落地"]', '两段分隔线相接成一个直角，使用时有一个内转角。安装方式另记。', 'active', 'L形', '[]', 'f62917b4fb74ca95794dbc1e5bb63daa'),
('six_dim_A', 'PD-U形', 'U形', 'PD', 2117, '["U型","三面围屏","U形围合"]', '中段两端向同一侧转出，形成三面围合，一侧开敞。', 'active', 'U形', '[]', 'f62917b4fb74ca95794dbc1e5bb63daa'),
('six_dim_A', 'PD-折叠串片', '折叠串片', 'PD', 2118, '["连片折屏"]', '多片靠铰接串成可折线展开的整体。', 'active', '折叠串片', '[]', 'f62917b4fb74ca95794dbc1e5bb63daa'),
('six_dim_A', 'PD-圆弧围合', '圆弧围合', 'PD', 2119, '["弧形围屏"]', '主体沿圆弧包围使用区，区别多个直段形成的折角。', 'active', '圆弧围合', '[]', 'f62917b4fb74ca95794dbc1e5bb63daa'),
('six_dim_B', 'PD-单片屏面', '单片屏面', 'PD', 2120, '["整片屏板"]', '一个完整板面，无可见模块拼接。', 'active', '单片屏面', '[]', 'e7bfa646956e763a5b9063dbb4e0fdaf'),
('six_dim_B', 'PD-复合屏面', '复合屏面', 'PD', 2121, '["组合饰面屏"]', '同一屏面由两种以上面板区域拼成，区别单一板面上的印刷图案。', 'active', '复合屏面', '[]', 'e7bfa646956e763a5b9063dbb4e0fdaf'),
('six_dim_B', 'PD-透明屏面', '透明屏面', 'PD', 2122, '["透视屏面"]', '可透过板面清楚看到另一侧，材质待查。', 'active', '透明屏面', '[]', 'e7bfa646956e763a5b9063dbb4e0fdaf'),
('six_dim_B', 'PD-吸声包面', '吸声包面', 'PD', 2123, '["声学包面"]', '包覆声学材料的面层，需产品资料佐证。', 'active', '吸声包面', '[]', 'e7bfa646956e763a5b9063dbb4e0fdaf'),
('six_dim_C', 'PD-L接', 'L接', 'PD', 2124, '["L形连接"]', '两直段在各自端点近直角相接，形成两向节点。', 'active', 'L接', '[]', '97d172a7a3a15c3f37b3ed669d2a4038'),
('six_dim_C', 'PD-壁侧接头', '壁侧接头', 'PD', 2125, '["靠墙接头"]', '屏体端部与墙面之间有专用连接件。', 'active', '壁侧接头', '[]', '97d172a7a3a15c3f37b3ed669d2a4038'),
('six_dim_D', 'PD-滚轮底座', '滚轮底座', 'PD', 2126, '[]', '与「脚轮移动」合并。底座下方可见脚轮或万向轮。', 'disabled', '滚轮底座', '["脚轮底座"]', '5471ddbafdc219743fb74d263b9aeb2d'),
('six_dim_F', 'PD-重组', '重组', 'PD', 2127, '["重新组合"]', '单元可重新连接成不同布置。', 'active', '重组', '[]', '3ff45e4d55e19d2705936e846f4631fa'),
('six_dim_F', 'PD-书写', '书写', 'PD', 2128, '["板面书写"]', '表面允许直接书写，若能重复擦除需有板面说明。', 'active', '书写', '[]', '3ff45e4d55e19d2705936e846f4631fa'),
('six_dim_F', 'PD-吸声', '吸声', 'PD', 2129, '["吸音功能"]', '有吸收室内反射声的资料，隔声量不能代替。', 'active', '吸声', '[]', '3ff45e4d55e19d2705936e846f4631fa'),
('six_dim_A', 'OF-单体方舱', '单体方舱', 'OF', 2130, '["方箱单舱"]', '单舱平面近方正直角，无拼接舱段。', 'active', '单体方舱', '[]', 'e63c1d82baf4d7733702945e11508fd3'),
('six_dim_A', 'OF-圆角舱', '圆角舱', 'OF', 2131, '["弧角舱"]', '舱体外侧转角为明显圆弧，核对半径。', 'active', '圆角舱', '[]', 'e63c1d82baf4d7733702945e11508fd3'),
('six_dim_A', 'OF-长条舱', '长条舱', 'OF', 2132, '["狭长舱体"]', '舱体一轴显著长于另一轴，人数另查。', 'active', '长条舱', '[]', 'e63c1d82baf4d7733702945e11508fd3'),
('six_dim_A', 'OF-并舱组合', '并舱组合', 'OF', 2133, '["组合舱"]', '多个独立舱体通过接口组合，区别一舱多间。', 'active', '并舱组合', '[]', 'e63c1d82baf4d7733702945e11508fd3'),
('six_dim_B', 'OF-半透墙面', '半透墙面', 'OF', 2134, '["半透明舱壁"]', '侧面透光但难以清楚辨认舱内物体。', 'active', '半透墙面', '[]', 'ac66bfc19d2784d2edb3a90d33f0c266'),
('six_dim_B', 'OF-双面透视', '双面透视', 'OF', 2135, '["对向透视面"]', '相对的两个舱面可透视，非单面双向可看。', 'active', '双面透视', '[]', 'ac66bfc19d2784d2edb3a90d33f0c266'),
('six_dim_B', 'OF-内置工作面', '内置工作面', 'OF', 2136, '["舱内桌面"]', '舱体内部有固定工作台板。', 'active', '内置工作面', '[]', 'ac66bfc19d2784d2edb3a90d33f0c266'),
('six_dim_C', 'OF-单扇门铰', '单扇门铰', 'OF', 2137, '["单门合页"]', '单扇舱门通过铰轴连到门框。', 'active', '单扇门铰', '[]', '530572091ff4e259730b519c7fe4eae8'),
('six_dim_C', 'OF-移门接口', '移门接口', 'OF', 2138, '["滑门接合位"]', '门扇通过滑轮或槽轨与舱体连接。', 'active', '移门接口', '[]', '530572091ff4e259730b519c7fe4eae8'),
('six_dim_C', 'OF-设备检修口', '设备检修口', 'OF', 2139, '["设备维护口"]', '有供维护设备的开口，区别普通通风缝。', 'active', '设备检修口', '[]', '530572091ff4e259730b519c7fe4eae8'),
('six_dim_C', 'OF-拼舱接头', '拼舱接头', 'OF', 2140, '["舱段连接件"]', '相邻舱段接缝有可连接的法兰或拼件。', 'active', '拼舱接头', '[]', '530572091ff4e259730b519c7fe4eae8'),
('six_dim_D', 'OF-内藏脚轮', '内藏脚轮', 'OF', 2141, '[]', '与「隐藏脚轮」合并。轮体藏在柜底裙边内。', 'disabled', '内藏脚轮', '[]', '41b73d3e5abbea84685a81057d61dfae'),
('six_dim_F', 'OF-占用指示', '占用指示', 'OF', 2142, '["使用状态提示"]', '有能切换空闲与使用状态的指示装置。', 'active', '占用指示', '[]', 'bf0eb5a0c2f38ad5bf4e3e5d61642648'),
('six_dim_A', 'OF-单片竖面', '单片竖面', 'OF', 2143, '["独立面板"]', '单块连续板面竖直布置，两侧无折翼。板架的脚轮与支脚另记。', 'active', '单片竖面', '[]', '96cdffefaf12d81029cc19da04518114'),
('six_dim_A', 'OF-独立面板', '独立面板', 'OF', 2144, '[]', '与「单片竖面」合并。单片板面竖直布置，核对独立面板。', 'disabled', '独立面板', '[]', '96cdffefaf12d81029cc19da04518114'),
('six_dim_A', 'OF-立式讲台', '立式讲台', 'OF', 2145, '["落地讲台"]', '讲台从地面延伸到站立讲稿高度。', 'active', '立式讲台', '[]', '96cdffefaf12d81029cc19da04518114'),
('six_dim_A', 'OF-台上讲台', '台上讲台', 'OF', 2146, '["桌面讲台"]', '短台身放在其他桌面上承托讲稿。', 'active', '台上讲台', '[]', '96cdffefaf12d81029cc19da04518114'),
('six_dim_B', 'OF-双面白板', '双面白板', 'OF', 2147, '["双面书写板"]', '同一块板正反均为可写白板面。', 'active', '双面白板', '[]', 'ad034f1c41d1e587430d05d663b920d7'),
('six_dim_B', 'OF-倾斜讲稿面', '倾斜讲稿面', 'OF', 2148, '["斜面讲稿板"]', '讲稿托面朝发言者倾斜，查下缘挡条。', 'active', '倾斜讲稿面', '[]', 'ad034f1c41d1e587430d05d663b920d7'),
('six_dim_B', 'OF-开放托面', '开放托面', 'OF', 2149, '["敞口托面"]', '承托面敞开，无整面盖板遮挡。', 'active', '开放托面', '[]', 'f5d6904e2c136ed761dd8ed7163bd797'),
('six_dim_B', 'OF-翻转板', '翻转板', 'OF', 2150, '["翻面板"]', '板面以支点为轴翻面，区别整架旋转。', 'active', '翻转板', '[]', 'ad034f1c41d1e587430d05d663b920d7'),
('six_dim_C', 'OF-多板横接', '多板横接', 'OF', 2151, '["横向拼板"]', '多块板在左右边缘顺次拼接。', 'active', '多板横接', '[]', '1c5996faa247428befaed0f34e8cfc39'),
('six_dim_C', 'OF-挂笔槽', '挂笔槽', 'OF', 2152, '["放笔槽"]', '板边有可卡住或搁置笔的长槽。', 'active', '挂笔槽', '[]', '1c5996faa247428befaed0f34e8cfc39'),
('six_dim_C', 'OF-托盘', '托盘', 'OF', 2153, '["置物托盘"]', '独立盘状附件用于承放小件，标明安装部位。', 'active', '托盘', '[]', 'ce5d6662a2b644ae97d1990b75c9c9d8'),
('six_dim_C', 'OF-线缆接口', '线缆接口', 'OF', 2154, '["接线端口"]', '可插接电源或信号线的接口座，区别只让线缆通过的孔口。', 'active', '线缆接口', '[]', '1c5996faa247428befaed0f34e8cfc39'),
('six_dim_D', 'OF-双柱架', '双柱架', 'OF', 2155, '["双立柱架"]', '两条竖柱共同托起面板或设备。', 'active', '双柱架', '[]', 'e4fff7ab86101abe13843f152b551e3d'),
('six_dim_D', 'OF-台面底座', '台面底座', 'OF', 2156, '["台上支座"]', '底盘安放在另一件家具的工作面上，区别落地的支架。', 'active', '台面底座', '[]', 'e4fff7ab86101abe13843f152b551e3d'),
('six_dim_F', 'OF-可擦写', '可擦写', 'OF', 2157, '["可写可擦"]', '表面可反复书写并擦除，确认适用笔具。', 'active', '可擦写', '[]', '0827c25ea33edd104d6d59fa851edcd1'),
('six_dim_F', 'OF-磁吸', '磁吸', 'OF', 2158, '["磁性吸附"]', '板面可吸附磁性附件，区别用磁力拼接两块板。', 'active', '磁吸', '[]', '0827c25ea33edd104d6d59fa851edcd1'),
('six_dim_A', 'OF-立柱式', '立柱式', 'OF', 2159, '["单杆显示架"]', '显示设备由一根主立柱托起，区别双柱门架。', 'active', '立柱式', '[]', '94d1a995c7df42086bcc6bdce4902833'),
('six_dim_A', 'OF-柜载式', '柜载式', 'OF', 2160, '["带柜显示架"]', '显示设备支承件与下方柜体连成一组。', 'active', '柜载式', '[]', '94d1a995c7df42086bcc6bdce4902833'),
('six_dim_A', 'OF-门架式', '门架式', 'OF', 2161, '["龙门显示架"]', '两侧立柱与上横梁构成门形开口。', 'active', '门架式', '[]', '94d1a995c7df42086bcc6bdce4902833'),
('six_dim_A', 'OF-双面显示架', '双面显示架', 'OF', 2162, '["背向双屏架"]', '两相背的方向各有屏幕安装位，区别同侧双屏。', 'active', '双面显示架', '[]', '94d1a995c7df42086bcc6bdce4902833'),
('six_dim_B', 'OF-显示安装面', '显示安装面', 'OF', 2163, '["屏幕安装面"]', '供显示支架或屏体定位的承装平面。', 'active', '显示安装面', '[]', '1ac72473c998ddb110de495855d8092b'),
('six_dim_B', 'OF-设备托面', '设备托面', 'OF', 2164, '["设备搁面"]', '承放设备的工作平面，区别有独立挡边的托盘。', 'active', '设备托面', '[]', 'b8448145a4775f7874aff0d0ac54b8a3'),
('six_dim_B', 'OF-检修开口', '检修开口', 'OF', 2165, '["检修孔"]', '维护通道有真实开孔，区别可拆检修面板。', 'active', '检修开口', '[]', '1ac72473c998ddb110de495855d8092b'),
('six_dim_B', 'OF-投影面', '投影面', 'OF', 2166, '["投影幕面"]', '有承接投影画面的平整幕面，放置投影机的托板另记设备托面。', 'active', '投影面', '[]', '1ac72473c998ddb110de495855d8092b'),
('six_dim_C', 'OF-设备孔板', '设备孔板', 'OF', 2167, '["设备安装孔板"]', '板上有规则安装孔位供设备固定，区别通风孔。', 'active', '设备孔板', '[]', 'cd1f275d563b2ce5c088b75998a172a9'),
('six_dim_C', 'OF-外接推手', '外接推手', 'OF', 2168, '["外装推把"]', '额外推把装在主体外侧，从侧面看明显伸出车身。', 'active', '外接推手', '[]', 'cd1f275d563b2ce5c088b75998a172a9'),
('six_dim_C', 'OF-设备槽', '设备槽', 'OF', 2169, '["设备容纳槽"]', '有承放设备本体的凹槽，槽壁限制物品移动，区别布线槽。', 'active', '设备槽', '[]', 'cd1f275d563b2ce5c088b75998a172a9'),
('six_dim_D', 'OF-固定立柱', '固定立柱', 'OF', 2170, '["固定支柱"]', '立柱位置固定，设备由柱身承托。', 'active', '固定立柱', '[]', '466c6456ff2bc53613ce667bfd7ff9bf'),
('six_dim_D', 'OF-落地柜体', '落地柜体', 'OF', 2171, '[]', '与「箱式落地」合并。箱体底部连续接地并传递载荷，未露出独立支腿。', 'disabled', '落地柜体', '[]', '466c6456ff2bc53613ce667bfd7ff9bf'),
('six_dim_F', 'OF-俯仰', '俯仰', 'OF', 2172, '["上下倾角调节"]', '安装部件绕横轴上下倾转，区别水平旋转。', 'active', '俯仰', '[]', '58d0ccef1c6b7520843ba721b9f4cd99'),
('six_dim_F', 'OF-理线', '理线', 'OF', 2173, '["线缆整理","线材管理"]', '线缆有专门路径或固定件，区别单一孔口。', 'active', '理线', '[]', '053b4e4a64098ae26ebfdebee703695c'),
('six_dim_A', 'FC-立柱式', '立柱式', 'FC', 2174, '["单杆显示架"]', '显示设备由一根主立柱托起，区别双柱门架。', 'active', '立柱式', '[]', '94d1a995c7df42086bcc6bdce4902833'),
('six_dim_A', 'FC-柜载式', '柜载式', 'FC', 2175, '["带柜显示架"]', '显示设备支承件与下方柜体连成一组。', 'active', '柜载式', '[]', '94d1a995c7df42086bcc6bdce4902833'),
('six_dim_A', 'FC-门架式', '门架式', 'FC', 2176, '["龙门显示架"]', '两侧立柱与上横梁构成门形开口。', 'active', '门架式', '[]', '94d1a995c7df42086bcc6bdce4902833'),
('six_dim_A', 'FC-双面显示架', '双面显示架', 'FC', 2177, '["背向双屏架"]', '两相背的方向各有屏幕安装位，区别同侧双屏。', 'active', '双面显示架', '[]', '94d1a995c7df42086bcc6bdce4902833'),
('six_dim_B', 'FC-显示安装面', '显示安装面', 'FC', 2178, '["屏幕安装面"]', '供显示支架或屏体定位的承装平面。', 'active', '显示安装面', '[]', '1ac72473c998ddb110de495855d8092b'),
('six_dim_B', 'FC-设备托面', '设备托面', 'FC', 2179, '["设备搁面"]', '承放设备的工作平面，区别有独立挡边的托盘。', 'active', '设备托面', '[]', '1ac72473c998ddb110de495855d8092b'),
('six_dim_B', 'FC-检修开口', '检修开口', 'FC', 2180, '["检修孔"]', '维护通道有真实开孔，区别可拆检修面板。', 'active', '检修开口', '[]', '1ac72473c998ddb110de495855d8092b'),
('six_dim_B', 'FC-投影面', '投影面', 'FC', 2181, '["投影幕面"]', '有承接投影画面的平整幕面，放置投影机的托板另记设备托面。', 'active', '投影面', '[]', '1ac72473c998ddb110de495855d8092b'),
('six_dim_C', 'FC-设备孔板', '设备孔板', 'FC', 2182, '["设备安装孔板"]', '板上有规则安装孔位供设备固定，区别通风孔。', 'active', '设备孔板', '[]', 'cd1f275d563b2ce5c088b75998a172a9'),
('six_dim_C', 'FC-显示器挂接', '显示器挂接', 'FC', 2183, '["屏幕挂接"]', '显示器背部与挂架扣合或螺接，规格另核。', 'active', '显示器挂接', '[]', 'cd1f275d563b2ce5c088b75998a172a9'),
('six_dim_C', 'FC-外接推手', '外接推手', 'FC', 2184, '["外装推把"]', '额外推把装在主体外侧，从侧面看明显伸出车身。', 'active', '外接推手', '[]', 'cd1f275d563b2ce5c088b75998a172a9'),
('six_dim_C', 'FC-设备槽', '设备槽', 'FC', 2185, '["设备容纳槽"]', '有承放设备本体的凹槽，槽壁限制物品移动，区别布线槽。', 'active', '设备槽', '[]', 'cd1f275d563b2ce5c088b75998a172a9'),
('six_dim_D', 'FC-配重底盘', '配重底盘', 'FC', 2186, '["加重底座"]', '底部用集中自重抵抗偏心，查配重结构。', 'active', '配重底盘', '[]', '466c6456ff2bc53613ce667bfd7ff9bf'),
('six_dim_D', 'FC-固定立柱', '固定立柱', 'FC', 2187, '["固定支柱"]', '立柱位置固定，设备由柱身承托。', 'active', '固定立柱', '[]', '466c6456ff2bc53613ce667bfd7ff9bf'),
('six_dim_D', 'FC-落地柜体', '落地柜体', 'FC', 2188, '[]', '与「箱式落地」合并。箱体底部连续接地并传递载荷，未露出独立支腿。', 'disabled', '落地柜体', '[]', '466c6456ff2bc53613ce667bfd7ff9bf'),
('six_dim_F', 'FC-升降', '升降', 'FC', 2189, '["升降设备架"]', '推车上的设备架相对车体可上下调整。', 'active', '升降', '[]', '487e1f6a8fcffeac8883e12d3ce7cc35'),
('six_dim_F', 'FC-俯仰', '俯仰', 'FC', 2190, '["上下倾角调节"]', '安装部件绕横轴上下倾转，区别水平旋转。', 'active', '俯仰', '[]', '487e1f6a8fcffeac8883e12d3ce7cc35'),
('six_dim_F', 'FC-旋转', '旋转', 'FC', 2191, '["显示架转向"]', '显示架相对车体绕轴转向，不含整车转弯。', 'active', '旋转', '[]', '487e1f6a8fcffeac8883e12d3ce7cc35'),
('six_dim_F', 'FC-理线', '理线', 'FC', 2192, '["线缆整理","线材管理"]', '线缆有专门路径或固定件，区别单一孔口。', 'active', '理线', '[]', '487e1f6a8fcffeac8883e12d3ce7cc35'),
('six_dim_A', 'OF-长条箱', '长条箱', 'OF', 2193, '["条形花槽"]', '花槽沿单一直线狭长展开。', 'active', '长条箱', '[]', '8d5523c3353fe18a973d48cb38fc5064'),
('six_dim_A', 'OF-拐角箱', '拐角箱', 'OF', 2194, '["转角花箱"]', '箱体两段在角部转折，沿相邻两边布置。', 'active', '拐角箱', '[]', '8d5523c3353fe18a973d48cb38fc5064'),
('six_dim_A', 'OF-独立模块', '独立箱体单元', 'OF', 2195, '["独立花箱单元"]', '单个花箱四周封闭且自带完整底部，不依赖相邻箱体成形。', 'active', '独立模块', '[]', '8d5523c3353fe18a973d48cb38fc5064'),
('six_dim_B', 'OF-开口箱体', '开口箱体', 'OF', 2196, '["敞口箱"]', '箱体上部敞口，便于放入花盆或内胆。', 'active', '开口箱体', '[]', 'eea53476b2ff10cfe87bf20aa573b027'),
('six_dim_B', 'OF-箱盖兼置物面', '箱盖兼置物面', 'OF', 2197, '["置物箱盖"]', '箱盖闭合后可作水平搁台，核实承载用途。', 'active', '箱盖兼置物面', '[]', 'eea53476b2ff10cfe87bf20aa573b027'),
('six_dim_B', 'OF-透空格', '透空格', 'OF', 2198, '["通透格"]', '格内前后贯通，无实背板。', 'active', '透空格', '[]', 'eea53476b2ff10cfe87bf20aa573b027'),
('six_dim_B', 'OF-隔断组合面', '隔断组合面', 'OF', 2199, '["花箱连屏"]', '花箱与竖向隔板形成复合分隔面。', 'active', '隔断组合面', '[]', 'eea53476b2ff10cfe87bf20aa573b027'),
('six_dim_C', 'OF-模块拼接', '模块拼接', 'OF', 2200, '["单元接合"]', '相邻单元通过配套拼件接成总成。', 'active', '模块拼接', '[]', 'fab47214b6f329996e13ae68a3b595e8'),
('six_dim_C', 'OF-装饰格栅', '装饰格栅', 'OF', 2201, '["格栅饰条"]', '连续条栅作为外部装饰，区别实际通风口。', 'active', '装饰格栅', '[]', 'fab47214b6f329996e13ae68a3b595e8'),
('six_dim_C', 'OF-排水接头', '排水接头', 'OF', 2202, '["排水管接口"]', '箱体下方设有外接排水管的接口。', 'active', '排水接头', '[]', 'fab47214b6f329996e13ae68a3b595e8'),
('six_dim_C', 'OF-花盆定位', '花盆定位', 'OF', 2203, '["花盆限位"]', '挡圈或凹位限制盆体移动。', 'active', '花盆定位', '[]', 'fab47214b6f329996e13ae68a3b595e8'),
('six_dim_D', 'OF-架空底脚', '架空底脚', 'OF', 2204, '["离地支脚"]', '支脚使箱体底板明显离开地面。', 'active', '架空底脚', '[]', '91b8394b5d6f87e859445730ae13c14c'),
('six_dim_F', 'OF-分隔', '分隔', 'OF', 2205, '["空间分隔"]', '通过箱体或屏面划分相邻空间，核对组合用途。', 'active', '分隔', '[]', '3c3fe9898a337b8d0a95419d77f3fc86'),
('six_dim_F', 'OF-可移位', '可移位', 'OF', 2206, '[]', '与「移动」合并。整体可借助轮、滑脚等移位，区分部件滑动。', 'disabled', '可移位', '[]', '3c3fe9898a337b8d0a95419d77f3fc86'),
('six_dim_F', 'OF-保水', '保水', 'OF', 2207, '["蓄水"]', '有蓄水空间或保水构件，不能由封闭外观推断。', 'active', '保水', '[]', '3c3fe9898a337b8d0a95419d77f3fc86'),
('six_dim_F', 'OF-排水', '排水', 'OF', 2208, '["排出积水"]', '有将积水导出箱体的路径，查孔口或管接头。', 'active', '排水', '[]', '3c3fe9898a337b8d0a95419d77f3fc86'),
('six_dim_F', 'OF-可换内胆', '可换内胆', 'OF', 2209, '["可替换内盆"]', '内衬容器可整件提出替换。', 'active', '可换内胆', '[]', '3c3fe9898a337b8d0a95419d77f3fc86'),
('six_dim_A', 'PD-直轨组', '直轨组', 'PD', 2210, '["直线轨道组","一字轨道组"]', '沿轨道中心线看，全程同向延伸。屏片收拢时的折角不改变轨道走向。', 'active', '直轨组', '[]', '93e82d53c6dd947de7df5dabd9f27150'),
('six_dim_A', 'PD-折线轨组', '折线轨组', 'PD', 2211, '["转折轨道组"]', '轨道由两段以上直线经转角件相连。', 'active', '折线轨组', '[]', '93e82d53c6dd947de7df5dabd9f27150'),
('six_dim_A', 'PD-单侧收拢', '单侧收拢', 'PD', 2212, '[]', '全开后板片停在一侧，收纳方向归功能，主形按展开轨迹选择。', 'disabled', '单侧收拢', '[]', '93e82d53c6dd947de7df5dabd9f27150'),
('six_dim_A', 'PD-双侧收拢', '双侧收拢', 'PD', 2213, '[]', '全开后板片分别停在两端，收纳方向归功能，主形按展开轨迹选择。', 'disabled', '双侧收拢', '[]', '93e82d53c6dd947de7df5dabd9f27150'),
('six_dim_B', 'PD-封闭板面', '封闭板面', 'PD', 2214, '["实板屏面"]', '实面连续封闭，无通透格孔。', 'active', '封闭板面', '[]', 'ec63d9775b04537c725fb759d241cd49'),
('six_dim_B', 'PD-带门板片', '带门板片', 'PD', 2215, '["带通行门板"]', '活动隔板内自带可供通行的门扇。', 'active', '带门板片', '[]', 'ec63d9775b04537c725fb759d241cd49'),
('six_dim_B', 'PD-玻璃板片', '玻璃板片', 'PD', 2216, '["玻璃隔片"]', '板片主体由玻璃构成，透明度另判。', 'active', '玻璃板片', '[]', 'ec63d9775b04537c725fb759d241cd49'),
('six_dim_B', 'PD-双面装饰面', '双面装饰面', 'PD', 2217, '[]', '与「双面饰板」合并。正背两面各有独立饰面板，区别仅正面装饰、背部露出骨架。', 'disabled', '双面装饰面', '[]', 'ec63d9775b04537c725fb759d241cd49'),
('six_dim_D', 'PD-顶轨吊挂', '顶轨吊挂', 'PD', 2218, '["吊轨悬挂","上轨吊装"]', '重量由上方轨道吊轮承受，地面可仅导向。', 'active', '顶轨吊挂', '[]', 'fc0a34d6783e7c91f96b3a5bb3cd2dd7'),
('six_dim_D', 'PD-顶地轨道', '顶地轨道', 'PD', 2219, '["上下双轨"]', '顶部和地面各装一条轨道，核对承重端。', 'active', '顶地轨道', '[]', 'fc0a34d6783e7c91f96b3a5bb3cd2dd7'),
('six_dim_D', 'PD-侧仓内藏', '侧仓内藏', 'PD', 2220, '["侧藏式收屏"]', '收折的板片藏入一侧封闭仓内，收纳后不占用通道一侧的明面。', 'active', '侧仓内藏', '[]', 'fc0a34d6783e7c91f96b3a5bb3cd2dd7'),
('six_dim_D', 'PD-地面导轨', '地面导轨', 'PD', 2221, '["地面滑轨"]', '沿地面铺设轨道引导屏片，核对是否承重。', 'active', '地面导轨', '[]', 'fc0a34d6783e7c91f96b3a5bb3cd2dd7'),
('six_dim_F', 'PD-密封锁紧', '密封锁紧', 'PD', 2222, '["压封锁紧"]', '闭合后压紧密封条并锁定，核对上下压封机构。', 'active', '密封锁紧', '[]', 'ba5decf3bef47b2e5f1a88fd8114b867'),
('six_dim_A', 'OF-直边平台式', '直边平台式', 'OF', 2223, '["直沿升降台"]', '升降台前缘平直，无明显内凹操作口。', 'active', '直边平台式', '[]', '260c6fad85c50349dd5e92e9d5405081'),
('six_dim_A', 'OF-弧口平台式', '弧口平台式', 'OF', 2224, '["弧口升降台"]', '平台面向使用者的一侧内凹成弧。', 'active', '弧口平台式', '[]', '260c6fad85c50349dd5e92e9d5405081'),
('six_dim_A', 'OF-转角切角式', '转角切角式', 'OF', 2225, '["切角升降台"]', '平台侧后角有斜切边，能靠近桌面内角。', 'active', '转角切角式', '[]', '260c6fad85c50349dd5e92e9d5405081'),
('six_dim_A', 'OF-窄立柱式', '窄立柱式', 'OF', 2226, '["立柱升降台"]', '托面沿窄竖柱布置，区别横向平台底架。', 'active', '窄立柱式', '[]', '260c6fad85c50349dd5e92e9d5405081'),
('six_dim_A', 'OF-悬臂工作站式', '悬臂工作站式', 'OF', 2227, '["悬臂工作台"]', '屏幕或工作面从侧方悬臂伸出，底部无通宽座。', 'active', '悬臂工作站式', '[]', '260c6fad85c50349dd5e92e9d5405081'),
('six_dim_B', 'OF-单层工作面', '单层工作面', 'OF', 2228, '["单层操作面"]', '只有一个主要操作标高，无独立下层托面。', 'active', '单层工作面', '[]', 'c886bbc7f1854733ff422c3daedfc945'),
('six_dim_B', 'OF-双层工作面', '双层工作面', 'OF', 2229, '["双层操作面"]', '主面与键鼠区等分处上下两层。', 'active', '双层工作面', '[]', 'c886bbc7f1854733ff422c3daedfc945'),
('six_dim_B', 'OF-低位键盘托', '低位键盘托', 'OF', 2230, '["下沉键盘板"]', '键盘托板低于主平台，记录落差。', 'active', '低位键盘托', '[]', 'c886bbc7f1854733ff422c3daedfc945'),
('six_dim_B', 'OF-屏幕键盘分离面', '屏幕键盘分离面', 'OF', 2231, '["屏键分层托面"]', '屏幕与键盘由不同平面承托，调节另判。', 'active', '屏幕键盘分离面', '[]', 'c886bbc7f1854733ff422c3daedfc945'),
('six_dim_C', 'OF-独立键盘托', '独立键盘托', 'OF', 2232, '["分离式键盘板"]', '键盘由独立于主面板的托板支承。', 'active', '独立键盘托', '[]', 'a63a6aa54162703bd03415cd6d3b79c5'),
('six_dim_C', 'OF-可拆鼠标翼', '可拆鼠标翼', 'OF', 2233, '["可卸鼠标托"]', '鼠标侧板能完整卸下，区别左右滑移。', 'active', '可拆鼠标翼', '[]', 'a63a6aa54162703bd03415cd6d3b79c5'),
('six_dim_C', 'OF-屏幕接口', '屏幕安装接口', 'OF', 2234, '["屏幕固定接口"]', '支架末端有连接屏幕背板的机械孔位，区别视频信号插口。', 'active', '屏幕接口', '[]', 'a63a6aa54162703bd03415cd6d3b79c5'),
('six_dim_C', 'OF-可换平台', '可换平台', 'OF', 2235, '["可更换托面"]', '主承托平台可单独拆卸换装。', 'active', '可换平台', '[]', 'a63a6aa54162703bd03415cd6d3b79c5'),
('six_dim_C', 'OF-接线件', '接线件', 'OF', 2236, '["线缆连接件"]', '线端通过独立插接件或端子连接。', 'active', '接线件', '[]', 'a63a6aa54162703bd03415cd6d3b79c5'),
('six_dim_D', 'OF-台面自立底座', '台面自立底座', 'OF', 2237, '["桌面自立座"]', '底座直接置于桌面，不靠夹紧或钻孔固定。', 'active', '台面自立底座', '[]', 'df849a4460bd75cf173a0215fca756dd'),
('six_dim_D', 'OF-桌边夹', '桌边夹', 'OF', 2238, '["桌沿夹","桌板夹"]', '夹具上下夹紧桌板边缘，无需穿透板面。', 'active', '桌边夹', '[]', 'e63243372b7b7a295502917968c2a486'),
('six_dim_D', 'OF-穿孔螺栓', '穿孔螺栓', 'OF', 2239, '["穿桌螺栓"]', '螺杆穿过板面孔洞，在背面紧固，区别桌边夹。', 'active', '穿孔螺栓', '[]', '4729499f0cd67d8fdd4f03f2f588907e'),
('six_dim_D', 'OF-X形剪叉', 'X形剪叉', 'OF', 2240, '["剪叉架","X型剪叉"]', '两杆交叉铰接，开合改变承托高度。', 'active', 'X形剪叉', '[]', '2451ebfa945e12b4c46ba23d67c50ace'),
('six_dim_D', 'OF-立柱导向', '立柱导向', 'OF', 2241, '["导柱式"]', '滑座沿竖直立柱运行，柱体本身可不伸缩。', 'active', '立柱导向', '[]', '2451ebfa945e12b4c46ba23d67c50ace'),
('six_dim_D', 'OF-悬臂连杆', '悬臂连杆', 'OF', 2242, '["连杆悬臂"]', '铰接杆组从固定端挑出，远端托住活动平台。', 'active', '悬臂连杆', '[]', '2451ebfa945e12b4c46ba23d67c50ace'),
('six_dim_F', 'OF-垂直升降', '垂直升降', 'OF', 2243, '["直上直下"]', '升降时工作面主要沿竖直方向运动，平面偏移小。', 'active', '垂直升降', '[]', 'edfcca5cd9d69b9d3ed9a42fbb1077c2'),
('six_dim_F', 'OF-前摆升降', '前摆升降', 'OF', 2244, '["前移式升降"]', '上升同时向使用者前方伸出，核对最大前移量。', 'active', '前摆升降', '[]', 'edfcca5cd9d69b9d3ed9a42fbb1077c2'),
('six_dim_F', 'OF-弹簧助力', '弹簧助力', 'OF', 2245, '["弹簧辅助"]', '弹性元件分担升降所需的力，查机构资料。', 'active', '弹簧助力', '[]', 'edfcca5cd9d69b9d3ed9a42fbb1077c2'),
('six_dim_F', 'OF-档位锁', '档位锁', 'OF', 2246, '["分档锁止"]', '运动件能锁在若干离散位置，区别无级停留。', 'active', '档位锁', '[]', 'edfcca5cd9d69b9d3ed9a42fbb1077c2'),
('six_dim_F', 'OF-键盘托独立调节', '键盘托独立调节', 'OF', 2247, '["键盘托独立调位"]', '键盘托相对主要平台可单独改变位置或倾角。', 'active', '键盘托独立调节', '[]', 'edfcca5cd9d69b9d3ed9a42fbb1077c2'),
('six_dim_A', 'OF-短颈直连式', '短颈直连式', 'OF', 2248, '["短臂直连架"]', '安装座经短颈直达屏幕后板，没有长折臂。', 'active', '短颈直连式', '[]', 'd142a50263339af78bac7ae900d85aef'),
('six_dim_A', 'OF-多节关节折臂式', '多节关节折臂式', 'OF', 2249, '["多关节支臂"]', '两节以上臂段通过转轴折叠改变伸距。', 'active', '多节关节折臂式', '[]', 'd142a50263339af78bac7ae900d85aef'),
('six_dim_A', 'OF-立柱挂臂式', '立柱挂臂式', 'OF', 2250, '["立杆支臂"]', '竖柱上装有向侧面伸出的独立支臂。', 'active', '立柱挂臂式', '[]', 'd142a50263339af78bac7ae900d85aef'),
('six_dim_A', 'OF-共用横梁式', '共用横梁式', 'OF', 2251, '["横梁多屏架"]', '多个屏幕挂头共用一根水平承力梁。', 'active', '共用横梁式', '[]', 'd142a50263339af78bac7ae900d85aef'),
('six_dim_A', 'OF-多屏框架式', '多屏框架式', 'OF', 2252, '["多屏框架"]', '多根横竖杆组成安装框，形成多个屏位。', 'active', '多屏框架式', '[]', 'd142a50263339af78bac7ae900d85aef'),
('six_dim_A', 'OF-导轨多屏架', '导轨多屏架', 'OF', 2253, '["滑轨多屏支架"]', '多个挂头可沿同一导轨定位，区别固定横梁。', 'active', '导轨多屏架', '[]', 'd142a50263339af78bac7ae900d85aef'),
('six_dim_B', 'OF-接口板', '接口板', 'OF', 2254, '["屏幕转接板"]', '连接设备背部的平板上有安装孔位。', 'active', '接口板', '[]', 'b49ea98c84234846f6284c419f1f2b11'),
('six_dim_B', 'OF-横梁接口头', '横梁接口头', 'OF', 2255, '["横梁挂头"]', '屏幕连接头直接装在横梁上。', 'active', '横梁接口头', '[]', 'b49ea98c84234846f6284c419f1f2b11'),
('six_dim_B', 'OF-快拆头', '快拆头', 'OF', 2256, '["快卸接头"]', '连接头有独立释放机构，可迅速卸下屏体。', 'active', '快拆头', '[]', 'b49ea98c84234846f6284c419f1f2b11'),
('six_dim_C', 'OF-安装板', '安装板', 'OF', 2257, '["固定接板"]', '板件带固定孔，连接设备与承托端。', 'active', '安装板', '[]', 'b2ff913dd7310487070c16e25709a93b'),
('six_dim_C', 'OF-VESA接口', 'VESA接口', 'OF', 2258, '["VESA孔位"]', '背板孔距符合指定 VESA 安装规格，需核对尺寸。', 'active', 'VESA接口', '[]', 'b2ff913dd7310487070c16e25709a93b'),
('six_dim_C', 'OF-滑环', '立柱滑环', 'OF', 2259, '["立柱滑动抱箍"]', '抱环套在立柱外，可沿柱调位并锁定支臂，区别导电滑环。', 'active', '滑环', '[]', 'b2ff913dd7310487070c16e25709a93b'),
('six_dim_C', 'OF-扩臂', '扩臂', 'OF', 2260, '["扩展支臂"]', '在已有支架上追加一段或一路支臂。', 'active', '扩臂', '[]', 'b2ff913dd7310487070c16e25709a93b'),
('six_dim_C', 'OF-快拆扣', '快拆扣', 'OF', 2261, '["快卸卡扣"]', '扳动或按压扣件即可释放挂接件。', 'active', '快拆扣', '[]', 'b2ff913dd7310487070c16e25709a93b'),
('six_dim_C', 'OF-笔记本托盘', '笔记本托盘', 'OF', 2262, '["笔电托板"]', '盘面尺寸与限位件用于承托笔记本电脑。', 'active', '笔记本托盘', '[]', 'b2ff913dd7310487070c16e25709a93b'),
('six_dim_D', 'OF-台面配重自立', '台面配重自立', 'OF', 2263, '["配重桌座"]', '靠台面上加重底座平衡负载，核配重规格。', 'active', '台面配重自立', '[]', 'e810027ce2095d9cdfa39a3f581f2853'),
('six_dim_D', 'OF-直接壁装', '直接壁装', 'OF', 2264, '["直装墙面"]', '安装板直接固定在墙体上，区别挂入墙轨。', 'active', '直接壁装', '[]', 'e810027ce2095d9cdfa39a3f581f2853'),
('six_dim_D', 'OF-墙轨挂装', '墙轨挂装', 'OF', 2265, '["壁轨挂接"]', '挂座扣入预装墙轨，区别直接打孔壁装。', 'active', '墙轨挂装', '[]', '53188d8151d68799e9197c0e32740dd4'),
('six_dim_D', 'OF-屏风轨挂装', '屏风轨挂装', 'OF', 2266, '["屏轨挂装"]', '通过屏风上的承载轨固定，区别夹挂屏风上沿。', 'active', '屏风轨挂装', '[]', 'e810027ce2095d9cdfa39a3f581f2853'),
('six_dim_D', 'OF-横梁挂装', '横梁挂装', 'OF', 2267, '["挂梁式"]', '挂件接入横向承力梁，区别竖柱挂接。', 'active', '横梁挂装', '[]', 'e810027ce2095d9cdfa39a3f581f2853'),
('six_dim_F', 'OF-左右旋转', '左右旋转', 'OF', 2268, '["水平转向"]', '支臂或屏面绕竖轴向左右摆转。', 'active', '左右旋转', '[]', 'a24e5857de073b233f455b202886410f'),
('six_dim_F', 'OF-竖屏转向', '竖屏转向', 'OF', 2269, '["横竖屏切换"]', '屏面绕自身法线从横向转到竖向。', 'active', '竖屏转向', '[]', 'a24e5857de073b233f455b202886410f'),
('six_dim_F', 'OF-伸缩', '伸缩', 'OF', 2270, '["臂长伸缩"]', '支臂工作端相对安装座可拉远或推近，记录最远伸出距离。', 'active', '伸缩', '[]', 'a24e5857de073b233f455b202886410f'),
('six_dim_F', 'OF-限转', '限转', 'OF', 2271, '["旋转限位"]', '有限位件或设定限制可转过的角度。', 'active', '限转', '[]', 'a24e5857de073b233f455b202886410f'),
('six_dim_F', 'OF-独立调节', '独立调节', 'OF', 2272, '["分开调节"]', '各屏或各关节可分别定位，其他单元不跟随。', 'active', '独立调节', '[]', 'a24e5857de073b233f455b202886410f'),
('six_dim_F', 'OF-联动调节', '联动调节', 'OF', 2273, '["同步调节"]', '调节一处会带动另一处改变位置。', 'active', '联动调节', '[]', 'a24e5857de073b233f455b202886410f'),
('six_dim_A', 'OF-桥式架', '桥式架', 'OF', 2274, '["桥型增高架"]', '平台由两端局部支点承托，下方留贯通空间。两块完整侧板支承时选门式双侧架。', 'active', '桥式架', '[]', '35341ae9009f4e4b6b315426d85ce50f'),
('six_dim_A', 'OF-门式双侧架', '门式双侧架', 'OF', 2275, '["双侧板增高架"]', '完整左右侧板和上方顶板形成门框，下方无封闭箱体。', 'active', '门式双侧架', '[]', '35341ae9009f4e4b6b315426d85ce50f'),
('six_dim_A', 'OF-宽跨长条架', '宽跨长条架', 'OF', 2276, '["长跨增高架"]', '单块狭长托板跨越较宽设备区，支点距另核。', 'active', '宽跨长条架', '[]', '35341ae9009f4e4b6b315426d85ce50f'),
('six_dim_A', 'OF-平台柜箱式', '平台柜箱式', 'OF', 2277, '["箱式增高架"]', '顶部承显示器，下部为带储物空间的箱体。', 'active', '平台柜箱式', '[]', '35341ae9009f4e4b6b315426d85ce50f'),
('six_dim_A', 'OF-阶梯层架式', '阶梯层架式', 'OF', 2278, '["阶梯增高架"]', '多层承托面呈前后高低台阶。', 'active', '阶梯层架式', '[]', '35341ae9009f4e4b6b315426d85ce50f'),
('six_dim_B', 'OF-单层板', '单层板', 'OF', 2279, '["单板托面"]', '顶部只有一块承托板，无第二层板面。', 'active', '单层板', '[]', '59576973a94ea32051e31fbf2f35d1e4'),
('six_dim_B', 'OF-双托面', '双托面', 'OF', 2280, '["双承托面"]', '有两处独立承托面，核对并排或分层。', 'active', '双托面', '[]', '59576973a94ea32051e31fbf2f35d1e4'),
('six_dim_B', 'OF-下部置物面', '下部置物面', 'OF', 2281, '["下层搁板"]', '顶部承托板之下另设水平搁面。', 'active', '下部置物面', '[]', '59576973a94ea32051e31fbf2f35d1e4'),
('six_dim_B', 'OF-内嵌抽屉顶面', '内嵌抽屉顶面', 'OF', 2282, '["抽屉式托面"]', '上层托板下嵌有抽屉，区别单独放置屉盒。', 'active', '内嵌抽屉顶面', '[]', '59576973a94ea32051e31fbf2f35d1e4'),
('six_dim_C', 'OF-可拆隔板', '可拆隔板', 'OF', 2283, '["活动隔板"]', '分隔板可从槽口或挂点完整取出。', 'active', '可拆隔板', '[]', '231c18e929a20c55dc5c370febd485c1'),
('six_dim_C', 'OF-抽屉导槽', '抽屉导槽', 'OF', 2284, '["抽屉滑槽"]', '抽屉两侧有约束抽拉方向的沟槽。', 'active', '抽屉导槽', '[]', '231c18e929a20c55dc5c370febd485c1'),
('six_dim_C', 'OF-理线缺口', '理线缺口', 'OF', 2285, '["过线缺口"]', '板边留有开放缺口供线缆绕过。', 'active', '理线缺口', '[]', '231c18e929a20c55dc5c370febd485c1'),
('six_dim_C', 'OF-拼接边', '拼接边', 'OF', 2286, '["对接边"]', '相邻托架边沿有用于对合的接触面或槽口。', 'active', '拼接边', '[]', '231c18e929a20c55dc5c370febd485c1'),
('six_dim_D', 'OF-桌面四脚', '桌面四脚', 'OF', 2287, '["台上四脚"]', '四只小脚独立接触宿主桌面。', 'active', '桌面四脚', '[]', '1bf4c2e9d1d1ff0f7c05b95c70c11a96'),
('six_dim_D', 'OF-双侧板', '双侧板', 'OF', 2288, '["侧板承托"]', '左右两块竖板分担上部荷载，下部留空。', 'active', '双侧板', '[]', '1bf4c2e9d1d1ff0f7c05b95c70c11a96'),
('six_dim_D', 'OF-底框一体', '底框一体', 'OF', 2289, '["整体底框"]', '底部框架与主体形成连续支撑，核对连接方式。', 'active', '底框一体', '[]', '1bf4c2e9d1d1ff0f7c05b95c70c11a96'),
('six_dim_D', 'OF-脚垫垫高', '脚垫垫高', 'OF', 2290, '["增高脚垫"]', '附加脚垫使托架整体抬高，记录增高量。', 'active', '脚垫垫高', '[]', '1bf4c2e9d1d1ff0f7c05b95c70c11a96'),
('six_dim_D', 'OF-桌边固定', '桌边固定', 'OF', 2291, '["桌沿固定"]', '支点位于桌板边缘，未确认夹具或螺钉时使用，明确夹装则选桌边夹。', 'active', '桌边固定', '[]', '1bf4c2e9d1d1ff0f7c05b95c70c11a96'),
('six_dim_F', 'OF-固定增高', '固定增高', 'OF', 2292, '["定高抬升"]', '通过固定高度的台架抬高设备，无升降行程。', 'active', '固定增高', '[]', 'eab7028e38c5eac2774dfb9993d47888'),
('six_dim_F', 'OF-键盘下收纳', '架下收纳键盘', 'OF', 2293, '["架下键盘位"]', '平台下方有足够净空将键盘完整推入，区别键盘托板下另有抽屉。', 'active', '键盘下收纳', '[]', 'eab7028e38c5eac2774dfb9993d47888'),
('six_dim_A', 'OF-直条托', '直条托', 'OF', 2294, '["条形键盘托"]', '键盘托横向呈窄长直板，前缘不内凹。', 'active', '直条托', '[]', '63c824cbcf2062c485bf542ed16aa658'),
('six_dim_A', 'OF-前缘弧口托', '前缘弧口托', 'OF', 2295, '["月牙口键盘托"]', '托板前沿中央向内弯出操作凹口。', 'active', '前缘弧口托', '[]', '63c824cbcf2062c485bf542ed16aa658'),
('six_dim_A', 'OF-转角切角托', '转角切角托', 'OF', 2296, '["切角键盘托"]', '托板后角被切去以避开转角台面。', 'active', '转角切角托', '[]', '63c824cbcf2062c485bf542ed16aa658'),
('six_dim_A', 'OF-带鼠标副翼', '带鼠标副翼', 'OF', 2297, '["带侧翼键盘托"]', '键盘主板侧边伸出额外鼠标承托区。', 'active', '带鼠标副翼', '[]', '63c824cbcf2062c485bf542ed16aa658'),
('six_dim_A', 'OF-分体键鼠托', '分体键鼠托', 'OF', 2298, '["分离式键鼠托"]', '键盘和鼠标各有分开的托板，区别一体加宽。', 'active', '分体键鼠托', '[]', '63c824cbcf2062c485bf542ed16aa658'),
('six_dim_B', 'OF-平托面', '平托面', 'OF', 2299, '["平置托板"]', '托板主体近水平，无明显倾角。', 'active', '平托面', '[]', '9a2ec6fe8f6241244cdcd1373cf08018'),
('six_dim_B', 'OF-前缘软垫', '前缘软垫', 'OF', 2300, '["腕托软垫"]', '靠近手腕一边有软质承托条。', 'active', '前缘软垫', '[]', '9a2ec6fe8f6241244cdcd1373cf08018'),
('six_dim_B', 'OF-独立鼠标面', '独立鼠标面', 'OF', 2301, '["鼠标副板"]', '鼠标操作区有独立托面，区别同板贴垫。', 'active', '独立鼠标面', '[]', '9a2ec6fe8f6241244cdcd1373cf08018'),
('six_dim_B', 'OF-收纳抽板', '收纳抽板', 'OF', 2302, '["抽出式托板"]', '可推入主面下方的抽拉板。', 'active', '收纳抽板', '[]', '9a2ec6fe8f6241244cdcd1373cf08018'),
('six_dim_B', 'OF-边沿挡条', '边沿挡条', 'OF', 2303, '["防落边条"]', '边线有高出托面的止滑条。', 'active', '边沿挡条', '[]', '9a2ec6fe8f6241244cdcd1373cf08018'),
('six_dim_C', 'OF-滑轨连接', '滑轨连接', 'OF', 2304, '["导轨连接"]', '两端通过轨条和滑座相接，允许直线运动。', 'active', '滑轨连接', '[]', '6e96cdc1843b938e88e9114134c6b9ec'),
('six_dim_C', 'OF-托板快拆', '托板快拆', 'OF', 2305, '["快卸托板"]', '释放连接件后托板可单独取下。', 'active', '托板快拆', '[]', '6e96cdc1843b938e88e9114134c6b9ec'),
('six_dim_C', 'OF-鼠标侧翼', '鼠标侧翼', 'OF', 2306, '["鼠标翼板"]', '键盘板旁侧有外伸小板放置鼠标。', 'active', '鼠标侧翼', '[]', '6e96cdc1843b938e88e9114134c6b9ec'),
('six_dim_C', 'OF-支臂转接', '支臂转接', 'OF', 2307, '["臂端转接","支臂转接接口"]', '支臂与另一类托件通过转接部件相接。', 'active', '支臂转接', '[]', '6e96cdc1843b938e88e9114134c6b9ec'),
('six_dim_C', 'OF-桌下挡块', '桌下挡块', 'OF', 2308, '["台下限位块"]', '桌板下有实体止挡限制滑车终点。', 'active', '桌下挡块', '[]', '6e96cdc1843b938e88e9114134c6b9ec'),
('six_dim_D', 'OF-桌下导轨螺装', '桌下导轨螺装', 'OF', 2309, '["桌底螺固滑轨"]', '导轨用螺钉固定在桌板下表面。', 'active', '桌下导轨螺装', '[]', 'c71887f46e9de44166f84bd387ae8c72'),
('six_dim_D', 'OF-托架悬臂', '托架悬臂', 'OF', 2310, '["悬挑托架"]', '托架只有一端固定，另一端伸出承托。', 'active', '托架悬臂', '[]', 'c71887f46e9de44166f84bd387ae8c72'),
('six_dim_D', 'OF-固定支座', '固定支座', 'OF', 2311, '["定式支承座"]', '支承件刚性固定在宿主表面，使用时无滑移或转动关节。', 'active', '固定支座', '[]', 'c71887f46e9de44166f84bd387ae8c72'),
('six_dim_F', 'OF-抽拉', '抽拉', 'OF', 2312, '["推拉伸出"]', '托件沿前后方向拉出后能推回。', 'active', '抽拉', '[]', 'd3ab1bad191c252542013bc2c354109e'),
('six_dim_F', 'OF-高度调节', '托板高度调节', 'OF', 2313, '["托板调高"]', '托板相对于主桌面可改变标高，整张桌子一起升降不算。', 'active', '高度调节', '[]', 'd3ab1bad191c252542013bc2c354109e'),
('six_dim_F', 'OF-旋转收纳', '旋转收纳', 'OF', 2314, '["回转收纳"]', '托件转到桌板下方或侧边收好。', 'active', '旋转收纳', '[]', 'd3ab1bad191c252542013bc2c354109e'),
('six_dim_F', 'OF-左右换位', '左右换位', 'OF', 2315, '["左右互换"]', '配件可从主体一侧换到另一侧，区别小幅横移。', 'active', '左右换位', '[]', 'd3ab1bad191c252542013bc2c354109e'),
('six_dim_A', 'OF-吊笼式', '吊笼式', 'OF', 2316, '["悬吊主机架"]', '设备置于从桌下悬挂的围框内。', 'active', '吊笼式', '[]', '87fb1aaa16e8a2884a18a9a0111204e1'),
('six_dim_A', 'OF-竖插槽式', '竖插槽式', 'OF', 2317, '["立插托架"]', '设备竖直插入窄槽，由侧边限制倾斜。', 'active', '竖插槽式', '[]', '87fb1aaa16e8a2884a18a9a0111204e1'),
('six_dim_A', 'OF-横托盘式', '横托盘式', 'OF', 2318, '["平置设备托"]', '设备平放在横向展开的盘面上。', 'active', '横托盘式', '[]', '87fb1aaa16e8a2884a18a9a0111204e1'),
('six_dim_A', 'OF-束带托架', '束带托架', 'OF', 2319, '["绑带式托架"]', '柔性带绕过设备承担固定或吊托作用。', 'active', '束带托架', '[]', '87fb1aaa16e8a2884a18a9a0111204e1'),
('six_dim_A', 'OF-双爪夹持', '双爪夹持', 'OF', 2320, '["双夹爪托"]', '两个相向爪件夹住设备两侧。', 'active', '双爪夹持', '[]', '87fb1aaa16e8a2884a18a9a0111204e1'),
('six_dim_A', 'OF-立式托架', '立式托架', 'OF', 2321, '["直立设备架"]', '设备以近竖直姿态抵靠背撑，下沿有托点。', 'active', '立式托架', '[]', '87fb1aaa16e8a2884a18a9a0111204e1'),
('six_dim_B', 'OF-束带背板', '束带背板', 'OF', 2322, '["绑带背板"]', '支承背板设有穿带孔或束带固定位。', 'active', '束带背板', '[]', '113675c251872b669057cd8229340060'),
('six_dim_B', 'OF-散热孔托板', '散热孔托板', 'OF', 2323, '["通风托板"]', '板面贯穿开孔供设备通风。', 'active', '散热孔托板', '[]', '113675c251872b669057cd8229340060'),
('six_dim_B', 'OF-分节承托', '分节承托', 'OF', 2324, '["分段式支承"]', '承托区分成多个相连的段，查可否独立调整。', 'active', '分节承托', '[]', '113675c251872b669057cd8229340060'),
('six_dim_B', 'OF-可收放挡片', '可收放挡片', 'OF', 2325, '["活动止挡片"]', '边缘挡片能翻起限位或收平。', 'active', '可收放挡片', '[]', '113675c251872b669057cd8229340060'),
('six_dim_C', 'OF-侧限位', '侧限位', 'OF', 2326, '["侧向挡块"]', '两侧凸起限制设备横向移动。', 'active', '侧限位', '[]', 'e2d07aee06e6a58b7fd06f32d99c3ff0'),
('six_dim_C', 'OF-束带', '束带', 'OF', 2327, '["固定绑带"]', '柔性带穿过扣位并绕住设备。', 'active', '束带', '[]', 'e2d07aee06e6a58b7fd06f32d99c3ff0'),
('six_dim_C', 'OF-壁轨转接', '壁轨转接', 'OF', 2328, '["墙轨转接件"]', '挂件通过专用接头接到墙轨上。', 'active', '壁轨转接', '[]', 'e2d07aee06e6a58b7fd06f32d99c3ff0'),
('six_dim_C', 'OF-支臂转接接口', '支臂转接接口', 'OF', 2329, '[]', '与「支臂转接」合并。支臂与另一类托件通过转接部件相接。', 'disabled', '支臂转接接口', '[]', 'e2d07aee06e6a58b7fd06f32d99c3ff0'),
('six_dim_C', 'OF-可调夹口', '可调夹口', 'OF', 2330, '["可调夹距"]', '夹爪间距可调以适应设备厚度。', 'active', '可调夹口', '[]', 'e2d07aee06e6a58b7fd06f32d99c3ff0'),
('six_dim_D', 'OF-桌底螺装', '桌底螺装', 'OF', 2331, '["桌底螺固"]', '紧固螺钉从下方接入桌板，区别穿透桌面。', 'active', '桌底螺装', '[]', '86bbf502042911e765a810ba29874097'),
('six_dim_D', 'OF-立柱挂装', '立柱挂装', 'OF', 2332, '["立杆挂装"]', '设备通过抱箍或挂件安装在竖柱上。', 'active', '立柱挂装', '[]', '86bbf502042911e765a810ba29874097'),
('six_dim_F', 'OF-承载', '承载', 'OF', 2333, '[]', '承托对象看托架构造，额定承重按型号规格记录。', 'disabled', '承载', '[]', '5bf60dfd36cfef50e12ede1401d6d808'),
('six_dim_F', 'OF-滑出', '滑出', 'OF', 2334, '["滑动移出"]', '承托件沿导向件从内部伸出。', 'active', '滑出', '[]', '5bf60dfd36cfef50e12ede1401d6d808'),
('six_dim_F', 'OF-快拆', '快拆', 'OF', 2335, '["快速拆卸","快卸"]', '通过释放件卸下组件，区别普通螺装可拆。', 'active', '快拆', '[]', '5bf60dfd36cfef50e12ede1401d6d808'),
('six_dim_F', 'OF-宽度调节', '宽度调节', 'OF', 2336, '["横向调宽"]', '左右挡件间距可变以适配不同宽度。', 'active', '宽度调节', '[]', '5bf60dfd36cfef50e12ede1401d6d808'),
('six_dim_F', 'OF-厚度调节', '厚度调节', 'OF', 2337, '["夹厚可调"]', '夹持面开距可变以适配不同厚度。', 'active', '厚度调节', '[]', '5bf60dfd36cfef50e12ede1401d6d808'),
('six_dim_A', 'OF-低矮桌面条', '低矮桌面条', 'OF', 2338, '["桌面排插条"]', '狭长供电条低矮地放置于桌面上。', 'active', '低矮桌面条', '[]', '7b28b64bcc7a47e09f3ba865e747ce8b'),
('six_dim_A', 'OF-嵌入翻盖盒', '嵌入翻盖盒', 'OF', 2339, '["翻盖桌插盒"]', '盒体嵌入桌面，上缘有绕轴掀开的盖板。', 'active', '嵌入翻盖盒', '[]', '7b28b64bcc7a47e09f3ba865e747ce8b'),
('six_dim_A', 'OF-弹出柱盒', '弹出柱盒', 'OF', 2340, '["弹升柱式桌插"]', '柱形接口单元从桌面孔位向上弹出。', 'active', '弹出柱盒', '[]', '7b28b64bcc7a47e09f3ba865e747ce8b'),
('six_dim_A', 'OF-桌下横向槽', '桌下横向槽', 'OF', 2341, '["桌底线槽"]', '长槽横置在桌板下方承放线缆。', 'active', '桌下横向槽', '[]', '7b28b64bcc7a47e09f3ba865e747ce8b'),
('six_dim_A', 'OF-竖向线链', '竖向线链', 'OF', 2342, '["垂直理线链"]', '多节链体沿竖向连接桌面与低位线缆区。', 'active', '竖向线链', '[]', '7b28b64bcc7a47e09f3ba865e747ce8b'),
('six_dim_A', 'OF-分体扩展坞', '分体扩展坞', 'OF', 2343, '["分离式扩展坞"]', '桌面接口模块与主转换盒分开安装，以线缆相连，区别单盒带尾线。', 'active', '分体扩展坞', '[]', '7b28b64bcc7a47e09f3ba865e747ce8b'),
('six_dim_B', 'OF-插座面', '插座面', 'OF', 2344, '["电源插座面板"]', '面板装有电源插孔，电气规格查铭牌。', 'active', '插座面', '[]', '89a7598637de5128aa0228e4e68e51bf'),
('six_dim_B', 'OF-USB与数据面', 'USB与数据面', 'OF', 2345, '[]', '接口外形和信号能力需分别核实，USB 插口不能证明支持数据或视频。', 'disabled', 'USB与数据面', '[]', '89a7598637de5128aa0228e4e68e51bf'),
('six_dim_B', 'OF-铰接盖', '铰接盖', 'OF', 2346, '["合页盖板"]', '盖板沿固定铰线翻起，区别可取盖。', 'active', '铰接盖', '[]', '89a7598637de5128aa0228e4e68e51bf'),
('six_dim_B', 'OF-带孔盖板', '带孔盖板', 'OF', 2347, '["开孔盖板"]', '盖板上有可供穿线等的通孔，核实用途。', 'active', '带孔盖板', '[]', '89a7598637de5128aa0228e4e68e51bf'),
('six_dim_C', 'OF-桌面开孔', '桌面开孔', 'OF', 2348, '["台面开孔"]', '桌面有供模块穿过或嵌入的通孔，孔形和尺寸查安装图。', 'active', '桌面开孔', '[]', '34c6a21fe51dda6b826934d6d27ff74d'),
('six_dim_C', 'OF-垫片', '垫片', 'OF', 2349, '["间隔垫"]', '接触面之间有薄片隔垫，核对位置与用途。', 'active', '垫片', '[]', '34c6a21fe51dda6b826934d6d27ff74d'),
('six_dim_C', 'OF-尾缆出口', '尾缆出口', 'OF', 2350, '["尾线出线口"]', '尾线从壳体边缘或底部引出。', 'active', '尾缆出口', '[]', '34c6a21fe51dda6b826934d6d27ff74d'),
('six_dim_C', 'OF-铰接连接', '铰接连接', 'OF', 2351, '["合页连接"]', '两件绕单一铰轴转动，区别固定螺接。', 'active', '铰接连接', '[]', '34c6a21fe51dda6b826934d6d27ff74d'),
('six_dim_C', 'OF-外置适配器', '外置适配器', 'OF', 2352, '["外接电源适配器"]', '独立电源转换器置于设备壳体之外。', 'active', '外置适配器', '[]', '34c6a21fe51dda6b826934d6d27ff74d'),
('six_dim_C', 'OF-底座转接', '底座转接', 'OF', 2353, '["底座转接件"]', '连接件使主体能适配另一种安装底座。', 'active', '底座转接', '[]', '34c6a21fe51dda6b826934d6d27ff74d'),
('six_dim_D', 'OF-桌面嵌装', '桌面嵌装', 'OF', 2354, '["嵌入式桌装"]', '主体嵌入桌面预留开口，仅面板露出。', 'active', '桌面嵌装', '[]', 'c9dba58e9f2a07565e0d8a0f8259cadb'),
('six_dim_D', 'OF-桌下螺挂', '桌下螺挂', 'OF', 2355, '["桌底螺挂"]', '器件通过螺钉悬挂于桌板下。', 'active', '桌下螺挂', '[]', 'c9dba58e9f2a07565e0d8a0f8259cadb'),
('six_dim_D', 'OF-磁吸安装', '磁吸安装', 'OF', 2356, '["磁力安装"]', '依靠磁力附着在相容表面，非磁吸盖板。', 'active', '磁吸安装', '[]', 'c9dba58e9f2a07565e0d8a0f8259cadb'),
('six_dim_D', 'OF-桌腿安装', '桌腿安装', 'OF', 2357, '["桌腿固定"]', '固定点位于桌腿，核对夹紧与螺装方式。', 'active', '桌腿安装', '[]', 'c9dba58e9f2a07565e0d8a0f8259cadb'),
('six_dim_F', 'OF-数据视频', '数据视频', 'OF', 2358, '[]', '视频输出和数据传输能力可能独立存在，按端口资料分别判断。', 'disabled', '数据视频', '[]', '5af7e1b895a1df2ba3dd35a2d3f6f389'),
('six_dim_F', 'OF-盖板翻开', '盖板翻开', 'OF', 2359, '["翻盖开启"]', '面盖绕轴打开后露出下方接口。', 'active', '盖板翻开', '[]', '5af7e1b895a1df2ba3dd35a2d3f6f389'),
('six_dim_F', 'OF-弹出', '弹出', 'OF', 2360, '["弹升"]', '按压或释放后模块从隐藏位升出。', 'active', '弹出', '[]', '5af7e1b895a1df2ba3dd35a2d3f6f389'),
('six_dim_F', 'OF-线缆收束', '线缆收束', 'OF', 2361, '["束线"]', '有束带、卡扣等将散线收成一束。', 'active', '线缆收束', '[]', '5af7e1b895a1df2ba3dd35a2d3f6f389'),
('six_dim_F', 'OF-随升降展开', '随升降展开', 'OF', 2362, '["随动展链"]', '线链随桌面抬升逐段展开，区别固定槽。', 'active', '随升降展开', '[]', '5af7e1b895a1df2ba3dd35a2d3f6f389'),
('six_dim_A', 'FC-平台推车', '平台推车', 'FC', 2363, '["平板手推车"]', '低位整块平台配推架，周边没有高箱壁。', 'active', '平台推车', '[]', '824113274ea806beab6926b5b2fceb62'),
('six_dim_A', 'FC-多层托盘', '多层托盘', 'FC', 2364, '["层盘车"]', '托盘上下分层布置，层间留装取空间。', 'active', '多层托盘', '[]', '824113274ea806beab6926b5b2fceb62'),
('six_dim_A', 'FC-立式挂架', '立式挂架', 'FC', 2365, '["竖向挂架"]', '以竖向骨架为主，载物点沿高处分布。', 'active', '立式挂架', '[]', '824113274ea806beab6926b5b2fceb62'),
('six_dim_A', 'FC-半包箱式', '半包箱式', 'FC', 2366, '["半围箱车"]', '部分侧面有箱壁围护，至少一侧留装取口。', 'active', '半包箱式', '[]', '824113274ea806beab6926b5b2fceb62'),
('six_dim_A', 'FC-叠椅专用架', '叠椅专用架', 'FC', 2367, '["叠椅运架"]', '有匹配叠椅脚位的定位框或槽，核对适配规格。', 'active', '叠椅专用架', '[]', '824113274ea806beab6926b5b2fceb62'),
('six_dim_B', 'FC-平台承托', '平台承托', 'FC', 2368, '["整板承托"]', '底部连续平台从下方托住载物。', 'active', '平台承托', '[]', 'b6d959fe4086d4a0881836d4bd8f7fb8'),
('six_dim_B', 'FC-层托', '层托', 'FC', 2369, '["层板承托"]', '多层水平搁板分层接物，区别单块底平台。', 'active', '层托', '[]', 'b6d959fe4086d4a0881836d4bd8f7fb8'),
('six_dim_B', 'FC-侧挂托板', '侧挂托板', 'FC', 2370, '["侧置托板"]', '承放物件的小板挂在车架侧面。', 'active', '侧挂托板', '[]', 'b6d959fe4086d4a0881836d4bd8f7fb8'),
('six_dim_B', 'FC-集装箱体', '围合载物箱', 'FC', 2371, '["箱式载物斗"]', '载物平台四周有连续围板，形成能集中盛放散件的箱腔。', 'active', '集装箱体', '[]', 'b6d959fe4086d4a0881836d4bd8f7fb8'),
('six_dim_C', 'FC-推手', '推手', 'FC', 2372, '["推把"]', '车身有供推行握持的手柄，区别开门拉手。', 'active', '推手', '[]', 'b7a4a29c33a982cc3511a21107aabe87'),
('six_dim_C', 'FC-定位挡杆', '定位挡杆', 'FC', 2373, '["限位横杆"]', '横杆挡住载物边缘，限制滑动或偏移。', 'active', '定位挡杆', '[]', 'b7a4a29c33a982cc3511a21107aabe87'),
('six_dim_C', 'FC-绑带点', '绑带点', 'FC', 2374, '["绑扎点"]', '有可固定捆扎带的环、孔或锚座。', 'active', '绑带点', '[]', 'b7a4a29c33a982cc3511a21107aabe87'),
('six_dim_C', 'FC-专用椅脚槽', '专用椅脚槽', 'FC', 2375, '["椅脚定位槽"]', '槽位与椅脚间距对应，防止堆叠后滑移。', 'active', '专用椅脚槽', '[]', 'b7a4a29c33a982cc3511a21107aabe87'),
('six_dim_D', 'FC-四脚轮', '四脚轮', 'FC', 2376, '["四轮底架"]', '底部共有四个承重轮，区别四个固定脚。', 'active', '四脚轮', '[]', '9fd0f517a07506998f61128f92e1f1ee'),
('six_dim_D', 'FC-定向轮配万向轮', '定向轮配万向轮', 'FC', 2377, '["定向万向混装轮"]', '同一底架同时装有固定方向轮和可转向轮。', 'active', '定向轮配万向轮', '[]', '9fd0f517a07506998f61128f92e1f1ee'),
('six_dim_D', 'FC-重型底架', '重型底架', 'FC', 2378, '["重载底架"]', '加强底框用于重载，查额定值。', 'active', '重型底架', '[]', '9fd0f517a07506998f61128f92e1f1ee'),
('six_dim_F', 'FC-锁止', '锁止', 'FC', 2379, '["位置锁定"]', '活动部件能在使用位置固定，解除锁定后才能继续运动。', 'active', '锁止', '[]', 'f4d72d978435a4f7d34bbc8e0111836a'),
('six_dim_F', 'FC-收纳', '收纳', 'FC', 2380, '["随车储物"]', '车体内有专门存放用品的空间，区别只承托货物。', 'active', '收纳', '[]', 'f4d72d978435a4f7d34bbc8e0111836a'),
('six_dim_F', 'FC-叠椅搬运', '叠椅搬运', 'FC', 2381, '["叠椅转运"]', '推架能支承并移动成叠的椅子，核对适配型号。', 'active', '叠椅搬运', '[]', 'f4d72d978435a4f7d34bbc8e0111836a'),
('six_dim_F', 'FC-可拆托盘', '可拆托盘', 'FC', 2382, '["可卸层盘"]', '推车盘面可单独提出，车架保留。', 'active', '可拆托盘', '[]', 'f4d72d978435a4f7d34bbc8e0111836a'),
('six_dim_A', 'OF-圆角矩形', '圆角矩形', 'OF', 2383, '["圆角长方形"]', '四条直边在角部以弧段过渡，两端仍留直边，区别两端半圆的跑道形。', 'active', NULL, NULL, NULL),
('six_dim_A', 'OF-圆片座', '圆片座', 'OF', 2384, '["圆座面","圆形坐面","圆盘式座面"]', '俯视坐面近圆，前后与左右跨度接近，不能根据圆形脚盘推断。', 'active', NULL, NULL, NULL),
('six_dim_A', 'OF-椭圆座', '椭圆座', 'OF', 2385, '["椭圆坐面","椭圆形座面"]', '俯视坐面一轴较长，外沿连续弯曲，没有长直边。', 'active', NULL, NULL, NULL),
('six_dim_A', 'OF-方座', '方座', 'OF', 2386, '["方形坐面"]', '座面有四条近等长直边，边角可有小圆角。', 'active', NULL, NULL, NULL),
('six_dim_A', 'OF-宽方箱', '宽方箱', 'OF', 2387, '["宽体推柜"]', '柜宽明显大于进深，顶面横向展开，区别窄长的桌下推柜。', 'active', NULL, NULL, NULL),
('six_dim_A', 'OF-双翼板', '双翼板', 'OF', 2388, '["三联展示板"]', '中央板两侧各有一块向前或向后展开的侧板。', 'active', NULL, NULL, NULL),
('six_dim_A', 'OF-长方舱', '长方舱', 'OF', 2389, '["矩形舱"]', '平面有两组不等长对边，四角近直角，长宽差未达到狭长过道形。', 'active', NULL, NULL, NULL),
('six_dim_A', 'OF-八角形', '八角形', 'OF', 2390, '["八边形"]', '台面由八段可分辨的直边围合，小圆角不另计边。', 'active', NULL, NULL, NULL),
('six_dim_D', 'OF-四星转座', '四星转座', 'OF', 2391, '["四爪旋转座"]', '四根辐脚由中央向外伸出，座盘相对支脚可转动。', 'active', NULL, NULL, NULL),
('six_dim_F', 'OF-手动升降', '手动升降', 'OF', 2392, '["手动调高"]', '由人手施力改变高度，无电机驱动，明确摇柄时选手摇升降。', 'active', NULL, NULL, NULL),
('six_dim_F', 'OF-数据传输', '数据传输', 'OF', 2393, '["数据连接"]', '端口可与外部设备交换数据，只有充电功能的接口不算。', 'active', NULL, NULL, NULL),
('six_dim_F', 'OF-视频输出', '视频输出', 'OF', 2394, '["显示输出"]', '设备支持向外接屏幕输出画面，核实端口协议及信号方向。', 'active', NULL, NULL, NULL),
('six_dim_B', 'OF-USB端口面', 'USB端口面', 'OF', 2395, '["USB接口面板"]', '外露面板设有 USB 插口，充电和数据能力按规格另判。', 'active', NULL, NULL, NULL),
('six_dim_B', 'OF-信号端口面', '信号端口面', 'OF', 2396, '["信号接口板"]', '面板设有网络或影音信号端口，区别纯电源插座面。', 'active', NULL, NULL, NULL),
('six_dim_B', 'OF-厚垫座面', '厚垫座面', 'OF', 2397, '["厚软垫坐面"]', '软垫具有明显的厚侧壁并高出座板，区别薄层覆面。', 'active', NULL, NULL, NULL),
('six_dim_B', 'OF-独立背板', '独立背板', 'OF', 2398, '["分体椅背"]', '背板和座板之间留缝且有独立连接件，区别连续座壳。', 'active', NULL, NULL, NULL),
('six_dim_C', 'OF-给水接口', '给水接口', 'OF', 2399, '["进水口"]', '柜体有连接给水管路的专用接入口，区别普通穿线孔。', 'active', NULL, NULL, NULL),
('six_dim_C', 'OF-电源接口', '电源接口', 'OF', 2400, '["电源接入位"]', '柜体有电源接入端子或插座模块，区别预留的空孔。', 'active', NULL, NULL, NULL),
('six_dim_C', 'OF-排水接口', '排水接口', 'OF', 2401, '["下水接口"]', '柜体预留与排水管路对接的位置，区别仅开孔散热。', 'active', NULL, NULL, NULL),
('six_dim_A', 'FS-方片座', '方片座', 'FS', 2402, '["方形坐面"]', '俯视坐面呈四边近等长的方形，区别整椅厚重方盒轮廓。', 'active', NULL, NULL, NULL),
('six_dim_A', 'FS-弧形长座', '弧形长座', 'FS', 2403, '["弧形长凳"]', '横向坐板沿弧线连续转弯，区别多个分立座面拼排。', 'active', NULL, NULL, NULL),
('six_dim_B', 'FS-连体座背', '连体座背', 'FS', 2404, '["一体式座背"]', '从坐面到靠背连续过渡，连接处没有独立背板间隙。', 'active', NULL, NULL, NULL),
('six_dim_A', 'SF-独立单座', '独立单座', 'SF', 2405, '["单人位"]', '单个坐席构成完整落地单元，左右未连接延伸模块。', 'active', NULL, NULL, NULL),
('six_dim_C', 'SF-内弧接边', '内弧接边', 'SF', 2406, '["凹弧拼接边"]', '拼接边向构件内部凹进，与外凸弧边配合。', 'active', NULL, NULL, NULL),
('six_dim_C', 'SF-外弧接边', '外弧接边', 'SF', 2407, '["凸弧拼接边"]', '拼接边向外凸出，与另一段的内凹弧面配合。', 'active', NULL, NULL, NULL),
('six_dim_F', 'TB-分体独用', '分体独用', 'TB', 2408, '["分开摆放"]', '组合中的小桌可分别离开主桌独立落地使用，区别固定高低面。', 'active', NULL, NULL, NULL),
('six_dim_F', 'DT-车架折收', '车架折收', 'DT', 2409, '["折收轮架"]', '带轮的桌架能绕铰点向内折拢，占地随之缩小。', 'active', NULL, NULL, NULL),
('six_dim_F', 'OF-车架折收', '车架折收', 'OF', 2410, '["折收轮架"]', '桌凳和带轮承重架一同折起，普通带轮平移不算。', 'active', NULL, NULL, NULL),
('six_dim_C', 'FC-侧封板', '侧封板', 'FC', 2411, '["侧面补板"]', '板件封闭柜体侧缘与相邻柜之间的余缝，区别靠墙收口。', 'active', NULL, NULL, NULL),
('six_dim_C', 'FC-踢脚填板', '踢脚填板', 'FC', 2412, '["踢脚补板"]', '下沿短板填补柜脚之间的可见缝隙，区别承重底框。', 'active', NULL, NULL, NULL),
('six_dim_F', 'MT-半幅床基适配', '半幅床基适配', 'MT', 2413, '["半幅独立适配"]', '单侧垫体能独自随半幅床架起落，需相容型号说明。', 'active', NULL, NULL, NULL),
('six_dim_F', 'MT-同步床基适配', '同步床基适配', 'MT', 2414, '["联动床架适配"]', '垫体可配合联动床基两侧同步起落，不能据此推断能单独动作。', 'active', NULL, NULL, NULL),
('six_dim_F', 'DK-手动升降', '手动升降', 'DK', 2415, '["手动调高"]', '依靠手摇或手动助力调节桌面，区别电机驱动。', 'active', NULL, NULL, NULL),
('six_dim_F', 'DK-电动升降', '电动升降', 'DK', 2416, '["电控升降","电动调高"]', '电机带动工作面上下调位，普通带电源插座的桌面不算。', 'active', NULL, NULL, NULL),
('six_dim_F', 'DK-屏键联动', '屏键联动', 'DK', 2417, '["键屏同步调节"]', '屏幕支架与键盘托随同一机构一起升降。', 'active', NULL, NULL, NULL),
('six_dim_F', 'DK-屏键独立调节', '屏键独立调节', 'DK', 2418, '["屏键分调"]', '屏幕或键盘托可以单独调位，另一侧保持不动。', 'active', NULL, NULL, NULL),
('six_dim_C', 'LT-单点转接', '单点转接', 'LT', 2419, '["单灯转接座"]', '一个安装节点通过转接座连接单只灯体，区别连续灯轨。', 'active', NULL, NULL, NULL),
('six_dim_F', 'LT-低压轨道供电', '低压轨道供电', 'LT', 2420, '["低压导轨供电"]', '灯具从导轨取电且标明低压供电，不能单凭外观认定。', 'active', NULL, NULL, NULL),
('six_dim_D', 'LT-吊挂轨', '吊挂轨', 'LT', 2421, '["悬吊灯轨"]', '轨道通过吊线或吊杆悬在顶面下方，区别贴顶安装。', 'active', NULL, NULL, NULL),
('six_dim_D', 'LT-单点嵌装底座', '单点嵌装底座', 'LT', 2422, '["独立暗装座"]', '单只灯座嵌进顶面开孔中，无连续轨道。', 'active', NULL, NULL, NULL),
('six_dim_C', 'MR-左铰', '左铰', 'MR', 2423, '["左侧合页"]', '面向关闭的镜门，转轴位于观察者左侧。', 'active', NULL, NULL, NULL),
('six_dim_C', 'MR-右铰', '右铰', 'MR', 2424, '["右侧合页"]', '面向关闭的镜门，转轴位于观察者右侧。', 'active', NULL, NULL, NULL),
('six_dim_C', 'PD-中线铰接', '中线铰接', 'PD', 2425, '["居中折轴"]', '折叠连接轴位于板片中线上，两侧展开宽度对称。', 'active', NULL, NULL, NULL),
('six_dim_C', 'PD-偏心铰接', '偏心铰接', 'PD', 2426, '["偏置折轴"]', '连接轴偏离板片中线，收起时两侧伸出量不同。', 'active', NULL, NULL, NULL),
('six_dim_F', 'PD-单侧收拢', '单侧收拢', 'PD', 2427, '["单边收屏"]', '全开后所有活动片集中停放在一侧。', 'active', NULL, NULL, NULL),
('six_dim_F', 'PD-双侧收拢', '双侧收拢', 'PD', 2428, '["两端收屏"]', '全开后活动片分别停放于两端，中央留出通道。', 'active', NULL, NULL, NULL),
('six_dim_F', 'PD-成对滑动', '成对滑动', 'PD', 2429, '["双片联移"]', '两片相连的隔板成组沿导轨移动，区别独立单片。', 'active', NULL, NULL, NULL),
('six_dim_A', 'PD-曲线轨组', '曲线轨组', 'PD', 2430, '["弧形轨道组"]', '轨道轴线平滑转弯，区别直段拼成的折线轨。', 'active', NULL, NULL, NULL),
('six_dim_A', 'CW-斜顶窗', '斜顶窗', 'CW', 2431, '["斜顶窗形"]', '窗洞上缘沿坡面倾斜，支轨也按坡度布置。', 'active', NULL, NULL, NULL),
('six_dim_A', 'CW-异形窗', '异形窗', 'CW', 2432, '["非规则窗形"]', '拱形、圆形等窗洞需定制覆盖，单纯斜直顶边选斜顶窗。', 'active', NULL, NULL, NULL),
('six_dim_D', 'CW-重叠双轨', '重叠双轨', 'CW', 2433, '["交叠双轨"]', '前后两条相互平行的轨道让两幅帘在中部交叠。', 'active', NULL, NULL, NULL),
('six_dim_F', 'CW-单向收帘', '单向收帘', 'CW', 2434, '["单边收帘"]', '开启时整幅沿同一方向收向一边，左右位置另记。', 'active', NULL, NULL, NULL),
('six_dim_F', 'CW-双向收帘', '双向收帘', 'CW', 2435, '["双边收帘"]', '帘布从中间分开，同时向左右两边移动。', 'active', NULL, NULL, NULL),
('six_dim_F', 'CW-上沿可调', '上沿可调', 'CW', 2436, '["上缘调节"]', '下缘不动时可下移上沿，露出窗户顶部。', 'active', NULL, NULL, NULL),
('six_dim_F', 'CW-下沿可调', '下沿可调', 'CW', 2437, '["下缘调节"]', '上缘不动时可提升下沿，露出窗户底部。', 'active', NULL, NULL, NULL),
('six_dim_B', 'OF-玻璃舱门', '玻璃舱门', 'OF', 2438, '["透明舱门","玻璃门扇"]', '舱体的出入口装有可开合的玻璃门扇。固定透明侧墙不算门。', 'active', NULL, NULL, NULL),
('six_dim_C', 'FS-固定扶手', '固定扶手', 'FS', 2439, '["固定式扶手","不可调扶手"]', '扶手固定在座架上，无升降、翻转或滑移机构。仅凭一张静止照片不能确定不可调。', 'active', NULL, NULL, NULL),
('six_dim_C', 'FS-升降扶手', '升降扶手', 'FS', 2440, '["扶手调高","扶手升降"]', '扶手垫相对坐面上下移动，常见伸缩支柱或高度释放键。整座升起不算。', 'active', NULL, NULL, NULL),
('six_dim_C', 'FS-多向可调扶手', '多向可调扶手', 'FS', 2441, '["多维可调扶手"]', '扶手垫除升降外还能平移或转向，需从动作图或型号说明确认可调方向。', 'active', NULL, NULL, NULL),
('six_dim_F', 'FS-头枕', '头枕', 'FS', 2442, '["头靠","颈枕"]', '椅背顶部另有托住后脑或颈部的枕面。靠背自然延高不等于独立头枕。', 'active', NULL, NULL, NULL),
('six_dim_F', 'FS-腰靠', '腰靠', 'FS', 2443, '["腰托","腰部支撑件"]', '背板腰部另有承托件或可辨认的局部凸起。网布张紧不能单独证明有腰托。', 'active', NULL, NULL, NULL),
('six_dim_F', 'FS-脚托', '脚托', 'FS', 2444, '["一体式脚托","腿托","搁腿板"]', '与座架相连的托板伸向小腿下方，区别独立脚凳与只供脚掌踩踏的脚圈。', 'active', NULL, NULL, NULL),
('six_dim_F', 'FS-座深调节', '座深调节', 'FS', 2445, '["坐深调节","座深可调"]', '坐垫相对靠背前后滑移，改变大腿承托长度。座椅整体移动不算。', 'active', NULL, NULL, NULL),
('six_dim_F', 'FS-联动倾仰', '联动倾仰', 'FS', 2446, '["同步倾仰","座背联动"]', '靠背后仰时座盘随机构一起改变角度。仅靠背转动或可锁定不说明座背联动。', 'active', NULL, NULL, NULL),
('six_dim_F', 'FS-靠背后仰', '靠背后仰', 'FS', 2447, '["靠背倾仰","椅背后倾调节"]', '背板能从坐正位置向后转动。只确认角度可变时选此项，已知多档锁止或座背联动时选具体动作。', 'active', NULL, NULL, NULL),
('six_dim_F', 'FS-椅背升降', '椅背升降', 'FS', 2448, '["靠背升降","背高调节","椅背高度可调"]', '整块靠背相对坐面上下移动，顶缘高度改变。只有头枕升降、腰托变位或后仰不算。', 'active', NULL, NULL, NULL),
('six_dim_F', 'FS-头枕调节', '头枕调节', 'FS', 2449, '["可调头枕","可调节头枕","头枕可调"]', '头枕能相对靠背升降、前移或改变仰角。仅能拆下、随靠背移动不算，具体方向按规格。', 'active', NULL, NULL, NULL),
('six_dim_F', 'OF-靠背后仰', '靠背后仰', 'OF', 2450, '["靠背倾仰","椅背后倾调节"]', '靠背能从坐正位置向后倾转。只确认可后仰时选此项，能锁定或座背联动时选具体动作。', 'active', NULL, NULL, NULL),
('six_dim_F', 'OF-椅背升降', '椅背升降', 'OF', 2451, '["靠背升降","背高调节","椅背高度可调"]', '整块背板相对坐面沿竖向变位。只调头枕或腰靠不能判断为整背升降。', 'active', NULL, NULL, NULL),
('six_dim_F', 'OF-头枕调节', '头枕调节', 'OF', 2452, '["可调头枕","可调节头枕","头枕可调"]', '枕面能相对靠背升降、前移或改变仰角。只有独立枕面但调节证据不足时只选头枕。', 'active', NULL, NULL, NULL),
('material', 'FINGER_JOINT_WOOD', '指接木', NULL, 1000, '["指接板","齿接木"]', '短木料端部切出交错指齿后胶合，接缝呈连续齿形，表面木纹不能证明内部拼法。', 'active', '指接木', '["指接板"]', NULL),
('material', 'PARTICLE_BOARD', '刨花板', NULL, 1001, '["颗粒板","木质刨花板"]', '板芯由颗粒状木料压制，断面可见大小不一的颗粒，区别细密纤维芯。', 'active', '刨花板', '["颗粒板"]', NULL),
('material', 'MDF', '中密度纤维板', NULL, 1002, '["中纤板","中密度板"]', '由细木纤维压制成均匀板芯，中密度等级查板材标识。', 'active', '中密度纤维板', '["密度板"]', NULL),
('material', 'PLYWOOD', '胶合板', NULL, 1003, '["夹板","多层胶合板"]', '多层薄木单板层叠胶合，断面可见交替排列的板层。', 'active', '胶合板', '["多层板"]', NULL),
('material', 'COMPOSITE_PANEL', '复合面板', NULL, 1004, '["复合板材"]', '面层与异质芯层粘合成板，需从断面或物料表确认每层构成。', 'active', '复合面板', '[]', NULL),
('material', 'CARBON_STEEL', '碳钢', NULL, 1005, '["碳素钢"]', '承力件注明碳素钢牌号或材质，黑色喷漆和金属反光都不能证明钢种。', 'active', '碳钢', '[]', NULL),
('material', 'STAINLESS_STEEL', '不锈钢', NULL, 1006, '["不锈钢材"]', '以材料标注或钢种牌号确认，镀铬、拉丝和银色外观无法单独证明。', 'active', '不锈钢', '[]', NULL),
('material', 'ALUMINIUM', '铝合金', NULL, 1007, '["铝合金材"]', '铝基合金型材或铸件，依据物料表和型材标记判断，区别纯铝和涂装钢。', 'active', '铝合金', '["铝"]', NULL),
('material', 'VENEER', '天然木皮', NULL, 1008, '["实木贴皮","天然木饰皮"]', '天然木材削切成薄片后贴覆基板，区别印刷木纹和整块实木。', 'active', '天然木皮', '["实木贴皮"]', NULL),
('material', 'MELAMINE', '三聚氰胺饰面', NULL, 1009, '["三胺饰面","三聚氰胺浸渍纸饰面"]', '装饰纸经树脂浸渍后压贴于基板，须核实饰面资料，双面贴覆不足以确定材料。', 'active', '三聚氰胺饰面', '["双饰面"]', NULL),
('material', 'HPL', 'HPL', NULL, 1010, '["高压装饰层压板","高压装饰耐火板"]', '高压层压制成的装饰面层，常贴覆于独立基板。区别可独立承托的紧凑型层压板。', 'active', 'HPL', '["高压装饰层压板"]', NULL),
('material', 'COMPACT_HPL', '高压紧凑层压板', NULL, 1011, '["抗倍特板","紧凑型层压板"]', '层压板有致密自承芯层，断面可见叠压芯材，区别仅贴薄饰面的木质基板。', 'active', '高压紧凑层压板', '["抗倍特板"]', NULL),
('material', 'PVC_FILM', 'PVC膜', NULL, 1012, '["聚氯乙烯膜","PVC饰膜"]', '表面覆聚氯乙烯膜，包覆边角和光泽只能作为外观线索，膜种看资料。', 'active', 'PVC膜', '[]', NULL),
('material', 'PET_FILM', 'PET膜', NULL, 1013, '["PET饰膜","PET装饰膜"]', '聚酯薄膜作为表层覆材，需核对膜材标注，不能凭高光或哑光判断。', 'active', 'PET膜', '[]', NULL),
('material', 'TEMPERED_GLASS', '钢化玻璃', NULL, 1014, '["钢化玻璃板"]', '玻璃经过钢化处理，需钢化标志或规格证明，厚度与透明度不足为据。', 'active', '钢化玻璃', '[]', NULL),
('material', 'FLUTED_GLASS', '长虹玻璃', NULL, 1015, '["竖纹压花玻璃","条纹压花玻璃"]', '玻璃表面布满平行的长条凸棱，透过玻璃可见背景沿条纹方向变形。', 'active', '长虹玻璃', '[]', NULL),
('material', 'SINTERED_STONE', '烧结石板', NULL, 1016, '["岩板","烧结岩板"]', '由矿物原料压制并烧结成板，按产品材料说明确认。石纹印花不能代替材质证据。', 'active', '烧结石板', '["岩板"]', NULL),
('material', 'QUARTZ_COMPOSITE', '人造石英石', NULL, 1017, '["人造石英板","石英石复合板"]', '以石英颗粒和黏结材料复合成板，依据成分和断面资料区分天然石。', 'active', '人造石英石', '["石英石"]', NULL),
('material', 'SOLID_SURFACE', '固体面材', NULL, 1018, '["人造实体面材"]', '以树脂及矿物填料制成的实体面材，按原厂材质确认，普通实心台面不算。', 'active', '固体面材', '["人造实体面材"]', NULL),
('material', 'PET_FELT', 'PET吸声毡', NULL, 1019, '["聚酯纤维吸音毡","PET吸音毡"]', '聚酯纤维毡状面层，成分与吸声性能分别查证，普通毛毡外观不够。', 'active', 'PET吸声毡', '["聚酯毛毡"]', NULL),
('fabric', 'COTTON', '棉', NULL, 1000, '["棉纤维"]', '面料含棉纤维，以洗标或成分表为准，未标比例不能直接判为纯棉。', 'active', '棉', '[]', NULL),
('fabric', 'LINEN', '纯亚麻', NULL, 1001, '["全亚麻","100%亚麻"]', '面料标注为全亚麻，区别棉麻混纺和仿麻纹织物。', 'active', '纯亚麻', '[]', NULL),
('fabric', 'POLYESTER', '聚酯纤维', NULL, 1002, '["涤纶","聚酯纤维面料"]', '纤维成分明确为聚酯，织法和绒感不决定成分。', 'active', '聚酯纤维', '["涤纶"]', NULL),
('fabric', 'NYLON', '尼龙', NULL, 1003, '["锦纶","尼龙纤维"]', '织物成分标有聚酰胺纤维，区别同类塑料制成的椅壳。', 'active', '尼龙', '[]', NULL),
('fabric', 'VISCOSE', '黏胶', NULL, 1004, '["粘胶","粘胶纤维"]', '再生纤维素纤维中的黏胶纤维，按面料成分标识确认。', 'active', '黏胶', '["粘胶"]', NULL),
('fabric', 'PP', '聚丙烯', NULL, 1005, '["丙纶","聚丙烯纤维"]', '纱线采用聚丙烯纤维，区别注塑聚丙烯部件。', 'active', '聚丙烯', '["丙纶"]', NULL),
('fabric', 'OUTDOOR_ROPE', '户外绳编', NULL, 1006, '["户外编绳"]', '绳材交错编成坐面或靠背且注明户外适用，具体纤维成分另查。', 'active', '户外绳编', '[]', NULL),
('fabric', 'OUTDOOR_TEXTILE', '户外织物', NULL, 1007, '["户外面料"]', '厂家明确标注用于室外的织物，耐候等级须看资料，不能仅按拍摄场景推断。', 'active', '户外织物', '[]', NULL),
('fabric', 'MIXED_FIBRE', '混纺', NULL, 1008, '["混纺面料"]', '两种以上不同纤维混合纺成纱线，区别两块不同面料拼接。', 'active', '混纺', '[]', NULL),
('scene', 'BAR', '酒吧', NULL, 1000, '["酒吧空间"]', '商业饮酒场景，区分家庭吧台。', 'active', '酒吧', '[]', NULL),
('scene', 'DINING', '餐厅', NULL, 1001, '["用餐"]', '用餐活动，餐厅空间另标。', 'active', '餐厅', '[]', NULL),
('scene', 'ENTRYWAY', '玄关', NULL, 1002, '["入户"]', '入户换鞋或临时置物。', 'active', '玄关', '[]', NULL),
('scene', 'KITCHEN', '厨房', NULL, 1003, '["烹饪区"]', '备餐、烹饪或厨房收纳。', 'active', '厨房', '[]', NULL),
('scene', 'BATHROOM', '卫浴', NULL, 1004, '["盥洗"]', '盥洗场景，防水能力另核。', 'active', '卫浴', '[]', NULL),
('scene', 'BALCONY', '阳台', NULL, 1005, '["阳台休闲"]', '阳台使用，区分封闭与露天。', 'active', '阳台', '[]', NULL),
('scene', 'OUTDOOR', '户外', NULL, 1006, '["室外"]', '明确户外适用场景，不能从照片背景推耐候。', 'active', '户外', '[]', NULL),
('scene', 'CHILDREN', '儿童房', NULL, 1007, '["儿童起居"]', '儿童生活学习场景，适龄另核。', 'active', '儿童房', '[]', NULL),
('scene', 'TRAINING', '培训', NULL, 1008, '["教学培训"]', '培训活动可在会议室发生。', 'active', '培训', '[]', NULL),
('scene', 'MEETING', '会议', NULL, 1009, '["开会"]', '议事活动可发生在开放区。', 'active', '会议', '[]', NULL),
('scene', 'RECEPTION', '接待', NULL, 1010, '["来访接待"]', '来访接洽，区分等候与前台服务。', 'active', '接待', '[]', NULL),
('scene', 'PANTRY', '茶水区', NULL, 1011, '["茶歇"]', '饮水、简餐或短休场景。', 'active', '茶水区', '[]', NULL),
('room_type', 'ENTRYWAY', '玄关', NULL, 1000, '["门厅"]', '进门后的过渡空间。', 'active', '玄关', '[]', NULL),
('room_type', 'KITCHEN', '厨房', NULL, 1001, '["厨房间"]', '备餐烹饪空间。', 'active', '厨房', '[]', NULL),
('room_type', 'BATHROOM', '卫浴', NULL, 1002, '["卫生间"]', '卫生洗浴空间。', 'active', '卫浴', '[]', NULL),
('room_type', 'BALCONY', '阳台', NULL, 1003, '["生活阳台"]', '与室内连接的阳台区域。', 'active', '阳台', '[]', NULL),
('room_type', 'CHILDREN_ROOM', '儿童房', NULL, 1004, '["儿童卧室"]', '供儿童日常生活的独立房间。', 'active', '儿童房', '[]', NULL),
('room_type', 'OFFICE_TRAINING', '培训室', NULL, 1005, '["培训教室"]', '以教学培训为主的房间。', 'active', '培训室', '[]', NULL),
('room_type', 'OFFICE_RECEPTION', '接待区', NULL, 1006, '["来宾接待区"]', '来访接待区域，可开放。', 'active', '接待区', '[]', NULL),
('room_type', 'OFFICE_PANTRY', '茶水区', NULL, 1007, '["茶水间"]', '用于饮水及短休的功能区。', 'active', '茶水区', '[]', NULL)
), corrected AS (
  UPDATE category_dict d SET dict_name = p.dict_name, aliases = p.aliases, remark = p.remark, status = p.status
  FROM plan p WHERE d.dict_type = p.dict_type AND d.dict_code = p.dict_code
    AND d.status='active' AND d.parent_code IS NOT DISTINCT FROM p.parent_code AND d.dict_name=p.previous_name
    AND d.aliases=p.previous_aliases AND md5(replace(d.remark,chr(13),'')) IS NOT DISTINCT FROM p.previous_hash
    AND (d.dict_name, d.aliases, d.remark, d.status) IS DISTINCT FROM (p.dict_name, p.aliases, p.remark, p.status)
)
INSERT INTO category_dict (dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark, status)
SELECT dict_type, dict_code, dict_name, parent_code, sort_order, aliases, remark, status FROM plan ON CONFLICT DO NOTHING;

-- BEGIN SIX DIM REFINEMENTS
UPDATE category_dict d SET dict_name=p.n,aliases=p.a,remark=p.r,status=p.s FROM (VALUES
('six_dim_B', 'FS-板面壳体靠背', '板面壳体靠背', '["曲木靠背","一体板背","贝壳靠背","塑料壳背"]'::jsonb, '靠背为一整片无分缝的弯曲板/壳体', '板面壳体靠背', '["曲木靠背","一体板背","贝壳靠背","塑料壳背"]', '背面或边缘显示连续自承的板壳。柔面跨框张紧、只看见包覆面或仅座背连成一片时，不能判定内有硬壳。', 'active'),
('six_dim_C', 'FS-无扶手', '无扶手', '["光杆","无臂"]'::jsonb, '座面两侧无任何扶手构件', '无扶手', '["光杆","无臂"]', '坐面上方两侧均清楚可见且没有托臂构件。座下横档、背柱和只包腰背的弧板不算扶手。远侧被挡时留空。', 'active'),
('six_dim_C', 'FS-低扶手', '低扶手', '["矮扶手","低平扶手"]'::jsonb, '扶手仅略高于座面，明显低于标准高度', '低扶手', '["矮扶手","低平扶手"]', '坐面上方有可承托前臂的低位侧托。靠背短翼、座边卷起或腿端与坐面齐平都不算。', 'active'),
('six_dim_C', 'FS-环形/圈形扶手', '环形/圈形扶手', '["圈扶手","圆扶手","环抱扶手"]'::jsonb, '扶手与靠背上沿连成连续圆环/半环', '环形/圈形扶手', '["圈扶手","圆扶手","环抱扶手"]', '靠背上沿连续弯到前臂下方形成两侧托面。只在后腰围合的短弧背核对圆弧半围背。', 'active'),
('six_dim_F', 'FS-光面软包', '光面软包', '["素面","平整面","无明显工艺"]'::jsonb, '表面平整绷紧，无装饰性缝迹（最常见的默认项）', '光面软包', '["素面","平整面","无明显工艺"]', '软包主面平整绷紧且观察区无装饰压纹或拉扣。遮挡或像素不足时不选。', 'active'),
('six_dim_F', 'FS-局部软包', '局部软包', '["半软包","仅坐垫软包","座面垫"]'::jsonb, '仅座面（或仅靠背）有软包，其余为裸露框架/硬面', '局部软包', '["半软包","仅坐垫软包","座面垫"]', '坐面或靠背局部可见有填充的软垫，其余为硬面或裸架。只有绷紧皮面或面料接缝不选。', 'active'),
('six_dim_F', 'FS-无软包', '无软包', '["硬座","裸面","板面"]'::jsonb, '坐靠处为木/塑/金属硬面，无任何软垫', '无软包', '["硬座","裸面","板面"]', '坐靠处为裸露硬面且没有软垫。张拉软面核对有无填充，遮挡或不明包覆层不能作无软包的依据。', 'active'),
('six_dim_A', 'SF-L型/转角组合', 'L型/转角组合', '["转角沙发","贵妃位","贵妃榻","L形组合"]'::jsonb, '座位向一侧拐出或一端延伸出无靠背长躺位', 'L型/转角组合', '[]', '旧码包含转角与贵妃位，保留历史原值，选形时先确认坐向。', 'disabled'),
('six_dim_A', 'SF-弧形/环抱形', '弧形/环抱形', '["圆弧形","月牙形","腰果形","帆船沙发"]'::jsonb, '整体呈弧线或两侧向内环抱的曲线轮廓', '弧形/环抱形', '[]', '旧码混合了座列弯曲和两翼围合，保留历史原值，按实图重新判断。', 'disabled'),
('six_dim_A', 'DT-长桌', '长桌', '["长方形餐桌","条桌","长条桌"]'::jsonb, '俯视为长矩形，市场绝对主力', '长桌', '[]', '旧词混合长方轮廓与狭长比例，优先依据实测长宽区分。', 'disabled'),
('six_dim_D', 'DT-四直腿', '四直腿', '["直腿","四方腿","立柱腿"]'::jsonb, '四角各一根垂直腿', '四直腿', '["直腿","四方腿","立柱腿"]', '四条独立近竖直腿分别落地，核实被遮挡的一侧，勿以框架的四角代替。', 'active'),
('six_dim_D', 'DT-落地箱式', '落地箱式', '["箱体底座","岛台落地柜"]'::jsonb, '支撑为落地柜体/箱体', '落地箱式', '[]', '与落地箱体为同一承重结构。', 'disabled'),
('six_dim_B', 'FC-其他', '其他', '["百叶门","软包门"]'::jsonb, '百叶门、软包门等少见形式', '其他', '[]', '柜门或正面结构已确认但没有对应细项时使用。资料不足时留空，不能从此项推断具体配置。', 'active'),
('six_dim_C', 'FC-其他', '其他', '["皮拉手","旋转拉手"]'::jsonb, '皮拉手、旋转拉手等', '其他', '[]', '柜侧及拉手已确认但没有对应细项时使用。资料不足时留空，不能从此项推断具体配置。', 'active'),
('six_dim_D', 'FC-其他', '其他', '["旋转底座"]'::jsonb, '旋转底座等少见形式', '其他', '[]', '底部支撑已确认但没有对应细项时使用。资料不足时留空，不能从此项推断具体配置。', 'active'),
('six_dim_F', 'FC-其他', '其他', '["旋转鞋架","抽拉台面"]'::jsonb, '旋转鞋架、抽拉台面等', '其他', '[]', '柜体功能已确认但没有对应细项时使用。资料不足时留空，不能从此项推断具体配置。', 'active'),
('six_dim_A', 'BD-异形造型床', '异形造型床', '["汽车床","房子床","城堡床","圆床"]'::jsonb, '整体为卡通/非常规几何造型', '异形造型床', '["汽车床","城堡床"]', '床架整体构成立体主题外形，如车体或城堡。圆形床体、屋架轮廓已有专词，单独卡通床头按床头记录。', 'active'),
('six_dim_A', 'BD-其他', '其他', '["折叠床","壁床","墨菲床"]'::jsonb, '折叠床、壁床（墨菲床）等', '其他', '[]', '整体轮廓已确认但没有对应细项时使用。资料不足时留空，不能从此项推断具体配置。', 'active'),
('six_dim_B', 'BD-其他', '其他', '["屏风式","超宽屏床头"]'::jsonb, '屏风式、超宽屏床头等', '其他', '[]', '床头构造已确认但没有对应细项时使用。资料不足时留空，不能从此项推断具体配置。', 'active'),
('six_dim_C', 'BD-其他', '其他', '["弧形床尾","船型床尾"]'::jsonb, '弧形床尾、船型床尾等', '其他', '[]', '床边或床尾已确认但没有对应细项时使用。资料不足时留空，不能从此项推断具体配置。', 'active'),
('six_dim_D', 'BD-其他', '其他', '["万向轮脚","气压升降脚"]'::jsonb, '万向轮脚、气压升降脚等', '其他', '[]', '承重结构已确认但没有对应细项时使用。资料不足时留空，不能从此项推断具体配置。', 'active'),
('six_dim_F', 'BD-其他', '其他', '["电动床架","按摩功能"]'::jsonb, '电动床架、按摩功能等', '其他', '[]', '附加功能已确认但没有对应细项时使用。资料不足时留空，不能从此项推断具体配置。', 'active'),
('six_dim_A', 'OF-其他', '其他', '["前台接待台","讲台"]'::jsonb, '不属于以上任何品类形态', '其他', '[]', '历史办公分类已确认但没有对应细项时使用。资料不足时留空，不能从此项推断具体配置。', 'active'),
('six_dim_F', 'OF-其他', '其他', '["杯架","书报架"]'::jsonb, '不属于以上任何功能件', '其他', '[]', '功能部件已确认但没有对应细项时使用。资料不足时留空，不能从此项推断具体配置。', 'active'),
('six_dim_B', 'LT-其他', '其他', '["陶瓷罩"]'::jsonb, '不属于以上任何罩体/出光形态', '其他', '[]', '灯罩或出光结构已确认但没有对应细项时使用。资料不足时留空，不能从此项推断具体配置。', 'active'),
('six_dim_D', 'LT-其他', '其他', '["手提便携灯"]'::jsonb, '不属于以上任何安装形态', '其他', '[]', '安装方式已确认但没有对应细项时使用。资料不足时留空，不能从此项推断具体配置。', 'active'),
('six_dim_F', 'LT-其他', '其他', '["陶瓷花饰"]'::jsonb, '不属于以上任何装饰元素', '其他', '[]', '灯体装饰或功能已确认但没有对应细项时使用。资料不足时留空，不能从此项推断具体配置。', 'active'),
('six_dim_F', 'DK-插座/USB/无线充电', '插座/USB/无线充电', '["桌面插座","无线充"]'::jsonb, '台面可见电源、USB接口或无线充电标识', '插座/USB/无线充电', '[]', '旧组合未注明具体接口，不能推断三项齐全。新录分别核对。', 'disabled'),
('six_dim_C', 'PD-合页铰接', '合页铰接', '["合页折屏","金属合页"]'::jsonb, '相邻面板以可见合页连接并可折叠', '合页铰接', '[]', '同一屏片折转结构已归入片间铰链。', 'disabled'),
('six_dim_F', 'PD-声学吸音', '声学吸音', '["吸音隔断","降噪屏"]'::jsonb, '只在吸音材料结构可见或商品文字明确时判定', '声学吸音', '[]', '吸音与吸声合并，隔声另核。', 'disabled'),
('six_dim_D', 'CW-手拉', '手拉', '["手动开合","直接拉帘"]'::jsonb, '直接用手拉动帘身，无可见拉珠或电机', '手拉', '[]', '直接拉帘是开合动作，转到 F 维。保留旧值用于历史查询。', 'disabled'),
('six_dim_A', 'SF-端头长躺位', '端头长躺位', '["端头贵妃位"]'::jsonb, '座列一端向前延长至可承腿，区别转向坐席。', '端头长躺位', '["端头贵妃位","贵妃位","带贵妃位","端部贵妃位"]', '座列朝向不变，一端坐面向前延长至承托小腿。独立脚凳及转向坐席另判。', 'active'),
('six_dim_F', 'DK-插座', '插座', '["电源插口"]'::jsonb, '有可接插头的电源口，区别仅有走线孔。', '插座', '["电源插口","桌面插座","电源插座"]', '桌面或桌体有可接电源插头的插孔。仅有 USB 口、过线孔不算。', 'active'),
('six_dim_F', 'LT-调光', '调光', '["亮度调节","可调光"]'::jsonb, '可改变光源亮度或明暗档位，只有开关证据不足，原别名包含恒亮应拆开。', '调光', '["亮度调节","可调光"]', '亮度可连续或分档调节，查控制方式或型号说明。只有开关、恒亮或调色功能时不选。', 'active'),
('six_dim_C', 'PD-片间铰链', '片间铰链', '["屏片合页"]'::jsonb, '相邻片沿竖边用合页相接，可相对转动。', '片间铰链', '["屏片合页","合页铰接","合页折屏","金属合页","屏风铰链"]', '相邻屏片沿竖边由铰链连接，能绕连接轴折转。仅有拼缝或磁吸连接不算。', 'active'),
('six_dim_F', 'CW-手拉', '手拉', '["手动拉帘"]'::jsonb, '用手直接牵引帘布开合，区别拉珠或电机。', '手拉', '["手动拉帘","手动开合","直接拉帘"]', '直接牵引帘体开合，手接触的是帘布或拉杆。拉珠、拉绳或电机另判。', 'active'),
('six_dim_A', 'DT-矩形', '矩形', '["长方桌面","长方形"]'::jsonb, '桌面四角近直角，长宽不同，四边平直。区别长边向外鼓出的船形。', '矩形', '["长方桌面","长方形","长方形餐桌","长桌"]', '桌面四边平直，相邻边近直角，长宽不等。狭长条桌有明确比例时可记录长条形。', 'active'),
('six_dim_A', 'DT-长条形', '长条形', '["窄长形"]'::jsonb, '长度显著大于宽度，主体沿同一轴延伸。', '长条形', '["窄长形","条桌","长条桌"]', '俯视桌面狭长，沿单一方向明显延伸。只有“长桌”叫法而无比例依据时不选。', 'active'),
('six_dim_D', 'DT-落地箱体', '落地箱体', '["箱式落地支撑"]'::jsonb, '箱体下沿直接接地承担载荷，无明显独立腿。', '落地箱体', '["箱式落地支撑","落地箱式","箱体底座","岛台落地柜"]', '箱体下沿直接接地并承托桌面，不露独立腿。旁置的活动柜不算。', 'active'),
('six_dim_D', 'TB-四直腿', '四直腿', '["四直脚","四根直腿"]'::jsonb, '四条近竖直的腿各自落地。', '四直腿', '["四直脚","四根直腿"]', '几面下四条独立直腿分别接地。侧板的前后边缘和闭合框架的角点不按独立腿计数。', 'active'),
('six_dim_C', 'OF-翻转写字板', '翻转写字板', '["翻折写字板"]'::jsonb, '写字板可绕侧部关节翻到使用位或收起。', '翻转写字板', '["翻折写字板","上翻书写板"]', '板面绕侧部转轴上下翻折，收纳时改变板面朝向。仅水平摆入不算。', 'active'),
('six_dim_A', 'SF-L形', 'L形', '["L型","L转角","直角转角"]'::jsonb, '两段主体近直角相接，形成一个内角。', 'L形', '["L型","L转角","直角转角","L形组合","L型组合"]', '两排坐席在端部近直角相接，坐向发生改变。只延长一端坐深不算。', 'active'),
('six_dim_A', 'SF-弧形', '弧形', '["弧线形","圆弧型"]'::jsonb, '主轮廓连续向同一侧弯曲，无折角。', '弧形', '["弧线形","圆弧型","圆弧形","月牙形"]', '俯视座列沿连续弧线弯曲，无明显折角。仅扶手内卷、座列仍直时不选。', 'active'),
('six_dim_F', 'PD-吸声', '吸声', '["吸音功能"]'::jsonb, '有吸收室内反射声的资料，隔声量不能代替。', '吸声', '["吸音功能","声学吸音","吸音隔断","吸音"]', '产品资料明确能吸收室内反射声。包布外观、泛称降噪或隔声量不足以确认。', 'active'),
('six_dim_B', 'FS-连体座背', '连体座背', '["一体式座背"]'::jsonb, '从坐面到靠背连续过渡，连接处没有独立背板间隙。', '连体座背', '["一体式座背"]', '坐面至靠背连续过渡，中间无独立背板间隙。只描述相接方式，不能据此推断注塑、板壳、张拉或软包。', 'active')
) p(t,c,old_name,old_aliases,old_note,n,a,r,s) WHERE d.dict_type=p.t AND d.dict_code=p.c
 AND d.parent_code=left(p.c,2) AND d.status='active' AND d.dict_name=p.old_name
 AND coalesce(d.aliases::jsonb,'[]'::jsonb)=p.old_aliases AND d.remark=p.old_note;

INSERT INTO category_dict (dict_type,dict_code,dict_name,parent_code,sort_order,aliases,remark,status) VALUES
('six_dim_A', 'SF-环抱形', '环抱形', 'SF', 3000, '["环抱式沙发","包围式沙发","围抱形"]', '靠背两翼从后方向前包住坐席，形成向内收拢的开口。仅座列弯曲不算。', 'active'),
('six_dim_F', 'DK-USB接口', 'USB接口', 'DK', 3001, '["USB口","USB插口","USB充电口","Type-C接口"]', '面板可见 USB 插口或接口标识。供电功率和数据能力另核，不能据此勾选无线充电。', 'active'),
('six_dim_F', 'DK-无线充电', '无线充电', 'DK', 3002, '["无线充","桌面无线充电","感应充电区"]', '有明确的无线充电标识或型号资料。普通圆形线盖不能作为充电区。', 'active'),
('six_dim_C', 'OF-摆入式写字板', '摆入式写字板', 'OF', 3003, '["侧摆写字板","旋入式写字板","摆入式书写板"]', '板面从座椅侧方近水平转入身前，摆出后让开进出通道。兼有上下翻折时可同时记录。', 'active'),
('six_dim_F', 'OF-座下储物', '座下储物', 'OF', 3004, '["座下置物","椅下收纳","座下置物篮"]', '座面下有承物托盘、篮筐或箱格。只有腿间空隙或承重横梁不算。', 'active'),
('six_dim_F', 'OF-杯架', '杯架', 'OF', 3005, '["水杯架","杯托","饮料架"]', '有独立杯槽或限位环承放水杯，普通平面托盘不算。', 'active'),
('six_dim_F', 'OF-书报架', '书报架', 'OF', 3006, '["报刊架","杂志架","书报袋"]', '有供书刊竖放或斜插的袋、槽或挡架，普通层板不算。', 'active'),
('six_dim_A', 'MT-矩形', '矩形', 'MT', 3007, '["直角长方形床垫","矩形床垫","长方形床垫"]', '垫体铺平后四边平直、相邻边近直角。角部有明显连续圆弧时选圆角矩形。', 'active'),
('six_dim_F', 'FS-腰靠随动', '腰靠随动', 'FS', 3008, '["随动腰托","动态追腰","随动腰靠"]', '腰部支撑件能随身体姿态改变位置或角度。仅标“追腰”或手动调高不能确认。', 'active'),
('six_dim_F', 'FS-后仰悬停', '后仰悬停', 'FS', 3009, '["倾仰悬停","靠背悬停","无级后仰悬停"]', '资料确认靠背能在行程内任意角度停留。固定档位锁止或仅可后仰不算。', 'active'),
('six_dim_F', 'OF-腰靠随动', '腰靠随动', 'OF', 3010, '["随动腰托","动态追腰","随动腰靠"]', '腰托随坐姿变化自动调整支撑位置或角度。固定腰垫、手调腰托不能据此判断。', 'active'),
('six_dim_F', 'OF-后仰悬停', '后仰悬停', 'OF', 3011, '["倾仰悬停","靠背悬停","无级后仰悬停"]', '说明书确认椅背可在允许范围内任意角度停留。仅有几档锁定或联动倾仰不算。', 'active'),
('six_dim_B', 'BD-屏风式床头', '屏风式床头', 'BD', 3012, '["屏风式","围屏床头"]', '床头两侧有向床身前方折回的翼板，形成围合。仅有加宽平板不算。', 'active'),
('six_dim_B', 'BD-超宽床头', '超宽床头', 'BD', 3013, '["超宽屏床头","加宽床头板"]', '床头板明显超出两侧床沿，延伸到床头柜背后。独立墙饰板不能代替床头。', 'active'),
('six_dim_C', 'BD-弧形床尾', '弧形床尾', 'BD', 3014, '["弧边床尾","弧面床尾"]', '床尾板的上缘或板身形成连续弧线。仅板角倒圆不算。', 'active'),
('six_dim_C', 'BD-船形床尾', '船形床尾', 'BD', 3015, '["船型床尾","雪橇式床尾"]', '床尾板向上扬起并向床外翻卷，侧看呈船首或雪橇端部。仅上缘呈弧形不算。', 'active'),
('six_dim_D', 'BD-万向轮脚', '万向轮脚', 'BD', 3016, '["万向脚轮","万向床轮"]', '床身支脚末端有可转向脚轮。抽屉或子床的滑轮不算主床支脚。', 'active'),
('six_dim_D', 'BD-气压升降脚', '气压升降脚', 'BD', 3017, '["气动升降床脚"]', '床脚自身通过气压机构伸缩改变承托高度。翻起储物床板的气撑杆不算。', 'active'),
('six_dim_F', 'BD-床架折叠', '床架折叠', 'BD', 3018, '["折叠床","折叠床架"]', '床体通过铰接床架对折收拢。整床翻入墙柜和单独折叠床垫另判。', 'active'),
('six_dim_F', 'BD-电动调姿', '电动调姿', 'BD', 3019, '["电动床架","电动调节床架"]', '床架有电动驱动机构改变头背或腿段角度。电动储物掀盖不算调姿。', 'active'),
('six_dim_F', 'BD-按摩功能', '按摩功能', 'BD', 3020, '["床体按摩","按摩模式"]', '控制器或说明资料明确带按摩模式。可升降和分区调节本身不能证明按摩。', 'active'),
('six_dim_B', 'FC-百叶门', '百叶门', 'FC', 3021, '["百叶柜门","百叶门板"]', '多片平行叶片上下叠排并倾斜遮挡视线。平直格栅或压纹门板另判。', 'active'),
('six_dim_B', 'FC-软包门', '软包门', 'FC', 3022, '["软包柜门","软垫门板"]', '门面覆有带衬垫的皮布包层，可见鼓起或压边。平贴饰面不算。', 'active'),
('six_dim_C', 'FC-皮拉手', '皮拉手', 'FC', 3023, '["皮革拉手","皮带把手"]', '以皮带或皮片作受力拉手，两端或单端固定。金属把手仅包皮不算。', 'active'),
('six_dim_C', 'FC-旋转拉手', '旋转拉手', 'FC', 3024, '["转动把手","旋转把手"]', '操作时拉手绕轴转动以开锁或翻出握持。固定圆钮不算。', 'active'),
('six_dim_D', 'FC-旋转底座', '旋转底座', 'FC', 3025, '["转盘底座","回转底座"]', '柜体可相对落地底盘整体旋转。只有内部托盘转动不算。', 'active'),
('six_dim_F', 'FC-旋转鞋架', '旋转鞋架', 'FC', 3026, '["旋转鞋篮","回转鞋架"]', '柜内放鞋层架能绕轴转出，柜体保持不动。普通旋篮不推断用途。', 'active'),
('six_dim_F', 'FC-抽拉台面', '抽拉台面', 'FC', 3027, '["抽出工作台","拉出式台面"]', '抽出后形成可使用的水平工作面。抽屉底板或取物层板不算。', 'active'),
('six_dim_B', 'LT-陶瓷罩', '陶瓷罩', 'LT', 3028, '["陶瓷灯罩","瓷质灯罩"]', '陶瓷部件直接包围光源并遮挡或透射光线。陶瓷灯座和装饰件不算。', 'active'),
('six_dim_D', 'LT-提携式', '提携式', 'LT', 3029, '["手提便携灯","提手式","提梁式"]', '灯体有供移动时握持的提梁或提手，可脱离固定安装点。装饰吊环不算。', 'active'),
('six_dim_F', 'LT-陶瓷花饰', '陶瓷花饰', 'LT', 3030, '["瓷花装饰","陶瓷花朵"]', '灯臂或灯体附有独立瓷质花瓣、花朵饰件。灯罩印花不算。', 'active')
ON CONFLICT DO NOTHING;

UPDATE knowledge_product_type d SET aliases = p.aliases FROM (VALUES
('BENCH', '长凳/床尾凳', '["长凳","床尾凳","换鞋凳"]'::jsonb, '["长凳","床尾凳","长条凳"]'::jsonb),
('BAR_STOOL', '吧凳', '["高凳","无背吧凳"]'::jsonb, '["高凳","吧台凳"]'::jsonb),
('VANITY_MIRROR', '梳妆镜', '["化妆镜","台镜"]'::jsonb, '["化妆镜","妆镜"]'::jsonb)
) p(c,n,previous,aliases) WHERE d.type_code=p.c AND d.type_name=p.n AND d.aliases=p.previous AND p.previous<>p.aliases;

WITH plan(type_code, type_name, business_category_code, schema_category_code, aliases, room_tags, description, sort_order, status, knowledge_version, previous_aliases, previous_description) AS (VALUES
('HIGH_CHAIR', '儿童高餐椅', 'FS', 'FS', '["儿童高脚餐椅","宝宝餐椅"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '供儿童进餐的独立高座，有相应适龄与使用场景标识。托盘和护挡按实装记录。', 1000, 'active', '2026.12', '["儿童餐椅","带托盘餐椅"]'::jsonb, '独立高座、托盘及脚架需要单独识别。常规儿童小椅仍可复用适用人群属性。'),
('FLOOR_CHAIR', '地板椅', 'FS', 'FS', '["地座椅","无腿折背椅"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '贴地承托且带靠背，区别有短腿的低椅。是否调角另核。', 1001, 'active', '2026.12', '["地座椅","无腿折背椅"]'::jsonb, '贴地使用并可改变靠背角度，用展开状态确认图例。'),
('SUN_LOUNGER', '户外日光躺椅', 'FS', 'FS', '["泳池躺椅","日光浴躺椅"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '用于户外休憩，承托面沿身长延伸至腿部。普通户外单椅不因使用场景改类。', 1002, 'active', '2026.12', '["泳池躺椅","晒太阳躺椅"]'::jsonb, '户外躺椅轮廓与普通休闲椅不同。已有单人躺椅作为父级候选。'),
('STORAGE_BENCH', '储物长凳', 'FS', 'FS', '["箱式长凳","储物换鞋凳"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '横向长座下有专门储物腔。与换鞋凳按主用途和长座结构消歧。', 1003, 'pending', '2026.12', '["箱式长凳","储物换鞋凳"]'::jsonb, '独立长凳类型候选。主用途明示为玄关换鞋时优先结合已有 SHOE_BENCH。'),
('SINGLE_SOFA', '单人沙发', 'SF', 'SF', '["一人位沙发","单座沙发"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '一席独立成件的沙发单元，结合座深、软包和系列配置确认。只有软垫的单椅不能据此归类。', 1004, 'active', '2026.12', '["一人位沙发","单座软体"]'::jsonb, '与休闲椅按独立沙发座模块或家族用途区分。可单独订购、可接总成时需同时保留角色。'),
('BACK_TO_BACK_SOFA', '双向沙发', 'SF', 'SF', '["双面岛式沙发","背靠背沙发"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '两面均有坐席，前后使用者背向而坐，有共同底架或背部，区别两件分摆沙发。', 1005, 'active', '2026.12', '["双面岛式沙发","背靠背沙发"]'::jsonb, '一件家具服务两侧，前后有各自的活动区域。'),
('LOUNGE_BOOTH', '对坐卡座组合', 'SF', 'SF', '["围合卡座","双面对坐卡座"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '两组座位面对同一交流区，核对桌是否随组销售及固定。', 1006, 'active', '2026.12', '["围合卡座","双面对坐卡座"]'::jsonb, '桌椅组合统一成组时用组合关系。可单独订购座块时复用 SF 模块。'),
('LIFT_TOP_COFFEE_TABLE', '升降台面茶几', 'TB', 'TB', '["抬升茶几","升降储物茶几"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '主台面能升至另一使用高度。若只增加功能，先复用茶几加升降。', 1007, 'pending', '2026.12', '["抬升茶几","升降储物茶几"]'::jsonb, '也可先用 COFFEE_TABLE 加 F 功能，产品常需专门按展开状态推荐时再定独立码。'),
('TRAY_SIDE_TABLE', '托盘边桌', 'TB', 'TB', '["可取托盘几","托盘边几"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '桌盘可完整脱离支架用来端取物品，固定围边不算。', 1008, 'pending', '2026.12', '["可取托盘几","盘面边几"]'::jsonb, '独立可取桌面作为结构候选。普通有围边的小几沿用原类。'),
('GATELEG_DINING_TABLE', '折页餐桌', 'DT', 'DT', '["门腿折桌","门腿式折叠餐桌"]'::jsonb, '["DINING_ROOM"]'::jsonb, '一侧或两侧桌翼可翻折，门式活动支腿旋出托住桌翼。中央折藏增板属于另一种机构。', 1009, 'pending', '2026.12', '["蝶叶折桌","落叶餐桌","门腿折桌"]'::jsonb, '两侧开出或腿部转开时用多状态图形。共享 EXTENDABLE_DINING_TABLE 的情况下也可只补 F。'),
('WALL_FOLD_DINING_TABLE', '壁装折叠餐桌', 'DT', 'DT', '["连壁桌","靠墙翻板餐桌"]'::jsonb, '["DINING_ROOM"]'::jsonb, '用餐台板固定到墙并能翻起收拢，和壁装书桌按主用途分。', 1010, 'active', '2026.12', '["连壁桌","靠墙翻板餐桌"]'::jsonb, '固定墙锚和展开扫掠都重要。主用途是书写时归 DK 的 WALL_DESK。'),
('PICNIC_TABLE_SET', '连体户外餐桌椅', 'DT', 'DT', '["野餐桌椅","圆凳连体餐台"]'::jsonb, '["DINING_ROOM"]'::jsonb, '桌凳共架且按整组交付。可分开搬动的野餐组合待核。', 1011, 'active', '2026.12', '["野餐桌椅","圆凳连体餐台"]'::jsonb, '桌和座位不可分占地时作为组合规格。户外属性可叠加。'),
('FOLDING_BAR_STOOL', '折叠高脚凳', 'BS', 'BS', '["可折叠吧凳","折叠吧椅"]'::jsonb, '["BAR"]'::jsonb, '高坐凳的主架可折起，区别升降或叠放。', 1012, 'pending', '2026.12', '["可折叠吧凳","折叠吧椅"]'::jsonb, '收起与使用占地差异明显时评估子类。普通升降结构沿用原类型。'),
('BAR_BENCH', '吧台长凳', 'BS', 'BS', '["多人高脚长凳","多人吧凳"]'::jsonb, '["BAR"]'::jsonb, '连续高坐面可供多人就坐，座高、席数由规格核对。', 1013, 'pending', '2026.12', '["多人高脚长凳","多人吧凳"]'::jsonb, '按整组席位和踏脚横杆占地识别。有真实独立 SKU 时启用。'),
('MIRRORED_STORAGE_CABINET', '储物镜柜', 'FC', 'FC', '["卫浴镜柜","带柜镜"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '有实际储物深度和柜腔，镜面兼柜门。普通带搁板挂镜另判。', 1014, 'active', '2026.12', '["卫浴镜柜","带柜镜"]'::jsonb, '有独立柜体和门扇时按柜类采购，集成镜面引用 MR 的镜面属性。'),
('MODULAR_STORAGE_SYSTEM', '模块收纳柜', 'FC', 'FC', '["模数组柜","组合系统柜"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '单元能以多个合法组合拼装，普通多门成品柜不算。', 1015, 'active', '2026.12', '["模数组柜","组合系统柜"]'::jsonb, '模块有独立规格或不同连接方式时可启用。普通多门柜以功能表达。'),
('OPEN_SHELVING_UNIT', '开放置物架', 'FC', 'FC', '["独立层架","敞开置物架"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '层板敞开，主要供陈列或随手取放，区别以文件密集存取为主的专用列架。', 1016, 'active', '2026.12', '["独立层架","陈列架"]'::jsonb, '与 BOOKCASE 以主用途区分。双面空间分隔时补空间用途。'),
('KITCHEN_BASE_UNIT', '厨房底柜', 'FC', 'FC', '["水槽底柜","厨房地柜"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '厨房操作面下的落地柜模块，水槽和设备位分列。', 1017, 'active', '2026.12', '["水槽底柜","厨房地柜"]'::jsonb, '独立销售时挂厨房模块候选，确认水槽或设备接口、柜门和托架。'),
('KITCHEN_WALL_UNIT', '厨房吊柜', 'FC', 'FC', '["厨房上柜","挂墙厨房柜"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '固定在厨房墙面、位于操作台上方的储物柜，区别落地高柜。', 1018, 'active', '2026.12', '["厨房上柜","壁柜"]'::jsonb, '厨房使用的挂墙柜。柜体与墙面安装和开启净空一起描述。'),
('APPLIANCE_TALL_UNIT', '厨房电器高柜', 'FC', 'FC', '["嵌入电器柜","厨房设备高柜"]'::jsonb, '["LIVING_ROOM"]'::jsonb, '竖向高柜预留专用设备仓，普通备餐储藏高柜不算。', 1019, 'active', '2026.12', '["嵌入电器柜","厨房设备高柜"]'::jsonb, '以设备开孔、散热与检修尺寸区分，食品高柜记录功能而不推断电器。'),
('TRUNDLE_BED', '抽拉子床／母子床', 'BD', 'BD', '["拖床","抽拉子母床"]'::jsonb, '["BEDROOM"]'::jsonb, '主床下另藏可抽出的完整睡面，区别储物抽屉和固定上下铺。', 1020, 'active', '2026.12', '["拖床","拉出床","双层抽拉床"]'::jsonb, '上下床按垂直层，多席共面抽拉使用分状态模板。'),
('DIVAN_BASE', '床箱底座', 'BD', 'BD', '["软包床箱","箱式床基"]'::jsonb, '["BEDROOM"]'::jsonb, '独立销售的软包箱式承托床基，通常无完整床头。带收纳抽屉时另记功能。', 1021, 'active', '2026.12', '["软包床箱","床基"]'::jsonb, '独立采购的床架底座。带床头成套款可用原有类型加结构。'),
('SPLIT_ADJUSTABLE_BASE', '分区独立调节床基', 'BD', 'BD', '["双区电动床架","左右独立电动"]'::jsonb, '["BEDROOM"]'::jsonb, '左右两套床基可各自调节。区别单床头脚分段。', 1022, 'pending', '2026.12', '["双区电动床架","左右独立电动"]'::jsonb, '优先作为 ADJUSTABLE_BED 下的规格或子类候选，按分区配套。'),
('CUSTOM_SHAPE_MATTRESS', '异形／定制外轮廓床垫', 'MT', 'MT', '["圆床床垫","切角床垫"]'::jsonb, '["BEDROOM"]'::jsonb, '成品外缘按指定非普通矩形轮廓成形。定尺寸和异形分开。', 1023, 'active', '2026.12', '["圆床床垫","切角床垫"]'::jsonb, '与特定床架或项目外廓配套，实际交易需求出现时启用。'),
('SPLIT_MATTRESS', '分体床垫', 'MT', 'MT', '["双拼床垫","独立半幅床垫"]'::jsonb, '["BEDROOM"]'::jsonb, '有可独立使用的半幅单元，区别整垫局部开缝。', 1024, 'active', '2026.12', '["双拼床垫","独立半幅床垫"]'::jsonb, '存在独立左右单元或可适配分区电动床时使用组合规格。'),
('FIBER_CORE_MATTRESS', '纤维芯床垫', 'MT', 'MT', '["纤维芯垫","纤维内芯床垫"]'::jsonb, '["BEDROOM"]'::jsonb, '纤维层为主要承托芯，按内芯组成和剖面核实，纤维面罩不代表垫芯材质。', 1025, 'active', '2026.12', '["棕垫","椰棕床垫"]'::jsonb, '按厂方材料证据与 FOAM_MATTRESS 等归类设边界，保留复合内芯。'),
('HOME_SIT_STAND_DESK', '家用坐站书桌', 'DK', 'DK', '["家用升降桌","家庭坐站桌"]'::jsonb, '["STUDY_ROOM"]'::jsonb, '主面可覆盖坐姿与站姿工作高度。家用归属看销售定位。', 1026, 'active', '2026.12', '["家用升降桌","家庭坐站桌"]'::jsonb, '根据主要销售场景关联 DK 或 OF，普通电动升降功能统一可查。'),
('LADDER_DESK', '梯形架书桌', 'DK', 'DK', '["斜靠梯架书桌","梯型桌架"]'::jsonb, '["STUDY_ROOM"]'::jsonb, '支架侧看像斜靠梯，书写板横跨。台面梯形不构成依据。', 1027, 'active', '2026.12', '["斜靠梯架书桌","梯型桌架"]'::jsonb, '同时有靠墙支撑和上架时保存实际安装方式及外廓。'),
('FOLD_OUT_CABINET_DESK', '翻板柜式工作台', 'DK', 'DK', '["隐藏书桌","柜中书桌"]'::jsonb, '["STUDY_ROOM"]'::jsonb, '面板从柜内翻出构成完整工作面，先核对既有秘书柜式书桌。', 1028, 'pending', '2026.12', '["隐藏书桌","柜中书桌"]'::jsonb, '可复用 SECRETARY_DESK，只有采用独立柜体与翻板两状态、持续需要查找时升为细分。'),
('FLEX_LED_STRIP', '线性灯带', 'LT', 'LT', '["柔性灯带","软灯带"]'::jsonb, '[]'::jsonb, '灯带主体可在规定范围内弯折并沿路径安装。硬质灯条按直线灯具判断。', 1029, 'active', '2026.12', '["柔性灯带","硬灯条"]'::jsonb, '按单件、定长或按长度销售区别。柜内场景可沿用 CABINET_LIGHT 用途。'),
('PORTABLE_LIGHT', '便携式灯具', 'LT', 'LT', '["便携灯","手提便携灯"]'::jsonb, '[]'::jsonb, '能整体随身携带，移动后可独立使用。固定灯具带充电口不足以归入此类。', 1030, 'pending', '2026.12', '["充电灯","可移动氛围灯"]'::jsonb, '已有台灯、手提或落地轮廓仍可复用。便携供电具有独立采购需求时启用。'),
('LOW_LEVEL_STEP_LIGHT', '地脚／台阶照明', 'LT', 'LT', '["地脚灯","台阶灯"]'::jsonb, '[]'::jsonb, '靠近踏面设置并照向通行面。低位氛围灯不当然属于台阶灯。', 1031, 'active', '2026.12', '["地脚灯","台阶灯"]'::jsonb, '按挂墙或嵌入与照明方向记录，工程安装有明确位置需求。'),
('PIVOT_WALL_MIRROR', '壁挂伸缩镜', 'MR', 'MR', '["折臂镜","拉伸化妆镜"]'::jsonb, '[]'::jsonb, '镜体经活动支臂连墙，可前伸。仅转角的固定壁镜另判。', 1032, 'active', '2026.12', '["折臂镜","拉伸化妆镜"]'::jsonb, '固定壁座与活动臂明确时可加为 WALL_MIRROR 子类。'),
('MIRROR_SET', '组合拼镜', 'MR', 'MR', '["镜片组合","成套墙镜"]'::jsonb, '[]'::jsonb, '多片按预定位置成套采购，单块镜面做装饰分格不算。', 1033, 'active', '2026.12', '["镜片组合","成套墙镜"]'::jsonb, '作为一套采购、按预定义相对位置安装时按组件组登记。'),
('CHEVAL_MIRROR', '双支架可调落地镜', 'MR', 'MR', '["可转全身镜","两柱落地镜"]'::jsonb, '[]'::jsonb, '镜体架在左右支点之间可转动，区别背撑式落地镜。', 1034, 'pending', '2026.12', '["可转全身镜","两柱落地镜"]'::jsonb, '可用 FLOOR_MIRROR 加转轴属性。倾角影响外廓时保存展开范围。'),
('DOORMAT', '门口地垫', 'RG', 'RG', '["进门地垫","门垫"]'::jsonb, '[]'::jsonb, '主要用于出入口，区分小块进门垫与整条走廊毯。', 1035, 'active', '2026.12', '["进门地垫","门垫"]'::jsonb, '使用前沿可能涉及门缝或排水；独立软装采购且用途明确时启用。'),
('STAIR_RUNNER', '楼梯条毯', 'RG', 'RG', '["梯段毯","楼梯毯"]'::jsonb, '[]'::jsonb, '沿连续台阶铺设，注明平台转折及立面覆盖。普通长条毯看用途。', 1036, 'pending', '2026.12', '["梯段毯","楼梯毯"]'::jsonb, '可沿用 RUNNER_RUG 加楼梯使用场景。项目有转折或固定需求时单独配置。'),
('RUG_UNDERLAY', '独立地毯垫层', 'RG', 'RG', '["地毯防滑垫","衬垫"]'::jsonb, '[]'::jsonb, '独立置于面毯下方，和地毯自带背衬分开。', 1037, 'active', '2026.12', '["地毯防滑垫","衬垫"]'::jsonb, '独立采购可作为 RG 配套件，保留厚度、重叠和适配规格。'),
('MOBILE_SCREEN', '移动落地屏风', 'PD', 'PD', '["轮式屏风","可移动独立屏"]'::jsonb, '[]'::jsonb, '独立落地，可整体移位。沿固定轨道运行另判。', 1038, 'active', '2026.12', '["轮式屏风","可移动独立屏"]'::jsonb, '放置类与轨道型的结构差异明显，可从 ROOM_DIVIDER 细分。'),
('DESK_SCREEN', '桌装挡屏', 'PD', 'PD', '["桌面隔板","夹装声学屏"]'::jsonb, '[]'::jsonb, '固定在宿主桌面边缘或开孔处，独立采购才单列。', 1039, 'active', '2026.12', '["桌面隔板","夹装声学屏"]'::jsonb, '独立售卖时可登记为附件型商品，集成工位的挡屏仍按组成部件登记。'),
('OPERABLE_PARTITION', '轨道活动隔墙', 'PD', 'PD', '["折叠活动墙","可收拢隔墙"]'::jsonb, '[]'::jsonb, '沿轨成组移动且能改变空间开闭边界，区分单片滑屏。', 1040, 'active', '2026.12', '["折叠活动墙","可收拢隔墙"]'::jsonb, '项目型候选，按 PD 的折叠/滑动语义和轨道状态分别治理。'),
('PANEL_TRACK_CURTAIN', '滑轨面板帘', 'CW', 'CW', '["日式面板帘","直片推拉帘"]'::jsonb, '[]'::jsonb, '多片平展帘幅沿平行轨道错叠移动，区别有连续褶皱的开合布帘。', 1041, 'active', '2026.12', '["日式面板帘","直片推拉帘"]'::jsonb, '种子已有面板帘 A 候选，可提升为同义归一的二级类型。'),
('INTERIOR_SHUTTER', '室内百叶窗板', 'CW', 'CW', '["固定框百叶窗","内装窗板"]'::jsonb, '[]'::jsonb, '硬质框扇内有叶片，区别软质百叶帘及普通窗板。', 1042, 'active', '2026.12', '["固定框百叶窗","内装窗板"]'::jsonb, '硬框叶片与软质升降帘的运动、安装差异明显。'),
('CURTAIN_TRACK', '独立帘轨／帘杆', 'CW', 'CW', '["窗帘杆","窗帘导轨","挂帘杆"]'::jsonb, '[]'::jsonb, '独立销售并承托帘体的轨条或挂杆。轨道数量另记，随帘配套时按组件登记。', 1043, 'active', '2026.12', '["窗帘杆","单轨","双轨"]'::jsonb, '仅当单卖需入库时作为窗饰配件。配套自带轨道记录组件关系。'),
('RECEPTION_DESK', '接待台／前台', 'OF', 'OF', '["前台柜","接待柜台"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '面客接待侧与工作人员操作侧有明确分工，不强制高低台。', 1044, 'active', '2026.12', '["前台柜","接待柜台"]'::jsonb, '独立面客与操作侧，带返台或低位段。'),
('HUDDLE_TABLE', '洽谈桌', 'OF', 'OF', '["小会议桌","洽谈台"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '小组洽谈用途优先，人数与尺寸仅作辅助，和会议桌共享外形。', 1045, 'active', '2026.12', '["小会议桌","洽谈台"]'::jsonb, '开放小组用途或媒体端明确时单列，可共享会议桌图例。'),
('MEETING_CHAIR', '会议椅', 'OF', 'OF', '["会议室椅","会客会议椅"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '供会议桌周边就座的单椅，以厂商用途、配套组合或实际使用场景确认。无轮或带扶手都不充分。', 1046, 'active', '2026.12', '["会议洽谈椅","会议室椅"]'::jsonb, '按会议、培训、访客用途核对。会议椅与访客椅可共享结构词。'),
('MOBILE_PEDESTAL', '桌下活动推柜', 'OF', 'OF', '["活动桌下柜","移动矮柜"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '能独立推移且适合放在办公桌下的收纳柜，区别替代桌腿的承重副柜。', 1047, 'active', '2026.12', '["移动三抽柜","活动桌下柜"]'::jsonb, '桌下净高、抽屉外拉和脚轮决定匹配。'),
('LOCKER', '个人储物柜', 'OF', 'OF', '["员工柜","分格更衣柜"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '按人分配的独立柜格，有分仓和取用边界，勿默认配充电或投递。', 1048, 'active', '2026.12', '["员工柜","分格更衣柜"]'::jsonb, '分格、格门开启和用途明确时单列。'),
('PANTRY_CABINET', '茶水柜', 'OF', 'OF', '["茶水边柜","茶水收纳柜"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '承放饮水或备餐用品的操作区与柜体结合，区别普通边柜。', 1049, 'active', '2026.12', '["茶水边柜","茶水收纳柜"]'::jsonb, '独立设备面及收纳用途，可共享边柜几何。'),
('ACOUSTIC_POD', '静音舱', 'OF', 'OF', '["隔音舱","办公静音舱"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '可独立进入并关闭的舱体，具有完整围护结构，使用人数与隔声指标查型号资料。', 1050, 'active', '2026.12', '["电话亭","专注舱","会议舱"]'::jsonb, '独立舱体、门与设备安装，按实际用途、人数和型号评级。'),
('BEAM_SEATING', '横梁排椅', 'OF', 'OF', '["连排椅","等候排椅"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '多席固定在共同横梁上，区别用连排扣临时拼排。', 1051, 'active', '2026.12', '["连排椅","等候排椅"]'::jsonb, '共梁多席作为整组采购和摆放。'),
('CONTROL_CONSOLE', '控制台／调度台', 'OF', 'OF', '["调度操作台","监控台"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '面向控制设备持续操作，核对设备安装位和检修面。', 1052, 'active', '2026.12', '["调度操作台","监控台"]'::jsonb, '背部检修、设备架和屏幕伸出由项目规格确认。'),
('MOBILE_ARCHIVE_SHELVING', '密集架／活动档案架', 'OF', 'OF', '["密集柜","轨道档案柜"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '一列或多列可沿轨移动腾出通道。固定排架另判。', 1053, 'active', '2026.12', '["密集柜","轨道档案柜"]'::jsonb, '列行程和打开通道属于可布置规格。'),
('SECURITY_CABINET', '保密柜／特殊文件柜', 'OF', 'OF', '["机要柜","防护文件柜"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '用于保存机要文件或有特定防护要求的柜体。仅凭锁具和门厚不能确定性能等级。', 1054, 'active', '2026.12', '["机要柜","防护文件柜"]'::jsonb, '外部采购映射与实际型号性能分开验证，保险柜仅在对应证据下映射。'),
('INTEGRATED_CAFE_SET', '连体共享餐桌椅', 'OF', 'OF', '["折叠连体桌椅","长凳餐台"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '桌凳固定连接且整组交付，办公与户外销售类目分开。', 1055, 'active', '2026.12', '["折叠连体桌椅","长凳餐台"]'::jsonb, '用桌椅组合体与收纳状态表达。可沿用 DT 项目的适用类型。'),
('LECTERN', '讲台', 'OF', 'OF', '["演讲台","升降讲台"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '供站立发言、支承讲稿的台体，区分桌上式与落地式。', 1056, 'active', '2026.12', '["演讲台","升降讲台"]'::jsonb, '培训和发言用途明确时独立采购，可按移动或固定模板。'),
('OFFICE_COAT_STAND', '办公衣帽架', 'OF', 'OF', '["落地衣架","办公室挂衣杆"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '以衣物挂点与支架为主，单独伞架应另核适用范围。', 1057, 'active', '2026.12', '["落地衣架","办公室挂衣杆"]'::jsonb, '独立占地，衣物突出和墙挂方式影响图例。'),
('AUDITORIUM_SEATING', '固定礼堂座椅', 'OF', 'OF', '["固定报告厅座椅"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '座椅固定在地面或台阶，伸缩看台是总成，按销售边界区分。', 1058, 'active', '2026.12', '["固定报告厅座椅"]'::jsonb, '按地面或台阶固定的整排列座记录，按项目座位规范确认。'),
('COLLABORATION_BOARD', '协作白板', 'OF', 'OF', '["办公白板","移动白板"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '可反复书写的协作板为主体，不能默认套用讲台形态。', 1059, 'active', '2026.12', '["办公白板","移动白板"]'::jsonb, '有独立板面和安装或移动支撑，可独立采购。'),
('MEDIA_CART', '显示设备推车', 'OF', 'OF', '["视讯设备推车","电视支架推车"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '带有移动底盘和固定显示设备的专用安装架，区别仅有托盘的普通推车。', 1060, 'active', '2026.12', '["视讯设备推车","电视支架推车"]'::jsonb, '按实际挂载接口和设备安装范围识别。'),
('PLANTER_PARTITION', '花箱隔断', 'OF', 'OF', '["移动绿植盒","隔断花箱"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '有容纳植物的箱体并承担空间分隔用途，移动不是必要条件。', 1061, 'active', '2026.12', '["移动绿植盒","隔断花箱"]'::jsonb, '独立摆放的花箱型空间分隔件，实际花盆和排水规格单记。'),
('DESK_CONVERTER', '桌面升降台', 'OF', 'OF', '["桌面坐站工作站","桌面升降架"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '既有桌面之上的独立可升降工作面，区别整桌升降或定高托架。', 1062, 'active', '2026.12', '["桌面坐站工作站","桌面升降架"]'::jsonb, '以桌面为宿主，另记平台高度、安装界面与运动包络。'),
('MONITOR_MOUNT', '显示器支臂与支架', 'OF', 'OF', '["显示器臂","屏幕支架"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '直接连接显示器安装位，按支臂和屏位识别。屏幕直接放置的台架另判。', 1063, 'active', '2026.12', '["显示器臂","屏幕支架"]'::jsonb, '单独记录主体、宿主安装、支臂数和屏幕排布。'),
('MONITOR_RISER', '固定显示器增高架', 'OF', 'OF', '["桌上增高架","显示器增高台"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '显示器原座置于固定高度平台上，不要求屏幕后背接口。', 1064, 'active', '2026.12', '["桌上增高架","显示器增高台"]'::jsonb, '独立定高承托架，记录上下净空及可用承托面。'),
('KEYBOARD_TRAY', '键盘托与鼠标托', 'OF', 'OF', '["桌下键盘托","鼠标托"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '键鼠专用操作托板，有独立连接方式。单独鼠标托仅为子类。', 1065, 'active', '2026.12', '["桌下键盘托","鼠标托"]'::jsonb, '独立销售时记录桌下导轨和收起及拉出包络。'),
('DEVICE_HOLDER', '设备承托附件', 'OF', 'OF', '["桌下主机托","笔记本托","平板托"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '有针对设备的承托或夹持构件，主机、电脑和平板适配条件分别核实。', 1066, 'active', '2026.12', '["桌下主机托","笔记本托","平板托"]'::jsonb, '独立采购的设备承托件，保留设备适配和宿主安装。'),
('DESK_POWER_CABLE', '桌面供电与理线附件', 'OF', 'OF', '["桌装电源与理线件","桌面配线附件"]'::jsonb, '["OFFICE_STAFF"]'::jsonb, '以桌面或桌架为宿主的独立供电、接线或理线件。供电、视频、数据和束线能力分别确认。', 1067, 'active', '2026.12', '["桌面插座","桌下理线槽","桌装扩展坞"]'::jsonb, '独立销售时保存开孔、锚点及电气规格。')
), corrected AS (
  UPDATE knowledge_product_type d SET aliases = p.aliases, description = p.description
  FROM plan p WHERE d.type_code = p.type_code
    AND d.type_name=p.type_name AND d.schema_category_code=p.schema_category_code AND d.business_category_code=p.business_category_code
    AND d.aliases=p.previous_aliases AND d.description=p.previous_description
    AND (d.aliases, d.description) IS DISTINCT FROM (p.aliases, p.description)
)
INSERT INTO knowledge_product_type (type_code, type_name, business_category_code, schema_category_code, aliases, room_tags, description, sort_order, status, knowledge_version)
SELECT type_code, type_name, business_category_code, schema_category_code, aliases, room_tags, description, sort_order, status, knowledge_version FROM plan ON CONFLICT DO NOTHING;

UPDATE knowledge_product_type d SET aliases=p.a FROM (VALUES
('CHAISE_SOFA', '["贵妃沙发","躺位沙发"]'::jsonb, '["贵妃沙发","躺位沙发","贵妃榻"]'::jsonb),
('MURPHY_BED', '["翻板床","隐藏床"]'::jsonb, '["翻板床","隐藏床","壁床","墨菲床"]'::jsonb),
('RECEPTION_DESK', '["前台柜","接待柜台"]'::jsonb, '["前台柜","接待柜台","前台接待台","前台","接待台"]'::jsonb),
('SECTIONAL_SOFA', '["L型沙发","转角组合"]'::jsonb, '["L型沙发","转角组合","转角式沙发"]'::jsonb),
('ADJUSTABLE_BED', '["护理床","升降床"]'::jsonb, '["护理床","升降床","电动床架"]'::jsonb)
) p(t,old_aliases,a) WHERE d.type_code=p.t AND d.status='active' AND d.aliases=p.old_aliases;

INSERT INTO knowledge_product_type
    (type_code,type_name,business_category_code,schema_category_code,aliases,room_tags,description,sort_order,status,knowledge_version)
    VALUES ('TRAINING_CHAIR','培训椅','OF','OF','["教学椅","培训座椅"]'::jsonb,'[]'::jsonb,
    '用于培训或课堂的独立座椅。写字板、座下储物及排联按实装记录，不因带轮就判为培训椅。',1300,'active','2026.12')
    ON CONFLICT DO NOTHING;

WITH plan(profile_code, product_type_code, profile_name, dims, layout_note, previous_name, previous_dims, previous_note, previous_hash, p0_hash) AS (VALUES
('STAFF_DESK', 'STAFF_DESK', '职员桌', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"先看工作面是否转折，再比外角与前缘。直角和约 120° 的转角要结合平面图确认。","maxSelections":1,"optionCodes":["OF-直线","OF-圆角直线","OF-L形","OF-120°扇形","OF-半岛端头"]},"B":{"description":"核对主工作面、回桌及高差，区分拼接副台与台下柜顶。","optionCodes":["OF-薄平板","OF-厚板","OF-双层台面","OF-分片台面","OF-前缘座位凹口","OF-拼接副台","OF-一字台面","OF-L型台面","OF-弧形台面","OF-带挡板"]},"C":{"description":"检查屏风、侧柜和走线件与桌边的连接，旁放家具不计入。","optionCodes":["OF-无固定侧柜","OF-桌下挂柜","OF-承重落地副柜","OF-非承重侧柜","OF-桌装屏风","OF-端屏","OF-末端板","OF-串接点","OF-走线槽盒","OF-副柜侧柜","OF-屏风隔断","OF-桌前挡板"]},"D":{"description":"沿主台面向下确认桌腿、框架及参与承重的柜体。","optionCodes":["OF-口字闭框","OF-门字U框","OF-外八腿","OF-宽扁斜脚","OF-弓形框","OF-梁式支撑","OF-四直腿","OF-板式落地支撑","OF-柜体承重","OF-独脚补撑","OF-共享纵梁","OF-附墙支撑","OF-实木桌腿","OF-钢架桌腿","OF-升降立柱腿"]},"F":{"description":"查升降控制、附件和线路配置。仅见开孔不能推断供电。","optionCodes":["OF-线盒","OF-理线槽","OF-挡板","OF-主机托","OF-吊抽","OF-键盘架","OF-可开启线盖","OF-可拆副台","OF-供电","OF-工位插座","OF-走线桥","OF-走线","OF-活动柜","OF-升降机构","OF-电动升降","OF-无功能件"]}}'::jsonb, '按操作侧定位桌边与副柜，核对直排、对坐或转角拼接时的实际单元边界。', '职员桌', '{"A":{"description":"直线、圆角直线、L 形、120° 单元。 复核。加半岛端头、90° 转角、120° 扇形单元。单边长排、对坐和岛式记录连接拓扑。","maxSelections":1,"optionCodes":["OF-直线","OF-圆角直线","OF-L形","OF-120°扇形","OF-半岛端头"]},"B":{"description":"薄平板、厚板、台面双层、升起的置物台。 复核。分整块工作面、左右分片、前缘座位凹口和拼接副台，圆角尺寸按规格。","optionCodes":["OF-薄平板","OF-厚板","OF-双层台面","OF-分片台面","OF-前缘座位凹口","OF-拼接副台"]},"C":{"description":"无固定侧柜、挂柜、承重落地副柜、桌装屏风。 复核。加首末端板、无侧柜、桌下挂柜、承重副柜、非承重侧柜、串接点，活动推柜为可独立对象。","optionCodes":["OF-无固定侧柜","OF-桌下挂柜","OF-承重落地副柜","OF-非承重侧柜","OF-桌装屏风","OF-端屏","OF-末端板","OF-串接点"]},"D":{"description":"口字闭框、门字 U 框、外八、重型宽扁斜脚、弓形、梁式、四直腿、板脚、柜体承重。 复核。加独脚补撑、共享纵梁、桌附墙/隔断支撑，口字闭框与门字开框使用实物证据。","optionCodes":["OF-口字闭框","OF-门字U框","OF-外八腿","OF-宽扁斜脚","OF-弓形框","OF-梁式支撑","OF-四直腿","OF-板脚","OF-柜体承重","OF-独脚补撑","OF-共享纵梁","OF-附墙支撑"]},"E":{"description":"三聚氰胺饰面、HPL、木皮、实木或金属外露面，按可见部件归一。 复核。分主台面、屏风面及框架，台面可记录饰面板、木皮，框架外露钢或铝。","optionCodes":[]},"F":{"description":"线盒、线槽、挡板、主机托、吊抽、键盘托。 复核。加线盖开启、理线槽、适用挂件、可拆副台。首续规格与厂组确认后用于拆单。","optionCodes":["OF-线盒","OF-理线槽","OF-挡板","OF-主机托","OF-吊抽","OF-键盘托","OF-可开启线盖","OF-可拆副台"]}}'::jsonb, '台面轮廓、左右方向、柜体外廓。单排/对坐、席位和中缝为布局参数。 · 用台面角度、侧柜外廓和立足点绘图。90° 与 120° 单元和对坐状态分别验证。 ·', '8f33766ca5d13247ad9007963b70396d', '1299016afb4095345e96ee0c6e252789'),
('WORKSTATION', 'WORKSTATION', '屏风工位', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"看单元桌面和围屏共同形成的使用空间。多席排列与单元形状分开记录。","maxSelections":1,"optionCodes":["OF-直线围屏","OF-L形","OF-120°扇形","OF-三面围合","OF-直线","OF-对坐连体"]},"B":{"description":"核对主工作面、回桌及高差，区分拼接副台与台下柜顶。","optionCodes":["OF-直边台面","OF-弧口台面","OF-分片台面","OF-台面延伸","OF-连体上架","OF-一字台面","OF-L型台面","OF-弧形台面","OF-带挡板"]},"C":{"description":"检查屏风、侧柜和走线件与桌边的连接，旁放家具不计入。","optionCodes":["OF-中央屏","OF-端屏","OF-侧屏","OF-全高侧屏","OF-直连","OF-L接","OF-T接","OF-十字接","OF-承重落地副柜","OF-走线槽盒","OF-副柜侧柜","OF-屏风隔断","OF-桌前挡板","OF-桌下挂柜"]},"D":{"description":"沿主台面向下确认桌腿、框架及参与承重的柜体。","optionCodes":["OF-屏风承重","OF-自承桌架","OF-柜体承重","OF-混合承重","OF-屏面托臂","OF-壁侧挂装","OF-四直腿","OF-实木桌腿","OF-钢架桌腿","OF-升降立柱腿"]},"F":{"description":"查升降控制、附件和线路配置。仅见开孔不能推断供电。","optionCodes":["OF-走线桥","OF-工位插座","OF-置物架","OF-挂件轨道","OF-共享储物","OF-线缆穿屏","OF-可换屏片","OF-线盒","OF-理线槽","OF-主机托","OF-吊抽","OF-键盘架","OF-走线","OF-活动柜","OF-供电","OF-挡板","OF-升降机构","OF-电动升降"]}}'::jsonb, '按屏风实际路径、厚度和开口定位，标明使用侧、共用边和进出通道。', '屏风工位', '{"A":{"description":"直线单元、L 形单元、120° 单元、一体围合异形。 复核。加直线围屏、L 转角位、三面围合、120° 斜臂位。六联等用单元数，不计轮廓词。","maxSelections":1,"optionCodes":["OF-直线围屏","OF-L形","OF-120°扇形","OF-三面围合"]},"B":{"description":"直边台面、弧口台面、分块台面、台面延伸。 复核。加一体、拼接、弧口、连体上架。独立上下片屏可有自己的面材与高度。","optionCodes":["OF-直边台面","OF-弧口台面","OF-分块台面","OF-台面延伸","OF-连体上架"]},"C":{"description":"中央屏、端屏、侧屏、全高侧屏、转角连接、承重侧柜。 复核。加直连、L 接、T 接、十字接、端板、屏风对接走线、桌柜附件挂接。","optionCodes":["OF-中央屏","OF-端屏","OF-侧屏","OF-全高侧屏","OF-直连","OF-L接","OF-T接","OF-十字接","OF-承重落地副柜"]},"D":{"description":"屏风承重、钢架独立承重、柜体承重、混合承重。 复核。加自承桌架、屏面托臂、壁侧挂装、共柜承重。结构支撑关系必须有安装图。","optionCodes":["OF-屏风承重","OF-自承桌架","OF-柜体承重","OF-混合承重","OF-屏面托臂","OF-壁侧挂装"]},"E":{"description":"贴面工作面、织物、毛毡、玻璃、金属饰面。 复核。记录台面饰面、屏风软面、玻璃或金属框的分部件值。","optionCodes":[]},"F":{"description":"走线桥、插座、置物架、挂件轨道、共享储物。 复核。加线缆穿屏、工位插座、可换屏片、个人储物、夹装配件。","optionCodes":["OF-走线桥","OF-工位插座","OF-置物架","OF-挂件轨道","OF-共享储物","OF-线缆穿屏","OF-可换屏片"]}}'::jsonb, '屏风位置/厚度/高度、分隔边界、中缝及工位拓扑。可拆桌屏单独配置。 · 空间记录屏厚、实际围合路径、缺口/出入口和工位操作侧。高低屏高度影响空间感而非地面宽度。 ·', '0ab5efdae42469b12c98a61b3db704f2', '685898f00014bfc43a8f1d0c7abd1900'),
('HEIGHT_ADJUSTABLE_DESK', 'HEIGHT_ADJUSTABLE_DESK', '升降工作桌', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"先看展开工作面，再核对转角副翼或双面连体。不同升降高度不另立主形。","maxSelections":1,"optionCodes":["OF-直线","OF-圆角直线","OF-L形","OF-120°扇形","OF-半岛端头","OF-对坐连体","OF-转角附翼"]},"B":{"description":"核对主工作面、回桌及高差，区分拼接副台与台下柜顶。","optionCodes":["OF-独立升降主面","OF-双独立升降面","OF-分段副台","OF-翻盖线槽","OF-一字台面","OF-L型台面","OF-弧形台面","OF-带挡板"]},"C":{"description":"检查屏风、侧柜和走线件与桌边的连接，旁放家具不计入。","optionCodes":["OF-侧接副台","OF-桌装屏风","OF-横梁拉杆","OF-线束导链","OF-走线槽盒","OF-副柜侧柜","OF-屏风隔断","OF-桌前挡板","OF-桌下挂柜","OF-承重落地副柜","OF-非承重侧柜"]},"D":{"description":"沿主台面向下确认桌腿、框架及参与承重的柜体。","optionCodes":["OF-T形升降柱","OF-C形升降柱","OF-板式升降柱","OF-隐藏式升降柱","OF-联动多柱","OF-四直腿","OF-升降立柱腿"]},"F":{"description":"查升降控制、附件和线路配置。仅见开孔不能推断供电。","optionCodes":["OF-电动升降","OF-手摇升降","OF-记忆位","OF-遇阻回退","OF-理线槽","OF-手动升降","OF-线盒","OF-供电","OF-走线","OF-活动柜","OF-挡板","OF-主机托","OF-键盘架","OF-升降机构","OF-走线桥"]}}'::jsonb, '按脚架最大外伸定位，记录升降上下限及控制器突出，核对横梁与桌下柜的间距。', '升降工作桌', '{"A":{"description":"直线、圆角直线、L 形。 复核。增加 90°、120° 转角和半岛工作面。双面工作站按工位排布记录。","maxSelections":1,"optionCodes":["OF-直线","OF-L形","OF-对坐连体","OF-转角附翼"]},"B":{"description":"平面、弧口、分区、上下层台面。 复核。加独立上下层台面、分区独立可升面、带附属托板，颜色变化保留在部件。","optionCodes":["OF-独立升降主面","OF-双独立升降面","OF-分段副台","OF-翻盖线槽"]},"C":{"description":"无副柜、独立副柜、共享屏、侧挡、联机架。 复核。加独立屏、共享屏、挡板附着点、桌下托件、桌架联接和线缆固定点。","optionCodes":["OF-侧接副台","OF-桌装屏风","OF-横梁拉杆","OF-线束导链"]},"D":{"description":"立柱结构、T 脚、C 脚。 复核。区分 T 脚中置和 C 脚偏置、落地短脚、伸缩柱数、有无稳定横梁。","optionCodes":["OF-T形升降柱","OF-C形升降柱","OF-板式升降柱","OF-隐藏式升降柱","OF-联动多柱"]},"E":{"description":"贴面、HPL、木皮、实木。架面饰材分部件。 复核。区分可见台面饰面、立柱/横梁涂层和软屏材。","optionCodes":[]},"F":{"description":"电动、手摇、气动、记忆、防夹、走线链。 复核。加单/双工位独立升降、行程限位、控制器位置、电缆伸缩或拖链。","optionCodes":["OF-电动升降","OF-手摇升降","OF-记忆位","OF-遇阻回退","OF-理线槽"]}}'::jsonb, '记录实际脚架最外廓、升降高度范围和控件突出。贴墙空间按型号核对。 · 存最小/最大高度及脚架最外廓，核对贴墙、横梁与桌下柜是否干涉。 ·', '838bc4fca7407bd9b4377bde3bf301a1', '54205f713021f42ca8d77ccdc47943eb'),
('EXECUTIVE_DESK', 'MANAGER_DESK', '主管桌 / 班台', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"沿工作面看有几段返台。三侧留入口与四边闭合有别，独立后柜不改变主台形状。","maxSelections":1,"optionCodes":["OF-直线","OF-L形","OF-回字围合","OF-弧形前缘","OF-非对称延伸","OF-U形","OF-半岛端头"]},"B":{"description":"核对主工作面、回桌及高差，区分拼接副台与台下柜顶。","optionCodes":["OF-厚板","OF-悬浮台面","OF-拼接副台","OF-内嵌写字面","OF-前缘座位凹口","OF-一字台面","OF-L型台面","OF-弧形台面","OF-带挡板","OF-薄平板","OF-翻盖线槽"]},"C":{"description":"检查屏风、侧柜和走线件与桌边的连接，旁放家具不计入。","optionCodes":["OF-承重落地副柜","OF-非承重侧柜","OF-落地侧板","OF-桌前挡板","OF-外接后柜","OF-走线槽盒","OF-副柜侧柜"]},"D":{"description":"沿主台面向下确认桌腿、框架及参与承重的柜体。","optionCodes":["OF-板式落地支撑","OF-门字U框","OF-宽扁斜脚","OF-柜体承重","OF-悬浮内收支撑","OF-四直腿","OF-实木桌腿","OF-钢架桌腿","OF-升降立柱腿"]},"F":{"description":"查升降控制、附件和线路配置。仅见开孔不能推断供电。","optionCodes":["OF-线盒","OF-吊抽","OF-可拆副台","OF-设备储存","OF-隐藏式收纳","OF-供电","OF-理线槽","OF-走线","OF-活动柜","OF-升降机构","OF-电动升降","OF-抽屉","OF-可开启线盖","OF-主机托","OF-键盘架"]}}'::jsonb, '以坐向标副台左右及能否换边，核对侧柜、桌腿与座椅移动范围。', '主管桌 / 班台', '{"A":{"description":"直线、L 形、双侧/U 形、弧形。 复核。加半岛端头、直线悬挑和单/双返台的整体形态，右/左必须有统一观察基准。","maxSelections":1,"optionCodes":["OF-直线","OF-L形","OF-回字围合","OF-弧形前缘","OF-非对称延伸"]},"B":{"description":"平板、厚台面、悬浮台面、皮垫嵌面。 复核。加主副台高差、嵌入式皮垫、桌面分层、可单独升降的工作段。","optionCodes":["OF-厚板","OF-悬浮台面","OF-拼接副台","OF-内嵌写字面","OF-前缘座位凹口"]},"C":{"description":"侧副柜、后柜、挡板、外置延伸台。 复核。区分桌柜连体、可重装的返台、独立后柜和装饰/承重侧板。","optionCodes":["OF-承重落地副柜","OF-非承重侧柜","OF-落地侧板","OF-桌前挡板","OF-外接后柜"]},"D":{"description":"四脚、板式落地、封闭箱体、悬浮钢架、柜体承重。 复核。增加半岛端柱、下挂托板、台体框、柜面承托和墙侧支撑。","optionCodes":["OF-板脚","OF-门字U框","OF-宽扁斜脚","OF-柜体承重","OF-悬浮内收支撑"]},"E":{"description":"木皮、HPL、漆面、皮垫、金属或石材饰面。 复核。木皮、台面饰面、皮垫、漆面柜门和外露金属按部件列。","optionCodes":[]},"F":{"description":"线盒、升降、照明、密码锁、隐蔽抽屉。 复核。加移门取用、可选线孔、局部升降、集成电源以及独立锁箱。","optionCodes":["OF-线盒","OF-吊抽","OF-可拆副台","OF-设备储存","OF-隐藏式收纳"]}}'::jsonb, '左/右以坐在操作侧为基准，核实是否可换向。后柜区分连体与独立。 · 用坐在操作侧定义左右，实际可换向则按可供配置记录。验后柜的开门和拉开座椅空间。 ·', 'da386a93cfef3f5a924806736c037c87', '2a9e3ff2b0e1b304395ec4e5e0392cb9'),
('EXECUTIVE_DESK', 'EXECUTIVE_DESK', '主管桌 / 班台', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"沿工作面看有几段返台。三侧留入口与四边闭合有别，独立后柜不改变主台形状。","maxSelections":1,"optionCodes":["OF-直线","OF-L形","OF-回字围合","OF-弧形前缘","OF-非对称延伸","OF-U形","OF-半岛端头"]},"B":{"description":"核对主工作面、回桌及高差，区分拼接副台与台下柜顶。","optionCodes":["OF-厚板","OF-悬浮台面","OF-拼接副台","OF-内嵌写字面","OF-前缘座位凹口","OF-一字台面","OF-L型台面","OF-弧形台面","OF-带挡板","OF-翻盖线槽"]},"C":{"description":"检查屏风、侧柜和走线件与桌边的连接，旁放家具不计入。","optionCodes":["OF-承重落地副柜","OF-非承重侧柜","OF-落地侧板","OF-桌前挡板","OF-外接后柜","OF-走线槽盒","OF-副柜侧柜"]},"D":{"description":"沿主台面向下确认桌腿、框架及参与承重的柜体。","optionCodes":["OF-板式落地支撑","OF-门字U框","OF-宽扁斜脚","OF-柜体承重","OF-悬浮内收支撑","OF-四直腿","OF-实木桌腿","OF-钢架桌腿","OF-升降立柱腿"]},"F":{"description":"查升降控制、附件和线路配置。仅见开孔不能推断供电。","optionCodes":["OF-线盒","OF-吊抽","OF-可拆副台","OF-设备储存","OF-隐藏式收纳","OF-供电","OF-理线槽","OF-走线","OF-活动柜","OF-升降机构","OF-电动升降","OF-抽屉","OF-可开启线盖","OF-主机托","OF-键盘架"]}}'::jsonb, '以使用者坐向定左右，区分连体侧柜和独立后柜，检查抽屉拉出及座椅后退空间。', '主管桌 / 班台', '{"A":{"description":"直线、L 形、双侧/U 形、弧形。 复核。加半岛端头、直线悬挑和单/双返台的整体形态，右/左必须有统一观察基准。","maxSelections":1,"optionCodes":["OF-直线","OF-L形","OF-回字围合","OF-弧形前缘","OF-非对称延伸"]},"B":{"description":"平板、厚台面、悬浮台面、皮垫嵌面。 复核。加主副台高差、嵌入式皮垫、桌面分层、可单独升降的工作段。","optionCodes":["OF-厚板","OF-悬浮台面","OF-拼接副台","OF-内嵌写字面","OF-前缘座位凹口"]},"C":{"description":"侧副柜、后柜、挡板、外置延伸台。 复核。区分桌柜连体、可重装的返台、独立后柜和装饰/承重侧板。","optionCodes":["OF-承重落地副柜","OF-非承重侧柜","OF-落地侧板","OF-桌前挡板","OF-外接后柜"]},"D":{"description":"四脚、板式落地、封闭箱体、悬浮钢架、柜体承重。 复核。增加半岛端柱、下挂托板、台体框、柜面承托和墙侧支撑。","optionCodes":["OF-板脚","OF-门字U框","OF-宽扁斜脚","OF-柜体承重","OF-悬浮内收支撑"]},"E":{"description":"木皮、HPL、漆面、皮垫、金属或石材饰面。 复核。木皮、台面饰面、皮垫、漆面柜门和外露金属按部件列。","optionCodes":[]},"F":{"description":"线盒、升降、照明、密码锁、隐蔽抽屉。 复核。加移门取用、可选线孔、局部升降、集成电源以及独立锁箱。","optionCodes":["OF-线盒","OF-吊抽","OF-可拆副台","OF-设备储存","OF-隐藏式收纳"]}}'::jsonb, '左/右以坐在操作侧为基准，核实是否可换向。后柜区分连体与独立。 · 用坐在操作侧定义左右，实际可换向则按可供配置记录。验后柜的开门和拉开座椅空间。 ·', '30d2af9a997d7a5b622666b932a86b09', 'b0b0ab24e9148c04b11c751810cb8287'),
('CONFERENCE_TABLE', 'CONFERENCE_TABLE', '会议桌', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"两侧平直、端部半圆为跑道形。长边向外鼓且有短端边为船形，椭圆没有直边。","maxSelections":1,"optionCodes":["OF-矩形","OF-圆形","OF-椭圆形","OF-船形","OF-跑道形","OF-U形","OF-V形","OF-拼接环形","OF-圆角矩形","OF-方形","OF-梯形","OF-半圆形","OF-弧边三角","OF-弧形"]},"B":{"description":"看台面分块、拼缝、开口和附加面，区别材质纹路。","optionCodes":["OF-整块台面","OF-分片台面","OF-拼缝台面","OF-中央设备槽","OF-可换端板","OF-弧形台面","OF-翻盖线槽"]},"C":{"description":"按桌边接合、分体扣件和实际连接的配件记录。","optionCodes":["OF-首续连接","OF-拼桌连接扣","OF-端板","OF-独立媒体端","OF-走线槽盒"]},"D":{"description":"看台下承重路径和地面接点，区分共架、独脚与独立支腿。","optionCodes":["OF-四直腿","OF-门字U框","OF-钢架桌腿","OF-中央柱底座","OF-板式落地支撑","OF-共享纵梁","OF-T形脚","OF-箱式落地","OF-实木桌腿","OF-脚轮框架"]},"F":{"description":"翻折、拼接、布线或供电各自查找机构或接口，不能由用途推断。","optionCodes":["OF-供电","OF-线盒","OF-线缆检修","OF-桌面扩展","OF-重组","OF-可开启线盖","OF-走线","OF-移动","OF-理线槽","OF-无功能件"]}}'::jsonb, '标清首段、连接段与端段，扣除桌腿和接缝遮挡后核对各边可用椅位。', '会议桌', '{"A":{"description":"矩形、圆角矩形、跑道、船形、椭圆、圆、方、U 形。 复核。加梯形、D 形、六边、多边模块与半圆端。跑道为两端圆弧、船形侧边收弧，椭圆独立。","maxSelections":1,"optionCodes":["OF-矩形","OF-圆形","OF-椭圆形","OF-船形","OF-跑道形","OF-U形","OF-V形","OF-拼接环形"]},"B":{"description":"固定面、拼接面、中央带槽面、分段延伸面。 复核。加固定拼接平台、独立可加节、可开启线槽盖、可拆嵌条或媒体区。","optionCodes":["OF-整块台面","OF-分片台面","OF-拼缝台面","OF-中央设备槽","OF-可换端板"]},"C":{"description":"模块拼接端、外接侧模块、媒体端头。 复核。加端段、续段、桌间并接、外伸供应盒和贴墙媒体接口，座椅不作为台体附件自动合并。","optionCodes":["OF-首续连接","OF-拼桌连接扣","OF-端板","OF-独立媒体端"]},"D":{"description":"四腿、T 脚、单柱、双柱、箱式板脚、连续梁。 复核。加 Y 底、偏置脚或成对端脚、中央中梁和活动端柱。腿架位置用规格定位。","optionCodes":["OF-四直腿","OF-门字U框","OF-钢架桌腿","OF-中央柱底座","OF-板脚","OF-共享纵梁"]},"E":{"description":"HPL、木皮、实木、玻璃、石材饰面。 复核。台面、封边、嵌条和底架用各自的板面、木皮、金属或玻璃。","optionCodes":[]},"F":{"description":"插座盒、话筒孔、走线、翻盖、可伸展、带轮。 复核。加分段带电、可切换盖板、可延展、活动推行或翻折配置。交期与报价另存。","optionCodes":["OF-供电","OF-线盒","OF-线缆检修","OF-桌面扩展","OF-重组"]}}'::jsonb, '记录各段实际尺寸、桌下净空与椅位。位数与排椅规则分别校验。 · 首尾段、续接段及桌腿对排椅的遮挡需要真值。把座位可用段与名义最大席位区分。 · ·', '60bc96618235ea520932b4b0fc995f9c', '0499dbf7e3a79159592d74d89d5267d1'),
('TRAINING_TABLE', 'TRAINING_TABLE', '培训桌', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"按展开使用时的单桌边界识别，区分直边梯形、弧边扇形与半圆。翻起状态另记。","maxSelections":1,"optionCodes":["OF-矩形","OF-梯形","OF-半圆形","OF-扇形","OF-弧边拼组","OF-圆角矩形","OF-弧形"]},"B":{"description":"看台面分块、拼缝、开口和附加面，区别材质纹路。","optionCodes":["OF-整块台面","OF-翻转台面","OF-折页台面","OF-可写面","OF-带挡板","OF-一字台面","OF-弧形台面"]},"C":{"description":"按桌边接合、分体扣件和实际连接的配件记录。","optionCodes":["OF-拼桌连接扣","OF-活动挡板","OF-连排件","OF-首末端板","OF-走线槽盒"]},"D":{"description":"看台下承重路径和地面接点，区分共架、独脚与独立支腿。","optionCodes":["OF-脚轮框架","OF-折叠交叉架","OF-门字U框","OF-T形脚","OF-雪橇脚","OF-四直腿","OF-可锁脚轮","OF-双柱架","OF-实木桌腿"]},"F":{"description":"翻折、拼接、布线或供电各自查找机构或接口，不能由用途推断。","optionCodes":["OF-翻板","OF-移动","OF-套叠","OF-折叠","OF-锁止","OF-供电","OF-线盒","OF-抽屉","OF-走线","OF-理线槽","OF-无功能件"]}}'::jsonb, '记录展开、翻起及套叠尺寸，弧形拼组需标接合边和夹角。', '培训桌', '{"A":{"description":"长方形、梯形、半圆、弧边、扇形。 复核。加鹅卵形、六边、多边、月牙、梯形和半圆接端。台面形状依据规格或平面图。","maxSelections":1,"optionCodes":["OF-矩形","OF-梯形","OF-半圆形","OF-扇形","OF-弧边拼组"]},"B":{"description":"固定面、翻板、折叠面。 复核。工作面固定、翻板面、折腿台面与可旋转工作面区分。人数按规格保存。","optionCodes":["OF-整块台面","OF-翻转台面","OF-折页台面","OF-可写面"]},"C":{"description":"跨桌扣、侧挂挡板、并桌连接、折叠铰接边。 复核。加连桌扣、合页式挡板、可取挡板、专用级联线件与可接电源端。","optionCodes":["OF-并桌扣","OF-活动挡板","OF-连排件","OF-首末端板"]},"D":{"description":"四腿、T 脚、双柱、锁止脚轮。 复核。加 T 脚、C 脚、可折腿、偏置脚、锁止脚轮；套叠能力属于具体型号。","optionCodes":["OF-脚轮框架","OF-折叠交叉架","OF-门字U框","OF-T形脚","OF-雪橇脚"]},"E":{"description":"HPL、三聚氰胺饰面、木皮、金属架面。 复核。区分台面高压层压、普通饰面、挡板面、钢腿涂层。","optionCodes":[]},"F":{"description":"翻板、折叠、套叠、线盒、抽屉、带刹车。 复核。加顶面翻起、折腿收纳、套叠、并桌同步走线、运输推车关联。","optionCodes":["OF-翻板","OF-移动","OF-套叠","OF-折叠","OF-锁止","OF-供电"]}}'::jsonb, '展开/收纳尺寸分开存。弧边拼装用连接边与角度。 · 展开、翻起、叠放三类参数分开。型号限制的禁夹附件在适配表处理。 ·', '2f8f0a077f9d14f0a57e9390aa7cbca4', '6eab41ec910c4445e294e44601be73be'),
('HUDDLE_TABLE', 'HUDDLE_TABLE', '洽谈桌', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"按临近桌沿的直边与弧边判断主形，座位数和媒体连接不决定轮廓。","maxSelections":1,"optionCodes":["OF-圆形","OF-方形","OF-跑道形","OF-D形靠墙","OF-弧边三角","OF-椭圆形","OF-矩形","OF-圆角矩形","OF-半圆形","OF-弧形"]},"B":{"description":"看台面分块、拼缝、开口和附加面，区别材质纹路。","optionCodes":["OF-整块台面","OF-中央设备槽","OF-双层台面","OF-弧形台面","OF-翻盖线槽"]},"C":{"description":"按桌边接合、分体扣件和实际连接的配件记录。","optionCodes":["OF-媒体端连接","OF-墙面接边","OF-桌边导线口","OF-走线槽盒"]},"D":{"description":"看台下承重路径和地面接点，区分共架、独脚与独立支腿。","optionCodes":["OF-中央柱底座","OF-四直腿","OF-圆盘底座","OF-板式落地支撑","OF-实木桌腿","OF-脚轮框架"]},"F":{"description":"翻折、拼接、布线或供电各自查找机构或接口，不能由用途推断。","optionCodes":["OF-供电","OF-理线槽","OF-移动","OF-升降","OF-线盒","OF-走线","OF-无功能件"]}}'::jsonb, '按座位朝向和实际桌面边长验位，检查圆盘底座与沙发脚或椅脚的重叠。', '洽谈桌', '{"A":{"description":"圆、方、圆角方、小矩形、椭圆、三角。 复核。加三叶/圆角三角、鹅卵形、半圆靠墙或带端头的开放型，容量不直接决定类型。","maxSelections":1,"optionCodes":["OF-圆形","OF-方形","OF-跑道形","OF-D形靠墙","OF-弧边三角"]},"B":{"description":"平板、圆角、媒体托架或翻盖面。 复核。加以站姿或坐姿使用的台面、内置线盒盖、低几式工作面，台高实际存毫米。","optionCodes":["OF-整块台面","OF-中央设备槽","OF-双层台面"]},"C":{"description":"无附属、侧翼、接屏支架、靠墙连接。 复核。加贴墙边、媒体定位端、支臂接口、沙发边挑臂、双台拼点。","optionCodes":["OF-媒体端连接","OF-墙面接边","OF-桌边导线口"]},"D":{"description":"中央柱、圆盘、四脚、T 脚。 复核。加圆盘、锥柱、分叉柱、框架和带轮底，区分自立与墙固。","optionCodes":["OF-中央柱底座","OF-四直腿","OF-圆盘底座","OF-板脚"]},"E":{"description":"贴面、木皮、实木、金属、石材。 复核。层压板、木皮、玻璃或石材、金属底架和软包侧板可分别映射。","optionCodes":[]},"F":{"description":"插座、走线、显示器托架、可移动。 复核。加可移动、拼接、桌面取电、适配显示器或内置储物。","optionCodes":["OF-供电","OF-理线槽","OF-移动","OF-升降"]}}'::jsonb, '会议与洽谈可共用轮廓模板。用途与可坐人数单独记录。 · 顶部可视轮廓与承托脚都要验。圆盘底座、沙发腿和椅脚可能争用同一范围。 ·', 'd656b1796eb99a98663235639dfa3a45', 'cc5462452f017bdc408b1f4893ea4d80'),
('COLLABORATION_TABLE', 'BAR_TABLE', '吧台桌', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"看站立使用面的轮廓和端头延伸，台面高度另按规格记录。","maxSelections":1,"optionCodes":["DT-圆桌","DT-矩形","DT-长条形","DT-半岛端头","DT-方桌","DT-跑道形","DT-半圆桌","DT-D形靠墙","DT-八角","DT-吧台桌","DT-岛台一体桌","DT-并列连体","DT-异形/其他","DT-梯形组合","DT-椭圆桌","DT-自由曲线","DT-船形"]},"B":{"description":"看台面分块、拼缝、开口和附加面，区别材质纹路。","optionCodes":["DT-高位台面","DT-双层台面","DT-拼接副台","DT-中位隐藏增板","DT-中插板","DT-其他","DT-内嵌台面","DT-分片台面","DT-分片转动台面","DT-单侧翻板","DT-单端拉伸面","DT-厚台面","DT-双侧翻板","DT-双端拉伸面","DT-可拆独立增板","DT-围边台面","DT-嵌套拉出","DT-平板薄面","DT-悬浮台面","DT-拼缝台面","DT-整块台面","DT-翻板台面","DT-转盘台面"]},"C":{"description":"按桌边接合、分体扣件和实际连接的配件记录。","optionCodes":["DT-站靠边","DT-墙面接边","DT-拼桌连接扣","DT-倒角边","DT-圆角边","DT-墙面铰接","DT-增节端","DT-异形/其他","DT-桌下藏板","DT-瀑布边","DT-直边","DT-自然边","DT-裙边/立水","DT-门腿转开","DT-马肚边"]},"D":{"description":"看台下承重路径和地面接点，区分共架、独脚与独立支腿。","optionCodes":["DT-中央柱底座","DT-四直腿","DT-框架脚","DT-落地箱体","DT-T形/一字底座","DT-U形/口字框架","DT-交叉底座","DT-可移底脚","DT-喇叭/郁金香底座","DT-壁挂三角支架","DT-外伸底脚","DT-外八腿","DT-工字/H形底座","DT-异形/其他","DT-悬浮/内收底座","DT-折叠交叉架","DT-折叠支架","DT-粗柱腿","DT-脚轮框架","DT-跨梁承重","DT-锥形腿","DT-门腿"]},"F":{"description":"翻折、拼接、布线或供电各自查找机构或接口，不能由用途推断。","optionCodes":["DT-供电","DT-带滚轮","DT-可拼接","DT-脚踏","DT-升降","DT-伸缩式","DT-其他","DT-单端加长","DT-双端加长","DT-台面升高","DT-固定式","DT-带储物","DT-带电器件","DT-折叠式","DT-折起贴墙","DT-折页展开","DT-收纳锁定","DT-旋转展开","DT-移动"]}}'::jsonb, '按站立或高凳使用侧核对台面高度和桌下净高，脚踏、桌脚与凳底座分别验位。', '协作高桌 / 茶歇桌', '{"A":{"description":"长方、圆、方、跑道、边搭 C 形。 复核。加长岛台、方/圆单柱桌、可贴沙发的 C 形低边几。高桌与矮几的用途按规格确认。","maxSelections":1,"optionCodes":["DT-圆形","DT-矩形","DT-长条形","DT-半岛端头"]},"B":{"description":"平面、圆角面、层板、可嵌电源面。 复核。加共享长台面、集中供电区、双层置物平台和低位服务段。","optionCodes":["DT-高位台面","DT-双层台面","DT-拼接副台"]},"C":{"description":"横向串联、贴沙发边、靠墙、高脚踏横杆。 复核。加共享脚踏横杆、扩展边、端头挂钩、桌椅配套和桌屏。","optionCodes":["DT-站靠边","DT-墙面接边","DT-拼桌连接扣"]},"D":{"description":"四脚、门字框、中央柱、C 架、脚轮。 复核。加中央盘底、四脚带脚踏、箱式岛台、落地脚架和移动脚轮。","optionCodes":["DT-中央柱底座","DT-四直腿","DT-框架脚","DT-落地箱体"]},"E":{"description":"木皮、HPL、实木、石材、金属。 复核。台面耐用饰面、外露金属或木和外挂脚踏分别定义。","optionCodes":[]},"F":{"description":"脚踏杆、桌电、挂钩、可移动。 复核。加壁侧支持、边桌可滑入、高脚椅配套、供电和工具挂载。","optionCodes":["DT-供电","DT-轮式移位","DT-可拼接","DT-脚踏"]}}'::jsonb, '桌高和座高配合。沙发边托台重点检查挑臂及下方避让。 · 先验桌高与实际座高、脚踏位置及主要使用侧，再验台面和底圈外廓。 ·', 'b316a21ae0f0882d5fd092db5244369a', 'edfa79dcd73638dc0ee7845209b74106'),
('COLLABORATION_TABLE', 'COFFEE_TABLE', '茶几', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"看主茶几外缘，套几另核各单桌轮廓和能否嵌套。","maxSelections":1,"optionCodes":["TB-圆形","TB-方形","TB-矩形","TB-椭圆","TB-跑道形","TB-弧边三角","TB-D形","TB-鼓形/墩式","TB-组合套几","TB-有机拼组","TB-长条形","TB-半圆靠墙","TB-异形/其他","TB-托盘式","TB-鹅卵石形"]},"B":{"description":"看台面分块、拼缝、开口和附加面，区别材质纹路。","optionCodes":["TB-薄台面","TB-厚台面","TB-双层台面","TB-可取托盘","TB-可升起桌面","TB-可滑移面","TB-半开收纳面","TB-其他","TB-内嵌/下沉台面","TB-异形拼色/拼接台面","TB-悬浮台面","TB-拼接副台"]},"C":{"description":"按桌边接合、分体扣件和实际连接的配件记录。","optionCodes":["TB-直边","TB-圆弧边","TB-倒角边","TB-围边","TB-并桌拼边","TB-异形/其他","TB-拼桌连接扣","TB-水波纹边","TB-瀑布边","TB-自然边","TB-马肚边"]},"D":{"description":"看台下承重路径和地面接点，区分共架、独脚与独立支腿。","optionCodes":["TB-中央柱底座","TB-四直腿","TB-框架脚","TB-落地箱体","TB-单柱圆盘底座","TB-嵌套错高脚架","TB-交叉底座","TB-储物箱支撑","TB-外伸十字脚","TB-外八腿","TB-异形/其他","TB-悬浮底座","TB-无腿墩式","TB-粗柱腿","TB-线框底座","TB-细直腿","TB-落地式","TB-金属框架","TB-锥形腿"]},"F":{"description":"翻折、拼接、布线或供电各自查找机构或接口，不能由用途推断。","optionCodes":["TB-供电","TB-升降台面","TB-托盘可取","TB-套叠收纳","TB-滚轮","TB-可拼接","TB-抽屉","TB-推拉台面","TB-茶几与餐桌两用","TB-交叉架抬升","TB-其他","TB-分体独用","TB-升起后储物","TB-增板扩展","TB-层板","TB-折叠","TB-收脚折叠","TB-旋转功能件","TB-桌面旋转","TB-无功能件"]}}'::jsonb, '按桌面和支脚的最大外廓验通道，组合款另记各件分开与套放时的尺寸。', '协作高桌 / 茶歇桌', '{"A":{"description":"长方、圆、方、跑道、边搭 C 形。 复核。加长岛台、方/圆单柱桌、可贴沙发的 C 形低边几。高桌与矮几的用途按规格确认。","maxSelections":1,"optionCodes":["TB-圆形","TB-矩形","TB-长条形","TB-半岛端头"]},"B":{"description":"平面、圆角面、层板、可嵌电源面。 复核。加共享长台面、集中供电区、双层置物平台和低位服务段。","optionCodes":["TB-高位台面","TB-双层台面","TB-拼接副台"]},"C":{"description":"横向串联、贴沙发边、靠墙、高脚踏横杆。 复核。加共享脚踏横杆、扩展边、端头挂钩、桌椅配套和桌屏。","optionCodes":["TB-站靠边","TB-墙面接边","TB-拼桌连接扣"]},"D":{"description":"四脚、门字框、中央柱、C 架、脚轮。 复核。加中央盘底、四脚带脚踏、箱式岛台、落地脚架和移动脚轮。","optionCodes":["TB-中央柱底座","TB-四直腿","TB-框架脚","TB-落地箱体"]},"E":{"description":"木皮、HPL、实木、石材、金属。 复核。台面耐用饰面、外露金属或木和外挂脚踏分别定义。","optionCodes":[]},"F":{"description":"脚踏杆、桌电、挂钩、可移动。 复核。加壁侧支持、边桌可滑入、高脚椅配套、供电和工具挂载。","optionCodes":["TB-供电","TB-轮式移位","TB-可拼接","TB-脚踏"]}}'::jsonb, '桌高和座高配合。沙发边托台重点检查挑臂及下方避让。 · 先验桌高与实际座高、脚踏位置及主要使用侧，再验台面和底圈外廓。 ·', '4f76e191771d68da7df8dc326ac0ba22', '8e1368643fffbe7d2e2c0fe810a1bfc0'),
('COLLABORATION_TABLE', 'SIDE_TABLE', '边几', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"看使用面和侧边悬出。C 形需有侧向开口和能伸入座下的底架。","maxSelections":1,"optionCodes":["TB-C形","TB-圆形","TB-方形","TB-矩形","TB-椭圆","TB-半圆靠墙","TB-D形","TB-组合套几","TB-托盘式","TB-半岛端头","TB-异形/其他","TB-弧边三角","TB-有机拼组","TB-跑道形","TB-长条形","TB-鹅卵石形","TB-鼓形/墩式"]},"B":{"description":"看台面分块、拼缝、开口和附加面，区别材质纹路。","optionCodes":["TB-薄台面","TB-厚台面","TB-双层台面","TB-可取托盘","TB-可升起桌面","TB-可滑移面","TB-高位台面","TB-其他","TB-内嵌/下沉台面","TB-半开收纳面","TB-异形拼色/拼接台面","TB-悬浮台面","TB-拼接副台"]},"C":{"description":"按桌边接合、分体扣件和实际连接的配件记录。","optionCodes":["TB-直边","TB-圆弧边","TB-围边","TB-前伸托臂","TB-拼桌连接扣","TB-墙面接边","TB-倒角边","TB-并桌拼边","TB-异形/其他","TB-水波纹边","TB-瀑布边","TB-站靠边","TB-自然边","TB-靠墙固定边","TB-马肚边"]},"D":{"description":"看台下承重路径和地面接点，区分共架、独脚与独立支腿。","optionCodes":["TB-可插入底座","TB-中央柱底座","TB-四直腿","TB-框架脚","TB-落地箱体","TB-单柱圆盘底座","TB-嵌套错高脚架","TB-交叉底座","TB-储物箱支撑","TB-外伸十字脚","TB-外八腿","TB-异形/其他","TB-悬浮底座","TB-无腿墩式","TB-粗柱腿","TB-线框底座","TB-细直腿","TB-落地式","TB-金属框架","TB-锥形腿"]},"F":{"description":"翻折、拼接、布线或供电各自查找机构或接口，不能由用途推断。","optionCodes":["TB-供电","TB-托盘可取","TB-套叠收纳","TB-滚轮","TB-可拼接","TB-抽屉","TB-推拉台面","TB-交叉架抬升","TB-其他","TB-分体独用","TB-升起后储物","TB-升降台面","TB-增板扩展","TB-层板","TB-折叠","TB-收脚折叠","TB-旋转功能件","TB-无功能件","TB-桌面旋转","TB-脚踏"]}}'::jsonb, '贴靠沙发时检查挑臂下净空、支脚插入深度和侧面伸出量。', '协作高桌 / 茶歇桌', '{"A":{"description":"长方、圆、方、跑道、边搭 C 形。 复核。加长岛台、方/圆单柱桌、可贴沙发的 C 形低边几。高桌与矮几的用途按规格确认。","maxSelections":1,"optionCodes":["TB-圆形","TB-矩形","TB-长条形","TB-半岛端头"]},"B":{"description":"平面、圆角面、层板、可嵌电源面。 复核。加共享长台面、集中供电区、双层置物平台和低位服务段。","optionCodes":["TB-高位台面","TB-双层台面","TB-拼接副台"]},"C":{"description":"横向串联、贴沙发边、靠墙、高脚踏横杆。 复核。加共享脚踏横杆、扩展边、端头挂钩、桌椅配套和桌屏。","optionCodes":["TB-站靠边","TB-墙面接边","TB-拼桌连接扣"]},"D":{"description":"四脚、门字框、中央柱、C 架、脚轮。 复核。加中央盘底、四脚带脚踏、箱式岛台、落地脚架和移动脚轮。","optionCodes":["TB-中央柱底座","TB-四直腿","TB-框架脚","TB-落地箱体"]},"E":{"description":"木皮、HPL、实木、石材、金属。 复核。台面耐用饰面、外露金属或木和外挂脚踏分别定义。","optionCodes":[]},"F":{"description":"脚踏杆、桌电、挂钩、可移动。 复核。加壁侧支持、边桌可滑入、高脚椅配套、供电和工具挂载。","optionCodes":["TB-供电","TB-轮式移位","TB-可拼接","TB-脚踏"]}}'::jsonb, '桌高和座高配合。沙发边托台重点检查挑臂及下方避让。 · 先验桌高与实际座高、脚踏位置及主要使用侧，再验台面和底圈外廓。 ·', 'ac0bdd1e7e886b33603afadfa4e775da', '669536b2a76f31d68e83c39047b594af'),
('RECEPTION_DESK', 'RECEPTION_DESK', '接待台 / 前台', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"从来访者一侧观察柜台，区分直段、返台与弧形包围，工作人员入口净宽另记。","maxSelections":1,"optionCodes":["OF-直线","OF-L形","OF-弧形","OF-圆弧围合","OF-U形"]},"B":{"description":"核对主工作面、回桌及高差，区分拼接副台与台下柜顶。","optionCodes":["OF-双高低服务面","OF-低位服务面","OF-整块操作面","OF-后台内嵌面","OF-弧形台面"]},"C":{"description":"检查屏风、侧柜和走线件与桌边的连接，旁放家具不计入。","optionCodes":["OF-前挡面","OF-侧返台","OF-入口端","OF-设备开口","OF-拼接外角","OF-走线槽盒"]},"D":{"description":"沿主台面向下确认桌腿、框架及参与承重的柜体。","optionCodes":["OF-箱式落地","OF-踢脚内收","OF-可调地脚","OF-柜体承重"]},"F":{"description":"查升降控制、附件和线路配置。仅见开孔不能推断供电。","optionCodes":["OF-线盒","OF-嵌入照明","OF-设备储存","OF-检修","OF-供电","OF-走线","OF-理线槽","OF-抽屉","OF-可开启线盖","OF-书报架"]}}'::jsonb, '标面客方向、工作人员入口及低位服务段，核对内外侧进深与座椅后退空间。', '接待台 / 前台', '{"A":{"description":"直线、L 形、U 形、弧形、模块组合。 复核。加单侧开口双返、中央开口双席、半包围岛台与带外弧段的端台，按整体总成选图。","maxSelections":1,"optionCodes":["OF-直线","OF-L形","OF-弧形","OF-圆弧围合","OF-U形"]},"B":{"description":"单高度、双高度、带低位服务段、分体工作面。 复核。分客户台、操作台、独立低位办公/服务面、可更换交易台附板。","optionCodes":["OF-双高低服务面","OF-低位服务面","OF-整块操作面","OF-后台内嵌面"]},"C":{"description":"侧翼、端板、内侧储柜、返台。 复核。加左/右返台、开放端、踢脚端板、门洞、角接、交易台面底撑与终端放置点。","optionCodes":["OF-前挡面","OF-侧返台","OF-入口端","OF-设备开口","OF-拼接外角"]},"D":{"description":"落地箱体、板式、金属骨架、悬挑台面。 复核。定位落地柜体、悬挑托件、板式和独立支架。实物可拆接的部件数随厂方规格。","optionCodes":["OF-落地箱体","OF-踢脚内收","OF-可调地脚","OF-独立柜体承重"]},"E":{"description":"HPL、木皮、烤漆、玻璃、固体面材、石材饰面。 复核。面客前板、操作台、交易台和外饰嵌板可用不同台面或涂层。","optionCodes":[]},"F":{"description":"电源、灯带、锁柜、标牌、显示屏。 复核。加前台标识位、隐线、电源、独立设备托架和可锁储物。","optionCodes":["OF-线盒","OF-嵌入照明","OF-设备储存","OF-检修"]}}'::jsonb, '面客朝向、工作人员入口、低位段位置。内外两个外廓均需确认。 · 面客侧、工作人员入口、内外深度、低位段高度和工作人员座椅净空分别核对。 ·', '0f1f48de25e34be724169d4f3347c02e', '12c3a462c34c1b53b9fa5cde9d2ff757'),
('VIDEO_TABLE', 'CONFERENCE_TABLE', '视频会议桌与一体媒体协作桌', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"屏幕端统一作为前方，核对前后端宽度与两侧弯曲方向。屏幕数不决定桌形。","maxSelections":1,"optionCodes":["OF-V形","OF-梯形","OF-船形","OF-D形靠墙","OF-前宽后窄","OF-矩形","OF-U形","OF-圆角矩形","OF-跑道形","OF-弧形"]},"B":{"description":"看台面分块、拼缝、开口和附加面，区别材质纹路。","optionCodes":["OF-分片台面","OF-连续工作面","OF-摄像端设备面","OF-设备嵌入口","OF-弧形台面","OF-翻盖线槽"]},"C":{"description":"按桌边接合、分体扣件和实际连接的配件记录。","optionCodes":["OF-独立媒体端","OF-双侧走线口","OF-显示器挂接","OF-拼接端屏","OF-走线槽盒"]},"D":{"description":"看台下承重路径和地面接点，区分共架、独脚与独立支腿。","optionCodes":["OF-中央柱底座","OF-共享纵梁","OF-箱式落地","OF-壁挂配套","OF-实木桌腿","OF-四直腿","OF-脚轮框架"]},"F":{"description":"翻折、拼接、布线或供电各自查找机构或接口，不能由用途推断。","optionCodes":["OF-视频接入","OF-供电","OF-理线槽","OF-检修","OF-移动","OF-线盒","OF-走线"]}}'::jsonb, '标屏幕端及各椅位视向，核对屏幕伸出、设备舱开启和桌下净空。', '视频会议桌与一体媒体协作桌', '{"A":{"description":"矩形、梯形、D 形、U 形按样本归一。 复核。明确矩形、梯形、D 形、U 形与开放端型。屏幕端作为朝向与安装数据，不占主形态词。","maxSelections":1,"optionCodes":["OF-V形","OF-梯形","OF-船形","OF-D形靠墙","OF-前宽后窄"]},"B":{"description":"固定桌面、媒体端台面、中央带槽。 复核。加宽头或窄头媒体面、集成出线孔、独立媒体端面和侧向出线。","optionCodes":["OF-分片台面","OF-连续工作面","OF-摄像端设备面","OF-设备嵌入口"]},"C":{"description":"显示端、接屏件、独立媒体柜、墙端定位。 复核。加显示器固定面、端头柜、屏幕支腿、支臂接口和连接线通道。","optionCodes":["OF-独立媒体端","OF-双侧走线口","OF-显示器挂接","OF-拼接端屏"]},"D":{"description":"T 脚、柱脚、箱体、独立支架。 复核。加固定显示器独立脚架、偏置台柱、箱式设备底座及实际检修支撑。","optionCodes":["OF-中央柱底座","OF-共享纵梁","OF-落地箱体","OF-壁挂配套"]},"E":{"description":"HPL、木皮、金属饰面。 复核。台面、媒体柜面、线盖和屏幕/支架用各自的材质码。","optionCodes":[]},"F":{"description":"显示器接口、线槽、电源、集成设备仓。 复核。加可抽拔电源模块、可移动屏、设备检修、双屏联动和有线连接。","optionCodes":["OF-视频接入","OF-供电","OF-理线槽","OF-检修","OF-移动"]}}'::jsonb, '记录屏幕端与椅子朝向、设备伸出、桌下净空。梯形优先以带尺寸资料的样本落图。 · 按厂商图记录朝屏端、屏幕最外廓和设备开门区；沿桌排椅按座位视向校验。 ·', 'e01366b6be91140924a4bc15f141bcb1', '028039bb49f85501de2637d413ff1bd6'),
('VIDEO_TABLE', 'HUDDLE_TABLE', '视频会议桌与一体媒体协作桌', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"屏幕端统一作为前方，核对前后端宽度与两侧弯曲方向。屏幕数不决定桌形。","maxSelections":1,"optionCodes":["OF-V形","OF-梯形","OF-船形","OF-D形靠墙","OF-前宽后窄","OF-矩形","OF-U形","OF-圆角矩形","OF-跑道形","OF-弧形"]},"B":{"description":"看台面分块、拼缝、开口和附加面，区别材质纹路。","optionCodes":["OF-分片台面","OF-连续工作面","OF-摄像端设备面","OF-设备嵌入口","OF-弧形台面","OF-翻盖线槽"]},"C":{"description":"按桌边接合、分体扣件和实际连接的配件记录。","optionCodes":["OF-独立媒体端","OF-双侧走线口","OF-显示器挂接","OF-拼接端屏","OF-走线槽盒"]},"D":{"description":"看台下承重路径和地面接点，区分共架、独脚与独立支腿。","optionCodes":["OF-中央柱底座","OF-共享纵梁","OF-箱式落地","OF-壁挂配套","OF-实木桌腿","OF-四直腿","OF-脚轮框架"]},"F":{"description":"翻折、拼接、布线或供电各自查找机构或接口，不能由用途推断。","optionCodes":["OF-视频接入","OF-供电","OF-理线槽","OF-检修","OF-移动","OF-线盒","OF-走线"]}}'::jsonb, '按面向屏幕的实际座位排布，检查近端遮挡、屏架占地及接口位置。', '视频会议桌与一体媒体协作桌', '{"A":{"description":"矩形、梯形、D 形、U 形按样本归一。 复核。明确矩形、梯形、D 形、U 形与开放端型。屏幕端作为朝向与安装数据，不占主形态词。","maxSelections":1,"optionCodes":["OF-V形","OF-梯形","OF-船形","OF-D形靠墙","OF-前宽后窄"]},"B":{"description":"固定桌面、媒体端台面、中央带槽。 复核。加宽头或窄头媒体面、集成出线孔、独立媒体端面和侧向出线。","optionCodes":["OF-分片台面","OF-连续工作面","OF-摄像端设备面","OF-设备嵌入口"]},"C":{"description":"显示端、接屏件、独立媒体柜、墙端定位。 复核。加显示器固定面、端头柜、屏幕支腿、支臂接口和连接线通道。","optionCodes":["OF-独立媒体端","OF-双侧走线口","OF-显示器挂接","OF-拼接端屏"]},"D":{"description":"T 脚、柱脚、箱体、独立支架。 复核。加固定显示器独立脚架、偏置台柱、箱式设备底座及实际检修支撑。","optionCodes":["OF-中央柱底座","OF-共享纵梁","OF-落地箱体","OF-壁挂配套"]},"E":{"description":"HPL、木皮、金属饰面。 复核。台面、媒体柜面、线盖和屏幕/支架用各自的材质码。","optionCodes":[]},"F":{"description":"显示器接口、线槽、电源、集成设备仓。 复核。加可抽拔电源模块、可移动屏、设备检修、双屏联动和有线连接。","optionCodes":["OF-视频接入","OF-供电","OF-理线槽","OF-检修","OF-移动"]}}'::jsonb, '记录屏幕端与椅子朝向、设备伸出、桌下净空。梯形优先以带尺寸资料的样本落图。 · 按厂商图记录朝屏端、屏幕最外廓和设备开门区；沿桌排椅按座位视向校验。 ·', '9eb3dbb0873d56127f43a68f65d5eb4e', '86832e1d6885e98aab93d66232a4cbef'),
('FOCUS_DESK', 'STAFF_DESK', '阅览桌与专注桌', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"看个人工作面是否有转角或三边围屏，长排按独立分格与共用界面区分。","maxSelections":1,"optionCodes":["OF-直线","OF-L形","OF-三面围合","OF-连排单格"]},"B":{"description":"核对主工作面、回桌及高差，区分拼接副台与台下柜顶。","optionCodes":["OF-独立工作面","OF-连体上架","OF-前缘座位凹口","OF-一字台面","OF-L型台面","OF-弧形台面","OF-带挡板"]},"C":{"description":"检查屏风、侧柜和走线件与桌边的连接，旁放家具不计入。","optionCodes":["OF-端屏","OF-侧屏","OF-高背围屏","OF-桌灯接口","OF-走线槽盒","OF-副柜侧柜","OF-屏风隔断","OF-桌前挡板","OF-桌下挂柜"]},"D":{"description":"沿主台面向下确认桌腿、框架及参与承重的柜体。","optionCodes":["OF-自承桌架","OF-屏风承重","OF-墙面托臂","OF-柜体承重","OF-四直腿","OF-实木桌腿","OF-钢架桌腿","OF-升降立柱腿"]},"F":{"description":"查升降控制、附件和线路配置。仅见开孔不能推断供电。","optionCodes":["OF-照明","OF-工位插座","OF-共享储物","OF-线盒","OF-走线","OF-理线槽","OF-活动柜","OF-供电","OF-挡板","OF-主机托","OF-键盘架","OF-升降机构","OF-电动升降","OF-无功能件"]}}'::jsonb, '标操作侧、隔板突出与侧柜位置，预留座椅拉出和单人进出空间。', '阅览桌与专注桌', '{"A":{"description":"直线、L 形、三面围合。 复核。加直线开放、L 角、三面围合及共背多段。靠墙端和四席总组分别按安装与容量参数记录。","maxSelections":1,"optionCodes":["OF-直线","OF-L形","OF-三面围合","OF-连排单格"]},"B":{"description":"独立工作面、连续面、带上置层板。 复核。加架下工作面、置物层、局部灯架面、连续面和独立单元面。","optionCodes":["OF-独立工作面","OF-连体上架","OF-前缘座位凹口"]},"C":{"description":"侧屏、背屏、端屏、加接边、带柜单元。 复核。加起始单元、续接单元、双面共屏、开放侧、端屏及悬挂或独立柜。","optionCodes":["OF-端屏","OF-侧屏","OF-高背围屏","OF-桌灯接口"]},"D":{"description":"独立脚架、板式承重、共享支撑。 复核。加调平脚、共享侧板承重、完全独立支撑和固定位置安装。","optionCodes":["OF-自承桌架","OF-屏风承重","OF-墙面托臂","OF-柜体承重"]},"E":{"description":"三聚氰胺饰面、HPL、木皮、织物屏面。 复核。桌面、层板和前侧围板分别用饰面、木材、吸声软面、金属。","optionCodes":[]},"F":{"description":"照明、电源、托架、理线、书架。 复核。加桌灯、左右过线、书挡、置物层和可扩展位。","optionCodes":["OF-照明","OF-工位插座","OF-共享储物","OF-线盒"]}}'::jsonb, '记录隔板伸出、使用侧、独立/连续桌面与单元边界。 · 保存开口边、座椅拉出、屏板厚度与附柜位置。核对首件/续件归装配配置。 ·', 'be7996872d593ab3b52f909631553ec4', '5eee7ae1034f1d2c8649a17b75970fe0'),
('FOCUS_DESK', 'WORKSTATION', '阅览桌与专注桌', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"看个人工作面是否有转角或三边围屏，长排按独立分格与共用界面区分。","maxSelections":1,"optionCodes":["OF-直线","OF-L形","OF-三面围合","OF-连排单格"]},"B":{"description":"核对主工作面、回桌及高差，区分拼接副台与台下柜顶。","optionCodes":["OF-独立工作面","OF-连体上架","OF-前缘座位凹口","OF-一字台面","OF-L型台面","OF-弧形台面","OF-带挡板"]},"C":{"description":"检查屏风、侧柜和走线件与桌边的连接，旁放家具不计入。","optionCodes":["OF-端屏","OF-侧屏","OF-高背围屏","OF-桌灯接口","OF-走线槽盒","OF-副柜侧柜","OF-屏风隔断","OF-桌前挡板","OF-桌下挂柜"]},"D":{"description":"沿主台面向下确认桌腿、框架及参与承重的柜体。","optionCodes":["OF-自承桌架","OF-屏风承重","OF-墙面托臂","OF-柜体承重","OF-四直腿","OF-实木桌腿","OF-钢架桌腿","OF-升降立柱腿"]},"F":{"description":"查升降控制、附件和线路配置。仅见开孔不能推断供电。","optionCodes":["OF-照明","OF-工位插座","OF-共享储物","OF-线盒","OF-走线","OF-理线槽","OF-活动柜","OF-供电","OF-挡板","OF-主机托","OF-键盘架","OF-升降机构","OF-电动升降"]}}'::jsonb, '区分首件与续接件，记录屏板厚度、格口净宽、座椅拉出范围及共用分隔线。', '阅览桌与专注桌', '{"A":{"description":"直线、L 形、三面围合。 复核。加直线开放、L 角、三面围合及共背多段。靠墙端和四席总组分别按安装与容量参数记录。","maxSelections":1,"optionCodes":["OF-直线","OF-L形","OF-三面围合","OF-连排单格"]},"B":{"description":"独立工作面、连续面、带上置层板。 复核。加架下工作面、置物层、局部灯架面、连续面和独立单元面。","optionCodes":["OF-独立工作面","OF-连体上架","OF-前缘座位凹口"]},"C":{"description":"侧屏、背屏、端屏、加接边、带柜单元。 复核。加起始单元、续接单元、双面共屏、开放侧、端屏及悬挂或独立柜。","optionCodes":["OF-端屏","OF-侧屏","OF-高背围屏","OF-桌灯接口"]},"D":{"description":"独立脚架、板式承重、共享支撑。 复核。加调平脚、共享侧板承重、完全独立支撑和固定位置安装。","optionCodes":["OF-自承桌架","OF-屏风承重","OF-墙面托臂","OF-柜体承重"]},"E":{"description":"三聚氰胺饰面、HPL、木皮、织物屏面。 复核。桌面、层板和前侧围板分别用饰面、木材、吸声软面、金属。","optionCodes":[]},"F":{"description":"照明、电源、托架、理线、书架。 复核。加桌灯、左右过线、书挡、置物层和可扩展位。","optionCodes":["OF-照明","OF-工位插座","OF-共享储物","OF-线盒"]}}'::jsonb, '记录隔板伸出、使用侧、独立/连续桌面与单元边界。 · 保存开口边、座椅拉出、屏板厚度与附柜位置。核对首件/续件归装配配置。 ·', '3041ae4fe1f706f4e8336707e676f068', 'da7b07adf2645daf3bde1944b669840d'),
('CONTROL_CONSOLE', 'CONTROL_CONSOLE', '调度台与控制室操作台', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"连续曲线与直段拼成的折线分开。设备突出部分另量，不用屏幕代替操作台轮廓。","maxSelections":1,"optionCodes":["OF-直线","OF-连续弧形","OF-L形","OF-U形","OF-折线连续组","OF-半岛端头"]},"B":{"description":"核对主工作面、回桌及高差，区分拼接副台与台下柜顶。","optionCodes":["OF-分层设备台面","OF-操作面","OF-设备开口","OF-升降主面"]},"C":{"description":"检查屏风、侧柜和走线件与桌边的连接，旁放家具不计入。","optionCodes":["OF-显示器挂接","OF-后开检修","OF-柜侧连接","OF-拼接端头","OF-走线槽盒"]},"D":{"description":"沿主台面向下确认桌腿、框架及参与承重的柜体。","optionCodes":["OF-机架承重","OF-箱式落地","OF-升降立柱","OF-可调地脚"]},"F":{"description":"查升降控制、附件和线路配置。仅见开孔不能推断供电。","optionCodes":["OF-供电","OF-走线","OF-散热","OF-检修","OF-设备升降","OF-电动升降","OF-线盒","OF-理线槽"]}}'::jsonb, '标操作面朝向、设备接口和背部检修侧。分别核对屏梁外伸、弧形轨迹和升降行程。', '调度台与控制室操作台', '{"A":{"description":"直线、折线、弧形、转角。 复核。加模块直排、分段圆弧、折线角段、半岛与双向操作总成。角段与隔席位置记录拓扑。","maxSelections":1,"optionCodes":["OF-直线","OF-连续弧形","OF-L形","OF-U形","OF-折线连续组"]},"B":{"description":"分层工作面、设备台面、固定或升降面。 复核。加分层监视面、独立升降工作面、双面显示器轨和下挂设备区。","optionCodes":["OF-分层设备台面","OF-操作面","OF-设备开口","OF-升降主面"]},"C":{"description":"显示器梁、端板、并台口、设备后舱。 复核。加直/弧形显示器轨、装配端口、前检修面、后检修仓及侧模块。","optionCodes":["OF-显示器挂接","OF-后开检修","OF-柜侧连接","OF-拼接端头"]},"D":{"description":"模块钢架、底箱、升降承重框。 复核。加固定底箱、通风设备框、单或多柱升降框和连接底梁。","optionCodes":["OF-机架承重","OF-落地箱体","OF-升降立柱","OF-可调地脚"]},"E":{"description":"板材、HPL、金属饰面、软边。 复核。可见桌沿软包、饰面板、玻璃或金属面、设备底舱各自记录。","optionCodes":[]},"F":{"description":"显示器支臂、理线、独立升降、设备检修。 复核。加屏幕角度独立调节、前/后维护通道、散热、动力供电和线缆分区。","optionCodes":["OF-供电","OF-走线","OF-散热","OF-检修","OF-设备升降"]}}'::jsonb, '记录屏梁最大伸出、操作侧、背部检修、设备点位和升降范围。 要求操作与检修侧可区分。沿圆弧安装的显示器轨和站坐状态不能用同一个外包矩形代表。', '2a3594c50bbc55e27f1dd8323d58d816', 'f8bd41dfc7536acc595b9e37b68ec692'),
('INTEGRATED_CAFE_SET', 'INTEGRATED_CAFE_SET', '连体桌椅／折叠共享餐桌', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"先确认桌凳共用框架，按展开时的整组轮廓选形，收起动作另记。","maxSelections":1,"optionCodes":["OF-长凳围桌","OF-圆桌连凳","OF-并列连体","OF-矩形","OF-跑道形","OF-圆形","OF-八角形"]},"B":{"description":"看台面分块、拼缝、开口和附加面，区别材质纹路。","optionCodes":["OF-整块台面","OF-分片台面","OF-连体坐板"]},"C":{"description":"按桌边接合、分体扣件和实际连接的配件记录。","optionCodes":["OF-连体坐凳支架","OF-凳桌联动铰链","OF-墙面接边"]},"D":{"description":"看台下承重路径和地面接点，区分共架、独脚与独立支腿。","optionCodes":["OF-跨梁承重","OF-固定连凳底座","OF-折叠交叉架","OF-脚轮框架","OF-可锁脚轮"]},"F":{"description":"翻折、拼接、布线或供电各自查找机构或接口，不能由用途推断。","optionCodes":["OF-整组折叠","OF-座位翻转","OF-移动","OF-收纳锁定","OF-车架折收","OF-折叠","OF-锁止"]}}'::jsonb, '把桌和连接座位作为整组测量，核对使用、折起、移动和停放四种状态。', '连体桌椅／折叠共享餐桌', '{"A":{"description":"矩形、圆形、跑道、八角。 复核。加长条、圆形、跑道与多边形。单边、双边与混合凳椅按整体座位排布记录。","maxSelections":1,"optionCodes":["OF-长凳围桌","OF-圆桌连凳","OF-并列连体","OF-车架折叠"]},"B":{"description":"固定桌面、可翻折面、凳桌转换面。 复核。区分固定台面、左右对开折翼、可翻板、工作/收纳凳桌转换。","optionCodes":["OF-整块台面","OF-分片台面","OF-连体坐板"]},"C":{"description":"连体长凳、连体圆凳、外伸支架。 复核。加连体长凳、连体圆凳、可让位端模块、铰接与转换扣。","optionCodes":["OF-连体坐凳支架","OF-凳桌联动铰链","OF-墙面接边"]},"D":{"description":"固定架、可折叠框架、带外伸脚轮。 复核。落地凳柱、固定或折叠桌架、行走脚轮和无损脚套分开。","optionCodes":["OF-跨梁承重","OF-固定连凳底座","OF-折叠交叉架","OF-脚轮框架"]},"E":{"description":"饰面板、金属、塑料座面。 复核。桌面板、塑料/软包凳面、钢框和橡胶脚套分别记录。","optionCodes":[]},"F":{"description":"折叠、套叠、上锁、桌凳状态切换。 复核。加展开闭合防误动作锁、轮架运输、可套放、两种状态的有效席位。","optionCodes":["OF-整组折叠","OF-座位翻转","OF-移动","OF-收纳锁定"]}}'::jsonb, '桌与座椅整体占地，分别保存使用、折叠、停放状态和移动包络。 把使用状态桌体和所有凳椅当总成，记录折起/停放外廓和运送路径。容纳人数按组合计算。 ·', 'aeeae22992ea93df1450af3a58a5364b', '8316021f0926f29b1e4cf09a6bb0ca79'),
('INTEGRATED_CAFE_SET', 'PICNIC_TABLE_SET', '连体桌椅／折叠共享餐桌', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"先确认桌凳共用框架，按展开时的整组轮廓选形，收起动作另记。","maxSelections":1,"optionCodes":["DT-长凳围桌","DT-圆桌连凳","DT-并列连体","DT-矩形","DT-跑道形","DT-圆桌","DT-八角","DT-异形/其他","DT-方桌","DT-梯形组合","DT-椭圆桌","DT-长条形"]},"B":{"description":"看台面分块、拼缝、开口和附加面，区别材质纹路。","optionCodes":["DT-整块台面","DT-分片台面","DT-连体坐板","DT-其他","DT-厚台面","DT-围边台面","DT-平板薄面","DT-拼缝台面","DT-翻板台面"]},"C":{"description":"按桌边接合、分体扣件和实际连接的配件记录。","optionCodes":["DT-连体凳支架","DT-凳桌联动铰链","DT-倒角边","DT-圆角边","DT-异形/其他","DT-拼桌连接扣","DT-直边","DT-自然边","DT-裙边/立水"]},"D":{"description":"看台下承重路径和地面接点，区分共架、独脚与独立支腿。","optionCodes":["DT-跨梁承重","DT-固定连凳底座","DT-折叠交叉架","DT-脚轮框架","DT-U形/口字框架","DT-交叉底座","DT-四直腿","DT-工字/H形底座","DT-异形/其他","DT-折叠支架","DT-框架脚"]},"F":{"description":"翻折、拼接、布线或供电各自查找机构或接口，不能由用途推断。","optionCodes":["DT-整组折叠","DT-座位翻转","DT-移动","DT-收纳锁定","DT-车架折收","DT-其他","DT-可拼接","DT-固定式","DT-带滚轮","DT-座位连体","DT-折叠式"]}}'::jsonb, '记录桌凳总宽和座位入口，连接架外伸和端部通道单独检查，折叠款另记收起尺寸。', '连体桌椅／折叠共享餐桌', '{"A":{"description":"矩形、圆形、跑道、八角。 复核。加长条、圆形、跑道与多边形。单边、双边与混合凳椅按整体座位排布记录。","maxSelections":1,"optionCodes":["DT-长凳围桌","DT-圆桌连凳","DT-并列连体","DT-车架折叠"]},"B":{"description":"固定桌面、可翻折面、凳桌转换面。 复核。区分固定台面、左右对开折翼、可翻板、工作/收纳凳桌转换。","optionCodes":["DT-整块台面","DT-分片台面","DT-连体坐板"]},"C":{"description":"连体长凳、连体圆凳、外伸支架。 复核。加连体长凳、连体圆凳、可让位端模块、铰接与转换扣。","optionCodes":["DT-连体坐凳支架","DT-凳桌联动铰链","DT-墙面接边"]},"D":{"description":"固定架、可折叠框架、带外伸脚轮。 复核。落地凳柱、固定或折叠桌架、行走脚轮和无损脚套分开。","optionCodes":["DT-跨梁承重","DT-固定连凳底座","DT-折叠交叉架","DT-脚轮框架"]},"E":{"description":"饰面板、金属、塑料座面。 复核。桌面板、塑料/软包凳面、钢框和橡胶脚套分别记录。","optionCodes":[]},"F":{"description":"折叠、套叠、上锁、桌凳状态切换。 复核。加展开闭合防误动作锁、轮架运输、可套放、两种状态的有效席位。","optionCodes":["DT-整组折叠","DT-座位翻转","DT-移动","DT-收纳锁定"]}}'::jsonb, '桌与座椅整体占地，分别保存使用、折叠、停放状态和移动包络。 把使用状态桌体和所有凳椅当总成，记录折起/停放外廓和运送路径。容纳人数按组合计算。 ·', '15b437068232e207a4cd0802e77fb9c8', 'ab2ec327befbb4a40c5495e263f70aba'),
('TASK_CHAIR', 'TASK_CHAIR', '职员椅 / 人体工学椅', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"观察是否有连续侧壳包围髋部或鞍形中脊。独立扶手不构成包围座，分体背板另记。","maxSelections":1,"optionCodes":["OF-常规单座","OF-斗式包围座","OF-马鞍座","OF-高背包围座","OF-翼式包围座","OF-轻薄壳座","OF-圆片座","OF-椭圆座","OF-方座"]},"B":{"description":"看靠背是否独立、壳体开合与座面软包，分清无背和低背。","optionCodes":["OF-张拉网背","OF-一体壳背","OF-分体腰背","OF-软包靠背","OF-可调高背","OF-独立背板","OF-薄壳背","OF-硬壳靠背","OF-网布靠背","OF-软包坐面","OF-固定靠背","OF-厚垫座面"]},"C":{"description":"以扶手连接及可见的调节点、脚踏或侧挂件为依据。","optionCodes":["OF-无扶手","OF-固定扶手","OF-升降扶手","OF-翻转扶手","OF-可调扶手","OF-外露侧翼","OF-翻转写字板","OF-椅背侧翼","OF-环形扶手","OF-外露扶手","OF-脚踏环","OF-摆入式写字板"]},"D":{"description":"数支腿或星脚分支并看末端接触点，区分固定脚垫和滚轮。","optionCodes":["OF-五星滚轮","OF-五星固定脚垫","OF-弓形脚","OF-四直腿","OF-圆盘转座","OF-四星转座","OF-雪橇脚","OF-五星脚底盘","OF-四脚底座"]},"F":{"description":"区分独立调节与联动，头枕、腰靠等附件按实装记录。","optionCodes":["OF-头枕","OF-腰靠","OF-座深调节","OF-后仰锁定","OF-座高调节","OF-脚踏","OF-前倾","OF-联动倾仰","OF-旋转","OF-靠背后仰","OF-椅背升降","OF-头枕调节","OF-软包坐垫","OF-移动","OF-升降机构","OF-腰靠随动","OF-后仰悬停"]}}'::jsonb, '按扶手与底座的最大外廓排位，另查旋转、后仰、脚托伸出和桌下容纳。', '职员椅 / 人体工学椅', '{"A":{"description":"开放轮廓、包翼轮廓。 复核。坐姿主体区分开放、包翼、宽坐、带外伸部件轮廓。单独可拆写字板放 C。","maxSelections":1,"optionCodes":["OF-常规单座","OF-斗式包围座","OF-分体独立背","OF-马鞍座"]},"B":{"description":"中背、高背、分段背、双背、网背/壳背/软背。 复核。区分整背、分段背、弹性分区、独立腰靠、网背和分片式坐垫。","optionCodes":["OF-张拉网背","OF-一体壳背","OF-分体腰背","OF-软包靠背","OF-可调高背"]},"C":{"description":"无扶、固定扶手、可调扶手、翻转扶手、椅背侧翼。 复核。加柔性悬臂扶手、扶手前后/水平移动、翻转扶手、头枕支架、键鼠/写字台板。","optionCodes":["OF-无扶手","OF-固定扶手","OF-升降扶手","OF-翻转扶手","OF-可调扶手"]},"D":{"description":"五星滚轮、五星脚垫、其他独立底座按证据确认。 复核。五爪脚轮、固定脚垫、转轴及脚轮类型按型号。轮径及承重存规格。","optionCodes":["OF-五星滚轮","OF-五星固定脚垫","OF-弓形脚","OF-四直腿","OF-圆盘转座"]},"E":{"description":"网布、工程布、皮革、人造皮、塑壳、金属饰面。 复核。网布、面料、软包、塑壳、铝架按背、座、侧扶与底座记录。","optionCodes":[]},"F":{"description":"头枕、腰靠、坐深调节、后仰、升降、可伸脚托。 复核。加滑动座深、联动或独立后仰、后仰限位、前倾、扶手多轴、可拆配件。","optionCodes":["OF-头枕","OF-腰靠","OF-座深调节","OF-后仰锁定","OF-座高调节","OF-脚踏","OF-前倾"]}}'::jsonb, '外宽取扶手或底脚的最大占地。记录旋转、后仰或脚托展开包络。 取扶手和底座实际最大尺寸，再分别核对后仰、脚托和桌下通行。 ·', '0c63aeb251d5e99c639d2be28a53963b', 'a92130931889125d5d54797ab6bbf178'),
('EXECUTIVE_CHAIR', 'EXECUTIVE_CHAIR', '班椅 / 高管椅', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"先看肩部有无包翼，再看坐面外缘。靠垫厚度和头枕单独确认。","maxSelections":1,"optionCodes":["OF-高背包围座","OF-方形厚座","OF-翼式包围座","OF-流线一体座","OF-常规单座","OF-斗式包围座"]},"B":{"description":"看靠背是否独立、壳体开合与座面软包，分清无背和低背。","optionCodes":["OF-整体软包","OF-分块软包","OF-头颈分段背","OF-张拉网背","OF-薄壳背","OF-厚垫座面","OF-一体壳背","OF-硬壳靠背","OF-网布靠背","OF-软包坐面","OF-软包靠背","OF-固定靠背"]},"C":{"description":"以扶手连接及可见的调节点、脚踏或侧挂件为依据。","optionCodes":["OF-全包扶手","OF-外露扶手","OF-环形扶手","OF-可调扶手","OF-外露侧翼","OF-固定扶手","OF-升降扶手","OF-椅背侧翼","OF-脚踏环"]},"D":{"description":"数支腿或星脚分支并看末端接触点，区分固定脚垫和滚轮。","optionCodes":["OF-五星滚轮","OF-五星固定脚垫","OF-弓形脚","OF-圆盘转座","OF-五星脚底盘","OF-四脚底座","OF-四直腿"]},"F":{"description":"区分独立调节与联动，头枕、腰靠等附件按实装记录。","optionCodes":["OF-头枕","OF-腰靠","OF-脚踏","OF-联动倾仰","OF-后仰锁定","OF-旋转","OF-靠背后仰","OF-椅背升降","OF-头枕调节","OF-座深调节","OF-座高调节","OF-软包坐垫","OF-移动","OF-升降机构","OF-腰靠随动","OF-后仰悬停"]}}'::jsonb, '取扶手与底盘的最大宽度，分别验坐正、后仰和脚托伸出时与桌柜的距离。', '班椅 / 高管椅', '{"A":{"description":"开放、宽扶手、包翼包围。 复核。加开放座架、宽扶手外扩、前缘收窄、翼背围合。厚软包与分体靠枕由 B 描述。","maxSelections":1,"optionCodes":["OF-高背包围座","OF-方形厚座","OF-翼式包围座","OF-流线一体座"]},"B":{"description":"中高背、独立头枕背、一体厚软背、网背。 复核。分别记录独立头枕、厚背、分区实心背、高背网面、头腰一体背。","optionCodes":["OF-整体软包","OF-分块软包","OF-头颈分段背","OF-张拉网背","OF-薄壳背"]},"C":{"description":"无扶、环形扶手、全软扶手、可调扶手。 复核。区分木盖扶手、全软扶手、翻折扶手、可换扶手垫、脚托接口。","optionCodes":["OF-全包扶手","OF-外露扶手","OF-环形扶手","OF-可调扶手","OF-外露侧翼"]},"D":{"description":"五星滚轮、五星固定脚垫、四星旋转。 复核。加四星或五星转座、固定脚垫和轮脚、可回位底座。","optionCodes":["OF-五星滚轮","OF-五星固定脚垫","OF-弓形脚","OF-圆盘转座"]},"E":{"description":"皮革、人造皮、织物、网布、木饰面。 复核。面料、皮革/仿皮、金属、木饰和底座涂层按部件保存。","optionCodes":[]},"F":{"description":"后仰、腰靠、伸展脚托、可调头枕。 复核。加同步后仰、后仰锁、阻尼或张力、脚托展开、坐高、滑动座盘。","optionCodes":["OF-头枕","OF-腰靠","OF-脚踏","OF-联动倾仰","OF-后仰锁定","OF-旋转"]}}'::jsonb, '高背保留为竖向识别。平面排布使用最大外廓及后仰范围。 座椅在坐正、后仰、展开脚托时的桌下容纳与侧向通行分别核对。 ·', '8f81ec2ccbdb901128654bb8201c8122', '2d376e4968cca028829ec28e86914a58'),
('GUEST_CHAIR', 'GUEST_CHAIR', '访客椅', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"按单席外壳判断。多椅临时排联仍算单椅，共用承重横梁的多席总成另选横梁排椅。","maxSelections":1,"optionCodes":["OF-常规单座","OF-斗式包围座","OF-轻薄壳座","OF-圆片座","OF-椭圆座","OF-方座"]},"B":{"description":"看单席靠背壳体、座面和软包，翻折座面须有转轴或收起图。","optionCodes":["OF-一体壳背","OF-张拉网背","OF-软包靠背","OF-穿孔壳背","OF-翻折座面","OF-硬壳靠背","OF-网布靠背","OF-软包坐面","OF-固定靠背","OF-厚垫座面"]},"C":{"description":"写字板向上翻折与水平摆入分开判断。扶手和排联扣按实装选取。","optionCodes":["OF-无扶手","OF-固定扶手","OF-翻转写字板","OF-排联扣","OF-组合挂件","OF-椅背侧翼","OF-环形扶手","OF-外露扶手","OF-可调扶手","OF-翻转扶手","OF-摆入式写字板"]},"D":{"description":"按支腿或底盘的实际接地点数量选词，脚轮与固定脚垫分别确认。","optionCodes":["OF-四直腿","OF-雪橇脚","OF-弓形脚","OF-五星滚轮","OF-折叠交叉架","OF-四星转座","OF-五星脚底盘","OF-四脚底座","OF-五星固定脚垫","OF-三脚","OF-固定底脚"]},"F":{"description":"座下有篮筐或托盘选座下储物，位置不明时只记储物。叠放、套叠和折叠按实际收纳动作区分。","optionCodes":["OF-叠放","OF-套叠","OF-折叠","OF-移动","OF-旋转","OF-座面翻起","OF-软包坐垫","OF-储物","OF-无功能件","OF-座下储物","OF-杯架","OF-书报架"]}}'::jsonb, '按椅脚和扶手最宽处定位，带写字板款另查翻开扫过范围。', '会议椅 / 访客椅 / 培训椅', '{"A":{"description":"无扶开放、双扶、折叠式。 复核。加壳式开放、双扶外伸、翻座套叠体和折叠体，写字板配置按 C 与动作区。","maxSelections":1,"optionCodes":["OF-常规单座","OF-斗式包围座","OF-轻薄壳座","OF-长条排座"]},"B":{"description":"硬壳背、穿孔背、网背、薄软包背、前翻座。 复核。区分前翻座、弹性整背、镂空壳背、半软座、座背全软。","optionCodes":["OF-一体壳背","OF-张拉网背","OF-软包靠背","OF-穿孔壳背"]},"C":{"description":"无扶、双扶、写字板、排联扣、提手。 复核。加可旋/可折和左右换位写字板、排联件、叠放凸点、搬运把手。","optionCodes":["OF-无扶手","OF-固定扶手","OF-翻转写字板","OF-排联扣","OF-组合挂件"]},"D":{"description":"四脚、弓形悬臂、雪橇底、四星转座、脚轮架。 复核。四脚、悬臂、雪橇、回位转座、训练椅脚轮。脚架能否套叠按具体型号。","optionCodes":["OF-四直腿","OF-雪橇脚","OF-弓形脚","OF-五星滚轮","OF-折叠交叉架"]},"E":{"description":"塑料、木壳、网、织物、皮革、金属。 复核。塑壳、木壳、穿孔面、网、织物、金属，写字板另列材料。","optionCodes":[]},"F":{"description":"叠放、排联、翻板、折叠、回位。 复核。区分垂直叠放、水平套叠、折平、排联、翻座、写字板转动、运输车适配。","optionCodes":["OF-叠放","OF-套叠","OF-折叠","OF-移动","OF-旋转"]}}'::jsonb, '图例区分有无写字板。培训场景另存展开、套叠和堆叠状态。 · 验椅子使用、写字板打开、套叠和运输。在同一家族多种动作中按型号确认。 · ·', 'a4a78c6e955d3bfb298c167cf0ce109e', 'fd2d2689aec2ef30d5fc29cfbdc709cd'),
('GUEST_CHAIR', 'MEETING_CHAIR', '会议椅', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"按单席外壳判断。多椅临时排联仍算单椅，共用承重横梁的多席总成另选横梁排椅。","maxSelections":1,"optionCodes":["OF-常规单座","OF-斗式包围座","OF-轻薄壳座","OF-圆片座","OF-椭圆座","OF-方座"]},"B":{"description":"看单席靠背壳体、座面和软包，翻折座面须有转轴或收起图。","optionCodes":["OF-一体壳背","OF-张拉网背","OF-软包靠背","OF-穿孔壳背","OF-翻折座面","OF-硬壳靠背","OF-网布靠背","OF-软包坐面","OF-固定靠背","OF-厚垫座面"]},"C":{"description":"写字板向上翻折与水平摆入分开判断。扶手和排联扣按实装选取。","optionCodes":["OF-无扶手","OF-固定扶手","OF-翻转写字板","OF-排联扣","OF-组合挂件","OF-椅背侧翼","OF-环形扶手","OF-外露扶手","OF-可调扶手","OF-翻转扶手","OF-摆入式写字板"]},"D":{"description":"按支腿或底盘的实际接地点数量选词，脚轮与固定脚垫分别确认。","optionCodes":["OF-四直腿","OF-雪橇脚","OF-弓形脚","OF-五星滚轮","OF-折叠交叉架","OF-四星转座","OF-五星脚底盘","OF-四脚底座","OF-五星固定脚垫","OF-三脚","OF-固定底脚"]},"F":{"description":"座下有篮筐或托盘选座下储物，位置不明时只记储物。叠放、套叠和折叠按实际收纳动作区分。","optionCodes":["OF-叠放","OF-套叠","OF-折叠","OF-移动","OF-旋转","OF-座面翻起","OF-座高调节","OF-靠背后仰","OF-后仰锁定","OF-软包坐垫","OF-储物","OF-无功能件","OF-座下储物","OF-杯架","OF-书报架"]}}'::jsonb, '按桌边可用长度排椅，检查扶手是否可收进桌下及后退空间，套叠尺寸单记。', '会议椅 / 访客椅 / 培训椅', '{"A":{"description":"无扶开放、双扶、折叠式。 复核。加壳式开放、双扶外伸、翻座套叠体和折叠体，写字板配置按 C 与动作区。","maxSelections":1,"optionCodes":["OF-常规单座","OF-斗式包围座","OF-轻薄壳座","OF-长条排座"]},"B":{"description":"硬壳背、穿孔背、网背、薄软包背、前翻座。 复核。区分前翻座、弹性整背、镂空壳背、半软座、座背全软。","optionCodes":["OF-一体壳背","OF-张拉网背","OF-软包靠背","OF-穿孔壳背"]},"C":{"description":"无扶、双扶、写字板、排联扣、提手。 复核。加可旋/可折和左右换位写字板、排联件、叠放凸点、搬运把手。","optionCodes":["OF-无扶手","OF-固定扶手","OF-翻转写字板","OF-排联扣","OF-组合挂件"]},"D":{"description":"四脚、弓形悬臂、雪橇底、四星转座、脚轮架。 复核。四脚、悬臂、雪橇、回位转座、训练椅脚轮。脚架能否套叠按具体型号。","optionCodes":["OF-四直腿","OF-雪橇脚","OF-弓形脚","OF-五星滚轮","OF-折叠交叉架"]},"E":{"description":"塑料、木壳、网、织物、皮革、金属。 复核。塑壳、木壳、穿孔面、网、织物、金属，写字板另列材料。","optionCodes":[]},"F":{"description":"叠放、排联、翻板、折叠、回位。 复核。区分垂直叠放、水平套叠、折平、排联、翻座、写字板转动、运输车适配。","optionCodes":["OF-叠放","OF-套叠","OF-折叠","OF-移动","OF-旋转"]}}'::jsonb, '图例区分有无写字板。培训场景另存展开、套叠和堆叠状态。 · 验椅子使用、写字板打开、套叠和运输。在同一家族多种动作中按型号确认。 · ·', '040f13c21d379c737c282916b3adc410', '92bfc4e3b0b4b36f2d08c4ed9f451bf2'),
('OFFICE_LOUNGE_SEATING', 'LOUNGE_CHAIR', '休闲单椅', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"先看坐面轮廓，再看座背如何围住人体。只有独立扶手不构成斗形，长躺面须有连续的腿部承托。","maxSelections":1,"optionCodes":["FS-圆片座","FS-椭圆座","FS-方片座","FS-斗式包围座","FS-马鞍座","FS-低矮躺座","FS-长躺面","FS-贴地折背形","FS-方盒形","FS-弧形/环抱形","FS-蛋形/球形","FS-贝壳/花瓣形","FS-低矮阔坐形","FS-外露骨架形","FS-分节柱形","FS-异形/其他","FS-沙漏形/收腰"]},"B":{"description":"看靠背是否独立、壳体开合与座面软包，分清无背和低背。","optionCodes":["FS-一体注塑壳背","FS-张拉网面","FS-圆弧半围背","FS-低围背","FS-可调高背","FS-分档躺背","FS-全软包","FS-开放条板","FS-薄壳背","FS-高围靠背","FS-低靠背","FS-中高靠背","FS-高靠背","FS-无靠背","FS-连体座背","FS-Y形/叉骨靠背","FS-分段靠包","FS-可调节/翻折靠背","FS-条形/梳背靠背","FS-板面壳体靠背","FS-编织镂空靠背","FS-翼形包裹靠背","FS-写字托面"]},"C":{"description":"以扶手连接及可见的调节点、脚踏或侧挂件为依据。","optionCodes":["FS-无扶手","FS-扶手","FS-翻转扶手","FS-双侧突出翼","FS-侧置小几","FS-一体成型扶手","FS-环形/圈形扶手","FS-木面扶手","FS-固定扶手","FS-升降扶手","FS-多向可调扶手","FS-低扶手","FS-卷边外翻扶手","FS-宽厚扶手","FS-并排连接件","FS-异形/其他","FS-斜面/梯形扶手","FS-标准方扶手","FS-细杆金属扶手","FS-连排扣","FS-外伸写字板"]},"D":{"description":"数支腿或星脚分支并看末端接触点，区分固定脚垫和滚轮。","optionCodes":["FS-四直腿","FS-实木腿","FS-中央柱底座","FS-雪橇底座","FS-圆盘底座","FS-实心圆盘转座","FS-四星脚垫","FS-摇椅底座","FS-金属框架底座","FS-落地底座","FS-悬臂底座","FS-五星滚轮","FS-异形/其他","FS-悬浮底座","FS-折叠交叉架","FS-敦实柱腿","FS-滚轮脚","FS-细金属腿"]},"F":{"description":"区分独立调节与联动，头枕、腰靠等附件按实装记录。","optionCodes":["FS-移动","FS-旋转","FS-升降","FS-前倾","FS-折叠","FS-分档后仰","FS-可拆洗套","FS-坐垫可拆","FS-饱满蓬松软包","FS-绗缝","FS-局部软包","FS-无软包","FS-头枕","FS-腰靠","FS-脚托","FS-座深调节","FS-联动倾仰","FS-靠背后仰","FS-椅背升降","FS-头枕调节","FS-储物","FS-光面软包","FS-分块面包块","FS-叠放","FS-套叠","FS-异形/其他","FS-抽箱储物","FS-拉扣","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-腰靠随动","FS-后仰悬停"]}}'::jsonb, '记录坐向、扶手最大外宽和底脚外伸，倾躺款另记后仰与腿托展开范围。', '休闲单椅 / 吧椅 / 长凳', '{"A":{"description":"单椅、桶形、无扶长凳、靠背长凳、圆座/方座吧椅。 复核。加桶形、翼形、无扶/带背条凳、高脚矮背座和弧形长凳。高低在尺寸字段。","maxSelections":1,"optionCodes":["FS-斗式包围座","FS-长条座","FS-马鞍座","FS-低矮躺座","FS-高座单体"]},"B":{"description":"开放背、弧背、翼背、硬座、软包座。 复核。区分开放靠背、连续长凳坐垫、分席坐垫、翼背与鞍形座。","optionCodes":["FS-全软包","FS-写字托面","FS-开放条板","FS-薄壳背","FS-高围靠背"]},"C":{"description":"无扶、单扶、双扶、附侧桌、脚踏环。 复核。加可选边几、圆圈脚踏、侧挂支撑、靠背左右扶手和并排组件。","optionCodes":["FS-连排扣","FS-侧置小几","FS-扶手","FS-脚踏环"]},"D":{"description":"四脚、中央柱、雪橇、旋转底、板式。 复核。加盘底、固定四脚、雪橇、旋转、带箍脚架或板式底。","optionCodes":["FS-中央柱底座","FS-四直腿","FS-雪橇脚","FS-长梁承重","FS-圆盘底座"]},"E":{"description":"织物、皮革、木、塑壳、金属。 复核。分别记录框架木、金属、塑壳和软包面，脚踏表面按型号。","optionCodes":[]},"F":{"description":"旋转、可堆叠、可调座高、连排。 复核。加旋转回位、滑动、叠放、座高档、脚踏可调和模块组合。","optionCodes":["FS-移动","FS-叠放","FS-旋转","FS-升降","FS-储物"]}}'::jsonb, '座高与桌高匹配。长凳记录席位，旋转椅记录扫掠。 · 座高和台面下高度匹配。长凳坐席和稳定姿态、旋转椅的扫掠另记。 ·', '3a8a1dfcb4fab39705a8b7f98ead145b', '58b3f31e94f9ccdb3e3b82c05130b85d'),
('OFFICE_LOUNGE_SEATING', 'BENCH', '长凳与床尾凳', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"沿坐板横向看延伸路径，弯折和共用座梁分别判断。多人共座需核实长度，独立椅排不算长凳。","maxSelections":1,"optionCodes":["FS-长条座","FS-弧形长座","FS-一字型","FS-模块化组合","FS-L型/转角组合","FS-分节柱形","FS-外露骨架形","FS-异形/其他","FS-弧形/环抱形","FS-方盒形"]},"B":{"description":"看靠背是否独立、壳体开合与座面软包，分清无背和低背。","optionCodes":["FS-无靠背","FS-低靠背","FS-中高靠背","FS-开放条板","FS-全软包","FS-薄壳背","FS-低围背","FS-分段靠包","FS-圆弧半围背","FS-异形/其他","FS-条形/梳背靠背","FS-板面壳体靠背","FS-编织镂空靠背","FS-连体座背","FS-高靠背"]},"C":{"description":"以扶手连接及可见的调节点、脚踏或侧挂件为依据。","optionCodes":["FS-无扶手","FS-扶手","FS-连排扣","FS-并排连接件","FS-侧置小几","FS-一体成型扶手","FS-低扶手","FS-升降扶手","FS-卷边外翻扶手","FS-双侧突出翼","FS-固定扶手","FS-多向可调扶手","FS-宽厚扶手","FS-异形/其他","FS-斜面/梯形扶手","FS-木面扶手","FS-标准方扶手","FS-环形/圈形扶手","FS-细杆金属扶手","FS-翻转扶手"]},"D":{"description":"数支腿或星脚分支并看末端接触点，区分固定脚垫和滚轮。","optionCodes":["FS-四直腿","FS-长梁承重","FS-金属框架底座","FS-实木腿","FS-落地底座","FS-雪橇底座","FS-中央柱底座","FS-圆盘底座","FS-异形/其他","FS-悬浮底座","FS-悬臂底座","FS-折叠交叉架","FS-敦实柱腿","FS-滚轮脚","FS-细金属腿","FS-贴地滑轨"]},"F":{"description":"区分独立调节与联动，头枕、腰靠等附件按实装记录。","optionCodes":["FS-移动","FS-叠放","FS-折叠","FS-储物","FS-抽箱储物","FS-可拆洗套","FS-坐垫可拆","FS-无软包","FS-光面软包","FS-分块面包块","FS-局部软包","FS-拉扣","FS-绗缝","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-饱满蓬松软包","FS-套叠"]}}'::jsonb, '用整段长度和有效坐宽核对席位，另记两端突出、靠背厚度及进出方向。', '休闲单椅 / 吧椅 / 长凳', '{"A":{"description":"单椅、桶形、无扶长凳、靠背长凳、圆座/方座吧椅。 复核。加桶形、翼形、无扶/带背条凳、高脚矮背座和弧形长凳。高低在尺寸字段。","maxSelections":1,"optionCodes":["FS-斗式包围座","FS-长条座","FS-马鞍座","FS-低矮躺座","FS-高座单体"]},"B":{"description":"开放背、弧背、翼背、硬座、软包座。 复核。区分开放靠背、连续长凳坐垫、分席坐垫、翼背与鞍形座。","optionCodes":["FS-全软包","FS-写字托面","FS-开放条板","FS-薄壳背","FS-高围靠背"]},"C":{"description":"无扶、单扶、双扶、附侧桌、脚踏环。 复核。加可选边几、圆圈脚踏、侧挂支撑、靠背左右扶手和并排组件。","optionCodes":["FS-连排扣","FS-侧置小几","FS-扶手","FS-脚踏环"]},"D":{"description":"四脚、中央柱、雪橇、旋转底、板式。 复核。加盘底、固定四脚、雪橇、旋转、带箍脚架或板式底。","optionCodes":["FS-中央柱底座","FS-四直腿","FS-雪橇脚","FS-长梁承重","FS-圆盘底座"]},"E":{"description":"织物、皮革、木、塑壳、金属。 复核。分别记录框架木、金属、塑壳和软包面，脚踏表面按型号。","optionCodes":[]},"F":{"description":"旋转、可堆叠、可调座高、连排。 复核。加旋转回位、滑动、叠放、座高档、脚踏可调和模块组合。","optionCodes":["FS-移动","FS-叠放","FS-旋转","FS-升降","FS-储物"]}}'::jsonb, '座高与桌高匹配。长凳记录席位，旋转椅记录扫掠。 · 座高和台面下高度匹配。长凳坐席和稳定姿态、旋转椅的扫掠另记。 ·', '8127205a10fcfe968b8d7ae0b5f07a11', 'a806a8fee0a359521fd4f130259a4050'),
('OFFICE_LOUNGE_SEATING', 'BAR_CHAIR', '吧椅', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"优先看高椅的座面和围背外廓。脚圈、座高和腿型不能代替坐面形状。","maxSelections":1,"optionCodes":["BS-圆形座","BS-方形座","BS-梯形座","BS-椭圆座","BS-马鞍座","BS-曲壳座","BS-斗式包围座","BS-窄背壳座","BS-马蹄形座","BS-其他","BS-镂空铁座"]},"B":{"description":"看靠背是否独立、壳体开合与座面软包，分清无背和低背。","optionCodes":["BS-低靠背","BS-高靠背","BS-腰托低背","BS-环抱式靠背","BS-张拉网背","BS-全软包","BS-开放条板","BS-薄壳背","BS-高围靠背","BS-软包坐面","BS-可翻背","BS-可拆背","BS-其他","BS-写字托面","BS-可倾座面","BS-竖条靠背","BS-编织靠背","BS-镂空网格靠背"]},"C":{"description":"以扶手连接及可见的调节点、脚踏或侧挂件为依据。","optionCodes":["BS-脚踏环","BS-前横杆踏脚","BS-围框踏脚","BS-无扶手","BS-双扶手","BS-一体环绕扶手","BS-小扶手","BS-环形扶手","BS-扶手前伸","BS-侧把手","BS-侧置小几","BS-其他","BS-扶手","BS-折叠锁扣","BS-连排扣"]},"D":{"description":"数支腿或星脚分支并看末端接触点，区分固定脚垫和滚轮。","optionCodes":["BS-四直腿","BS-单柱圆盘底座","BS-圆盘底座","BS-带脚圈五星底","BS-五星滚轮","BS-圆盘转座","BS-气压升降底座","BS-雪橇脚底座","BS-固定地装底盘","BS-三脚底座","BS-中央柱底座","BS-五星固定脚垫","BS-五星脚底座","BS-其他","BS-四脚底座","BS-折叠交叉架","BS-摇摆底盘","BS-螺旋升降底座","BS-锁止四脚"]},"F":{"description":"区分独立调节与联动，头枕、腰靠等附件按实装记录。","optionCodes":["BS-升降","BS-旋转","BS-自动回位","BS-脚踏高度可调","BS-脚圈同步升降，按型号资料确认","BS-叠放","BS-折叠","BS-坐垫可拆洗","BS-无软包","BS-薄垫","BS-厚软包","BS-储物","BS-其他","BS-分档回位","BS-拉扣","BS-移动","BS-绗缝"]}}'::jsonb, '按坐面高度与吧台下净高验位，记录靠背、脚圈和转动时的最大外伸。', '休闲单椅 / 吧椅 / 长凳', '{"A":{"description":"单椅、桶形、无扶长凳、靠背长凳、圆座/方座吧椅。 复核。加桶形、翼形、无扶/带背条凳、高脚矮背座和弧形长凳。高低在尺寸字段。","maxSelections":1,"optionCodes":["BS-斗式包围座","BS-长条座","BS-马鞍座","BS-低矮躺座","BS-高座单体"]},"B":{"description":"开放背、弧背、翼背、硬座、软包座。 复核。区分开放靠背、连续长凳坐垫、分席坐垫、翼背与鞍形座。","optionCodes":["BS-全软包","BS-写字托面","BS-开放条板","BS-薄壳背","BS-高围靠背"]},"C":{"description":"无扶、单扶、双扶、附侧桌、脚踏环。 复核。加可选边几、圆圈脚踏、侧挂支撑、靠背左右扶手和并排组件。","optionCodes":["BS-连排扣","BS-侧置小几","BS-扶手","BS-脚踏环"]},"D":{"description":"四脚、中央柱、雪橇、旋转底、板式。 复核。加盘底、固定四脚、雪橇、旋转、带箍脚架或板式底。","optionCodes":["BS-中央柱底座","BS-四直腿","BS-雪橇脚","BS-长梁承重","BS-圆盘底座"]},"E":{"description":"织物、皮革、木、塑壳、金属。 复核。分别记录框架木、金属、塑壳和软包面，脚踏表面按型号。","optionCodes":[]},"F":{"description":"旋转、可堆叠、可调座高、连排。 复核。加旋转回位、滑动、叠放、座高档、脚踏可调和模块组合。","optionCodes":["BS-移动","BS-叠放","BS-旋转","BS-升降","BS-储物"]}}'::jsonb, '座高与桌高匹配。长凳记录席位，旋转椅记录扫掠。 · 座高和台面下高度匹配。长凳坐席和稳定姿态、旋转椅的扫掠另记。 ·', '888a0637b375ef8acfb7af53c9f07a57', '008cc8578b04a972c00eb4133f9ee0ce'),
('OFFICE_LOUNGE_SEATING', 'BAR_STOOL', '吧凳', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"俯视坐面边缘并核对跨坐或站靠姿势。圆形底盘不能作为圆座依据。","maxSelections":1,"optionCodes":["BS-圆形座","BS-方形座","BS-梯形座","BS-椭圆座","BS-马鞍座","BS-曲壳座","BS-镂空铁座","BS-马蹄形座","BS-前倾站靠","BS-窄背壳座"]},"B":{"description":"看靠背是否独立、壳体开合与座面软包，分清无背和低背。","optionCodes":["BS-无靠背","BS-低靠背","BS-腰托低背","BS-薄壳背","BS-软包坐面","BS-可倾座面","BS-镂空网格靠背","BS-全软包","BS-编织靠背","BS-开放条板","BS-竖条靠背","BS-可拆背"]},"C":{"description":"以扶手连接及可见的调节点、脚踏或侧挂件为依据。","optionCodes":["BS-脚踏环","BS-前横杆踏脚","BS-围框踏脚","BS-无扶手","BS-侧把手","BS-折叠锁扣"]},"D":{"description":"数支腿或星脚分支并看末端接触点，区分固定脚垫和滚轮。","optionCodes":["BS-四直腿","BS-折叠交叉架","BS-圆盘底座","BS-三脚底座","BS-中央柱底座","BS-带脚圈五星底","BS-五星滚轮","BS-五星固定脚垫","BS-圆盘转座","BS-气压升降底座","BS-螺旋升降底座","BS-雪橇脚底座","BS-摇摆底盘","BS-四脚底座","BS-五星脚底座","BS-固定地装底盘","BS-单柱圆盘底座","BS-锁止四脚"]},"F":{"description":"区分独立调节与联动，头枕、腰靠等附件按实装记录。","optionCodes":["BS-升降","BS-旋转","BS-自动回位","BS-脚踏高度可调","BS-脚圈同步升降，按型号资料确认","BS-坐站过渡","BS-叠放","BS-折叠","BS-坐垫可拆洗","BS-无软包","BS-薄垫","BS-厚软包","BS-拉扣","BS-绗缝","BS-移动","BS-分档回位","BS-储物"]}}'::jsonb, '按底座与脚踏外沿验位，检查座高、脚圈和旋转范围与台下空间是否相容。', '休闲单椅 / 吧椅 / 长凳', '{"A":{"description":"单椅、桶形、无扶长凳、靠背长凳、圆座/方座吧椅。 复核。加桶形、翼形、无扶/带背条凳、高脚矮背座和弧形长凳。高低在尺寸字段。","maxSelections":1,"optionCodes":["BS-斗式包围座","BS-长条座","BS-马鞍座","BS-低矮躺座","BS-高座单体"]},"B":{"description":"开放背、弧背、翼背、硬座、软包座。 复核。区分开放靠背、连续长凳坐垫、分席坐垫、翼背与鞍形座。","optionCodes":["BS-全软包","BS-写字托面","BS-开放条板","BS-薄壳背","BS-高围靠背"]},"C":{"description":"无扶、单扶、双扶、附侧桌、脚踏环。 复核。加可选边几、圆圈脚踏、侧挂支撑、靠背左右扶手和并排组件。","optionCodes":["BS-连排扣","BS-侧置小几","BS-扶手","BS-脚踏环"]},"D":{"description":"四脚、中央柱、雪橇、旋转底、板式。 复核。加盘底、固定四脚、雪橇、旋转、带箍脚架或板式底。","optionCodes":["BS-中央柱底座","BS-四直腿","BS-雪橇脚","BS-长梁承重","BS-圆盘底座"]},"E":{"description":"织物、皮革、木、塑壳、金属。 复核。分别记录框架木、金属、塑壳和软包面，脚踏表面按型号。","optionCodes":[]},"F":{"description":"旋转、可堆叠、可调座高、连排。 复核。加旋转回位、滑动、叠放、座高档、脚踏可调和模块组合。","optionCodes":["BS-移动","BS-叠放","BS-旋转","BS-升降","BS-储物"]}}'::jsonb, '座高与桌高匹配。长凳记录席位，旋转椅记录扫掠。 · 座高和台面下高度匹配。长凳坐席和稳定姿态、旋转椅的扫掠另记。 ·', 'ed3fb45f8a10dda2a78e303079184ff2', '262bca2cc67152f9f83d3f16517ea1e3'),
('OFFICE_SOFA', 'SINGLE_SOFA', '单人沙发', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"一席看独立单元外形，不按整组沙发排布选形。","maxSelections":1,"optionCodes":["SF-独立单座","SF-方盒形","SF-低矮阔坐形","SF-蛋形/球形","SF-贝壳/花瓣形","SF-分节柱形","SF-外露骨架形","SF-异形/其他","SF-沙漏形/收腰","SF-弧形","SF-环抱形"]},"B":{"description":"先看靠背高度，再看连续、分段、围合和可动部位。高度与分段可同时记录。","optionCodes":["SF-无靠背","SF-低靠背","SF-高靠背","SF-高屏围背","SF-翼形包裹靠背","SF-头靠翻起","SF-靠包可移动","SF-Y形/叉骨靠背","SF-中高靠背","SF-分段靠包","SF-可调节/翻折靠背","SF-异形/其他","SF-条形/梳背靠背","SF-板面壳体靠背","SF-编织镂空靠背","SF-连续靠背","SF-靠背两档高度"]},"C":{"description":"先看整件有无扶手及扶手形状，再看端几和拼接件。无扶连接端不等于整件无扶手。","optionCodes":["SF-无扶手","SF-标准方扶手","SF-宽厚扶手","SF-低扶手","SF-环形/圈形扶手","SF-侧置小几","SF-侧边供电","SF-一体成型扶手","SF-卷边外翻扶手","SF-异形/其他","SF-斜面/梯形扶手","SF-木面扶手","SF-端几","SF-端挡","SF-细杆金属扶手"]},"D":{"description":"区分独立腿、内收脚、框架与落地箱体。腿材质以实物或规格确认。","optionCodes":["SF-内收底脚","SF-落地箱体","SF-模块独立底脚","SF-转向底盘","SF-细金属腿","SF-实木腿","SF-中央柱底座","SF-异形/其他","SF-悬浮底座","SF-悬臂底座","SF-抬升底盘","SF-摇椅底座","SF-敦实柱腿","SF-滚轮脚","SF-落地底座","SF-金属框架底座","SF-隐藏滑轨","SF-雪橇底座"]},"F":{"description":"核对软包表面、绗缝和拉扣，按实装追加调节、储物、供电等功能。拼缝不代表可重组。","optionCodes":["SF-储物","SF-供电","SF-可拆洗套","SF-伸展脚托","SF-头靠调节","SF-手动调节","SF-电动调节","SF-绗缝","SF-储物箱","SF-光面软包","SF-分块面包块","SF-局部软包","SF-异形/其他","SF-拉扣","SF-无软包","SF-置物","SF-薄垫紧凑软包","SF-褶皱/抽褶","SF-饱满蓬松软包"]}}'::jsonb, '以坐向定位单席，计入扶手、外露框架及腿托展开时的最远位置。', '办公沙发 / 卡座', '{"A":{"description":"直排、L 形、U 形、弧形、面对面卡座。 复核。加无臂中位、直段、楔形过渡、弧中段、左/右端头、双面岛和面对面总成。","maxSelections":1,"optionCodes":["SF-直排","SF-L形","SF-U形","SF-弧形","SF-双面岛","SF-对坐围合"]},"B":{"description":"低背、中背、高背、高背围合面。 复核。分共享长靠、多背高、可移动独立高屏、直立座面与无背模块。","optionCodes":["SF-连续靠背","SF-分段靠包","SF-高屏围背","SF-双向靠背"]},"C":{"description":"无扶、单扶、双扶、连接端、围屏、嵌桌。 复核。加左单扶、右单扶、无扶连接端、直/角键、共享扶手、嵌桌、兼容隔屏。","optionCodes":["SF-侧置小几","SF-端挡","SF-组合卡扣","SF-中央连接件","SF-侧边供电"]},"D":{"description":"外露支脚、底框、踢脚式、落地箱座。 复核。加独立脚、共享底梁、落地踢脚和成组框架；各模块支撑本体分别确认。","optionCodes":["SF-内收底脚","SF-落地箱体","SF-模块独立底脚","SF-共享框架底座"]},"E":{"description":"工程布、皮革、人造皮、毛毡、外露木或金属。 复核。软包、背部屏布、台面饰面和外露材质按照坐、背、外包、附件区分。","optionCodes":[]},"F":{"description":"模块连接、插座、侧几、隐藏收纳。 复核。加模块重组、屏风拆换、内置电源、可换端几、储物和接线服务。","optionCodes":["SF-储物","SF-置物","SF-供电","SF-拆洗","SF-模块重组"]}}'::jsonb, '席位、左/右件、转角件各有规格。面对面卡座存桌椅是否连体。 记录单模块和组合后占地、靠背端和坐向，端位、楔形角件和连接件不能只用席位代替。 ·', '44d2844e33eaf3090158cebaea4e2249', '65ed23934703095dbd308104550ba7eb'),
('OFFICE_SOFA', 'STRAIGHT_SOFA', '直排沙发', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"坐席同向沿直线排布，无侧向转角或延伸躺位。","maxSelections":1,"optionCodes":["SF-一字型","SF-方盒形","SF-低矮阔坐形","SF-分节柱形","SF-外露骨架形","SF-异形/其他","SF-模块化组合"]},"B":{"description":"先看靠背高度，再看连续、分段、围合和可动部位。高度与分段可同时记录。","optionCodes":["SF-连续靠背","SF-分段靠包","SF-高屏围背","SF-Y形/叉骨靠背","SF-一体长靠","SF-中高靠背","SF-低靠背","SF-可调节/翻折靠背","SF-头靠翻起","SF-异形/其他","SF-条形/梳背靠背","SF-板面壳体靠背","SF-编织镂空靠背","SF-翼形包裹靠背","SF-靠包可移动","SF-靠背两档高度","SF-高靠背","SF-无靠背"]},"C":{"description":"先看整件有无扶手及扶手形状，再看端几和拼接件。无扶连接端不等于整件无扶手。","optionCodes":["SF-侧置小几","SF-端挡","SF-组合卡扣","SF-中央连接件","SF-侧边供电","SF-无扶连接端","SF-端几","SF-一体成型扶手","SF-低扶手","SF-卷边外翻扶手","SF-宽厚扶手","SF-异形/其他","SF-斜面/梯形扶手","SF-无扶手","SF-木面扶手","SF-标准方扶手","SF-环形/圈形扶手","SF-细杆金属扶手","SF-无扶中间件"]},"D":{"description":"区分独立腿、内收脚、框架与落地箱体。腿材质以实物或规格确认。","optionCodes":["SF-内收底脚","SF-落地箱体","SF-模块独立底脚","SF-共享框架底座","SF-实木腿","SF-异形/其他","SF-悬浮底座","SF-抬升底盘","SF-敦实柱腿","SF-滚轮脚","SF-细金属腿","SF-落地底座","SF-金属框架底座","SF-隐藏滑轨","SF-雪橇底座"]},"F":{"description":"核对软包表面、绗缝和拉扣，按实装追加调节、储物、供电等功能。拼缝不代表可重组。","optionCodes":["SF-储物","SF-置物","SF-供电","SF-可拆洗套","SF-模块重组","SF-伸展脚托","SF-头靠调节","SF-储物箱","SF-光面软包","SF-分块面包块","SF-局部软包","SF-异形/其他","SF-手动调节","SF-拉扣","SF-无软包","SF-电动调节","SF-绗缝","SF-薄垫紧凑软包","SF-褶皱/抽褶","SF-饱满蓬松软包"]}}'::jsonb, '记录整排长度、两端扶手和最大坐深，席位数按有效坐宽另核。', '办公沙发 / 卡座', '{"A":{"description":"直排、L 形、U 形、弧形、面对面卡座。 复核。加无臂中位、直段、楔形过渡、弧中段、左/右端头、双面岛和面对面总成。","maxSelections":1,"optionCodes":["SF-直排","SF-L形","SF-U形","SF-弧形","SF-双面岛","SF-对坐围合"]},"B":{"description":"低背、中背、高背、高背围合面。 复核。分共享长靠、多背高、可移动独立高屏、直立座面与无背模块。","optionCodes":["SF-连续靠背","SF-分段靠包","SF-高屏围背","SF-双向靠背"]},"C":{"description":"无扶、单扶、双扶、连接端、围屏、嵌桌。 复核。加左单扶、右单扶、无扶连接端、直/角键、共享扶手、嵌桌、兼容隔屏。","optionCodes":["SF-侧置小几","SF-端挡","SF-组合卡扣","SF-中央连接件","SF-侧边供电"]},"D":{"description":"外露支脚、底框、踢脚式、落地箱座。 复核。加独立脚、共享底梁、落地踢脚和成组框架；各模块支撑本体分别确认。","optionCodes":["SF-内收底脚","SF-落地箱体","SF-模块独立底脚","SF-共享框架底座"]},"E":{"description":"工程布、皮革、人造皮、毛毡、外露木或金属。 复核。软包、背部屏布、台面饰面和外露材质按照坐、背、外包、附件区分。","optionCodes":[]},"F":{"description":"模块连接、插座、侧几、隐藏收纳。 复核。加模块重组、屏风拆换、内置电源、可换端几、储物和接线服务。","optionCodes":["SF-储物","SF-置物","SF-供电","SF-拆洗","SF-模块重组"]}}'::jsonb, '席位、左/右件、转角件各有规格。面对面卡座存桌椅是否连体。 记录单模块和组合后占地、靠背端和坐向，端位、楔形角件和连接件不能只用席位代替。 ·', 'b97eba9cc571d2373e5b30097556c5b2', 'd555bc2cef3f8fc5fae041c7dc25c0b0'),
('OFFICE_SOFA', 'SECTIONAL_SOFA', '转角沙发', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"确认拐角后有连续转向的坐席，再按整体转角选形。只有端头向前延长、坐向不变时，优先核对贵妃组合。","maxSelections":1,"optionCodes":["SF-L形","SF-U形","SF-开放转角","SF-圆弧扇段","SF-模块化组合"]},"B":{"description":"先看靠背高度，再看连续、分段、围合和可动部位。高度与分段可同时记录。","optionCodes":["SF-连续靠背","SF-分段靠包","SF-高屏围背","SF-Y形/叉骨靠背","SF-一体长靠","SF-中高靠背","SF-低靠背","SF-可调节/翻折靠背","SF-头靠翻起","SF-异形/其他","SF-无背模块","SF-无靠背","SF-条形/梳背靠背","SF-板面壳体靠背","SF-编织镂空靠背","SF-翼形包裹靠背","SF-靠包可移动","SF-靠背两档高度","SF-高靠背"]},"C":{"description":"先看整件有无扶手及扶手形状，再看端几和拼接件。无扶连接端不等于整件无扶手。","optionCodes":["SF-侧置小几","SF-端挡","SF-组合卡扣","SF-中央连接件","SF-侧边供电","SF-无扶连接端","SF-端几","SF-一体成型扶手","SF-低扶手","SF-内弧接边","SF-卷边外翻扶手","SF-回转端件","SF-外弧接边","SF-宽厚扶手","SF-开放式贵妃端","SF-异形/其他","SF-斜接楔形角件","SF-斜面/梯形扶手","SF-无扶中间件","SF-无扶手","SF-木面扶手","SF-标准方扶手","SF-环形/圈形扶手","SF-细杆金属扶手"]},"D":{"description":"区分独立腿、内收脚、框架与落地箱体。腿材质以实物或规格确认。","optionCodes":["SF-内收底脚","SF-落地箱体","SF-模块独立底脚","SF-共享框架底座","SF-实木腿","SF-异形/其他","SF-悬浮底座","SF-抬升底盘","SF-敦实柱腿","SF-滚轮脚","SF-细金属腿","SF-落地底座","SF-金属框架底座","SF-隐藏滑轨","SF-雪橇底座"]},"F":{"description":"核对软包表面、绗缝和拉扣，按实装追加调节、储物、供电等功能。拼缝不代表可重组。","optionCodes":["SF-储物","SF-置物","SF-供电","SF-可拆洗套","SF-模块重组","SF-伸展脚托","SF-头靠调节","SF-储物箱","SF-光面软包","SF-分块面包块","SF-局部软包","SF-异形/其他","SF-手动调节","SF-抽拉卧面","SF-拉扣","SF-整座翻床","SF-无软包","SF-电动调节","SF-绗缝","SF-薄垫紧凑软包","SF-褶皱/抽褶","SF-饱满蓬松软包"]}}'::jsonb, '以实际坐向确定转角和贵妃端左右，记录长短边长度、端件深度和通道位置。', '办公沙发 / 卡座', '{"A":{"description":"直排、L 形、U 形、弧形、面对面卡座。 复核。加无臂中位、直段、楔形过渡、弧中段、左/右端头、双面岛和面对面总成。","maxSelections":1,"optionCodes":["SF-直排","SF-L形","SF-U形","SF-弧形","SF-双面岛","SF-对坐围合"]},"B":{"description":"低背、中背、高背、高背围合面。 复核。分共享长靠、多背高、可移动独立高屏、直立座面与无背模块。","optionCodes":["SF-连续靠背","SF-分段靠包","SF-高屏围背","SF-双向靠背"]},"C":{"description":"无扶、单扶、双扶、连接端、围屏、嵌桌。 复核。加左单扶、右单扶、无扶连接端、直/角键、共享扶手、嵌桌、兼容隔屏。","optionCodes":["SF-侧置小几","SF-端挡","SF-组合卡扣","SF-中央连接件","SF-侧边供电"]},"D":{"description":"外露支脚、底框、踢脚式、落地箱座。 复核。加独立脚、共享底梁、落地踢脚和成组框架；各模块支撑本体分别确认。","optionCodes":["SF-内收底脚","SF-落地箱体","SF-模块独立底脚","SF-共享框架底座"]},"E":{"description":"工程布、皮革、人造皮、毛毡、外露木或金属。 复核。软包、背部屏布、台面饰面和外露材质按照坐、背、外包、附件区分。","optionCodes":[]},"F":{"description":"模块连接、插座、侧几、隐藏收纳。 复核。加模块重组、屏风拆换、内置电源、可换端几、储物和接线服务。","optionCodes":["SF-储物","SF-置物","SF-供电","SF-拆洗","SF-模块重组"]}}'::jsonb, '席位、左/右件、转角件各有规格。面对面卡座存桌椅是否连体。 记录单模块和组合后占地、靠背端和坐向，端位、楔形角件和连接件不能只用席位代替。 ·', '661e55c77587882ac617e5360f6fe51b', 'c27ea7dab4da074c6c06147826818b27'),
('OFFICE_SOFA', 'MODULAR_SOFA', '模块沙发', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"成组摆放看组合轮廓，单独销售时看独立座块，连接件单列。","maxSelections":1,"optionCodes":["SF-一字型","SF-L形","SF-U形","SF-弧形","SF-S形","SF-双向岛","SF-对坐围合","SF-开放转角","SF-模块化组合","SF-独立单座","SF-低矮阔坐形","SF-分节柱形","SF-圆弧扇段","SF-外露骨架形","SF-异形/其他","SF-方盒形","SF-端头长躺位","SF-环抱形"]},"B":{"description":"先看靠背高度，再看连续、分段、围合和可动部位。高度与分段可同时记录。","optionCodes":["SF-连续靠背","SF-分段靠包","SF-高屏围背","SF-双向靠背","SF-Y形/叉骨靠背","SF-一体长靠","SF-中高靠背","SF-低靠背","SF-可调节/翻折靠背","SF-头靠翻起","SF-异形/其他","SF-无背模块","SF-无靠背","SF-条形/梳背靠背","SF-板面壳体靠背","SF-编织镂空靠背","SF-翼形包裹靠背","SF-靠包可移动","SF-靠背两档高度","SF-高靠背"]},"C":{"description":"先看整件有无扶手及扶手形状，再看端几和拼接件。无扶连接端不等于整件无扶手。","optionCodes":["SF-侧置小几","SF-端挡","SF-组合卡扣","SF-中央连接件","SF-侧边供电","SF-无扶连接端","SF-端几","SF-一体成型扶手","SF-低扶手","SF-内弧接边","SF-卷边外翻扶手","SF-回转端件","SF-外弧接边","SF-宽厚扶手","SF-开放式贵妃端","SF-异形/其他","SF-斜接楔形角件","SF-斜面/梯形扶手","SF-无扶中间件","SF-无扶手","SF-木面扶手","SF-标准方扶手","SF-环形/圈形扶手","SF-细杆金属扶手"]},"D":{"description":"区分独立腿、内收脚、框架与落地箱体。腿材质以实物或规格确认。","optionCodes":["SF-内收底脚","SF-落地箱体","SF-模块独立底脚","SF-共享框架底座","SF-中央柱底座","SF-实木腿","SF-异形/其他","SF-悬浮底座","SF-悬臂底座","SF-抬升底盘","SF-摇椅底座","SF-敦实柱腿","SF-滚轮脚","SF-细金属腿","SF-落地底座","SF-转向底盘","SF-金属框架底座","SF-隐藏滑轨","SF-雪橇底座"]},"F":{"description":"核对软包表面、绗缝和拉扣，按实装追加调节、储物、供电等功能。拼缝不代表可重组。","optionCodes":["SF-储物","SF-置物","SF-供电","SF-可拆洗套","SF-模块重组","SF-伸展脚托","SF-头靠调节","SF-储物箱","SF-光面软包","SF-分块面包块","SF-局部软包","SF-异形/其他","SF-手动调节","SF-抽拉卧面","SF-拉扣","SF-整座翻床","SF-无软包","SF-电动调节","SF-绗缝","SF-薄垫紧凑软包","SF-褶皱/抽褶","SF-饱满蓬松软包"]}}'::jsonb, '逐件标接合边、方向和尺寸，再校验组合外廓，端几和楔形件独立计入。', '办公沙发 / 卡座', '{"A":{"description":"直排、L 形、U 形、弧形、面对面卡座。 复核。加无臂中位、直段、楔形过渡、弧中段、左/右端头、双面岛和面对面总成。","maxSelections":1,"optionCodes":["SF-直排","SF-L形","SF-U形","SF-弧形","SF-双面岛","SF-对坐围合"]},"B":{"description":"低背、中背、高背、高背围合面。 复核。分共享长靠、多背高、可移动独立高屏、直立座面与无背模块。","optionCodes":["SF-连续靠背","SF-分段靠包","SF-高屏围背","SF-双向靠背"]},"C":{"description":"无扶、单扶、双扶、连接端、围屏、嵌桌。 复核。加左单扶、右单扶、无扶连接端、直/角键、共享扶手、嵌桌、兼容隔屏。","optionCodes":["SF-侧置小几","SF-端挡","SF-组合卡扣","SF-中央连接件","SF-侧边供电"]},"D":{"description":"外露支脚、底框、踢脚式、落地箱座。 复核。加独立脚、共享底梁、落地踢脚和成组框架；各模块支撑本体分别确认。","optionCodes":["SF-内收底脚","SF-落地箱体","SF-模块独立底脚","SF-共享框架底座"]},"E":{"description":"工程布、皮革、人造皮、毛毡、外露木或金属。 复核。软包、背部屏布、台面饰面和外露材质按照坐、背、外包、附件区分。","optionCodes":[]},"F":{"description":"模块连接、插座、侧几、隐藏收纳。 复核。加模块重组、屏风拆换、内置电源、可换端几、储物和接线服务。","optionCodes":["SF-储物","SF-置物","SF-供电","SF-拆洗","SF-模块重组"]}}'::jsonb, '席位、左/右件、转角件各有规格。面对面卡座存桌椅是否连体。 记录单模块和组合后占地、靠背端和坐向，端位、楔形角件和连接件不能只用席位代替。 ·', 'f32141927b21d6c8d06a2e3335897b1f', '0c28c636c7b563910dc39c2fdf048686'),
('OFFICE_SOFA', 'LOUNGE_BOOTH', '对坐卡座', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"确认两组座位相向且共用交流区。整组选对坐围合，单边组件按实际座列记录。","maxSelections":1,"optionCodes":["SF-对坐围合","SF-一字型","SF-L形","SF-U形","SF-弧形","SF-圆弧扇段","SF-模块化组合","SF-环抱形"]},"B":{"description":"先看靠背高度，再看连续、分段、围合和可动部位。高度与分段可同时记录。","optionCodes":["SF-连续靠背","SF-分段靠包","SF-高屏围背","SF-一体长靠","SF-中高靠背","SF-低靠背","SF-异形/其他","SF-条形/梳背靠背","SF-板面壳体靠背","SF-编织镂空靠背","SF-翼形包裹靠背","SF-靠包可移动","SF-高靠背"]},"C":{"description":"先看整件有无扶手及扶手形状，再看端几和拼接件。无扶连接端不等于整件无扶手。","optionCodes":["SF-侧置小几","SF-端挡","SF-组合卡扣","SF-中央连接件","SF-侧边供电","SF-无扶连接端","SF-端几","SF-一体成型扶手","SF-低扶手","SF-内弧接边","SF-卷边外翻扶手","SF-外弧接边","SF-宽厚扶手","SF-异形/其他","SF-斜接楔形角件","SF-斜面/梯形扶手","SF-无扶中间件","SF-无扶手","SF-木面扶手","SF-标准方扶手","SF-环形/圈形扶手","SF-细杆金属扶手"]},"D":{"description":"区分独立腿、内收脚、框架与落地箱体。腿材质以实物或规格确认。","optionCodes":["SF-内收底脚","SF-落地箱体","SF-模块独立底脚","SF-共享框架底座","SF-实木腿","SF-异形/其他","SF-悬浮底座","SF-抬升底盘","SF-敦实柱腿","SF-滚轮脚","SF-细金属腿","SF-落地底座","SF-金属框架底座","SF-隐藏滑轨","SF-雪橇底座"]},"F":{"description":"核对软包表面、绗缝和拉扣，按实装追加调节、储物、供电等功能。拼缝不代表可重组。","optionCodes":["SF-储物","SF-置物","SF-供电","SF-可拆洗套","SF-模块重组","SF-储物箱","SF-光面软包","SF-分块面包块","SF-局部软包","SF-异形/其他","SF-拉扣","SF-无软包","SF-绗缝","SF-薄垫紧凑软包","SF-褶皱/抽褶","SF-饱满蓬松软包","SF-伸展脚托","SF-头靠调节"]}}'::jsonb, '标明两侧坐向及进出口，核对座面到桌边的距离和桌椅是否共架。', '办公沙发 / 卡座', '{"A":{"description":"直排、L 形、U 形、弧形、面对面卡座。 复核。加无臂中位、直段、楔形过渡、弧中段、左/右端头、双面岛和面对面总成。","maxSelections":1,"optionCodes":["SF-直排","SF-L形","SF-U形","SF-弧形","SF-双面岛","SF-对坐围合"]},"B":{"description":"低背、中背、高背、高背围合面。 复核。分共享长靠、多背高、可移动独立高屏、直立座面与无背模块。","optionCodes":["SF-连续靠背","SF-分段靠包","SF-高屏围背","SF-双向靠背"]},"C":{"description":"无扶、单扶、双扶、连接端、围屏、嵌桌。 复核。加左单扶、右单扶、无扶连接端、直/角键、共享扶手、嵌桌、兼容隔屏。","optionCodes":["SF-侧置小几","SF-端挡","SF-组合卡扣","SF-中央连接件","SF-侧边供电"]},"D":{"description":"外露支脚、底框、踢脚式、落地箱座。 复核。加独立脚、共享底梁、落地踢脚和成组框架；各模块支撑本体分别确认。","optionCodes":["SF-内收底脚","SF-落地箱体","SF-模块独立底脚","SF-共享框架底座"]},"E":{"description":"工程布、皮革、人造皮、毛毡、外露木或金属。 复核。软包、背部屏布、台面饰面和外露材质按照坐、背、外包、附件区分。","optionCodes":[]},"F":{"description":"模块连接、插座、侧几、隐藏收纳。 复核。加模块重组、屏风拆换、内置电源、可换端几、储物和接线服务。","optionCodes":["SF-储物","SF-置物","SF-供电","SF-拆洗","SF-模块重组"]}}'::jsonb, '席位、左/右件、转角件各有规格。面对面卡座存桌椅是否连体。 记录单模块和组合后占地、靠背端和坐向，端位、楔形角件和连接件不能只用席位代替。 ·', '8bb5d5bf9fbd56ae44d048fd481da584', '2963c1551126dd87cd3d0c1187d140d9'),
('BEAM_SEATING', 'BEAM_SEATING', '连排等候椅／横梁排椅', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"先确认各座共用承重横梁，再沿座位中心线判断直排、转角、弧形或双向。","maxSelections":1,"optionCodes":["OF-直排","OF-转角排","OF-弧形排","OF-背靠背排","OF-长条排座"]},"B":{"description":"分清固定靠背、翻折座板和共用排座面。","optionCodes":["OF-独立座面","OF-连续长凳","OF-穿孔壳背","OF-软包坐面","OF-固定靠背","OF-硬壳靠背"]},"C":{"description":"扶手按独立或共用判断，检查排间接件及端部封板。","optionCodes":["OF-共享扶手","OF-端扶手","OF-侧置小几","OF-串排连接","OF-翻转写字板","OF-无扶手","OF-摆入式写字板"]},"D":{"description":"顺座板向下找横梁、地脚、台阶锚点或可收底架。","optionCodes":["OF-横梁落地腿","OF-地面锚固","OF-配重底盘","OF-壁挂承重"]},"F":{"description":"座板回弹、整排收拢与看台伸缩需分别核实。","optionCodes":["OF-座面翻起","OF-扶手快换","OF-串接扩展","OF-独立检修","OF-软包坐垫","OF-供电","OF-座下储物","OF-杯架","OF-书报架"]}}'::jsonb, '按整根横梁记录座宽、席数、空位和附桌位置。端扶手或支脚外伸计入通道校验。', '连排等候椅／横梁排椅', '{"A":{"description":"直排总成、转角总成、双向总成。 复核。加带转角拼件、整组直排、两排背靠背；直线横梁上的空位、席位数另记。","maxSelections":1,"optionCodes":["OF-直排","OF-转角排","OF-弧形排","OF-背靠背排"]},"B":{"description":"塑壳、穿孔面、软包座、软包座背。 复核。加座背硬壳、坐面软垫、整座全软、分离背和带孔壳。","optionCodes":["OF-独立座面","OF-连续长凳","OF-穿孔壳背","OF-软包坐面"]},"C":{"description":"端扶、中间扶手、附几、无扶单元。 复核。加端头扶手、中间扶手、空位桌面、可接转角、端位背板。","optionCodes":["OF-共享扶手","OF-端扶手","OF-侧置小几","OF-串排连接"]},"D":{"description":"共用横梁、固定脚、地面定位支脚。 复核。加共享横梁、整梁双端脚、中间加强支脚和固定挂点。","optionCodes":["OF-横梁落地腿","OF-地面锚固","OF-配重底盘","OF-壁挂承重"]},"E":{"description":"塑料、金属、织物、皮革。 复核。坐背壳、软包、桌板、横梁钢件分别记录。","optionCodes":[]},"F":{"description":"附桌、插座、模块组合、靠背选配。 复核。加空位可换桌、可配置扶手、固定锚、同梁组件，同时保留真实配置。","optionCodes":["OF-座面翻起","OF-扶手快换","OF-串接扩展","OF-独立检修"]}}'::jsonb, '存席位数量、共梁长度、端扶和空位模块。按整组绘制并检查等候通道。 梁长、座宽、开口位、独立附桌、端扶外伸分别核实。布置可先排整组再过滤 SKU。', 'cf988818f64141c127b0838a7232e2c9', 'dc58af70092f85f5acac235ba8c63a14'),
('AUDITORIUM_SEATING', 'AUDITORIUM_SEATING', '报告厅固定座椅／伸缩看台', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"分清单席、固定座列和整座伸缩看台。场地台阶与座位数量另记。","maxSelections":1,"optionCodes":["OF-直线联排","OF-弧线联排","OF-伸缩看台组","OF-常规单座","OF-长条排座"]},"B":{"description":"分清固定靠背、翻折座板和共用排座面。","optionCodes":["OF-翻折座面","OF-固定靠背","OF-伸缩层台"]},"C":{"description":"扶手按独立或共用判断，检查排间接件及端部封板。","optionCodes":["OF-共享扶手","OF-排间连接","OF-连排端板","OF-座位编号板","OF-翻转写字板","OF-无扶手","OF-摆入式写字板"]},"D":{"description":"顺座板向下找横梁、地脚、台阶锚点或可收底架。","optionCodes":["OF-地面锚固","OF-踏步侧装","OF-看台伸缩底架"]},"F":{"description":"座板回弹、整排收拢与看台伸缩需分别核实。","optionCodes":["OF-座面回弹","OF-整排收拢","OF-看台伸缩","OF-编号","OF-软包坐垫","OF-座下储物","OF-杯架","OF-书报架"]}}'::jsonb, '按厂家排布图定位每排锚点、排距和末端。分别校验座板放下、写字板展开与看台收起时的占地。', '报告厅固定座椅／伸缩看台', '{"A":{"description":"单席轮廓、连续坐席主体、伸缩看台总成。 复核。区分单椅轮廓、现场直排或弧排、交错布点、多段伸缩平台。排布拓扑保存到项目实例。","maxSelections":1,"optionCodes":["OF-直线联排","OF-弧线联排","OF-阶梯布置","OF-伸缩看台组"]},"B":{"description":"自回弹翻座、固定座、软背、硬背。 复核。加自回弹座、折下坐垫、写字托面与软/硬背，座椅状态分开。","optionCodes":["OF-翻折座面","OF-固定靠背","OF-伸缩层台"]},"C":{"description":"共享扶手、写字板、端头板、阶梯连接。 复核。加端板、共用扶手、翻折写字板、相邻座椅联结和台阶侧装件。","optionCodes":["OF-共享扶手","OF-排间连接","OF-连排端板","OF-座位编号板"]},"D":{"description":"地面固定、阶梯侧装、伸缩平台。 复核。加平地螺装、阶梯前缘安装、伸缩台固定和活动前排。","optionCodes":["OF-地面锚固","OF-踏步侧装","OF-看台伸缩底架"]},"E":{"description":"织物、塑料、木、金属饰面。 复核。记录椅壳、软包、扶手板、钢支座和台阶安装件表面。","optionCodes":[]},"F":{"description":"翻座、编号、供电、杯架、通道灯。 复核。加自动翻座、位置编号、可收折平台、活动写字板、导向灯和供电配置。","optionCodes":["OF-座面回弹","OF-整排收拢","OF-看台伸缩","OF-编号"]}}'::jsonb, '保存锚点、排距、展开/收纳、端头和通行区域。项目参数由实际方案与厂家图确认。 要有全排锚点、排距、座部上下状态、打开台板的净空，按项目图核对。 ·', 'a4bf2eb050ed1887ce308b67f79407c8', '9f116882c720392ed2da8cec5c110dea'),
('DRAFTING_STOOL', 'TASK_CHAIR', '制图高椅／站靠凳', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"按承坐面的形状和向前倾斜的支承方式判断，座高、脚圈和底盘另记。","maxSelections":1,"optionCodes":["OF-马鞍座","OF-前倾站靠","OF-窄背壳座","OF-圆片座","OF-椭圆座","OF-方座","OF-斗式包围座","OF-常规单座"]},"B":{"description":"看靠背是否独立、壳体开合与座面软包，分清无背和低背。","optionCodes":["OF-无背座面","OF-低腰靠","OF-可倾座面","OF-软包坐面","OF-硬壳靠背","OF-网布靠背"]},"C":{"description":"以扶手连接及可见的调节点、脚踏或侧挂件为依据。","optionCodes":["OF-脚踏环","OF-扶手","OF-侧把手"]},"D":{"description":"数支腿或星脚分支并看末端接触点，区分固定脚垫和滚轮。","optionCodes":["OF-五星固定脚垫","OF-五星滚轮","OF-圆盘转座","OF-摇摆底盘","OF-五星脚底盘"]},"F":{"description":"区分独立调节与联动，头枕、腰靠等附件按实装记录。","optionCodes":["OF-座高调节","OF-旋转","OF-坐站过渡","OF-脚踏高度可调","OF-软包坐垫","OF-移动","OF-升降机构"]}}'::jsonb, '按最大底座和脚圈外缘验位，用座高调节范围与绘图台下净高核对，另查倾摆空间。', '制图高椅／站靠凳', '{"A":{"description":"开放椅、带靠背高椅、小座站靠凳。 复核。加高座带低靠、无靠斜坐、鞍式站靠和可摇摆小凳轮廓。高度档单独存。","maxSelections":1,"optionCodes":["OF-高座单体","OF-马鞍座","OF-前倾站靠","OF-窄背壳座"]},"B":{"description":"网背、低靠背、软包座、鞍形座。 复核。加软包厚平台、鞍形座、低背扶托和网背。","optionCodes":["OF-无背座面","OF-低腰靠","OF-可倾座面","OF-软包坐面"]},"C":{"description":"可调脚圈、扶手、无扶、提手。 复核。加可调脚圈、桌侧扶手、抓手、半包围靠背。","optionCodes":["OF-脚踏环","OF-扶手","OF-侧把手"]},"D":{"description":"五星带轮、固定脚、盘底、摆动底。 复核。加高立柱五星脚、固定脚垫、斜摆圆盘、四脚带踏脚杆。","optionCodes":["OF-五星固定脚垫","OF-五星滚轮","OF-圆盘转座","OF-摇摆底盘"]},"E":{"description":"网布、工程布、塑料、金属饰面。 复核。记录软包、网、塑壳、钢圈和脚架。","optionCodes":[]},"F":{"description":"升降、脚圈调节、可倾、腰靠。 复核。加坐高连续/分档、脚圈独立调节、站靠前倾、旋转或回位，限厂家确认的机构。","optionCodes":["OF-调高","OF-旋转","OF-坐站过渡","OF-脚踏高度可调"]}}'::jsonb, '用最大底座外廓和真实座高区间匹配高桌，脚圈或摆动超出时另存运动边界。 匹配高桌时同时验座高、脚圈和旋转底座。脚踏环可能伸出坐面。 ·', '1508e223fb4f72d3ec0f710ab3dd3f45', '5897f11cf4840def408b50e2c2c220b7'),
('DRAFTING_STOOL', 'BAR_STOOL', '制图高凳与站靠凳', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"核对跨坐区、前倾支承面或腰背支点。单凭座高不能判为站靠凳。","maxSelections":1,"optionCodes":["BS-圆形座","BS-方形座","BS-马鞍座","BS-前倾站靠","BS-窄背壳座"]},"B":{"description":"看靠背是否独立、壳体开合与座面软包，分清无背和低背。","optionCodes":["BS-无靠背","BS-腰托低背","BS-可倾座面","BS-软包坐面"]},"C":{"description":"以扶手连接及可见的调节点、脚踏或侧挂件为依据。","optionCodes":["BS-脚踏环","BS-侧把手","BS-无扶手"]},"D":{"description":"数支腿或星脚分支并看末端接触点，区分固定脚垫和滚轮。","optionCodes":["BS-五星固定脚垫","BS-五星滚轮","BS-圆盘转座","BS-摇摆底盘","BS-四脚底座","BS-四直腿","BS-气压升降底座","BS-螺旋升降底座","BS-带脚圈五星底"]},"F":{"description":"区分独立调节与联动，头枕、腰靠等附件按实装记录。","optionCodes":["BS-升降","BS-旋转","BS-坐站过渡","BS-脚踏高度可调","BS-移动","BS-脚圈同步升降，按型号资料确认"]}}'::jsonb, '按座高范围、脚圈及底盘最大外伸匹配高桌，另验站靠和倾摆时的占地。', '制图高椅／站靠凳', '{"A":{"description":"开放椅、带靠背高椅、小座站靠凳。 复核。加高座带低靠、无靠斜坐、鞍式站靠和可摇摆小凳轮廓。高度档单独存。","maxSelections":1,"optionCodes":["BS-高座单体","BS-马鞍座","BS-前倾站靠","BS-窄背壳座"]},"B":{"description":"网背、低靠背、软包座、鞍形座。 复核。加软包厚平台、鞍形座、低背扶托和网背。","optionCodes":["BS-无背座面","BS-低腰靠","BS-可倾座面","BS-软包坐面"]},"C":{"description":"可调脚圈、扶手、无扶、提手。 复核。加可调脚圈、桌侧扶手、抓手、半包围靠背。","optionCodes":["BS-脚踏环","BS-扶手","BS-侧把手"]},"D":{"description":"五星带轮、固定脚、盘底、摆动底。 复核。加高立柱五星脚、固定脚垫、斜摆圆盘、四脚带踏脚杆。","optionCodes":["BS-五星固定脚垫","BS-五星滚轮","BS-圆盘转座","BS-摇摆底盘"]},"E":{"description":"网布、工程布、塑料、金属饰面。 复核。记录软包、网、塑壳、钢圈和脚架。","optionCodes":[]},"F":{"description":"升降、脚圈调节、可倾、腰靠。 复核。加坐高连续/分档、脚圈独立调节、站靠前倾、旋转或回位，限厂家确认的机构。","optionCodes":["BS-调高","BS-旋转","BS-坐站过渡","BS-脚踏高度可调"]}}'::jsonb, '用最大底座外廓和真实座高区间匹配高桌，脚圈或摆动超出时另存运动边界。 匹配高桌时同时验座高、脚圈和旋转底座。脚踏环可能伸出坐面。 ·', '6edd16cabb0db8052017c7f9f9608100', 'a074cbcdaa0f173e75cdbcb6e617f51e'),
('FILING_CABINET', 'FILING_CABINET', '文件柜', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"在门抽关闭状态看柜身高宽比及柜列，抽屉排列另核。","maxSelections":1,"optionCodes":["OF-竖高方柜","OF-横向低柜","OF-多屉方柜","OF-长排组合"]},"B":{"description":"按每个正面分区的门扇开法、抽面和开放格记录，可并选。","optionCodes":["OF-单掩门","OF-双掩门","OF-卷帘","OF-内抽","OF-悬挂文件抽","OF-移门","OF-开放格","OF-多屉面","OF-玻璃柜门","OF-门抽组合","OF-抽屉面"]},"C":{"description":"查看拉手、锁位、柜间连接和侧板开孔，区分装饰分缝。","optionCodes":["OF-铭牌槽","OF-挂轨","OF-抽屉拉手","OF-并柜接口","OF-柜门铰链"]},"D":{"description":"从底沿判断脚轮、调平脚、踢脚或悬挂支承。","optionCodes":["OF-踢脚内收","OF-地面定位","OF-可调地脚","OF-可锁脚轮","OF-柜类落地底座","OF-固定底脚","OF-箱式落地"]},"F":{"description":"按实装机构及型号确认锁具、层板、供电与防护能力。","optionCodes":["OF-门锁","OF-抽屉互锁","OF-防倾倒","OF-分类索引","OF-可调层板","OF-储物","OF-抽屉","OF-机械锁","OF-电子锁"]}}'::jsonb, '保存关门占地、平开门扫过范围或最大抽屉拉深。移门款另记取物开口宽度。', '文件柜', '{"A":{"description":"横向低柜、纵向窄柜、组合柜、转角柜。 复核。加通高两段、低横档、窄纵档、端柜与带承托台面组合。门面变动仍可共用柜体母版。","maxSelections":1,"optionCodes":["OF-竖高方柜","OF-横向低柜","OF-多屉方柜","OF-长排组合"]},"B":{"description":"抽屉、掩门、移门、卷帘门、玻璃门、开放/混合。 复核。加两抽/三抽排列、侧滑、向上翻、卷帘、嵌套内抽和带门抽屉。","optionCodes":["OF-单掩门","OF-双掩门","OF-卷帘","OF-内抽","OF-悬挂文件抽"]},"C":{"description":"独立、上下叠、并排连接、双面取物。 复核。加背靠背并柜、端柜连接、可扣顶板、挂档方向和防止抽出冲突的隔件。","optionCodes":["OF-铭牌槽","OF-挂轨","OF-抽屉拉手","OF-并柜接口"]},"D":{"description":"落地踢脚、短脚、架式、脚轮或带轨道底座。 复核。加挂桌型、地面定位、脚轮移动、并列底框。拉手突出量另进图例规格。","optionCodes":["OF-踢脚内收","OF-地面定位","OF-可调地脚","OF-可锁脚轮"]},"E":{"description":"粉末涂层金属、三聚氰胺饰面、木皮、玻璃。 复核。钢柜壳、台面层压面、玻璃、面板和把手按部件。","optionCodes":[]},"F":{"description":"挂档导轨、锁、防倾倒互锁、标签槽、可调层板。 复核。加双开互锁、钥匙锁芯更换、抽屉互锁、全拉/部分拉、抽内分档。","optionCodes":["OF-门锁","OF-抽屉互锁","OF-防倾倒","OF-分类索引"]}}'::jsonb, '记录占地及门/抽屉打开范围，密集柜另记移动范围。 · 关闭、全开、活动抽屉的边界区分。当前打开深度影响通道，移门开口宽度影响取物。 ·', '8219a99e02f5fb4771992f5a5c0e7653', 'c7a644c415ea67f161e052cfd100d874'),
('OFFICE_BOOKCASE', 'OFFICE_BOOKCASE', '办公书柜 / 展示柜', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"看独立架体、并柜和是否到顶。双面展示须确认两侧均可使用。","maxSelections":1,"optionCodes":["OF-开放架","OF-组合高柜","OF-通顶模块","OF-双面陈列","OF-横向低柜","OF-竖高方柜","OF-高低组合"]},"B":{"description":"按每个正面分区的门扇开法、抽面和开放格记录，可并选。","optionCodes":["OF-开放层板","OF-玻璃柜门","OF-封闭柜门","OF-串接展示格","OF-单掩门","OF-双掩门","OF-移门","OF-开放格","OF-门抽组合","OF-抽屉面"]},"C":{"description":"查看拉手、锁位、柜间连接和侧板开孔，区分装饰分缝。","optionCodes":["OF-转角连柜","OF-壁面固定","OF-层板挂点","OF-柜门铰链","OF-并柜接口"]},"D":{"description":"从底沿判断脚轮、调平脚、踢脚或悬挂支承。","optionCodes":["OF-箱式落地","OF-墙面挂轨","OF-可调地脚","OF-共享底框","OF-柜类落地底座","OF-固定底脚"]},"F":{"description":"按实装机构及型号确认锁具、层板、供电与防护能力。","optionCodes":["OF-可调层板","OF-照明","OF-门锁","OF-重组","OF-储物","OF-防倾倒","OF-抽屉"]}}'::jsonb, '按实际架深、门向及可用层高定位，检查书柜正面取放和开门空间。', '办公书柜 / 展示柜', '{"A":{"description":"直线、转角、高窄、上下组合、双面分隔。 复核。加阶梯形、通透双面组合、侧挂书架、通高墙带和角部展示单元。","maxSelections":1,"optionCodes":["OF-开放架","OF-组合高柜","OF-通顶模块","OF-双面陈列"]},"B":{"description":"开放格、玻璃展示、上开下闭、全封闭。 复核。加上层开放下层移门、分区双开、玻璃背与全玻展示面。","optionCodes":["OF-开放层板","OF-玻璃门","OF-封闭柜门","OF-串接展示格"]},"C":{"description":"侧板、无背/有背、双面、模块连接。 复核。加中竖件、壁挂轨、共享立柱、并柜端板和电线预留。","optionCodes":["OF-转角连柜","OF-壁面固定","OF-层板挂点","OF-门铰"]},"D":{"description":"踢脚、支脚、钢架、贴墙固定。 复核。加悬挂、调平底座、墙面防倾倒连接或独立带轮架，是否墙固按说明。","optionCodes":["OF-箱式落地","OF-墙面挂轨","OF-可调地脚","OF-共享底框"]},"E":{"description":"木皮、板材、玻璃、金属。 复核。按层板、柜门、背板、玻璃、框架与涂层记录。","optionCodes":[]},"F":{"description":"照明、可调层板、锁、线孔。 复核。加模块扩展、灯光、层板换位、展品拉出托和侧柜锁。","optionCodes":["OF-可调层板","OF-照明","OF-门锁","OF-可重组"]}}'::jsonb, '书柜正面和单双面使用单独记录。带门柜做开启校验。 · 宽深、高、朝向、双面使用是否允许、玻璃门打开和层板调节保留。 ·', 'df01f1e3b8a690c2c5dd6e0b307f6b10', '4477193808c99ec856a8821ce5a38ae3'),
('OFFICE_BOOKCASE', 'DISPLAY_CABINET', '办公书柜 / 展示柜', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"看独立架体、并柜和是否到顶。双面展示须确认两侧均可使用。","maxSelections":1,"optionCodes":["FC-开放架","FC-组合高柜","FC-通顶模块","FC-双面陈列","FC-L形","FC-上下组合","FC-低长柜","FC-其他","FC-凹位嵌入","FC-单列","FC-单列柜","FC-双面列","FC-双面柜组","FC-墙挂箱体","FC-对角转角","FC-并列格仓","FC-弧形柜","FC-斗柜","FC-柜式","FC-矮柜","FC-组合柜","FC-转角架组","FC-转角柜","FC-隔断柜","FC-高低组合","FC-高柜"]},"B":{"description":"按每个正面分区的门扇开法、抽面和开放格记录，可并选。","optionCodes":["FC-开放层板","FC-玻璃门","FC-封闭柜门","FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-层托","FC-平板门","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修开口","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-移门","FC-箱格组合","FC-藤编门","FC-设备托盘","FC-设备托面","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-百叶门","FC-软包门"]},"C":{"description":"查看拉手、锁位、柜间连接和侧板开孔，区分装饰分缝。","optionCodes":["FC-转角连柜","FC-壁面固定","FC-层板挂点","FC-门铰","FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"从底沿判断脚轮、调平脚、踢脚或悬挂支承。","optionCodes":["FC-箱式落地","FC-墙面挂轨","FC-可调地脚","FC-共享底框","FC-其他","FC-可调平踢脚架","FC-可锁脚轮","FC-四脚轮","FC-固定立柱","FC-地面固定","FC-地面定位型","FC-墙面固定","FC-带轮","FC-底架架高","FC-悬浮挂墙","FC-矮脚","FC-脚轮框架","FC-落地式","FC-踢脚内收","FC-重型底架","FC-金属支脚","FC-高脚","FC-旋转底座"]},"F":{"description":"按实装机构及型号确认锁具、层板、供电与防护能力。","optionCodes":["FC-可调层板","FC-照明","FC-门锁","FC-可重组","FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-独立检修","FC-理线","FC-移动","FC-编号","FC-设备位","FC-软关","FC-通风","FC-锁止","FC-防倾倒","FC-隔层"]}}'::jsonb, '记录观赏面和取放面，双面柜需校验两侧开门空间，另记玻璃门外伸。', '办公书柜 / 展示柜', '{"A":{"description":"直线、转角、高窄、上下组合、双面分隔。 复核。加阶梯形、通透双面组合、侧挂书架、通高墙带和角部展示单元。","maxSelections":1,"optionCodes":["FC-开放架","FC-组合高柜","FC-通顶模块","FC-双面陈列"]},"B":{"description":"开放格、玻璃展示、上开下闭、全封闭。 复核。加上层开放下层移门、分区双开、玻璃背与全玻展示面。","optionCodes":["FC-开放层板","FC-玻璃门","FC-封闭柜门","FC-串接展示格"]},"C":{"description":"侧板、无背/有背、双面、模块连接。 复核。加中竖件、壁挂轨、共享立柱、并柜端板和电线预留。","optionCodes":["FC-转角连柜","FC-壁面固定","FC-层板挂点","FC-门铰"]},"D":{"description":"踢脚、支脚、钢架、贴墙固定。 复核。加悬挂、调平底座、墙面防倾倒连接或独立带轮架，是否墙固按说明。","optionCodes":["FC-箱式落地","FC-墙面挂轨","FC-可调地脚","FC-共享底框"]},"E":{"description":"木皮、板材、玻璃、金属。 复核。按层板、柜门、背板、玻璃、框架与涂层记录。","optionCodes":[]},"F":{"description":"照明、可调层板、锁、线孔。 复核。加模块扩展、灯光、层板换位、展品拉出托和侧柜锁。","optionCodes":["FC-可调层板","FC-照明","FC-门锁","FC-可重组"]}}'::jsonb, '书柜正面和单双面使用单独记录。带门柜做开启校验。 · 宽深、高、朝向、双面使用是否允许、玻璃门打开和层板调节保留。 ·', '00d175d984a86070fafff942f4ebea0f', '60317f7cc942c18d948089d81a21fd7e'),
('OFFICE_CREDENZA', 'OFFICE_CREDENZA', '办公边柜 / 主管后柜', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"比较相邻柜体的台面高度，连续低柜与带设备操作台的连柜分开。","maxSelections":1,"optionCodes":["OF-横向低柜","OF-连排柜","OF-高低组合","OF-设备工作面连柜"]},"B":{"description":"按每个正面分区的门扇开法、抽面和开放格记录，可并选。","optionCodes":["OF-移门","OF-双掩门","OF-抽屉面","OF-设备台面","OF-开放格","OF-单掩门","OF-玻璃柜门","OF-门抽组合"]},"C":{"description":"查看拉手、锁位、柜间连接和侧板开孔，区分装饰分缝。","optionCodes":["OF-线缆开口","OF-靠墙封板","OF-台面拼缝","OF-电源接口","OF-柜门铰链","OF-并柜接口"]},"D":{"description":"从底沿判断脚轮、调平脚、踢脚或悬挂支承。","optionCodes":["OF-箱式落地","OF-踢脚内收","OF-悬挂底梁","OF-可调地脚","OF-柜类落地底座","OF-固定底脚"]},"F":{"description":"按实装机构及型号确认锁具、层板、供电与防护能力。","optionCodes":["OF-储物","OF-门锁","OF-照明","OF-设备检修","OF-可调层板","OF-防倾倒","OF-抽屉"]}}'::jsonb, '核对桌后走道、门扇开启和抽屉拉出区，标明是否与主桌连体。', '办公边柜 / 主管后柜 / 茶水柜', '{"A":{"description":"矮直柜、L 形边柜、长后柜、高低组合柜。 复核。加长矮边柜、台桌下跨接柜、高低台面组合、回转台与设备洞位独立柜。","maxSelections":1,"optionCodes":["OF-低长柜","OF-连排柜","OF-高低组合","OF-设备工作面连柜"]},"B":{"description":"封闭门、抽屉、开放格、茶水或设备工作面。 复核。加后柜台面、饮水或电器台面、开格、通风门、旋藏门、抽屉组合面。","optionCodes":["OF-移门","OF-双掩门","OF-抽屉面","OF-设备台面","OF-开放格"]},"C":{"description":"独立、桌柜连体、转角拼接、设备后接口。 复核。加贴墙连装、桌侧承重、设备后槽、柜墙端、台面预留开孔。","optionCodes":["OF-线缆开口","OF-墙侧封板","OF-水电接口","OF-台面拼缝"]},"D":{"description":"踢脚落地、四脚、悬挂、柜体承重。 复核。加独立踢脚、墙挂侧轨、柜体承托副台与独立调平脚，开孔位置别用文字猜。","optionCodes":["OF-箱式落地","OF-踢脚内收","OF-悬挂底梁","OF-可调地脚"]},"E":{"description":"木皮、板材、漆面、金属、石材台面。 复核。按柜身、用水区台面、门面、把手、外露支撑分别归类。","optionCodes":[]},"F":{"description":"插座、饮水或设备预留、锁、分格。 复核。加通电、走管、拉出式设备台、桶位、漏水证据和检修属性。","optionCodes":["OF-储物","OF-门锁","OF-照明","OF-设备检修"]}}'::jsonb, '明确哪一侧开门，连体柜计入桌体外廓。必要时记录设备维修空间。 · 开门、取水和维修的站立面要分开。茶水柜有接口时关联项目定位数据。 ·', '9856754410ae384d6b0e18e0e08a73f5', '23960e47cd21409c5a7353868a71c0ff'),
('OFFICE_CREDENZA', 'PANTRY_CABINET', '茶水柜', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"比较相邻柜体的台面高度，连续低柜与带设备操作台的连柜分开。","maxSelections":1,"optionCodes":["OF-横向低柜","OF-连排柜","OF-高低组合","OF-设备工作面连柜"]},"B":{"description":"按每个正面分区的门扇开法、抽面和开放格记录，可并选。","optionCodes":["OF-移门","OF-双掩门","OF-抽屉面","OF-设备台面","OF-开放格","OF-单掩门","OF-玻璃柜门","OF-门抽组合"]},"C":{"description":"查看拉手、锁位、柜间连接和侧板开孔，区分装饰分缝。","optionCodes":["OF-线缆开口","OF-靠墙封板","OF-台面拼缝","OF-给水接口","OF-排水接口","OF-电源接口","OF-柜门铰链","OF-并柜接口"]},"D":{"description":"从底沿判断脚轮、调平脚、踢脚或悬挂支承。","optionCodes":["OF-箱式落地","OF-踢脚内收","OF-悬挂底梁","OF-可调地脚","OF-柜类落地底座","OF-固定底脚"]},"F":{"description":"按实装机构及型号确认锁具、层板、供电与防护能力。","optionCodes":["OF-储物","OF-门锁","OF-照明","OF-设备检修","OF-可调层板","OF-防倾倒","OF-抽屉","OF-供电","OF-通风","OF-检修"]}}'::jsonb, '沿使用面标取水站位、开门区和设备检修侧，核对给排水及插座位置。', '办公边柜 / 主管后柜 / 茶水柜', '{"A":{"description":"矮直柜、L 形边柜、长后柜、高低组合柜。 复核。加长矮边柜、台桌下跨接柜、高低台面组合、回转台与设备洞位独立柜。","maxSelections":1,"optionCodes":["OF-低长柜","OF-连排柜","OF-高低组合","OF-设备工作面连柜"]},"B":{"description":"封闭门、抽屉、开放格、茶水或设备工作面。 复核。加后柜台面、饮水或电器台面、开格、通风门、旋藏门、抽屉组合面。","optionCodes":["OF-移门","OF-双掩门","OF-抽屉面","OF-设备台面","OF-开放格"]},"C":{"description":"独立、桌柜连体、转角拼接、设备后接口。 复核。加贴墙连装、桌侧承重、设备后槽、柜墙端、台面预留开孔。","optionCodes":["OF-线缆开口","OF-墙侧封板","OF-水电接口","OF-台面拼缝"]},"D":{"description":"踢脚落地、四脚、悬挂、柜体承重。 复核。加独立踢脚、墙挂侧轨、柜体承托副台与独立调平脚，开孔位置别用文字猜。","optionCodes":["OF-箱式落地","OF-踢脚内收","OF-悬挂底梁","OF-可调地脚"]},"E":{"description":"木皮、板材、漆面、金属、石材台面。 复核。按柜身、用水区台面、门面、把手、外露支撑分别归类。","optionCodes":[]},"F":{"description":"插座、饮水或设备预留、锁、分格。 复核。加通电、走管、拉出式设备台、桶位、漏水证据和检修属性。","optionCodes":["OF-储物","OF-门锁","OF-照明","OF-设备检修"]}}'::jsonb, '明确哪一侧开门，连体柜计入桌体外廓。必要时记录设备维修空间。 · 开门、取水和维修的站立面要分开。茶水柜有接口时关联项目定位数据。 ·', '1bce274142780af66576704e0cf56b0d', '69ef09b68cbed1a9770ad5e39d5517b2'),
('MOBILE_PEDESTAL', 'MOBILE_PEDESTAL', '桌下活动推柜', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"按抽屉关闭后的箱体宽窄、外角和开口判断，坐垫只记在顶面。","maxSelections":1,"optionCodes":["OF-窄方箱","OF-圆角箱","OF-侧开口箱","OF-宽方箱"]},"B":{"description":"看抽面数量、文件抽和顶面是否带坐垫。","optionCodes":["OF-多屉面","OF-文件抽面","OF-门抽组合","OF-坐垫顶面"]},"C":{"description":"看侧把手、拉槽和桌下定位件。","optionCodes":["OF-侧把手","OF-抽屉拉槽","OF-桌下定位边","OF-附件开口","OF-抽屉拉手"]},"D":{"description":"从柜底核对轮组。抽屉辅助轮只支撑拉出的抽屉，不能代替柜体脚轮。","optionCodes":["OF-可锁脚轮","OF-隐藏脚轮","OF-抽屉辅助轮","OF-脚轮框架"]},"F":{"description":"核对移动、锁止和抽屉互锁，不能从锁孔推断互锁。","optionCodes":["OF-移动","OF-抽屉互锁","OF-门锁","OF-防倾倒","OF-抽屉","OF-储物","OF-锁止"]}}'::jsonb, '核对桌下净高与柜体总高，计入轮组、坐垫和防倾轮，保留最大抽屉拉出区。', '活动推柜 / 桌下柜', '{"A":{"description":"窄矩形、宽矩形、圆角矩形。 复核。加窄矩形、圆角矩形、桌边加宽型、L 型侧贴柜轮廓候选。带座垫用 B，挂装方式用 D。","maxSelections":1,"optionCodes":["OF-窄方箱","OF-圆角箱","OF-侧开口箱","OF-坐垫推柜"]},"B":{"description":"双抽、三抽、文件大抽、坐垫顶。 复核。区分三小抽、浅+深抽、上盒下档案抽、可移软座面和开放小仓。","optionCodes":["OF-多屉面","OF-文件抽面","OF-门抽组合","OF-坐垫顶面"]},"C":{"description":"桌侧贴合、挂装接头。 复核。加悬挂件、抽屉把手、防倾支撑轮、桌边对齐与附软垫。","optionCodes":["OF-侧把手","OF-抽屉拉槽","OF-桌下定位边","OF-附件开口"]},"D":{"description":"脚轮、固定脚、挂装。 复核。加前支撑脚轮、四/五轮、带刹车、固定脚、桌下轨挂装。","optionCodes":["OF-可锁脚轮","OF-隐藏脚轮","OF-固定底脚","OF-抽屉辅助轮"]},"E":{"description":"金属、板材、织物坐垫。 复核。外壳钢或饰面板、可换顶板和织物软垫分开录入。","optionCodes":[]},"F":{"description":"刹车、锁、互锁、文件导轨。 复核。加抽屉互锁、文件悬挂、锁、可移电站/拉手、全拉和活动坐垫。","optionCodes":["OF-移动","OF-抽屉互锁","OF-门锁","OF-防倾倒"]}}'::jsonb, '真实高度和桌下净高匹配。抽屉拉出范围和脚轮是否外伸需记录。 · 尺寸与桌下梁和净高匹配。抽屉全拉后、防倾轮与坐垫凸出要计入。', 'fd8c6902089558a6ebc3fd625a9d258b', 'de34359e9994926f8873479706a25bc5'),
('LOCKER', 'LOCKER', '个人储物柜 / 更衣柜', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"按竖向单列、横向多列和交错格口判断，格门高度与锁具另记。","maxSelections":1,"optionCodes":["OF-单柱","OF-并列","OF-错位格","OF-长排模块","OF-组合高柜","OF-横向低柜"]},"B":{"description":"按每个正面分区的门扇开法、抽面和开放格记录，可并选。","optionCodes":["OF-通高格门","OF-分段格门","OF-箱格组合","OF-开放格","OF-独立格门"]},"C":{"description":"查看拉手、锁位、柜间连接和侧板开孔，区分装饰分缝。","optionCodes":["OF-通风孔","OF-铭牌槽","OF-并柜接口","OF-柜门铰链"]},"D":{"description":"从底沿判断脚轮、调平脚、踢脚或悬挂支承。","optionCodes":["OF-箱式落地","OF-底架架高","OF-墙面固定","OF-踢脚内收","OF-柜类落地底座","OF-固定底脚"]},"F":{"description":"按实装机构及型号确认锁具、层板、供电与防护能力。","optionCodes":["OF-机械锁","OF-电子锁","OF-挂衣","OF-通风","OF-密码锁","OF-门锁","OF-储物","OF-可调层板","OF-防倾倒","OF-编号","OF-照明"]}}'::jsonb, '记录每格开门方向、单格净高及换衣凳突出量。格数不用于推算占地。', '个人储物柜 / 更衣柜', '{"A":{"description":"单列、并列多格、长衣高柜、混合格。 复核。加单双列、分格墙、通高柜与低凳组合。按真实装配后的整柜外廓归类。","maxSelections":1,"optionCodes":["OF-单柱","OF-并列","OF-错位格","OF-长排模块"]},"B":{"description":"独立格门、通风门、透明门、投递口。 复核。加 Z 型衣格门、穿孔门、挂衣长格、独立小抽、开放中格、外置共享层板。Z 型属于门格构造，宽深按整柜保存。","optionCodes":["OF-通高格门","OF-分段格门","OF-箱格组合","OF-敞开格"]},"C":{"description":"并柜连接、斜顶、连体更衣凳、共用端板。 复核。加斜顶、端板、踢脚、终端面板、并柜连接、连体凳。","optionCodes":["OF-通风孔","OF-铭牌槽","OF-并柜接口","OF-柜门铰链"]},"D":{"description":"踢脚、支脚、底框。 复核。加固定底框、底座调平和壁固选项，地面靠墙方向有证据。","optionCodes":["OF-箱式落地","OF-底架架高","OF-墙面固定","OF-踢脚内收"]},"E":{"description":"钢、HPL、板材、玻璃。 复核。柜壳、门、电子锁面板和通风件分开记录。","optionCodes":[]},"F":{"description":"钥匙锁、密码锁、电子锁、编号、充电。 复核。加数字柜锁、取件标记、感应/电子锁、有线充电、不同格位配额。","optionCodes":["OF-机械锁","OF-电子锁","OF-衣帽挂接","OF-通风"]}}'::jsonb, '格数与席位容量分开。门向、开启范围、更衣凳占地均入布局。 · 单格高度和门向、服务终端、凳子伸出与开门区分别检查。容量不替代占地。', '9271421f7ff20e8daa8fe1297eb816d3', 'dcf79d14e37afeca71a9e68f6176816a'),
('SECURITY_CABINET', 'SECURITY_CABINET', '保密柜／保险柜／防火文件存储', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"看箱体是独立落地、分仓还是嵌入墙体。门厚不能证明防护等级。","maxSelections":1,"optionCodes":["OF-竖高方柜","OF-横向低柜","OF-嵌墙箱体","OF-分仓柜"]},"B":{"description":"按每个正面分区的门扇开法、抽面和开放格记录，可并选。","optionCodes":["OF-厚门面","OF-内藏门","OF-双层门","OF-独立抽面"]},"C":{"description":"查看拉手、锁位、柜间连接和侧板开孔，区分装饰分缝。","optionCodes":["OF-防护铰链","OF-地面固定孔","OF-墙面锚点","OF-独立锁区"]},"D":{"description":"从底沿判断脚轮、调平脚、踢脚或悬挂支承。","optionCodes":["OF-重型落地","OF-地面锚固","OF-壁柜嵌入","OF-底架支撑"]},"F":{"description":"按实装机构及型号确认锁具、层板、供电与防护能力。","optionCodes":["OF-联动锁","OF-密码锁","OF-防倾倒","OF-抽屉互锁","OF-机械锁","OF-电子锁","OF-门锁","OF-分类索引"]}}'::jsonb, '计入外露把手、门扇开角和安装空间，按型号资料核实搬运尺寸及固定条件。', '保密柜／保险柜／防火文件存储', '{"A":{"description":"直立单柜、横向柜、组合柜。 复核。加单门立柜、双门通高、抽屉型、桌下独立型，性能命名依据采购品目和商品资料。","maxSelections":1,"optionCodes":["OF-立式方柜","OF-低式方柜","OF-嵌墙箱体","OF-分仓柜"]},"B":{"description":"单掩门、双掩门、文件抽屉、重型门。 复核。加厚门、外露合叶、内置小柜、可抽挂档案架和隐藏栓面。","optionCodes":["OF-厚门面","OF-内藏门","OF-双层门","OF-独立抽面"]},"C":{"description":"独立箱体、内外柜、抽屉分区、固定点。 复核。加门铰侧、外把手、可锚固位置、内侧可抽部件，未开放属性保持待核。","optionCodes":["OF-防护铰链","OF-地面固定孔","OF-墙面锚点","OF-独立锁区"]},"D":{"description":"落地平底、底座、锚固底座。 复核。区分落地平底、增高底座、脚轮移位、厂家批准锚固方式。","optionCodes":["OF-重型落地","OF-地面锚固","OF-壁柜嵌入","OF-底架支撑"]},"E":{"description":"涂层钢材、复合门外饰。 复核。可见壳面与门面材料分别记录；防火层或填充应取型号证据。","optionCodes":[]},"F":{"description":"锁型、分区、隔离内柜。性能认证关联型号证据。 复核。加机械锁、密码锁、独立抽锁、活动搁板、门体密封配置。性能认证和适用条件关联型号证据。","optionCodes":["OF-联动锁","OF-密码锁","OF-防倾倒","OF-抽屉互锁"]}}'::jsonb, '记录开门范围、搬运尺寸及厂商给定安装条件。防火、防盗或保密性能须有型号对应依据。 · 保存门扇开角、突出把手、搬运外廓和厂家安装条件。保密、防盗和防火的含义不能靠可见造型推断。', '066d4ece997c2b2af371424c6506fbe3', '6f3e6a0d01a83a1477530bda0e547795'),
('ARCHIVE_SHELVING', 'MOBILE_ARCHIVE_SHELVING', '密集架／档案货架', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"先看架列是否共用轨道，再看单面、双面和转角。打开通道的位置是使用状态。","maxSelections":1,"optionCodes":["OF-单列","OF-双面列","OF-多列轨道组","OF-转角架组"]},"B":{"description":"按开口方向、分格和列端封板判定，分清取放面与标签面。","optionCodes":["OF-开放层板","OF-封闭列端","OF-双面抽架","OF-标签面"]},"C":{"description":"检查列间接口、层板挂点、投递口和标记槽。","optionCodes":["OF-端板锁","OF-列间连接","OF-轨道端挡","OF-并列接口"]},"D":{"description":"查架列底部承重和定位方式，区分地轨与普通地脚。","optionCodes":["OF-地轨支撑","OF-地面锚固","OF-重型底盘","OF-可调地脚"]},"F":{"description":"层板变位看挂孔，整列移位看驱动机构，编号与门锁单记。","optionCodes":["OF-手轮移位","OF-电动移位","OF-通道锁","OF-可调层板","OF-分类索引","OF-防倾倒"]}}'::jsonb, '标出固定列、轨距及每个活动列的行程，分别核对合拢占地、取档通道和维护空间。', '密集架／档案货架', '{"A":{"description":"单列、双面、多列轨道组、端列加固定列。 复核。加固定端列与活动列组合、双端固定或独立低轨列组。实际通道在左或右由开启状态记录。","maxSelections":1,"optionCodes":["OF-单列","OF-双面列","OF-多列轨道组","OF-转角架组"]},"B":{"description":"开放层板、封闭端板、带门柜体。 复核。加单面取物、双面取物、开放、带门或锁挡、抽取托盘与承重层板。","optionCodes":["OF-开放层板","OF-封闭列端","OF-双面抽架","OF-标签面"]},"C":{"description":"端列、加接列、相邻架体、轨道。 复核。加端列、尾列、加接跨、左右立杆、侧端设备区、轨道连接端。","optionCodes":["OF-端板锁","OF-列间连接","OF-轨道端挡","OF-并列接口"]},"D":{"description":"固定底框、地轨滑移、移动底盘。 复核。加明铺轨、嵌入轨、低位底盘、静止底架和独立固定轨系统。","optionCodes":["OF-地轨支撑","OF-地面固定","OF-重型底盘","OF-可调地脚"]},"E":{"description":"涂层钢、板材、木饰面。 复核。层板、立柱、外端箱、导轨和底盘分别映射。","optionCodes":[]},"F":{"description":"手动/电动移架、锁止、挡块。 复核。加手推、机械助力、电动、通道选择、限位、锁止和防夹感应，必须核对可选配置。","optionCodes":["OF-手轮移位","OF-电动移位","OF-通道锁","OF-层板调节"]}}'::jsonb, '运行占地包含打开通道、列行程、固定端与轨道位置。固定架校验单侧或双侧取物范围。 · 按组存开闭状态与各车架行程，核对固定端、轨距、最窄开启通道、坡口和维修侧。 ·', '7dfd1ad5a25d515605724d3ffed490c4', '16cf2a98ac4fa41ae9d3405e6af40f41'),
('ARCHIVE_SHELVING', 'OPEN_SHELVING_UNIT', '开放置物架', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"看架体的外廓、转角和高低差。双面陈列要从两侧都能使用，不凭透空背板判断。","maxSelections":1,"optionCodes":["FC-开放架","FC-组合高柜","FC-双面陈列","FC-高低组合","FC-双面柜组","FC-L形","FC-上下组合","FC-转角架组","FC-低长柜","FC-矮柜","FC-高柜","FC-单列","FC-转角柜","FC-弧形柜","FC-隔断柜","FC-双面列"]},"B":{"description":"按开口方向、分格和列端封板判定，分清取放面与标签面。","optionCodes":["FC-开放层板","FC-串接展示格","FC-开放格为主","FC-箱格组合"]},"C":{"description":"检查列间接口、层板挂点、投递口和标记槽。","optionCodes":["FC-层板挂点","FC-转角连柜","FC-模块连接","FC-壁面固定","FC-并柜接口"]},"D":{"description":"查架列底部承重和定位方式，区分地轨与普通地脚。","optionCodes":["FC-可调地脚","FC-箱式落地","FC-共享底框","FC-墙面挂轨","FC-墙面固定","FC-底架架高","FC-金属支脚","FC-脚轮框架","FC-落地式","FC-高脚","FC-矮脚","FC-带轮","FC-悬浮挂墙","FC-旋转底座"]},"F":{"description":"层板变位看挂孔，整列移位看驱动机构，编号与门锁单记。","optionCodes":["FC-可调层板","FC-照明","FC-可重组","FC-防倾倒","FC-隔层","FC-灯带","FC-移动"]}}'::jsonb, '记录架体宽深和层板高度，沿实际取物面保留操作空间，双面架检查两侧。', '密集架／档案货架', '{"A":{"description":"单列、双面、多列轨道组、端列加固定列。 复核。加固定端列与活动列组合、双端固定或独立低轨列组。实际通道在左或右由开启状态记录。","maxSelections":1,"optionCodes":["FC-单列","FC-双面列","FC-多列轨道组","FC-转角架组"]},"B":{"description":"开放层板、封闭端板、带门柜体。 复核。加单面取物、双面取物、开放、带门或锁挡、抽取托盘与承重层板。","optionCodes":["FC-开放层板","FC-封闭列端","FC-双面抽架","FC-标签面"]},"C":{"description":"端列、加接列、相邻架体、轨道。 复核。加端列、尾列、加接跨、左右立杆、侧端设备区、轨道连接端。","optionCodes":["FC-端板锁","FC-列间连接","FC-轨道端挡","FC-并列接口"]},"D":{"description":"固定底框、地轨滑移、移动底盘。 复核。加明铺轨、嵌入轨、低位底盘、静止底架和独立固定轨系统。","optionCodes":["FC-地轨支撑","FC-地面固定","FC-重型底盘","FC-可调地脚"]},"E":{"description":"涂层钢、板材、木饰面。 复核。层板、立柱、外端箱、导轨和底盘分别映射。","optionCodes":[]},"F":{"description":"手动/电动移架、锁止、挡块。 复核。加手推、机械助力、电动、通道选择、限位、锁止和防夹感应，必须核对可选配置。","optionCodes":["FC-手轮移位","FC-电动移位","FC-通道锁","FC-层板调节"]}}'::jsonb, '运行占地包含打开通道、列行程、固定端与轨道位置。固定架校验单侧或双侧取物范围。 · 按组存开闭状态与各车架行程，核对固定端、轨距、最窄开启通道、坡口和维修侧。 ·', '5014eceb926939253be067e0dd90cc44', '0827a3786bf54eb583935e14db3876b6'),
('OFFICE_COAT_STAND', 'OFFICE_COAT_STAND', '衣帽架／雨伞架', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"按立杆、挂臂与围框的组合判断。挂钩个数与衣物外伸另记。","maxSelections":1,"optionCodes":["OF-树形","OF-门框形","OF-U形架","OF-墙靠条形","OF-伞筒形"]},"B":{"description":"区分挂衣横杆、独立挂钩和雨伞承放区。","optionCodes":["OF-横挂杆","OF-立柱挂头","OF-置物层","OF-滴水盘"]},"C":{"description":"查看侧钩、挂杆接头和接水部件。","optionCodes":["OF-挂钩","OF-伞位隔片","OF-墙锚连接","OF-侧置架"]},"D":{"description":"核对底部支点、配重或墙面固定件。","optionCodes":["OF-圆盘配重","OF-三脚","OF-落地框架","OF-墙面挂轨","OF-可锁脚轮","OF-四直腿"]},"F":{"description":"逐项确认挂放、集水、旋转与移动能力。","optionCodes":["OF-挂衣","OF-储伞","OF-接水","OF-移动"]}}'::jsonb, '落地款取最大底座，墙装款标安装位置。以挂满后衣物和挂钩的实际外伸核对通道。', '衣帽架／雨伞架', '{"A":{"description":"柱式、横杆排式、柜架一体、矩形伞架。 复核。加立柱树枝形、门式长杆、带底篮组合、墙面直排钩、环形伞筒、分格伞架。","maxSelections":1,"optionCodes":["OF-树形","OF-门框形","OF-U形架","OF-墙靠条形","OF-伞筒形"]},"B":{"description":"挂钩、开放杆、伞孔、内槽。 复核。挂钩层级、长衣杆、帽托、伞孔和底部接水仓。","optionCodes":["OF-横挂杆","OF-立柱挂头","OF-置物层","OF-滴水盘"]},"C":{"description":"侧挂件、托盘、墙装连接、并架。 复核。加横杆连接件、取下接水盘、外挂钩、并架和墙面孔位。","optionCodes":["OF-挂钩","OF-伞位隔片","OF-墙锚连接","OF-侧置架"]},"D":{"description":"三脚、重底盘、四脚、壁挂。 复核。加底盘、三脚、门式落地、脚轮、挂墙及门后安装。","optionCodes":["OF-圆盘配重","OF-三脚","OF-落地框架","OF-墙面挂轨"]},"E":{"description":"金属、木、塑料、涂层饰面。 复核。框架钢或木、塑料底篮、接水件和软保护分别记录。","optionCodes":[]},"F":{"description":"挂包、接水盘、收纳篮、可移动。 复核。加可调高度、可移动、挂/储组合、接水、可取内胆，是否带工具另存。","optionCodes":["OF-挂衣","OF-储伞","OF-接水","OF-移动"]}}'::jsonb, '按挂满状态考虑实际突出。墙装记录安装面，落地取底座外廓。 · 保存挂物后的侧面突出。靠墙、过道和伸出挂钩分别按实测或图纸确认。 ·', 'c6081da313783188427f793d882c574e', 'c10e8a2d6381534689792a1f895e004e'),
('CHARGING_STORAGE', 'LOCKER', '个人设备充电柜', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"先确认个人独立储物格及充电接口。按格仓排列与安装位置选形。","maxSelections":1,"optionCodes":["OF-柜式","OF-并列格仓","OF-墙挂箱体","OF-单列柜","OF-并列","OF-长排模块"]},"B":{"description":"按每个正面分区的门扇开法、抽面和开放格记录，可并选。","optionCodes":["OF-设备托盘","OF-独立格门","OF-独立抽拉层","OF-检修面"]},"C":{"description":"查看拉手、锁位、柜间连接和侧板开孔，区分装饰分缝。","optionCodes":["OF-设备卡槽","OF-走线孔","OF-侧把手","OF-通风孔"]},"D":{"description":"从底沿判断脚轮、调平脚、踢脚或悬挂支承。","optionCodes":["OF-可锁脚轮","OF-箱式落地","OF-墙面固定","OF-底架架高"]},"F":{"description":"按实装机构及型号确认锁具、层板、供电与防护能力。","optionCodes":["OF-供电","OF-充电","OF-通风","OF-门锁","OF-移动","OF-编号","OF-电子锁"]}}'::jsonb, '按柜体开门及托盘拉出后的最深位置核对通道，留出电缆、插头和检修空间。', '设备充电柜／充电推车', '{"A":{"description":"窄柜、宽柜、低推车、多柜组合。 复核。加单列窄柜、宽高柜、低柜和插接模块组。壁装、落地和滚动由 D 表达，外部充电盘关联车体或柜体。","maxSelections":1,"optionCodes":["OF-柜式","OF-推车式","OF-连排格仓","OF-墙挂箱体"]},"B":{"description":"分格、内层板、带门、滑出托盘。 复核。分开独立抽盘、固定分格、可取设备箱、双门和服务开口。","optionCodes":["OF-设备托盘","OF-分格门","OF-独立抽拉层","OF-检修面"]},"C":{"description":"单侧或双侧开启、服务仓、推手。 复核。加后侧电源仓、前门、侧推手、空气通道与附加线位。","optionCodes":["OF-设备卡槽","OF-走线孔","OF-侧把手","OF-通风孔"]},"D":{"description":"固定落地、调平脚、锁止脚轮。 复核。落地、调平脚、锁止脚轮、壁装，转向范围按满载尺寸。","optionCodes":["OF-可锁脚轮","OF-箱式落地","OF-墙面固定","OF-底架架高"]},"E":{"description":"涂层钢、塑料、层压板。 复核。钢壳、层板、设备内衬、电源及保护罩分开记录。","optionCodes":[]},"F":{"description":"充电、线缆管理、通风、分格锁、资产管理。 复核。加定时/分区充电、槽位指示、机械锁、线缆整理、资产登记和检修权限。","optionCodes":["OF-供电","OF-充电","OF-通风","OF-门锁","OF-移动"]}}'::jsonb, '保存推手、线缆侧、开门外廓与维修净空，区分壁挂、固定柜和移动柜。 记录开门、拉盘、插座面、电缆出口、推手突出和通风区。区分移动与停用规格。 ·', '2def29822c9359c086b4d9633851967d', 'c2521986e7f4ef9456891be43b00a968'),
('CHARGING_STORAGE', 'MOBILE_CART', '设备充电推车', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"先确认设备充电用途，观察设备由柜仓还是车架承托。普通储物柜不默认带充电模块。","maxSelections":1,"optionCodes":["FC-柜式","FC-推车式","FC-并列格仓"]},"B":{"description":"按每个正面分区的门扇开法、抽面和开放格记录，可并选。","optionCodes":["FC-设备托盘","FC-独立格门","FC-独立抽拉层","FC-检修面"]},"C":{"description":"查看拉手、锁位、柜间连接和侧板开孔，区分装饰分缝。","optionCodes":["FC-设备卡槽","FC-走线孔","FC-侧把手","FC-通风孔","FC-推手"]},"D":{"description":"从底沿判断脚轮、调平脚、踢脚或悬挂支承。","optionCodes":["FC-可锁脚轮","FC-四脚轮","FC-带轮","FC-脚轮框架","FC-定向轮配万向轮","FC-重型脚轮"]},"F":{"description":"按实装机构及型号确认锁具、层板、供电与防护能力。","optionCodes":["FC-供电","FC-充电","FC-通风","FC-门锁","FC-移动","FC-锁止"]}}'::jsonb, '将推手和轮组计入车宽，分别校验充电停放点、拔线后的转弯范围及开门区。', '设备充电柜／充电推车', '{"A":{"description":"窄柜、宽柜、低推车、多柜组合。 复核。加单列窄柜、宽高柜、低柜和插接模块组。壁装、落地和滚动由 D 表达，外部充电盘关联车体或柜体。","maxSelections":1,"optionCodes":["FC-柜式","FC-推车式","FC-连排格仓","FC-墙挂箱体"]},"B":{"description":"分格、内层板、带门、滑出托盘。 复核。分开独立抽盘、固定分格、可取设备箱、双门和服务开口。","optionCodes":["FC-设备托盘","FC-分格门","FC-独立抽拉层","FC-检修面"]},"C":{"description":"单侧或双侧开启、服务仓、推手。 复核。加后侧电源仓、前门、侧推手、空气通道与附加线位。","optionCodes":["FC-设备卡槽","FC-走线孔","FC-侧把手","FC-通风孔"]},"D":{"description":"固定落地、调平脚、锁止脚轮。 复核。落地、调平脚、锁止脚轮、壁装，转向范围按满载尺寸。","optionCodes":["FC-可锁脚轮","FC-箱式落地","FC-墙面固定","FC-底架架高"]},"E":{"description":"涂层钢、塑料、层压板。 复核。钢壳、层板、设备内衬、电源及保护罩分开记录。","optionCodes":[]},"F":{"description":"充电、线缆管理、通风、分格锁、资产管理。 复核。加定时/分区充电、槽位指示、机械锁、线缆整理、资产登记和检修权限。","optionCodes":["FC-供电","FC-充电","FC-通风","FC-门锁","FC-移动"]}}'::jsonb, '保存推手、线缆侧、开门外廓与维修净空，区分壁挂、固定柜和移动柜。 记录开门、拉盘、插座面、电缆出口、推手突出和通风区。区分移动与停用规格。 ·', 'f8082d2410d94692dbdeff2a91959cc0', 'd679fd3f47351250129058fbe574c598'),
('MAIL_STORAGE', 'LOCKER', '个人投递储物柜', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"按个人格口排列选形。开放分拣格和分拣台只用于与个人投递柜配套的一体组合。","maxSelections":1,"optionCodes":["OF-并列格仓","OF-高低组合","OF-长条分拣台","OF-单列柜"]},"B":{"description":"按开口方向、分格和列端封板判定，分清取放面与标签面。","optionCodes":["OF-开放分拣格","OF-独立格门","OF-投递面","OF-连体台面"]},"C":{"description":"检查列间接口、层板挂点、投递口和标记槽。","optionCodes":["OF-投递槽口","OF-铭牌槽","OF-并柜接口","OF-靠墙封板","OF-柜门铰链"]},"D":{"description":"查架列底部承重和定位方式，区分地轨与普通地脚。","optionCodes":["OF-踢脚内收","OF-箱式落地","OF-脚轮框架","OF-墙面固定"]},"F":{"description":"层板变位看挂孔，整列移位看驱动机构，编号与门锁单记。","optionCodes":["OF-门锁","OF-编号","OF-扫描接入","OF-独立检修","OF-机械锁","OF-电子锁"]}}'::jsonb, '标投递侧、取件侧、开门范围和终端突出量，分别预留操作和等候位置。', '邮包柜／分拣柜', '{"A":{"description":"单列、矩阵格、多段组合、附终端模块。 复核。加独立终端配扩展柜、纵列小格、横向格墙、开放分拣台、大件余量组。","maxSelections":1,"optionCodes":["OF-并列格仓","OF-高低组合","OF-长条分拣台","OF-单列柜"]},"B":{"description":"大小混合格门、开放分拣格、投递口。 复核。区分开放分类格、投递窄口、不同尺寸柜格、独立快递退件面。","optionCodes":["OF-开放分拣格","OF-独立格门","OF-投递面","OF-连体台面"]},"C":{"description":"终端侧箱、并柜连接、大件单元、收件台。 复核。加终端侧位、扩展端口、门侧铰、网电接入和柜体安装接边。","optionCodes":["OF-投递槽口","OF-铭牌槽","OF-并柜接口","OF-靠墙封板"]},"D":{"description":"踢脚、底框、固定式。 复核。加踢脚定位、靠墙固定、并列地脚、门廊安装适应性。","optionCodes":["OF-踢脚内收","OF-箱式落地","OF-脚轮框架","OF-墙面固定"]},"E":{"description":"涂层钢、板材、复合饰板。 复核。柜面涂层、玻璃/面板、终端壳与柜架分别记录。","optionCodes":[]},"F":{"description":"电子取件、投递标识、锁、格位管理。 复核。加包裹登记、电子取件、格位分配、挂失锁定、柜门回弹与维护模式。","optionCodes":["OF-门锁","OF-编号","OF-扫描接入","OF-独立检修"]}}'::jsonb, '保存逐门开启、收件端方向与等候区。开放分拣格与上锁包裹格可独立配置。 保存开门方向、投递操作侧、扫码终端凸出和取件等候范围。格位大小加维度而非仅总格数。 ·', '37412198de31e4dc57e1d5535392fc77', '16e9305cf96f126b7d71ebbfa6b49865'),
('MAIL_STORAGE', 'OPEN_SHELVING_UNIT', '开放分拣层架', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"仅用于开口分格的分拣架，先看格仓是否并排，再看架体高低差。","maxSelections":1,"optionCodes":["FC-开放架","FC-单列柜","FC-高低组合","FC-并列格仓","FC-长条分拣台"]},"B":{"description":"按开口方向、分格和列端封板判定，分清取放面与标签面。","optionCodes":["FC-开放分拣格","FC-开放层板","FC-连体台面"]},"C":{"description":"检查列间接口、层板挂点、投递口和标记槽。","optionCodes":["FC-铭牌槽","FC-并柜接口","FC-层板挂点","FC-壁面固定"]},"D":{"description":"查架列底部承重和定位方式，区分地轨与普通地脚。","optionCodes":["FC-可调地脚","FC-箱式落地","FC-共享底框","FC-金属支脚","FC-墙面固定","FC-旋转底座"]},"F":{"description":"层板变位看挂孔，整列移位看驱动机构，编号与门锁单记。","optionCodes":["FC-可调层板","FC-编号"]}}'::jsonb, '按格口朝向、净宽和有效深度核对分拣操作面，双面架两侧分别预留站位。', '邮包柜／分拣柜', '{"A":{"description":"单列、矩阵格、多段组合、附终端模块。 复核。加独立终端配扩展柜、纵列小格、横向格墙、开放分拣台、大件余量组。","maxSelections":1,"optionCodes":["FC-并列格仓","FC-高低组合","FC-长条分拣台","FC-单列柜"]},"B":{"description":"大小混合格门、开放分拣格、投递口。 复核。区分开放分类格、投递窄口、不同尺寸柜格、独立快递退件面。","optionCodes":["FC-开放分拣格","FC-独立格门","FC-投递面","FC-连体台面"]},"C":{"description":"终端侧箱、并柜连接、大件单元、收件台。 复核。加终端侧位、扩展端口、门侧铰、网电接入和柜体安装接边。","optionCodes":["FC-投递槽口","FC-铭牌槽","FC-并柜接口","FC-靠墙封板"]},"D":{"description":"踢脚、底框、固定式。 复核。加踢脚定位、靠墙固定、并列地脚、门廊安装适应性。","optionCodes":["FC-踢脚内收","FC-箱式落地","FC-脚轮框架","FC-墙面固定"]},"E":{"description":"涂层钢、板材、复合饰板。 复核。柜面涂层、玻璃/面板、终端壳与柜架分别记录。","optionCodes":[]},"F":{"description":"电子取件、投递标识、锁、格位管理。 复核。加包裹登记、电子取件、格位分配、挂失锁定、柜门回弹与维护模式。","optionCodes":["FC-门锁","FC-编号","FC-扫描接入","FC-独立检修"]}}'::jsonb, '保存逐门开启、收件端方向与等候区。开放分拣格与上锁包裹格可独立配置。 保存开门方向、投递操作侧、扫码终端凸出和取件等候范围。格位大小加维度而非仅总格数。 ·', '235cbe13b1c4df10c34c37a38485f7f7', '190a0504a37a8a88677a511c4d5288c9'),
('FLOOR_PARTITION', 'FIXED_SCREEN', '固定屏风', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"以固定安装后的屏片走向判形。墙端、顶面或地面应有固定依据，不按移动底脚归类。","maxSelections":1,"optionCodes":["PD-直线","PD-L形","PD-U形","PD-圆弧围合","PD-起伏形","PD-单片直立","PD-异形/其他","PD-弧形围合","PD-架体隔断","PD-模块拼接"]},"B":{"description":"看固定屏面是实体、透明、格栅或复合面。","optionCodes":["PD-单片屏面","PD-复合屏面","PD-透明屏面","PD-吸声包面","PD-PET吸声毡","PD-单玻","PD-双面饰板","PD-可写面","PD-声学吸音面","PD-实体板","PD-封闭板面","PD-布艺软包","PD-开放置物架","PD-异形/其他","PD-格栅","PD-格栅和镂空复合","PD-混合拼接","PD-玻璃","PD-玻璃板片","PD-织物包面","PD-藤编/绳编","PD-镂空花格"]},"C":{"description":"核对墙端、转角和拼接点，单片无需推断连接件。","optionCodes":["PD-T接","PD-L接","PD-磁吸","PD-壁侧接头","PD-异形/其他","PD-插接模块","PD-无连接单片","PD-金属连接杆","PD-隐藏连接"]},"D":{"description":"按固定安装节点判断墙面、顶地或框架支撑。带轮可独立移动的屏风另选移动落地屏风。","optionCodes":["PD-墙面固定","PD-吊顶悬挂","PD-异形/其他","PD-无明显底座","PD-金属框架脚","PD-顶天立地"]},"F":{"description":"记录书写、置物等实际用途。仅凭包布不能判定吸声。","optionCodes":["PD-书写","PD-吸声","PD-异形/其他","PD-挂衣","PD-收纳","PD-无功能","PD-灯光","PD-白板/展示","PD-绿植组合","PD-置物/书架"]}}'::jsonb, '按安装线定位各屏片，计入固定底脚、墙端连接和端头突出。', '落地隔断 / 屏风', '{"A":{"description":"直线、L 形、多折、弧形。 复核。加 T/L 直立组、弧端、折叠多联、带低柜和花箱分隔，总成按使用时轨迹。","maxSelections":1,"optionCodes":["PD-直线","PD-L形","PD-U形","PD-折叠串片","PD-圆弧围合"]},"B":{"description":"透明、半透、织物软包、实面、格栅。 复核。加软硬双面、布面、白板面、展示玻璃和下部收纳格。","optionCodes":["PD-单片屏面","PD-复合屏面","PD-透明屏面","PD-吸声包面"]},"C":{"description":"直连、T 接、转角、磁吸边、端部联接。 复核。加磁吸直/角接、移动脚屏连接、快拆、配件导槽和端部连接码。","optionCodes":["PD-T接","PD-L接","PD-磁吸","PD-片间铰链","PD-壁侧接头"]},"D":{"description":"圆盘、T 底、脚轮、轨道、固定连接。 复核。加独立配重脚、互插底脚、T 脚、拖动轮、锁轮或固定地脚。","optionCodes":["PD-配重盘","PD-T形脚","PD-滚轮底座","PD-墙面固定"]},"E":{"description":"玻璃、织物、毛毡、木、金属。 复核。屏板面材、填充证据、框架、脚架和轮片分别记录。","optionCodes":[]},"F":{"description":"白板、收纳配件、可移动、声学功能。 复核。加切换为展示面、滚动固定、互联、单面或双面书写、隔声辅助配置。","optionCodes":["PD-移动","PD-折叠","PD-重组","PD-书写","PD-吸声"]}}'::jsonb, '记录实际厚度、脚座外伸、轨道行程。声学表现须有依据。 落地脚座经常超出可见屏面，模板需存脚座真实宽深。移动屏易与轨道隔墙混淆，使用安装证据消歧。 ·', '65082a95463b2278d94782bc33f18de2', 'ca528f11a54d7c52721ed968ce4285f4'),
('FLOOR_PARTITION', 'FOLDING_SCREEN', '独立折屏', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"看屏片展开时的分隔线。连接节点与承重脚不替代平面形状。","maxSelections":1,"optionCodes":["PD-直线","PD-L形","PD-U形","PD-折叠串片","PD-圆弧围合","PD-起伏形","PD-双片折屏","PD-三片折屏","PD-多片折屏"]},"B":{"description":"分辨屏面拼层与透明区，吸声性能以规格为准。","optionCodes":["PD-单片屏面","PD-复合屏面","PD-透明屏面","PD-吸声包面","PD-格栅","PD-镂空花格","PD-藤编/绳编","PD-布艺软包","PD-织物包面","PD-实体板","PD-混合拼接"]},"C":{"description":"看相邻屏片、转角及墙端如何连接，标明铰接或滑移接口。","optionCodes":["PD-L接","PD-磁吸","PD-片间铰链","PD-壁侧接头","PD-转轴连接","PD-隐藏连接","PD-金属连接杆"]},"D":{"description":"沿屏体核对底脚、脚轮、墙轨或吊轨，区分承重与导向。","optionCodes":["PD-配重盘","PD-T形脚","PD-脚轮移动","PD-落地宽脚","PD-金属框架脚","PD-无明显底座"]},"F":{"description":"观察收合或移动轨迹，分清平移、折叠和侧向收拢。","optionCodes":["PD-可移动","PD-可折叠","PD-重组","PD-书写","PD-吸声","PD-置物/书架"]}}'::jsonb, '按每扇宽度和铰轴定位，分别记录展开、折起和折叠过程占用的范围。', '落地隔断 / 屏风', '{"A":{"description":"直线、L 形、多折、弧形。 复核。加 T/L 直立组、弧端、折叠多联、带低柜和花箱分隔，总成按使用时轨迹。","maxSelections":1,"optionCodes":["PD-直线","PD-L形","PD-U形","PD-折叠串片","PD-圆弧围合"]},"B":{"description":"透明、半透、织物软包、实面、格栅。 复核。加软硬双面、布面、白板面、展示玻璃和下部收纳格。","optionCodes":["PD-单片屏面","PD-复合屏面","PD-透明屏面","PD-吸声包面"]},"C":{"description":"直连、T 接、转角、磁吸边、端部联接。 复核。加磁吸直/角接、移动脚屏连接、快拆、配件导槽和端部连接码。","optionCodes":["PD-T接","PD-L接","PD-磁吸","PD-片间铰链","PD-壁侧接头"]},"D":{"description":"圆盘、T 底、脚轮、轨道、固定连接。 复核。加独立配重脚、互插底脚、T 脚、拖动轮、锁轮或固定地脚。","optionCodes":["PD-配重盘","PD-T形脚","PD-滚轮底座","PD-墙面固定"]},"E":{"description":"玻璃、织物、毛毡、木、金属。 复核。屏板面材、填充证据、框架、脚架和轮片分别记录。","optionCodes":[]},"F":{"description":"白板、收纳配件、可移动、声学功能。 复核。加切换为展示面、滚动固定、互联、单面或双面书写、隔声辅助配置。","optionCodes":["PD-移动","PD-折叠","PD-重组","PD-书写","PD-吸声"]}}'::jsonb, '记录实际厚度、脚座外伸、轨道行程。声学表现须有依据。 落地脚座经常超出可见屏面，模板需存脚座真实宽深。移动屏易与轨道隔墙混淆，使用安装证据消歧。 ·', '27eda48e770657270cfa67c45052a628', '1ce3ede715894611323acdbfbaff2d7f'),
('FLOOR_PARTITION', 'SLIDING_PARTITION', '滑动隔断', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"确认板片沿轨道移动，区分直行、转弯及弧形路径。","maxSelections":1,"optionCodes":["PD-直线","PD-L形","PD-U形","PD-圆弧围合","PD-起伏形","PD-滑动隔断","PD-单片直立"]},"B":{"description":"分辨屏面拼层与透明区，吸声性能以规格为准。","optionCodes":["PD-单片屏面","PD-复合屏面","PD-透明屏面","PD-吸声包面","PD-实体板","PD-玻璃","PD-格栅","PD-织物包面","PD-混合拼接"]},"C":{"description":"看相邻屏片、转角及墙端如何连接，标明铰接或滑移接口。","optionCodes":["PD-T接","PD-L接","PD-磁吸","PD-片间铰链","PD-壁侧接头","PD-轨道连接","PD-套轨","PD-轨道侧仓","PD-隐藏连接"]},"D":{"description":"沿屏体核对底脚、脚轮、墙轨或吊轨，区分承重与导向。","optionCodes":["PD-壁面轨道","PD-地轨滑动","PD-顶轨吊挂","PD-地面导轨","PD-顶地轨道"]},"F":{"description":"观察收合或移动轨迹，分清平移、折叠和侧向收拢。","optionCodes":["PD-重组","PD-书写","PD-吸声","PD-滑移","PD-侧向收拢","PD-居中收拢"]}}'::jsonb, '标轨道中线、滑移距离及叠片后的总厚度，核实收起后的通道宽度。', '落地隔断 / 屏风', '{"A":{"description":"直线、L 形、多折、弧形。 复核。加 T/L 直立组、弧端、折叠多联、带低柜和花箱分隔，总成按使用时轨迹。","maxSelections":1,"optionCodes":["PD-直线","PD-L形","PD-U形","PD-折叠串片","PD-圆弧围合"]},"B":{"description":"透明、半透、织物软包、实面、格栅。 复核。加软硬双面、布面、白板面、展示玻璃和下部收纳格。","optionCodes":["PD-单片屏面","PD-复合屏面","PD-透明屏面","PD-吸声包面"]},"C":{"description":"直连、T 接、转角、磁吸边、端部联接。 复核。加磁吸直/角接、移动脚屏连接、快拆、配件导槽和端部连接码。","optionCodes":["PD-T接","PD-L接","PD-磁吸","PD-片间铰链","PD-壁侧接头"]},"D":{"description":"圆盘、T 底、脚轮、轨道、固定连接。 复核。加独立配重脚、互插底脚、T 脚、拖动轮、锁轮或固定地脚。","optionCodes":["PD-配重盘","PD-T形脚","PD-滚轮底座","PD-墙面固定"]},"E":{"description":"玻璃、织物、毛毡、木、金属。 复核。屏板面材、填充证据、框架、脚架和轮片分别记录。","optionCodes":[]},"F":{"description":"白板、收纳配件、可移动、声学功能。 复核。加切换为展示面、滚动固定、互联、单面或双面书写、隔声辅助配置。","optionCodes":["PD-移动","PD-折叠","PD-重组","PD-书写","PD-吸声"]}}'::jsonb, '记录实际厚度、脚座外伸、轨道行程。声学表现须有依据。 落地脚座经常超出可见屏面，模板需存脚座真实宽深。移动屏易与轨道隔墙混淆，使用安装证据消歧。 ·', '8f8008ff8f3372cf3e812af9a73c7182', 'f0d1e14c88a4f2fd6151c8153feff32a'),
('FLOOR_PARTITION', 'ACOUSTIC_PARTITION', '声学隔断', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"核对声学处理和屏体实际走向。吸声需要资料佐证，固定或可移动按实装选择。","maxSelections":1,"optionCodes":["PD-直线","PD-L形","PD-U形","PD-折叠串片","PD-圆弧围合","PD-起伏形","PD-三片折屏","PD-单片直立","PD-双片折屏","PD-多片折屏","PD-异形/其他","PD-弧形围合","PD-悬挂隔断","PD-折线轨组","PD-曲线轨组","PD-架体隔断","PD-模块拼接","PD-滑动隔断","PD-直轨组"]},"B":{"description":"分辨屏面拼层与透明区，吸声性能以规格为准。","optionCodes":["PD-单片屏面","PD-复合屏面","PD-透明屏面","PD-吸声包面","PD-PET吸声毡","PD-单玻","PD-双面饰板","PD-可写面","PD-声学吸音面","PD-实体板","PD-封闭板面","PD-布艺软包","PD-带门板片","PD-开放置物架","PD-异形/其他","PD-格栅","PD-格栅和镂空复合","PD-混合拼接","PD-玻璃","PD-玻璃板片","PD-织物包面","PD-藤编/绳编","PD-镂空花格"]},"C":{"description":"看相邻屏片、转角及墙端如何连接，标明铰接或滑移接口。","optionCodes":["PD-T接","PD-L接","PD-磁吸","PD-片间铰链","PD-壁侧接头","PD-中线铰接","PD-偏心铰接","PD-墙端锁扣","PD-套轨","PD-异形/其他","PD-插接模块","PD-无连接单片","PD-端片回转","PD-绳索/吊线连接","PD-轨道侧仓","PD-轨道连接","PD-转弯接头","PD-转轴连接","PD-金属连接杆","PD-隐藏连接","PD-顶地双导向"]},"D":{"description":"沿屏体核对底脚、脚轮、墙轨或吊轨，区分承重与导向。","optionCodes":["PD-配重盘","PD-T形脚","PD-脚轮移动","PD-墙面固定","PD-壁面轨道","PD-侧仓内藏","PD-内嵌收纳区","PD-吊顶悬挂","PD-地轨滑动","PD-地面导轨","PD-异形/其他","PD-无明显底座","PD-脚轮并排底脚","PD-落地宽脚","PD-金属框架脚","PD-顶地轨道","PD-顶天立地","PD-顶轨侧收","PD-顶轨吊挂"]},"F":{"description":"观察收合或移动轨迹，分清平移、折叠和侧向收拢。","optionCodes":["PD-可移动","PD-可折叠","PD-重组","PD-书写","PD-吸声","PD-侧向收拢","PD-侧堆叠","PD-单侧收拢","PD-双侧收拢","PD-叠放点转换","PD-密封锁紧","PD-居中收拢","PD-异形/其他","PD-成对滑动","PD-挂衣","PD-收纳","PD-滑移","PD-灯光","PD-白板/展示","PD-绿植组合","PD-置物/书架"]}}'::jsonb, '按屏体厚度和脚座外伸确定占地，保留拼接角度。吸声指标查对应型号。', '落地隔断 / 屏风', '{"A":{"description":"直线、L 形、多折、弧形。 复核。加 T/L 直立组、弧端、折叠多联、带低柜和花箱分隔，总成按使用时轨迹。","maxSelections":1,"optionCodes":["PD-直线","PD-L形","PD-U形","PD-折叠串片","PD-圆弧围合"]},"B":{"description":"透明、半透、织物软包、实面、格栅。 复核。加软硬双面、布面、白板面、展示玻璃和下部收纳格。","optionCodes":["PD-单片屏面","PD-复合屏面","PD-透明屏面","PD-吸声包面"]},"C":{"description":"直连、T 接、转角、磁吸边、端部联接。 复核。加磁吸直/角接、移动脚屏连接、快拆、配件导槽和端部连接码。","optionCodes":["PD-T接","PD-L接","PD-磁吸","PD-片间铰链","PD-壁侧接头"]},"D":{"description":"圆盘、T 底、脚轮、轨道、固定连接。 复核。加独立配重脚、互插底脚、T 脚、拖动轮、锁轮或固定地脚。","optionCodes":["PD-配重盘","PD-T形脚","PD-滚轮底座","PD-墙面固定"]},"E":{"description":"玻璃、织物、毛毡、木、金属。 复核。屏板面材、填充证据、框架、脚架和轮片分别记录。","optionCodes":[]},"F":{"description":"白板、收纳配件、可移动、声学功能。 复核。加切换为展示面、滚动固定、互联、单面或双面书写、隔声辅助配置。","optionCodes":["PD-移动","PD-折叠","PD-重组","PD-书写","PD-吸声"]}}'::jsonb, '记录实际厚度、脚座外伸、轨道行程。声学表现须有依据。 落地脚座经常超出可见屏面，模板需存脚座真实宽深。移动屏易与轨道隔墙混淆，使用安装证据消歧。 ·', '113e9501d488a56df54c2cb203a38110', '88edb12cc8b428c4598cced373696c55'),
('FLOOR_PARTITION', 'MOBILE_SCREEN', '移动落地屏风', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"按移动屏展开时的外廓选形，确认底脚能独立移位，墙面轨道不算落地移动。","maxSelections":1,"optionCodes":["PD-直线","PD-L形","PD-U形","PD-折叠串片","PD-圆弧围合","PD-起伏形","PD-三片折屏","PD-单片直立","PD-双片折屏","PD-多片折屏","PD-异形/其他","PD-弧形围合","PD-架体隔断","PD-模块拼接"]},"B":{"description":"区分屏面和置物架，透明区与软包面可分开记录。","optionCodes":["PD-单片屏面","PD-复合屏面","PD-透明屏面","PD-吸声包面","PD-PET吸声毡","PD-单玻","PD-双面饰板","PD-可写面","PD-声学吸音面","PD-实体板","PD-封闭板面","PD-布艺软包","PD-开放置物架","PD-异形/其他","PD-格栅","PD-格栅和镂空复合","PD-混合拼接","PD-玻璃","PD-玻璃板片","PD-织物包面","PD-藤编/绳编","PD-镂空花格"]},"C":{"description":"检查屏片间是否有铰链、磁吸或插接件。","optionCodes":["PD-T接","PD-L接","PD-磁吸","PD-片间铰链","PD-中线铰接","PD-偏心铰接","PD-异形/其他","PD-插接模块","PD-无连接单片","PD-转轴连接","PD-金属连接杆","PD-隐藏连接"]},"D":{"description":"看独立支脚及脚轮，区分整屏移动与沿固定轨道滑移。","optionCodes":["PD-配重盘","PD-T形脚","PD-脚轮移动","PD-异形/其他","PD-脚轮并排底脚","PD-落地宽脚","PD-金属框架脚"]},"F":{"description":"可移动不等于可折叠，按连接件和实际动作判断。","optionCodes":["PD-可移动","PD-可折叠","PD-重组","PD-书写","PD-吸声","PD-异形/其他","PD-挂衣","PD-收纳","PD-灯光","PD-白板/展示","PD-绿植组合","PD-置物/书架"]}}'::jsonb, '以脚轮和底座最大外伸计占地，核对移动、转弯和停放空间。', '落地隔断 / 屏风', '{"A":{"description":"直线、L 形、多折、弧形。 复核。加 T/L 直立组、弧端、折叠多联、带低柜和花箱分隔，总成按使用时轨迹。","maxSelections":1,"optionCodes":["PD-直线","PD-L形","PD-U形","PD-折叠串片","PD-圆弧围合"]},"B":{"description":"透明、半透、织物软包、实面、格栅。 复核。加软硬双面、布面、白板面、展示玻璃和下部收纳格。","optionCodes":["PD-单片屏面","PD-复合屏面","PD-透明屏面","PD-吸声包面"]},"C":{"description":"直连、T 接、转角、磁吸边、端部联接。 复核。加磁吸直/角接、移动脚屏连接、快拆、配件导槽和端部连接码。","optionCodes":["PD-T接","PD-L接","PD-磁吸","PD-片间铰链","PD-壁侧接头"]},"D":{"description":"圆盘、T 底、脚轮、轨道、固定连接。 复核。加独立配重脚、互插底脚、T 脚、拖动轮、锁轮或固定地脚。","optionCodes":["PD-配重盘","PD-T形脚","PD-滚轮底座","PD-墙面固定"]},"E":{"description":"玻璃、织物、毛毡、木、金属。 复核。屏板面材、填充证据、框架、脚架和轮片分别记录。","optionCodes":[]},"F":{"description":"白板、收纳配件、可移动、声学功能。 复核。加切换为展示面、滚动固定、互联、单面或双面书写、隔声辅助配置。","optionCodes":["PD-移动","PD-折叠","PD-重组","PD-书写","PD-吸声"]}}'::jsonb, '记录实际厚度、脚座外伸、轨道行程。声学表现须有依据。 落地脚座经常超出可见屏面，模板需存脚座真实宽深。移动屏易与轨道隔墙混淆，使用安装证据消歧。 ·', '4f74ee677eadc864269484484cf7d9cc', '9a81b59e12baba11980892af943b5c69'),
('ACOUSTIC_POD', 'ACOUSTIC_POD', '静音舱 / 电话亭 / 会议舱', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"按舱体外角、长宽比例和是否并舱选形，人数与声学性能须查资料。","maxSelections":1,"optionCodes":["OF-单体方舱","OF-圆角舱","OF-长条舱","OF-并舱组合","OF-长方舱"]},"B":{"description":"看门扇、固定墙面和内部操作面，分清玻璃门与透明侧壁。","optionCodes":["OF-玻璃舱门","OF-半透墙面","OF-双面透视","OF-内置工作面"]},"C":{"description":"按门扇运动接口、检修口和拼舱接头分别记录。","optionCodes":["OF-单扇门铰","OF-移门接口","OF-设备检修口","OF-拼舱接头"]},"D":{"description":"核对舱底着地、调平、移动和锚固构件。","optionCodes":["OF-箱式落地","OF-可调地脚","OF-隐藏脚轮","OF-地面锚固"]},"F":{"description":"查通风口、灯具、插座及占用指示装置，不凭封闭外壳判断性能。","optionCodes":["OF-通风","OF-供电","OF-照明","OF-占用指示","OF-门锁","OF-理线","OF-设备检修"]}}'::jsonb, '按舱体外尺寸画占地，记录门轴、开门角度、走线位置及顶部和背部检修净空。舱内净面积另查尺寸图。', '静音舱 / 电话亭 / 会议舱', '{"A":{"description":"直角矩形、圆角矩形、异形面。 复核。加窄纵向、加宽矩形、转角圆边和连体组合舱。人数由型号容量另记。","maxSelections":1,"optionCodes":["OF-单体方舱","OF-圆角舱","OF-长条舱","OF-并舱组合"]},"B":{"description":"全玻璃面、半玻、封闭饰板。 复核。加玻璃门、带玻侧墙、硬壳封板和内部吸声面。","optionCodes":["OF-玻璃门","OF-半透墙面","OF-双面透视","OF-内置工作面"]},"C":{"description":"长边/短边门洞、并舱插接、设备预留口。 复核。加开门左右铰、入舱门槛、独立桌位、顶部电源或避让格栅。","optionCodes":["OF-单扇门铰","OF-移门接口","OF-设备检修口","OF-拼舱接头"]},"D":{"description":"落地底框、调平支脚、可拆滚轮。 复核。加可调支脚、可移动底托和地面定位，通风底座另存。","optionCodes":["OF-落地箱体","OF-可调地脚","OF-内藏脚轮","OF-地面锚固"]},"E":{"description":"玻璃、金属、层压板、织物或吸声毡。 复核。钢/铝框、玻璃、内部吸声织物或板材与独立家具分部件记录。","optionCodes":[]},"F":{"description":"通风、照明、电源、内置桌/凳、传感。 复核。加通风运行模式、照明、感应、供电、预约及舱内家具。声学参数须为型号实证。","optionCodes":["OF-通风","OF-供电","OF-照明","OF-占用指示","OF-门锁"]}}'::jsonb, '保存外廓、门向与开启、安装/检修净空。静音性能按型号资料记录。 用外部尺寸、门开启角、缆位和上方/后侧检修区验位置；舱内净面积按规格。 ·', '7743003353563cfdc19a41f442e1052a', 'e37623b9fcc74d9038b2a44732d6721b'),
('COLLABORATION_BOARD', 'LECTERN', '讲台', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"按讲台是否自带落地台身区分台上式和落地式，讲稿面倾角另记。","maxSelections":1,"optionCodes":["OF-立式讲台","OF-台上讲台"]},"B":{"description":"区分可书写板面、显示面和放置讲稿的操作台面。","optionCodes":["OF-倾斜讲稿面","OF-开放托面","OF-翻转板"]},"C":{"description":"检查侧翼转轴、搁槽及设备接口。","optionCodes":["OF-挂笔槽","OF-托盘","OF-线缆接口"]},"D":{"description":"看落地底架、脚轮、壁面挂点或依托的桌面。","optionCodes":["OF-可锁脚轮","OF-箱式落地","OF-双柱架","OF-台面底座","OF-隐藏脚轮"]},"F":{"description":"按机构确认翻面和调节，电子功能须有设备或资料证据。","optionCodes":["OF-移动","OF-升降","OF-供电","OF-照明","OF-理线","OF-储物","OF-线盒","OF-书报架"]}}'::jsonb, '落地讲台核对操作侧站位、底座宽深及线缆出口。台上讲台以宿主台面定位。', '协作白板 / 移动展示架 / 讲台', '{"A":{"description":"直线、双翼、折叠、斜面讲台。 复核。分独立直板、双翼板、翻转中轴板、移动媒体架、斜面讲台。组合柜有收纳底座。","maxSelections":1,"optionCodes":["OF-单片竖面","OF-独立面板","OF-立式讲台","OF-台上讲台"]},"B":{"description":"单/双面板、磁吸面、白板面、显示屏挂面、讲台台面。 复核。加单双面书写、白板/屏幕可换面、软木针插面和讲台挡笔边。","optionCodes":["OF-双面白板","OF-倾斜讲稿面","OF-开放托面","OF-翻转板"]},"C":{"description":"侧翼、托盘、磁吸并联、挂件接口。 复核。加磁吸端、托盘、边缘夹件、笔槽、侧翼和多媒体接口。","optionCodes":["OF-多板横接","OF-挂笔槽","OF-托盘","OF-线缆接口"]},"D":{"description":"A 架、T 脚、箱式底座、带锁脚轮、墙装。 复核。A 框、T 脚、锁止轮、后墙固定、旋转中轴和配重底座。","optionCodes":["OF-可锁脚轮","OF-箱式落地","OF-双柱架","OF-台面底座"]},"E":{"description":"搪瓷板、玻璃、金属、板材。 复核。板面玻璃/搪瓷、软板、金属框、讲台台面和漆层分开。","optionCodes":[]},"F":{"description":"翻转、移动、收纳、供电、屏幕升降。 复核。加双面翻转、转动锁、移动并联、媒体通电、升高、收纳和投影配置。","optionCodes":["OF-可擦写","OF-磁吸","OF-旋转","OF-升降","OF-供电"]}}'::jsonb, '墙装记录安装面与凸出，落地款记录脚轮外廓。折叠与展开分别表达。 · 验轮脚和下柜外廓，翻面时按角度扫掠。墙挂型号用墙体锚点和突出量。 ·', '53424d776f585cb9b31edc52f3f7c30f', '1007728ed35d3b3e9b62eb10cb381e51'),
('COLLABORATION_BOARD', 'COLLABORATION_BOARD', '协作白板', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"看展开后的板面数量及侧翼位置。两面可写不等于两翼。","maxSelections":1,"optionCodes":["OF-单片竖面","OF-双翼板"]},"B":{"description":"区分可书写板面、显示面和放置讲稿的操作台面。","optionCodes":["OF-双面白板","OF-可写面","OF-翻转板"]},"C":{"description":"检查侧翼转轴、搁槽及设备接口。","optionCodes":["OF-多板横接","OF-挂笔槽","OF-托盘"]},"D":{"description":"看落地底架、脚轮、壁面挂点或依托的桌面。","optionCodes":["OF-可锁脚轮","OF-双柱架","OF-固定立柱","OF-墙面固定","OF-隐藏脚轮","OF-配重底盘"]},"F":{"description":"按机构确认翻面和调节，电子功能须有设备或资料证据。","optionCodes":["OF-可擦写","OF-磁吸","OF-旋转","OF-升降","OF-移动"]}}'::jsonb, '墙挂板标安装位置和突出量，落地板标脚轮外沿，翻面款检查板面旋转范围。', '协作白板 / 移动展示架 / 讲台', '{"A":{"description":"直线、双翼、折叠、斜面讲台。 复核。分独立直板、双翼板、翻转中轴板、移动媒体架、斜面讲台。组合柜有收纳底座。","maxSelections":1,"optionCodes":["OF-单片竖面","OF-独立面板","OF-立式讲台","OF-台上讲台"]},"B":{"description":"单/双面板、磁吸面、白板面、显示屏挂面、讲台台面。 复核。加单双面书写、白板/屏幕可换面、软木针插面和讲台挡笔边。","optionCodes":["OF-双面白板","OF-倾斜讲稿面","OF-开放托面","OF-翻转板"]},"C":{"description":"侧翼、托盘、磁吸并联、挂件接口。 复核。加磁吸端、托盘、边缘夹件、笔槽、侧翼和多媒体接口。","optionCodes":["OF-多板横接","OF-挂笔槽","OF-托盘","OF-线缆接口"]},"D":{"description":"A 架、T 脚、箱式底座、带锁脚轮、墙装。 复核。A 框、T 脚、锁止轮、后墙固定、旋转中轴和配重底座。","optionCodes":["OF-可锁脚轮","OF-箱式落地","OF-双柱架","OF-台面底座"]},"E":{"description":"搪瓷板、玻璃、金属、板材。 复核。板面玻璃/搪瓷、软板、金属框、讲台台面和漆层分开。","optionCodes":[]},"F":{"description":"翻转、移动、收纳、供电、屏幕升降。 复核。加双面翻转、转动锁、移动并联、媒体通电、升高、收纳和投影配置。","optionCodes":["OF-可擦写","OF-磁吸","OF-旋转","OF-升降","OF-供电"]}}'::jsonb, '墙装记录安装面与凸出，落地款记录脚轮外廓。折叠与展开分别表达。 · 验轮脚和下柜外廓，翻面时按角度扫掠。墙挂型号用墙体锚点和突出量。 ·', 'd850585c35e9f92313cc90a13cc8e950', 'b8d300fe8e8a443858c08031c719ecdd'),
('MEDIA_CART', 'MEDIA_CART', '移动显示设备架', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"观察屏体支点是单柱、双柱门架还是带柜底架。双屏并排不等于双面显示。","maxSelections":1,"optionCodes":["OF-立柱式","OF-柜载式","OF-门架式","OF-双面显示架","OF-推车式"]},"B":{"description":"看承放平台、托盘、设备挂面或封闭箱面。","optionCodes":["OF-显示安装面","OF-设备托面","OF-检修开口","OF-投影面"]},"C":{"description":"核对把手、挡边、设备接件及随车附件。","optionCodes":["OF-设备孔板","OF-显示器挂接","OF-外接推手","OF-设备槽"]},"D":{"description":"看底架跨度、脚轮支点及固定支脚。","optionCodes":["OF-可锁脚轮","OF-配重底盘","OF-隐藏脚轮","OF-脚轮框架"]},"F":{"description":"核实移动制动、设备调节与线缆功能，按实际配置选取。","optionCodes":["OF-移动","OF-升降","OF-俯仰","OF-旋转","OF-理线","OF-锁止","OF-供电"]}}'::jsonb, '按最大屏幕及支臂外伸核对升降和翻转空间，标轮脚外沿、线缆和检修侧。', '媒体设备柜／独立显示推车', '{"A":{"description":"矮矩形柜、单柱立架、双柱桥架、桌柜一体。 复核。加双屏横梁、立杆、矮柜带电视、龙门架、柜桌一体与独立终端两段。不能仅依屏数判类型。","maxSelections":1,"optionCodes":["OF-立柱式","OF-柜载式","OF-门架式","OF-双面显示架"]},"B":{"description":"带门、网孔面板、透明门、显示屏挂面。 复核。区分屏幕挂面、透明玻璃门、通风孔、滑出设备层板、端面操作屏。","optionCodes":["OF-显示安装面","OF-设备托面","OF-检修开口","OF-投影面"]},"C":{"description":"配套架、侧仓、推手、支臂、连桌端。 复核。加转接板、VESA 多孔位、设备后仓、可抽机架、安防附点和屏幕支臂。","optionCodes":["OF-设备孔板","OF-显示器挂接","OF-外接推手","OF-设备槽"]},"D":{"description":"固定底座、调平脚、锁止脚轮。 复核。加墙挂、落地调平、制动脚轮、内藏滚轮抽架、抗倾覆连接。","optionCodes":["OF-可锁脚轮","OF-配重底盘","OF-固定立柱","OF-落地柜体"]},"E":{"description":"涂层钢、板材、玻璃。 复核。框架钢/铝、柜板、透明面、脚轮护罩与走线件分别记录。","optionCodes":[]},"F":{"description":"线孔、散热、设备架、屏幕高度或角度调节。 复核。加直立/仰角、屏幕高度、散热、全拉检修、可换数位仓、电源与线缆管理。","optionCodes":["OF-移动","OF-升降","OF-俯仰","OF-旋转","OF-理线"]}}'::jsonb, '记录屏幕/支臂外伸、脚轮外廓，开门区和线缆及设备检修区分开。 验最宽显示器、翻转/升降和推行，设备柜需核对拆装与开门侧。 ·', '70f758782971b36c259d6da721f94ca8', '7bbe72876c0e593ba08bb3aac001e164'),
('MEDIA_CART', 'MOBILE_CART', '移动显示设备车', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"观察屏体支点是单柱、双柱门架还是带柜底架。双屏并排不等于双面显示。","maxSelections":1,"optionCodes":["FC-立柱式","FC-柜载式","FC-门架式","FC-双面显示架"]},"B":{"description":"看承放平台、托盘、设备挂面或封闭箱面。","optionCodes":["FC-显示安装面","FC-设备托面","FC-检修开口","FC-投影面"]},"C":{"description":"核对把手、挡边、设备接件及随车附件。","optionCodes":["FC-设备孔板","FC-显示器挂接","FC-外接推手","FC-设备槽","FC-推手","FC-侧把手"]},"D":{"description":"看底架跨度、脚轮支点及固定支脚。","optionCodes":["FC-可锁脚轮","FC-配重底盘","FC-四脚轮","FC-带轮","FC-脚轮框架","FC-定向轮配万向轮","FC-重型脚轮"]},"F":{"description":"核实移动制动、设备调节与线缆功能，按实际配置选取。","optionCodes":["FC-移动","FC-升降","FC-俯仰","FC-旋转","FC-理线","FC-锁止"]}}'::jsonb, '按满载后的外宽验推行通道，检查设备舱门、推手、线缆和停放点。', '媒体设备柜／独立显示推车', '{"A":{"description":"矮矩形柜、单柱立架、双柱桥架、桌柜一体。 复核。加双屏横梁、立杆、矮柜带电视、龙门架、柜桌一体与独立终端两段。不能仅依屏数判类型。","maxSelections":1,"optionCodes":["FC-立柱式","FC-柜载式","FC-门架式","FC-双面显示架"]},"B":{"description":"带门、网孔面板、透明门、显示屏挂面。 复核。区分屏幕挂面、透明玻璃门、通风孔、滑出设备层板、端面操作屏。","optionCodes":["FC-显示安装面","FC-设备托面","FC-检修开口","FC-投影面"]},"C":{"description":"配套架、侧仓、推手、支臂、连桌端。 复核。加转接板、VESA 多孔位、设备后仓、可抽机架、安防附点和屏幕支臂。","optionCodes":["FC-设备孔板","FC-显示器挂接","FC-外接推手","FC-设备槽"]},"D":{"description":"固定底座、调平脚、锁止脚轮。 复核。加墙挂、落地调平、制动脚轮、内藏滚轮抽架、抗倾覆连接。","optionCodes":["FC-可锁脚轮","FC-配重底盘","FC-固定立柱","FC-落地柜体"]},"E":{"description":"涂层钢、板材、玻璃。 复核。框架钢/铝、柜板、透明面、脚轮护罩与走线件分别记录。","optionCodes":[]},"F":{"description":"线孔、散热、设备架、屏幕高度或角度调节。 复核。加直立/仰角、屏幕高度、散热、全拉检修、可换数位仓、电源与线缆管理。","optionCodes":["FC-移动","FC-升降","FC-俯仰","FC-旋转","FC-理线"]}}'::jsonb, '记录屏幕/支臂外伸、脚轮外廓，开门区和线缆及设备检修区分开。 验最宽显示器、翻转/升降和推行，设备柜需核对拆装与开门侧。 ·', 'd34d657e8fb4965d538ed5efaa9ebb65', 'cd4615db7991eea3b4095ca7ab9e2e77'),
('PLANTER_PARTITION', 'PLANTER_PARTITION', '花箱隔断／可移动绿植盒', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"按花箱本体与转角连接后的轮廓判断，枝叶外伸另留空间。","maxSelections":1,"optionCodes":["OF-长条箱","OF-拐角箱","OF-高低组合","OF-独立模块"]},"B":{"description":"查看种植槽口和外侧围板，区分槽体与独立花盆。","optionCodes":["OF-开口箱体","OF-箱盖兼置物面","OF-透空格","OF-隔断组合面"]},"C":{"description":"检查衬盆、并箱扣件和侧部接口。","optionCodes":["OF-模块拼接","OF-装饰格栅","OF-排水接头","OF-花盆定位"]},"D":{"description":"识别箱底、调平脚或内藏轮组。","optionCodes":["OF-箱式落地","OF-可锁脚轮","OF-架空底脚","OF-配重底盘","OF-隐藏脚轮","OF-可调地脚"]},"F":{"description":"移动、储水及排水以轮组、内胆或规格为证。","optionCodes":["OF-分隔","OF-移动","OF-保水","OF-排水","OF-可换内胆"]}}'::jsonb, '按箱体与底座最大轮廓定位，枝叶外伸另标，预留更换内盆和维护空间。', '花箱隔断／可移动绿植盒', '{"A":{"description":"直线、转角、矮矩形、高柜花箱。 复核。加两级台、凳箱连体、L 形组合、上花下储和附高屏；大植株外伸独立存。","maxSelections":1,"optionCodes":["OF-长条箱","OF-拐角箱","OF-高低组合","OF-独立模块"]},"B":{"description":"敞口、封边、木条面、带屏板。 复核。区分上敞、封口饰边、透空条纹、可拆内箱、双层种植面。","optionCodes":["OF-开口箱体","OF-箱盖兼置物面","OF-透空格","OF-隔断组合面"]},"C":{"description":"拼接边、外挂隔板、内胆、屏风连接。 复核。加并接、内胆、取水边、附屏杆、可拆储物层和移动推手。","optionCodes":["OF-模块拼接","OF-装饰格栅","OF-排水接头","OF-花盆定位"]},"D":{"description":"固定脚、落地底框、锁止脚轮。 复核。加底框、墩脚、锁止轮、隐藏移动座和地脚。","optionCodes":["OF-箱式落地","OF-可锁脚轮","OF-架空底脚","OF-配重底盘"]},"E":{"description":"木饰材、金属、塑料内胆。 复核。箱体木、金属框、塑料内胆、承水面与附屏材质分别录。","optionCodes":[]},"F":{"description":"可移动、分隔、内胆取出。 复核。加排水、内胆提取、移动、锁止、储物、插接分隔、维护开口。","optionCodes":["OF-分隔","OF-可移位","OF-保水","OF-排水","OF-可换内胆"]}}'::jsonb, '保存花箱底座最大外廓，必要时将绿植突出作为另外的空间边界。 保持花箱实体外廓，植物超出后另存状态示意。验维护入口与承水件的开口位置。 ·', '304bff13a44337d56cd02e1549c9419d', '91008822270b3848eb2c5f5f803fb84d'),
('OPERABLE_PARTITION', 'OPERABLE_PARTITION', '轨道活动隔墙／工程隔断', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"只看板片展开的轨迹，收拢方向在功能中选择，侧仓位置另记。","maxSelections":1,"optionCodes":["PD-直轨组","PD-折线轨组","PD-曲线轨组","PD-折叠串片","PD-滑动隔断"]},"B":{"description":"分辨屏面拼层与透明区，吸声性能以规格为准。","optionCodes":["PD-封闭板面","PD-带门板片","PD-玻璃板片","PD-双面饰板","PD-混合拼接","PD-吸声包面","PD-复合屏面","PD-透明屏面"]},"C":{"description":"看相邻屏片、转角及墙端如何连接，标明铰接或滑移接口。","optionCodes":["PD-片间铰链","PD-顶地双导向","PD-转弯接头","PD-墙端锁扣","PD-中线铰接","PD-偏心铰接","PD-轨道连接","PD-套轨","PD-轨道侧仓","PD-隐藏连接"]},"D":{"description":"沿屏体核对底脚、脚轮、墙轨或吊轨，区分承重与导向。","optionCodes":["PD-顶轨吊挂","PD-顶地轨道","PD-侧仓内藏","PD-地面导轨","PD-顶轨侧收","PD-壁面轨道","PD-地轨滑动","PD-内嵌收纳区"]},"F":{"description":"观察收合或移动轨迹，分清平移、折叠和侧向收拢。","optionCodes":["PD-滑移","PD-可折叠","PD-侧堆叠","PD-密封锁紧","PD-单侧收拢","PD-双侧收拢","PD-成对滑动","PD-侧向收拢","PD-居中收拢","PD-叠放点转换","PD-吸声"]}}'::jsonb, '记录固定端、转轨点和停车区，分别验展开、移动和集中停放时的通道。', '轨道活动隔墙／工程隔断', '{"A":{"description":"直线轨道、转折轨道、多联折叠。 复核。A 保存展开的分隔轨迹，如直线、转折、曲线或多联。中线、侧向收拢放入堆放位置和 F 能力。","maxSelections":1,"optionCodes":["PD-直轨组","PD-折线轨组","PD-单侧收拢","PD-双侧收拢"]},"B":{"description":"玻璃、实心板、织物面、混合面。 复核。加对向活动板、玻璃、包覆板、枢轴门板和通行门。","optionCodes":["PD-封闭板面","PD-带门板片","PD-玻璃板片","PD-双面装饰面"]},"C":{"description":"铰接、成对板、端板、堆叠口、检修口。 复核。加铰接成对、单片停车、支轨分叉、锁止端、收纳仓和检修端口。","optionCodes":["PD-片间铰链","PD-顶地双导向","PD-转弯接头","PD-墙端锁扣"]},"D":{"description":"顶轨、地轨、上下导向、悬挂。 复核。顶轨吊挂、地面导向、承重梁支撑、无地轨型号各由工程文件确认。","optionCodes":["PD-顶轨吊挂","PD-顶地轨道","PD-侧仓内藏","PD-地面导轨"]},"E":{"description":"玻璃、层板、金属、织物。 复核。玻璃、框架、收边板、密封件、饰布分别填写。","optionCodes":[]},"F":{"description":"折叠、滑动、侧收、锁止、隔声配置。 复核。加单片滑移、成对折叠、横移停车、自动密封、侧收和居中收拢。","optionCodes":["PD-滑移","PD-折叠","PD-侧堆叠","PD-密封锁紧"]}}'::jsonb, '记录展开、开启与堆叠状态、扫掠路径、预留收拢区及固定安装线。 展开、扫掠与停车包络各自保存，中线和侧停车可能占用不同相邻空间。 ·', '8971ce9990bea3922ee446cdafe33bbc', 'b42b5d2b58ec8cf2c9bfc57f6d816161'),
('OPERABLE_PARTITION', 'FOLDING_SCREEN', '轨道活动隔墙／工程隔断', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"只看板片展开的轨迹，收拢方向在功能中选择，侧仓位置另记。","maxSelections":1,"optionCodes":["PD-直轨组","PD-折线轨组","PD-曲线轨组","PD-折叠串片"]},"B":{"description":"分辨屏面拼层与透明区，吸声性能以规格为准。","optionCodes":["PD-封闭板面","PD-带门板片","PD-玻璃板片","PD-双面饰板","PD-混合拼接","PD-吸声包面","PD-复合屏面","PD-透明屏面"]},"C":{"description":"看相邻屏片、转角及墙端如何连接，标明铰接或滑移接口。","optionCodes":["PD-片间铰链","PD-顶地双导向","PD-转弯接头","PD-墙端锁扣","PD-中线铰接","PD-偏心铰接","PD-轨道连接","PD-套轨","PD-轨道侧仓","PD-隐藏连接"]},"D":{"description":"沿屏体核对底脚、脚轮、墙轨或吊轨，区分承重与导向。","optionCodes":["PD-顶轨吊挂","PD-顶地轨道","PD-侧仓内藏","PD-地面导轨","PD-顶轨侧收","PD-壁面轨道","PD-地轨滑动","PD-内嵌收纳区"]},"F":{"description":"观察收合或移动轨迹，分清平移、折叠和侧向收拢。","optionCodes":["PD-滑移","PD-可折叠","PD-侧堆叠","PD-密封锁紧","PD-单侧收拢","PD-双侧收拢","PD-成对滑动","PD-侧向收拢","PD-居中收拢","PD-叠放点转换","PD-吸声"]}}'::jsonb, '按折叠轴和吊轨定位，检查各屏片转向及收拢后的侧边占地。', '轨道活动隔墙／工程隔断', '{"A":{"description":"直线轨道、转折轨道、多联折叠。 复核。A 保存展开的分隔轨迹，如直线、转折、曲线或多联。中线、侧向收拢放入堆放位置和 F 能力。","maxSelections":1,"optionCodes":["PD-直轨组","PD-折线轨组","PD-单侧收拢","PD-双侧收拢"]},"B":{"description":"玻璃、实心板、织物面、混合面。 复核。加对向活动板、玻璃、包覆板、枢轴门板和通行门。","optionCodes":["PD-封闭板面","PD-带门板片","PD-玻璃板片","PD-双面装饰面"]},"C":{"description":"铰接、成对板、端板、堆叠口、检修口。 复核。加铰接成对、单片停车、支轨分叉、锁止端、收纳仓和检修端口。","optionCodes":["PD-片间铰链","PD-顶地双导向","PD-转弯接头","PD-墙端锁扣"]},"D":{"description":"顶轨、地轨、上下导向、悬挂。 复核。顶轨吊挂、地面导向、承重梁支撑、无地轨型号各由工程文件确认。","optionCodes":["PD-顶轨吊挂","PD-顶地轨道","PD-侧仓内藏","PD-地面导轨"]},"E":{"description":"玻璃、层板、金属、织物。 复核。玻璃、框架、收边板、密封件、饰布分别填写。","optionCodes":[]},"F":{"description":"折叠、滑动、侧收、锁止、隔声配置。 复核。加单片滑移、成对折叠、横移停车、自动密封、侧收和居中收拢。","optionCodes":["PD-滑移","PD-折叠","PD-侧堆叠","PD-密封锁紧"]}}'::jsonb, '记录展开、开启与堆叠状态、扫掠路径、预留收拢区及固定安装线。 展开、扫掠与停车包络各自保存，中线和侧停车可能占用不同相邻空间。 ·', 'a48bf157e789fabb39df898003cff570', '4942da963528c5596f4e5a3f1797c025'),
('OPERABLE_PARTITION', 'SLIDING_PARTITION', '轨道活动隔墙／工程隔断', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"只看板片展开的轨迹，收拢方向在功能中选择，侧仓位置另记。","maxSelections":1,"optionCodes":["PD-直轨组","PD-折线轨组","PD-曲线轨组","PD-折叠串片","PD-滑动隔断"]},"B":{"description":"分辨屏面拼层与透明区，吸声性能以规格为准。","optionCodes":["PD-封闭板面","PD-带门板片","PD-玻璃板片","PD-双面饰板","PD-混合拼接","PD-吸声包面","PD-复合屏面","PD-透明屏面"]},"C":{"description":"看相邻屏片、转角及墙端如何连接，标明铰接或滑移接口。","optionCodes":["PD-片间铰链","PD-顶地双导向","PD-转弯接头","PD-墙端锁扣","PD-中线铰接","PD-偏心铰接","PD-轨道连接","PD-套轨","PD-轨道侧仓","PD-隐藏连接"]},"D":{"description":"沿屏体核对底脚、脚轮、墙轨或吊轨，区分承重与导向。","optionCodes":["PD-顶轨吊挂","PD-顶地轨道","PD-侧仓内藏","PD-地面导轨","PD-顶轨侧收","PD-壁面轨道","PD-地轨滑动","PD-内嵌收纳区"]},"F":{"description":"观察收合或移动轨迹，分清平移、折叠和侧向收拢。","optionCodes":["PD-滑移","PD-可折叠","PD-侧堆叠","PD-密封锁紧","PD-单侧收拢","PD-双侧收拢","PD-成对滑动","PD-侧向收拢","PD-居中收拢","PD-叠放点转换","PD-吸声"]}}'::jsonb, '沿滑轨记录各段行程、叠放顺序和收拢宽度，区分中线停放与侧停。', '轨道活动隔墙／工程隔断', '{"A":{"description":"直线轨道、转折轨道、多联折叠。 复核。A 保存展开的分隔轨迹，如直线、转折、曲线或多联。中线、侧向收拢放入堆放位置和 F 能力。","maxSelections":1,"optionCodes":["PD-直轨组","PD-折线轨组","PD-单侧收拢","PD-双侧收拢"]},"B":{"description":"玻璃、实心板、织物面、混合面。 复核。加对向活动板、玻璃、包覆板、枢轴门板和通行门。","optionCodes":["PD-封闭板面","PD-带门板片","PD-玻璃板片","PD-双面装饰面"]},"C":{"description":"铰接、成对板、端板、堆叠口、检修口。 复核。加铰接成对、单片停车、支轨分叉、锁止端、收纳仓和检修端口。","optionCodes":["PD-片间铰链","PD-顶地双导向","PD-转弯接头","PD-墙端锁扣"]},"D":{"description":"顶轨、地轨、上下导向、悬挂。 复核。顶轨吊挂、地面导向、承重梁支撑、无地轨型号各由工程文件确认。","optionCodes":["PD-顶轨吊挂","PD-顶地轨道","PD-侧仓内藏","PD-地面导轨"]},"E":{"description":"玻璃、层板、金属、织物。 复核。玻璃、框架、收边板、密封件、饰布分别填写。","optionCodes":[]},"F":{"description":"折叠、滑动、侧收、锁止、隔声配置。 复核。加单片滑移、成对折叠、横移停车、自动密封、侧收和居中收拢。","optionCodes":["PD-滑移","PD-折叠","PD-侧堆叠","PD-密封锁紧"]}}'::jsonb, '记录展开、开启与堆叠状态、扫掠路径、预留收拢区及固定安装线。 展开、扫掠与停车包络各自保存，中线和侧停车可能占用不同相邻空间。 ·', '2cca7be79dbc48c1d6e29bd063065a53', '083648a4528e19b357d18d39924c368a'),
('DESK_ATTACHMENT', 'DESK_CONVERTER', '桌面升降台', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"观察平台边缘和立柱位置。前沿内凹与靠墙处切角是两个不同部位。","maxSelections":1,"optionCodes":["OF-直边平台式","OF-弧口平台式","OF-转角切角式","OF-窄立柱式","OF-悬臂工作站式"]},"B":{"description":"看工作面层数和键盘面是否独立，区分同层延伸与上下错层。","optionCodes":["OF-单层工作面","OF-双层工作面","OF-低位键盘托","OF-屏幕键盘分离面"]},"C":{"description":"核对侧翼、键盘托和屏幕安装接口。","optionCodes":["OF-独立键盘托","OF-可拆鼠标翼","OF-屏幕接口","OF-可换平台","OF-侧把手","OF-接线件"]},"D":{"description":"分别记录平台固定位置和升降导向机构。","optionCodes":["OF-台面自立底座","OF-桌边夹","OF-穿孔螺栓","OF-X形剪叉","OF-立柱导向","OF-悬臂连杆"]},"F":{"description":"核对升起时的水平位移、助力方式及锁止装置。","optionCodes":["OF-垂直升降","OF-前摆升降","OF-弹簧助力","OF-电动升降","OF-档位锁","OF-键盘托独立调节","OF-手动升降","OF-理线"]}}'::jsonb, '以桌面前缘定位底座，核对最低与最高工作面、键盘托越界和升起过程的最大前伸。', '桌面升降台', '{"A":{"description":"主工作区按直边平台式、弧口平台式、转角切角式、窄立柱式、悬臂工作站式区分。转角切角要求外廓确实适合角部，前沿弧口另量凹口。","maxSelections":1,"optionCodes":["OF-直边平台式","OF-弧口平台式","OF-转角切角式","OF-窄立柱式","OF-悬臂工作站式"]},"B":{"description":"单层工作面、双层工作面、独立低位键盘托、屏幕和键盘分离式。托板在工作面上方或下方有明确高度差。","optionCodes":["OF-单层工作面","OF-双层工作面","OF-低位键盘托","OF-屏幕键盘分离面"]},"C":{"description":"独立键盘托、可拆鼠标翼、屏幕接口、可换平台、侧把手、接线件。接口和托面尺寸留规格。","optionCodes":["OF-独立键盘托","OF-可拆鼠标翼","OF-屏幕接口","OF-可换平台","OF-侧把手","OF-接线件"]},"D":{"description":"台面自立底座、前缘夹、穿孔固接按型号选。剪叉 X 型、立柱导向、悬臂连杆表达承托机构。","optionCodes":["OF-台面自立底座","OF-桌边夹","OF-穿孔螺栓","OF-X形剪叉","OF-立柱导向","OF-悬臂连杆"]},"E":{"description":"钢或铝合金承力件、层压面板、注塑外壳、软触托垫。承力材质按规格。","optionCodes":[]},"F":{"description":"垂直升降、向前摆升、弹簧助力、电动升降、档位锁、键盘托独立调节。","optionCodes":["OF-垂直升降","OF-前摆升降","OF-弹簧助力","OF-电动升降","OF-档位锁","OF-键盘托独立调节"]}}'::jsonb, '底座占地、前后缘锚点、最低/最高工作面高度、最大前伸、托板越过桌边及过程中扫掠。直升和向前摆升用不同运动数据。 · ·', 'c6ba1495ff2bb83b57b406dc78e5fe28', '59accfc94df25934d280a5c5431a1c05'),
('DESK_ATTACHMENT', 'MONITOR_MOUNT', '显示器支臂与支架', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"沿屏背接口到安装座看臂段、关节和共梁关系。屏幕数量和安装方式另记。","maxSelections":1,"optionCodes":["OF-短颈直连式","OF-多节关节折臂式","OF-立柱挂臂式","OF-共用横梁式","OF-多屏框架式","OF-导轨多屏架"]},"B":{"description":"检查屏幕背面的接口板、连接头或设备托盘。","optionCodes":["OF-接口板","OF-设备托盘","OF-横梁接口头","OF-快拆头"]},"C":{"description":"区分孔位标准、快拆结构和另接的支臂部件。","optionCodes":["OF-安装板","OF-VESA接口","OF-滑环","OF-扩臂","OF-快拆扣","OF-笔记本托盘"]},"D":{"description":"沿支臂追到宿主，分清夹边、穿孔、配重或轨道固定。","optionCodes":["OF-桌边夹","OF-穿孔螺栓","OF-台面配重自立","OF-直接壁装","OF-墙轨挂装","OF-屏风轨挂装","OF-横梁挂装"]},"F":{"description":"按转轴方向和伸缩行程判定动作，多屏需区分独立与联动。","optionCodes":["OF-升降","OF-左右旋转","OF-俯仰","OF-竖屏转向","OF-伸缩","OF-限转","OF-理线","OF-独立调节","OF-联动调节","OF-快拆"]}}'::jsonb, '标安装点、各关节行程和屏幕旋转范围。支臂数、屏幕数、排列方式及每个接口的承载分别记录。', '显示器支臂与支架', '{"A":{"description":"主体分短颈直连式、多节关节折臂式、立柱挂臂式、共用横梁式、多屏框架或导轨式。壁装款同样按主体选 A，安装方式放 D。","maxSelections":1,"optionCodes":["OF-短颈直连式","OF-多节关节折臂式","OF-立柱挂臂式","OF-共用横梁式","OF-多屏框架式","OF-导轨多屏架"]},"B":{"description":"显示器承托端可以是接口板、托盘、横梁上的多接口头或快拆头。承托端可更换时记录实际配置。","optionCodes":["OF-接口板","OF-设备托盘","OF-横梁接口头","OF-快拆头"]},"C":{"description":"设备侧连接用安装板、VESA 孔距、滑环、扩臂、快拆扣、笔记本托盘等。屏幕孔距为毫米字段。","optionCodes":["OF-安装板","OF-VESA接口","OF-滑环","OF-扩臂","OF-快拆扣","OF-笔记本托盘"]},"D":{"description":"桌边夹、穿孔、台面配重自立、直接壁装、墙轨、屏风轨、横梁挂装。桌夹适配厚度、开孔位置和边缘需按型号确认。","optionCodes":["OF-桌边夹","OF-穿孔螺栓","OF-台面配重自立","OF-直接壁装","OF-墙轨挂装","OF-屏风轨挂装","OF-横梁挂装"]},"E":{"description":"钢、铝合金、注塑盖、表面涂层、软防滑衬垫。材质与颜色按部件。","optionCodes":[]},"F":{"description":"升降、左右旋转、俯仰、竖屏转向、伸缩、限转、理线、单屏独立或多屏联动。","optionCodes":["OF-升降","OF-左右旋转","OF-俯仰","OF-竖屏转向","OF-伸缩","OF-限转","OF-理线","OF-独立调节","OF-联动调节"]}}'::jsonb, '独立臂数、兼容屏幕数量和排列独立保存。并排双屏、上下叠屏、三联弧排、2×2 矩阵用布局参数表达。图例记录安装基座、每个关节最大前后伸、靠墙净距、屏幕宽高、旋转扫掠、每头额定承载。 · · · · ·', 'f2a2576a84086ba7d62f7a4a5eb532fc', '1341ad125c82b05662ab70f0ecb3f53b'),
('DESK_ATTACHMENT', 'MONITOR_RISER', '固定显示器增高架', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"看上方托面如何跨接支点，区分两块整侧板、局部支点和封闭箱体。","maxSelections":1,"optionCodes":["OF-桥式架","OF-门式双侧架","OF-宽跨长条架","OF-平台柜箱式","OF-阶梯层架式"]},"B":{"description":"看承放面层数、下层搁板与抽屉顶面。","optionCodes":["OF-单层板","OF-双托面","OF-下部置物面","OF-内嵌抽屉顶面"]},"C":{"description":"查看端板、隔板和穿线缺口，区分活动托盘和固定板。","optionCodes":["OF-端板","OF-可拆隔板","OF-抽屉导槽","OF-托盘","OF-理线缺口","OF-拼接边"]},"D":{"description":"核对桌面接触点与侧板承重方式。","optionCodes":["OF-桌面四脚","OF-双侧板","OF-底框一体","OF-脚垫垫高","OF-桌边固定"]},"F":{"description":"固定垫高与可调升降分开，收纳键盘要有足够的下方净空。","optionCodes":["OF-固定增高","OF-键盘下收纳","OF-抽屉","OF-理线","OF-储物"]}}'::jsonb, '按架脚定位，核对托面尺寸、两脚间净宽、下方净高及抽屉拉出范围。', '固定显示器增高架', '{"A":{"description":"桥式架、门式双侧架、宽跨长条架、平台柜箱式、阶梯层架式。定高架与可升降工作台按类别区分。","maxSelections":1,"optionCodes":["OF-桥式架","OF-门式双侧架","OF-宽跨长条架","OF-平台柜箱式","OF-阶梯层架式"]},"B":{"description":"单层板、双托面、带下部置物面、嵌入抽屉顶面，上下层有明确区分。","optionCodes":["OF-单层板","OF-双托面","OF-下部置物面","OF-内嵌抽屉顶面"]},"C":{"description":"端板、可拆隔板、抽屉导槽、托盘、理线缺口、拼接边。","optionCodes":["OF-端板","OF-可拆隔板","OF-抽屉导槽","OF-托盘","OF-理线缺口","OF-拼接边"]},"D":{"description":"桌面四脚、双侧板、底框一体、脚垫垫高、桌边固定件。","optionCodes":["OF-桌面四脚","OF-双侧板","OF-底框一体","OF-脚垫垫高","OF-桌边固定"]},"E":{"description":"木质复合饰面、人造板、模塑塑料、镀层钢、软脚垫。","optionCodes":[]},"F":{"description":"固定增高、键盘下收纳、抽屉、整理走线。可调节型按真实配置记录。","optionCodes":["OF-固定增高","OF-键盘下收纳","OF-抽屉","OF-理线"]}}'::jsonb, '上承托面、底部占地、两脚间可用净宽、下净高、抽屉伸出区、上方显示器最大外廓。 ·', '0a478d67177084b52d8e4d55781c0317', '65273c59ab763093f77da17245b06266'),
('DESK_ATTACHMENT', 'KEYBOARD_TRAY', '键盘托与鼠标托', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"先看托面前缘，再看鼠标区是独立板、侧翼还是同一平面。","maxSelections":1,"optionCodes":["OF-直条托","OF-前缘弧口托","OF-转角切角托","OF-带鼠标副翼","OF-分体键鼠托"]},"B":{"description":"看键盘托面、腕垫与鼠标面是否独立。","optionCodes":["OF-平托面","OF-前缘软垫","OF-独立鼠标面","OF-收纳抽板","OF-边沿挡条"]},"C":{"description":"检查抽拉导轨、鼠标翼接头、止挡或快拆件。","optionCodes":["OF-滑轨连接","OF-托板快拆","OF-鼠标侧翼","OF-支臂转接","OF-桌下挡块"]},"D":{"description":"沿托板找到桌下安装点和支承臂。","optionCodes":["OF-桌下导轨螺装","OF-桌边夹","OF-托架悬臂","OF-固定支座"]},"F":{"description":"确认托板运动方向与行程，区分收纳旋转和工作倾角。","optionCodes":["OF-抽拉","OF-高度调节","OF-俯仰","OF-旋转收纳","OF-左右换位","OF-快拆"]}}'::jsonb, '标桌下导轨、支臂和鼠标翼外伸量，核对收起、抽出及转向过程与腿部和横梁的间距。', '键盘托与鼠标托', '{"A":{"description":"直条托、前缘弧口托、转角切角托、左右鼠标副翼式、分体键鼠托。","maxSelections":1,"optionCodes":["OF-直条托","OF-前缘弧口托","OF-转角切角托","OF-带鼠标副翼","OF-分体键鼠托"]},"B":{"description":"平托面、前缘软垫、独立鼠标面、收纳抽板、边沿挡条。","optionCodes":["OF-平托面","OF-前缘软垫","OF-独立鼠标面","OF-收纳抽板","OF-边沿挡条"]},"C":{"description":"滑轨连接、托板快拆、左/右鼠标侧翼、支臂转接、桌下挡块。","optionCodes":["OF-滑轨连接","OF-托板快拆","OF-鼠标侧翼","OF-支臂转接","OF-桌下挡块"]},"D":{"description":"桌下导轨螺装、桌边夹、托架悬臂、固定支座。轨道轴线及长度单列。","optionCodes":["OF-桌下导轨螺装","OF-桌边夹","OF-托架悬臂","OF-固定支座"]},"E":{"description":"金属导轨、塑料或木质托板、软腕垫、防滑材料。","optionCodes":[]},"F":{"description":"抽拉、可调高度、可调俯仰（含负倾角）、旋转收纳、左右换位。","optionCodes":["OF-抽拉","OF-高度调节","OF-俯仰","OF-旋转收纳","OF-左右换位"]}}'::jsonb, '记录收起与拉出深度、轨道和支架占用、可转方向、腿部净高及桌架横梁。鼠标翼实际伸出量按配置。 ·', '1fcb73fe0ba17469a1edb079ca38ebe4', 'f5927fe4fc152c6cfb0592e0e476c2ec'),
('DESK_ATTACHMENT', 'DEVICE_HOLDER', '设备承托附件', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"看设备如何被包围或夹住。托盘平放、竖槽插入和束带环抱分别判断。","maxSelections":1,"optionCodes":["OF-吊笼式","OF-竖插槽式","OF-横托盘式","OF-束带托架","OF-双爪夹持","OF-立式托架"]},"B":{"description":"检查托底、背板、散热孔和防滑落挡片。","optionCodes":["OF-设备托面","OF-束带背板","OF-散热孔托板","OF-分节承托","OF-可收放挡片"]},"C":{"description":"查看夹口、束带、限位件和转接头。","optionCodes":["OF-侧限位","OF-束带","OF-壁轨转接","OF-支臂转接","OF-可调夹口"]},"D":{"description":"确定夹持设备之外的另一端固定在何处。","optionCodes":["OF-桌底螺装","OF-桌边夹","OF-立柱挂装","OF-墙轨挂装","OF-台面自立底座"]},"F":{"description":"核对可调方向和拆装方式，宽度与厚度调节分开记。","optionCodes":["OF-旋转","OF-滑出","OF-快拆","OF-宽度调节","OF-厚度调节","OF-理线","OF-高度调节","OF-俯仰"]}}'::jsonb, '记录宿主安装点及装入设备后的总外廓。保留接口、通风和拆装空间，承载按型号核实。', '设备承托附件', '{"A":{"description":"吊笼式、竖插槽式、横托盘式、带束带托架、双爪夹持、立式托架。设备摆放方向和附件自身位置分别表达。","maxSelections":1,"optionCodes":["OF-吊笼式","OF-竖插槽式","OF-横托盘式","OF-束带托架","OF-双爪夹持","OF-立式托架"]},"B":{"description":"设备托面、束带背板、散热孔托板、分节承托、可收放挡片。","optionCodes":["OF-设备托面","OF-束带背板","OF-散热孔托板","OF-分节承托","OF-可收放挡片"]},"C":{"description":"侧限位、束带、壁轨转接、支臂转接接口、可调夹口。","optionCodes":["OF-侧限位","OF-束带","OF-壁轨转接","OF-支臂转接接口","OF-可调夹口"]},"D":{"description":"桌底螺装、桌侧夹、立柱挂装、墙轨、自立台面架，按型号支持登记。","optionCodes":["OF-桌底螺装","OF-桌边夹","OF-立柱挂装","OF-墙轨挂装","OF-台面自立底座"]},"E":{"description":"金属托架、塑料锁扣、纺织束带、橡胶或泡棉衬垫。","optionCodes":[]},"F":{"description":"承载、旋转、滑出、快拆、可调宽或厚、线缆整理。散热按实际设备和资料校验。","optionCodes":["OF-承载","OF-旋转","OF-滑出","OF-快拆","OF-宽度调节","OF-厚度调节","OF-理线"]}}'::jsonb, '保存安装后托架及满载外廓、承载规格、设备电源/网络接口可达区域、散热和检修净空。挂载件不生成独立地面对象。 ·', '013d56b2bef2d838e35776835d6386ac', 'f11b4376bb6bec73b1236976b990f59d'),
('DESK_ATTACHMENT', 'DESK_POWER_CABLE', '桌面供电与理线附件', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"区分桌面条、嵌装盒、桌下槽与竖向链，接口协议和供电能力另查。","maxSelections":1,"optionCodes":["OF-低矮桌面条","OF-嵌入翻盖盒","OF-弹出柱盒","OF-桌下横向槽","OF-竖向线链","OF-分体扩展坞"]},"B":{"description":"查看电源面、数据口、翻盖与开放线槽。","optionCodes":["OF-插座面","OF-铰接盖","OF-开放托面","OF-带孔盖板","OF-USB端口面","OF-信号端口面"]},"C":{"description":"核对开孔边、盖板连接和尾缆走向。","optionCodes":["OF-桌面开孔","OF-垫片","OF-尾缆出口","OF-铰接连接","OF-外置适配器","OF-底座转接"]},"D":{"description":"查宿主接触部位，分清台面嵌装、桌下悬挂与桌腿固定。","optionCodes":["OF-台面自立底座","OF-桌边夹","OF-桌面嵌装","OF-桌下螺挂","OF-磁吸安装","OF-桌腿安装"]},"F":{"description":"按接口标识和规格确认供电、充电或数据能力，线链单记随动。","optionCodes":["OF-供电","OF-充电","OF-盖板翻开","OF-弹出","OF-线缆收束","OF-随升降展开","OF-数据传输","OF-视频输出","OF-理线"]}}'::jsonb, '标开孔、安装深度和线缆出口，分别检查盖板打开、插座弹出及桌下适配器所需空间。', '桌面供电与理线附件', '{"A":{"description":"低矮桌面条、嵌入翻盖盒、弹出柱盒、桌下横向槽、竖向线链、上下分体扩展坞。","maxSelections":1,"optionCodes":["OF-低矮桌面条","OF-嵌入翻盖盒","OF-弹出柱盒","OF-桌下横向槽","OF-竖向线链","OF-分体扩展坞"]},"B":{"description":"插座面、USB 与数据面、铰接盖、开放托面、带孔盖板。口数和额定口径按型号存规格。","optionCodes":["OF-插座面","OF-USB与数据面","OF-铰接盖","OF-开放托面","OF-带孔盖板"]},"C":{"description":"桌面开孔、垫片、尾缆出口、铰接连接、外置适配器、显示器臂底座转接。","optionCodes":["OF-桌面开孔","OF-垫片","OF-尾缆出口","OF-铰接连接","OF-外置适配器","OF-底座转接"]},"D":{"description":"桌面自立、桌边夹、桌面嵌装、桌下螺挂、磁吸、桌腿安装。","optionCodes":["OF-台面自立底座","OF-桌边夹","OF-桌面嵌装","OF-桌下螺挂","OF-磁吸安装","OF-桌腿安装"]},"E":{"description":"涂层金属槽、阻燃或普通塑料外壳按技术资料、软缆护套。材质与电气证据分别保存。","optionCodes":[]},"F":{"description":"供电、充电、数据/视频、盖板翻开、弹出、线缆收束、随升降展开。","optionCodes":["OF-供电","OF-充电","OF-数据视频","OF-盖板翻开","OF-弹出","OF-线缆收束","OF-随升降展开"]}}'::jsonb, '开孔和底下净深、盖板或弹出后的突出、线缆出线与曲线、带适配器安装高度和检修进入区。用真实额定配置参与选品。 · · ·', 'f89c67e90f90ffa26203af35b7b6f4b4', '4f10c79e753dc7ce68a10e3a86de9520'),
('SERVICE_CART', 'MOBILE_CART', '移动柜 / 手推车 / 叠椅运输车', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"按移动主体区分抽屉柜、开放推车与专用运输架。均需独立轮组，叠椅架另核椅脚定位件。","maxSelections":1,"optionCodes":["FC-平台推车","FC-多层托盘","FC-立式挂架","FC-半包箱式","FC-叠椅专用架","FC-柜式","FC-推车式","FC-矮柜","FC-斗柜"]},"B":{"description":"抽屉占正面主要面积时选抽屉为主。开放托盘与独立箱格分开。","optionCodes":["FC-平台承托","FC-层托","FC-侧挂托板","FC-集装箱体","FC-抽屉为主","FC-开放格为主","FC-单掩门","FC-双掩门","FC-独立抽拉层","FC-开放层板","FC-百叶门","FC-软包门"]},"C":{"description":"区别推车把手和抽屉拉手，搬运架另核挡杆、绑带及定位槽。","optionCodes":["FC-推手","FC-定位挡杆","FC-绑带点","FC-专用椅脚槽","FC-侧把手","FC-明装拉手","FC-无拉手","FC-隐形拉手","FC-铣槽拉手","FC-门铰","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"确认独立轮组，按脚轮数量、方向和制动结构记录。","optionCodes":["FC-四脚轮","FC-定向轮配万向轮","FC-重型底架","FC-可锁脚轮","FC-带轮","FC-脚轮框架","FC-重型脚轮"]},"F":{"description":"推行、锁止、抽屉、门锁和可拆托盘可并存，按实物核对。","optionCodes":["FC-移动","FC-锁止","FC-收纳","FC-叠椅搬运","FC-可拆托盘","FC-抽屉","FC-门锁","FC-抽屉互锁","FC-软关","FC-可调层板"]}}'::jsonb, '分别记录空车与满载的最大外宽、推手突出和转向空间，叠椅运输另查型号与容量。', '叠椅运输推车／保洁及资料手推车', '{"A":{"description":"窄车底、宽车底、长框架、立架。 复核。加低平台车、竖槽插入车、层架车、边护笼车和带端部护栏的叠椅框。空车形态与装载状态分别保存。","maxSelections":1,"optionCodes":["FC-平台推车","FC-多层托盘","FC-立式挂架","FC-半包箱式","FC-叠椅专用架"]},"B":{"description":"平台、托架、层架、立式挡板。 复核。区分叉托、平板、斜靠支架、资料层架、挂架和设备固定隔格。","optionCodes":["FC-平台承托","FC-层托","FC-侧挂托板","FC-集装箱体"]},"C":{"description":"推手、绑带点、护框、挂接件。 复核。加推手、止挡梁、可拆系带、椅梁托点、手把和外加仓。","optionCodes":["FC-推手","FC-定位挡杆","FC-绑带点","FC-专用椅脚槽"]},"D":{"description":"固定脚轮、万向轮、带刹车脚轮。 复核。加锁止万向轮、方向轮、定向和万向组合、支撑脚。","optionCodes":["FC-四脚轮","FC-定向轮配万向轮","FC-重型底架","FC-可锁脚轮"]},"E":{"description":"钢、铝、塑料、涂层板。 复核。框架金属、板面和轮胎材料，以及缓冲垫按部件。","optionCodes":[]},"F":{"description":"承载、堆叠、嵌套、折叠、刹车。 复核。加载重标识、套入、垂直装载、卡位锁、停车制动和专用适配椅型。","optionCodes":["FC-移动","FC-锁止","FC-收纳","FC-叠椅搬运","FC-可拆托盘"]}}'::jsonb, '区分空车、满载外廓及停放位置。叠椅配套关系可验型号与容量。 存空车与满载外廓、叠放方向和车门通行，依据具体椅型、车款和厂家堆叠能力。 ·', 'fa72db3dd6a66152e0cd0a8f9d90c2bf', '01e20b547d0bee58efa63cc27f7f54d8'),
('GUEST_CHAIR', 'TRAINING_CHAIR', '培训椅', '{"E":{"description":"按部件记录可见材质或面料。内部基材、纤维成分与特殊处理须有资料佐证。","optionCodes":[]},"A":{"description":"按单席壳体和座面俯视选形。写字板、储物篮、脚轮单独识别。","maxSelections":1,"optionCodes":["OF-常规单座","OF-斗式包围座","OF-轻薄壳座","OF-圆片座","OF-椭圆座","OF-方座"]},"B":{"description":"看单席靠背壳体、座面和软包，翻折座面须有转轴或收起图。","optionCodes":["OF-一体壳背","OF-张拉网背","OF-软包靠背","OF-穿孔壳背","OF-翻折座面","OF-硬壳靠背","OF-网布靠背","OF-软包坐面","OF-固定靠背","OF-厚垫座面"]},"C":{"description":"写字板向上翻折与水平摆入分开判断。扶手和排联扣按实装选取。","optionCodes":["OF-无扶手","OF-固定扶手","OF-翻转写字板","OF-排联扣","OF-组合挂件","OF-椅背侧翼","OF-环形扶手","OF-外露扶手","OF-可调扶手","OF-翻转扶手","OF-摆入式写字板"]},"D":{"description":"按支腿或底盘的实际接地点数量选词，脚轮与固定脚垫分别确认。","optionCodes":["OF-四直腿","OF-雪橇脚","OF-弓形脚","OF-五星滚轮","OF-折叠交叉架","OF-四星转座","OF-五星脚底盘","OF-四脚底座","OF-五星固定脚垫","OF-三脚","OF-固定底脚"]},"F":{"description":"座下有篮筐或托盘选座下储物，位置不明时只记储物。叠放、套叠和折叠按实际收纳动作区分。","optionCodes":["OF-叠放","OF-套叠","OF-折叠","OF-移动","OF-旋转","OF-座面翻起","OF-座高调节","OF-靠背后仰","OF-后仰锁定","OF-软包坐垫","OF-储物","OF-无功能件","OF-座下储物","OF-杯架","OF-书报架"]}}'::jsonb, '分别记录写字板使用和收起轮廓，给摆入、翻起和座椅进出留空间。', NULL, 'null'::jsonb, NULL, NULL, NULL)
), corrected AS (
  UPDATE knowledge_six_dim_profile d SET profile_name = p.profile_name, dims = p.dims, layout_note = p.layout_note
  FROM plan p WHERE d.profile_code = p.profile_code AND d.product_type_code = p.product_type_code
    AND ((d.profile_name=p.previous_name AND d.dims=p.previous_dims AND d.layout_note=p.previous_note)
      OR md5(jsonb_build_array(d.profile_name,d.dims,d.layout_note)::text) IN (p.previous_hash,p.p0_hash))
    AND (d.profile_name, d.dims, d.layout_note) IS DISTINCT FROM (p.profile_name, p.dims, p.layout_note)
)
INSERT INTO knowledge_six_dim_profile (profile_code, product_type_code, profile_name, dims, layout_note)
SELECT profile_code, product_type_code, profile_name, dims, layout_note FROM plan ON CONFLICT DO NOTHING;

WITH plan(t,n,axes,note,previous_hash) AS (VALUES
('ADJUSTABLE_BED', '电动调节床', '{"A":{"description":"看床架在使用时的外廓，以及床位上下、并排或抽拉的关系。床垫标称宽度不等于床架总宽。","optionCodes":["BD-其他","BD-内嵌床","BD-地台床","BD-带边台延伸床架","BD-并列分体","BD-异形造型床","BD-箱体床","BD-齐边床"]},"B":{"description":"看床头、靠包、床尾和床面分段。装饰分缝不能证明床板可独立调节。","optionCodes":["BD-软包大靠包","BD-拉扣床头","BD-竖琴床头","BD-平板薄床头","BD-折耳靠包","BD-信封床头","BD-云朵床头","BD-拱形床头","BD-卡通造型床头","BD-功能床头","BD-无床头","BD-其他","BD-可调床头","BD-靠背分片","BD-连体床头柜","BD-床围全包","BD-射灯床头","BD-屏风式床头","BD-超宽床头"]},"C":{"description":"核对床梯、护栏开口、侧围、拖床导向与墙箱铰接，确认附桌是否与床相连。","optionCodes":["BD-侧抽","BD-其他","BD-圆角床边","BD-宽边床沿","BD-左右围板","BD-床尾抽拉","BD-立柱床尾","BD-软包床尾","BD-铁艺床尾","BD-高床尾屏","BD-齐边无床尾","BD-弧形床尾","BD-船形床尾"]},"D":{"description":"查看床脚、箱体、排骨架及分区底座各自承托的位置，壁床另核实墙地固定点。","optionCodes":["BD-其他","BD-分区电动底座","BD-单体床基","BD-可换腿安装档位","BD-实木脚","BD-左右分体独立床基","BD-悬浮底座","BD-排骨架床架","BD-板条床基","BD-矮脚","BD-网面承托","BD-落地无脚","BD-金属脚","BD-万向轮脚","BD-气压升降脚"]},"E":{"description":"分别看床屏、床帮和外露底架。随床销售的床垫面料按床垫资料确认。","optionCodes":[]},"F":{"description":"核对拖床拉出、床面上掀、分区调节及翻床收起的动作，左右联动以机构或型号资料为准。","optionCodes":["BD-上掀储物","BD-其他","BD-分区调节","BD-床下照明","BD-床体抽屉","BD-床头功能区","BD-床底灯带","BD-抽拉睡位","BD-拖床","BD-无储物","BD-气压上掀储物","BD-组合功能床","BD-通风基座","BD-电动调姿","BD-按摩功能"]}}'::jsonb, '分区标床板转轴、抬升方向和两侧调节范围。', 'bf5221cac68e6768b9f62c62dde0f49d'),
('BUNK_BED', '上下床', '{"A":{"description":"看床架在使用时的外廓，以及床位上下、并排或抽拉的关系。床垫标称宽度不等于床架总宽。","optionCodes":["BD-上下床","BD-上下错位","BD-其他","BD-内嵌床","BD-半高床/高架床","BD-异形造型床","BD-箱体床","BD-齐边床"]},"B":{"description":"看床头、靠包、床尾和床面分段。装饰分缝不能证明床板可独立调节。","optionCodes":["BD-软包大靠包","BD-拉扣床头","BD-竖琴床头","BD-平板薄床头","BD-折耳靠包","BD-信封床头","BD-云朵床头","BD-拱形床头","BD-卡通造型床头","BD-功能床头","BD-无床头","BD-其他","BD-可调床头","BD-靠背分片","BD-连体床头柜","BD-床围全包","BD-射灯床头","BD-屏风式床头","BD-超宽床头"]},"C":{"description":"核对床梯、护栏开口、侧围、拖床导向与墙箱铰接，确认附桌是否与床相连。","optionCodes":["BD-侧抽","BD-其他","BD-圆角床边","BD-宽边床沿","BD-左右围板","BD-床尾抽拉","BD-护栏开口","BD-立柱床尾","BD-软包床尾","BD-铁艺床尾","BD-高床尾屏","BD-齐边无床尾","BD-弧形床尾","BD-船形床尾"]},"D":{"description":"查看床脚、箱体、排骨架及分区底座各自承托的位置，壁床另核实墙地固定点。","optionCodes":["BD-其他","BD-单体床基","BD-可换腿安装档位","BD-实木脚","BD-悬浮底座","BD-排骨架床架","BD-板条床基","BD-矮脚","BD-网面承托","BD-落地无脚","BD-金属脚","BD-隐藏滑出脚"]},"E":{"description":"分别看床屏、床帮和外露底架。随床销售的床垫面料按床垫资料确认。","optionCodes":[]},"F":{"description":"核对拖床拉出、床面上掀、分区调节及翻床收起的动作，左右联动以机构或型号资料为准。","optionCodes":["BD-上掀储物","BD-其他","BD-可拆护栏","BD-床下照明","BD-床体抽屉","BD-床头功能区","BD-床底灯带","BD-抽拉睡位","BD-拖床","BD-无储物","BD-气压上掀储物","BD-组合功能床","BD-通风基座"]}}'::jsonb, '分别量上下铺的投影，计入梯子和护栏开口。', 'b62dce3fdafdd82faa87132fb4b4e54b'),
('CANOPY_BED', '四柱床', '{"A":{"description":"看床架在使用时的外廓，以及床位上下、并排或抽拉的关系。床垫标称宽度不等于床架总宽。","optionCodes":["BD-其他","BD-内嵌床","BD-地台床","BD-带边台延伸床架","BD-并列分体","BD-异形造型床","BD-箱体床","BD-齐边床"]},"B":{"description":"看床头、靠包、床尾和床面分段。装饰分缝不能证明床板可独立调节。","optionCodes":["BD-软包大靠包","BD-拉扣床头","BD-竖琴床头","BD-平板薄床头","BD-折耳靠包","BD-信封床头","BD-云朵床头","BD-拱形床头","BD-卡通造型床头","BD-功能床头","BD-无床头","BD-其他","BD-可调床头","BD-靠背分片","BD-连体床头柜","BD-床围全包","BD-射灯床头","BD-屏风式床头","BD-超宽床头"]},"C":{"description":"核对床梯、护栏开口、侧围、拖床导向与墙箱铰接，确认附桌是否与床相连。","optionCodes":["BD-侧抽","BD-其他","BD-圆角床边","BD-宽边床沿","BD-左右围板","BD-床尾抽拉","BD-立柱床尾","BD-软包床尾","BD-铁艺床尾","BD-高床尾屏","BD-齐边无床尾","BD-弧形床尾","BD-船形床尾"]},"D":{"description":"查看床脚、箱体、排骨架及分区底座各自承托的位置，壁床另核实墙地固定点。","optionCodes":["BD-其他","BD-分区电动底座","BD-单体床基","BD-可换腿安装档位","BD-实木脚","BD-左右分体独立床基","BD-悬浮底座","BD-排骨架床架","BD-板条床基","BD-矮脚","BD-网面承托","BD-落地无脚","BD-金属脚"]},"E":{"description":"分别看床屏、床帮和外露底架。随床销售的床垫面料按床垫资料确认。","optionCodes":[]},"F":{"description":"核对拖床拉出、床面上掀、分区调节及翻床收起的动作，左右联动以机构或型号资料为准。","optionCodes":["BD-上掀储物","BD-其他","BD-分区调节","BD-床下照明","BD-床体抽屉","BD-床头功能区","BD-床底灯带","BD-抽拉睡位","BD-拖床","BD-无储物","BD-气压上掀储物","BD-组合功能床","BD-通风基座"]}}'::jsonb, '以四柱外沿和顶部框架校验净空及床尾通道。', '857e4e4f15a84355c05128c74656ff5c'),
('CRIB', '婴儿床', '{"A":{"description":"看床架在使用时的外廓，以及床位上下、并排或抽拉的关系。床垫标称宽度不等于床架总宽。","optionCodes":["BD-其他","BD-半高床/高架床","BD-地台床","BD-异形造型床","BD-箱体床","BD-齐边床"]},"B":{"description":"看床头、靠包、床尾和床面分段。装饰分缝不能证明床板可独立调节。","optionCodes":["BD-其他","BD-卡通造型床头","BD-平板薄床头","BD-床围全包","BD-拱形床头","BD-无床头","BD-竖琴床头"]},"C":{"description":"核对床梯、护栏开口、侧围、拖床导向与墙箱铰接，确认附桌是否与床相连。","optionCodes":["BD-侧抽","BD-其他","BD-圆角床边","BD-左右围板","BD-床尾抽拉","BD-护栏开口","BD-立柱床尾","BD-铁艺床尾","BD-高床尾屏","BD-齐边无床尾","BD-弧形床尾","BD-船形床尾"]},"D":{"description":"查看床脚、箱体、排骨架及分区底座各自承托的位置，壁床另核实墙地固定点。","optionCodes":["BD-单体床基","BD-可换腿安装档位","BD-实木脚","BD-排骨架床架","BD-板条床基","BD-矮脚","BD-网面承托","BD-落地无脚","BD-金属脚","BD-万向轮脚"]},"E":{"description":"分别看床屏、床帮和外露底架。随床销售的床垫面料按床垫资料确认。","optionCodes":[]},"F":{"description":"核对拖床拉出、床面上掀、分区调节及翻床收起的动作，左右联动以机构或型号资料为准。","optionCodes":["BD-其他","BD-可拆护栏","BD-床体抽屉","BD-无储物","BD-组合功能床","BD-通风基座"]}}'::jsonb, '量围栏外沿，核对活动侧和床板档位。', '5299e81af998d8819049a11fc4392125'),
('DAY_BED', '日间床', '{"A":{"description":"看床架在使用时的外廓，以及床位上下、并排或抽拉的关系。床垫标称宽度不等于床架总宽。","optionCodes":["BD-其他","BD-内嵌床","BD-地台床","BD-带边台延伸床架","BD-并列分体","BD-异形造型床","BD-箱体床","BD-齐边床"]},"B":{"description":"看床头、靠包、床尾和床面分段。装饰分缝不能证明床板可独立调节。","optionCodes":["BD-软包大靠包","BD-拉扣床头","BD-竖琴床头","BD-平板薄床头","BD-折耳靠包","BD-信封床头","BD-云朵床头","BD-拱形床头","BD-卡通造型床头","BD-功能床头","BD-无床头","BD-其他","BD-可调床头","BD-靠背分片","BD-连体床头柜","BD-床围全包","BD-射灯床头","BD-屏风式床头","BD-超宽床头"]},"C":{"description":"核对床梯、护栏开口、侧围、拖床导向与墙箱铰接，确认附桌是否与床相连。","optionCodes":["BD-侧抽","BD-其他","BD-圆角床边","BD-宽边床沿","BD-左右围板","BD-床尾抽拉","BD-护栏开口","BD-立柱床尾","BD-软包床尾","BD-铁艺床尾","BD-高床尾屏","BD-齐边无床尾","BD-弧形床尾","BD-船形床尾"]},"D":{"description":"查看床脚、箱体、排骨架及分区底座各自承托的位置，壁床另核实墙地固定点。","optionCodes":["BD-其他","BD-分区电动底座","BD-单体床基","BD-可换腿安装档位","BD-实木脚","BD-左右分体独立床基","BD-悬浮底座","BD-排骨架床架","BD-板条床基","BD-矮脚","BD-网面承托","BD-落地无脚","BD-金属脚","BD-隐藏滑出脚","BD-万向轮脚"]},"E":{"description":"分别看床屏、床帮和外露底架。随床销售的床垫面料按床垫资料确认。","optionCodes":[]},"F":{"description":"核对拖床拉出、床面上掀、分区调节及翻床收起的动作，左右联动以机构或型号资料为准。","optionCodes":["BD-上掀储物","BD-其他","BD-分区调节","BD-可拆护栏","BD-床下照明","BD-床体抽屉","BD-床头功能区","BD-床底灯带","BD-抽拉睡位","BD-拖床","BD-无储物","BD-气压上掀储物","BD-组合功能床","BD-通风基座","BD-床架折叠"]}}'::jsonb, '标靠墙边、拉出方向与完整睡位的外廓。', '74e03b9812d18b29dff53d68c93587de'),
('DIVAN_BASE', '床箱底座', '{"A":{"description":"看床架在使用时的外廓，以及床位上下、并排或抽拉的关系。床垫标称宽度不等于床架总宽。","optionCodes":["BD-其他","BD-地台床","BD-并列分体","BD-箱体床","BD-齐边床"]},"B":{"description":"看床头、靠包、床尾和床面分段。装饰分缝不能证明床板可独立调节。","optionCodes":["BD-其他","BD-平板薄床头","BD-床围全包","BD-无床头"]},"C":{"description":"核对床梯、护栏开口、侧围、拖床导向与墙箱铰接，确认附桌是否与床相连。","optionCodes":["BD-侧抽","BD-其他","BD-圆角床边","BD-宽边床沿","BD-床尾抽拉","BD-软包床尾","BD-齐边无床尾"]},"D":{"description":"查看床脚、箱体、排骨架及分区底座各自承托的位置，壁床另核实墙地固定点。","optionCodes":["BD-其他","BD-分区电动底座","BD-单体床基","BD-可换腿安装档位","BD-实木脚","BD-左右分体独立床基","BD-悬浮底座","BD-排骨架床架","BD-板条床基","BD-矮脚","BD-网面承托","BD-落地无脚","BD-金属脚","BD-万向轮脚"]},"E":{"description":"分别看床屏、床帮和外露底架。随床销售的床垫面料按床垫资料确认。","optionCodes":[]},"F":{"description":"核对拖床拉出、床面上掀、分区调节及翻床收起的动作，左右联动以机构或型号资料为准。","optionCodes":["BD-上掀储物","BD-其他","BD-分区调节","BD-床下照明","BD-床体抽屉","BD-床底灯带","BD-无储物","BD-气压上掀储物","BD-通风基座","BD-电动调姿","BD-按摩功能"]}}'::jsonb, '量承托床基，床垫及独立床头另行确认。', '51d32422dc987e448882bd545c35e82e'),
('KIDS_BED', '儿童床', '{"A":{"description":"看床架在使用时的外廓，以及床位上下、并排或抽拉的关系。床垫标称宽度不等于床架总宽。","optionCodes":["BD-上下床","BD-上下错位","BD-其他","BD-内嵌床","BD-半高床/高架床","BD-地台床","BD-带边台延伸床架","BD-并列分体","BD-异形造型床","BD-箱体床","BD-齐边床"]},"B":{"description":"看床头、靠包、床尾和床面分段。装饰分缝不能证明床板可独立调节。","optionCodes":["BD-软包大靠包","BD-拉扣床头","BD-竖琴床头","BD-平板薄床头","BD-折耳靠包","BD-信封床头","BD-云朵床头","BD-拱形床头","BD-卡通造型床头","BD-功能床头","BD-无床头","BD-其他","BD-可调床头","BD-靠背分片","BD-连体床头柜","BD-床围全包","BD-射灯床头","BD-屏风式床头","BD-超宽床头"]},"C":{"description":"核对床梯、护栏开口、侧围、拖床导向与墙箱铰接，确认附桌是否与床相连。","optionCodes":["BD-侧抽","BD-其他","BD-圆角床边","BD-宽边床沿","BD-左右围板","BD-床尾抽拉","BD-护栏开口","BD-立柱床尾","BD-软包床尾","BD-铁艺床尾","BD-高床尾屏","BD-齐边无床尾","BD-弧形床尾","BD-船形床尾"]},"D":{"description":"查看床脚、箱体、排骨架及分区底座各自承托的位置，壁床另核实墙地固定点。","optionCodes":["BD-其他","BD-分区电动底座","BD-单体床基","BD-可换腿安装档位","BD-实木脚","BD-左右分体独立床基","BD-悬浮底座","BD-排骨架床架","BD-板条床基","BD-矮脚","BD-网面承托","BD-落地无脚","BD-金属脚","BD-隐藏滑出脚","BD-万向轮脚"]},"E":{"description":"分别看床屏、床帮和外露底架。随床销售的床垫面料按床垫资料确认。","optionCodes":[]},"F":{"description":"核对拖床拉出、床面上掀、分区调节及翻床收起的动作，左右联动以机构或型号资料为准。","optionCodes":["BD-上掀储物","BD-其他","BD-分区调节","BD-可拆护栏","BD-床下照明","BD-床体抽屉","BD-床头功能区","BD-床底灯带","BD-抽拉睡位","BD-拖床","BD-无储物","BD-气压上掀储物","BD-组合功能床","BD-通风基座","BD-床架折叠"]}}'::jsonb, '核对围栏、阶梯及抽拉睡位，分开量收起和展开占地。', 'fbe21b34ab88dfa78800ac21eafa7030'),
('LOFT_BED', '高架床', '{"A":{"description":"看床架在使用时的外廓，以及床位上下、并排或抽拉的关系。床垫标称宽度不等于床架总宽。","optionCodes":["BD-上下错位","BD-其他","BD-内嵌床","BD-半高床/高架床","BD-异形造型床","BD-箱体床","BD-齐边床"]},"B":{"description":"看床头、靠包、床尾和床面分段。装饰分缝不能证明床板可独立调节。","optionCodes":["BD-软包大靠包","BD-拉扣床头","BD-竖琴床头","BD-平板薄床头","BD-折耳靠包","BD-信封床头","BD-云朵床头","BD-拱形床头","BD-卡通造型床头","BD-功能床头","BD-无床头","BD-其他","BD-可调床头","BD-靠背分片","BD-连体床头柜","BD-床围全包","BD-射灯床头","BD-屏风式床头","BD-超宽床头"]},"C":{"description":"核对床梯、护栏开口、侧围、拖床导向与墙箱铰接，确认附桌是否与床相连。","optionCodes":["BD-侧抽","BD-其他","BD-圆角床边","BD-宽边床沿","BD-左右围板","BD-床尾抽拉","BD-护栏开口","BD-立柱床尾","BD-软包床尾","BD-铁艺床尾","BD-高床尾屏","BD-齐边无床尾","BD-弧形床尾","BD-船形床尾"]},"D":{"description":"查看床脚、箱体、排骨架及分区底座各自承托的位置，壁床另核实墙地固定点。","optionCodes":["BD-其他","BD-单体床基","BD-可换腿安装档位","BD-实木脚","BD-悬浮底座","BD-排骨架床架","BD-板条床基","BD-矮脚","BD-网面承托","BD-落地无脚","BD-金属脚","BD-隐藏滑出脚"]},"E":{"description":"分别看床屏、床帮和外露底架。随床销售的床垫面料按床垫资料确认。","optionCodes":[]},"F":{"description":"核对拖床拉出、床面上掀、分区调节及翻床收起的动作，左右联动以机构或型号资料为准。","optionCodes":["BD-上掀储物","BD-其他","BD-可拆护栏","BD-床下照明","BD-床体抽屉","BD-床头功能区","BD-床底灯带","BD-抽拉睡位","BD-拖床","BD-无储物","BD-气压上掀储物","BD-组合功能床","BD-通风基座"]}}'::jsonb, '分别量上下铺的投影，计入梯子和护栏开口。', '0978301f359f13b9f2748b46068d8304'),
('MURPHY_BED', '壁床/墨菲床', '{"A":{"description":"看床架在使用时的外廓，以及床位上下、并排或抽拉的关系。床垫标称宽度不等于床架总宽。","optionCodes":["BD-其他","BD-内嵌床","BD-横向翻床","BD-箱体床","BD-纵向翻床","BD-齐边床"]},"B":{"description":"看床头、靠包、床尾和床面分段。装饰分缝不能证明床板可独立调节。","optionCodes":["BD-软包大靠包","BD-拉扣床头","BD-竖琴床头","BD-平板薄床头","BD-折耳靠包","BD-信封床头","BD-云朵床头","BD-拱形床头","BD-卡通造型床头","BD-功能床头","BD-无床头","BD-其他","BD-可调床头","BD-靠背分片","BD-连体床头柜","BD-床围全包","BD-射灯床头","BD-屏风式床头","BD-超宽床头"]},"C":{"description":"核对床梯、护栏开口、侧围、拖床导向与墙箱铰接，确认附桌是否与床相连。","optionCodes":["BD-齐边无床尾","BD-高床尾屏","BD-立柱床尾","BD-软包床尾","BD-宽边床沿","BD-圆角床边","BD-铁艺床尾","BD-其他","BD-护栏开口","BD-床尾抽拉","BD-侧抽","BD-同轴铰接","BD-墙箱连接","BD-左右围板","BD-弧形床尾","BD-船形床尾"]},"D":{"description":"查看床脚、箱体、排骨架及分区底座各自承托的位置，壁床另核实墙地固定点。","optionCodes":["BD-单体床基","BD-实木脚","BD-排骨架床架","BD-板条床基","BD-柜体铰接支撑","BD-矮脚","BD-网面承托","BD-落地无脚","BD-金属脚","BD-隐藏滑出脚"]},"E":{"description":"分别看床屏、床帮和外露底架。随床销售的床垫面料按床垫资料确认。","optionCodes":[]},"F":{"description":"核对拖床拉出、床面上掀、分区调节及翻床收起的动作，左右联动以机构或型号资料为准。","optionCodes":["BD-上掀储物","BD-其他","BD-分区调节","BD-可拆护栏","BD-床下照明","BD-床体抽屉","BD-床头功能区","BD-床底灯带","BD-抽拉睡位","BD-无储物","BD-气压上掀储物","BD-组合功能床","BD-翻墙收纳","BD-通风基座"]}}'::jsonb, '记录墙箱厚度、翻下方向、落脚点和转动范围。', 'b3f6a4c327d23a08ffcb8e5b0eae660e'),
('PLATFORM_BED', '平台床', '{"A":{"description":"看床架在使用时的外廓，以及床位上下、并排或抽拉的关系。床垫标称宽度不等于床架总宽。","optionCodes":["BD-其他","BD-内嵌床","BD-地台床","BD-带边台延伸床架","BD-并列分体","BD-异形造型床","BD-箱体床","BD-齐边床"]},"B":{"description":"看床头、靠包、床尾和床面分段。装饰分缝不能证明床板可独立调节。","optionCodes":["BD-软包大靠包","BD-拉扣床头","BD-竖琴床头","BD-平板薄床头","BD-折耳靠包","BD-信封床头","BD-云朵床头","BD-拱形床头","BD-卡通造型床头","BD-功能床头","BD-无床头","BD-其他","BD-可调床头","BD-靠背分片","BD-连体床头柜","BD-床围全包","BD-射灯床头","BD-屏风式床头","BD-超宽床头"]},"C":{"description":"核对床梯、护栏开口、侧围、拖床导向与墙箱铰接，确认附桌是否与床相连。","optionCodes":["BD-侧抽","BD-其他","BD-圆角床边","BD-宽边床沿","BD-左右围板","BD-床尾抽拉","BD-立柱床尾","BD-软包床尾","BD-铁艺床尾","BD-高床尾屏","BD-齐边无床尾","BD-弧形床尾","BD-船形床尾"]},"D":{"description":"查看床脚、箱体、排骨架及分区底座各自承托的位置，壁床另核实墙地固定点。","optionCodes":["BD-其他","BD-分区电动底座","BD-单体床基","BD-可换腿安装档位","BD-实木脚","BD-左右分体独立床基","BD-悬浮底座","BD-排骨架床架","BD-板条床基","BD-矮脚","BD-网面承托","BD-落地无脚","BD-金属脚","BD-万向轮脚","BD-气压升降脚"]},"E":{"description":"分别看床屏、床帮和外露底架。随床销售的床垫面料按床垫资料确认。","optionCodes":[]},"F":{"description":"核对拖床拉出、床面上掀、分区调节及翻床收起的动作，左右联动以机构或型号资料为准。","optionCodes":["BD-上掀储物","BD-其他","BD-分区调节","BD-床下照明","BD-床体抽屉","BD-床头功能区","BD-床底灯带","BD-抽拉睡位","BD-拖床","BD-无储物","BD-气压上掀储物","BD-组合功能床","BD-通风基座","BD-电动调姿","BD-按摩功能","BD-床架折叠"]}}'::jsonb, '量床沿和床头最大外廓，附带边台另计外伸。', 'f71e6291ce9d8b4196514cdf3cbcd4a0'),
('STORAGE_BED', '储物床', '{"A":{"description":"看床架在使用时的外廓，以及床位上下、并排或抽拉的关系。床垫标称宽度不等于床架总宽。","optionCodes":["BD-其他","BD-内嵌床","BD-地台床","BD-带边台延伸床架","BD-并列分体","BD-异形造型床","BD-箱体床","BD-齐边床"]},"B":{"description":"看床头、靠包、床尾和床面分段。装饰分缝不能证明床板可独立调节。","optionCodes":["BD-软包大靠包","BD-拉扣床头","BD-竖琴床头","BD-平板薄床头","BD-折耳靠包","BD-信封床头","BD-云朵床头","BD-拱形床头","BD-卡通造型床头","BD-功能床头","BD-无床头","BD-其他","BD-可调床头","BD-靠背分片","BD-连体床头柜","BD-床围全包","BD-射灯床头","BD-屏风式床头","BD-超宽床头"]},"C":{"description":"核对床梯、护栏开口、侧围、拖床导向与墙箱铰接，确认附桌是否与床相连。","optionCodes":["BD-侧抽","BD-其他","BD-圆角床边","BD-宽边床沿","BD-左右围板","BD-床尾抽拉","BD-立柱床尾","BD-软包床尾","BD-铁艺床尾","BD-高床尾屏","BD-齐边无床尾","BD-弧形床尾","BD-船形床尾"]},"D":{"description":"查看床脚、箱体、排骨架及分区底座各自承托的位置，壁床另核实墙地固定点。","optionCodes":["BD-其他","BD-分区电动底座","BD-单体床基","BD-可换腿安装档位","BD-实木脚","BD-左右分体独立床基","BD-悬浮底座","BD-排骨架床架","BD-板条床基","BD-矮脚","BD-网面承托","BD-落地无脚","BD-金属脚","BD-万向轮脚"]},"E":{"description":"分别看床屏、床帮和外露底架。随床销售的床垫面料按床垫资料确认。","optionCodes":[]},"F":{"description":"核对拖床拉出、床面上掀、分区调节及翻床收起的动作，左右联动以机构或型号资料为准。","optionCodes":["BD-上掀储物","BD-其他","BD-分区调节","BD-床下照明","BD-床体抽屉","BD-床头功能区","BD-床底灯带","BD-抽拉睡位","BD-拖床","BD-气压上掀储物","BD-组合功能床","BD-通风基座"]}}'::jsonb, '按侧抽、床尾抽或上掀方向预留操作空间。', '51600511cdc1db6252592f1f04f239e3'),
('TRUNDLE_BED', '抽拉子床／母子床', '{"A":{"description":"看床架在使用时的外廓，以及床位上下、并排或抽拉的关系。床垫标称宽度不等于床架总宽。","optionCodes":["BD-其他","BD-内嵌床","BD-地台床","BD-带边台延伸床架","BD-并列分体","BD-异形造型床","BD-箱体床","BD-齐边床"]},"B":{"description":"看床头、靠包、床尾和床面分段。装饰分缝不能证明床板可独立调节。","optionCodes":["BD-软包大靠包","BD-拉扣床头","BD-竖琴床头","BD-平板薄床头","BD-折耳靠包","BD-信封床头","BD-云朵床头","BD-拱形床头","BD-卡通造型床头","BD-功能床头","BD-无床头","BD-其他","BD-可调床头","BD-靠背分片","BD-连体床头柜","BD-床围全包","BD-射灯床头","BD-屏风式床头","BD-超宽床头"]},"C":{"description":"核对床梯、护栏开口、侧围、拖床导向与墙箱铰接，确认附桌是否与床相连。","optionCodes":["BD-侧抽","BD-其他","BD-圆角床边","BD-宽边床沿","BD-左右围板","BD-床尾抽拉","BD-护栏开口","BD-立柱床尾","BD-软包床尾","BD-铁艺床尾","BD-高床尾屏","BD-齐边无床尾","BD-弧形床尾","BD-船形床尾"]},"D":{"description":"查看床脚、箱体、排骨架及分区底座各自承托的位置，壁床另核实墙地固定点。","optionCodes":["BD-其他","BD-分区电动底座","BD-单体床基","BD-可换腿安装档位","BD-实木脚","BD-左右分体独立床基","BD-悬浮底座","BD-排骨架床架","BD-板条床基","BD-矮脚","BD-网面承托","BD-落地无脚","BD-金属脚","BD-隐藏滑出脚","BD-万向轮脚"]},"E":{"description":"分别看床屏、床帮和外露底架。随床销售的床垫面料按床垫资料确认。","optionCodes":[]},"F":{"description":"核对拖床拉出、床面上掀、分区调节及翻床收起的动作，左右联动以机构或型号资料为准。","optionCodes":["BD-上掀储物","BD-其他","BD-分区调节","BD-可拆护栏","BD-床下照明","BD-床体抽屉","BD-床头功能区","BD-床底灯带","BD-抽拉睡位","BD-拖床","BD-无储物","BD-气压上掀储物","BD-组合功能床","BD-通风基座","BD-床架折叠"]}}'::jsonb, '标靠墙边、拉出方向与完整睡位的外廓。', '24eff1c5af12504f7cee1cbb634bf169'),
('UPHOLSTERED_BED', '软包床', '{"A":{"description":"看床架在使用时的外廓，以及床位上下、并排或抽拉的关系。床垫标称宽度不等于床架总宽。","optionCodes":["BD-其他","BD-内嵌床","BD-地台床","BD-带边台延伸床架","BD-并列分体","BD-异形造型床","BD-箱体床","BD-齐边床"]},"B":{"description":"看床头、靠包、床尾和床面分段。装饰分缝不能证明床板可独立调节。","optionCodes":["BD-软包大靠包","BD-拉扣床头","BD-竖琴床头","BD-平板薄床头","BD-折耳靠包","BD-信封床头","BD-云朵床头","BD-拱形床头","BD-卡通造型床头","BD-功能床头","BD-无床头","BD-其他","BD-可调床头","BD-靠背分片","BD-连体床头柜","BD-床围全包","BD-射灯床头","BD-屏风式床头","BD-超宽床头"]},"C":{"description":"核对床梯、护栏开口、侧围、拖床导向与墙箱铰接，确认附桌是否与床相连。","optionCodes":["BD-侧抽","BD-其他","BD-圆角床边","BD-宽边床沿","BD-左右围板","BD-床尾抽拉","BD-立柱床尾","BD-软包床尾","BD-铁艺床尾","BD-高床尾屏","BD-齐边无床尾","BD-弧形床尾","BD-船形床尾"]},"D":{"description":"查看床脚、箱体、排骨架及分区底座各自承托的位置，壁床另核实墙地固定点。","optionCodes":["BD-其他","BD-分区电动底座","BD-单体床基","BD-可换腿安装档位","BD-实木脚","BD-左右分体独立床基","BD-悬浮底座","BD-排骨架床架","BD-板条床基","BD-矮脚","BD-网面承托","BD-落地无脚","BD-金属脚","BD-万向轮脚"]},"E":{"description":"分别看床屏、床帮和外露底架。随床销售的床垫面料按床垫资料确认。","optionCodes":[]},"F":{"description":"核对拖床拉出、床面上掀、分区调节及翻床收起的动作，左右联动以机构或型号资料为准。","optionCodes":["BD-上掀储物","BD-其他","BD-分区调节","BD-床下照明","BD-床体抽屉","BD-床头功能区","BD-床底灯带","BD-抽拉睡位","BD-拖床","BD-无储物","BD-气压上掀储物","BD-组合功能床","BD-通风基座","BD-电动调姿","BD-按摩功能"]}}'::jsonb, '量床沿和床头最大外廓，附带边台另计外伸。', 'b11617113d52845e59557a1644455997'),
('ADJUSTABLE_STOOL', '升降吧椅', '{"A":{"description":"看高凳坐面或整条连座的外缘。圆脚盘不能证明坐面为圆形，吧台与中岛适配另查座高。","optionCodes":["BS-其他","BS-前倾站靠","BS-圆形座","BS-斗式包围座","BS-方形座","BS-曲壳座","BS-梯形座","BS-椭圆座","BS-窄背壳座","BS-镂空铁座","BS-马蹄形座","BS-马鞍座"]},"B":{"description":"看背部支撑范围和座壳构成。低腰挡、包围靠背与无背分别判断，拆装背按当前配置记录。","optionCodes":["BS-无靠背","BS-低靠背","BS-高靠背","BS-环抱式靠背","BS-竖条靠背","BS-镂空网格靠背","BS-编织靠背","BS-其他","BS-腰托低背","BS-可翻背","BS-可拆背","BS-张拉网背","BS-全软包","BS-写字托面","BS-开放条板","BS-薄壳背","BS-高围靠背","BS-可倾座面","BS-软包坐面"]},"C":{"description":"看脚圈、踏杆、扶手和锁扣的实际连接。脚圈外伸量需计入布局。","optionCodes":["BS-无扶手","BS-双扶手","BS-一体环绕扶手","BS-小扶手","BS-环形扶手","BS-其他","BS-脚踏环","BS-前横杆踏脚","BS-围框踏脚","BS-扶手前伸","BS-折叠锁扣","BS-连排扣","BS-侧置小几","BS-扶手","BS-侧把手"]},"D":{"description":"从坐面下方查立柱、分腿、圆盘或星脚，核对轮与脚垫。升降方式看气杆或螺杆。","optionCodes":["BS-三脚底座","BS-中央柱底座","BS-五星固定脚垫","BS-五星滚轮","BS-五星脚底座","BS-其他","BS-单柱圆盘底座","BS-四直腿","BS-四脚底座","BS-固定地装底盘","BS-圆盘底座","BS-圆盘转座","BS-带脚圈五星底","BS-摇摆底盘","BS-气压升降底座","BS-螺旋升降底座","BS-锁止四脚"]},"E":{"description":"分别核对座面、靠背、踏脚和底座表层。金属亮面不能证明是不锈钢。","optionCodes":[]},"F":{"description":"看座面是否升降、回转或自动回位。脚圈与座面同升同降和脚圈单独调高要分别验证。","optionCodes":["BS-无软包","BS-薄垫","BS-厚软包","BS-绗缝","BS-拉扣","BS-其他","BS-旋转","BS-自动回位","BS-折叠","BS-叠放","BS-升降","BS-脚踏高度可调","BS-坐垫可拆洗","BS-分档回位","BS-脚圈同步升降，按型号资料确认","BS-移动","BS-储物","BS-坐站过渡"]}}'::jsonb, '记录座高调节范围和脚踏位置，调整高度不改变腿数。', '2221f5ac0ad14f44bc3dca294c77c4e5'),
('BACKLESS_STOOL', '无靠背高凳', '{"A":{"description":"看高凳坐面或整条连座的外缘。圆脚盘不能证明坐面为圆形，吧台与中岛适配另查座高。","optionCodes":["BS-其他","BS-前倾站靠","BS-圆形座","BS-方形座","BS-梯形座","BS-椭圆座","BS-镂空铁座","BS-长条座","BS-马蹄形座","BS-马鞍座","BS-曲壳座"]},"B":{"description":"看背部支撑范围和座壳构成。低腰挡、包围靠背与无背分别判断，拆装背按当前配置记录。","optionCodes":["BS-全软包","BS-其他","BS-可倾座面","BS-开放条板","BS-无靠背","BS-软包坐面"]},"C":{"description":"看脚圈、踏杆、扶手和锁扣的实际连接。脚圈外伸量需计入布局。","optionCodes":["BS-侧把手","BS-其他","BS-前横杆踏脚","BS-围框踏脚","BS-折叠锁扣","BS-无扶手","BS-脚踏环"]},"D":{"description":"从坐面下方查立柱、分腿、圆盘或星脚，核对轮与脚垫。升降方式看气杆或螺杆。","optionCodes":["BS-气压升降底座","BS-四脚底座","BS-单柱圆盘底座","BS-五星脚底座","BS-螺旋升降底座","BS-雪橇脚底座","BS-三脚底座","BS-其他","BS-锁止四脚","BS-折叠交叉架","BS-带脚圈五星底","BS-固定地装底盘","BS-中央柱底座","BS-四直腿","BS-长梁承重","BS-圆盘底座","BS-五星固定脚垫","BS-五星滚轮","BS-圆盘转座","BS-摇摆底盘"]},"E":{"description":"分别核对座面、靠背、踏脚和底座表层。金属亮面不能证明是不锈钢。","optionCodes":[]},"F":{"description":"看座面是否升降、回转或自动回位。脚圈与座面同升同降和脚圈单独调高要分别验证。","optionCodes":["BS-无软包","BS-薄垫","BS-厚软包","BS-绗缝","BS-拉扣","BS-其他","BS-旋转","BS-自动回位","BS-折叠","BS-叠放","BS-升降","BS-脚踏高度可调","BS-坐垫可拆洗","BS-分档回位","BS-脚圈同步升降，按型号资料确认","BS-移动","BS-储物","BS-坐站过渡"]}}'::jsonb, '无独立靠背，核对座面、脚圈和底盘的最大外径。', '672aa39c0a51e4b730afc5fac1cf1e5c'),
('COUNTER_STOOL', '中岛凳', '{"A":{"description":"看高凳坐面或整条连座的外缘。圆脚盘不能证明坐面为圆形，吧台与中岛适配另查座高。","optionCodes":["BS-其他","BS-圆形座","BS-斗式包围座","BS-方形座","BS-曲壳座","BS-梯形座","BS-椭圆座","BS-窄背壳座","BS-镂空铁座","BS-长条座","BS-马蹄形座","BS-马鞍座"]},"B":{"description":"看背部支撑范围和座壳构成。低腰挡、包围靠背与无背分别判断，拆装背按当前配置记录。","optionCodes":["BS-无靠背","BS-低靠背","BS-高靠背","BS-环抱式靠背","BS-竖条靠背","BS-镂空网格靠背","BS-编织靠背","BS-其他","BS-腰托低背","BS-可翻背","BS-可拆背","BS-张拉网背","BS-全软包","BS-写字托面","BS-开放条板","BS-薄壳背","BS-高围靠背","BS-可倾座面","BS-软包坐面"]},"C":{"description":"看脚圈、踏杆、扶手和锁扣的实际连接。脚圈外伸量需计入布局。","optionCodes":["BS-无扶手","BS-双扶手","BS-一体环绕扶手","BS-小扶手","BS-环形扶手","BS-其他","BS-脚踏环","BS-前横杆踏脚","BS-围框踏脚","BS-扶手前伸","BS-折叠锁扣","BS-连排扣","BS-侧置小几","BS-扶手","BS-侧把手"]},"D":{"description":"从坐面下方查立柱、分腿、圆盘或星脚，核对轮与脚垫。升降方式看气杆或螺杆。","optionCodes":["BS-三脚底座","BS-中央柱底座","BS-五星固定脚垫","BS-五星滚轮","BS-五星脚底座","BS-其他","BS-单柱圆盘底座","BS-四直腿","BS-四脚底座","BS-固定地装底盘","BS-圆盘底座","BS-圆盘转座","BS-带脚圈五星底","BS-折叠交叉架","BS-摇摆底盘","BS-气压升降底座","BS-螺旋升降底座","BS-锁止四脚","BS-雪橇脚底座"]},"E":{"description":"分别核对座面、靠背、踏脚和底座表层。金属亮面不能证明是不锈钢。","optionCodes":[]},"F":{"description":"看座面是否升降、回转或自动回位。脚圈与座面同升同降和脚圈单独调高要分别验证。","optionCodes":["BS-储物","BS-其他","BS-分档回位","BS-升降","BS-厚软包","BS-叠放","BS-坐垫可拆洗","BS-折叠","BS-拉扣","BS-旋转","BS-无软包","BS-移动","BS-绗缝","BS-脚圈同步升降，按型号资料确认","BS-脚踏高度可调","BS-自动回位","BS-薄垫"]}}'::jsonb, '按中岛台下净高核对座高、扶手和踏杆。', '23e3a7e4e0cb7bb154ef1a843d94ad97'),
('BAMBOO_BLIND', '竹帘', '{"A":{"description":"先看帘体形式，再按安装图判断直窗、转角、飘窗或弧形轨迹。布帘褶皱不改变轨道走向。","optionCodes":["CW-L形","CW-U形飘窗","CW-单跨直线","CW-异形/其他","CW-异形窗","CW-弧形","CW-斜顶窗","CW-卷帘","CW-罗马帘"]},"B":{"description":"查看罩盒、卷筒、帘头、叶片和端盖。卷筒藏在盒内与整套装在窗洞内分开判断。","optionCodes":["CW-单层帘头","CW-带侧槽盒","CW-异形/其他","CW-明装帘头","CW-盒式帘头","CW-顶藏盒","CW-内装卷筒","CW-明装卷筒"]},"C":{"description":"面对窗户核对收帘方向、帘层数量及中缝搭接。左右两幅并排不算前后两层。","optionCodes":["CW-分幅拼接","CW-单层","CW-平面垂落","CW-异形/其他"]},"D":{"description":"核对顶装或壁装、窗洞内外与轨道数量。侧导轨和主承重轨分别记录。","optionCodes":["CW-侧导轨","CW-壁装","CW-壁装轨道","CW-对角连接","CW-导帘侧槽","CW-嵌入帘盒","CW-底部固定","CW-异形/其他","CW-弯曲轨道","CW-拉珠/拉绳","CW-电动轨道","CW-窗框内装","CW-隐藏轨道","CW-顶装","CW-顶装轨道","CW-卷帘槽盒"]},"E":{"description":"查看布面、纱、叶片和轨道材质。遮光率、阻燃等性能需对应资料。","optionCodes":[]},"F":{"description":"按实际动作区分卷收、升降、横移和旋叶。拉珠、直接手拉和电机驱动分别确认。","optionCodes":["CW-上沿可调","CW-下沿可调","CW-侧导","CW-全遮光","CW-可水洗","CW-吸音","CW-异形/其他","CW-快拆清洁","CW-手拉","CW-日夜双层","CW-普通遮光","CW-电动","CW-纯装饰","CW-透光不透人","CW-防遮光缝","CW-阻燃","CW-隔热","CW-高遮光"]}}'::jsonb, '量卷筒和帘布净宽，标侧槽、操作侧及卷收高度。', '18ab1790fd659c59eb579f765c46a880'),
('CELLULAR_SHADE', '蜂巢帘', '{"A":{"description":"先看帘体形式，再按安装图判断直窗、转角、飘窗或弧形轨迹。布帘褶皱不改变轨道走向。","optionCodes":["CW-L形","CW-U形飘窗","CW-单跨直线","CW-异形/其他","CW-异形窗","CW-弧形","CW-斜顶窗","CW-蜂巢帘"]},"B":{"description":"查看罩盒、卷筒、帘头、叶片和端盖。卷筒藏在盒内与整套装在窗洞内分开判断。","optionCodes":["CW-单层帘头","CW-带侧槽盒","CW-异形/其他","CW-明装帘头","CW-盒式帘头","CW-顶藏盒"]},"C":{"description":"面对窗户核对收帘方向、帘层数量及中缝搭接。左右两幅并排不算前后两层。","optionCodes":["CW-分幅拼接","CW-单层","CW-平面垂落","CW-异形/其他"]},"D":{"description":"核对顶装或壁装、窗洞内外与轨道数量。侧导轨和主承重轨分别记录。","optionCodes":["CW-侧导轨","CW-壁装","CW-壁装轨道","CW-对角连接","CW-导帘侧槽","CW-嵌入帘盒","CW-底部固定","CW-异形/其他","CW-弯曲轨道","CW-拉珠/拉绳","CW-电动轨道","CW-窗框内装","CW-隐藏轨道","CW-顶装","CW-顶装轨道"]},"E":{"description":"查看布面、纱、叶片和轨道材质。遮光率、阻燃等性能需对应资料。","optionCodes":[]},"F":{"description":"按实际动作区分卷收、升降、横移和旋叶。拉珠、直接手拉和电机驱动分别确认。","optionCodes":["CW-上沿可调","CW-下沿可调","CW-侧导","CW-全遮光","CW-可水洗","CW-吸音","CW-异形/其他","CW-快拆清洁","CW-手拉","CW-日夜双层","CW-普通遮光","CW-电动","CW-纯装饰","CW-透光不透人","CW-防遮光缝","CW-阻燃","CW-隔热","CW-高遮光"]}}'::jsonb, '核对帘头、侧导和帘体叠起高度。', 'a91d8751557c4d55782004332ad32c98'),
('CURTAIN_TRACK', '独立帘轨／帘杆', '{"A":{"description":"先看帘体形式，再按安装图判断直窗、转角、飘窗或弧形轨迹。布帘褶皱不改变轨道走向。","optionCodes":["CW-L形","CW-U形飘窗","CW-单跨直线","CW-异形/其他","CW-异形窗","CW-弧形","CW-斜顶窗"]},"B":{"description":"查看罩盒、卷筒、帘头、叶片和端盖。卷筒藏在盒内与整套装在窗洞内分开判断。","optionCodes":["CW-单层帘头","CW-双轨帘头","CW-带侧槽盒","CW-异形/其他","CW-明装帘头","CW-盒式帘头","CW-轨道带","CW-顶藏盒"]},"C":{"description":"面对窗户核对收帘方向、帘层数量及中缝搭接。左右两幅并排不算前后两层。","optionCodes":["CW-中部重叠","CW-分幅串轨","CW-单扇右收","CW-单扇左收","CW-单边开合","CW-双轨两层独立收拢","CW-左右对开","CW-异形/其他","CW-弧轨转角接头"]},"D":{"description":"核对顶装或壁装、窗洞内外与轨道数量。侧导轨和主承重轨分别记录。","optionCodes":["CW-侧导轨","CW-壁装","CW-壁装轨道","CW-对角连接","CW-导帘侧槽","CW-嵌入帘盒","CW-底部固定","CW-异形/其他","CW-弯曲轨道","CW-拉珠/拉绳","CW-电动轨道","CW-窗帘杆","CW-窗框内装","CW-重叠双轨","CW-隐藏轨道","CW-顶装","CW-顶装轨道"]},"E":{"description":"查看布面、纱、叶片和轨道材质。遮光率、阻燃等性能需对应资料。","optionCodes":[]},"F":{"description":"按实际动作区分卷收、升降、横移和旋叶。拉珠、直接手拉和电机驱动分别确认。","optionCodes":["CW-侧导","CW-单向收帘","CW-双向收帘","CW-异形/其他","CW-快拆清洁","CW-手拉","CW-电动"]}}'::jsonb, '按轨杆中心线标直段、弯点和接头，独立轨杆不推断帘布性能。', 'dc85415fcf378714b59f558b45c2fe1e'),
('DRAPE_CURTAIN', '布艺窗帘', '{"A":{"description":"先看帘体形式，再按安装图判断直窗、转角、飘窗或弧形轨迹。布帘褶皱不改变轨道走向。","optionCodes":["CW-L形","CW-U形飘窗","CW-单跨直线","CW-异形/其他","CW-异形窗","CW-弧形","CW-斜顶窗","CW-布艺开合帘"]},"B":{"description":"查看罩盒、卷筒、帘头、叶片和端盖。卷筒藏在盒内与整套装在窗洞内分开判断。","optionCodes":["CW-单层帘头","CW-双轨帘头","CW-四爪/多褶","CW-带侧槽盒","CW-异形/其他","CW-打孔环","CW-挂钩打褶","CW-明装帘头","CW-波浪帘","CW-盒式帘头","CW-穿杆","CW-轨道带","CW-顶藏盒"]},"C":{"description":"面对窗户核对收帘方向、帘层数量及中缝搭接。左右两幅并排不算前后两层。","optionCodes":["CW-单层","CW-双层布纱","CW-左右对开","CW-单边开合","CW-连续波浪","CW-平面垂落","CW-分幅拼接","CW-异形/其他","CW-单扇左收","CW-单扇右收","CW-中部重叠","CW-分幅串轨","CW-多层布纱","CW-单边布堆","CW-双边分堆","CW-双轨两层独立收拢","CW-弧轨转角接头"]},"D":{"description":"核对顶装或壁装、窗洞内外与轨道数量。侧导轨和主承重轨分别记录。","optionCodes":["CW-侧导轨","CW-壁装","CW-壁装轨道","CW-对角连接","CW-导帘侧槽","CW-嵌入帘盒","CW-底部固定","CW-异形/其他","CW-弯曲轨道","CW-拉珠/拉绳","CW-电动轨道","CW-窗帘杆","CW-窗框内装","CW-重叠双轨","CW-隐藏轨道","CW-顶装","CW-顶装轨道"]},"E":{"description":"查看布面、纱、叶片和轨道材质。遮光率、阻燃等性能需对应资料。","optionCodes":[]},"F":{"description":"按实际动作区分卷收、升降、横移和旋叶。拉珠、直接手拉和电机驱动分别确认。","optionCodes":["CW-普通遮光","CW-高遮光","CW-全遮光","CW-透光不透人","CW-纯装饰","CW-隔热","CW-吸音","CW-电动","CW-阻燃","CW-可水洗","CW-异形/其他","CW-日夜双层","CW-手拉","CW-侧导","CW-防遮光缝","CW-快拆清洁","CW-单向收帘","CW-双向收帘","CW-上沿可调","CW-下沿可调"]}}'::jsonb, '标轨道走向、布堆侧和双层帘间距。', '56a7862513ec61d1d2ae95758307d9a3'),
('INTERIOR_SHUTTER', '室内百叶窗板', '{"A":{"description":"先看帘体形式，再按安装图判断直窗、转角、飘窗或弧形轨迹。布帘褶皱不改变轨道走向。","optionCodes":["CW-L形","CW-U形飘窗","CW-单跨直线","CW-异形/其他","CW-异形窗","CW-弧形","CW-斜顶窗","CW-百叶帘"]},"B":{"description":"查看罩盒、卷筒、帘头、叶片和端盖。卷筒藏在盒内与整套装在窗洞内分开判断。","optionCodes":["CW-单层帘头","CW-带侧槽盒","CW-异形/其他","CW-明装帘头","CW-盒式帘头","CW-顶藏盒"]},"C":{"description":"面对窗户核对收帘方向、帘层数量及中缝搭接。左右两幅并排不算前后两层。","optionCodes":["CW-分幅拼接","CW-单层","CW-单扇右收","CW-单扇左收","CW-单边开合","CW-左右对开","CW-平面垂落","CW-异形/其他"]},"D":{"description":"核对顶装或壁装、窗洞内外与轨道数量。侧导轨和主承重轨分别记录。","optionCodes":["CW-侧导轨","CW-壁装","CW-壁装轨道","CW-对角连接","CW-导帘侧槽","CW-嵌入帘盒","CW-底部固定","CW-异形/其他","CW-弯曲轨道","CW-拉珠/拉绳","CW-电动轨道","CW-窗框内装","CW-隐藏轨道","CW-顶装","CW-顶装轨道"]},"E":{"description":"查看布面、纱、叶片和轨道材质。遮光率、阻燃等性能需对应资料。","optionCodes":[]},"F":{"description":"按实际动作区分卷收、升降、横移和旋叶。拉珠、直接手拉和电机驱动分别确认。","optionCodes":["CW-普通遮光","CW-高遮光","CW-全遮光","CW-透光不透人","CW-纯装饰","CW-隔热","CW-吸音","CW-电动","CW-阻燃","CW-可水洗","CW-异形/其他","CW-日夜双层","CW-手拉","CW-侧导","CW-防遮光缝","CW-快拆清洁","CW-单向收帘","CW-双向收帘","CW-上沿可调","CW-下沿可调"]}}'::jsonb, '记录叶片方向、开合轨迹及窗洞内外安装位置。', '35c545e3edb6c5f3e271c22abfed4e6d'),
('PANEL_TRACK_CURTAIN', '滑轨面板帘', '{"A":{"description":"先看帘体形式，再按安装图判断直窗、转角、飘窗或弧形轨迹。布帘褶皱不改变轨道走向。","optionCodes":["CW-L形","CW-U形飘窗","CW-单跨直线","CW-异形/其他","CW-异形窗","CW-弧形","CW-斜顶窗","CW-面板帘","CW-重叠面板组"]},"B":{"description":"查看罩盒、卷筒、帘头、叶片和端盖。卷筒藏在盒内与整套装在窗洞内分开判断。","optionCodes":["CW-单层帘头","CW-带侧槽盒","CW-异形/其他","CW-明装帘头","CW-盒式帘头","CW-顶藏盒","CW-双轨帘头","CW-轨道带"]},"C":{"description":"面对窗户核对收帘方向、帘层数量及中缝搭接。左右两幅并排不算前后两层。","optionCodes":["CW-中部重叠","CW-分幅串轨","CW-分幅拼接","CW-单层","CW-单扇右收","CW-单扇左收","CW-单边布堆","CW-单边开合","CW-双轨两层独立收拢","CW-双边分堆","CW-左右对开","CW-平面垂落","CW-异形/其他","CW-弧轨转角接头"]},"D":{"description":"核对顶装或壁装、窗洞内外与轨道数量。侧导轨和主承重轨分别记录。","optionCodes":["CW-侧导轨","CW-壁装","CW-壁装轨道","CW-对角连接","CW-导帘侧槽","CW-嵌入帘盒","CW-底部固定","CW-异形/其他","CW-弯曲轨道","CW-拉珠/拉绳","CW-电动轨道","CW-窗框内装","CW-重叠双轨","CW-隐藏轨道","CW-顶装","CW-顶装轨道"]},"E":{"description":"查看布面、纱、叶片和轨道材质。遮光率、阻燃等性能需对应资料。","optionCodes":[]},"F":{"description":"按实际动作区分卷收、升降、横移和旋叶。拉珠、直接手拉和电机驱动分别确认。","optionCodes":["CW-普通遮光","CW-高遮光","CW-全遮光","CW-透光不透人","CW-纯装饰","CW-隔热","CW-吸音","CW-电动","CW-阻燃","CW-可水洗","CW-异形/其他","CW-日夜双层","CW-手拉","CW-侧导","CW-防遮光缝","CW-快拆清洁","CW-单向收帘","CW-双向收帘","CW-上沿可调","CW-下沿可调"]}}'::jsonb, '量串轨、面板重叠和单边或双边收拢宽度。', '98fd1c64e8e73729537dc6d4a107b9ef'),
('ROLLER_BLIND', '卷帘', '{"A":{"description":"先看帘体形式，再按安装图判断直窗、转角、飘窗或弧形轨迹。布帘褶皱不改变轨道走向。","optionCodes":["CW-L形","CW-U形飘窗","CW-单跨直线","CW-异形/其他","CW-异形窗","CW-弧形","CW-斜顶窗","CW-卷帘"]},"B":{"description":"查看罩盒、卷筒、帘头、叶片和端盖。卷筒藏在盒内与整套装在窗洞内分开判断。","optionCodes":["CW-单层帘头","CW-带侧槽盒","CW-异形/其他","CW-明装帘头","CW-盒式帘头","CW-顶藏盒","CW-内装卷筒","CW-明装卷筒"]},"C":{"description":"面对窗户核对收帘方向、帘层数量及中缝搭接。左右两幅并排不算前后两层。","optionCodes":["CW-分幅拼接","CW-单层","CW-平面垂落","CW-异形/其他"]},"D":{"description":"核对顶装或壁装、窗洞内外与轨道数量。侧导轨和主承重轨分别记录。","optionCodes":["CW-侧导轨","CW-壁装","CW-壁装轨道","CW-对角连接","CW-导帘侧槽","CW-嵌入帘盒","CW-底部固定","CW-异形/其他","CW-弯曲轨道","CW-拉珠/拉绳","CW-电动轨道","CW-窗框内装","CW-隐藏轨道","CW-顶装","CW-顶装轨道","CW-卷帘槽盒"]},"E":{"description":"查看布面、纱、叶片和轨道材质。遮光率、阻燃等性能需对应资料。","optionCodes":[]},"F":{"description":"按实际动作区分卷收、升降、横移和旋叶。拉珠、直接手拉和电机驱动分别确认。","optionCodes":["CW-上沿可调","CW-下沿可调","CW-侧导","CW-全遮光","CW-可水洗","CW-吸音","CW-异形/其他","CW-快拆清洁","CW-手拉","CW-日夜双层","CW-普通遮光","CW-电动","CW-纯装饰","CW-透光不透人","CW-防遮光缝","CW-阻燃","CW-隔热","CW-高遮光"]}}'::jsonb, '量卷筒和帘布净宽，标侧槽、操作侧及卷收高度。', '35221940eab0554db6112cbf50c3aef3'),
('ROMAN_SHADE', '罗马帘', '{"A":{"description":"先看帘体形式，再按安装图判断直窗、转角、飘窗或弧形轨迹。布帘褶皱不改变轨道走向。","optionCodes":["CW-L形","CW-U形飘窗","CW-单跨直线","CW-异形/其他","CW-异形窗","CW-弧形","CW-斜顶窗","CW-罗马帘"]},"B":{"description":"查看罩盒、卷筒、帘头、叶片和端盖。卷筒藏在盒内与整套装在窗洞内分开判断。","optionCodes":["CW-单层帘头","CW-带侧槽盒","CW-异形/其他","CW-明装帘头","CW-盒式帘头","CW-顶藏盒"]},"C":{"description":"面对窗户核对收帘方向、帘层数量及中缝搭接。左右两幅并排不算前后两层。","optionCodes":["CW-分幅拼接","CW-单层","CW-平面垂落","CW-异形/其他"]},"D":{"description":"核对顶装或壁装、窗洞内外与轨道数量。侧导轨和主承重轨分别记录。","optionCodes":["CW-侧导轨","CW-壁装","CW-壁装轨道","CW-对角连接","CW-导帘侧槽","CW-嵌入帘盒","CW-底部固定","CW-异形/其他","CW-弯曲轨道","CW-拉珠/拉绳","CW-电动轨道","CW-窗框内装","CW-隐藏轨道","CW-顶装","CW-顶装轨道"]},"E":{"description":"查看布面、纱、叶片和轨道材质。遮光率、阻燃等性能需对应资料。","optionCodes":[]},"F":{"description":"按实际动作区分卷收、升降、横移和旋叶。拉珠、直接手拉和电机驱动分别确认。","optionCodes":["CW-上沿可调","CW-下沿可调","CW-侧导","CW-全遮光","CW-可水洗","CW-吸音","CW-异形/其他","CW-快拆清洁","CW-手拉","CW-日夜双层","CW-普通遮光","CW-电动","CW-纯装饰","CW-透光不透人","CW-防遮光缝","CW-阻燃","CW-隔热","CW-高遮光"]}}'::jsonb, '核对帘头、侧导和帘体叠起高度。', 'fff86210495a933eeb9e08643facc63c'),
('SHEER_CURTAIN', '纱帘', '{"A":{"description":"先看帘体形式，再按安装图判断直窗、转角、飘窗或弧形轨迹。布帘褶皱不改变轨道走向。","optionCodes":["CW-L形","CW-U形飘窗","CW-单跨直线","CW-异形/其他","CW-异形窗","CW-弧形","CW-斜顶窗","CW-纱帘"]},"B":{"description":"查看罩盒、卷筒、帘头、叶片和端盖。卷筒藏在盒内与整套装在窗洞内分开判断。","optionCodes":["CW-单层帘头","CW-双轨帘头","CW-四爪/多褶","CW-带侧槽盒","CW-异形/其他","CW-打孔环","CW-挂钩打褶","CW-明装帘头","CW-波浪帘","CW-盒式帘头","CW-穿杆","CW-轨道带","CW-顶藏盒"]},"C":{"description":"面对窗户核对收帘方向、帘层数量及中缝搭接。左右两幅并排不算前后两层。","optionCodes":["CW-单层","CW-双层布纱","CW-左右对开","CW-单边开合","CW-连续波浪","CW-平面垂落","CW-分幅拼接","CW-异形/其他","CW-单扇左收","CW-单扇右收","CW-中部重叠","CW-分幅串轨","CW-多层布纱","CW-单边布堆","CW-双边分堆","CW-双轨两层独立收拢","CW-弧轨转角接头"]},"D":{"description":"核对顶装或壁装、窗洞内外与轨道数量。侧导轨和主承重轨分别记录。","optionCodes":["CW-侧导轨","CW-壁装","CW-壁装轨道","CW-对角连接","CW-导帘侧槽","CW-嵌入帘盒","CW-底部固定","CW-异形/其他","CW-弯曲轨道","CW-拉珠/拉绳","CW-电动轨道","CW-窗帘杆","CW-窗框内装","CW-重叠双轨","CW-隐藏轨道","CW-顶装","CW-顶装轨道"]},"E":{"description":"查看布面、纱、叶片和轨道材质。遮光率、阻燃等性能需对应资料。","optionCodes":[]},"F":{"description":"按实际动作区分卷收、升降、横移和旋叶。拉珠、直接手拉和电机驱动分别确认。","optionCodes":["CW-上沿可调","CW-下沿可调","CW-侧导","CW-单向收帘","CW-双向收帘","CW-可水洗","CW-吸音","CW-异形/其他","CW-快拆清洁","CW-手拉","CW-日夜双层","CW-电动","CW-纯装饰","CW-透光不透人","CW-防遮光缝","CW-阻燃","CW-隔热"]}}'::jsonb, '标轨道走向、布堆侧和双层帘间距。', 'd9653b42e652b2581712a3933b843b0c'),
('VENETIAN_BLIND', '百叶帘', '{"A":{"description":"先看帘体形式，再按安装图判断直窗、转角、飘窗或弧形轨迹。布帘褶皱不改变轨道走向。","optionCodes":["CW-L形","CW-U形飘窗","CW-单跨直线","CW-异形/其他","CW-异形窗","CW-弧形","CW-斜顶窗","CW-百叶帘"]},"B":{"description":"查看罩盒、卷筒、帘头、叶片和端盖。卷筒藏在盒内与整套装在窗洞内分开判断。","optionCodes":["CW-单层帘头","CW-带侧槽盒","CW-异形/其他","CW-明装帘头","CW-盒式帘头","CW-顶藏盒"]},"C":{"description":"面对窗户核对收帘方向、帘层数量及中缝搭接。左右两幅并排不算前后两层。","optionCodes":["CW-分幅拼接","CW-单层","CW-单扇右收","CW-单扇左收","CW-单边开合","CW-左右对开","CW-平面垂落","CW-异形/其他"]},"D":{"description":"核对顶装或壁装、窗洞内外与轨道数量。侧导轨和主承重轨分别记录。","optionCodes":["CW-侧导轨","CW-壁装","CW-壁装轨道","CW-对角连接","CW-导帘侧槽","CW-嵌入帘盒","CW-底部固定","CW-异形/其他","CW-弯曲轨道","CW-拉珠/拉绳","CW-电动轨道","CW-窗框内装","CW-隐藏轨道","CW-顶装","CW-顶装轨道"]},"E":{"description":"查看布面、纱、叶片和轨道材质。遮光率、阻燃等性能需对应资料。","optionCodes":[]},"F":{"description":"按实际动作区分卷收、升降、横移和旋叶。拉珠、直接手拉和电机驱动分别确认。","optionCodes":["CW-普通遮光","CW-高遮光","CW-全遮光","CW-透光不透人","CW-纯装饰","CW-隔热","CW-吸音","CW-电动","CW-阻燃","CW-可水洗","CW-异形/其他","CW-日夜双层","CW-手拉","CW-侧导","CW-防遮光缝","CW-快拆清洁","CW-单向收帘","CW-双向收帘","CW-上沿可调","CW-下沿可调"]}}'::jsonb, '记录叶片方向、开合轨迹及窗洞内外安装位置。', '3b64a5b6e87bbb8d333990224bd09896'),
('VERTICAL_BLIND', '垂直帘', '{"A":{"description":"先看帘体形式，再按安装图判断直窗、转角、飘窗或弧形轨迹。布帘褶皱不改变轨道走向。","optionCodes":["CW-L形","CW-U形飘窗","CW-单跨直线","CW-异形/其他","CW-异形窗","CW-弧形","CW-斜顶窗","CW-垂直帘"]},"B":{"description":"查看罩盒、卷筒、帘头、叶片和端盖。卷筒藏在盒内与整套装在窗洞内分开判断。","optionCodes":["CW-单层帘头","CW-带侧槽盒","CW-异形/其他","CW-明装帘头","CW-盒式帘头","CW-顶藏盒","CW-双轨帘头","CW-轨道带"]},"C":{"description":"面对窗户核对收帘方向、帘层数量及中缝搭接。左右两幅并排不算前后两层。","optionCodes":["CW-中部重叠","CW-分幅串轨","CW-分幅拼接","CW-单层","CW-单扇右收","CW-单扇左收","CW-单边布堆","CW-单边开合","CW-双轨两层独立收拢","CW-双边分堆","CW-左右对开","CW-平面垂落","CW-异形/其他","CW-弧轨转角接头"]},"D":{"description":"核对顶装或壁装、窗洞内外与轨道数量。侧导轨和主承重轨分别记录。","optionCodes":["CW-侧导轨","CW-壁装","CW-壁装轨道","CW-对角连接","CW-导帘侧槽","CW-嵌入帘盒","CW-底部固定","CW-异形/其他","CW-弯曲轨道","CW-拉珠/拉绳","CW-电动轨道","CW-窗框内装","CW-重叠双轨","CW-隐藏轨道","CW-顶装","CW-顶装轨道"]},"E":{"description":"查看布面、纱、叶片和轨道材质。遮光率、阻燃等性能需对应资料。","optionCodes":[]},"F":{"description":"按实际动作区分卷收、升降、横移和旋叶。拉珠、直接手拉和电机驱动分别确认。","optionCodes":["CW-普通遮光","CW-高遮光","CW-全遮光","CW-透光不透人","CW-纯装饰","CW-隔热","CW-吸音","CW-电动","CW-阻燃","CW-可水洗","CW-异形/其他","CW-日夜双层","CW-手拉","CW-侧导","CW-防遮光缝","CW-快拆清洁","CW-单向收帘","CW-双向收帘","CW-上沿可调","CW-下沿可调"]}}'::jsonb, '量串轨、面板重叠和单边或双边收拢宽度。', 'b8f400353a5d6ac62631b7a202baf40a'),
('ZEBRA_BLIND', '斑马帘/柔纱帘', '{"A":{"description":"先看帘体形式，再按安装图判断直窗、转角、飘窗或弧形轨迹。布帘褶皱不改变轨道走向。","optionCodes":["CW-L形","CW-U形飘窗","CW-单跨直线","CW-异形/其他","CW-异形窗","CW-弧形","CW-斜顶窗","CW-柔纱帘"]},"B":{"description":"查看罩盒、卷筒、帘头、叶片和端盖。卷筒藏在盒内与整套装在窗洞内分开判断。","optionCodes":["CW-单层帘头","CW-带侧槽盒","CW-异形/其他","CW-明装帘头","CW-盒式帘头","CW-顶藏盒","CW-内装卷筒","CW-明装卷筒"]},"C":{"description":"面对窗户核对收帘方向、帘层数量及中缝搭接。左右两幅并排不算前后两层。","optionCodes":["CW-分幅拼接","CW-单层","CW-平面垂落","CW-异形/其他"]},"D":{"description":"核对顶装或壁装、窗洞内外与轨道数量。侧导轨和主承重轨分别记录。","optionCodes":["CW-侧导轨","CW-壁装","CW-壁装轨道","CW-对角连接","CW-导帘侧槽","CW-嵌入帘盒","CW-底部固定","CW-异形/其他","CW-弯曲轨道","CW-拉珠/拉绳","CW-电动轨道","CW-窗框内装","CW-隐藏轨道","CW-顶装","CW-顶装轨道","CW-卷帘槽盒"]},"E":{"description":"查看布面、纱、叶片和轨道材质。遮光率、阻燃等性能需对应资料。","optionCodes":[]},"F":{"description":"按实际动作区分卷收、升降、横移和旋叶。拉珠、直接手拉和电机驱动分别确认。","optionCodes":["CW-上沿可调","CW-下沿可调","CW-侧导","CW-全遮光","CW-可水洗","CW-吸音","CW-异形/其他","CW-快拆清洁","CW-手拉","CW-日夜双层","CW-普通遮光","CW-电动","CW-纯装饰","CW-透光不透人","CW-防遮光缝","CW-阻燃","CW-隔热","CW-高遮光"]}}'::jsonb, '量卷筒和帘布净宽，标侧槽、操作侧及卷收高度。', '57d9f60ba7f30c459408a3e110e42839'),
('COMPUTER_DESK', '电脑桌', '{"A":{"description":"按使用时的完整工作面判断直线、转角与柜桌组合。收起的翻板按展开图复核。","optionCodes":["DK-L型转角","DK-U形","DK-一字矩形","DK-上架一体","DK-书桌书柜组合","DK-半圆靠墙","DK-双人长桌","DK-异形/其他","DK-弧形/曲线","DK-柜桌一体","DK-模块组合","DK-窄长壁靠"]},"B":{"description":"看工作面分区、斜板、架高面、柜内翻板和键盘托。分辨可动板块与固定高差。","optionCodes":["DK-内嵌/包框台面","DK-分区可倾面","DK-厚台面","DK-双层台面","DK-带副屏抬高区","DK-平板薄面","DK-异形/其他","DK-悬浮台面","DK-抬高层台面","DK-抽拉键盘工作面","DK-拼接台面","DK-翻出工作面","DK-翻折台面"]},"C":{"description":"核查侧柜、书架、挡条和设备臂与主桌的连接。独立摆放的书架不计入。","optionCodes":["DK-无明显侧件","DK-落地侧板","DK-侧柜/抽屉箱","DK-前挡板","DK-桌面屏风","DK-走线孔/线盒","DK-上架连接","DK-横梁拉杆","DK-异形/其他","DK-悬挂轨","DK-铰接柜门","DK-挡书条","DK-双面连接","DK-附桌灯平台","DK-可拆下桌上架"]},"D":{"description":"沿桌板确定桌腿、墙轨、柜体或升降柱的承重点。设备夹具与桌体支撑分开。","optionCodes":["DK-T形底座","DK-U形/口字框架","DK-前缘可拆夹支架","DK-升降立柱","DK-单侧柜支撑","DK-双侧柜支撑","DK-双升降柱","DK-四直腿","DK-外八/斜腿","DK-异形/其他","DK-悬浮/壁挂","DK-板式落地侧板","DK-桌底导轨","DK-箱体落地","DK-脚轮移动"]},"E":{"description":"分清可见饰面、包边和支架，只有板芯或截面资料明确时才选具体基材。","optionCodes":[]},"F":{"description":"区分整桌升降、局部调斜、翻板收折及托板调节。理线槽不能代替电源接口。","optionCodes":["DK-无功能件","DK-抽屉","DK-侧柜","DK-开放格","DK-上置书架","DK-走线管理","DK-升降","DK-折叠","DK-键盘托","DK-脚轮","DK-异形/其他","DK-翻出","DK-插座","DK-桌面开孔","DK-显示器臂接口","DK-隐藏桌面","DK-独立托板升降","DK-手动升降","DK-电动升降","DK-屏键联动","DK-屏键独立调节","DK-USB接口","DK-无线充电"]}}'::jsonb, '量显示区、键鼠托与主机位，预留抽拉和布线空间。', '2a2910c96e468f23f8a4d63ee6460033'),
('CORNER_DESK', '转角书桌', '{"A":{"description":"按使用时的完整工作面判断直线、转角与柜桌组合。收起的翻板按展开图复核。","optionCodes":["DK-L型转角","DK-U形","DK-上架一体","DK-书桌书柜组合","DK-异形/其他","DK-柜桌一体","DK-模块组合"]},"B":{"description":"看工作面分区、斜板、架高面、柜内翻板和键盘托。分辨可动板块与固定高差。","optionCodes":["DK-平板薄面","DK-厚台面","DK-悬浮台面","DK-内嵌/包框台面","DK-双层台面","DK-抬高层台面","DK-翻折台面","DK-拼接台面","DK-异形/其他","DK-倾斜绘图面","DK-分区可倾面","DK-带副屏抬高区","DK-翻出工作面","DK-抽拉键盘工作面"]},"C":{"description":"核查侧柜、书架、挡条和设备臂与主桌的连接。独立摆放的书架不计入。","optionCodes":["DK-无明显侧件","DK-落地侧板","DK-侧柜/抽屉箱","DK-前挡板","DK-桌面屏风","DK-走线孔/线盒","DK-上架连接","DK-横梁拉杆","DK-异形/其他","DK-悬挂轨","DK-铰接柜门","DK-挡书条","DK-双面连接","DK-附桌灯平台","DK-可拆下桌上架"]},"D":{"description":"沿桌板确定桌腿、墙轨、柜体或升降柱的承重点。设备夹具与桌体支撑分开。","optionCodes":["DK-四直腿","DK-外八/斜腿","DK-U形/口字框架","DK-T形底座","DK-板式落地侧板","DK-单侧柜支撑","DK-双侧柜支撑","DK-悬浮/壁挂","DK-升降立柱","DK-脚轮移动","DK-异形/其他","DK-梯架靠墙支撑","DK-墙铰链","DK-柜内抽出支撑","DK-双升降柱","DK-箱体落地","DK-柜内侧收翻板","DK-前缘可拆夹支架","DK-桌底导轨"]},"E":{"description":"分清可见饰面、包边和支架，只有板芯或截面资料明确时才选具体基材。","optionCodes":[]},"F":{"description":"区分整桌升降、局部调斜、翻板收折及托板调节。理线槽不能代替电源接口。","optionCodes":["DK-无功能件","DK-抽屉","DK-侧柜","DK-开放格","DK-上置书架","DK-走线管理","DK-升降","DK-折叠","DK-键盘托","DK-脚轮","DK-异形/其他","DK-翻出","DK-插座","DK-桌面开孔","DK-显示器臂接口","DK-隐藏桌面","DK-独立托板升降","DK-手动升降","DK-电动升降","DK-屏键联动","DK-屏键独立调节","DK-USB接口","DK-无线充电"]}}'::jsonb, '标两翼宽深和入座方向，区分左右转角。', '2a703255f9161b9efa1833e41ea2eebd'),
('DRAFTING_TABLE', '绘图桌', '{"A":{"description":"按使用时的完整工作面判断直线、转角与柜桌组合。收起的翻板按展开图复核。","optionCodes":["DK-L型转角","DK-一字矩形","DK-上架一体","DK-双人长桌","DK-异形/其他","DK-弧形/曲线","DK-柜桌一体","DK-模块组合","DK-窄长壁靠"]},"B":{"description":"看工作面分区、斜板、架高面、柜内翻板和键盘托。分辨可动板块与固定高差。","optionCodes":["DK-平板薄面","DK-厚台面","DK-悬浮台面","DK-内嵌/包框台面","DK-双层台面","DK-抬高层台面","DK-翻折台面","DK-拼接台面","DK-异形/其他","DK-倾斜绘图面","DK-分区可倾面","DK-带副屏抬高区","DK-翻出工作面","DK-抽拉键盘工作面"]},"C":{"description":"核查侧柜、书架、挡条和设备臂与主桌的连接。独立摆放的书架不计入。","optionCodes":["DK-无明显侧件","DK-落地侧板","DK-侧柜/抽屉箱","DK-前挡板","DK-桌面屏风","DK-走线孔/线盒","DK-上架连接","DK-横梁拉杆","DK-异形/其他","DK-悬挂轨","DK-铰接柜门","DK-挡书条","DK-双面连接","DK-附桌灯平台","DK-可拆下桌上架"]},"D":{"description":"沿桌板确定桌腿、墙轨、柜体或升降柱的承重点。设备夹具与桌体支撑分开。","optionCodes":["DK-T形底座","DK-U形/口字框架","DK-前缘可拆夹支架","DK-升降立柱","DK-单侧柜支撑","DK-双侧柜支撑","DK-双升降柱","DK-四直腿","DK-外八/斜腿","DK-异形/其他","DK-悬浮/壁挂","DK-板式落地侧板","DK-桌底导轨","DK-箱体落地","DK-脚轮移动"]},"E":{"description":"分清可见饰面、包边和支架，只有板芯或截面资料明确时才选具体基材。","optionCodes":[]},"F":{"description":"区分整桌升降、局部调斜、翻板收折及托板调节。理线槽不能代替电源接口。","optionCodes":["DK-上置书架","DK-侧柜","DK-升降","DK-屏键独立调节","DK-屏键联动","DK-开放格","DK-异形/其他","DK-手动升降","DK-折叠","DK-抽屉","DK-插座","DK-无功能件","DK-显示器臂接口","DK-桌面开孔","DK-独立托板升降","DK-电动升降","DK-翻出","DK-脚轮","DK-走线管理","DK-键盘托","DK-USB接口","DK-无线充电"]}}'::jsonb, '分别记录平放与倾斜状态，核对前沿及调节支架。', '2a50de554f6e2050cc02b0fa1e9d5683'),
('DRESSING_TABLE', '梳妆台', '{"A":{"description":"按使用时的完整工作面判断直线、转角与柜桌组合。收起的翻板按展开图复核。","optionCodes":["DK-L型转角","DK-一字矩形","DK-上架一体","DK-书桌书柜组合","DK-半圆靠墙","DK-双人长桌","DK-异形/其他","DK-弧形/曲线","DK-柜桌一体","DK-模块组合","DK-狭长翻板","DK-窄长壁靠"]},"B":{"description":"看工作面分区、斜板、架高面、柜内翻板和键盘托。分辨可动板块与固定高差。","optionCodes":["DK-内嵌/包框台面","DK-分区可倾面","DK-厚台面","DK-双层台面","DK-带副屏抬高区","DK-平板薄面","DK-异形/其他","DK-悬浮台面","DK-抬高层台面","DK-抽拉键盘工作面","DK-拼接台面","DK-翻出工作面","DK-翻折台面"]},"C":{"description":"核查侧柜、书架、挡条和设备臂与主桌的连接。独立摆放的书架不计入。","optionCodes":["DK-上架连接","DK-侧柜/抽屉箱","DK-前挡板","DK-双面连接","DK-可拆下桌上架","DK-异形/其他","DK-悬挂轨","DK-挡书条","DK-无明显侧件","DK-横梁拉杆","DK-落地侧板","DK-走线孔/线盒","DK-铰接柜门","DK-附桌灯平台"]},"D":{"description":"沿桌板确定桌腿、墙轨、柜体或升降柱的承重点。设备夹具与桌体支撑分开。","optionCodes":["DK-四直腿","DK-外八/斜腿","DK-U形/口字框架","DK-T形底座","DK-板式落地侧板","DK-单侧柜支撑","DK-双侧柜支撑","DK-悬浮/壁挂","DK-升降立柱","DK-脚轮移动","DK-异形/其他","DK-梯架靠墙支撑","DK-墙铰链","DK-柜内抽出支撑","DK-双升降柱","DK-箱体落地","DK-柜内侧收翻板","DK-前缘可拆夹支架","DK-桌底导轨"]},"E":{"description":"分清可见饰面、包边和支架，只有板芯或截面资料明确时才选具体基材。","optionCodes":[]},"F":{"description":"区分整桌升降、局部调斜、翻板收折及托板调节。理线槽不能代替电源接口。","optionCodes":["DK-上置书架","DK-侧柜","DK-升降","DK-开放格","DK-异形/其他","DK-手动升降","DK-折叠","DK-抽屉","DK-插座","DK-无功能件","DK-桌面开孔","DK-电动升降","DK-翻出","DK-脚轮","DK-走线管理","DK-隐藏桌面","DK-USB接口","DK-无线充电"]}}'::jsonb, '核对翻镜、柜门和抽屉开启范围。', '402ff284078cbbc867a9bf808e2d06d4'),
('GAMING_DESK', '游戏桌', '{"A":{"description":"按使用时的完整工作面判断直线、转角与柜桌组合。收起的翻板按展开图复核。","optionCodes":["DK-L型转角","DK-U形","DK-一字矩形","DK-上架一体","DK-书桌书柜组合","DK-半圆靠墙","DK-双人长桌","DK-异形/其他","DK-弧形/曲线","DK-柜桌一体","DK-模块组合","DK-窄长壁靠"]},"B":{"description":"看工作面分区、斜板、架高面、柜内翻板和键盘托。分辨可动板块与固定高差。","optionCodes":["DK-内嵌/包框台面","DK-分区可倾面","DK-厚台面","DK-双层台面","DK-带副屏抬高区","DK-平板薄面","DK-异形/其他","DK-悬浮台面","DK-抬高层台面","DK-抽拉键盘工作面","DK-拼接台面","DK-翻出工作面","DK-翻折台面"]},"C":{"description":"核查侧柜、书架、挡条和设备臂与主桌的连接。独立摆放的书架不计入。","optionCodes":["DK-无明显侧件","DK-落地侧板","DK-侧柜/抽屉箱","DK-前挡板","DK-桌面屏风","DK-走线孔/线盒","DK-上架连接","DK-横梁拉杆","DK-异形/其他","DK-悬挂轨","DK-铰接柜门","DK-挡书条","DK-双面连接","DK-附桌灯平台","DK-可拆下桌上架"]},"D":{"description":"沿桌板确定桌腿、墙轨、柜体或升降柱的承重点。设备夹具与桌体支撑分开。","optionCodes":["DK-T形底座","DK-U形/口字框架","DK-前缘可拆夹支架","DK-升降立柱","DK-单侧柜支撑","DK-双侧柜支撑","DK-双升降柱","DK-四直腿","DK-外八/斜腿","DK-异形/其他","DK-悬浮/壁挂","DK-板式落地侧板","DK-桌底导轨","DK-箱体落地","DK-脚轮移动"]},"E":{"description":"分清可见饰面、包边和支架，只有板芯或截面资料明确时才选具体基材。","optionCodes":[]},"F":{"description":"区分整桌升降、局部调斜、翻板收折及托板调节。理线槽不能代替电源接口。","optionCodes":["DK-无功能件","DK-抽屉","DK-侧柜","DK-开放格","DK-上置书架","DK-走线管理","DK-升降","DK-折叠","DK-键盘托","DK-脚轮","DK-异形/其他","DK-翻出","DK-插座","DK-桌面开孔","DK-显示器臂接口","DK-隐藏桌面","DK-独立托板升降","DK-手动升降","DK-电动升降","DK-屏键联动","DK-屏键独立调节","DK-USB接口","DK-无线充电"]}}'::jsonb, '量显示区、键鼠托与主机位，预留抽拉和布线空间。', 'ac75be0b7a0b3ebce8433144f2c032cd'),
('HOME_SIT_STAND_DESK', '家用坐站书桌', '{"A":{"description":"按使用时的完整工作面判断直线、转角与柜桌组合。收起的翻板按展开图复核。","optionCodes":["DK-L型转角","DK-U形","DK-一字矩形","DK-上架一体","DK-书桌书柜组合","DK-半圆靠墙","DK-双人长桌","DK-异形/其他","DK-弧形/曲线","DK-柜桌一体","DK-模块组合","DK-窄长壁靠"]},"B":{"description":"看工作面分区、斜板、架高面、柜内翻板和键盘托。分辨可动板块与固定高差。","optionCodes":["DK-倾斜绘图面","DK-内嵌/包框台面","DK-分区可倾面","DK-厚台面","DK-双层台面","DK-带副屏抬高区","DK-平板薄面","DK-异形/其他","DK-悬浮台面","DK-抬高层台面","DK-抽拉键盘工作面","DK-拼接台面","DK-翻折台面"]},"C":{"description":"核查侧柜、书架、挡条和设备臂与主桌的连接。独立摆放的书架不计入。","optionCodes":["DK-上架连接","DK-侧柜/抽屉箱","DK-前挡板","DK-双面连接","DK-可拆下桌上架","DK-异形/其他","DK-悬挂轨","DK-挡书条","DK-无明显侧件","DK-桌面屏风","DK-横梁拉杆","DK-落地侧板","DK-走线孔/线盒","DK-附桌灯平台"]},"D":{"description":"沿桌板确定桌腿、墙轨、柜体或升降柱的承重点。设备夹具与桌体支撑分开。","optionCodes":["DK-T形底座","DK-U形/口字框架","DK-升降立柱","DK-单侧柜支撑","DK-双升降柱","DK-四直腿","DK-墙铰链","DK-外八/斜腿","DK-异形/其他","DK-悬浮/壁挂","DK-板式落地侧板","DK-脚轮移动"]},"E":{"description":"分清可见饰面、包边和支架，只有板芯或截面资料明确时才选具体基材。","optionCodes":[]},"F":{"description":"区分整桌升降、局部调斜、翻板收折及托板调节。理线槽不能代替电源接口。","optionCodes":["DK-上置书架","DK-侧柜","DK-升降","DK-屏键独立调节","DK-屏键联动","DK-开放格","DK-异形/其他","DK-手动升降","DK-折叠","DK-抽屉","DK-插座","DK-显示器臂接口","DK-桌面开孔","DK-独立托板升降","DK-电动升降","DK-翻出","DK-脚轮","DK-走线管理","DK-键盘托","DK-USB接口","DK-无线充电"]}}'::jsonb, '记录升降行程和活动部件，核对最低位与柜体净空。', '92b3950a1eb7fbdadbe6aadbda45c957'),
('KIDS_STUDY_DESK', '儿童学习桌', '{"A":{"description":"按使用时的完整工作面判断直线、转角与柜桌组合。收起的翻板按展开图复核。","optionCodes":["DK-L型转角","DK-U形","DK-一字矩形","DK-上架一体","DK-书桌书柜组合","DK-半圆靠墙","DK-双人长桌","DK-异形/其他","DK-弧形/曲线","DK-柜桌一体","DK-模块组合","DK-窄长壁靠"]},"B":{"description":"看工作面分区、斜板、架高面、柜内翻板和键盘托。分辨可动板块与固定高差。","optionCodes":["DK-平板薄面","DK-厚台面","DK-悬浮台面","DK-内嵌/包框台面","DK-双层台面","DK-抬高层台面","DK-翻折台面","DK-拼接台面","DK-异形/其他","DK-倾斜绘图面","DK-分区可倾面","DK-带副屏抬高区","DK-翻出工作面","DK-抽拉键盘工作面"]},"C":{"description":"核查侧柜、书架、挡条和设备臂与主桌的连接。独立摆放的书架不计入。","optionCodes":["DK-无明显侧件","DK-落地侧板","DK-侧柜/抽屉箱","DK-前挡板","DK-桌面屏风","DK-走线孔/线盒","DK-上架连接","DK-横梁拉杆","DK-异形/其他","DK-悬挂轨","DK-铰接柜门","DK-挡书条","DK-双面连接","DK-附桌灯平台","DK-可拆下桌上架"]},"D":{"description":"沿桌板确定桌腿、墙轨、柜体或升降柱的承重点。设备夹具与桌体支撑分开。","optionCodes":["DK-T形底座","DK-U形/口字框架","DK-前缘可拆夹支架","DK-升降立柱","DK-单侧柜支撑","DK-双侧柜支撑","DK-双升降柱","DK-四直腿","DK-外八/斜腿","DK-异形/其他","DK-悬浮/壁挂","DK-板式落地侧板","DK-桌底导轨","DK-箱体落地","DK-脚轮移动"]},"E":{"description":"分清可见饰面、包边和支架，只有板芯或截面资料明确时才选具体基材。","optionCodes":[]},"F":{"description":"区分整桌升降、局部调斜、翻板收折及托板调节。理线槽不能代替电源接口。","optionCodes":["DK-上置书架","DK-侧柜","DK-升降","DK-屏键独立调节","DK-屏键联动","DK-开放格","DK-异形/其他","DK-手动升降","DK-折叠","DK-抽屉","DK-插座","DK-无功能件","DK-显示器臂接口","DK-桌面开孔","DK-独立托板升降","DK-电动升降","DK-翻出","DK-脚轮","DK-走线管理","DK-键盘托","DK-USB接口","DK-无线充电"]}}'::jsonb, '核对可倾区域、书架和桌高调节行程。', '3dd17b2fa83f29c2134c9db12c14fe3e'),
('LADDER_DESK', '梯形架书桌', '{"A":{"description":"按使用时的完整工作面判断直线、转角与柜桌组合。收起的翻板按展开图复核。","optionCodes":["DK-一字矩形","DK-上架一体","DK-书桌书柜组合","DK-异形/其他","DK-柜桌一体","DK-模块组合","DK-狭长翻板","DK-窄长壁靠"]},"B":{"description":"看工作面分区、斜板、架高面、柜内翻板和键盘托。分辨可动板块与固定高差。","optionCodes":["DK-内嵌/包框台面","DK-分区可倾面","DK-厚台面","DK-双层台面","DK-带副屏抬高区","DK-平板薄面","DK-异形/其他","DK-悬浮台面","DK-抬高层台面","DK-抽拉键盘工作面","DK-拼接台面","DK-翻出工作面","DK-翻折台面"]},"C":{"description":"核查侧柜、书架、挡条和设备臂与主桌的连接。独立摆放的书架不计入。","optionCodes":["DK-无明显侧件","DK-落地侧板","DK-侧柜/抽屉箱","DK-前挡板","DK-桌面屏风","DK-走线孔/线盒","DK-上架连接","DK-横梁拉杆","DK-异形/其他","DK-悬挂轨","DK-铰接柜门","DK-挡书条","DK-双面连接","DK-附桌灯平台","DK-可拆下桌上架"]},"D":{"description":"沿桌板确定桌腿、墙轨、柜体或升降柱的承重点。设备夹具与桌体支撑分开。","optionCodes":["DK-U形/口字框架","DK-单侧柜支撑","DK-四直腿","DK-外八/斜腿","DK-异形/其他","DK-悬浮/壁挂","DK-板式落地侧板","DK-梯架靠墙支撑"]},"E":{"description":"分清可见饰面、包边和支架，只有板芯或截面资料明确时才选具体基材。","optionCodes":[]},"F":{"description":"区分整桌升降、局部调斜、翻板收折及托板调节。理线槽不能代替电源接口。","optionCodes":["DK-上置书架","DK-侧柜","DK-升降","DK-开放格","DK-异形/其他","DK-手动升降","DK-折叠","DK-抽屉","DK-插座","DK-无功能件","DK-显示器臂接口","DK-桌面开孔","DK-独立托板升降","DK-电动升降","DK-翻出","DK-走线管理","DK-键盘托","DK-隐藏桌面","DK-USB接口","DK-无线充电"]}}'::jsonb, '标靠墙固定点、梯架落点与桌面外伸。', 'd0d20f332d65b08d1cf51d0e8f5d0f5b'),
('SECRETARY_DESK', '翻板书桌', '{"A":{"description":"按使用时的完整工作面判断直线、转角与柜桌组合。收起的翻板按展开图复核。","optionCodes":["DK-L型转角","DK-一字矩形","DK-上架一体","DK-书桌书柜组合","DK-半圆靠墙","DK-双人长桌","DK-异形/其他","DK-弧形/曲线","DK-柜桌一体","DK-模块组合","DK-狭长翻板","DK-窄长壁靠"]},"B":{"description":"看工作面分区、斜板、架高面、柜内翻板和键盘托。分辨可动板块与固定高差。","optionCodes":["DK-平板薄面","DK-厚台面","DK-悬浮台面","DK-内嵌/包框台面","DK-双层台面","DK-抬高层台面","DK-翻折台面","DK-拼接台面","DK-异形/其他","DK-倾斜绘图面","DK-分区可倾面","DK-带副屏抬高区","DK-翻出工作面","DK-抽拉键盘工作面"]},"C":{"description":"核查侧柜、书架、挡条和设备臂与主桌的连接。独立摆放的书架不计入。","optionCodes":["DK-无明显侧件","DK-落地侧板","DK-侧柜/抽屉箱","DK-前挡板","DK-桌面屏风","DK-走线孔/线盒","DK-上架连接","DK-横梁拉杆","DK-异形/其他","DK-悬挂轨","DK-铰接柜门","DK-挡书条","DK-双面连接","DK-附桌灯平台","DK-可拆下桌上架"]},"D":{"description":"沿桌板确定桌腿、墙轨、柜体或升降柱的承重点。设备夹具与桌体支撑分开。","optionCodes":["DK-前缘可拆夹支架","DK-单侧柜支撑","DK-双侧柜支撑","DK-四直腿","DK-墙铰链","DK-异形/其他","DK-悬浮/壁挂","DK-板式落地侧板","DK-柜内侧收翻板","DK-柜内抽出支撑","DK-桌底导轨","DK-梯架靠墙支撑","DK-箱体落地"]},"E":{"description":"分清可见饰面、包边和支架，只有板芯或截面资料明确时才选具体基材。","optionCodes":[]},"F":{"description":"区分整桌升降、局部调斜、翻板收折及托板调节。理线槽不能代替电源接口。","optionCodes":["DK-上置书架","DK-侧柜","DK-升降","DK-开放格","DK-异形/其他","DK-手动升降","DK-折叠","DK-抽屉","DK-插座","DK-无功能件","DK-显示器臂接口","DK-桌面开孔","DK-独立托板升降","DK-电动升降","DK-翻出","DK-走线管理","DK-键盘托","DK-隐藏桌面","DK-USB接口","DK-无线充电"]}}'::jsonb, '标墙侧或柜内连接，记录翻板收起和打开投影。', 'e9ef7b2da2d541293bf9d8426caf0c27'),
('WALL_DESK', '壁挂书桌', '{"A":{"description":"按使用时的完整工作面判断直线、转角与柜桌组合。收起的翻板按展开图复核。","optionCodes":["DK-L型转角","DK-一字矩形","DK-上架一体","DK-书桌书柜组合","DK-半圆靠墙","DK-双人长桌","DK-异形/其他","DK-弧形/曲线","DK-柜桌一体","DK-模块组合","DK-狭长翻板","DK-窄长壁靠"]},"B":{"description":"看工作面分区、斜板、架高面、柜内翻板和键盘托。分辨可动板块与固定高差。","optionCodes":["DK-平板薄面","DK-厚台面","DK-悬浮台面","DK-内嵌/包框台面","DK-双层台面","DK-抬高层台面","DK-翻折台面","DK-拼接台面","DK-异形/其他","DK-倾斜绘图面","DK-分区可倾面","DK-带副屏抬高区","DK-翻出工作面","DK-抽拉键盘工作面"]},"C":{"description":"核查侧柜、书架、挡条和设备臂与主桌的连接。独立摆放的书架不计入。","optionCodes":["DK-无明显侧件","DK-落地侧板","DK-侧柜/抽屉箱","DK-前挡板","DK-桌面屏风","DK-走线孔/线盒","DK-上架连接","DK-横梁拉杆","DK-异形/其他","DK-悬挂轨","DK-铰接柜门","DK-挡书条","DK-双面连接","DK-附桌灯平台","DK-可拆下桌上架"]},"D":{"description":"沿桌板确定桌腿、墙轨、柜体或升降柱的承重点。设备夹具与桌体支撑分开。","optionCodes":["DK-前缘可拆夹支架","DK-单侧柜支撑","DK-墙铰链","DK-异形/其他","DK-悬浮/壁挂","DK-柜内侧收翻板","DK-柜内抽出支撑","DK-桌底导轨"]},"E":{"description":"分清可见饰面、包边和支架，只有板芯或截面资料明确时才选具体基材。","optionCodes":[]},"F":{"description":"区分整桌升降、局部调斜、翻板收折及托板调节。理线槽不能代替电源接口。","optionCodes":["DK-上置书架","DK-侧柜","DK-升降","DK-开放格","DK-异形/其他","DK-手动升降","DK-折叠","DK-抽屉","DK-插座","DK-无功能件","DK-显示器臂接口","DK-桌面开孔","DK-独立托板升降","DK-电动升降","DK-翻出","DK-走线管理","DK-键盘托","DK-隐藏桌面","DK-USB接口","DK-无线充电"]}}'::jsonb, '标墙侧或柜内连接，记录翻板收起和打开投影。', '8ebaef4c02ac70d7330e9c35cb9d0229'),
('WRITING_DESK', '写字台', '{"A":{"description":"按使用时的完整工作面判断直线、转角与柜桌组合。收起的翻板按展开图复核。","optionCodes":["DK-一字矩形","DK-L型转角","DK-双人长桌","DK-弧形/曲线","DK-窄长壁靠","DK-上架一体","DK-柜桌一体","DK-模块组合","DK-异形/其他","DK-半圆靠墙","DK-U形","DK-狭长翻板","DK-书桌书柜组合"]},"B":{"description":"看工作面分区、斜板、架高面、柜内翻板和键盘托。分辨可动板块与固定高差。","optionCodes":["DK-平板薄面","DK-厚台面","DK-悬浮台面","DK-内嵌/包框台面","DK-双层台面","DK-抬高层台面","DK-翻折台面","DK-拼接台面","DK-异形/其他","DK-倾斜绘图面","DK-分区可倾面","DK-带副屏抬高区","DK-翻出工作面","DK-抽拉键盘工作面"]},"C":{"description":"核查侧柜、书架、挡条和设备臂与主桌的连接。独立摆放的书架不计入。","optionCodes":["DK-无明显侧件","DK-落地侧板","DK-侧柜/抽屉箱","DK-前挡板","DK-桌面屏风","DK-走线孔/线盒","DK-上架连接","DK-横梁拉杆","DK-异形/其他","DK-悬挂轨","DK-铰接柜门","DK-挡书条","DK-双面连接","DK-附桌灯平台","DK-可拆下桌上架"]},"D":{"description":"沿桌板确定桌腿、墙轨、柜体或升降柱的承重点。设备夹具与桌体支撑分开。","optionCodes":["DK-四直腿","DK-外八/斜腿","DK-U形/口字框架","DK-T形底座","DK-板式落地侧板","DK-单侧柜支撑","DK-双侧柜支撑","DK-悬浮/壁挂","DK-升降立柱","DK-脚轮移动","DK-异形/其他","DK-梯架靠墙支撑","DK-墙铰链","DK-柜内抽出支撑","DK-双升降柱","DK-箱体落地","DK-柜内侧收翻板","DK-前缘可拆夹支架","DK-桌底导轨"]},"E":{"description":"分清可见饰面、包边和支架，只有板芯或截面资料明确时才选具体基材。","optionCodes":[]},"F":{"description":"区分整桌升降、局部调斜、翻板收折及托板调节。理线槽不能代替电源接口。","optionCodes":["DK-无功能件","DK-抽屉","DK-侧柜","DK-开放格","DK-上置书架","DK-走线管理","DK-升降","DK-折叠","DK-键盘托","DK-脚轮","DK-异形/其他","DK-翻出","DK-插座","DK-桌面开孔","DK-显示器臂接口","DK-隐藏桌面","DK-独立托板升降","DK-手动升降","DK-电动升降","DK-屏键联动","DK-屏键独立调节","DK-USB接口","DK-无线充电"]}}'::jsonb, '按实际桌面、侧柜和支脚量最大轮廓，记录入座侧。', '9b526e925d902579d7bb617926bdfa9c'),
('BANQUET_TABLE', '宴会桌', '{"A":{"description":"按当前使用状态看桌面外缘，圆桌拉长后另核展开尺寸。连体桌凳按整组判断，活动餐椅不计入。","optionCodes":["DT-D形靠墙","DT-八角","DT-半圆桌","DT-半岛端头","DT-圆桌","DT-并列连体","DT-异形/其他","DT-方桌","DT-梯形组合","DT-椭圆桌","DT-矩形","DT-自由曲线","DT-船形","DT-跑道形","DT-长条形"]},"B":{"description":"核对固定面、加长板、翻片和转盘的分界，判断延长板是另放还是藏在桌内。","optionCodes":["DT-中位隐藏增板","DT-中插板","DT-其他","DT-内嵌台面","DT-分片台面","DT-分片转动台面","DT-单侧翻板","DT-单端拉伸面","DT-厚台面","DT-双侧翻板","DT-双层台面","DT-双端拉伸面","DT-可拆独立增板","DT-围边台面","DT-嵌套拉出","DT-平板薄面","DT-悬浮台面","DT-拼接副台","DT-拼缝台面","DT-整块台面","DT-翻板台面","DT-转盘台面","DT-高位台面"]},"C":{"description":"看桌沿、加接端、墙铰及连凳接口。旋开后承托活动桌板的门腿要核实支点。","optionCodes":["DT-倒角边","DT-圆角边","DT-墙面接边","DT-墙面铰接","DT-增节端","DT-异形/其他","DT-拼桌连接扣","DT-桌下藏板","DT-瀑布边","DT-直边","DT-站靠边","DT-自然边","DT-裙边/立水","DT-门腿转开","DT-马肚边"]},"D":{"description":"看受力落在中心柱、分腿还是底架上。扩展时腿位是否移动要对照两种状态。","optionCodes":["DT-T形/一字底座","DT-U形/口字框架","DT-中央柱底座","DT-交叉底座","DT-可移底脚","DT-喇叭/郁金香底座","DT-四直腿","DT-外伸底脚","DT-外八腿","DT-工字/H形底座","DT-异形/其他","DT-悬浮/内收底座","DT-折叠交叉架","DT-折叠支架","DT-框架脚","DT-粗柱腿","DT-脚轮框架","DT-落地箱体","DT-跨梁承重","DT-锥形腿","DT-门腿"]},"E":{"description":"主台面、加长板和脚架分别核对。两块表面同色不能据此认定内部用材相同。","optionCodes":[]},"F":{"description":"按插板、翻片、滑轨伸缩、桌凳折合及移位的实际动作选值，席位和展开尺寸查规格。","optionCodes":["DT-伸缩式","DT-供电","DT-其他","DT-升降","DT-单端加长","DT-双端加长","DT-可拼接","DT-台面升高","DT-固定式","DT-带储物","DT-带滚轮","DT-带电器件","DT-折叠式","DT-折页展开","DT-收纳锁定","DT-整组折叠","DT-旋转展开","DT-移动","DT-车架折收"]}}'::jsonb, '标桌面拼合边、翻转方向和折收支架。', '3c877d2f216b3c617b5e5b70d41d1ad9'),
('DINING_TABLE', '餐桌', '{"A":{"description":"按当前使用状态看桌面外缘，圆桌拉长后另核展开尺寸。连体桌凳按整组判断，活动餐椅不计入。","optionCodes":["DT-圆桌","DT-方桌","DT-椭圆桌","DT-跑道形","DT-半圆桌","DT-岛台一体桌","DT-吧台桌","DT-异形/其他","DT-船形","DT-梯形组合","DT-八角","DT-自由曲线","DT-D形靠墙","DT-矩形","DT-长条形","DT-半岛端头","DT-长凳围桌","DT-圆桌连凳","DT-并列连体"]},"B":{"description":"核对固定面、加长板、翻片和转盘的分界，判断延长板是另放还是藏在桌内。","optionCodes":["DT-平板薄面","DT-厚台面","DT-悬浮台面","DT-转盘台面","DT-翻板台面","DT-拼缝台面","DT-内嵌台面","DT-围边台面","DT-其他","DT-中插板","DT-单侧翻板","DT-双侧翻板","DT-嵌套拉出","DT-分片转动台面","DT-可拆独立增板","DT-中位隐藏增板","DT-单端拉伸面","DT-双端拉伸面","DT-高位台面","DT-双层台面","DT-拼接副台","DT-整块台面","DT-分片台面","DT-连体坐板"]},"C":{"description":"看桌沿、加接端、墙铰及连凳接口。旋开后承托活动桌板的门腿要核实支点。","optionCodes":["DT-直边","DT-圆角边","DT-倒角边","DT-马肚边","DT-瀑布边","DT-自然边","DT-裙边/立水","DT-异形/其他","DT-墙面铰接","DT-门腿转开","DT-连体凳支架","DT-增节端","DT-桌下藏板","DT-拼桌连接扣","DT-站靠边","DT-墙面接边","DT-凳桌联动铰链"]},"D":{"description":"看受力落在中心柱、分腿还是底架上。扩展时腿位是否移动要对照两种状态。","optionCodes":["DT-四直腿","DT-外八腿","DT-锥形腿","DT-喇叭/郁金香底座","DT-粗柱腿","DT-T形/一字底座","DT-工字/H形底座","DT-交叉底座","DT-U形/口字框架","DT-悬浮/内收底座","DT-异形/其他","DT-折叠支架","DT-门腿","DT-壁挂三角支架","DT-可移底脚","DT-外伸底脚","DT-固定连凳底座","DT-中央柱底座","DT-框架脚","DT-落地箱体","DT-跨梁承重","DT-折叠交叉架","DT-脚轮框架"]},"E":{"description":"主台面、加长板和脚架分别核对。两块表面同色不能据此认定内部用材相同。","optionCodes":[]},"F":{"description":"按插板、翻片、滑轨伸缩、桌凳折合及移位的实际动作选值，席位和展开尺寸查规格。","optionCodes":["DT-固定式","DT-伸缩式","DT-折叠式","DT-旋转展开","DT-升降","DT-带储物","DT-带电器件","DT-带滚轮","DT-其他","DT-单端加长","DT-双端加长","DT-折页展开","DT-台面升高","DT-折起贴墙","DT-座位连体","DT-供电","DT-可拼接","DT-脚踏","DT-整组折叠","DT-座位翻转","DT-移动","DT-收纳锁定","DT-车架折收"]}}'::jsonb, '以实际选购尺寸量台面，给拉椅和加长方向留空。', '06d5df6ead92c99cf2f9bdefcf458fe8'),
('EXTENDABLE_DINING_TABLE', '伸缩餐桌', '{"A":{"description":"按当前使用状态看桌面外缘，圆桌拉长后另核展开尺寸。连体桌凳按整组判断，活动餐椅不计入。","optionCodes":["DT-D形靠墙","DT-八角","DT-半圆桌","DT-半岛端头","DT-吧台桌","DT-圆桌","DT-岛台一体桌","DT-并列连体","DT-异形/其他","DT-方桌","DT-梯形组合","DT-椭圆桌","DT-矩形","DT-自由曲线","DT-船形","DT-跑道形","DT-长条形"]},"B":{"description":"核对固定面、加长板、翻片和转盘的分界，判断延长板是另放还是藏在桌内。","optionCodes":["DT-中位隐藏增板","DT-中插板","DT-其他","DT-内嵌台面","DT-分片台面","DT-分片转动台面","DT-单侧翻板","DT-单端拉伸面","DT-厚台面","DT-双侧翻板","DT-双层台面","DT-双端拉伸面","DT-可拆独立增板","DT-围边台面","DT-嵌套拉出","DT-平板薄面","DT-悬浮台面","DT-拼接副台","DT-拼缝台面","DT-整块台面","DT-翻板台面","DT-转盘台面","DT-高位台面"]},"C":{"description":"看桌沿、加接端、墙铰及连凳接口。旋开后承托活动桌板的门腿要核实支点。","optionCodes":["DT-倒角边","DT-圆角边","DT-墙面接边","DT-墙面铰接","DT-增节端","DT-异形/其他","DT-拼桌连接扣","DT-桌下藏板","DT-瀑布边","DT-直边","DT-站靠边","DT-自然边","DT-裙边/立水","DT-门腿转开","DT-马肚边"]},"D":{"description":"看受力落在中心柱、分腿还是底架上。扩展时腿位是否移动要对照两种状态。","optionCodes":["DT-T形/一字底座","DT-U形/口字框架","DT-中央柱底座","DT-交叉底座","DT-可移底脚","DT-喇叭/郁金香底座","DT-四直腿","DT-壁挂三角支架","DT-外伸底脚","DT-外八腿","DT-工字/H形底座","DT-异形/其他","DT-悬浮/内收底座","DT-折叠交叉架","DT-折叠支架","DT-框架脚","DT-粗柱腿","DT-脚轮框架","DT-落地箱体","DT-跨梁承重","DT-锥形腿","DT-门腿"]},"E":{"description":"主台面、加长板和脚架分别核对。两块表面同色不能据此认定内部用材相同。","optionCodes":[]},"F":{"description":"按插板、翻片、滑轨伸缩、桌凳折合及移位的实际动作选值，席位和展开尺寸查规格。","optionCodes":["DT-伸缩式","DT-供电","DT-其他","DT-升降","DT-单端加长","DT-双端加长","DT-可拼接","DT-台面升高","DT-带储物","DT-带滚轮","DT-带电器件","DT-折叠式","DT-折起贴墙","DT-折页展开","DT-收纳锁定","DT-旋转展开","DT-移动","DT-脚踏"]}}'::jsonb, '分别标收起与加长的尺寸，核对增板和移腿方向。', '4af2bfa03518bedeab2a76e870bbf18f'),
('KITCHEN_ISLAND_TABLE', '岛台餐桌', '{"A":{"description":"按当前使用状态看桌面外缘，圆桌拉长后另核展开尺寸。连体桌凳按整组判断，活动餐椅不计入。","optionCodes":["DT-D形靠墙","DT-八角","DT-半圆桌","DT-半岛端头","DT-吧台桌","DT-圆桌","DT-岛台一体桌","DT-并列连体","DT-异形/其他","DT-方桌","DT-梯形组合","DT-椭圆桌","DT-矩形","DT-自由曲线","DT-船形","DT-跑道形","DT-长条形"]},"B":{"description":"核对固定面、加长板、翻片和转盘的分界，判断延长板是另放还是藏在桌内。","optionCodes":["DT-中位隐藏增板","DT-中插板","DT-其他","DT-内嵌台面","DT-分片台面","DT-分片转动台面","DT-单侧翻板","DT-单端拉伸面","DT-厚台面","DT-双侧翻板","DT-双层台面","DT-双端拉伸面","DT-可拆独立增板","DT-围边台面","DT-嵌套拉出","DT-平板薄面","DT-悬浮台面","DT-拼接副台","DT-拼缝台面","DT-整块台面","DT-翻板台面","DT-转盘台面","DT-高位台面"]},"C":{"description":"看桌沿、加接端、墙铰及连凳接口。旋开后承托活动桌板的门腿要核实支点。","optionCodes":["DT-倒角边","DT-圆角边","DT-墙面接边","DT-增节端","DT-异形/其他","DT-拼桌连接扣","DT-桌下藏板","DT-瀑布边","DT-直边","DT-站靠边","DT-自然边","DT-裙边/立水","DT-门腿转开","DT-马肚边"]},"D":{"description":"看受力落在中心柱、分腿还是底架上。扩展时腿位是否移动要对照两种状态。","optionCodes":["DT-T形/一字底座","DT-U形/口字框架","DT-中央柱底座","DT-交叉底座","DT-可移底脚","DT-喇叭/郁金香底座","DT-四直腿","DT-外伸底脚","DT-外八腿","DT-工字/H形底座","DT-异形/其他","DT-悬浮/内收底座","DT-折叠交叉架","DT-折叠支架","DT-框架脚","DT-粗柱腿","DT-脚轮框架","DT-落地箱体","DT-跨梁承重","DT-锥形腿","DT-门腿"]},"E":{"description":"主台面、加长板和脚架分别核对。两块表面同色不能据此认定内部用材相同。","optionCodes":[]},"F":{"description":"按插板、翻片、滑轨伸缩、桌凳折合及移位的实际动作选值，席位和展开尺寸查规格。","optionCodes":["DT-伸缩式","DT-供电","DT-其他","DT-升降","DT-单端加长","DT-双端加长","DT-可拼接","DT-台面升高","DT-固定式","DT-带储物","DT-带滚轮","DT-带电器件","DT-折叠式","DT-折页展开","DT-收纳锁定","DT-旋转展开","DT-移动","DT-脚踏"]}}'::jsonb, '分别核对岛台固定区和用餐台面悬挑区。', 'c85638d15257ce6f0608822c9fdb6e8f'),
('ROUND_DINING_TABLE', '圆餐桌', '{"A":{"description":"按当前使用状态看桌面外缘，圆桌拉长后另核展开尺寸。连体桌凳按整组判断，活动餐椅不计入。","optionCodes":["DT-圆桌"]},"B":{"description":"核对固定面、加长板、翻片和转盘的分界，判断延长板是另放还是藏在桌内。","optionCodes":["DT-中位隐藏增板","DT-中插板","DT-其他","DT-内嵌台面","DT-分片台面","DT-分片转动台面","DT-单侧翻板","DT-单端拉伸面","DT-厚台面","DT-双侧翻板","DT-双层台面","DT-双端拉伸面","DT-可拆独立增板","DT-围边台面","DT-嵌套拉出","DT-平板薄面","DT-悬浮台面","DT-拼接副台","DT-拼缝台面","DT-整块台面","DT-翻板台面","DT-转盘台面","DT-高位台面"]},"C":{"description":"看桌沿、加接端、墙铰及连凳接口。旋开后承托活动桌板的门腿要核实支点。","optionCodes":["DT-倒角边","DT-圆角边","DT-增节端","DT-异形/其他","DT-拼桌连接扣","DT-桌下藏板","DT-瀑布边","DT-直边","DT-站靠边","DT-自然边","DT-裙边/立水","DT-门腿转开","DT-马肚边"]},"D":{"description":"看受力落在中心柱、分腿还是底架上。扩展时腿位是否移动要对照两种状态。","optionCodes":["DT-T形/一字底座","DT-U形/口字框架","DT-中央柱底座","DT-交叉底座","DT-可移底脚","DT-喇叭/郁金香底座","DT-四直腿","DT-外伸底脚","DT-外八腿","DT-工字/H形底座","DT-异形/其他","DT-悬浮/内收底座","DT-折叠交叉架","DT-折叠支架","DT-框架脚","DT-粗柱腿","DT-脚轮框架","DT-落地箱体","DT-跨梁承重","DT-锥形腿","DT-门腿"]},"E":{"description":"主台面、加长板和脚架分别核对。两块表面同色不能据此认定内部用材相同。","optionCodes":[]},"F":{"description":"按插板、翻片、滑轨伸缩、桌凳折合及移位的实际动作选值，席位和展开尺寸查规格。","optionCodes":["DT-伸缩式","DT-供电","DT-其他","DT-升降","DT-单端加长","DT-双端加长","DT-可拼接","DT-台面升高","DT-固定式","DT-带储物","DT-带滚轮","DT-带电器件","DT-折叠式","DT-折页展开","DT-收纳锁定","DT-旋转展开","DT-移动"]}}'::jsonb, '核对直径，展开为椭圆时另记展开宽深。', 'e316ccc74e823a00c2856467cf4efbae'),
('WALL_FOLD_DINING_TABLE', '壁装折叠餐桌', '{"A":{"description":"按当前使用状态看桌面外缘，圆桌拉长后另核展开尺寸。连体桌凳按整组判断，活动餐椅不计入。","optionCodes":["DT-D形靠墙","DT-半圆桌","DT-半岛端头","DT-圆桌","DT-异形/其他","DT-方桌","DT-椭圆桌","DT-矩形","DT-长条形"]},"B":{"description":"核对固定面、加长板、翻片和转盘的分界，判断延长板是另放还是藏在桌内。","optionCodes":["DT-中位隐藏增板","DT-中插板","DT-其他","DT-内嵌台面","DT-分片台面","DT-分片转动台面","DT-单侧翻板","DT-单端拉伸面","DT-厚台面","DT-双侧翻板","DT-双层台面","DT-双端拉伸面","DT-可拆独立增板","DT-围边台面","DT-嵌套拉出","DT-平板薄面","DT-悬浮台面","DT-拼接副台","DT-拼缝台面","DT-整块台面","DT-翻板台面","DT-转盘台面","DT-高位台面"]},"C":{"description":"看桌沿、加接端、墙铰及连凳接口。旋开后承托活动桌板的门腿要核实支点。","optionCodes":["DT-倒角边","DT-圆角边","DT-墙面接边","DT-墙面铰接","DT-增节端","DT-异形/其他","DT-拼桌连接扣","DT-桌下藏板","DT-瀑布边","DT-直边","DT-站靠边","DT-自然边","DT-裙边/立水","DT-门腿转开","DT-马肚边"]},"D":{"description":"看受力落在中心柱、分腿还是底架上。扩展时腿位是否移动要对照两种状态。","optionCodes":["DT-四直腿","DT-壁挂三角支架","DT-异形/其他","DT-折叠交叉架","DT-折叠支架","DT-框架脚","DT-门腿"]},"E":{"description":"主台面、加长板和脚架分别核对。两块表面同色不能据此认定内部用材相同。","optionCodes":[]},"F":{"description":"按插板、翻片、滑轨伸缩、桌凳折合及移位的实际动作选值，席位和展开尺寸查规格。","optionCodes":["DT-伸缩式","DT-供电","DT-其他","DT-升降","DT-单端加长","DT-双端加长","DT-可拼接","DT-台面升高","DT-带储物","DT-带电器件","DT-折叠式","DT-折起贴墙","DT-折页展开","DT-收纳锁定","DT-整组折叠","DT-旋转展开","DT-脚踏"]}}'::jsonb, '固定墙侧为基准，标翻折半径和收起厚度。', '8dfa04d65cadeab9a37a91abb7b751c0'),
('APPLIANCE_TALL_UNIT', '厨房电器高柜', '{"A":{"description":"看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。","optionCodes":["FC-L形","FC-上下组合","FC-其他","FC-凹位嵌入","FC-单列","FC-单列柜","FC-双面柜组","FC-对角转角","FC-并列格仓","FC-开放架","FC-弧形柜","FC-柜式","FC-组合柜","FC-组合高柜","FC-转角柜","FC-通顶模块","FC-高低组合","FC-高柜"]},"B":{"description":"先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。","optionCodes":["FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-封闭柜门","FC-层托","FC-平板门","FC-开放层板","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修开口","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-玻璃门","FC-移门","FC-箱格组合","FC-藤编门","FC-设备托盘","FC-设备托面","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-百叶门","FC-软包门"]},"C":{"description":"找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。","optionCodes":["FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-壁面固定","FC-层板挂点","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-转角连柜","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-门铰","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-侧收袋","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。","optionCodes":["FC-共享底框","FC-其他","FC-可调地脚","FC-可调平踢脚架","FC-固定立柱","FC-地面固定","FC-地面定位型","FC-墙面固定","FC-墙面挂轨","FC-底架架高","FC-悬浮挂墙","FC-矮脚","FC-箱式落地","FC-落地式","FC-踢脚内收","FC-重型底架","FC-金属支脚","FC-高脚"]},"E":{"description":"区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。","optionCodes":[]},"F":{"description":"核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。","optionCodes":["FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-可调层板","FC-可重组","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-照明","FC-独立检修","FC-理线","FC-编号","FC-设备位","FC-软关","FC-通风","FC-锁止","FC-门锁","FC-防倾倒","FC-隔层","FC-抽拉台面"]}}'::jsonb, '核对设备嵌装位、散热检修空间及门扇。', '7df4bff3696c05bdf8c7bc73462ad905'),
('BATHROOM_VANITY', '浴室柜', '{"A":{"description":"看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。","optionCodes":["FC-L形","FC-上下组合","FC-低长柜","FC-其他","FC-凹位嵌入","FC-单列柜","FC-墙挂箱体","FC-对角转角","FC-并列格仓","FC-开放架","FC-弧形柜","FC-斗柜","FC-柜式","FC-矮柜","FC-组合柜","FC-转角柜","FC-高低组合"]},"B":{"description":"先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。","optionCodes":["FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-封闭柜门","FC-层托","FC-平板门","FC-开放层板","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修开口","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-玻璃门","FC-移门","FC-箱格组合","FC-藤编门","FC-设备托盘","FC-设备托面","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-百叶门","FC-软包门"]},"C":{"description":"找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。","optionCodes":["FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-壁面固定","FC-层板挂点","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-转角连柜","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-门铰","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。","optionCodes":["FC-共享底框","FC-其他","FC-可调地脚","FC-可调平踢脚架","FC-固定立柱","FC-地面固定","FC-地面定位型","FC-墙面固定","FC-墙面挂轨","FC-底架架高","FC-悬浮挂墙","FC-矮脚","FC-箱式落地","FC-落地式","FC-踢脚内收","FC-重型底架","FC-金属支脚","FC-高脚"]},"E":{"description":"区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。","optionCodes":[]},"F":{"description":"核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。","optionCodes":["FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-可调层板","FC-可重组","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-照明","FC-独立检修","FC-理线","FC-编号","FC-设备位","FC-软关","FC-通风","FC-锁止","FC-门锁","FC-防倾倒","FC-隔层"]}}'::jsonb, '按台面外沿、台盆与管线接口定位，核对柜底离地高度。', '857e86e93d66d04238e4a43b470153b3'),
('BOOKCASE', '书柜', '{"A":{"description":"看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。","optionCodes":["FC-L形","FC-上下组合","FC-低长柜","FC-其他","FC-凹位嵌入","FC-单列","FC-单列柜","FC-双面列","FC-双面柜组","FC-双面陈列","FC-墙挂箱体","FC-对角转角","FC-并列格仓","FC-开放架","FC-弧形柜","FC-斗柜","FC-柜式","FC-矮柜","FC-组合柜","FC-组合高柜","FC-转角架组","FC-转角柜","FC-通顶模块","FC-隔断柜","FC-高低组合","FC-高柜"]},"B":{"description":"先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。","optionCodes":["FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-封闭柜门","FC-层托","FC-平板门","FC-开放层板","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修开口","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-玻璃门","FC-移门","FC-箱格组合","FC-藤编门","FC-设备托盘","FC-设备托面","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-百叶门","FC-软包门"]},"C":{"description":"找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。","optionCodes":["FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-壁面固定","FC-层板挂点","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-转角连柜","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-门铰","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-侧收袋","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。","optionCodes":["FC-共享底框","FC-其他","FC-可调地脚","FC-可调平踢脚架","FC-可锁脚轮","FC-四脚轮","FC-固定立柱","FC-地面固定","FC-地面定位型","FC-墙面固定","FC-墙面挂轨","FC-带轮","FC-底架架高","FC-悬浮挂墙","FC-矮脚","FC-箱式落地","FC-脚轮框架","FC-落地式","FC-踢脚内收","FC-重型底架","FC-金属支脚","FC-高脚","FC-旋转底座"]},"E":{"description":"区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。","optionCodes":[]},"F":{"description":"核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。","optionCodes":["FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-可调层板","FC-可重组","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-照明","FC-独立检修","FC-理线","FC-移动","FC-编号","FC-设备位","FC-软关","FC-通风","FC-锁止","FC-门锁","FC-防倾倒","FC-隔层"]}}'::jsonb, '核对模块外廓、开口朝向和相邻柜接口，双面取物留双侧通道。', 'fa3469bc8d84bdfc3394fcb8f82f6508'),
('CREDENZA', '边柜', '{"A":{"description":"看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。","optionCodes":["FC-L形","FC-上下组合","FC-低长柜","FC-其他","FC-凹位嵌入","FC-单列柜","FC-墙挂箱体","FC-对角转角","FC-并列格仓","FC-开放架","FC-弧形柜","FC-斗柜","FC-柜式","FC-矮柜","FC-组合柜","FC-转角柜","FC-高低组合"]},"B":{"description":"先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。","optionCodes":["FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-封闭柜门","FC-层托","FC-平板门","FC-开放层板","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修开口","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-玻璃门","FC-移门","FC-箱格组合","FC-藤编门","FC-设备托盘","FC-设备托面","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-百叶门","FC-软包门"]},"C":{"description":"找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。","optionCodes":["FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-壁面固定","FC-层板挂点","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-转角连柜","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-门铰","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-侧收袋","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。","optionCodes":["FC-共享底框","FC-其他","FC-可调地脚","FC-可调平踢脚架","FC-可锁脚轮","FC-四脚轮","FC-固定立柱","FC-地面固定","FC-地面定位型","FC-墙面固定","FC-墙面挂轨","FC-带轮","FC-底架架高","FC-悬浮挂墙","FC-矮脚","FC-箱式落地","FC-脚轮框架","FC-落地式","FC-踢脚内收","FC-重型底架","FC-金属支脚","FC-高脚"]},"E":{"description":"区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。","optionCodes":[]},"F":{"description":"核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。","optionCodes":["FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-可调层板","FC-可重组","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-照明","FC-独立检修","FC-理线","FC-移动","FC-编号","FC-设备位","FC-软关","FC-通风","FC-锁止","FC-门锁","FC-防倾倒","FC-隔层","FC-抽拉台面"]}}'::jsonb, '按柜顶与支脚最大轮廓验位，预留开门、抽拉和背部线缆空间。', '5f33634939aab214041e759988e3f69c'),
('DRESSER', '斗柜', '{"A":{"description":"看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。","optionCodes":["FC-低长柜","FC-其他","FC-凹位嵌入","FC-单列","FC-单列柜","FC-墙挂箱体","FC-弧形柜","FC-斗柜","FC-柜式","FC-矮柜","FC-组合柜","FC-高低组合","FC-高柜"]},"B":{"description":"先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。","optionCodes":["FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-封闭柜门","FC-层托","FC-平板门","FC-开放层板","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-玻璃门","FC-移门","FC-箱格组合","FC-藤编门","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-百叶门","FC-软包门"]},"C":{"description":"找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。","optionCodes":["FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-壁面固定","FC-层板挂点","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-转角连柜","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-门铰","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。","optionCodes":["FC-共享底框","FC-其他","FC-可调地脚","FC-可调平踢脚架","FC-可锁脚轮","FC-四脚轮","FC-固定立柱","FC-地面固定","FC-地面定位型","FC-墙面固定","FC-墙面挂轨","FC-带轮","FC-底架架高","FC-悬浮挂墙","FC-矮脚","FC-箱式落地","FC-脚轮框架","FC-落地式","FC-踢脚内收","FC-重型底架","FC-金属支脚","FC-高脚"]},"E":{"description":"区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。","optionCodes":[]},"F":{"description":"核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。","optionCodes":["FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-可调层板","FC-可重组","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-照明","FC-独立检修","FC-理线","FC-移动","FC-编号","FC-设备位","FC-软关","FC-通风","FC-锁止","FC-门锁","FC-防倾倒","FC-隔层"]}}'::jsonb, '按最深抽屉完全拉开后验通道，标注防倾倒固定侧。', '9acf1639eb95edd820f0458e07c60614'),
('ENTRY_CABINET', '玄关柜', '{"A":{"description":"看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。","optionCodes":["FC-L形","FC-上下组合","FC-低长柜","FC-其他","FC-凹位嵌入","FC-单列","FC-单列柜","FC-双面列","FC-双面柜组","FC-双面陈列","FC-墙挂箱体","FC-对角转角","FC-并列格仓","FC-开放架","FC-弧形柜","FC-斗柜","FC-柜式","FC-矮柜","FC-组合柜","FC-组合高柜","FC-转角架组","FC-转角柜","FC-通顶模块","FC-隔断柜","FC-高低组合","FC-高柜"]},"B":{"description":"先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。","optionCodes":["FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-封闭柜门","FC-层托","FC-平板门","FC-开放层板","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修开口","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-玻璃门","FC-移门","FC-箱格组合","FC-藤编门","FC-设备托盘","FC-设备托面","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-百叶门","FC-软包门"]},"C":{"description":"找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。","optionCodes":["FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-壁面固定","FC-层板挂点","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-转角连柜","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-门铰","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。","optionCodes":["FC-共享底框","FC-其他","FC-可调地脚","FC-可调平踢脚架","FC-可锁脚轮","FC-四脚轮","FC-固定立柱","FC-地面固定","FC-地面定位型","FC-墙面固定","FC-墙面挂轨","FC-带轮","FC-底架架高","FC-悬浮挂墙","FC-矮脚","FC-箱式落地","FC-脚轮框架","FC-落地式","FC-踢脚内收","FC-重型底架","FC-金属支脚","FC-高脚"]},"E":{"description":"区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。","optionCodes":[]},"F":{"description":"核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。","optionCodes":["FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-可调层板","FC-可重组","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-照明","FC-独立检修","FC-理线","FC-移动","FC-编号","FC-设备位","FC-软关","FC-通风","FC-锁止","FC-门锁","FC-防倾倒","FC-隔层","FC-鞋柜结构","FC-旋转鞋架"]}}'::jsonb, '区分翻斗、平开门和抽拉件，核对玄关通行净宽。', 'ccb5a5fa8cf154cf3f24bd9e27de3e95'),
('KIDS_STORAGE_CABINET', '儿童收纳柜', '{"A":{"description":"看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。","optionCodes":["FC-L形","FC-上下组合","FC-低长柜","FC-其他","FC-凹位嵌入","FC-单列","FC-单列柜","FC-双面列","FC-双面柜组","FC-双面陈列","FC-墙挂箱体","FC-对角转角","FC-并列格仓","FC-开放架","FC-弧形柜","FC-斗柜","FC-柜式","FC-矮柜","FC-组合柜","FC-组合高柜","FC-转角架组","FC-转角柜","FC-通顶模块","FC-隔断柜","FC-高低组合","FC-高柜"]},"B":{"description":"先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。","optionCodes":["FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-封闭柜门","FC-层托","FC-平板门","FC-开放层板","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修开口","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-玻璃门","FC-移门","FC-箱格组合","FC-藤编门","FC-设备托盘","FC-设备托面","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-百叶门","FC-软包门"]},"C":{"description":"找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。","optionCodes":["FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-壁面固定","FC-层板挂点","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-转角连柜","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-门铰","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。","optionCodes":["FC-共享底框","FC-其他","FC-可调地脚","FC-可调平踢脚架","FC-可锁脚轮","FC-四脚轮","FC-固定立柱","FC-地面固定","FC-地面定位型","FC-墙面固定","FC-墙面挂轨","FC-带轮","FC-底架架高","FC-悬浮挂墙","FC-矮脚","FC-箱式落地","FC-脚轮框架","FC-落地式","FC-踢脚内收","FC-重型底架","FC-金属支脚","FC-高脚"]},"E":{"description":"区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。","optionCodes":[]},"F":{"description":"核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。","optionCodes":["FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-可调层板","FC-可重组","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-照明","FC-独立检修","FC-理线","FC-移动","FC-编号","FC-设备位","FC-软关","FC-通风","FC-锁止","FC-门锁","FC-防倾倒","FC-隔层"]}}'::jsonb, '核对低位取物口、抽屉行程与固定点。', '020ab36e8848701728bd3e47dcdd49d7'),
('KITCHEN_BASE_UNIT', '厨房底柜', '{"A":{"description":"看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。","optionCodes":["FC-L形","FC-上下组合","FC-低长柜","FC-其他","FC-凹位嵌入","FC-单列柜","FC-对角转角","FC-并列格仓","FC-开放架","FC-弧形柜","FC-斗柜","FC-柜式","FC-矮柜","FC-组合柜","FC-转角柜","FC-高低组合"]},"B":{"description":"先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。","optionCodes":["FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-封闭柜门","FC-层托","FC-平板门","FC-开放层板","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修开口","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-玻璃门","FC-移门","FC-箱格组合","FC-藤编门","FC-设备托盘","FC-设备托面","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-百叶门","FC-软包门"]},"C":{"description":"找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。","optionCodes":["FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-壁面固定","FC-层板挂点","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-转角连柜","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-门铰","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-侧收袋","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。","optionCodes":["FC-共享底框","FC-其他","FC-可调地脚","FC-可调平踢脚架","FC-固定立柱","FC-地面固定","FC-地面定位型","FC-墙面固定","FC-底架架高","FC-矮脚","FC-箱式落地","FC-落地式","FC-踢脚内收","FC-重型底架","FC-金属支脚","FC-高脚"]},"E":{"description":"区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。","optionCodes":[]},"F":{"description":"核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。","optionCodes":["FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-可调层板","FC-可重组","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-照明","FC-独立检修","FC-理线","FC-编号","FC-设备位","FC-软关","FC-通风","FC-酒架杯架","FC-锁止","FC-门锁","FC-防倾倒","FC-隔层","FC-抽拉台面"]}}'::jsonb, '标踢脚退距和转角拉篮轨迹，核对台面下净高。', 'aed84fd925e36b55048b8dde1e05f142'),
('KITCHEN_WALL_UNIT', '厨房吊柜', '{"A":{"description":"看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。","optionCodes":["FC-L形","FC-上下组合","FC-低长柜","FC-其他","FC-凹位嵌入","FC-单列","FC-单列柜","FC-墙挂箱体","FC-对角转角","FC-并列格仓","FC-开放架","FC-弧形柜","FC-柜式","FC-矮柜","FC-组合柜","FC-转角柜","FC-高低组合","FC-高柜"]},"B":{"description":"先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。","optionCodes":["FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-封闭柜门","FC-层托","FC-平板门","FC-开放层板","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修开口","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-玻璃门","FC-移门","FC-箱格组合","FC-藤编门","FC-设备托盘","FC-设备托面","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-百叶门","FC-软包门"]},"C":{"description":"找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。","optionCodes":["FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-壁面固定","FC-层板挂点","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-转角连柜","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-门铰","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。","optionCodes":["FC-共享底框","FC-其他","FC-墙面固定","FC-墙面挂轨","FC-悬浮挂墙"]},"E":{"description":"区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。","optionCodes":[]},"F":{"description":"核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。","optionCodes":["FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-可调层板","FC-可重组","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-照明","FC-独立检修","FC-理线","FC-编号","FC-设备位","FC-软关","FC-通风","FC-酒架杯架","FC-锁止","FC-门锁","FC-防倾倒","FC-隔层"]}}'::jsonb, '以墙面安装线定位，核对挂轨、下沿高度和开门轨迹。', '586c9f70a980298ff9d1a4cf29586829'),
('LINEN_CABINET', '布草柜', '{"A":{"description":"看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。","optionCodes":["FC-L形","FC-上下组合","FC-其他","FC-凹位嵌入","FC-单列","FC-单列柜","FC-双面柜组","FC-对角转角","FC-并列格仓","FC-开放架","FC-弧形柜","FC-柜式","FC-组合柜","FC-组合高柜","FC-转角柜","FC-通顶模块","FC-高低组合","FC-高柜"]},"B":{"description":"先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。","optionCodes":["FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-封闭柜门","FC-层托","FC-平板门","FC-开放层板","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修开口","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-玻璃门","FC-移门","FC-箱格组合","FC-藤编门","FC-设备托盘","FC-设备托面","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-百叶门","FC-软包门"]},"C":{"description":"找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。","optionCodes":["FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-壁面固定","FC-层板挂点","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-转角连柜","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-门铰","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。","optionCodes":["FC-共享底框","FC-其他","FC-可调地脚","FC-可调平踢脚架","FC-固定立柱","FC-地面固定","FC-地面定位型","FC-墙面固定","FC-墙面挂轨","FC-底架架高","FC-悬浮挂墙","FC-矮脚","FC-箱式落地","FC-落地式","FC-踢脚内收","FC-重型底架","FC-金属支脚","FC-高脚"]},"E":{"description":"区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。","optionCodes":[]},"F":{"description":"核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。","optionCodes":["FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-可调层板","FC-可重组","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-照明","FC-独立检修","FC-理线","FC-编号","FC-设备位","FC-软关","FC-通风","FC-锁止","FC-门锁","FC-防倾倒","FC-隔层"]}}'::jsonb, '量柜体净深与门扇开启区，抽篮和内抽按拉出状态验位。', 'd7a9975754f901325ecc79737190703f'),
('MIRRORED_STORAGE_CABINET', '储物镜柜', '{"A":{"description":"看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。","optionCodes":["FC-L形","FC-上下组合","FC-低长柜","FC-其他","FC-凹位嵌入","FC-单列","FC-单列柜","FC-墙挂箱体","FC-对角转角","FC-并列格仓","FC-开放架","FC-弧形柜","FC-柜式","FC-矮柜","FC-组合柜","FC-转角柜","FC-高低组合","FC-高柜"]},"B":{"description":"先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。","optionCodes":["FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-封闭柜门","FC-层托","FC-平板门","FC-开放层板","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修开口","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-玻璃门","FC-移门","FC-箱格组合","FC-藤编门","FC-设备托盘","FC-设备托面","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-百叶门","FC-软包门"]},"C":{"description":"找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。","optionCodes":["FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-壁面固定","FC-层板挂点","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-转角连柜","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-门铰","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。","optionCodes":["FC-共享底框","FC-其他","FC-墙面固定","FC-墙面挂轨","FC-悬浮挂墙"]},"E":{"description":"区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。","optionCodes":[]},"F":{"description":"核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。","optionCodes":["FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-可调层板","FC-可重组","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-照明","FC-独立检修","FC-理线","FC-编号","FC-设备位","FC-软关","FC-通风","FC-酒架杯架","FC-锁止","FC-门锁","FC-防倾倒","FC-隔层"]}}'::jsonb, '以墙面安装线定位，核对挂轨、下沿高度和开门轨迹。', '6f2829d5bbf5e605fa1e1b46a02b7a3a'),
('MODULAR_STORAGE_SYSTEM', '模块收纳柜', '{"A":{"description":"看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。","optionCodes":["FC-L形","FC-上下组合","FC-低长柜","FC-其他","FC-凹位嵌入","FC-单列","FC-单列柜","FC-双面列","FC-双面柜组","FC-双面陈列","FC-墙挂箱体","FC-对角转角","FC-并列格仓","FC-开放架","FC-弧形柜","FC-斗柜","FC-柜式","FC-矮柜","FC-组合柜","FC-组合高柜","FC-转角架组","FC-转角柜","FC-通顶模块","FC-隔断柜","FC-高低组合","FC-高柜","FC-多列轨道组","FC-长条分拣台"]},"B":{"description":"先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。","optionCodes":["FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-封闭柜门","FC-层托","FC-平板门","FC-开放层板","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修开口","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-玻璃门","FC-移门","FC-箱格组合","FC-藤编门","FC-设备托盘","FC-设备托面","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-双面抽架","FC-封闭列端","FC-投递面","FC-开放分拣格","FC-百叶门","FC-软包门"]},"C":{"description":"找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。","optionCodes":["FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-壁面固定","FC-层板挂点","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-转角连柜","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-门铰","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-侧收袋","FC-列间连接","FC-投递槽口","FC-端板锁","FC-轨道端挡","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。","optionCodes":["FC-共享底框","FC-其他","FC-可调地脚","FC-可调平踢脚架","FC-可锁脚轮","FC-四脚轮","FC-固定立柱","FC-地面固定","FC-地面定位型","FC-墙面固定","FC-墙面挂轨","FC-带轮","FC-底架架高","FC-悬浮挂墙","FC-矮脚","FC-箱式落地","FC-脚轮框架","FC-落地式","FC-踢脚内收","FC-重型底架","FC-金属支脚","FC-高脚","FC-地轨支撑","FC-重型底盘","FC-旋转底座"]},"E":{"description":"区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。","optionCodes":[]},"F":{"description":"核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。","optionCodes":["FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-可调层板","FC-可重组","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-照明","FC-独立检修","FC-理线","FC-移动","FC-编号","FC-设备位","FC-软关","FC-通风","FC-锁止","FC-门锁","FC-防倾倒","FC-隔层","FC-手轮移位","FC-扫描接入","FC-电动移位","FC-通道锁","FC-旋转鞋架","FC-抽拉台面"]}}'::jsonb, '核对模块外廓、开口朝向和相邻柜接口，双面取物留双侧通道。', 'e5c71b24bf8fccd47278495adbb8e640'),
('NIGHTSTAND', '床头柜', '{"A":{"description":"看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。","optionCodes":["FC-L形","FC-上下组合","FC-低长柜","FC-其他","FC-凹位嵌入","FC-单列柜","FC-墙挂箱体","FC-对角转角","FC-并列格仓","FC-开放架","FC-弧形柜","FC-斗柜","FC-柜式","FC-矮柜","FC-组合柜","FC-转角柜","FC-高低组合"]},"B":{"description":"先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。","optionCodes":["FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-封闭柜门","FC-层托","FC-平板门","FC-开放层板","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修开口","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-玻璃门","FC-移门","FC-箱格组合","FC-藤编门","FC-设备托盘","FC-设备托面","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-百叶门","FC-软包门"]},"C":{"description":"找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。","optionCodes":["FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-壁面固定","FC-层板挂点","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-转角连柜","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-门铰","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。","optionCodes":["FC-共享底框","FC-其他","FC-可调地脚","FC-可调平踢脚架","FC-可锁脚轮","FC-四脚轮","FC-固定立柱","FC-地面固定","FC-地面定位型","FC-墙面固定","FC-墙面挂轨","FC-带轮","FC-底架架高","FC-悬浮挂墙","FC-矮脚","FC-箱式落地","FC-脚轮框架","FC-落地式","FC-踢脚内收","FC-重型底架","FC-金属支脚","FC-高脚"]},"E":{"description":"区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。","optionCodes":[]},"F":{"description":"核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。","optionCodes":["FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-可调层板","FC-可重组","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-照明","FC-独立检修","FC-理线","FC-移动","FC-编号","FC-设备位","FC-软关","FC-通风","FC-锁止","FC-门锁","FC-防倾倒","FC-隔层","FC-抽拉台面"]}}'::jsonb, '按柜顶与支脚最大轮廓验位，预留开门、抽拉和背部线缆空间。', '44cf20ea4083fd0414617805189a0682'),
('SHOE_CABINET', '鞋柜', '{"A":{"description":"看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。","optionCodes":["FC-L形","FC-上下组合","FC-低长柜","FC-其他","FC-凹位嵌入","FC-单列","FC-单列柜","FC-双面列","FC-双面柜组","FC-双面陈列","FC-墙挂箱体","FC-对角转角","FC-并列格仓","FC-开放架","FC-弧形柜","FC-斗柜","FC-柜式","FC-矮柜","FC-组合柜","FC-组合高柜","FC-转角架组","FC-转角柜","FC-通顶模块","FC-隔断柜","FC-高低组合","FC-高柜"]},"B":{"description":"先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。","optionCodes":["FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-封闭柜门","FC-层托","FC-平板门","FC-开放层板","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修开口","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-玻璃门","FC-移门","FC-箱格组合","FC-藤编门","FC-设备托盘","FC-设备托面","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-百叶门","FC-软包门"]},"C":{"description":"找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。","optionCodes":["FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-壁面固定","FC-层板挂点","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-转角连柜","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-门铰","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。","optionCodes":["FC-共享底框","FC-其他","FC-可调地脚","FC-可调平踢脚架","FC-可锁脚轮","FC-四脚轮","FC-固定立柱","FC-地面固定","FC-地面定位型","FC-墙面固定","FC-墙面挂轨","FC-带轮","FC-底架架高","FC-悬浮挂墙","FC-矮脚","FC-箱式落地","FC-脚轮框架","FC-落地式","FC-踢脚内收","FC-重型底架","FC-金属支脚","FC-高脚","FC-旋转底座"]},"E":{"description":"区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。","optionCodes":[]},"F":{"description":"核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。","optionCodes":["FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-可调层板","FC-可重组","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-照明","FC-独立检修","FC-理线","FC-移动","FC-编号","FC-设备位","FC-软关","FC-通风","FC-锁止","FC-门锁","FC-防倾倒","FC-隔层","FC-鞋柜结构","FC-旋转鞋架"]}}'::jsonb, '区分翻斗、平开门和抽拉件，核对玄关通行净宽。', 'ee9c26547cece8b11324c14823a85d40'),
('SIDEBOARD', '餐边柜', '{"A":{"description":"看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。","optionCodes":["FC-L形","FC-上下组合","FC-低长柜","FC-其他","FC-凹位嵌入","FC-单列","FC-单列柜","FC-双面列","FC-双面柜组","FC-双面陈列","FC-墙挂箱体","FC-对角转角","FC-并列格仓","FC-开放架","FC-弧形柜","FC-斗柜","FC-柜式","FC-矮柜","FC-组合柜","FC-组合高柜","FC-转角架组","FC-转角柜","FC-通顶模块","FC-隔断柜","FC-高低组合","FC-高柜"]},"B":{"description":"先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。","optionCodes":["FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-封闭柜门","FC-层托","FC-平板门","FC-开放层板","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修开口","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-玻璃门","FC-移门","FC-箱格组合","FC-藤编门","FC-设备托盘","FC-设备托面","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-百叶门","FC-软包门"]},"C":{"description":"找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。","optionCodes":["FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-壁面固定","FC-层板挂点","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-转角连柜","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-门铰","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-侧收袋","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。","optionCodes":["FC-共享底框","FC-其他","FC-可调地脚","FC-可调平踢脚架","FC-可锁脚轮","FC-四脚轮","FC-固定立柱","FC-地面固定","FC-地面定位型","FC-墙面固定","FC-墙面挂轨","FC-带轮","FC-底架架高","FC-悬浮挂墙","FC-矮脚","FC-箱式落地","FC-脚轮框架","FC-落地式","FC-踢脚内收","FC-重型底架","FC-金属支脚","FC-高脚"]},"E":{"description":"区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。","optionCodes":[]},"F":{"description":"核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。","optionCodes":["FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-可调层板","FC-可重组","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-照明","FC-独立检修","FC-理线","FC-移动","FC-编号","FC-设备位","FC-软关","FC-通风","FC-酒架杯架","FC-锁止","FC-门锁","FC-防倾倒","FC-隔层","FC-抽拉台面"]}}'::jsonb, '核对取用侧、酒架与杯架位置，预留门扇及抽屉操作区。', 'c7e750abce0d98e85ce69a9375f3865d'),
('TV_STAND', '电视柜', '{"A":{"description":"看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。","optionCodes":["FC-L形","FC-上下组合","FC-低长柜","FC-其他","FC-凹位嵌入","FC-单列柜","FC-墙挂箱体","FC-对角转角","FC-并列格仓","FC-开放架","FC-弧形柜","FC-斗柜","FC-柜式","FC-矮柜","FC-组合柜","FC-转角柜","FC-高低组合"]},"B":{"description":"先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。","optionCodes":["FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-封闭柜门","FC-层托","FC-平板门","FC-开放层板","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修开口","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-玻璃门","FC-移门","FC-箱格组合","FC-藤编门","FC-设备托盘","FC-设备托面","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-百叶门","FC-软包门"]},"C":{"description":"找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。","optionCodes":["FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-壁面固定","FC-层板挂点","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-转角连柜","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-门铰","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-侧收袋","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。","optionCodes":["FC-共享底框","FC-其他","FC-可调地脚","FC-可调平踢脚架","FC-可锁脚轮","FC-四脚轮","FC-固定立柱","FC-地面固定","FC-地面定位型","FC-墙面固定","FC-墙面挂轨","FC-带轮","FC-底架架高","FC-悬浮挂墙","FC-矮脚","FC-箱式落地","FC-脚轮框架","FC-落地式","FC-踢脚内收","FC-重型底架","FC-金属支脚","FC-高脚","FC-旋转底座"]},"E":{"description":"区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。","optionCodes":[]},"F":{"description":"核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。","optionCodes":["FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-可调层板","FC-可重组","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-照明","FC-独立检修","FC-理线","FC-移动","FC-编号","FC-设备位","FC-软关","FC-通风","FC-锁止","FC-门锁","FC-防倾倒","FC-隔层"]}}'::jsonb, '按柜顶与支脚最大轮廓验位，预留开门、抽拉和背部线缆空间。', '97b1d9d1b74c3ee4be1e0893b4485064'),
('WARDROBE', '衣柜', '{"A":{"description":"看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。","optionCodes":["FC-L形","FC-上下组合","FC-其他","FC-凹位嵌入","FC-单列","FC-单列柜","FC-双面柜组","FC-对角转角","FC-并列格仓","FC-开放架","FC-弧形柜","FC-柜式","FC-组合柜","FC-组合高柜","FC-转角柜","FC-通顶模块","FC-高低组合","FC-高柜"]},"B":{"description":"先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。","optionCodes":["FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-封闭柜门","FC-层托","FC-平板门","FC-开放层板","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修开口","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-玻璃门","FC-移门","FC-箱格组合","FC-藤编门","FC-设备托盘","FC-设备托面","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-百叶门","FC-软包门"]},"C":{"description":"找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。","optionCodes":["FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-壁面固定","FC-层板挂点","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-转角连柜","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-门铰","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-侧收袋","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。","optionCodes":["FC-共享底框","FC-其他","FC-可调地脚","FC-可调平踢脚架","FC-固定立柱","FC-地面固定","FC-地面定位型","FC-墙面固定","FC-墙面挂轨","FC-底架架高","FC-悬浮挂墙","FC-矮脚","FC-箱式落地","FC-落地式","FC-踢脚内收","FC-重型底架","FC-金属支脚","FC-高脚"]},"E":{"description":"区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。","optionCodes":[]},"F":{"description":"核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。","optionCodes":["FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-可调层板","FC-可重组","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-照明","FC-独立检修","FC-理线","FC-编号","FC-设备位","FC-软关","FC-通风","FC-锁止","FC-门锁","FC-防倾倒","FC-隔层","FC-旋转鞋架"]}}'::jsonb, '量柜体净深与门扇开启区，抽篮和内抽按拉出状态验位。', 'a829aa444b13df66cef7084592de7151'),
('WINE_CABINET', '酒柜', '{"A":{"description":"看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。","optionCodes":["FC-L形","FC-上下组合","FC-低长柜","FC-其他","FC-凹位嵌入","FC-单列","FC-单列柜","FC-双面列","FC-双面柜组","FC-双面陈列","FC-墙挂箱体","FC-对角转角","FC-并列格仓","FC-开放架","FC-弧形柜","FC-斗柜","FC-柜式","FC-矮柜","FC-组合柜","FC-组合高柜","FC-转角架组","FC-转角柜","FC-通顶模块","FC-隔断柜","FC-高低组合","FC-高柜"]},"B":{"description":"先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。","optionCodes":["FC-串接展示格","FC-侧收平移","FC-其他","FC-内抽","FC-单掩门","FC-卷帘","FC-双掩门","FC-向上翻","FC-向下翻","FC-封闭柜门","FC-层托","FC-平板门","FC-开放层板","FC-开放格为主","FC-折叠上翻","FC-抽屉为主","FC-标签面","FC-格栅门","FC-检修开口","FC-检修面","FC-独立抽拉层","FC-独立格门","FC-玻璃门","FC-移门","FC-箱格组合","FC-藤编门","FC-设备托盘","FC-设备托面","FC-连体台面","FC-造型门","FC-长虹玻璃门","FC-骨骼线门","FC-百叶门","FC-软包门"]},"C":{"description":"找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。","optionCodes":["FC-G型拉手","FC-侧封板","FC-侧把手","FC-其他","FC-墙挂横条","FC-壁面固定","FC-层板挂点","FC-并列接口","FC-并柜接口","FC-折滑滑架","FC-斜切拉手","FC-无拉手","FC-明装拉手","FC-模块连接","FC-设备卡槽","FC-设备孔板","FC-设备槽","FC-走线孔","FC-踢脚填板","FC-转角柜拉篮联动","FC-转角连柜","FC-通风孔","FC-铣槽拉手","FC-铭牌槽","FC-门板下延","FC-门铰","FC-隐形拉手","FC-靠墙封板","FC-预留走线口","FC-皮拉手","FC-旋转拉手"]},"D":{"description":"核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。","optionCodes":["FC-共享底框","FC-其他","FC-可调地脚","FC-可调平踢脚架","FC-可锁脚轮","FC-四脚轮","FC-固定立柱","FC-地面固定","FC-地面定位型","FC-墙面固定","FC-墙面挂轨","FC-带轮","FC-底架架高","FC-悬浮挂墙","FC-矮脚","FC-箱式落地","FC-脚轮框架","FC-落地式","FC-踢脚内收","FC-重型底架","FC-金属支脚","FC-高脚"]},"E":{"description":"区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。","optionCodes":[]},"F":{"description":"核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。","optionCodes":["FC-两段全拉","FC-供电","FC-充电","FC-先翻再滑的收门","FC-全拉出","FC-其他","FC-内置旋篮","FC-内置照明","FC-升降","FC-反弹开启","FC-可拆托盘","FC-可调层板","FC-可重组","FC-台面功能区","FC-外拉篮","FC-抽屉","FC-抽屉互锁","FC-挂物区","FC-收纳","FC-旋转","FC-灯带","FC-照明","FC-独立检修","FC-理线","FC-移动","FC-编号","FC-设备位","FC-软关","FC-通风","FC-酒架杯架","FC-锁止","FC-门锁","FC-防倾倒","FC-隔层"]}}'::jsonb, '核对取用侧、酒架与杯架位置，预留门扇及抽屉操作区。', '18e6abc260de36742443366febf80e24'),
('ACCENT_CHAIR', '装饰单椅', '{"A":{"description":"看正常使用时的承坐面。圆座和椭圆看俯视长短轴，长凳沿左右延伸，躺椅沿腿部方向延伸。座高与席数另记。","optionCodes":["FS-低矮躺座","FS-低矮阔坐形","FS-分节柱形","FS-圆片座","FS-外露骨架形","FS-异形/其他","FS-弧形/环抱形","FS-斗式包围座","FS-方片座","FS-方盒形","FS-椭圆座","FS-沙漏形/收腰","FS-蛋形/球形","FS-贝壳/花瓣形","FS-贴地折背形","FS-长躺面","FS-马鞍座"]},"B":{"description":"看座背是否连体、背板分块及表层构造。张拉网面与硬板贴网要看边缘如何固定。","optionCodes":["FS-Y形/叉骨靠背","FS-一体注塑壳背","FS-中高靠背","FS-低围背","FS-低靠背","FS-全软包","FS-分档躺背","FS-分段靠包","FS-可调节/翻折靠背","FS-可调高背","FS-圆弧半围背","FS-开放条板","FS-张拉网面","FS-无靠背","FS-条形/梳背靠背","FS-板面壳体靠背","FS-编织镂空靠背","FS-翼形包裹靠背","FS-薄壳背","FS-连体座背","FS-高围靠背","FS-高靠背"]},"C":{"description":"沿座侧找扶手、侧翼、托盘和排联件。没有扶手与装有扶手不能同时选，选配件以实装为准。","optionCodes":["FS-一体成型扶手","FS-低扶手","FS-侧置小几","FS-升降扶手","FS-卷边外翻扶手","FS-双侧突出翼","FS-固定扶手","FS-多向可调扶手","FS-宽厚扶手","FS-并排连接件","FS-异形/其他","FS-扶手","FS-斜面/梯形扶手","FS-无扶手","FS-木面扶手","FS-标准方扶手","FS-环形/圈形扶手","FS-细杆金属扶手","FS-翻转扶手","FS-连排扣"]},"D":{"description":"从座底沿支撑件看到地面或吊点。星脚要数分支并看末端是轮还是脚垫。","optionCodes":["FS-中央柱底座","FS-五星滚轮","FS-四星脚垫","FS-四直腿","FS-圆盘底座","FS-实心圆盘转座","FS-实木腿","FS-异形/其他","FS-悬浮底座","FS-悬臂底座","FS-折叠交叉架","FS-摇椅底座","FS-敦实柱腿","FS-滚轮脚","FS-细金属腿","FS-落地底座","FS-金属框架底座","FS-雪橇底座"]},"E":{"description":"分别核对座面、靠背和脚架。薄壳外形不能证明塑料种类，织纹也不能证明纤维成分。","optionCodes":[]},"F":{"description":"根据动作前后对照图或机构确认倾仰、摇摆与收纳。向上堆高是叠放，前后嵌入是套叠。","optionCodes":["FS-储物","FS-光面软包","FS-分块面包块","FS-分档后仰","FS-前倾","FS-升降","FS-叠放","FS-可拆洗套","FS-坐垫可拆","FS-头枕","FS-头枕调节","FS-套叠","FS-局部软包","FS-座深调节","FS-异形/其他","FS-折叠","FS-拉扣","FS-旋转","FS-无软包","FS-椅背升降","FS-移动","FS-绗缝","FS-联动倾仰","FS-脚托","FS-腰靠","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-靠背后仰","FS-饱满蓬松软包","FS-腰靠随动","FS-后仰悬停"]}}'::jsonb, '核对单椅最外侧扶手、翼背和基座。', '6aa641234508d185476f88bb7d74417d'),
('ARMCHAIR', '扶手椅', '{"A":{"description":"看正常使用时的承坐面。圆座和椭圆看俯视长短轴，长凳沿左右延伸，躺椅沿腿部方向延伸。座高与席数另记。","optionCodes":["FS-低矮躺座","FS-低矮阔坐形","FS-分节柱形","FS-圆片座","FS-外露骨架形","FS-异形/其他","FS-弧形/环抱形","FS-斗式包围座","FS-方片座","FS-方盒形","FS-椭圆座","FS-沙漏形/收腰","FS-蛋形/球形","FS-贝壳/花瓣形","FS-贴地折背形","FS-长躺面","FS-马鞍座"]},"B":{"description":"看座背是否连体、背板分块及表层构造。张拉网面与硬板贴网要看边缘如何固定。","optionCodes":["FS-Y形/叉骨靠背","FS-一体注塑壳背","FS-中高靠背","FS-低围背","FS-低靠背","FS-全软包","FS-分档躺背","FS-分段靠包","FS-可调节/翻折靠背","FS-可调高背","FS-圆弧半围背","FS-开放条板","FS-异形/其他","FS-张拉网面","FS-条形/梳背靠背","FS-板面壳体靠背","FS-编织镂空靠背","FS-翼形包裹靠背","FS-薄壳背","FS-连体座背","FS-高围靠背","FS-高靠背"]},"C":{"description":"沿座侧找扶手、侧翼、托盘和排联件。没有扶手与装有扶手不能同时选，选配件以实装为准。","optionCodes":["FS-一体成型扶手","FS-低扶手","FS-侧置小几","FS-升降扶手","FS-卷边外翻扶手","FS-双侧突出翼","FS-固定扶手","FS-多向可调扶手","FS-宽厚扶手","FS-并排连接件","FS-异形/其他","FS-扶手","FS-斜面/梯形扶手","FS-木面扶手","FS-标准方扶手","FS-环形/圈形扶手","FS-细杆金属扶手","FS-翻转扶手","FS-连排扣"]},"D":{"description":"从座底沿支撑件看到地面或吊点。星脚要数分支并看末端是轮还是脚垫。","optionCodes":["FS-中央柱底座","FS-五星滚轮","FS-四星脚垫","FS-四直腿","FS-圆盘底座","FS-实心圆盘转座","FS-实木腿","FS-异形/其他","FS-悬浮底座","FS-悬臂底座","FS-折叠交叉架","FS-摇椅底座","FS-敦实柱腿","FS-滚轮脚","FS-细金属腿","FS-落地底座","FS-金属框架底座","FS-雪橇底座"]},"E":{"description":"分别核对座面、靠背和脚架。薄壳外形不能证明塑料种类，织纹也不能证明纤维成分。","optionCodes":[]},"F":{"description":"根据动作前后对照图或机构确认倾仰、摇摆与收纳。向上堆高是叠放，前后嵌入是套叠。","optionCodes":["FS-储物","FS-光面软包","FS-分块面包块","FS-分档后仰","FS-前倾","FS-升降","FS-叠放","FS-可拆洗套","FS-坐垫可拆","FS-头枕","FS-头枕调节","FS-套叠","FS-局部软包","FS-座深调节","FS-异形/其他","FS-折叠","FS-抽箱储物","FS-拉扣","FS-旋转","FS-无软包","FS-椅背升降","FS-移动","FS-绗缝","FS-联动倾仰","FS-脚托","FS-腰靠","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-靠背后仰","FS-饱满蓬松软包","FS-腰靠随动","FS-后仰悬停"]}}'::jsonb, '两侧均有扶手，按外沿量宽，入桌时核对扶手高度。', '53de6c23560c5741fa151a63a5527cf1'),
('CHAIR_LOUNGER', '单人躺椅', '{"A":{"description":"看正常使用时的承坐面。圆座和椭圆看俯视长短轴，长凳沿左右延伸，躺椅沿腿部方向延伸。座高与席数另记。","optionCodes":["FS-低矮躺座","FS-低矮阔坐形","FS-分节柱形","FS-外露骨架形","FS-异形/其他","FS-弧形/环抱形","FS-斗式包围座","FS-方盒形","FS-贴地折背形","FS-长躺面"]},"B":{"description":"看座背是否连体、背板分块及表层构造。张拉网面与硬板贴网要看边缘如何固定。","optionCodes":["FS-Y形/叉骨靠背","FS-一体注塑壳背","FS-中高靠背","FS-低围背","FS-低靠背","FS-全软包","FS-分档躺背","FS-分段靠包","FS-可调节/翻折靠背","FS-可调高背","FS-圆弧半围背","FS-开放条板","FS-张拉网面","FS-无靠背","FS-条形/梳背靠背","FS-板面壳体靠背","FS-编织镂空靠背","FS-翼形包裹靠背","FS-薄壳背","FS-连体座背","FS-高围靠背","FS-高靠背"]},"C":{"description":"沿座侧找扶手、侧翼、托盘和排联件。没有扶手与装有扶手不能同时选，选配件以实装为准。","optionCodes":["FS-一体成型扶手","FS-低扶手","FS-侧置小几","FS-升降扶手","FS-卷边外翻扶手","FS-双侧突出翼","FS-固定扶手","FS-多向可调扶手","FS-宽厚扶手","FS-并排连接件","FS-异形/其他","FS-扶手","FS-斜面/梯形扶手","FS-无扶手","FS-木面扶手","FS-标准方扶手","FS-环形/圈形扶手","FS-细杆金属扶手","FS-翻转扶手","FS-连排扣"]},"D":{"description":"从座底沿支撑件看到地面或吊点。星脚要数分支并看末端是轮还是脚垫。","optionCodes":["FS-中央柱底座","FS-四星脚垫","FS-四直腿","FS-圆盘底座","FS-实心圆盘转座","FS-实木腿","FS-异形/其他","FS-悬浮底座","FS-悬臂底座","FS-折叠交叉架","FS-摇椅底座","FS-敦实柱腿","FS-滚轮脚","FS-细金属腿","FS-落地底座","FS-贴地滑轨","FS-金属框架底座","FS-雪橇底座"]},"E":{"description":"分别核对座面、靠背和脚架。薄壳外形不能证明塑料种类，织纹也不能证明纤维成分。","optionCodes":[]},"F":{"description":"根据动作前后对照图或机构确认倾仰、摇摆与收纳。向上堆高是叠放，前后嵌入是套叠。","optionCodes":["FS-储物","FS-光面软包","FS-分块面包块","FS-分档后仰","FS-前倾","FS-升降","FS-叠放","FS-可拆洗套","FS-坐垫可拆","FS-头枕","FS-头枕调节","FS-套叠","FS-局部软包","FS-座深调节","FS-异形/其他","FS-折叠","FS-抽箱储物","FS-拉扣","FS-旋转","FS-无软包","FS-椅背升降","FS-移动","FS-绗缝","FS-联动倾仰","FS-脚托","FS-腰靠","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-靠背后仰","FS-饱满蓬松软包","FS-腰靠随动","FS-后仰悬停"]}}'::jsonb, '按躺平、直坐两种状态核对靠背及脚托外伸。', '1905b3bc4e7b4b0ef4f219331d1ee273'),
('DINING_BENCH', '餐凳', '{"A":{"description":"看正常使用时的承坐面。圆座和椭圆看俯视长短轴，长凳沿左右延伸，躺椅沿腿部方向延伸。座高与席数另记。","optionCodes":["FS-L型/转角组合","FS-一字型","FS-分节柱形","FS-外露骨架形","FS-异形/其他","FS-弧形/环抱形","FS-弧形长座","FS-方盒形","FS-模块化组合","FS-长条座"]},"B":{"description":"看座背是否连体、背板分块及表层构造。张拉网面与硬板贴网要看边缘如何固定。","optionCodes":["FS-中高靠背","FS-低围背","FS-低靠背","FS-全软包","FS-分段靠包","FS-圆弧半围背","FS-开放条板","FS-异形/其他","FS-无靠背","FS-条形/梳背靠背","FS-板面壳体靠背","FS-编织镂空靠背","FS-薄壳背","FS-连体座背","FS-高靠背"]},"C":{"description":"沿座侧找扶手、侧翼、托盘和排联件。没有扶手与装有扶手不能同时选，选配件以实装为准。","optionCodes":["FS-一体成型扶手","FS-低扶手","FS-侧置小几","FS-卷边外翻扶手","FS-双侧突出翼","FS-固定扶手","FS-宽厚扶手","FS-并排连接件","FS-异形/其他","FS-扶手","FS-斜面/梯形扶手","FS-无扶手","FS-木面扶手","FS-标准方扶手","FS-环形/圈形扶手","FS-细杆金属扶手","FS-翻转扶手","FS-连排扣"]},"D":{"description":"从座底沿支撑件看到地面或吊点。星脚要数分支并看末端是轮还是脚垫。","optionCodes":["FS-中央柱底座","FS-四直腿","FS-圆盘底座","FS-实木腿","FS-异形/其他","FS-悬浮底座","FS-悬臂底座","FS-折叠交叉架","FS-敦实柱腿","FS-滚轮脚","FS-细金属腿","FS-落地底座","FS-贴地滑轨","FS-金属框架底座","FS-长梁承重","FS-雪橇底座"]},"E":{"description":"分别核对座面、靠背和脚架。薄壳外形不能证明塑料种类，织纹也不能证明纤维成分。","optionCodes":[]},"F":{"description":"根据动作前后对照图或机构确认倾仰、摇摆与收纳。向上堆高是叠放，前后嵌入是套叠。","optionCodes":["FS-储物","FS-光面软包","FS-分块面包块","FS-可拆洗套","FS-坐垫可拆","FS-局部软包","FS-抽箱储物","FS-拉扣","FS-无软包","FS-移动","FS-绗缝","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-饱满蓬松软包","FS-叠放","FS-折叠"]}}'::jsonb, '按通长座面、两端突出与靠墙关系核对，抽屉或翻盖另留开启区。', '124a45654e3d5ec7e39f9fd7208b3e27'),
('DINING_CHAIR', '餐椅', '{"A":{"description":"看正常使用时的承坐面。圆座和椭圆看俯视长短轴，长凳沿左右延伸，躺椅沿腿部方向延伸。座高与席数另记。","optionCodes":["FS-低矮阔坐形","FS-分节柱形","FS-圆片座","FS-外露骨架形","FS-异形/其他","FS-弧形/环抱形","FS-斗式包围座","FS-方片座","FS-方盒形","FS-椭圆座","FS-沙漏形/收腰","FS-蛋形/球形","FS-贝壳/花瓣形","FS-马鞍座"]},"B":{"description":"看座背是否连体、背板分块及表层构造。张拉网面与硬板贴网要看边缘如何固定。","optionCodes":["FS-Y形/叉骨靠背","FS-一体注塑壳背","FS-中高靠背","FS-低围背","FS-低靠背","FS-全软包","FS-分段靠包","FS-可调节/翻折靠背","FS-可调高背","FS-圆弧半围背","FS-开放条板","FS-异形/其他","FS-张拉网面","FS-条形/梳背靠背","FS-板面壳体靠背","FS-编织镂空靠背","FS-翼形包裹靠背","FS-薄壳背","FS-连体座背","FS-高围靠背","FS-高靠背"]},"C":{"description":"沿座侧找扶手、侧翼、托盘和排联件。没有扶手与装有扶手不能同时选，选配件以实装为准。","optionCodes":["FS-一体成型扶手","FS-低扶手","FS-侧置小几","FS-升降扶手","FS-卷边外翻扶手","FS-双侧突出翼","FS-固定扶手","FS-多向可调扶手","FS-宽厚扶手","FS-并排连接件","FS-异形/其他","FS-扶手","FS-斜面/梯形扶手","FS-无扶手","FS-木面扶手","FS-标准方扶手","FS-环形/圈形扶手","FS-细杆金属扶手","FS-翻转扶手","FS-连排扣"]},"D":{"description":"从座底沿支撑件看到地面或吊点。星脚要数分支并看末端是轮还是脚垫。","optionCodes":["FS-中央柱底座","FS-五星滚轮","FS-四星脚垫","FS-四直腿","FS-圆盘底座","FS-实心圆盘转座","FS-实木腿","FS-异形/其他","FS-悬浮底座","FS-悬臂底座","FS-折叠交叉架","FS-敦实柱腿","FS-滚轮脚","FS-细金属腿","FS-落地底座","FS-金属框架底座","FS-雪橇底座"]},"E":{"description":"分别核对座面、靠背和脚架。薄壳外形不能证明塑料种类，织纹也不能证明纤维成分。","optionCodes":[]},"F":{"description":"根据动作前后对照图或机构确认倾仰、摇摆与收纳。向上堆高是叠放，前后嵌入是套叠。","optionCodes":["FS-储物","FS-光面软包","FS-分块面包块","FS-分档后仰","FS-前倾","FS-升降","FS-叠放","FS-可拆洗套","FS-坐垫可拆","FS-套叠","FS-套叠推车收纳","FS-局部软包","FS-座深调节","FS-异形/其他","FS-折叠","FS-拉扣","FS-旋转","FS-无软包","FS-椅背升降","FS-移动","FS-绗缝","FS-联动倾仰","FS-腰靠","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-靠背后仰","FS-饱满蓬松软包","FS-腰靠随动","FS-后仰悬停"]}}'::jsonb, '看扶手能否推入桌下，量后腿外伸和拉椅距离。', 'e9fa8644bbc561213041fdb72fbbdc13'),
('FLOOR_CHAIR', '地板椅', '{"A":{"description":"看正常使用时的承坐面。圆座和椭圆看俯视长短轴，长凳沿左右延伸，躺椅沿腿部方向延伸。座高与席数另记。","optionCodes":["FS-低矮躺座","FS-低矮阔坐形","FS-分节柱形","FS-圆片座","FS-异形/其他","FS-弧形/环抱形","FS-斗式包围座","FS-方片座","FS-方盒形","FS-椭圆座","FS-贴地折背形","FS-长躺面"]},"B":{"description":"看座背是否连体、背板分块及表层构造。张拉网面与硬板贴网要看边缘如何固定。","optionCodes":["FS-Y形/叉骨靠背","FS-一体注塑壳背","FS-中高靠背","FS-低围背","FS-低靠背","FS-全软包","FS-分档躺背","FS-分段靠包","FS-可调节/翻折靠背","FS-可调高背","FS-圆弧半围背","FS-开放条板","FS-张拉网面","FS-条形/梳背靠背","FS-板面壳体靠背","FS-编织镂空靠背","FS-翼形包裹靠背","FS-薄壳背","FS-连体座背","FS-高围靠背","FS-高靠背"]},"C":{"description":"沿座侧找扶手、侧翼、托盘和排联件。没有扶手与装有扶手不能同时选，选配件以实装为准。","optionCodes":["FS-一体成型扶手","FS-低扶手","FS-侧置小几","FS-卷边外翻扶手","FS-双侧突出翼","FS-固定扶手","FS-宽厚扶手","FS-并排连接件","FS-异形/其他","FS-扶手","FS-斜面/梯形扶手","FS-无扶手","FS-木面扶手","FS-标准方扶手","FS-环形/圈形扶手","FS-细杆金属扶手","FS-翻转扶手","FS-连排扣"]},"D":{"description":"从座底沿支撑件看到地面或吊点。星脚要数分支并看末端是轮还是脚垫。","optionCodes":["FS-圆盘底座","FS-实心圆盘转座","FS-异形/其他","FS-落地底座","FS-贴地滑轨","FS-金属框架底座"]},"E":{"description":"分别核对座面、靠背和脚架。薄壳外形不能证明塑料种类，织纹也不能证明纤维成分。","optionCodes":[]},"F":{"description":"根据动作前后对照图或机构确认倾仰、摇摆与收纳。向上堆高是叠放，前后嵌入是套叠。","optionCodes":["FS-储物","FS-光面软包","FS-分块面包块","FS-可拆洗套","FS-坐垫可拆","FS-局部软包","FS-拉扣","FS-无软包","FS-绗缝","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-饱满蓬松软包","FS-分档后仰","FS-头枕","FS-头枕调节","FS-折叠","FS-旋转","FS-脚托","FS-腰靠","FS-靠背后仰"]}}'::jsonb, '从贴地坐面量至靠背后缘，展开折背后再校验。', 'a9ac90da142292ca81de7c1342748222'),
('FOLDING_CHAIR', '折叠椅', '{"A":{"description":"看正常使用时的承坐面。圆座和椭圆看俯视长短轴，长凳沿左右延伸，躺椅沿腿部方向延伸。座高与席数另记。","optionCodes":["FS-一字型","FS-低矮躺座","FS-低矮阔坐形","FS-分节柱形","FS-圆片座","FS-外露骨架形","FS-异形/其他","FS-弧形/环抱形","FS-斗式包围座","FS-方片座","FS-方盒形","FS-椭圆座","FS-沙漏形/收腰","FS-蛋形/球形","FS-贝壳/花瓣形","FS-长躺面","FS-马鞍座"]},"B":{"description":"看座背是否连体、背板分块及表层构造。张拉网面与硬板贴网要看边缘如何固定。","optionCodes":["FS-Y形/叉骨靠背","FS-一体注塑壳背","FS-中高靠背","FS-低围背","FS-低靠背","FS-全软包","FS-分档躺背","FS-分段靠包","FS-可调节/翻折靠背","FS-可调高背","FS-圆弧半围背","FS-开放条板","FS-张拉网面","FS-无靠背","FS-条形/梳背靠背","FS-板面壳体靠背","FS-编织镂空靠背","FS-翼形包裹靠背","FS-薄壳背","FS-连体座背","FS-高围靠背","FS-高靠背","FS-写字托面"]},"C":{"description":"沿座侧找扶手、侧翼、托盘和排联件。没有扶手与装有扶手不能同时选，选配件以实装为准。","optionCodes":["FS-一体成型扶手","FS-低扶手","FS-侧置小几","FS-升降扶手","FS-卷边外翻扶手","FS-双侧突出翼","FS-固定扶手","FS-外伸写字板","FS-多向可调扶手","FS-宽厚扶手","FS-并排连接件","FS-异形/其他","FS-扶手","FS-斜面/梯形扶手","FS-无扶手","FS-木面扶手","FS-标准方扶手","FS-环形/圈形扶手","FS-细杆金属扶手","FS-翻转扶手","FS-脚踏环","FS-连排扣"]},"D":{"description":"从座底沿支撑件看到地面或吊点。星脚要数分支并看末端是轮还是脚垫。","optionCodes":["FS-四直腿","FS-实木腿","FS-异形/其他","FS-悬臂底座","FS-折叠交叉架","FS-滚轮脚","FS-细金属腿","FS-金属框架底座","FS-雪橇底座"]},"E":{"description":"分别核对座面、靠背和脚架。薄壳外形不能证明塑料种类，织纹也不能证明纤维成分。","optionCodes":[]},"F":{"description":"根据动作前后对照图或机构确认倾仰、摇摆与收纳。向上堆高是叠放，前后嵌入是套叠。","optionCodes":["FS-储物","FS-光面软包","FS-分块面包块","FS-分档后仰","FS-前倾","FS-升降","FS-叠放","FS-可拆洗套","FS-坐垫可拆","FS-头枕","FS-头枕调节","FS-套叠","FS-套叠推车收纳","FS-局部软包","FS-座深调节","FS-异形/其他","FS-折叠","FS-拉扣","FS-旋转","FS-无软包","FS-椅背升降","FS-移动","FS-绗缝","FS-联动倾仰","FS-脚托","FS-腰靠","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-靠背后仰","FS-饱满蓬松软包"]}}'::jsonb, '分开量展开、折起的轮廓，核对铰轴和落脚点。', 'fde2ca1830dfac9c252bff80863930e6'),
('HANGING_CHAIR', '吊椅', '{"A":{"description":"看正常使用时的承坐面。圆座和椭圆看俯视长短轴，长凳沿左右延伸，躺椅沿腿部方向延伸。座高与席数另记。","optionCodes":["FS-一字型","FS-低矮躺座","FS-低矮阔坐形","FS-分节柱形","FS-圆片座","FS-外露骨架形","FS-异形/其他","FS-弧形/环抱形","FS-斗式包围座","FS-方片座","FS-方盒形","FS-椭圆座","FS-沙漏形/收腰","FS-蛋形/球形","FS-贝壳/花瓣形","FS-长躺面","FS-马鞍座"]},"B":{"description":"看座背是否连体、背板分块及表层构造。张拉网面与硬板贴网要看边缘如何固定。","optionCodes":["FS-Y形/叉骨靠背","FS-一体注塑壳背","FS-中高靠背","FS-低围背","FS-低靠背","FS-全软包","FS-分档躺背","FS-分段靠包","FS-可调节/翻折靠背","FS-可调高背","FS-圆弧半围背","FS-开放条板","FS-张拉网面","FS-无靠背","FS-条形/梳背靠背","FS-板面壳体靠背","FS-编织镂空靠背","FS-翼形包裹靠背","FS-薄壳背","FS-连体座背","FS-高围靠背","FS-高靠背"]},"C":{"description":"沿座侧找扶手、侧翼、托盘和排联件。没有扶手与装有扶手不能同时选，选配件以实装为准。","optionCodes":["FS-一体成型扶手","FS-低扶手","FS-侧置小几","FS-升降扶手","FS-卷边外翻扶手","FS-双侧突出翼","FS-固定扶手","FS-多向可调扶手","FS-宽厚扶手","FS-异形/其他","FS-扶手","FS-斜面/梯形扶手","FS-无扶手","FS-木面扶手","FS-标准方扶手","FS-环形/圈形扶手","FS-细杆金属扶手","FS-翻转扶手"]},"D":{"description":"从座底沿支撑件看到地面或吊点。星脚要数分支并看末端是轮还是脚垫。","optionCodes":["FS-双点悬挂","FS-异形/其他","FS-独立吊椅架"]},"E":{"description":"分别核对座面、靠背和脚架。薄壳外形不能证明塑料种类，织纹也不能证明纤维成分。","optionCodes":[]},"F":{"description":"根据动作前后对照图或机构确认倾仰、摇摆与收纳。向上堆高是叠放，前后嵌入是套叠。","optionCodes":["FS-光面软包","FS-分块面包块","FS-可拆洗套","FS-坐垫可拆","FS-局部软包","FS-拉扣","FS-无软包","FS-绗缝","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-饱满蓬松软包","FS-头枕","FS-旋转","FS-脚托"]}}'::jsonb, '分别标吊点和支架底盘，另留摆动范围。', 'c5dab4307feb14cfb2112a350f9698aa'),
('HIGH_CHAIR', '儿童高餐椅', '{"A":{"description":"看正常使用时的承坐面。圆座和椭圆看俯视长短轴，长凳沿左右延伸，躺椅沿腿部方向延伸。座高与席数另记。","optionCodes":["FS-圆片座","FS-外露骨架形","FS-异形/其他","FS-弧形/环抱形","FS-斗式包围座","FS-方片座","FS-方盒形","FS-椭圆座","FS-蛋形/球形","FS-贝壳/花瓣形"]},"B":{"description":"看座背是否连体、背板分块及表层构造。张拉网面与硬板贴网要看边缘如何固定。","optionCodes":["FS-Y形/叉骨靠背","FS-一体注塑壳背","FS-中高靠背","FS-低围背","FS-低靠背","FS-全软包","FS-分档躺背","FS-分段靠包","FS-可调节/翻折靠背","FS-可调高背","FS-圆弧半围背","FS-开放条板","FS-异形/其他","FS-张拉网面","FS-条形/梳背靠背","FS-板面壳体靠背","FS-编织镂空靠背","FS-翼形包裹靠背","FS-薄壳背","FS-连体座背","FS-高围靠背","FS-高靠背"]},"C":{"description":"沿座侧找扶手、侧翼、托盘和排联件。没有扶手与装有扶手不能同时选，选配件以实装为准。","optionCodes":["FS-一体成型扶手","FS-低扶手","FS-升降扶手","FS-可拆托盘","FS-固定扶手","FS-异形/其他","FS-扶手","FS-无扶手","FS-木面扶手","FS-环形/圈形扶手","FS-翻转扶手","FS-脚踏环"]},"D":{"description":"从座底沿支撑件看到地面或吊点。星脚要数分支并看末端是轮还是脚垫。","optionCodes":["FS-中央柱底座","FS-四直腿","FS-圆盘底座","FS-实木腿","FS-异形/其他","FS-折叠交叉架","FS-滚轮脚","FS-细金属腿","FS-金属框架底座","FS-雪橇底座"]},"E":{"description":"分别核对座面、靠背和脚架。薄壳外形不能证明塑料种类，织纹也不能证明纤维成分。","optionCodes":[]},"F":{"description":"根据动作前后对照图或机构确认倾仰、摇摆与收纳。向上堆高是叠放，前后嵌入是套叠。","optionCodes":["FS-储物","FS-光面软包","FS-分块面包块","FS-分档后仰","FS-前倾","FS-升降","FS-叠放","FS-可拆洗套","FS-坐垫可拆","FS-头枕","FS-头枕调节","FS-套叠","FS-局部软包","FS-座深调节","FS-异形/其他","FS-折叠","FS-拉扣","FS-旋转","FS-无软包","FS-椅背升降","FS-移动","FS-绗缝","FS-联动倾仰","FS-脚托","FS-腰靠","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-靠背后仰","FS-饱满蓬松软包"]}}'::jsonb, '量托盘前伸和支脚外展，标明拆下托盘后的宽深。', 'eb0f91c4b61970f3bbeabffc159bbe9d'),
('OTTOMAN', '脚踏', '{"A":{"description":"看正常使用时的承坐面。圆座和椭圆看俯视长短轴，长凳沿左右延伸，躺椅沿腿部方向延伸。座高与席数另记。","optionCodes":["FS-低矮阔坐形","FS-分节柱形","FS-圆片座","FS-外露骨架形","FS-异形/其他","FS-弧形/环抱形","FS-方片座","FS-方盒形","FS-椭圆座","FS-模块化组合","FS-沙漏形/收腰","FS-蛋形/球形","FS-贝壳/花瓣形","FS-长条座","FS-马鞍座"]},"B":{"description":"看座背是否连体、背板分块及表层构造。张拉网面与硬板贴网要看边缘如何固定。","optionCodes":["FS-全软包","FS-开放条板","FS-异形/其他","FS-无靠背"]},"C":{"description":"沿座侧找扶手、侧翼、托盘和排联件。没有扶手与装有扶手不能同时选，选配件以实装为准。","optionCodes":["FS-侧置小几","FS-并排连接件","FS-异形/其他","FS-无扶手"]},"D":{"description":"从座底沿支撑件看到地面或吊点。星脚要数分支并看末端是轮还是脚垫。","optionCodes":["FS-中央柱底座","FS-五星滚轮","FS-四星脚垫","FS-四直腿","FS-圆盘底座","FS-实心圆盘转座","FS-实木腿","FS-异形/其他","FS-悬浮底座","FS-悬臂底座","FS-折叠交叉架","FS-敦实柱腿","FS-滚轮脚","FS-细金属腿","FS-落地底座","FS-金属框架底座","FS-雪橇底座"]},"E":{"description":"分别核对座面、靠背和脚架。薄壳外形不能证明塑料种类，织纹也不能证明纤维成分。","optionCodes":[]},"F":{"description":"根据动作前后对照图或机构确认倾仰、摇摆与收纳。向上堆高是叠放，前后嵌入是套叠。","optionCodes":["FS-储物","FS-光面软包","FS-分块面包块","FS-可拆洗套","FS-坐垫可拆","FS-局部软包","FS-抽箱储物","FS-拉扣","FS-无软包","FS-移动","FS-绗缝","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-饱满蓬松软包","FS-升降","FS-叠放","FS-套叠","FS-折叠","FS-旋转"]}}'::jsonb, '区分独立脚踏、坐墩与主体座椅，量底脚及座面最大投影。', 'fa933d8b56fcf2dc5e64b8c5bb473189'),
('POUF', '坐墩', '{"A":{"description":"看正常使用时的承坐面。圆座和椭圆看俯视长短轴，长凳沿左右延伸，躺椅沿腿部方向延伸。座高与席数另记。","optionCodes":["FS-低矮阔坐形","FS-分节柱形","FS-圆片座","FS-外露骨架形","FS-异形/其他","FS-弧形/环抱形","FS-方片座","FS-方盒形","FS-椭圆座","FS-模块化组合","FS-沙漏形/收腰","FS-蛋形/球形","FS-贝壳/花瓣形","FS-长条座","FS-马鞍座"]},"B":{"description":"看座背是否连体、背板分块及表层构造。张拉网面与硬板贴网要看边缘如何固定。","optionCodes":["FS-全软包","FS-开放条板","FS-异形/其他","FS-无靠背"]},"C":{"description":"沿座侧找扶手、侧翼、托盘和排联件。没有扶手与装有扶手不能同时选，选配件以实装为准。","optionCodes":["FS-侧置小几","FS-并排连接件","FS-异形/其他","FS-无扶手"]},"D":{"description":"从座底沿支撑件看到地面或吊点。星脚要数分支并看末端是轮还是脚垫。","optionCodes":["FS-中央柱底座","FS-五星滚轮","FS-四星脚垫","FS-四直腿","FS-圆盘底座","FS-实心圆盘转座","FS-实木腿","FS-异形/其他","FS-悬浮底座","FS-悬臂底座","FS-折叠交叉架","FS-敦实柱腿","FS-滚轮脚","FS-细金属腿","FS-落地底座","FS-金属框架底座","FS-雪橇底座"]},"E":{"description":"分别核对座面、靠背和脚架。薄壳外形不能证明塑料种类，织纹也不能证明纤维成分。","optionCodes":[]},"F":{"description":"根据动作前后对照图或机构确认倾仰、摇摆与收纳。向上堆高是叠放，前后嵌入是套叠。","optionCodes":["FS-储物","FS-光面软包","FS-分块面包块","FS-可拆洗套","FS-坐垫可拆","FS-局部软包","FS-抽箱储物","FS-拉扣","FS-无软包","FS-移动","FS-绗缝","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-饱满蓬松软包","FS-升降","FS-叠放","FS-套叠","FS-折叠","FS-旋转"]}}'::jsonb, '区分独立脚踏、坐墩与主体座椅，量底脚及座面最大投影。', '915edbb7450697ea49640359764a5015'),
('ROCKING_CHAIR', '摇椅', '{"A":{"description":"看正常使用时的承坐面。圆座和椭圆看俯视长短轴，长凳沿左右延伸，躺椅沿腿部方向延伸。座高与席数另记。","optionCodes":["FS-低矮躺座","FS-低矮阔坐形","FS-分节柱形","FS-圆片座","FS-外露骨架形","FS-异形/其他","FS-弧形/环抱形","FS-斗式包围座","FS-方片座","FS-方盒形","FS-椭圆座","FS-沙漏形/收腰","FS-蛋形/球形","FS-贝壳/花瓣形","FS-长躺面","FS-马鞍座"]},"B":{"description":"看座背是否连体、背板分块及表层构造。张拉网面与硬板贴网要看边缘如何固定。","optionCodes":["FS-Y形/叉骨靠背","FS-一体注塑壳背","FS-中高靠背","FS-低围背","FS-低靠背","FS-全软包","FS-分档躺背","FS-分段靠包","FS-可调节/翻折靠背","FS-可调高背","FS-圆弧半围背","FS-开放条板","FS-张拉网面","FS-无靠背","FS-条形/梳背靠背","FS-板面壳体靠背","FS-编织镂空靠背","FS-翼形包裹靠背","FS-薄壳背","FS-连体座背","FS-高围靠背","FS-高靠背"]},"C":{"description":"沿座侧找扶手、侧翼、托盘和排联件。没有扶手与装有扶手不能同时选，选配件以实装为准。","optionCodes":["FS-一体成型扶手","FS-低扶手","FS-侧置小几","FS-升降扶手","FS-卷边外翻扶手","FS-双侧突出翼","FS-固定扶手","FS-多向可调扶手","FS-宽厚扶手","FS-并排连接件","FS-异形/其他","FS-扶手","FS-斜面/梯形扶手","FS-无扶手","FS-木面扶手","FS-标准方扶手","FS-环形/圈形扶手","FS-细杆金属扶手","FS-翻转扶手","FS-连排扣"]},"D":{"description":"从座底沿支撑件看到地面或吊点。星脚要数分支并看末端是轮还是脚垫。","optionCodes":["FS-圆盘底座","FS-实木腿","FS-异形/其他","FS-摇椅底座","FS-细金属腿","FS-贴地滑轨","FS-金属框架底座"]},"E":{"description":"分别核对座面、靠背和脚架。薄壳外形不能证明塑料种类，织纹也不能证明纤维成分。","optionCodes":[]},"F":{"description":"根据动作前后对照图或机构确认倾仰、摇摆与收纳。向上堆高是叠放，前后嵌入是套叠。","optionCodes":["FS-储物","FS-光面软包","FS-分块面包块","FS-可拆洗套","FS-坐垫可拆","FS-局部软包","FS-抽箱储物","FS-拉扣","FS-无软包","FS-移动","FS-绗缝","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-饱满蓬松软包","FS-分档后仰","FS-头枕","FS-头枕调节","FS-折叠","FS-旋转","FS-脚托","FS-腰靠","FS-靠背后仰","FS-腰靠随动","FS-后仰悬停"]}}'::jsonb, '核对弧形摇脚或摇摆机构，标前后摆动范围。', '1bc789ac1ba07606ba585904698e5f51'),
('SHOE_BENCH', '换鞋凳', '{"A":{"description":"看正常使用时的承坐面。圆座和椭圆看俯视长短轴，长凳沿左右延伸，躺椅沿腿部方向延伸。座高与席数另记。","optionCodes":["FS-L型/转角组合","FS-一字型","FS-分节柱形","FS-外露骨架形","FS-异形/其他","FS-弧形/环抱形","FS-弧形长座","FS-方盒形","FS-模块化组合","FS-长条座"]},"B":{"description":"看座背是否连体、背板分块及表层构造。张拉网面与硬板贴网要看边缘如何固定。","optionCodes":["FS-中高靠背","FS-低围背","FS-低靠背","FS-全软包","FS-分段靠包","FS-圆弧半围背","FS-开放条板","FS-异形/其他","FS-无靠背","FS-条形/梳背靠背","FS-板面壳体靠背","FS-编织镂空靠背","FS-薄壳背","FS-连体座背","FS-高靠背"]},"C":{"description":"沿座侧找扶手、侧翼、托盘和排联件。没有扶手与装有扶手不能同时选，选配件以实装为准。","optionCodes":["FS-一体成型扶手","FS-低扶手","FS-侧置小几","FS-卷边外翻扶手","FS-双侧突出翼","FS-固定扶手","FS-宽厚扶手","FS-并排连接件","FS-异形/其他","FS-扶手","FS-斜面/梯形扶手","FS-无扶手","FS-木面扶手","FS-标准方扶手","FS-环形/圈形扶手","FS-细杆金属扶手","FS-翻转扶手","FS-连排扣"]},"D":{"description":"从座底沿支撑件看到地面或吊点。星脚要数分支并看末端是轮还是脚垫。","optionCodes":["FS-中央柱底座","FS-四直腿","FS-圆盘底座","FS-实木腿","FS-异形/其他","FS-悬浮底座","FS-悬臂底座","FS-折叠交叉架","FS-敦实柱腿","FS-滚轮脚","FS-细金属腿","FS-落地底座","FS-贴地滑轨","FS-金属框架底座","FS-长梁承重","FS-雪橇底座"]},"E":{"description":"分别核对座面、靠背和脚架。薄壳外形不能证明塑料种类，织纹也不能证明纤维成分。","optionCodes":[]},"F":{"description":"根据动作前后对照图或机构确认倾仰、摇摆与收纳。向上堆高是叠放，前后嵌入是套叠。","optionCodes":["FS-储物","FS-光面软包","FS-分块面包块","FS-可拆洗套","FS-坐垫可拆","FS-局部软包","FS-抽箱储物","FS-拉扣","FS-无软包","FS-移动","FS-绗缝","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-饱满蓬松软包","FS-叠放","FS-折叠"]}}'::jsonb, '按通长座面、两端突出与靠墙关系核对，抽屉或翻盖另留开启区。', 'd0639700b4d53da5ce4acd9ba1706c67'),
('STOOL', '矮凳', '{"A":{"description":"看正常使用时的承坐面。圆座和椭圆看俯视长短轴，长凳沿左右延伸，躺椅沿腿部方向延伸。座高与席数另记。","optionCodes":["FS-低矮阔坐形","FS-分节柱形","FS-圆片座","FS-外露骨架形","FS-异形/其他","FS-弧形/环抱形","FS-方片座","FS-方盒形","FS-椭圆座","FS-沙漏形/收腰","FS-蛋形/球形","FS-贝壳/花瓣形","FS-马鞍座"]},"B":{"description":"看座背是否连体、背板分块及表层构造。张拉网面与硬板贴网要看边缘如何固定。","optionCodes":["FS-全软包","FS-开放条板","FS-异形/其他","FS-无靠背"]},"C":{"description":"沿座侧找扶手、侧翼、托盘和排联件。没有扶手与装有扶手不能同时选，选配件以实装为准。","optionCodes":["FS-侧置小几","FS-并排连接件","FS-异形/其他","FS-无扶手","FS-脚踏环"]},"D":{"description":"从座底沿支撑件看到地面或吊点。星脚要数分支并看末端是轮还是脚垫。","optionCodes":["FS-中央柱底座","FS-五星滚轮","FS-四星脚垫","FS-四直腿","FS-圆盘底座","FS-实心圆盘转座","FS-实木腿","FS-异形/其他","FS-悬浮底座","FS-悬臂底座","FS-折叠交叉架","FS-敦实柱腿","FS-滚轮脚","FS-细金属腿","FS-落地底座","FS-金属框架底座","FS-雪橇底座"]},"E":{"description":"分别核对座面、靠背和脚架。薄壳外形不能证明塑料种类，织纹也不能证明纤维成分。","optionCodes":[]},"F":{"description":"根据动作前后对照图或机构确认倾仰、摇摆与收纳。向上堆高是叠放，前后嵌入是套叠。","optionCodes":["FS-储物","FS-光面软包","FS-分块面包块","FS-可拆洗套","FS-坐垫可拆","FS-局部软包","FS-抽箱储物","FS-拉扣","FS-无软包","FS-移动","FS-绗缝","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-饱满蓬松软包","FS-升降","FS-叠放","FS-套叠","FS-折叠","FS-旋转"]}}'::jsonb, '区分独立脚踏、坐墩与主体座椅，量底脚及座面最大投影。', 'ef0da9bfaa05ac8a033cf467de5b6bbf'),
('SUN_LOUNGER', '户外日光躺椅', '{"A":{"description":"看正常使用时的承坐面。圆座和椭圆看俯视长短轴，长凳沿左右延伸，躺椅沿腿部方向延伸。座高与席数另记。","optionCodes":["FS-低矮躺座","FS-低矮阔坐形","FS-分节柱形","FS-外露骨架形","FS-异形/其他","FS-弧形/环抱形","FS-斗式包围座","FS-方盒形","FS-贴地折背形","FS-长躺面"]},"B":{"description":"看座背是否连体、背板分块及表层构造。张拉网面与硬板贴网要看边缘如何固定。","optionCodes":["FS-Y形/叉骨靠背","FS-一体注塑壳背","FS-中高靠背","FS-低围背","FS-低靠背","FS-全软包","FS-分档躺背","FS-分段靠包","FS-可调节/翻折靠背","FS-可调高背","FS-圆弧半围背","FS-开放条板","FS-张拉网面","FS-无靠背","FS-条形/梳背靠背","FS-板面壳体靠背","FS-编织镂空靠背","FS-翼形包裹靠背","FS-薄壳背","FS-连体座背","FS-高围靠背","FS-高靠背"]},"C":{"description":"沿座侧找扶手、侧翼、托盘和排联件。没有扶手与装有扶手不能同时选，选配件以实装为准。","optionCodes":["FS-一体成型扶手","FS-低扶手","FS-侧置小几","FS-升降扶手","FS-卷边外翻扶手","FS-双侧突出翼","FS-固定扶手","FS-多向可调扶手","FS-宽厚扶手","FS-并排连接件","FS-异形/其他","FS-扶手","FS-斜面/梯形扶手","FS-无扶手","FS-木面扶手","FS-标准方扶手","FS-环形/圈形扶手","FS-细杆金属扶手","FS-翻转扶手","FS-连排扣"]},"D":{"description":"从座底沿支撑件看到地面或吊点。星脚要数分支并看末端是轮还是脚垫。","optionCodes":["FS-中央柱底座","FS-四星脚垫","FS-四直腿","FS-圆盘底座","FS-实心圆盘转座","FS-实木腿","FS-异形/其他","FS-悬浮底座","FS-悬臂底座","FS-折叠交叉架","FS-摇椅底座","FS-敦实柱腿","FS-滚轮脚","FS-细金属腿","FS-落地底座","FS-贴地滑轨","FS-金属框架底座","FS-雪橇底座"]},"E":{"description":"分别核对座面、靠背和脚架。薄壳外形不能证明塑料种类，织纹也不能证明纤维成分。","optionCodes":[]},"F":{"description":"根据动作前后对照图或机构确认倾仰、摇摆与收纳。向上堆高是叠放，前后嵌入是套叠。","optionCodes":["FS-储物","FS-光面软包","FS-分块面包块","FS-分档后仰","FS-前倾","FS-升降","FS-叠放","FS-可拆洗套","FS-坐垫可拆","FS-头枕","FS-头枕调节","FS-套叠","FS-局部软包","FS-座深调节","FS-异形/其他","FS-折叠","FS-抽箱储物","FS-拉扣","FS-旋转","FS-无软包","FS-椅背升降","FS-移动","FS-绗缝","FS-联动倾仰","FS-脚托","FS-腰靠","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-靠背后仰","FS-饱满蓬松软包"]}}'::jsonb, '按躺平、直坐两种状态核对靠背及脚托外伸。', '6b0b3d62258c62369e1448c43fee85b7'),
('VANITY_STOOL', '梳妆凳', '{"A":{"description":"看正常使用时的承坐面。圆座和椭圆看俯视长短轴，长凳沿左右延伸，躺椅沿腿部方向延伸。座高与席数另记。","optionCodes":["FS-低矮阔坐形","FS-分节柱形","FS-圆片座","FS-外露骨架形","FS-异形/其他","FS-弧形/环抱形","FS-方片座","FS-方盒形","FS-椭圆座","FS-模块化组合","FS-沙漏形/收腰","FS-蛋形/球形","FS-贝壳/花瓣形","FS-长条座","FS-马鞍座"]},"B":{"description":"看座背是否连体、背板分块及表层构造。张拉网面与硬板贴网要看边缘如何固定。","optionCodes":["FS-低靠背","FS-全软包","FS-开放条板","FS-异形/其他","FS-无靠背"]},"C":{"description":"沿座侧找扶手、侧翼、托盘和排联件。没有扶手与装有扶手不能同时选，选配件以实装为准。","optionCodes":["FS-低扶手","FS-侧置小几","FS-并排连接件","FS-异形/其他","FS-无扶手","FS-木面扶手","FS-细杆金属扶手","FS-连排扣","FS-脚踏环"]},"D":{"description":"从座底沿支撑件看到地面或吊点。星脚要数分支并看末端是轮还是脚垫。","optionCodes":["FS-中央柱底座","FS-五星滚轮","FS-四星脚垫","FS-四直腿","FS-圆盘底座","FS-实心圆盘转座","FS-实木腿","FS-异形/其他","FS-悬浮底座","FS-悬臂底座","FS-折叠交叉架","FS-摇椅底座","FS-敦实柱腿","FS-滚轮脚","FS-细金属腿","FS-落地底座","FS-金属框架底座","FS-雪橇底座"]},"E":{"description":"分别核对座面、靠背和脚架。薄壳外形不能证明塑料种类，织纹也不能证明纤维成分。","optionCodes":[]},"F":{"description":"根据动作前后对照图或机构确认倾仰、摇摆与收纳。向上堆高是叠放，前后嵌入是套叠。","optionCodes":["FS-储物","FS-光面软包","FS-分块面包块","FS-可拆洗套","FS-坐垫可拆","FS-局部软包","FS-抽箱储物","FS-拉扣","FS-无软包","FS-移动","FS-绗缝","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-饱满蓬松软包","FS-升降","FS-叠放","FS-套叠","FS-折叠","FS-旋转"]}}'::jsonb, '区分独立脚踏、坐墩与主体座椅，量底脚及座面最大投影。', 'a3c14af2eff7b091324462ea609fcda6'),
('WINDOW_BENCH', '窗边凳', '{"A":{"description":"看正常使用时的承坐面。圆座和椭圆看俯视长短轴，长凳沿左右延伸，躺椅沿腿部方向延伸。座高与席数另记。","optionCodes":["FS-L型/转角组合","FS-一字型","FS-分节柱形","FS-外露骨架形","FS-异形/其他","FS-弧形/环抱形","FS-弧形长座","FS-方盒形","FS-模块化组合","FS-长条座"]},"B":{"description":"看座背是否连体、背板分块及表层构造。张拉网面与硬板贴网要看边缘如何固定。","optionCodes":["FS-中高靠背","FS-低围背","FS-低靠背","FS-全软包","FS-分段靠包","FS-圆弧半围背","FS-开放条板","FS-异形/其他","FS-无靠背","FS-条形/梳背靠背","FS-板面壳体靠背","FS-编织镂空靠背","FS-薄壳背","FS-连体座背","FS-高靠背"]},"C":{"description":"沿座侧找扶手、侧翼、托盘和排联件。没有扶手与装有扶手不能同时选，选配件以实装为准。","optionCodes":["FS-一体成型扶手","FS-低扶手","FS-侧置小几","FS-卷边外翻扶手","FS-双侧突出翼","FS-固定扶手","FS-宽厚扶手","FS-并排连接件","FS-异形/其他","FS-扶手","FS-斜面/梯形扶手","FS-无扶手","FS-木面扶手","FS-标准方扶手","FS-环形/圈形扶手","FS-细杆金属扶手","FS-翻转扶手","FS-连排扣"]},"D":{"description":"从座底沿支撑件看到地面或吊点。星脚要数分支并看末端是轮还是脚垫。","optionCodes":["FS-中央柱底座","FS-四直腿","FS-圆盘底座","FS-实木腿","FS-异形/其他","FS-悬浮底座","FS-悬臂底座","FS-折叠交叉架","FS-敦实柱腿","FS-滚轮脚","FS-细金属腿","FS-落地底座","FS-贴地滑轨","FS-金属框架底座","FS-长梁承重","FS-雪橇底座"]},"E":{"description":"分别核对座面、靠背和脚架。薄壳外形不能证明塑料种类，织纹也不能证明纤维成分。","optionCodes":[]},"F":{"description":"根据动作前后对照图或机构确认倾仰、摇摆与收纳。向上堆高是叠放，前后嵌入是套叠。","optionCodes":["FS-储物","FS-光面软包","FS-分块面包块","FS-可拆洗套","FS-坐垫可拆","FS-局部软包","FS-抽箱储物","FS-拉扣","FS-无软包","FS-移动","FS-绗缝","FS-薄垫紧凑软包","FS-褶皱/抽褶","FS-饱满蓬松软包","FS-叠放","FS-折叠"]}}'::jsonb, '按通长座面、两端突出与靠墙关系核对，抽屉或翻盖另留开启区。', 'ee9788487f0797c7ab13701bee78e4b7'),
('CABINET_LIGHT', '柜内灯', '{"A":{"description":"看灯体是单点、线段、环、分枝还是阵列。多个灯头的朝向与轨道走向分开判断。","optionCodes":["LT-其他","LT-圆盘形","LT-柱形","LT-点线组合","LT-环形","LT-矩阵组灯","LT-细线框","LT-细长墙洗形","LT-长条形"]},"B":{"description":"观察灯罩、透镜、反射面和格栅，出光方向看实际光口。防眩等级查型号资料。","optionCodes":["LT-亚克力罩","LT-其他","LT-双向出光","LT-反射间接光","LT-可换透光片","LT-扩散罩","LT-无罩裸光源","LT-格栅防眩","LT-玻璃罩","LT-透镜","LT-金属罩"]},"C":{"description":"核对吊点、支臂、轨道接头和供电连接，区分结构接头与仅供调角的转轴。","optionCodes":["LT-其他","LT-单点转接","LT-外置电源仓","LT-无臂直连","LT-模组拼接","LT-端头接口"]},"D":{"description":"沿支架找地面、桌面、墙面或顶面的安装点，侧看底盘是否嵌入安装面。","optionCodes":["LT-其他","LT-单点嵌装底座","LT-墙面支架","LT-壁挂式","LT-嵌入孔","LT-嵌入式","LT-表装底座","LT-轨道磁吸式"]},"E":{"description":"分清灯壳、灯罩、光学件和底座的材料。透明外观不足以区分玻璃与塑料。","optionCodes":[]},"F":{"description":"按控制器、活动关节和型号资料核对调光、转向、变焦、换模组或充电能力。","optionCodes":["LT-其他","LT-可充电","LT-可调焦","LT-可转向","LT-应急供电","LT-彩色玻璃","LT-无装饰","LT-木珠串饰","LT-模块更换","LT-水晶挂饰","LT-流苏穗边","LT-绳编缠绕","LT-羽毛装饰","LT-调光","LT-金属饰件","LT-镂空雕花"]}}'::jsonb, '按柜内安装面和出线口定位，核对门扇净空。', '88feff82bdda7b6f756ab0680925e61c'),
('CEILING_LIGHT', '吸顶灯', '{"A":{"description":"看灯体是单点、线段、环、分枝还是阵列。多个灯头的朝向与轨道走向分开判断。","optionCodes":["LT-仿生异形","LT-伞形","LT-其他","LT-分子式","LT-圆盘形","LT-层叠环","LT-枝形","LT-柱形","LT-点线组合","LT-环形","LT-球形","LT-矩阵组灯","LT-笼形","LT-细线框","LT-细长墙洗形","LT-蘑菇形","LT-长条形","LT-非对称弧形"]},"B":{"description":"观察灯罩、透镜、反射面和格栅，出光方向看实际光口。防眩等级查型号资料。","optionCodes":["LT-玻璃罩","LT-亚克力罩","LT-金属罩","LT-布艺罩","LT-无罩裸光源","LT-褶皱罩","LT-藤竹编织罩","LT-纸质罩","LT-水晶罩串","LT-其他","LT-扩散罩","LT-透镜","LT-格栅防眩","LT-反射间接光","LT-双向出光","LT-可换透光片","LT-陶瓷罩"]},"C":{"description":"核对吊点、支臂、轨道接头和供电连接，区分结构接头与仅供调角的转轴。","optionCodes":["LT-其他","LT-单点转接","LT-外置电源仓","LT-多枝灯臂","LT-弧形悬臂","LT-摆臂","LT-无臂直连","LT-模组拼接","LT-端头接口"]},"D":{"description":"沿支架找地面、桌面、墙面或顶面的安装点，侧看底盘是否嵌入安装面。","optionCodes":["LT-其他","LT-吊顶线盒","LT-吸顶式","LT-表装底座"]},"E":{"description":"分清灯壳、灯罩、光学件和底座的材料。透明外观不足以区分玻璃与塑料。","optionCodes":[]},"F":{"description":"按控制器、活动关节和型号资料核对调光、转向、变焦、换模组或充电能力。","optionCodes":["LT-其他","LT-可充电","LT-可调焦","LT-可转向","LT-应急供电","LT-彩色玻璃","LT-无装饰","LT-木珠串饰","LT-模块更换","LT-水晶挂饰","LT-流苏穗边","LT-绳编缠绕","LT-羽毛装饰","LT-调光","LT-金属饰件","LT-镂空雕花","LT-陶瓷花饰"]}}'::jsonb, '定位吸顶底盘和灯体边界，记录顶面下凸高度。', 'c2ea12dc78f70c037b53adef19be5f61'),
('CHANDELIER', '枝形吊灯', '{"A":{"description":"看灯体是单点、线段、环、分枝还是阵列。多个灯头的朝向与轨道走向分开判断。","optionCodes":["LT-仿生异形","LT-伞形","LT-其他","LT-分子式","LT-圆盘形","LT-层叠环","LT-枝形","LT-柱形","LT-点线组合","LT-环形","LT-球形","LT-矩阵组灯","LT-笼形","LT-细线框","LT-细长墙洗形","LT-蘑菇形","LT-长条形","LT-非对称弧形"]},"B":{"description":"观察灯罩、透镜、反射面和格栅，出光方向看实际光口。防眩等级查型号资料。","optionCodes":["LT-玻璃罩","LT-亚克力罩","LT-金属罩","LT-布艺罩","LT-无罩裸光源","LT-褶皱罩","LT-藤竹编织罩","LT-纸质罩","LT-水晶罩串","LT-其他","LT-扩散罩","LT-透镜","LT-格栅防眩","LT-反射间接光","LT-双向出光","LT-可换透光片","LT-陶瓷罩"]},"C":{"description":"核对吊点、支臂、轨道接头和供电连接，区分结构接头与仅供调角的转轴。","optionCodes":["LT-偏心吊点","LT-其他","LT-单点转接","LT-双吊点","LT-吊线吊杆","LT-外置电源仓","LT-多枝灯臂","LT-弧形悬臂","LT-无臂直连","LT-模组拼接","LT-直杆立杆","LT-端头接口","LT-轨道转接","LT-轨道连接","LT-链条悬挂"]},"D":{"description":"沿支架找地面、桌面、墙面或顶面的安装点，侧看底盘是否嵌入安装面。","optionCodes":["LT-其他","LT-吊挂式","LT-吊挂轨","LT-吊顶线盒","LT-吸顶式","LT-表装底座","LT-轨道磁吸式"]},"E":{"description":"分清灯壳、灯罩、光学件和底座的材料。透明外观不足以区分玻璃与塑料。","optionCodes":[]},"F":{"description":"按控制器、活动关节和型号资料核对调光、转向、变焦、换模组或充电能力。","optionCodes":["LT-无装饰","LT-水晶挂饰","LT-金属饰件","LT-镂空雕花","LT-流苏穗边","LT-彩色玻璃","LT-绳编缠绕","LT-羽毛装饰","LT-木珠串饰","LT-其他","LT-调光","LT-可转向","LT-可调焦","LT-可充电","LT-应急供电","LT-模块更换","LT-可调吊长","LT-低压轨道供电","LT-陶瓷花饰"]}}'::jsonb, '记录吊点、吊线长度和最外灯臂，核对净高。', '65f3c6925a7956731d138e296356ecb2'),
('CLAMP_LIGHT', '夹式灯', '{"A":{"description":"看灯体是单点、线段、环、分枝还是阵列。多个灯头的朝向与轨道走向分开判断。","optionCodes":["LT-仿生异形","LT-伞形","LT-其他","LT-分子式","LT-圆盘形","LT-层叠环","LT-枝形","LT-柱形","LT-点线组合","LT-环形","LT-球形","LT-矩阵组灯","LT-笼形","LT-细线框","LT-细长墙洗形","LT-蘑菇形","LT-长条形","LT-非对称弧形"]},"B":{"description":"观察灯罩、透镜、反射面和格栅，出光方向看实际光口。防眩等级查型号资料。","optionCodes":["LT-玻璃罩","LT-亚克力罩","LT-金属罩","LT-布艺罩","LT-无罩裸光源","LT-褶皱罩","LT-藤竹编织罩","LT-纸质罩","LT-水晶罩串","LT-其他","LT-扩散罩","LT-透镜","LT-格栅防眩","LT-反射间接光","LT-双向出光","LT-可换透光片","LT-陶瓷罩"]},"C":{"description":"核对吊点、支臂、轨道接头和供电连接，区分结构接头与仅供调角的转轴。","optionCodes":["LT-其他","LT-单点转接","LT-外置电源仓","LT-多枝灯臂","LT-弧形悬臂","LT-折叠摇臂","LT-摆臂","LT-无臂直连","LT-模组拼接","LT-直杆立杆","LT-端头接口","LT-鹅颈软管"]},"D":{"description":"沿支架找地面、桌面、墙面或顶面的安装点，侧看底盘是否嵌入安装面。","optionCodes":["LT-夹持式","LT-桌边夹"]},"E":{"description":"分清灯壳、灯罩、光学件和底座的材料。透明外观不足以区分玻璃与塑料。","optionCodes":[]},"F":{"description":"按控制器、活动关节和型号资料核对调光、转向、变焦、换模组或充电能力。","optionCodes":["LT-其他","LT-可充电","LT-可调焦","LT-可转向","LT-应急供电","LT-彩色玻璃","LT-无装饰","LT-木珠串饰","LT-模块更换","LT-水晶挂饰","LT-流苏穗边","LT-绳编缠绕","LT-羽毛装饰","LT-调光","LT-金属饰件","LT-镂空雕花"]}}'::jsonb, '标夹持边、夹口厚度与摇臂活动区。', '5da430be862e283ab5b1374517aa039e'),
('DECORATIVE_LIGHT', '装饰灯', '{"A":{"description":"看灯体是单点、线段、环、分枝还是阵列。多个灯头的朝向与轨道走向分开判断。","optionCodes":["LT-球形","LT-圆盘形","LT-长条形","LT-环形","LT-枝形","LT-伞形","LT-蘑菇形","LT-分子式","LT-柱形","LT-笼形","LT-仿生异形","LT-其他","LT-细线框","LT-矩阵组灯","LT-非对称弧形","LT-细长墙洗形","LT-层叠环","LT-点线组合","LT-轨道模组轮廓"]},"B":{"description":"观察灯罩、透镜、反射面和格栅，出光方向看实际光口。防眩等级查型号资料。","optionCodes":["LT-玻璃罩","LT-亚克力罩","LT-金属罩","LT-布艺罩","LT-无罩裸光源","LT-褶皱罩","LT-藤竹编织罩","LT-纸质罩","LT-水晶罩串","LT-其他","LT-扩散罩","LT-透镜","LT-格栅防眩","LT-反射间接光","LT-双向出光","LT-可换透光片","LT-陶瓷罩"]},"C":{"description":"核对吊点、支臂、轨道接头和供电连接，区分结构接头与仅供调角的转轴。","optionCodes":["LT-吊线吊杆","LT-无臂直连","LT-多枝灯臂","LT-直杆立杆","LT-弧形悬臂","LT-折叠摇臂","LT-链条悬挂","LT-轨道连接","LT-鹅颈软管","LT-其他","LT-偏心吊点","LT-双吊点","LT-摆臂","LT-轨道转接","LT-模组拼接","LT-外置电源仓","LT-轨道转角","LT-端头接口","LT-单点转接"]},"D":{"description":"沿支架找地面、桌面、墙面或顶面的安装点，侧看底盘是否嵌入安装面。","optionCodes":["LT-吊挂式","LT-吸顶式","LT-桌面台式","LT-落地立式","LT-壁挂式","LT-嵌入式","LT-轨道磁吸式","LT-夹持式","LT-其他","LT-嵌入孔","LT-表装底座","LT-吊顶线盒","LT-墙面支架","LT-桌边夹","LT-配重底盘","LT-地面插杆","LT-嵌顶轨","LT-表装轨","LT-吊挂轨","LT-单点嵌装底座","LT-提携式"]},"E":{"description":"分清灯壳、灯罩、光学件和底座的材料。透明外观不足以区分玻璃与塑料。","optionCodes":[]},"F":{"description":"按控制器、活动关节和型号资料核对调光、转向、变焦、换模组或充电能力。","optionCodes":["LT-无装饰","LT-水晶挂饰","LT-金属饰件","LT-镂空雕花","LT-流苏穗边","LT-彩色玻璃","LT-绳编缠绕","LT-羽毛装饰","LT-木珠串饰","LT-其他","LT-调光","LT-可转向","LT-可调焦","LT-可充电","LT-应急供电","LT-模块更换","LT-可调吊长","LT-低压轨道供电","LT-陶瓷花饰"]}}'::jsonb, '按具体摆放方式标灯体外廓、安装点和线缆。', '62ab5ea27d713f6e8b9f1d8e65264888'),
('FLEX_LED_STRIP', '线性灯带', '{"A":{"description":"看灯体是单点、线段、环、分枝还是阵列。多个灯头的朝向与轨道走向分开判断。","optionCodes":["LT-其他","LT-点线组合","LT-环形","LT-细线框","LT-细长墙洗形","LT-长条形","LT-非对称弧形"]},"B":{"description":"观察灯罩、透镜、反射面和格栅，出光方向看实际光口。防眩等级查型号资料。","optionCodes":["LT-亚克力罩","LT-其他","LT-双向出光","LT-反射间接光","LT-可换透光片","LT-扩散罩","LT-无罩裸光源","LT-格栅防眩","LT-玻璃罩","LT-透镜","LT-金属罩"]},"C":{"description":"核对吊点、支臂、轨道接头和供电连接，区分结构接头与仅供调角的转轴。","optionCodes":["LT-其他","LT-单点转接","LT-外置电源仓","LT-无臂直连","LT-模组拼接","LT-端头接口","LT-轨道转角","LT-轨道连接"]},"D":{"description":"沿支架找地面、桌面、墙面或顶面的安装点，侧看底盘是否嵌入安装面。","optionCodes":["LT-其他","LT-单点嵌装底座","LT-吸顶式","LT-壁挂式","LT-嵌入式","LT-嵌顶轨","LT-表装底座","LT-表装轨","LT-轨道磁吸式"]},"E":{"description":"分清灯壳、灯罩、光学件和底座的材料。透明外观不足以区分玻璃与塑料。","optionCodes":[]},"F":{"description":"按控制器、活动关节和型号资料核对调光、转向、变焦、换模组或充电能力。","optionCodes":["LT-低压轨道供电","LT-其他","LT-可充电","LT-可调焦","LT-可转向","LT-应急供电","LT-无装饰","LT-模块更换","LT-调光","LT-金属饰件"]}}'::jsonb, '标灯带全长、弯折处和电源位置，按安装路径量取。', '9548c0369a5e93ffe0b39656f400d6dc'),
('FLOOR_LAMP', '落地灯', '{"A":{"description":"看灯体是单点、线段、环、分枝还是阵列。多个灯头的朝向与轨道走向分开判断。","optionCodes":["LT-仿生异形","LT-伞形","LT-其他","LT-分子式","LT-圆盘形","LT-层叠环","LT-枝形","LT-柱形","LT-点线组合","LT-环形","LT-球形","LT-矩阵组灯","LT-笼形","LT-细线框","LT-细长墙洗形","LT-蘑菇形","LT-长条形","LT-非对称弧形"]},"B":{"description":"观察灯罩、透镜、反射面和格栅，出光方向看实际光口。防眩等级查型号资料。","optionCodes":["LT-玻璃罩","LT-亚克力罩","LT-金属罩","LT-布艺罩","LT-无罩裸光源","LT-褶皱罩","LT-藤竹编织罩","LT-纸质罩","LT-水晶罩串","LT-其他","LT-扩散罩","LT-透镜","LT-格栅防眩","LT-反射间接光","LT-双向出光","LT-可换透光片","LT-陶瓷罩"]},"C":{"description":"核对吊点、支臂、轨道接头和供电连接，区分结构接头与仅供调角的转轴。","optionCodes":["LT-其他","LT-单点转接","LT-外置电源仓","LT-多枝灯臂","LT-弧形悬臂","LT-折叠摇臂","LT-摆臂","LT-无臂直连","LT-模组拼接","LT-直杆立杆","LT-端头接口","LT-鹅颈软管"]},"D":{"description":"沿支架找地面、桌面、墙面或顶面的安装点，侧看底盘是否嵌入安装面。","optionCodes":["LT-其他","LT-落地立式","LT-配重底盘","LT-提携式"]},"E":{"description":"分清灯壳、灯罩、光学件和底座的材料。透明外观不足以区分玻璃与塑料。","optionCodes":[]},"F":{"description":"按控制器、活动关节和型号资料核对调光、转向、变焦、换模组或充电能力。","optionCodes":["LT-其他","LT-可充电","LT-可调焦","LT-可转向","LT-应急供电","LT-彩色玻璃","LT-无装饰","LT-木珠串饰","LT-模块更换","LT-水晶挂饰","LT-流苏穗边","LT-绳编缠绕","LT-羽毛装饰","LT-调光","LT-金属饰件","LT-镂空雕花","LT-陶瓷花饰"]}}'::jsonb, '分别量配重底盘和灯罩投影，悬臂另标扫过范围。', '8687d19b5edf3ac2ce48920b050cb31e'),
('GARDEN_LIGHT', '庭院灯', '{"A":{"description":"看灯体是单点、线段、环、分枝还是阵列。多个灯头的朝向与轨道走向分开判断。","optionCodes":["LT-球形","LT-圆盘形","LT-长条形","LT-环形","LT-枝形","LT-伞形","LT-蘑菇形","LT-分子式","LT-柱形","LT-笼形","LT-仿生异形","LT-其他","LT-细线框","LT-矩阵组灯","LT-非对称弧形","LT-细长墙洗形","LT-层叠环","LT-点线组合","LT-轨道模组轮廓"]},"B":{"description":"观察灯罩、透镜、反射面和格栅，出光方向看实际光口。防眩等级查型号资料。","optionCodes":["LT-玻璃罩","LT-亚克力罩","LT-金属罩","LT-布艺罩","LT-无罩裸光源","LT-褶皱罩","LT-藤竹编织罩","LT-纸质罩","LT-水晶罩串","LT-其他","LT-扩散罩","LT-透镜","LT-格栅防眩","LT-反射间接光","LT-双向出光","LT-可换透光片","LT-陶瓷罩"]},"C":{"description":"核对吊点、支臂、轨道接头和供电连接，区分结构接头与仅供调角的转轴。","optionCodes":["LT-偏心吊点","LT-其他","LT-单点转接","LT-双吊点","LT-吊线吊杆","LT-外置电源仓","LT-多枝灯臂","LT-弧形悬臂","LT-摆臂","LT-无臂直连","LT-模组拼接","LT-直杆立杆","LT-端头接口","LT-轨道转接","LT-轨道转角","LT-轨道连接","LT-链条悬挂","LT-鹅颈软管"]},"D":{"description":"沿支架找地面、桌面、墙面或顶面的安装点，侧看底盘是否嵌入安装面。","optionCodes":["LT-其他","LT-单点嵌装底座","LT-吊挂式","LT-吊挂轨","LT-吊顶线盒","LT-吸顶式","LT-地面插杆","LT-墙面支架","LT-壁挂式","LT-嵌入孔","LT-嵌入式","LT-嵌顶轨","LT-落地立式","LT-表装底座","LT-表装轨","LT-轨道磁吸式","LT-配重底盘","LT-提携式"]},"E":{"description":"分清灯壳、灯罩、光学件和底座的材料。透明外观不足以区分玻璃与塑料。","optionCodes":[]},"F":{"description":"按控制器、活动关节和型号资料核对调光、转向、变焦、换模组或充电能力。","optionCodes":["LT-无装饰","LT-水晶挂饰","LT-金属饰件","LT-镂空雕花","LT-流苏穗边","LT-彩色玻璃","LT-绳编缠绕","LT-羽毛装饰","LT-木珠串饰","LT-其他","LT-调光","LT-可转向","LT-可调焦","LT-可充电","LT-应急供电","LT-模块更换","LT-可调吊长","LT-低压轨道供电","LT-陶瓷花饰"]}}'::jsonb, '标定位点和地面基础，悬挑灯头另量出挑距离。', '0368f76bbbadc912e8b4faddd1181806'),
('LOW_LEVEL_STEP_LIGHT', '地脚／台阶照明', '{"A":{"description":"看灯体是单点、线段、环、分枝还是阵列。多个灯头的朝向与轨道走向分开判断。","optionCodes":["LT-其他","LT-圆盘形","LT-柱形","LT-点线组合","LT-矩阵组灯","LT-细长墙洗形","LT-长条形"]},"B":{"description":"观察灯罩、透镜、反射面和格栅，出光方向看实际光口。防眩等级查型号资料。","optionCodes":["LT-亚克力罩","LT-其他","LT-双向出光","LT-反射间接光","LT-可换透光片","LT-扩散罩","LT-无罩裸光源","LT-格栅防眩","LT-玻璃罩","LT-透镜","LT-金属罩"]},"C":{"description":"核对吊点、支臂、轨道接头和供电连接，区分结构接头与仅供调角的转轴。","optionCodes":["LT-其他","LT-单点转接","LT-外置电源仓","LT-无臂直连","LT-模组拼接","LT-端头接口"]},"D":{"description":"沿支架找地面、桌面、墙面或顶面的安装点，侧看底盘是否嵌入安装面。","optionCodes":["LT-其他","LT-单点嵌装底座","LT-墙面支架","LT-壁挂式","LT-嵌入孔","LT-嵌入式","LT-表装底座"]},"E":{"description":"分清灯壳、灯罩、光学件和底座的材料。透明外观不足以区分玻璃与塑料。","optionCodes":[]},"F":{"description":"按控制器、活动关节和型号资料核对调光、转向、变焦、换模组或充电能力。","optionCodes":["LT-其他","LT-可充电","LT-可调焦","LT-可转向","LT-应急供电","LT-彩色玻璃","LT-无装饰","LT-木珠串饰","LT-模块更换","LT-水晶挂饰","LT-流苏穗边","LT-绳编缠绕","LT-羽毛装饰","LT-调光","LT-金属饰件","LT-镂空雕花"]}}'::jsonb, '按完成地面和踏步边定位，区分开孔和外露尺寸。', '57adb459635b948153294af83c69c585'),
('OUTDOOR_LIGHT', '户外灯', '{"A":{"description":"看灯体是单点、线段、环、分枝还是阵列。多个灯头的朝向与轨道走向分开判断。","optionCodes":["LT-球形","LT-圆盘形","LT-长条形","LT-环形","LT-枝形","LT-伞形","LT-蘑菇形","LT-分子式","LT-柱形","LT-笼形","LT-仿生异形","LT-其他","LT-细线框","LT-矩阵组灯","LT-非对称弧形","LT-细长墙洗形","LT-层叠环","LT-点线组合","LT-轨道模组轮廓"]},"B":{"description":"观察灯罩、透镜、反射面和格栅，出光方向看实际光口。防眩等级查型号资料。","optionCodes":["LT-玻璃罩","LT-亚克力罩","LT-金属罩","LT-布艺罩","LT-无罩裸光源","LT-褶皱罩","LT-藤竹编织罩","LT-纸质罩","LT-水晶罩串","LT-其他","LT-扩散罩","LT-透镜","LT-格栅防眩","LT-反射间接光","LT-双向出光","LT-可换透光片","LT-陶瓷罩"]},"C":{"description":"核对吊点、支臂、轨道接头和供电连接，区分结构接头与仅供调角的转轴。","optionCodes":["LT-偏心吊点","LT-其他","LT-单点转接","LT-双吊点","LT-吊线吊杆","LT-外置电源仓","LT-多枝灯臂","LT-弧形悬臂","LT-摆臂","LT-无臂直连","LT-模组拼接","LT-直杆立杆","LT-端头接口","LT-轨道转接","LT-轨道转角","LT-轨道连接","LT-链条悬挂","LT-鹅颈软管"]},"D":{"description":"沿支架找地面、桌面、墙面或顶面的安装点，侧看底盘是否嵌入安装面。","optionCodes":["LT-其他","LT-单点嵌装底座","LT-吊挂式","LT-吊挂轨","LT-吊顶线盒","LT-吸顶式","LT-地面插杆","LT-墙面支架","LT-壁挂式","LT-嵌入孔","LT-嵌入式","LT-嵌顶轨","LT-落地立式","LT-表装底座","LT-表装轨","LT-轨道磁吸式","LT-配重底盘","LT-提携式"]},"E":{"description":"分清灯壳、灯罩、光学件和底座的材料。透明外观不足以区分玻璃与塑料。","optionCodes":[]},"F":{"description":"按控制器、活动关节和型号资料核对调光、转向、变焦、换模组或充电能力。","optionCodes":["LT-无装饰","LT-水晶挂饰","LT-金属饰件","LT-镂空雕花","LT-流苏穗边","LT-彩色玻璃","LT-绳编缠绕","LT-羽毛装饰","LT-木珠串饰","LT-其他","LT-调光","LT-可转向","LT-可调焦","LT-可充电","LT-应急供电","LT-模块更换","LT-可调吊长","LT-低压轨道供电","LT-陶瓷花饰"]}}'::jsonb, '标定位点和地面基础，悬挑灯头另量出挑距离。', '41fac7e2577f95e936bf4500f86b1a17'),
('PENDANT_LIGHT', '吊灯', '{"A":{"description":"看灯体是单点、线段、环、分枝还是阵列。多个灯头的朝向与轨道走向分开判断。","optionCodes":["LT-仿生异形","LT-伞形","LT-其他","LT-分子式","LT-圆盘形","LT-层叠环","LT-枝形","LT-柱形","LT-点线组合","LT-环形","LT-球形","LT-矩阵组灯","LT-笼形","LT-细线框","LT-细长墙洗形","LT-蘑菇形","LT-长条形","LT-非对称弧形"]},"B":{"description":"观察灯罩、透镜、反射面和格栅，出光方向看实际光口。防眩等级查型号资料。","optionCodes":["LT-玻璃罩","LT-亚克力罩","LT-金属罩","LT-布艺罩","LT-无罩裸光源","LT-褶皱罩","LT-藤竹编织罩","LT-纸质罩","LT-水晶罩串","LT-其他","LT-扩散罩","LT-透镜","LT-格栅防眩","LT-反射间接光","LT-双向出光","LT-可换透光片","LT-陶瓷罩"]},"C":{"description":"核对吊点、支臂、轨道接头和供电连接，区分结构接头与仅供调角的转轴。","optionCodes":["LT-偏心吊点","LT-其他","LT-单点转接","LT-双吊点","LT-吊线吊杆","LT-外置电源仓","LT-多枝灯臂","LT-弧形悬臂","LT-无臂直连","LT-模组拼接","LT-直杆立杆","LT-端头接口","LT-轨道转接","LT-轨道连接","LT-链条悬挂"]},"D":{"description":"沿支架找地面、桌面、墙面或顶面的安装点，侧看底盘是否嵌入安装面。","optionCodes":["LT-其他","LT-吊挂式","LT-吊挂轨","LT-吊顶线盒","LT-吸顶式","LT-表装底座","LT-轨道磁吸式"]},"E":{"description":"分清灯壳、灯罩、光学件和底座的材料。透明外观不足以区分玻璃与塑料。","optionCodes":[]},"F":{"description":"按控制器、活动关节和型号资料核对调光、转向、变焦、换模组或充电能力。","optionCodes":["LT-无装饰","LT-水晶挂饰","LT-金属饰件","LT-镂空雕花","LT-流苏穗边","LT-彩色玻璃","LT-绳编缠绕","LT-羽毛装饰","LT-木珠串饰","LT-其他","LT-调光","LT-可转向","LT-可调焦","LT-可充电","LT-应急供电","LT-模块更换","LT-可调吊长","LT-低压轨道供电","LT-陶瓷花饰"]}}'::jsonb, '记录吊点、吊线长度和最外灯臂，核对净高。', '90b0368c072cbdc44545b59c612ac4a3'),
('RECESSED_LIGHT', '嵌入式灯', '{"A":{"description":"看灯体是单点、线段、环、分枝还是阵列。多个灯头的朝向与轨道走向分开判断。","optionCodes":["LT-其他","LT-圆盘形","LT-柱形","LT-点线组合","LT-环形","LT-矩阵组灯","LT-细线框","LT-细长墙洗形","LT-长条形"]},"B":{"description":"观察灯罩、透镜、反射面和格栅，出光方向看实际光口。防眩等级查型号资料。","optionCodes":["LT-亚克力罩","LT-其他","LT-双向出光","LT-反射间接光","LT-可换透光片","LT-扩散罩","LT-无罩裸光源","LT-格栅防眩","LT-玻璃罩","LT-透镜","LT-金属罩"]},"C":{"description":"核对吊点、支臂、轨道接头和供电连接，区分结构接头与仅供调角的转轴。","optionCodes":["LT-其他","LT-单点转接","LT-外置电源仓","LT-摆臂","LT-无臂直连","LT-模组拼接","LT-端头接口"]},"D":{"description":"沿支架找地面、桌面、墙面或顶面的安装点，侧看底盘是否嵌入安装面。","optionCodes":["LT-单点嵌装底座","LT-嵌入孔","LT-嵌入式","LT-嵌顶轨"]},"E":{"description":"分清灯壳、灯罩、光学件和底座的材料。透明外观不足以区分玻璃与塑料。","optionCodes":[]},"F":{"description":"按控制器、活动关节和型号资料核对调光、转向、变焦、换模组或充电能力。","optionCodes":["LT-其他","LT-可充电","LT-可调焦","LT-可转向","LT-应急供电","LT-彩色玻璃","LT-无装饰","LT-木珠串饰","LT-模块更换","LT-水晶挂饰","LT-流苏穗边","LT-绳编缠绕","LT-羽毛装饰","LT-调光","LT-金属饰件","LT-镂空雕花"]}}'::jsonb, '标开孔轮廓、嵌入深度和露出面。', 'b550a0ed60c96c07b3860d4e798bbd37'),
('TABLE_LAMP', '台灯', '{"A":{"description":"看灯体是单点、线段、环、分枝还是阵列。多个灯头的朝向与轨道走向分开判断。","optionCodes":["LT-仿生异形","LT-伞形","LT-其他","LT-分子式","LT-圆盘形","LT-层叠环","LT-枝形","LT-柱形","LT-点线组合","LT-环形","LT-球形","LT-矩阵组灯","LT-笼形","LT-细线框","LT-细长墙洗形","LT-蘑菇形","LT-长条形","LT-非对称弧形"]},"B":{"description":"观察灯罩、透镜、反射面和格栅，出光方向看实际光口。防眩等级查型号资料。","optionCodes":["LT-玻璃罩","LT-亚克力罩","LT-金属罩","LT-布艺罩","LT-无罩裸光源","LT-褶皱罩","LT-藤竹编织罩","LT-纸质罩","LT-水晶罩串","LT-其他","LT-扩散罩","LT-透镜","LT-格栅防眩","LT-反射间接光","LT-双向出光","LT-可换透光片","LT-陶瓷罩"]},"C":{"description":"核对吊点、支臂、轨道接头和供电连接，区分结构接头与仅供调角的转轴。","optionCodes":["LT-其他","LT-单点转接","LT-外置电源仓","LT-多枝灯臂","LT-弧形悬臂","LT-折叠摇臂","LT-摆臂","LT-无臂直连","LT-模组拼接","LT-直杆立杆","LT-端头接口","LT-鹅颈软管"]},"D":{"description":"沿支架找地面、桌面、墙面或顶面的安装点，侧看底盘是否嵌入安装面。","optionCodes":["LT-其他","LT-夹持式","LT-桌边夹","LT-桌面台式","LT-配重底盘","LT-提携式"]},"E":{"description":"分清灯壳、灯罩、光学件和底座的材料。透明外观不足以区分玻璃与塑料。","optionCodes":[]},"F":{"description":"按控制器、活动关节和型号资料核对调光、转向、变焦、换模组或充电能力。","optionCodes":["LT-其他","LT-可充电","LT-可调焦","LT-可转向","LT-应急供电","LT-彩色玻璃","LT-无装饰","LT-木珠串饰","LT-模块更换","LT-水晶挂饰","LT-流苏穗边","LT-绳编缠绕","LT-羽毛装饰","LT-调光","LT-金属饰件","LT-镂空雕花","LT-陶瓷花饰"]}}'::jsonb, '按桌面定位灯座与灯臂活动范围。', '33347b3c0e5f8bdf2c797339f40e04f0'),
('TRACK_LIGHT', '轨道灯', '{"A":{"description":"看灯体是单点、线段、环、分枝还是阵列。多个灯头的朝向与轨道走向分开判断。","optionCodes":["LT-其他","LT-圆盘形","LT-柱形","LT-点线组合","LT-环形","LT-球形","LT-矩阵组灯","LT-细线框","LT-细长墙洗形","LT-轨道模组轮廓","LT-长条形","LT-非对称弧形"]},"B":{"description":"观察灯罩、透镜、反射面和格栅，出光方向看实际光口。防眩等级查型号资料。","optionCodes":["LT-亚克力罩","LT-其他","LT-双向出光","LT-反射间接光","LT-可换透光片","LT-扩散罩","LT-无罩裸光源","LT-格栅防眩","LT-玻璃罩","LT-透镜","LT-金属罩"]},"C":{"description":"核对吊点、支臂、轨道接头和供电连接，区分结构接头与仅供调角的转轴。","optionCodes":["LT-其他","LT-单点转接","LT-吊线吊杆","LT-外置电源仓","LT-摆臂","LT-无臂直连","LT-模组拼接","LT-端头接口","LT-轨道转接","LT-轨道转角","LT-轨道连接"]},"D":{"description":"沿支架找地面、桌面、墙面或顶面的安装点，侧看底盘是否嵌入安装面。","optionCodes":["LT-其他","LT-吊挂轨","LT-嵌顶轨","LT-表装轨","LT-轨道磁吸式"]},"E":{"description":"分清灯壳、灯罩、光学件和底座的材料。透明外观不足以区分玻璃与塑料。","optionCodes":[]},"F":{"description":"按控制器、活动关节和型号资料核对调光、转向、变焦、换模组或充电能力。","optionCodes":["LT-无装饰","LT-水晶挂饰","LT-金属饰件","LT-镂空雕花","LT-流苏穗边","LT-彩色玻璃","LT-绳编缠绕","LT-羽毛装饰","LT-木珠串饰","LT-其他","LT-调光","LT-可转向","LT-可调焦","LT-可充电","LT-应急供电","LT-模块更换","LT-可调吊长","LT-低压轨道供电","LT-陶瓷花饰"]}}'::jsonb, '沿轨道记录转角接头和灯头位置，标明可移动区间。', '58c98697b5c65846eff4c989b5136dea'),
('VANITY_LIGHT', '镜前灯', '{"A":{"description":"看灯体是单点、线段、环、分枝还是阵列。多个灯头的朝向与轨道走向分开判断。","optionCodes":["LT-仿生异形","LT-伞形","LT-其他","LT-分子式","LT-圆盘形","LT-层叠环","LT-枝形","LT-柱形","LT-点线组合","LT-环形","LT-球形","LT-矩阵组灯","LT-笼形","LT-细线框","LT-细长墙洗形","LT-蘑菇形","LT-长条形","LT-非对称弧形"]},"B":{"description":"观察灯罩、透镜、反射面和格栅，出光方向看实际光口。防眩等级查型号资料。","optionCodes":["LT-玻璃罩","LT-亚克力罩","LT-金属罩","LT-布艺罩","LT-无罩裸光源","LT-褶皱罩","LT-藤竹编织罩","LT-纸质罩","LT-水晶罩串","LT-其他","LT-扩散罩","LT-透镜","LT-格栅防眩","LT-反射间接光","LT-双向出光","LT-可换透光片","LT-陶瓷罩"]},"C":{"description":"核对吊点、支臂、轨道接头和供电连接，区分结构接头与仅供调角的转轴。","optionCodes":["LT-其他","LT-单点转接","LT-外置电源仓","LT-多枝灯臂","LT-弧形悬臂","LT-折叠摇臂","LT-摆臂","LT-无臂直连","LT-模组拼接","LT-直杆立杆","LT-端头接口","LT-鹅颈软管"]},"D":{"description":"沿支架找地面、桌面、墙面或顶面的安装点，侧看底盘是否嵌入安装面。","optionCodes":["LT-其他","LT-单点嵌装底座","LT-墙面支架","LT-壁挂式","LT-嵌入孔","LT-嵌入式","LT-表装底座"]},"E":{"description":"分清灯壳、灯罩、光学件和底座的材料。透明外观不足以区分玻璃与塑料。","optionCodes":[]},"F":{"description":"按控制器、活动关节和型号资料核对调光、转向、变焦、换模组或充电能力。","optionCodes":["LT-其他","LT-可充电","LT-可调焦","LT-可转向","LT-应急供电","LT-彩色玻璃","LT-无装饰","LT-木珠串饰","LT-模块更换","LT-水晶挂饰","LT-流苏穗边","LT-绳编缠绕","LT-羽毛装饰","LT-调光","LT-金属饰件","LT-镂空雕花"]}}'::jsonb, '以墙面或镜边为基准，核对灯臂突出、转动及镜门净空。', 'e99fd62ee883cbd910f2efb3be1d323c'),
('WALL_LIGHT', '壁灯', '{"A":{"description":"看灯体是单点、线段、环、分枝还是阵列。多个灯头的朝向与轨道走向分开判断。","optionCodes":["LT-仿生异形","LT-伞形","LT-其他","LT-分子式","LT-圆盘形","LT-层叠环","LT-枝形","LT-柱形","LT-点线组合","LT-环形","LT-球形","LT-矩阵组灯","LT-笼形","LT-细线框","LT-细长墙洗形","LT-蘑菇形","LT-长条形","LT-非对称弧形"]},"B":{"description":"观察灯罩、透镜、反射面和格栅，出光方向看实际光口。防眩等级查型号资料。","optionCodes":["LT-玻璃罩","LT-亚克力罩","LT-金属罩","LT-布艺罩","LT-无罩裸光源","LT-褶皱罩","LT-藤竹编织罩","LT-纸质罩","LT-水晶罩串","LT-其他","LT-扩散罩","LT-透镜","LT-格栅防眩","LT-反射间接光","LT-双向出光","LT-可换透光片","LT-陶瓷罩"]},"C":{"description":"核对吊点、支臂、轨道接头和供电连接，区分结构接头与仅供调角的转轴。","optionCodes":["LT-其他","LT-单点转接","LT-外置电源仓","LT-多枝灯臂","LT-弧形悬臂","LT-折叠摇臂","LT-摆臂","LT-无臂直连","LT-模组拼接","LT-直杆立杆","LT-端头接口","LT-鹅颈软管"]},"D":{"description":"沿支架找地面、桌面、墙面或顶面的安装点，侧看底盘是否嵌入安装面。","optionCodes":["LT-其他","LT-单点嵌装底座","LT-墙面支架","LT-壁挂式","LT-嵌入孔","LT-嵌入式","LT-表装底座"]},"E":{"description":"分清灯壳、灯罩、光学件和底座的材料。透明外观不足以区分玻璃与塑料。","optionCodes":[]},"F":{"description":"按控制器、活动关节和型号资料核对调光、转向、变焦、换模组或充电能力。","optionCodes":["LT-其他","LT-可充电","LT-可调焦","LT-可转向","LT-应急供电","LT-彩色玻璃","LT-无装饰","LT-木珠串饰","LT-模块更换","LT-水晶挂饰","LT-流苏穗边","LT-绳编缠绕","LT-羽毛装饰","LT-调光","LT-金属饰件","LT-镂空雕花","LT-陶瓷花饰"]}}'::jsonb, '以墙面或镜边为基准，核对灯臂突出、转动及镜门净空。', '675f3d8e8f6e63e290fd2a481e97a49f'),
('DECORATIVE_MIRROR', '装饰镜', '{"A":{"description":"正视镜面外缘、拼片排列和主轴方向。俯视占地还要看底座、墙面突出量和支架张角。","optionCodes":["MR-圆形","MR-椭圆形","MR-矩形","MR-拱形","MR-跑道形","MR-水滴形","MR-不规则有机形","MR-全身长镜","MR-多片组合","MR-异形/其他","MR-圆角矩形","MR-窄长拱","MR-扇形","MR-不对称自由形","MR-预排多片组合"]},"B":{"description":"区分无框、单框、双框及软包覆框。反射影像与实物边框需分清。","optionCodes":["MR-无框","MR-超窄框","MR-标准细框","MR-宽框","MR-双层框","MR-包覆软框","MR-雕塑异形框","MR-装饰雕花框","MR-异形/其他","MR-双料拼框","MR-外露撑框","MR-隐藏背板框"]},"C":{"description":"看斜切边、拼片接缝、翻门铰轴和折臂转接，区分镜片拼接与镜面装饰线。","optionCodes":["MR-平面直边","MR-磨边","MR-斜边/车边","MR-圆角","MR-烟熏/灰镜","MR-茶色镜","MR-分割拼镜","MR-波纹/艺术镜面","MR-异形/其他","MR-单片平镜","MR-折角拼镜","MR-组合分缝","MR-双面镜","MR-翻镜门","MR-铰接边","MR-拼柜侧饰板，镜柜主档沿用FC","MR-左铰","MR-右铰"]},"D":{"description":"确认重量由地面、台面、墙面还是柜体承担。靠墙倾放与固定壁挂分开判定。","optionCodes":["MR-壁挂","MR-落地斜靠","MR-落地自立支架","MR-台面摆放","MR-旋转支架","MR-吊带悬挂","MR-柜体一体","MR-嵌墙","MR-异形/其他","MR-壁挂单轴","MR-壁挂双折臂","MR-自立三脚","MR-穿衣镜A架","MR-台面配重底座","MR-明装突出","MR-与镜柜独立组合"]},"E":{"description":"分别记录镜面、边框和支撑件。镜背镀层、抗氧化处理等以型号资料为准。","optionCodes":[]},"F":{"description":"核对照明位置、放大区域、转动及伸缩。防雾和储物要有对应装置或产品资料。","optionCodes":["MR-无功能","MR-环形灯带","MR-背光","MR-前置灯","MR-储物","MR-可调角度","MR-双面旋转","MR-放大镜","MR-智能显示","MR-异形/其他","MR-伸缩","MR-旋转","MR-防雾","MR-触控","MR-放大","MR-挂物","MR-双面使用"]}}'::jsonb, '记录边框最宽处和悬挂位置，异形镜看真实外缘。', '5f4f2fbfecaa0f09909e709031da48b2'),
('FLOOR_MIRROR', '落地镜', '{"A":{"description":"正视镜面外缘、拼片排列和主轴方向。俯视占地还要看底座、墙面突出量和支架张角。","optionCodes":["MR-圆形","MR-椭圆形","MR-矩形","MR-拱形","MR-跑道形","MR-水滴形","MR-不规则有机形","MR-全身长镜","MR-多片组合","MR-异形/其他","MR-圆角矩形","MR-窄长拱","MR-扇形","MR-不对称自由形","MR-预排多片组合"]},"B":{"description":"区分无框、单框、双框及软包覆框。反射影像与实物边框需分清。","optionCodes":["MR-无框","MR-超窄框","MR-标准细框","MR-宽框","MR-双层框","MR-包覆软框","MR-雕塑异形框","MR-装饰雕花框","MR-异形/其他","MR-双料拼框","MR-外露撑框","MR-隐藏背板框"]},"C":{"description":"看斜切边、拼片接缝、翻门铰轴和折臂转接，区分镜片拼接与镜面装饰线。","optionCodes":["MR-分割拼镜","MR-单片平镜","MR-双面镜","MR-右铰","MR-圆角","MR-左铰","MR-平面直边","MR-异形/其他","MR-折角拼镜","MR-斜边/车边","MR-波纹/艺术镜面","MR-烟熏/灰镜","MR-磨边","MR-组合分缝","MR-翻镜门","MR-茶色镜","MR-铰接边"]},"D":{"description":"确认重量由地面、台面、墙面还是柜体承担。靠墙倾放与固定壁挂分开判定。","optionCodes":["MR-吊带悬挂","MR-壁挂","MR-异形/其他","MR-旋转支架","MR-穿衣镜A架","MR-自立三脚","MR-落地斜靠","MR-落地自立支架"]},"E":{"description":"分别记录镜面、边框和支撑件。镜背镀层、抗氧化处理等以型号资料为准。","optionCodes":[]},"F":{"description":"核对照明位置、放大区域、转动及伸缩。防雾和储物要有对应装置或产品资料。","optionCodes":["MR-储物","MR-前置灯","MR-双面使用","MR-双面旋转","MR-可调角度","MR-异形/其他","MR-挂物","MR-放大","MR-放大镜","MR-旋转","MR-无功能","MR-智能显示","MR-环形灯带","MR-背光","MR-触控","MR-防雾"]}}'::jsonb, '量支架展开深度和镜体斜靠后的突出。', '3a8a42eea87ca5aef94b9eb28c56b3ed'),
('LIGHTED_MIRROR', '灯光镜', '{"A":{"description":"正视镜面外缘、拼片排列和主轴方向。俯视占地还要看底座、墙面突出量和支架张角。","optionCodes":["MR-圆形","MR-椭圆形","MR-矩形","MR-拱形","MR-跑道形","MR-水滴形","MR-不规则有机形","MR-全身长镜","MR-多片组合","MR-异形/其他","MR-圆角矩形","MR-窄长拱","MR-扇形","MR-不对称自由形","MR-预排多片组合"]},"B":{"description":"区分无框、单框、双框及软包覆框。反射影像与实物边框需分清。","optionCodes":["MR-无框","MR-超窄框","MR-标准细框","MR-宽框","MR-双层框","MR-包覆软框","MR-雕塑异形框","MR-装饰雕花框","MR-异形/其他","MR-双料拼框","MR-外露撑框","MR-隐藏背板框"]},"C":{"description":"看斜切边、拼片接缝、翻门铰轴和折臂转接，区分镜片拼接与镜面装饰线。","optionCodes":["MR-平面直边","MR-磨边","MR-斜边/车边","MR-圆角","MR-烟熏/灰镜","MR-茶色镜","MR-分割拼镜","MR-波纹/艺术镜面","MR-异形/其他","MR-单片平镜","MR-折角拼镜","MR-组合分缝","MR-双面镜","MR-翻镜门","MR-铰接边","MR-拼柜侧饰板，镜柜主档沿用FC","MR-左铰","MR-右铰"]},"D":{"description":"确认重量由地面、台面、墙面还是柜体承担。靠墙倾放与固定壁挂分开判定。","optionCodes":["MR-壁挂","MR-落地斜靠","MR-落地自立支架","MR-台面摆放","MR-旋转支架","MR-吊带悬挂","MR-柜体一体","MR-嵌墙","MR-异形/其他","MR-壁挂单轴","MR-壁挂双折臂","MR-自立三脚","MR-穿衣镜A架","MR-台面配重底座","MR-明装突出","MR-与镜柜独立组合"]},"E":{"description":"分别记录镜面、边框和支撑件。镜背镀层、抗氧化处理等以型号资料为准。","optionCodes":[]},"F":{"description":"核对照明位置、放大区域、转动及伸缩。防雾和储物要有对应装置或产品资料。","optionCodes":["MR-伸缩","MR-储物","MR-前置灯","MR-双面使用","MR-双面旋转","MR-可调角度","MR-异形/其他","MR-挂物","MR-放大","MR-放大镜","MR-旋转","MR-智能显示","MR-环形灯带","MR-背光","MR-触控","MR-防雾"]}}'::jsonb, '标出线口、灯带外缘和操作侧。', '161867179d2afa4dab9d9751a25a0767'),
('MIRROR_SET', '组合拼镜', '{"A":{"description":"正视镜面外缘、拼片排列和主轴方向。俯视占地还要看底座、墙面突出量和支架张角。","optionCodes":["MR-圆形","MR-椭圆形","MR-矩形","MR-拱形","MR-跑道形","MR-水滴形","MR-不规则有机形","MR-全身长镜","MR-多片组合","MR-异形/其他","MR-圆角矩形","MR-窄长拱","MR-扇形","MR-不对称自由形","MR-预排多片组合"]},"B":{"description":"区分无框、单框、双框及软包覆框。反射影像与实物边框需分清。","optionCodes":["MR-无框","MR-超窄框","MR-标准细框","MR-宽框","MR-双层框","MR-包覆软框","MR-雕塑异形框","MR-装饰雕花框","MR-异形/其他","MR-双料拼框","MR-外露撑框","MR-隐藏背板框"]},"C":{"description":"看斜切边、拼片接缝、翻门铰轴和折臂转接，区分镜片拼接与镜面装饰线。","optionCodes":["MR-平面直边","MR-磨边","MR-斜边/车边","MR-圆角","MR-烟熏/灰镜","MR-茶色镜","MR-分割拼镜","MR-波纹/艺术镜面","MR-异形/其他","MR-单片平镜","MR-折角拼镜","MR-组合分缝","MR-双面镜","MR-翻镜门","MR-铰接边","MR-拼柜侧饰板，镜柜主档沿用FC","MR-左铰","MR-右铰"]},"D":{"description":"确认重量由地面、台面、墙面还是柜体承担。靠墙倾放与固定壁挂分开判定。","optionCodes":["MR-与镜柜独立组合","MR-台面摆放","MR-吊带悬挂","MR-壁挂","MR-壁挂单轴","MR-壁挂双折臂","MR-嵌墙","MR-异形/其他","MR-旋转支架","MR-明装突出","MR-柜体一体","MR-穿衣镜A架","MR-自立三脚","MR-落地斜靠","MR-落地自立支架"]},"E":{"description":"分别记录镜面、边框和支撑件。镜背镀层、抗氧化处理等以型号资料为准。","optionCodes":[]},"F":{"description":"核对照明位置、放大区域、转动及伸缩。防雾和储物要有对应装置或产品资料。","optionCodes":["MR-无功能","MR-环形灯带","MR-背光","MR-前置灯","MR-储物","MR-可调角度","MR-双面旋转","MR-放大镜","MR-智能显示","MR-异形/其他","MR-伸缩","MR-旋转","MR-防雾","MR-触控","MR-放大","MR-挂物","MR-双面使用"]}}'::jsonb, '同时标单片、拼缝和整组包络，留意片间间距。', 'e30203cc1a0c4290a4e72fa518f764d2'),
('PIVOT_WALL_MIRROR', '壁挂伸缩镜', '{"A":{"description":"正视镜面外缘、拼片排列和主轴方向。俯视占地还要看底座、墙面突出量和支架张角。","optionCodes":["MR-不对称自由形","MR-不规则有机形","MR-全身长镜","MR-圆形","MR-圆角矩形","MR-异形/其他","MR-扇形","MR-拱形","MR-椭圆形","MR-水滴形","MR-矩形","MR-窄长拱","MR-跑道形"]},"B":{"description":"区分无框、单框、双框及软包覆框。反射影像与实物边框需分清。","optionCodes":["MR-无框","MR-超窄框","MR-标准细框","MR-宽框","MR-双层框","MR-包覆软框","MR-雕塑异形框","MR-装饰雕花框","MR-异形/其他","MR-双料拼框","MR-外露撑框","MR-隐藏背板框"]},"C":{"description":"看斜切边、拼片接缝、翻门铰轴和折臂转接，区分镜片拼接与镜面装饰线。","optionCodes":["MR-单片平镜","MR-双面镜","MR-右铰","MR-圆角","MR-左铰","MR-平面直边","MR-异形/其他","MR-斜边/车边","MR-波纹/艺术镜面","MR-烟熏/灰镜","MR-磨边","MR-茶色镜","MR-铰接边"]},"D":{"description":"确认重量由地面、台面、墙面还是柜体承担。靠墙倾放与固定壁挂分开判定。","optionCodes":["MR-壁挂","MR-壁挂单轴","MR-壁挂双折臂","MR-旋转支架","MR-明装突出"]},"E":{"description":"分别记录镜面、边框和支撑件。镜背镀层、抗氧化处理等以型号资料为准。","optionCodes":[]},"F":{"description":"核对照明位置、放大区域、转动及伸缩。防雾和储物要有对应装置或产品资料。","optionCodes":["MR-伸缩","MR-储物","MR-前置灯","MR-双面使用","MR-双面旋转","MR-可调角度","MR-异形/其他","MR-挂物","MR-放大","MR-放大镜","MR-旋转","MR-智能显示","MR-环形灯带","MR-背光","MR-触控","MR-防雾"]}}'::jsonb, '以壁座为轴标出伸缩臂和镜面转动轨迹。', 'b45e82bf54bf92345d6c2f0d9121930b'),
('TABLE_MIRROR', '台镜', '{"A":{"description":"正视镜面外缘、拼片排列和主轴方向。俯视占地还要看底座、墙面突出量和支架张角。","optionCodes":["MR-不对称自由形","MR-不规则有机形","MR-圆形","MR-圆角矩形","MR-多片组合","MR-异形/其他","MR-扇形","MR-拱形","MR-椭圆形","MR-水滴形","MR-矩形","MR-窄长拱","MR-跑道形","MR-预排多片组合"]},"B":{"description":"区分无框、单框、双框及软包覆框。反射影像与实物边框需分清。","optionCodes":["MR-无框","MR-超窄框","MR-标准细框","MR-宽框","MR-双层框","MR-包覆软框","MR-雕塑异形框","MR-装饰雕花框","MR-异形/其他","MR-双料拼框","MR-外露撑框","MR-隐藏背板框"]},"C":{"description":"看斜切边、拼片接缝、翻门铰轴和折臂转接，区分镜片拼接与镜面装饰线。","optionCodes":["MR-分割拼镜","MR-单片平镜","MR-双面镜","MR-右铰","MR-圆角","MR-左铰","MR-平面直边","MR-异形/其他","MR-折角拼镜","MR-斜边/车边","MR-波纹/艺术镜面","MR-烟熏/灰镜","MR-磨边","MR-组合分缝","MR-茶色镜","MR-铰接边"]},"D":{"description":"确认重量由地面、台面、墙面还是柜体承担。靠墙倾放与固定壁挂分开判定。","optionCodes":["MR-台面摆放","MR-台面配重底座","MR-异形/其他","MR-旋转支架","MR-自立三脚"]},"E":{"description":"分别记录镜面、边框和支撑件。镜背镀层、抗氧化处理等以型号资料为准。","optionCodes":[]},"F":{"description":"核对照明位置、放大区域、转动及伸缩。防雾和储物要有对应装置或产品资料。","optionCodes":["MR-伸缩","MR-储物","MR-前置灯","MR-双面使用","MR-双面旋转","MR-可调角度","MR-异形/其他","MR-放大","MR-放大镜","MR-旋转","MR-无功能","MR-智能显示","MR-环形灯带","MR-背光","MR-触控","MR-防雾"]}}'::jsonb, '以台面底座定位，双面镜另计翻转空间。', '31f6a00ddc38331fdab9660f23aca6a2'),
('VANITY_MIRROR', '梳妆镜', '{"A":{"description":"正视镜面外缘、拼片排列和主轴方向。俯视占地还要看底座、墙面突出量和支架张角。","optionCodes":["MR-不对称自由形","MR-不规则有机形","MR-圆形","MR-圆角矩形","MR-多片组合","MR-异形/其他","MR-扇形","MR-拱形","MR-椭圆形","MR-水滴形","MR-矩形","MR-窄长拱","MR-跑道形","MR-预排多片组合"]},"B":{"description":"区分无框、单框、双框及软包覆框。反射影像与实物边框需分清。","optionCodes":["MR-无框","MR-超窄框","MR-标准细框","MR-宽框","MR-双层框","MR-包覆软框","MR-雕塑异形框","MR-装饰雕花框","MR-异形/其他","MR-双料拼框","MR-外露撑框","MR-隐藏背板框"]},"C":{"description":"看斜切边、拼片接缝、翻门铰轴和折臂转接，区分镜片拼接与镜面装饰线。","optionCodes":["MR-平面直边","MR-磨边","MR-斜边/车边","MR-圆角","MR-烟熏/灰镜","MR-茶色镜","MR-分割拼镜","MR-波纹/艺术镜面","MR-异形/其他","MR-单片平镜","MR-折角拼镜","MR-组合分缝","MR-双面镜","MR-翻镜门","MR-铰接边","MR-拼柜侧饰板，镜柜主档沿用FC","MR-左铰","MR-右铰"]},"D":{"description":"确认重量由地面、台面、墙面还是柜体承担。靠墙倾放与固定壁挂分开判定。","optionCodes":["MR-与镜柜独立组合","MR-台面摆放","MR-台面配重底座","MR-吊带悬挂","MR-壁挂","MR-壁挂单轴","MR-壁挂双折臂","MR-嵌墙","MR-异形/其他","MR-旋转支架","MR-明装突出","MR-柜体一体","MR-自立三脚","MR-落地自立支架"]},"E":{"description":"分别记录镜面、边框和支撑件。镜背镀层、抗氧化处理等以型号资料为准。","optionCodes":[]},"F":{"description":"核对照明位置、放大区域、转动及伸缩。防雾和储物要有对应装置或产品资料。","optionCodes":["MR-无功能","MR-环形灯带","MR-背光","MR-前置灯","MR-储物","MR-可调角度","MR-双面旋转","MR-放大镜","MR-智能显示","MR-异形/其他","MR-伸缩","MR-旋转","MR-防雾","MR-触控","MR-放大","MR-挂物","MR-双面使用"]}}'::jsonb, '核实台置或壁装，标镜面可动范围。', 'a3a16bc689129ad1f0deaff7c0d4091f'),
('WALL_MIRROR', '壁挂镜', '{"A":{"description":"正视镜面外缘、拼片排列和主轴方向。俯视占地还要看底座、墙面突出量和支架张角。","optionCodes":["MR-圆形","MR-椭圆形","MR-矩形","MR-拱形","MR-跑道形","MR-水滴形","MR-不规则有机形","MR-全身长镜","MR-多片组合","MR-异形/其他","MR-圆角矩形","MR-窄长拱","MR-扇形","MR-不对称自由形","MR-预排多片组合"]},"B":{"description":"区分无框、单框、双框及软包覆框。反射影像与实物边框需分清。","optionCodes":["MR-无框","MR-超窄框","MR-标准细框","MR-宽框","MR-双层框","MR-包覆软框","MR-雕塑异形框","MR-装饰雕花框","MR-异形/其他","MR-双料拼框","MR-外露撑框","MR-隐藏背板框"]},"C":{"description":"看斜切边、拼片接缝、翻门铰轴和折臂转接，区分镜片拼接与镜面装饰线。","optionCodes":["MR-平面直边","MR-磨边","MR-斜边/车边","MR-圆角","MR-烟熏/灰镜","MR-茶色镜","MR-分割拼镜","MR-波纹/艺术镜面","MR-异形/其他","MR-单片平镜","MR-折角拼镜","MR-组合分缝","MR-双面镜","MR-翻镜门","MR-铰接边","MR-拼柜侧饰板，镜柜主档沿用FC","MR-左铰","MR-右铰"]},"D":{"description":"确认重量由地面、台面、墙面还是柜体承担。靠墙倾放与固定壁挂分开判定。","optionCodes":["MR-与镜柜独立组合","MR-吊带悬挂","MR-壁挂","MR-壁挂单轴","MR-壁挂双折臂","MR-嵌墙","MR-异形/其他","MR-旋转支架","MR-明装突出","MR-柜体一体"]},"E":{"description":"分别记录镜面、边框和支撑件。镜背镀层、抗氧化处理等以型号资料为准。","optionCodes":[]},"F":{"description":"核对照明位置、放大区域、转动及伸缩。防雾和储物要有对应装置或产品资料。","optionCodes":["MR-无功能","MR-环形灯带","MR-背光","MR-前置灯","MR-储物","MR-可调角度","MR-双面旋转","MR-放大镜","MR-智能显示","MR-异形/其他","MR-伸缩","MR-旋转","MR-防雾","MR-触控","MR-放大","MR-挂物","MR-双面使用"]}}'::jsonb, '按墙面挂点定位，量框体及支臂的最大突出。', 'a9399de10b018d7dd558e3a6e5ce0b8b'),
('AIR_MATTRESS', '充气床垫', '{"A":{"description":"床垫铺平后看外缘和整体分片。可折叠与已分成独立两片分别判断，厚度另按规格。","optionCodes":["MT-三折","MT-上下复合垫","MT-分体组合型","MT-切角异形","MT-厚垫型","MT-双层/加厚舒适层","MT-双拼","MT-圆形","MT-圆角矩形","MT-异形/其他","MT-折叠型","MT-标准厚度","MT-薄垫型","MT-矩形"]},"B":{"description":"观察针织、绗缝、透气孔、加厚顶层和分块。表面的压线不等于内部承托分区。","optionCodes":["MT-光面","MT-菱形绗缝","MT-方格绗缝","MT-横条绗缝","MT-波浪绗缝","MT-深拉点/拉扣","MT-立体花纹针织","MT-分区纹理","MT-异形/其他","MT-针织光面","MT-立体分区面","MT-可拆上层罩","MT-绗缝分片","MT-抓绒冬面","MT-网眼夏面"]},"C":{"description":"沿边缘找包边、折点与分缝。分缝止于垫身中途还是贯穿到脚端，决定能否分成两片。","optionCodes":["MT-全长两片分缝","MT-加厚围边","MT-双层围边","MT-双拼接缝","MT-双色撞色包边","MT-圆角包边","MT-外层独立包边","MT-局部上半分缝，按订购规格取实际分缝尺寸","MT-异形/其他","MT-滚边/包边","MT-直边","MT-硬边支撑"]},"D":{"description":"查看侧围网、拉链、提手和可确认的边缘支撑。内部弹簧与垫芯结构以剖面资料为准。","optionCodes":["MT-素面侧围","MT-绗缝侧围","MT-透气网侧围","MT-分段拼接侧围","MT-带提手","MT-带拉链外套","MT-加固护边","MT-异形/其他","MT-一体围边","MT-双层侧围","MT-分区侧围","MT-网眼透气带","MT-围边独立拉链"]},"E":{"description":"外罩和可见承托面按成分标识确认。外层面料无法说明芯材是泡棉、棕还是弹簧。","optionCodes":[]},"F":{"description":"核对双面使用、拆洗、充气、折叠和独立调节。能拉开局部拉链不代表整套可洗。","optionCodes":["MT-充气","MT-分区标识","MT-分区独立","MT-半幅床基适配","MT-卷包/压缩包装","MT-双面可用","MT-可折叠","MT-可拆洗外套","MT-可替换舒适层","MT-同步床基适配","MT-左右独立支撑区域","MT-床基定位","MT-异形/其他","MT-独立舒适层/薄垫组合","MT-防滑底面"]}}'::jsonb, '以充气后宽深为准，标阀门和泵突出位置。', '19191116b95d7826540e7aaf3f62400e'),
('CUSTOM_SHAPE_MATTRESS', '异形／定制外轮廓床垫', '{"A":{"description":"床垫铺平后看外缘和整体分片。可折叠与已分成独立两片分别判断，厚度另按规格。","optionCodes":["MT-三折","MT-上下复合垫","MT-分体组合型","MT-切角异形","MT-厚垫型","MT-双层/加厚舒适层","MT-双拼","MT-圆形","MT-圆角矩形","MT-异形/其他","MT-折叠型","MT-枕顶型","MT-薄垫型"]},"B":{"description":"观察针织、绗缝、透气孔、加厚顶层和分块。表面的压线不等于内部承托分区。","optionCodes":["MT-光面","MT-菱形绗缝","MT-方格绗缝","MT-横条绗缝","MT-波浪绗缝","MT-深拉点/拉扣","MT-立体花纹针织","MT-分区纹理","MT-异形/其他","MT-针织光面","MT-立体分区面","MT-可拆上层罩","MT-绗缝分片","MT-抓绒冬面","MT-网眼夏面"]},"C":{"description":"沿边缘找包边、折点与分缝。分缝止于垫身中途还是贯穿到脚端，决定能否分成两片。","optionCodes":["MT-直边","MT-滚边/包边","MT-双色撞色包边","MT-加厚围边","MT-圆角包边","MT-双层围边","MT-异形/其他","MT-双拼接缝","MT-硬边支撑","MT-外层独立包边","MT-折点铰拼","MT-全长两片分缝","MT-局部上半分缝，按订购规格取实际分缝尺寸"]},"D":{"description":"查看侧围网、拉链、提手和可确认的边缘支撑。内部弹簧与垫芯结构以剖面资料为准。","optionCodes":["MT-素面侧围","MT-绗缝侧围","MT-透气网侧围","MT-分段拼接侧围","MT-带提手","MT-带拉链外套","MT-加固护边","MT-异形/其他","MT-一体围边","MT-双层侧围","MT-分区侧围","MT-网眼透气带","MT-围边独立拉链"]},"E":{"description":"外罩和可见承托面按成分标识确认。外层面料无法说明芯材是泡棉、棕还是弹簧。","optionCodes":[]},"F":{"description":"核对双面使用、拆洗、充气、折叠和独立调节。能拉开局部拉链不代表整套可洗。","optionCodes":["MT-分区标识","MT-分区独立","MT-半幅床基适配","MT-卷包/压缩包装","MT-双面可用","MT-可折叠","MT-可拆洗外套","MT-可替换舒适层","MT-同步床基适配","MT-左右独立支撑区域","MT-床基定位","MT-异形/其他","MT-无明显功能","MT-独立舒适层/薄垫组合","MT-防滑底面"]}}'::jsonb, '依订购图标异形切角、弧边和床头方向。', '1075dd7557ac3da4fc92de66c4754c2d'),
('FIBER_CORE_MATTRESS', '纤维芯床垫', '{"A":{"description":"床垫铺平后看外缘和整体分片。可折叠与已分成独立两片分别判断，厚度另按规格。","optionCodes":["MT-薄垫型","MT-标准厚度","MT-厚垫型","MT-双层/加厚舒适层","MT-枕顶型","MT-折叠型","MT-分体组合型","MT-异形/其他","MT-圆形","MT-圆角矩形","MT-切角异形","MT-双拼","MT-三折","MT-上下复合垫","MT-矩形"]},"B":{"description":"观察针织、绗缝、透气孔、加厚顶层和分块。表面的压线不等于内部承托分区。","optionCodes":["MT-光面","MT-菱形绗缝","MT-方格绗缝","MT-横条绗缝","MT-波浪绗缝","MT-深拉点/拉扣","MT-立体花纹针织","MT-分区纹理","MT-异形/其他","MT-针织光面","MT-立体分区面","MT-可拆上层罩","MT-绗缝分片","MT-抓绒冬面","MT-网眼夏面"]},"C":{"description":"沿边缘找包边、折点与分缝。分缝止于垫身中途还是贯穿到脚端，决定能否分成两片。","optionCodes":["MT-直边","MT-滚边/包边","MT-双色撞色包边","MT-加厚围边","MT-圆角包边","MT-双层围边","MT-异形/其他","MT-双拼接缝","MT-硬边支撑","MT-外层独立包边","MT-折点铰拼","MT-全长两片分缝","MT-局部上半分缝，按订购规格取实际分缝尺寸"]},"D":{"description":"查看侧围网、拉链、提手和可确认的边缘支撑。内部弹簧与垫芯结构以剖面资料为准。","optionCodes":["MT-素面侧围","MT-绗缝侧围","MT-透气网侧围","MT-分段拼接侧围","MT-带提手","MT-带拉链外套","MT-加固护边","MT-异形/其他","MT-一体围边","MT-双层侧围","MT-分区侧围","MT-网眼透气带","MT-围边独立拉链"]},"E":{"description":"外罩和可见承托面按成分标识确认。外层面料无法说明芯材是泡棉、棕还是弹簧。","optionCodes":[]},"F":{"description":"核对双面使用、拆洗、充气、折叠和独立调节。能拉开局部拉链不代表整套可洗。","optionCodes":["MT-分区标识","MT-分区独立","MT-半幅床基适配","MT-卷包/压缩包装","MT-双面可用","MT-可折叠","MT-可拆洗外套","MT-可替换舒适层","MT-同步床基适配","MT-左右独立支撑区域","MT-床基定位","MT-异形/其他","MT-无明显功能","MT-独立舒适层/薄垫组合","MT-防滑底面"]}}'::jsonb, '按铺平外沿量长宽，芯材依据规格，厚度单独核对。', 'd418f651932271e24b90deaaee263872'),
('FOAM_MATTRESS', '海绵床垫', '{"A":{"description":"床垫铺平后看外缘和整体分片。可折叠与已分成独立两片分别判断，厚度另按规格。","optionCodes":["MT-薄垫型","MT-标准厚度","MT-厚垫型","MT-双层/加厚舒适层","MT-枕顶型","MT-折叠型","MT-分体组合型","MT-异形/其他","MT-圆形","MT-圆角矩形","MT-切角异形","MT-双拼","MT-三折","MT-上下复合垫","MT-矩形"]},"B":{"description":"观察针织、绗缝、透气孔、加厚顶层和分块。表面的压线不等于内部承托分区。","optionCodes":["MT-光面","MT-菱形绗缝","MT-方格绗缝","MT-横条绗缝","MT-波浪绗缝","MT-深拉点/拉扣","MT-立体花纹针织","MT-分区纹理","MT-异形/其他","MT-针织光面","MT-立体分区面","MT-可拆上层罩","MT-绗缝分片","MT-抓绒冬面","MT-网眼夏面"]},"C":{"description":"沿边缘找包边、折点与分缝。分缝止于垫身中途还是贯穿到脚端，决定能否分成两片。","optionCodes":["MT-直边","MT-滚边/包边","MT-双色撞色包边","MT-加厚围边","MT-圆角包边","MT-双层围边","MT-异形/其他","MT-双拼接缝","MT-硬边支撑","MT-外层独立包边","MT-折点铰拼","MT-全长两片分缝","MT-局部上半分缝，按订购规格取实际分缝尺寸"]},"D":{"description":"查看侧围网、拉链、提手和可确认的边缘支撑。内部弹簧与垫芯结构以剖面资料为准。","optionCodes":["MT-素面侧围","MT-绗缝侧围","MT-透气网侧围","MT-分段拼接侧围","MT-带提手","MT-带拉链外套","MT-加固护边","MT-异形/其他","MT-一体围边","MT-双层侧围","MT-分区侧围","MT-网眼透气带","MT-围边独立拉链"]},"E":{"description":"外罩和可见承托面按成分标识确认。外层面料无法说明芯材是泡棉、棕还是弹簧。","optionCodes":[]},"F":{"description":"核对双面使用、拆洗、充气、折叠和独立调节。能拉开局部拉链不代表整套可洗。","optionCodes":["MT-分区标识","MT-分区独立","MT-半幅床基适配","MT-卷包/压缩包装","MT-双面可用","MT-可折叠","MT-可拆洗外套","MT-可替换舒适层","MT-同步床基适配","MT-左右独立支撑区域","MT-床基定位","MT-异形/其他","MT-无明显功能","MT-独立舒适层/薄垫组合","MT-防滑底面"]}}'::jsonb, '按铺平外沿量长宽，芯材依据规格，厚度单独核对。', '0268d6274d30f550563c2455aed4ab1c'),
('FOLDING_MATTRESS', '折叠床垫', '{"A":{"description":"床垫铺平后看外缘和整体分片。可折叠与已分成独立两片分别判断，厚度另按规格。","optionCodes":["MT-三折","MT-上下复合垫","MT-分体组合型","MT-切角异形","MT-厚垫型","MT-圆角矩形","MT-异形/其他","MT-折叠型","MT-标准厚度","MT-薄垫型","MT-矩形"]},"B":{"description":"观察针织、绗缝、透气孔、加厚顶层和分块。表面的压线不等于内部承托分区。","optionCodes":["MT-光面","MT-菱形绗缝","MT-方格绗缝","MT-横条绗缝","MT-波浪绗缝","MT-深拉点/拉扣","MT-立体花纹针织","MT-分区纹理","MT-异形/其他","MT-针织光面","MT-立体分区面","MT-可拆上层罩","MT-绗缝分片","MT-抓绒冬面","MT-网眼夏面"]},"C":{"description":"沿边缘找包边、折点与分缝。分缝止于垫身中途还是贯穿到脚端，决定能否分成两片。","optionCodes":["MT-直边","MT-滚边/包边","MT-双色撞色包边","MT-加厚围边","MT-圆角包边","MT-双层围边","MT-异形/其他","MT-双拼接缝","MT-硬边支撑","MT-外层独立包边","MT-折点铰拼","MT-全长两片分缝","MT-局部上半分缝，按订购规格取实际分缝尺寸"]},"D":{"description":"查看侧围网、拉链、提手和可确认的边缘支撑。内部弹簧与垫芯结构以剖面资料为准。","optionCodes":["MT-素面侧围","MT-绗缝侧围","MT-透气网侧围","MT-分段拼接侧围","MT-带提手","MT-带拉链外套","MT-加固护边","MT-异形/其他","MT-一体围边","MT-双层侧围","MT-分区侧围","MT-网眼透气带","MT-围边独立拉链"]},"E":{"description":"外罩和可见承托面按成分标识确认。外层面料无法说明芯材是泡棉、棕还是弹簧。","optionCodes":[]},"F":{"description":"核对双面使用、拆洗、充气、折叠和独立调节。能拉开局部拉链不代表整套可洗。","optionCodes":["MT-分区标识","MT-分区独立","MT-半幅床基适配","MT-卷包/压缩包装","MT-双面可用","MT-可折叠","MT-可拆洗外套","MT-可替换舒适层","MT-同步床基适配","MT-左右独立支撑区域","MT-床基定位","MT-异形/其他","MT-独立舒适层/薄垫组合","MT-防滑底面"]}}'::jsonb, '记录展开尺寸、折线和收起厚度。', 'c621d7cb243100c1b16015aa6acae178'),
('HYBRID_MATTRESS', '混合床垫', '{"A":{"description":"床垫铺平后看外缘和整体分片。可折叠与已分成独立两片分别判断，厚度另按规格。","optionCodes":["MT-薄垫型","MT-标准厚度","MT-厚垫型","MT-双层/加厚舒适层","MT-枕顶型","MT-折叠型","MT-分体组合型","MT-异形/其他","MT-圆形","MT-圆角矩形","MT-切角异形","MT-双拼","MT-三折","MT-上下复合垫","MT-矩形"]},"B":{"description":"观察针织、绗缝、透气孔、加厚顶层和分块。表面的压线不等于内部承托分区。","optionCodes":["MT-光面","MT-菱形绗缝","MT-方格绗缝","MT-横条绗缝","MT-波浪绗缝","MT-深拉点/拉扣","MT-立体花纹针织","MT-分区纹理","MT-异形/其他","MT-针织光面","MT-立体分区面","MT-可拆上层罩","MT-绗缝分片","MT-抓绒冬面","MT-网眼夏面"]},"C":{"description":"沿边缘找包边、折点与分缝。分缝止于垫身中途还是贯穿到脚端，决定能否分成两片。","optionCodes":["MT-直边","MT-滚边/包边","MT-双色撞色包边","MT-加厚围边","MT-圆角包边","MT-双层围边","MT-异形/其他","MT-双拼接缝","MT-硬边支撑","MT-外层独立包边","MT-折点铰拼","MT-全长两片分缝","MT-局部上半分缝，按订购规格取实际分缝尺寸"]},"D":{"description":"查看侧围网、拉链、提手和可确认的边缘支撑。内部弹簧与垫芯结构以剖面资料为准。","optionCodes":["MT-素面侧围","MT-绗缝侧围","MT-透气网侧围","MT-分段拼接侧围","MT-带提手","MT-带拉链外套","MT-加固护边","MT-异形/其他","MT-一体围边","MT-双层侧围","MT-分区侧围","MT-网眼透气带","MT-围边独立拉链"]},"E":{"description":"外罩和可见承托面按成分标识确认。外层面料无法说明芯材是泡棉、棕还是弹簧。","optionCodes":[]},"F":{"description":"核对双面使用、拆洗、充气、折叠和独立调节。能拉开局部拉链不代表整套可洗。","optionCodes":["MT-分区标识","MT-分区独立","MT-半幅床基适配","MT-卷包/压缩包装","MT-双面可用","MT-可折叠","MT-可拆洗外套","MT-可替换舒适层","MT-同步床基适配","MT-左右独立支撑区域","MT-床基定位","MT-异形/其他","MT-无明显功能","MT-独立舒适层/薄垫组合","MT-防滑底面"]}}'::jsonb, '按铺平外沿量长宽，芯材依据规格，厚度单独核对。', '1cdb040e8e546116269312ce4a99d1a6'),
('KIDS_MATTRESS', '儿童床垫', '{"A":{"description":"床垫铺平后看外缘和整体分片。可折叠与已分成独立两片分别判断，厚度另按规格。","optionCodes":["MT-薄垫型","MT-标准厚度","MT-厚垫型","MT-双层/加厚舒适层","MT-枕顶型","MT-折叠型","MT-分体组合型","MT-异形/其他","MT-圆形","MT-圆角矩形","MT-切角异形","MT-双拼","MT-三折","MT-上下复合垫","MT-矩形"]},"B":{"description":"观察针织、绗缝、透气孔、加厚顶层和分块。表面的压线不等于内部承托分区。","optionCodes":["MT-光面","MT-菱形绗缝","MT-方格绗缝","MT-横条绗缝","MT-波浪绗缝","MT-深拉点/拉扣","MT-立体花纹针织","MT-分区纹理","MT-异形/其他","MT-针织光面","MT-立体分区面","MT-可拆上层罩","MT-绗缝分片","MT-抓绒冬面","MT-网眼夏面"]},"C":{"description":"沿边缘找包边、折点与分缝。分缝止于垫身中途还是贯穿到脚端，决定能否分成两片。","optionCodes":["MT-直边","MT-滚边/包边","MT-双色撞色包边","MT-加厚围边","MT-圆角包边","MT-双层围边","MT-异形/其他","MT-双拼接缝","MT-硬边支撑","MT-外层独立包边","MT-折点铰拼","MT-全长两片分缝","MT-局部上半分缝，按订购规格取实际分缝尺寸"]},"D":{"description":"查看侧围网、拉链、提手和可确认的边缘支撑。内部弹簧与垫芯结构以剖面资料为准。","optionCodes":["MT-素面侧围","MT-绗缝侧围","MT-透气网侧围","MT-分段拼接侧围","MT-带提手","MT-带拉链外套","MT-加固护边","MT-异形/其他","MT-一体围边","MT-双层侧围","MT-分区侧围","MT-网眼透气带","MT-围边独立拉链"]},"E":{"description":"外罩和可见承托面按成分标识确认。外层面料无法说明芯材是泡棉、棕还是弹簧。","optionCodes":[]},"F":{"description":"核对双面使用、拆洗、充气、折叠和独立调节。能拉开局部拉链不代表整套可洗。","optionCodes":["MT-分区标识","MT-分区独立","MT-半幅床基适配","MT-卷包/压缩包装","MT-双面可用","MT-可折叠","MT-可拆洗外套","MT-可替换舒适层","MT-同步床基适配","MT-左右独立支撑区域","MT-床基定位","MT-异形/其他","MT-无明显功能","MT-独立舒适层/薄垫组合","MT-防滑底面"]}}'::jsonb, '按铺平外沿量长宽，芯材依据规格，厚度单独核对。', 'f19f4a3ded2e24fb2dc05af63e9315b7'),
('LATEX_MATTRESS', '乳胶床垫', '{"A":{"description":"床垫铺平后看外缘和整体分片。可折叠与已分成独立两片分别判断，厚度另按规格。","optionCodes":["MT-薄垫型","MT-标准厚度","MT-厚垫型","MT-双层/加厚舒适层","MT-枕顶型","MT-折叠型","MT-分体组合型","MT-异形/其他","MT-圆形","MT-圆角矩形","MT-切角异形","MT-双拼","MT-三折","MT-上下复合垫","MT-矩形"]},"B":{"description":"观察针织、绗缝、透气孔、加厚顶层和分块。表面的压线不等于内部承托分区。","optionCodes":["MT-光面","MT-菱形绗缝","MT-方格绗缝","MT-横条绗缝","MT-波浪绗缝","MT-深拉点/拉扣","MT-立体花纹针织","MT-分区纹理","MT-异形/其他","MT-针织光面","MT-立体分区面","MT-可拆上层罩","MT-绗缝分片","MT-抓绒冬面","MT-网眼夏面"]},"C":{"description":"沿边缘找包边、折点与分缝。分缝止于垫身中途还是贯穿到脚端，决定能否分成两片。","optionCodes":["MT-直边","MT-滚边/包边","MT-双色撞色包边","MT-加厚围边","MT-圆角包边","MT-双层围边","MT-异形/其他","MT-双拼接缝","MT-硬边支撑","MT-外层独立包边","MT-折点铰拼","MT-全长两片分缝","MT-局部上半分缝，按订购规格取实际分缝尺寸"]},"D":{"description":"查看侧围网、拉链、提手和可确认的边缘支撑。内部弹簧与垫芯结构以剖面资料为准。","optionCodes":["MT-素面侧围","MT-绗缝侧围","MT-透气网侧围","MT-分段拼接侧围","MT-带提手","MT-带拉链外套","MT-加固护边","MT-异形/其他","MT-一体围边","MT-双层侧围","MT-分区侧围","MT-网眼透气带","MT-围边独立拉链"]},"E":{"description":"外罩和可见承托面按成分标识确认。外层面料无法说明芯材是泡棉、棕还是弹簧。","optionCodes":[]},"F":{"description":"核对双面使用、拆洗、充气、折叠和独立调节。能拉开局部拉链不代表整套可洗。","optionCodes":["MT-分区标识","MT-分区独立","MT-半幅床基适配","MT-卷包/压缩包装","MT-双面可用","MT-可折叠","MT-可拆洗外套","MT-可替换舒适层","MT-同步床基适配","MT-左右独立支撑区域","MT-床基定位","MT-异形/其他","MT-无明显功能","MT-独立舒适层/薄垫组合","MT-防滑底面"]}}'::jsonb, '按铺平外沿量长宽，芯材依据规格，厚度单独核对。', '489964a760b7e14fcc02e17d0250b828'),
('MATTRESS_TOPPER', '床垫薄垫/保护层', '{"A":{"description":"床垫铺平后看外缘和整体分片。可折叠与已分成独立两片分别判断，厚度另按规格。","optionCodes":["MT-三折","MT-上下复合垫","MT-分体组合型","MT-切角异形","MT-双层/加厚舒适层","MT-双拼","MT-圆形","MT-圆角矩形","MT-异形/其他","MT-折叠型","MT-标准厚度","MT-薄垫型","MT-矩形"]},"B":{"description":"观察针织、绗缝、透气孔、加厚顶层和分块。表面的压线不等于内部承托分区。","optionCodes":["MT-光面","MT-菱形绗缝","MT-方格绗缝","MT-横条绗缝","MT-波浪绗缝","MT-深拉点/拉扣","MT-立体花纹针织","MT-分区纹理","MT-异形/其他","MT-针织光面","MT-立体分区面","MT-可拆上层罩","MT-绗缝分片","MT-抓绒冬面","MT-网眼夏面"]},"C":{"description":"沿边缘找包边、折点与分缝。分缝止于垫身中途还是贯穿到脚端，决定能否分成两片。","optionCodes":["MT-全长两片分缝","MT-加厚围边","MT-双层围边","MT-双拼接缝","MT-双色撞色包边","MT-圆角包边","MT-外层独立包边","MT-局部上半分缝，按订购规格取实际分缝尺寸","MT-异形/其他","MT-折点铰拼","MT-滚边/包边","MT-直边"]},"D":{"description":"查看侧围网、拉链、提手和可确认的边缘支撑。内部弹簧与垫芯结构以剖面资料为准。","optionCodes":["MT-一体围边","MT-分区侧围","MT-分段拼接侧围","MT-双层侧围","MT-围边独立拉链","MT-带拉链外套","MT-带提手","MT-异形/其他","MT-素面侧围","MT-绗缝侧围","MT-网眼透气带","MT-透气网侧围"]},"E":{"description":"外罩和可见承托面按成分标识确认。外层面料无法说明芯材是泡棉、棕还是弹簧。","optionCodes":[]},"F":{"description":"核对双面使用、拆洗、充气、折叠和独立调节。能拉开局部拉链不代表整套可洗。","optionCodes":["MT-分区标识","MT-分区独立","MT-半幅床基适配","MT-卷包/压缩包装","MT-双面可用","MT-可折叠","MT-可拆洗外套","MT-可替换舒适层","MT-同步床基适配","MT-左右独立支撑区域","MT-床基定位","MT-异形/其他","MT-无明显功能","MT-独立舒适层/薄垫组合","MT-防滑底面"]}}'::jsonb, '按覆盖范围量取，区分独立薄垫与床垫缝合层。', '719d9d2dd10d92d9d5a1237ea37e6b8f'),
('SPLIT_MATTRESS', '分体床垫', '{"A":{"description":"床垫铺平后看外缘和整体分片。可折叠与已分成独立两片分别判断，厚度另按规格。","optionCodes":["MT-上下复合垫","MT-分体组合型","MT-切角异形","MT-厚垫型","MT-双层/加厚舒适层","MT-双拼","MT-圆角矩形","MT-异形/其他","MT-枕顶型","MT-标准厚度","MT-薄垫型","MT-矩形"]},"B":{"description":"观察针织、绗缝、透气孔、加厚顶层和分块。表面的压线不等于内部承托分区。","optionCodes":["MT-光面","MT-菱形绗缝","MT-方格绗缝","MT-横条绗缝","MT-波浪绗缝","MT-深拉点/拉扣","MT-立体花纹针织","MT-分区纹理","MT-异形/其他","MT-针织光面","MT-立体分区面","MT-可拆上层罩","MT-绗缝分片","MT-抓绒冬面","MT-网眼夏面"]},"C":{"description":"沿边缘找包边、折点与分缝。分缝止于垫身中途还是贯穿到脚端，决定能否分成两片。","optionCodes":["MT-直边","MT-滚边/包边","MT-双色撞色包边","MT-加厚围边","MT-圆角包边","MT-双层围边","MT-异形/其他","MT-双拼接缝","MT-硬边支撑","MT-外层独立包边","MT-折点铰拼","MT-全长两片分缝","MT-局部上半分缝，按订购规格取实际分缝尺寸"]},"D":{"description":"查看侧围网、拉链、提手和可确认的边缘支撑。内部弹簧与垫芯结构以剖面资料为准。","optionCodes":["MT-素面侧围","MT-绗缝侧围","MT-透气网侧围","MT-分段拼接侧围","MT-带提手","MT-带拉链外套","MT-加固护边","MT-异形/其他","MT-一体围边","MT-双层侧围","MT-分区侧围","MT-网眼透气带","MT-围边独立拉链"]},"E":{"description":"外罩和可见承托面按成分标识确认。外层面料无法说明芯材是泡棉、棕还是弹簧。","optionCodes":[]},"F":{"description":"核对双面使用、拆洗、充气、折叠和独立调节。能拉开局部拉链不代表整套可洗。","optionCodes":["MT-充气","MT-分区标识","MT-分区独立","MT-半幅床基适配","MT-卷包/压缩包装","MT-双面可用","MT-可折叠","MT-可拆洗外套","MT-可替换舒适层","MT-同步床基适配","MT-左右独立支撑区域","MT-床基定位","MT-异形/其他","MT-独立舒适层/薄垫组合","MT-防滑底面"]}}'::jsonb, '核对分体缝方向及每片宽深，区别局部分缝和完全分体。', '2c3a4104b66e453cb46e1d6aca2e7694'),
('SPRING_MATTRESS', '弹簧床垫', '{"A":{"description":"床垫铺平后看外缘和整体分片。可折叠与已分成独立两片分别判断，厚度另按规格。","optionCodes":["MT-薄垫型","MT-标准厚度","MT-厚垫型","MT-双层/加厚舒适层","MT-枕顶型","MT-折叠型","MT-分体组合型","MT-异形/其他","MT-圆形","MT-圆角矩形","MT-切角异形","MT-双拼","MT-三折","MT-上下复合垫","MT-矩形"]},"B":{"description":"观察针织、绗缝、透气孔、加厚顶层和分块。表面的压线不等于内部承托分区。","optionCodes":["MT-光面","MT-菱形绗缝","MT-方格绗缝","MT-横条绗缝","MT-波浪绗缝","MT-深拉点/拉扣","MT-立体花纹针织","MT-分区纹理","MT-异形/其他","MT-针织光面","MT-立体分区面","MT-可拆上层罩","MT-绗缝分片","MT-抓绒冬面","MT-网眼夏面"]},"C":{"description":"沿边缘找包边、折点与分缝。分缝止于垫身中途还是贯穿到脚端，决定能否分成两片。","optionCodes":["MT-直边","MT-滚边/包边","MT-双色撞色包边","MT-加厚围边","MT-圆角包边","MT-双层围边","MT-异形/其他","MT-双拼接缝","MT-硬边支撑","MT-外层独立包边","MT-折点铰拼","MT-全长两片分缝","MT-局部上半分缝，按订购规格取实际分缝尺寸"]},"D":{"description":"查看侧围网、拉链、提手和可确认的边缘支撑。内部弹簧与垫芯结构以剖面资料为准。","optionCodes":["MT-素面侧围","MT-绗缝侧围","MT-透气网侧围","MT-分段拼接侧围","MT-带提手","MT-带拉链外套","MT-加固护边","MT-异形/其他","MT-一体围边","MT-双层侧围","MT-分区侧围","MT-网眼透气带","MT-围边独立拉链"]},"E":{"description":"外罩和可见承托面按成分标识确认。外层面料无法说明芯材是泡棉、棕还是弹簧。","optionCodes":[]},"F":{"description":"核对双面使用、拆洗、充气、折叠和独立调节。能拉开局部拉链不代表整套可洗。","optionCodes":["MT-分区标识","MT-分区独立","MT-半幅床基适配","MT-卷包/压缩包装","MT-双面可用","MT-可折叠","MT-可拆洗外套","MT-可替换舒适层","MT-同步床基适配","MT-左右独立支撑区域","MT-床基定位","MT-异形/其他","MT-无明显功能","MT-独立舒适层/薄垫组合","MT-防滑底面"]}}'::jsonb, '按铺平外沿量长宽，芯材依据规格，厚度单独核对。', 'dc4b909604725f6f96c45ed711c25880'),
('DESK_SCREEN', '桌装挡屏', '{"A":{"description":"按展开时的分隔线或轨道路径判断直线、折角和弧线。收起停在哪一侧另记。","optionCodes":["PD-L形","PD-U形","PD-单片直立","PD-圆弧围合","PD-异形/其他","PD-弧形围合","PD-模块拼接","PD-直线","PD-起伏形"]},"B":{"description":"看面板是否透光、镂空、包覆或由多层构成，区分格栅空隙与透明实板。","optionCodes":["PD-PET吸声毡","PD-单片屏面","PD-单玻","PD-双面饰板","PD-可写面","PD-吸声包面","PD-声学吸音面","PD-复合屏面","PD-实体板","PD-封闭板面","PD-布艺软包","PD-异形/其他","PD-格栅","PD-格栅和镂空复合","PD-混合拼接","PD-玻璃","PD-玻璃板片","PD-织物包面","PD-藤编/绳编","PD-透明屏面","PD-镂空花格"]},"C":{"description":"核对屏片铰链、磁吸、插接和转角节点，找清连接的是相邻屏片、端墙还是收纳仓。","optionCodes":["PD-L接","PD-T接","PD-异形/其他","PD-插接模块","PD-无连接单片","PD-磁吸","PD-金属连接杆","PD-隐藏连接"]},"D":{"description":"核对桌夹、落地脚、脚轮及上下轨道。分清承担重量的吊轨和只限方向的导轨。","optionCodes":["PD-异形/其他","PD-无明显底座","PD-桌边夹","PD-金属框架脚"]},"E":{"description":"查看屏面、边框及支脚。软包外观不能替代吸声或隔声性能资料。","optionCodes":[]},"F":{"description":"按屏片移动过程区分滚动、滑移和折叠，再看收拢位置和锁止方式。","optionCodes":["PD-书写","PD-吸声","PD-异形/其他","PD-无功能","PD-白板/展示","PD-重组"]}}'::jsonb, '以宿主桌边或横梁为基准标安装点和遮挡高度。', '8b2a70f727a38c043b53a894ee80fd09'),
('GRILLE_PARTITION', '格栅隔断', '{"A":{"description":"按展开时的分隔线或轨道路径判断直线、折角和弧线。收起停在哪一侧另记。","optionCodes":["PD-单片直立","PD-双片折屏","PD-三片折屏","PD-多片折屏","PD-弧形围合","PD-模块拼接","PD-滑动隔断","PD-悬挂隔断","PD-架体隔断","PD-异形/其他","PD-起伏形","PD-直线","PD-L形","PD-U形","PD-折叠串片","PD-圆弧围合","PD-直轨组","PD-折线轨组","PD-曲线轨组"]},"B":{"description":"看面板是否透光、镂空、包覆或由多层构成，区分格栅空隙与透明实板。","optionCodes":["PD-双面饰板","PD-复合屏面","PD-实体板","PD-开放置物架","PD-格栅","PD-格栅和镂空复合","PD-混合拼接","PD-藤编/绳编","PD-镂空花格"]},"C":{"description":"核对屏片铰链、磁吸、插接和转角节点，找清连接的是相邻屏片、端墙还是收纳仓。","optionCodes":["PD-无连接单片","PD-转轴连接","PD-插接模块","PD-金属连接杆","PD-轨道连接","PD-绳索/吊线连接","PD-隐藏连接","PD-异形/其他","PD-磁吸","PD-T接","PD-套轨","PD-墙端锁扣","PD-片间铰链","PD-顶地双导向","PD-转弯接头","PD-轨道侧仓","PD-端片回转","PD-L接","PD-壁侧接头","PD-中线铰接","PD-偏心铰接"]},"D":{"description":"核对桌夹、落地脚、脚轮及上下轨道。分清承担重量的吊轨和只限方向的导轨。","optionCodes":["PD-T形脚","PD-侧仓内藏","PD-内嵌收纳区","PD-吊顶悬挂","PD-地轨滑动","PD-地面导轨","PD-墙面固定","PD-壁面轨道","PD-异形/其他","PD-无明显底座","PD-脚轮并排底脚","PD-脚轮移动","PD-落地宽脚","PD-配重盘","PD-金属框架脚","PD-顶地轨道","PD-顶天立地","PD-顶轨侧收","PD-顶轨吊挂"]},"E":{"description":"查看屏面、边框及支脚。软包外观不能替代吸声或隔声性能资料。","optionCodes":[]},"F":{"description":"按屏片移动过程区分滚动、滑移和折叠，再看收拢位置和锁止方式。","optionCodes":["PD-无功能","PD-可折叠","PD-可移动","PD-置物/书架","PD-挂衣","PD-白板/展示","PD-绿植组合","PD-灯光","PD-异形/其他","PD-滑移","PD-侧堆叠","PD-收纳","PD-居中收拢","PD-侧向收拢","PD-叠放点转换","PD-重组","PD-书写","PD-吸声","PD-密封锁紧","PD-单侧收拢","PD-双侧收拢","PD-成对滑动"]}}'::jsonb, '标格栅方向、立柱厚度和安装线。', '5648356a88de423a210cf874676e6b42'),
('HANGING_DIVIDER', '悬挂隔断', '{"A":{"description":"按展开时的分隔线或轨道路径判断直线、折角和弧线。收起停在哪一侧另记。","optionCodes":["PD-L形","PD-U形","PD-三片折屏","PD-双片折屏","PD-圆弧围合","PD-多片折屏","PD-异形/其他","PD-弧形围合","PD-悬挂隔断","PD-折叠串片","PD-折线轨组","PD-曲线轨组","PD-模块拼接","PD-滑动隔断","PD-直线","PD-直轨组","PD-起伏形"]},"B":{"description":"看面板是否透光、镂空、包覆或由多层构成，区分格栅空隙与透明实板。","optionCodes":["PD-PET吸声毡","PD-单片屏面","PD-单玻","PD-双面饰板","PD-可写面","PD-吸声包面","PD-声学吸音面","PD-复合屏面","PD-实体板","PD-封闭板面","PD-布艺软包","PD-带门板片","PD-异形/其他","PD-格栅","PD-格栅和镂空复合","PD-混合拼接","PD-玻璃","PD-玻璃板片","PD-织物包面","PD-藤编/绳编","PD-透明屏面","PD-镂空花格"]},"C":{"description":"核对屏片铰链、磁吸、插接和转角节点，找清连接的是相邻屏片、端墙还是收纳仓。","optionCodes":["PD-L接","PD-T接","PD-中线铰接","PD-偏心铰接","PD-墙端锁扣","PD-壁侧接头","PD-套轨","PD-异形/其他","PD-插接模块","PD-无连接单片","PD-片间铰链","PD-磁吸","PD-端片回转","PD-绳索/吊线连接","PD-轨道侧仓","PD-轨道连接","PD-转弯接头","PD-转轴连接","PD-金属连接杆","PD-隐藏连接"]},"D":{"description":"核对桌夹、落地脚、脚轮及上下轨道。分清承担重量的吊轨和只限方向的导轨。","optionCodes":["PD-吊顶悬挂","PD-异形/其他","PD-无明显底座","PD-顶轨侧收","PD-顶轨吊挂"]},"E":{"description":"查看屏面、边框及支脚。软包外观不能替代吸声或隔声性能资料。","optionCodes":[]},"F":{"description":"按屏片移动过程区分滚动、滑移和折叠，再看收拢位置和锁止方式。","optionCodes":["PD-书写","PD-侧向收拢","PD-侧堆叠","PD-单侧收拢","PD-双侧收拢","PD-叠放点转换","PD-可折叠","PD-可移动","PD-吸声","PD-密封锁紧","PD-居中收拢","PD-异形/其他","PD-成对滑动","PD-挂衣","PD-收纳","PD-无功能","PD-滑移","PD-灯光","PD-白板/展示","PD-重组"]}}'::jsonb, '以吊点或顶轨为基准，记录垂落净高和滑动范围。', '06b04cdf713d52e24246d936b7d23827'),
('ROOM_DIVIDER', '空间隔断', '{"A":{"description":"按展开时的分隔线或轨道路径判断直线、折角和弧线。收起停在哪一侧另记。","optionCodes":["PD-单片直立","PD-双片折屏","PD-三片折屏","PD-多片折屏","PD-弧形围合","PD-模块拼接","PD-滑动隔断","PD-悬挂隔断","PD-架体隔断","PD-异形/其他","PD-起伏形","PD-直线","PD-L形","PD-U形","PD-折叠串片","PD-圆弧围合","PD-直轨组","PD-折线轨组","PD-曲线轨组"]},"B":{"description":"看面板是否透光、镂空、包覆或由多层构成，区分格栅空隙与透明实板。","optionCodes":["PD-实体板","PD-格栅","PD-镂空花格","PD-藤编/绳编","PD-玻璃","PD-布艺软包","PD-声学吸音面","PD-开放置物架","PD-混合拼接","PD-异形/其他","PD-单玻","PD-双面饰板","PD-PET吸声毡","PD-织物包面","PD-可写面","PD-格栅和镂空复合","PD-单片屏面","PD-复合屏面","PD-透明屏面","PD-吸声包面","PD-封闭板面","PD-带门板片","PD-玻璃板片"]},"C":{"description":"核对屏片铰链、磁吸、插接和转角节点，找清连接的是相邻屏片、端墙还是收纳仓。","optionCodes":["PD-无连接单片","PD-转轴连接","PD-插接模块","PD-金属连接杆","PD-轨道连接","PD-绳索/吊线连接","PD-隐藏连接","PD-异形/其他","PD-磁吸","PD-T接","PD-套轨","PD-墙端锁扣","PD-片间铰链","PD-顶地双导向","PD-转弯接头","PD-轨道侧仓","PD-端片回转","PD-L接","PD-壁侧接头","PD-中线铰接","PD-偏心铰接"]},"D":{"description":"核对桌夹、落地脚、脚轮及上下轨道。分清承担重量的吊轨和只限方向的导轨。","optionCodes":["PD-T形脚","PD-侧仓内藏","PD-内嵌收纳区","PD-吊顶悬挂","PD-地轨滑动","PD-地面导轨","PD-墙面固定","PD-壁面轨道","PD-异形/其他","PD-无明显底座","PD-脚轮并排底脚","PD-脚轮移动","PD-落地宽脚","PD-配重盘","PD-金属框架脚","PD-顶地轨道","PD-顶天立地","PD-顶轨侧收","PD-顶轨吊挂"]},"E":{"description":"查看屏面、边框及支脚。软包外观不能替代吸声或隔声性能资料。","optionCodes":[]},"F":{"description":"按屏片移动过程区分滚动、滑移和折叠，再看收拢位置和锁止方式。","optionCodes":["PD-无功能","PD-可折叠","PD-可移动","PD-置物/书架","PD-挂衣","PD-白板/展示","PD-绿植组合","PD-灯光","PD-异形/其他","PD-滑移","PD-侧堆叠","PD-收纳","PD-居中收拢","PD-侧向收拢","PD-叠放点转换","PD-重组","PD-书写","PD-吸声","PD-密封锁紧","PD-单侧收拢","PD-双侧收拢","PD-成对滑动"]}}'::jsonb, '记录实际分隔走向和支脚外伸，活动屏另标收起位置。', 'b3386df58537d86da1dcfa7fd62c00a4'),
('AREA_RUG', '块毯', '{"A":{"description":"区分单张地毯外缘、单块拼片和铺完的总区域。图案边界不能代替地毯实际边界。","optionCodes":["RG-L型通道","RG-不规则有机形","RG-切角","RG-半圆门垫","RG-可沿轮廓裁切","RG-圆形","RG-异形/其他","RG-方形","RG-椭圆形","RG-矩形","RG-长条跑道/走廊毯"]},"B":{"description":"看毯面图案、方向和拼色。由铺设方向产生的棋盘效果与单片自带图案分开。","optionCodes":["RG-东方/古典纹样","RG-中心图案","RG-仿旧纹样","RG-几何","RG-异形/其他","RG-抽象","RG-方向条纹","RG-无规则艺术纹样","RG-条纹","RG-植物/花卉","RG-深浅交替","RG-混色块","RG-渐变","RG-纯色","RG-色块拼接","RG-边框带","RG-重复几何"]},"C":{"description":"沿外缘核对锁边、包边、流苏、压条和拼接边。流苏外伸另计入尺寸。","optionCodes":["RG-不规则随形边","RG-包边","RG-压条边","RG-可裁边","RG-异形/其他","RG-斜切收边","RG-波浪/花边","RG-流苏","RG-直切边","RG-穗边","RG-自然毛边","RG-锁边"]},"D":{"description":"看绒圈是否剪开、毯底如何衬托。背衬结构与防滑性能分开，绒高按实测记录。","optionCodes":["RG-中绒","RG-割绒","RG-圈割结合","RG-圈绒","RG-块毯胶背","RG-平织","RG-平织双面","RG-异形/其他","RG-短绒","RG-编织增厚背","RG-编织/辫织","RG-长毛/Shaggy","RG-高低立体纹理","RG-高绒"]},"E":{"description":"毯面纤维、底布和背胶分别查成分。仿皮纹或自然皮形不能证明是真皮。","optionCodes":[]},"F":{"description":"查水洗、双面使用、防滑或局部替换说明。拼铺方向按背面箭头和铺装图确认。","optionCodes":["RG-双面可用","RG-可机洗","RG-常规固定","RG-异形/其他","RG-户外耐候","RG-手工打结","RG-手工簇绒","RG-机织","RG-防滑底","RG-非定向"]}}'::jsonb, '按单张地毯外缘记录，标长边与图案朝向。', '5a39a6774c3caa6044244622f0f3b7ac'),
('CARPET_TILE', '拼块地毯', '{"A":{"description":"区分单张地毯外缘、单块拼片和铺完的总区域。图案边界不能代替地毯实际边界。","optionCodes":["RG-切角","RG-可沿轮廓裁切","RG-圆拼块","RG-异形/其他","RG-拼接模块","RG-方形","RG-矩形","RG-长条拼块"]},"B":{"description":"看毯面图案、方向和拼色。由铺设方向产生的棋盘效果与单片自带图案分开。","optionCodes":["RG-纯色","RG-几何","RG-条纹","RG-抽象","RG-色块拼接","RG-渐变","RG-植物/花卉","RG-东方/古典纹样","RG-仿旧纹样","RG-无规则艺术纹样","RG-异形/其他","RG-方向条纹","RG-重复几何","RG-中心图案","RG-边框带","RG-混色块","RG-接缝色带","RG-同向重复","RG-反向错铺","RG-深浅交替","RG-人字拼接的视觉成形"]},"C":{"description":"沿外缘核对锁边、包边、流苏、压条和拼接边。流苏外伸另计入尺寸。","optionCodes":["RG-不规则随形边","RG-包边","RG-压条边","RG-可裁边","RG-异形/其他","RG-斜切收边","RG-楼梯包边","RG-直切边","RG-锁边","RG-隐藏拼接边"]},"D":{"description":"看绒圈是否剪开、毯底如何衬托。背衬结构与防滑性能分开，绒高按实测记录。","optionCodes":["RG-中绒","RG-割绒","RG-圈割结合","RG-圈绒","RG-块毯胶背","RG-平织","RG-异形/其他","RG-拼块独立背衬","RG-短绒","RG-编织增厚背","RG-长毛/Shaggy","RG-高低立体纹理","RG-高绒"]},"E":{"description":"毯面纤维、底布和背胶分别查成分。仿皮纹或自然皮形不能证明是真皮。","optionCodes":[]},"F":{"description":"查水洗、双面使用、防滑或局部替换说明。拼铺方向按背面箭头和铺装图确认。","optionCodes":["RG-交错铺装","RG-人字铺装","RG-可局部换片","RG-可机洗","RG-同向拼铺","RG-常规固定","RG-异形/其他","RG-户外耐候","RG-手工簇绒","RG-拼块组合","RG-机织","RG-砖式交错","RG-防滑底","RG-非定向"]}}'::jsonb, '标单片尺寸、排版起点与铺装方向，铺设总面积另计。', '2ae4aaac3c27406462a9538e40be68a8'),
('DOORMAT', '门口地垫', '{"A":{"description":"区分单张地毯外缘、单块拼片和铺完的总区域。图案边界不能代替地毯实际边界。","optionCodes":["RG-不规则有机形","RG-切角","RG-半圆门垫","RG-圆形","RG-异形/其他","RG-方形","RG-椭圆形","RG-矩形"]},"B":{"description":"看毯面图案、方向和拼色。由铺设方向产生的棋盘效果与单片自带图案分开。","optionCodes":["RG-东方/古典纹样","RG-中心图案","RG-仿旧纹样","RG-几何","RG-异形/其他","RG-抽象","RG-方向条纹","RG-无规则艺术纹样","RG-条纹","RG-植物/花卉","RG-深浅交替","RG-混色块","RG-渐变","RG-纯色","RG-色块拼接","RG-边框带","RG-重复几何"]},"C":{"description":"沿外缘核对锁边、包边、流苏、压条和拼接边。流苏外伸另计入尺寸。","optionCodes":["RG-不规则随形边","RG-包边","RG-压条边","RG-可裁边","RG-异形/其他","RG-斜切收边","RG-波浪/花边","RG-流苏","RG-直切边","RG-穗边","RG-自然毛边","RG-锁边"]},"D":{"description":"看绒圈是否剪开、毯底如何衬托。背衬结构与防滑性能分开，绒高按实测记录。","optionCodes":["RG-中绒","RG-割绒","RG-圈割结合","RG-圈绒","RG-块毯胶背","RG-平织","RG-平织双面","RG-异形/其他","RG-短绒","RG-编织增厚背","RG-编织/辫织","RG-长毛/Shaggy","RG-高低立体纹理","RG-高绒"]},"E":{"description":"毯面纤维、底布和背胶分别查成分。仿皮纹或自然皮形不能证明是真皮。","optionCodes":[]},"F":{"description":"查水洗、双面使用、防滑或局部替换说明。拼铺方向按背面箭头和铺装图确认。","optionCodes":["RG-双面可用","RG-可机洗","RG-常规固定","RG-异形/其他","RG-户外耐候","RG-手工打结","RG-手工簇绒","RG-机织","RG-防滑底","RG-非定向"]}}'::jsonb, '按门洞及开启区定位，核对厚度与门下净空。', '41cf3d777d52a6b6f15f0b0d78a18424'),
('HIDE_RUG', '皮毛毯', '{"A":{"description":"区分单张地毯外缘、单块拼片和铺完的总区域。图案边界不能代替地毯实际边界。","optionCodes":["RG-不规则有机形","RG-切角","RG-可沿轮廓裁切","RG-异形/其他","RG-椭圆形"]},"B":{"description":"看毯面图案、方向和拼色。由铺设方向产生的棋盘效果与单片自带图案分开。","optionCodes":["RG-东方/古典纹样","RG-中心图案","RG-仿旧纹样","RG-几何","RG-异形/其他","RG-抽象","RG-方向条纹","RG-无规则艺术纹样","RG-条纹","RG-植物/花卉","RG-深浅交替","RG-混色块","RG-渐变","RG-纯色","RG-色块拼接","RG-边框带","RG-重复几何"]},"C":{"description":"沿外缘核对锁边、包边、流苏、压条和拼接边。流苏外伸另计入尺寸。","optionCodes":["RG-不规则随形边","RG-包边","RG-压条边","RG-可裁边","RG-异形/其他","RG-斜切收边","RG-波浪/花边","RG-流苏","RG-直切边","RG-穗边","RG-自然毛边","RG-锁边"]},"D":{"description":"看绒圈是否剪开、毯底如何衬托。背衬结构与防滑性能分开，绒高按实测记录。","optionCodes":["RG-中绒","RG-割绒","RG-圈割结合","RG-圈绒","RG-块毯胶背","RG-平织","RG-平织双面","RG-异形/其他","RG-短绒","RG-编织增厚背","RG-编织/辫织","RG-长毛/Shaggy","RG-高低立体纹理","RG-高绒"]},"E":{"description":"毯面纤维、底布和背胶分别查成分。仿皮纹或自然皮形不能证明是真皮。","optionCodes":[]},"F":{"description":"查水洗、双面使用、防滑或局部替换说明。拼铺方向按背面箭头和铺装图确认。","optionCodes":["RG-双面可用","RG-可机洗","RG-常规固定","RG-异形/其他","RG-户外耐候","RG-防滑底","RG-非定向"]}}'::jsonb, '沿实际不规则边界描形，记录最长和最宽跨度。', '1022a77f10b84769ac158fe72a7e68e3'),
('IRREGULAR_RUG', '异形地毯', '{"A":{"description":"区分单张地毯外缘、单块拼片和铺完的总区域。图案边界不能代替地毯实际边界。","optionCodes":["RG-L型通道","RG-不规则有机形","RG-切角","RG-可沿轮廓裁切","RG-异形/其他","RG-椭圆形","RG-长条跑道/走廊毯"]},"B":{"description":"看毯面图案、方向和拼色。由铺设方向产生的棋盘效果与单片自带图案分开。","optionCodes":["RG-东方/古典纹样","RG-中心图案","RG-仿旧纹样","RG-几何","RG-异形/其他","RG-抽象","RG-方向条纹","RG-无规则艺术纹样","RG-条纹","RG-植物/花卉","RG-深浅交替","RG-混色块","RG-渐变","RG-纯色","RG-色块拼接","RG-边框带","RG-重复几何"]},"C":{"description":"沿外缘核对锁边、包边、流苏、压条和拼接边。流苏外伸另计入尺寸。","optionCodes":["RG-不规则随形边","RG-包边","RG-压条边","RG-可裁边","RG-异形/其他","RG-斜切收边","RG-波浪/花边","RG-流苏","RG-直切边","RG-穗边","RG-自然毛边","RG-锁边"]},"D":{"description":"看绒圈是否剪开、毯底如何衬托。背衬结构与防滑性能分开，绒高按实测记录。","optionCodes":["RG-中绒","RG-割绒","RG-圈割结合","RG-圈绒","RG-块毯胶背","RG-平织","RG-平织双面","RG-异形/其他","RG-短绒","RG-编织增厚背","RG-编织/辫织","RG-长毛/Shaggy","RG-高低立体纹理","RG-高绒"]},"E":{"description":"毯面纤维、底布和背胶分别查成分。仿皮纹或自然皮形不能证明是真皮。","optionCodes":[]},"F":{"description":"查水洗、双面使用、防滑或局部替换说明。拼铺方向按背面箭头和铺装图确认。","optionCodes":["RG-双面可用","RG-可机洗","RG-常规固定","RG-异形/其他","RG-户外耐候","RG-手工打结","RG-手工簇绒","RG-机织","RG-防滑底","RG-非定向"]}}'::jsonb, '沿实际不规则边界描形，记录最长和最宽跨度。', 'de8622aaa64b8c3cf295754af956e4b9'),
('OUTDOOR_RUG', '户外地毯', '{"A":{"description":"区分单张地毯外缘、单块拼片和铺完的总区域。图案边界不能代替地毯实际边界。","optionCodes":["RG-L型通道","RG-不规则有机形","RG-切角","RG-半圆门垫","RG-可沿轮廓裁切","RG-圆形","RG-异形/其他","RG-方形","RG-椭圆形","RG-矩形","RG-长条跑道/走廊毯"]},"B":{"description":"看毯面图案、方向和拼色。由铺设方向产生的棋盘效果与单片自带图案分开。","optionCodes":["RG-东方/古典纹样","RG-中心图案","RG-仿旧纹样","RG-几何","RG-异形/其他","RG-抽象","RG-方向条纹","RG-无规则艺术纹样","RG-条纹","RG-植物/花卉","RG-深浅交替","RG-混色块","RG-渐变","RG-纯色","RG-色块拼接","RG-边框带","RG-重复几何"]},"C":{"description":"沿外缘核对锁边、包边、流苏、压条和拼接边。流苏外伸另计入尺寸。","optionCodes":["RG-不规则随形边","RG-包边","RG-压条边","RG-可裁边","RG-异形/其他","RG-斜切收边","RG-波浪/花边","RG-流苏","RG-直切边","RG-穗边","RG-自然毛边","RG-锁边"]},"D":{"description":"看绒圈是否剪开、毯底如何衬托。背衬结构与防滑性能分开，绒高按实测记录。","optionCodes":["RG-中绒","RG-割绒","RG-圈割结合","RG-圈绒","RG-块毯胶背","RG-平织","RG-平织双面","RG-异形/其他","RG-短绒","RG-编织增厚背","RG-编织/辫织","RG-长毛/Shaggy","RG-高低立体纹理","RG-高绒"]},"E":{"description":"毯面纤维、底布和背胶分别查成分。仿皮纹或自然皮形不能证明是真皮。","optionCodes":[]},"F":{"description":"查水洗、双面使用、防滑或局部替换说明。拼铺方向按背面箭头和铺装图确认。","optionCodes":["RG-双面可用","RG-可机洗","RG-常规固定","RG-异形/其他","RG-户外耐候","RG-手工打结","RG-手工簇绒","RG-机织","RG-防滑底","RG-非定向"]}}'::jsonb, '按单张地毯外缘记录，标长边与图案朝向。', '4a4817cafcc69087b9a48107836978cc'),
('ROUND_RUG', '圆形地毯', '{"A":{"description":"区分单张地毯外缘、单块拼片和铺完的总区域。图案边界不能代替地毯实际边界。","optionCodes":["RG-圆形"]},"B":{"description":"看毯面图案、方向和拼色。由铺设方向产生的棋盘效果与单片自带图案分开。","optionCodes":["RG-东方/古典纹样","RG-中心图案","RG-仿旧纹样","RG-几何","RG-异形/其他","RG-抽象","RG-方向条纹","RG-无规则艺术纹样","RG-条纹","RG-植物/花卉","RG-深浅交替","RG-混色块","RG-渐变","RG-纯色","RG-色块拼接","RG-边框带","RG-重复几何"]},"C":{"description":"沿外缘核对锁边、包边、流苏、压条和拼接边。流苏外伸另计入尺寸。","optionCodes":["RG-不规则随形边","RG-包边","RG-压条边","RG-可裁边","RG-异形/其他","RG-斜切收边","RG-波浪/花边","RG-流苏","RG-直切边","RG-穗边","RG-自然毛边","RG-锁边"]},"D":{"description":"看绒圈是否剪开、毯底如何衬托。背衬结构与防滑性能分开，绒高按实测记录。","optionCodes":["RG-中绒","RG-割绒","RG-圈割结合","RG-圈绒","RG-块毯胶背","RG-平织","RG-平织双面","RG-异形/其他","RG-短绒","RG-编织增厚背","RG-编织/辫织","RG-长毛/Shaggy","RG-高低立体纹理","RG-高绒"]},"E":{"description":"毯面纤维、底布和背胶分别查成分。仿皮纹或自然皮形不能证明是真皮。","optionCodes":[]},"F":{"description":"查水洗、双面使用、防滑或局部替换说明。拼铺方向按背面箭头和铺装图确认。","optionCodes":["RG-双面可用","RG-可机洗","RG-常规固定","RG-异形/其他","RG-户外耐候","RG-手工打结","RG-手工簇绒","RG-机织","RG-防滑底","RG-非定向"]}}'::jsonb, '按整毯直径记录，流苏外伸单独标明。', '0c1879c1a47cc52687132681f116448a'),
('RUG_UNDERLAY', '独立地毯垫层', '{"A":{"description":"区分单张地毯外缘、单块拼片和铺完的总区域。图案边界不能代替地毯实际边界。","optionCodes":["RG-矩形","RG-方形","RG-圆形","RG-椭圆形","RG-长条跑道/走廊毯","RG-不规则有机形","RG-拼接模块","RG-异形/其他","RG-半圆门垫","RG-切角","RG-L型通道","RG-长条拼块","RG-圆拼块","RG-可沿轮廓裁切"]},"B":{"description":"看毯面图案、方向和拼色。由铺设方向产生的棋盘效果与单片自带图案分开。","optionCodes":["RG-异形/其他","RG-方向条纹","RG-条纹","RG-混色块","RG-纯色"]},"C":{"description":"沿外缘核对锁边、包边、流苏、压条和拼接边。流苏外伸另计入尺寸。","optionCodes":["RG-不规则随形边","RG-包边","RG-压条边","RG-可裁边","RG-异形/其他","RG-斜切收边","RG-楼梯包边","RG-直切边","RG-锁边","RG-隐藏拼接边"]},"D":{"description":"看绒圈是否剪开、毯底如何衬托。背衬结构与防滑性能分开，绒高按实测记录。","optionCodes":["RG-块毯胶背","RG-平织","RG-异形/其他","RG-拼块独立背衬","RG-短绒","RG-编织增厚背"]},"E":{"description":"毯面纤维、底布和背胶分别查成分。仿皮纹或自然皮形不能证明是真皮。","optionCodes":[]},"F":{"description":"查水洗、双面使用、防滑或局部替换说明。拼铺方向按背面箭头和铺装图确认。","optionCodes":["RG-交错铺装","RG-人字铺装","RG-双面可用","RG-可局部换片","RG-可机洗","RG-同向拼铺","RG-常规固定","RG-异形/其他","RG-户外耐候","RG-拼块组合","RG-机织","RG-砖式交错","RG-防滑底","RG-非定向"]}}'::jsonb, '按覆盖边界及内缩量定位，垫层不重复计作面毯。', '7a5756e3292fc2f1b31b5855f8439fbb'),
('RUNNER_RUG', '长条毯', '{"A":{"description":"区分单张地毯外缘、单块拼片和铺完的总区域。图案边界不能代替地毯实际边界。","optionCodes":["RG-L型通道","RG-切角","RG-可沿轮廓裁切","RG-异形/其他","RG-矩形","RG-长条跑道/走廊毯"]},"B":{"description":"看毯面图案、方向和拼色。由铺设方向产生的棋盘效果与单片自带图案分开。","optionCodes":["RG-东方/古典纹样","RG-中心图案","RG-仿旧纹样","RG-几何","RG-异形/其他","RG-抽象","RG-方向条纹","RG-无规则艺术纹样","RG-条纹","RG-植物/花卉","RG-深浅交替","RG-混色块","RG-渐变","RG-纯色","RG-色块拼接","RG-边框带","RG-重复几何"]},"C":{"description":"沿外缘核对锁边、包边、流苏、压条和拼接边。流苏外伸另计入尺寸。","optionCodes":["RG-不规则随形边","RG-包边","RG-压条边","RG-可裁边","RG-异形/其他","RG-斜切收边","RG-楼梯包边","RG-波浪/花边","RG-流苏","RG-直切边","RG-穗边","RG-自然毛边","RG-锁边"]},"D":{"description":"看绒圈是否剪开、毯底如何衬托。背衬结构与防滑性能分开，绒高按实测记录。","optionCodes":["RG-中绒","RG-割绒","RG-圈割结合","RG-圈绒","RG-块毯胶背","RG-平织","RG-平织双面","RG-异形/其他","RG-短绒","RG-编织增厚背","RG-编织/辫织","RG-长毛/Shaggy","RG-高低立体纹理","RG-高绒"]},"E":{"description":"毯面纤维、底布和背胶分别查成分。仿皮纹或自然皮形不能证明是真皮。","optionCodes":[]},"F":{"description":"查水洗、双面使用、防滑或局部替换说明。拼铺方向按背面箭头和铺装图确认。","optionCodes":["RG-双面可用","RG-可机洗","RG-常规固定","RG-异形/其他","RG-户外耐候","RG-手工打结","RG-手工簇绒","RG-机织","RG-防滑底","RG-非定向"]}}'::jsonb, '沿走道量长度、净宽和转角。', '92d69f598fd7430a00c1f66776615859'),
('WALL_TO_WALL_CARPET', '满铺地毯', '{"A":{"description":"区分单张地毯外缘、单块拼片和铺完的总区域。图案边界不能代替地毯实际边界。","optionCodes":["RG-L型通道","RG-不规则有机形","RG-切角","RG-可沿轮廓裁切","RG-异形/其他","RG-拼接模块","RG-方形","RG-矩形","RG-长条拼块","RG-长条跑道/走廊毯"]},"B":{"description":"看毯面图案、方向和拼色。由铺设方向产生的棋盘效果与单片自带图案分开。","optionCodes":["RG-纯色","RG-几何","RG-条纹","RG-抽象","RG-色块拼接","RG-渐变","RG-植物/花卉","RG-东方/古典纹样","RG-仿旧纹样","RG-无规则艺术纹样","RG-异形/其他","RG-方向条纹","RG-重复几何","RG-中心图案","RG-边框带","RG-混色块","RG-接缝色带","RG-同向重复","RG-反向错铺","RG-深浅交替","RG-人字拼接的视觉成形"]},"C":{"description":"沿外缘核对锁边、包边、流苏、压条和拼接边。流苏外伸另计入尺寸。","optionCodes":["RG-不规则随形边","RG-包边","RG-压条边","RG-可裁边","RG-异形/其他","RG-斜切收边","RG-楼梯包边","RG-直切边","RG-锁边","RG-隐藏拼接边"]},"D":{"description":"看绒圈是否剪开、毯底如何衬托。背衬结构与防滑性能分开，绒高按实测记录。","optionCodes":["RG-中绒","RG-割绒","RG-圈割结合","RG-圈绒","RG-平织","RG-异形/其他","RG-拼块独立背衬","RG-短绒","RG-编织增厚背","RG-长毛/Shaggy","RG-高低立体纹理","RG-高绒"]},"E":{"description":"毯面纤维、底布和背胶分别查成分。仿皮纹或自然皮形不能证明是真皮。","optionCodes":[]},"F":{"description":"查水洗、双面使用、防滑或局部替换说明。拼铺方向按背面箭头和铺装图确认。","optionCodes":["RG-交错铺装","RG-人字铺装","RG-可局部换片","RG-同向拼铺","RG-常规固定","RG-异形/其他","RG-户外耐候","RG-手工打结","RG-手工簇绒","RG-拼块组合","RG-机织","RG-砖式交错","RG-防滑底","RG-非定向"]}}'::jsonb, '按房间铺装范围裁切，记录拼缝和收边位置。', 'ff718477a55f973d9ade527b987ce1c1'),
('BACK_TO_BACK_SOFA', '双向沙发', '{"A":{"description":"整组看坐席如何转向，单件看本身轮廓与拼接端。延伸躺位和独立脚凳分开判断。","optionCodes":["SF-S形","SF-一字型","SF-双向岛","SF-圆弧扇段","SF-弧形","SF-模块化组合"]},"B":{"description":"看靠背是否连续、分段、双向或形成高屏。靠包接缝与整块靠背上的装饰线分开判断。","optionCodes":["SF-Y形/叉骨靠背","SF-一体长靠","SF-中高靠背","SF-低靠背","SF-分段靠包","SF-双向靠背","SF-可调节/翻折靠背","SF-头靠翻起","SF-异形/其他","SF-条形/梳背靠背","SF-板面壳体靠背","SF-编织镂空靠背","SF-翼形包裹靠背","SF-连续靠背","SF-靠包可移动","SF-靠背两档高度","SF-高屏围背","SF-高靠背"]},"C":{"description":"看两端扶手和模块接边，核对角件、端几与扣件。左右方向按同一观察基准确认。","optionCodes":["SF-一体成型扶手","SF-中央连接件","SF-低扶手","SF-侧置小几","SF-侧边供电","SF-内弧接边","SF-卷边外翻扶手","SF-回转端件","SF-外弧接边","SF-宽厚扶手","SF-异形/其他","SF-斜接楔形角件","SF-斜面/梯形扶手","SF-无扶中间件","SF-无扶手","SF-无扶连接端","SF-木面扶手","SF-标准方扶手","SF-环形/圈形扶手","SF-端几","SF-端挡","SF-组合卡扣","SF-细杆金属扶手"]},"D":{"description":"查看各模块是否独立落地，或由共用框架、箱体或滑轨承重。软包遮挡时查看底部图。","optionCodes":["SF-共享框架底座","SF-内收底脚","SF-实木腿","SF-异形/其他","SF-悬浮底座","SF-抬升底盘","SF-敦实柱腿","SF-模块独立底脚","SF-滚轮脚","SF-细金属腿","SF-落地底座","SF-落地箱体","SF-金属框架底座","SF-隐藏滑轨","SF-雪橇底座"]},"E":{"description":"分清坐垫、靠背、外包和露脚的表层材料。皮纹不能代替真皮成分证明。","optionCodes":[]},"F":{"description":"核对脚托伸展、卧面展开、储物和外套拆洗。电机与手动机构按对应配置确认。","optionCodes":["SF-伸展脚托","SF-供电","SF-储物","SF-储物箱","SF-光面软包","SF-分块面包块","SF-可拆洗套","SF-头靠调节","SF-局部软包","SF-异形/其他","SF-手动调节","SF-拉扣","SF-无软包","SF-模块重组","SF-电动调节","SF-绗缝","SF-置物","SF-薄垫紧凑软包","SF-褶皱/抽褶","SF-饱满蓬松软包"]}}'::jsonb, '两侧坐向相反，分别核对两侧坐深与共背厚度。', '1ff1dd112c34a2810ff61616f3fc0fae'),
('CHAISE_SOFA', '贵妃/躺榻组合', '{"A":{"description":"整组看坐席如何转向，单件看本身轮廓与拼接端。延伸躺位和独立脚凳分开判断。","optionCodes":["SF-L形","SF-低矮阔坐形","SF-分节柱形","SF-外露骨架形","SF-异形/其他","SF-方盒形","SF-模块化组合","SF-端头长躺位","SF-弧形","SF-环抱形"]},"B":{"description":"看靠背是否连续、分段、双向或形成高屏。靠包接缝与整块靠背上的装饰线分开判断。","optionCodes":["SF-Y形/叉骨靠背","SF-一体长靠","SF-中高靠背","SF-低靠背","SF-分段靠包","SF-可调节/翻折靠背","SF-头靠翻起","SF-异形/其他","SF-无背模块","SF-无靠背","SF-条形/梳背靠背","SF-板面壳体靠背","SF-编织镂空靠背","SF-翼形包裹靠背","SF-连续靠背","SF-靠包可移动","SF-靠背两档高度","SF-高屏围背","SF-高靠背"]},"C":{"description":"看两端扶手和模块接边，核对角件、端几与扣件。左右方向按同一观察基准确认。","optionCodes":["SF-一体成型扶手","SF-中央连接件","SF-低扶手","SF-侧置小几","SF-侧边供电","SF-内弧接边","SF-卷边外翻扶手","SF-外弧接边","SF-宽厚扶手","SF-开放式贵妃端","SF-异形/其他","SF-斜面/梯形扶手","SF-无扶中间件","SF-无扶手","SF-无扶连接端","SF-木面扶手","SF-标准方扶手","SF-环形/圈形扶手","SF-端几","SF-端挡","SF-组合卡扣","SF-细杆金属扶手"]},"D":{"description":"查看各模块是否独立落地，或由共用框架、箱体或滑轨承重。软包遮挡时查看底部图。","optionCodes":["SF-共享框架底座","SF-内收底脚","SF-实木腿","SF-异形/其他","SF-悬浮底座","SF-抬升底盘","SF-敦实柱腿","SF-模块独立底脚","SF-滚轮脚","SF-细金属腿","SF-落地底座","SF-落地箱体","SF-金属框架底座","SF-隐藏滑轨","SF-雪橇底座"]},"E":{"description":"分清坐垫、靠背、外包和露脚的表层材料。皮纹不能代替真皮成分证明。","optionCodes":[]},"F":{"description":"核对脚托伸展、卧面展开、储物和外套拆洗。电机与手动机构按对应配置确认。","optionCodes":["SF-光面软包","SF-饱满蓬松软包","SF-薄垫紧凑软包","SF-绗缝","SF-拉扣","SF-褶皱/抽褶","SF-分块面包块","SF-局部软包","SF-无软包","SF-异形/其他","SF-储物箱","SF-抽拉卧面","SF-整座翻床","SF-伸展脚托","SF-头靠调节","SF-可拆洗套","SF-模块重组","SF-手动调节","SF-电动调节","SF-储物","SF-置物","SF-供电"]}}'::jsonb, '从坐姿朝前确认延伸端左右，另记能否换边。', '86f90168cb9bdf2109eac9b37ad871da'),
('CURVED_SOFA', '弧形沙发', '{"A":{"description":"整组看坐席如何转向，单件看本身轮廓与拼接端。延伸躺位和独立脚凳分开判断。","optionCodes":["SF-S形","SF-圆弧扇段","SF-弧形","SF-模块化组合","SF-环抱形"]},"B":{"description":"看靠背是否连续、分段、双向或形成高屏。靠包接缝与整块靠背上的装饰线分开判断。","optionCodes":["SF-中高靠背","SF-低靠背","SF-高靠背","SF-翼形包裹靠背","SF-分段靠包","SF-板面壳体靠背","SF-条形/梳背靠背","SF-Y形/叉骨靠背","SF-编织镂空靠背","SF-无靠背","SF-可调节/翻折靠背","SF-异形/其他","SF-一体长靠","SF-靠包可移动","SF-双向靠背","SF-高屏围背","SF-无背模块","SF-头靠翻起","SF-靠背两档高度","SF-连续靠背"]},"C":{"description":"看两端扶手和模块接边，核对角件、端几与扣件。左右方向按同一观察基准确认。","optionCodes":["SF-一体成型扶手","SF-中央连接件","SF-低扶手","SF-侧置小几","SF-侧边供电","SF-内弧接边","SF-卷边外翻扶手","SF-回转端件","SF-外弧接边","SF-宽厚扶手","SF-异形/其他","SF-斜接楔形角件","SF-斜面/梯形扶手","SF-无扶中间件","SF-无扶手","SF-无扶连接端","SF-木面扶手","SF-标准方扶手","SF-环形/圈形扶手","SF-端几","SF-端挡","SF-组合卡扣","SF-细杆金属扶手"]},"D":{"description":"查看各模块是否独立落地，或由共用框架、箱体或滑轨承重。软包遮挡时查看底部图。","optionCodes":["SF-共享框架底座","SF-内收底脚","SF-实木腿","SF-异形/其他","SF-悬浮底座","SF-抬升底盘","SF-敦实柱腿","SF-模块独立底脚","SF-滚轮脚","SF-细金属腿","SF-落地底座","SF-落地箱体","SF-金属框架底座","SF-隐藏滑轨","SF-雪橇底座"]},"E":{"description":"分清坐垫、靠背、外包和露脚的表层材料。皮纹不能代替真皮成分证明。","optionCodes":[]},"F":{"description":"核对脚托伸展、卧面展开、储物和外套拆洗。电机与手动机构按对应配置确认。","optionCodes":["SF-伸展脚托","SF-供电","SF-储物","SF-储物箱","SF-光面软包","SF-分块面包块","SF-可拆洗套","SF-头靠调节","SF-局部软包","SF-异形/其他","SF-手动调节","SF-拉扣","SF-无软包","SF-模块重组","SF-电动调节","SF-绗缝","SF-置物","SF-薄垫紧凑软包","SF-褶皱/抽褶","SF-饱满蓬松软包"]}}'::jsonb, '量弧线两端跨度及弧顶深度，核对内外弧方向。', '4e68a3a93813abb6341b5e512348f07c'),
('LOVESEAT', '双人沙发', '{"A":{"description":"整组看坐席如何转向，单件看本身轮廓与拼接端。延伸躺位和独立脚凳分开判断。","optionCodes":["SF-一字型","SF-低矮阔坐形","SF-分节柱形","SF-外露骨架形","SF-异形/其他","SF-方盒形","SF-模块化组合","SF-弧形","SF-端头长躺位","SF-环抱形"]},"B":{"description":"看靠背是否连续、分段、双向或形成高屏。靠包接缝与整块靠背上的装饰线分开判断。","optionCodes":["SF-Y形/叉骨靠背","SF-一体长靠","SF-中高靠背","SF-低靠背","SF-分段靠包","SF-可调节/翻折靠背","SF-头靠翻起","SF-异形/其他","SF-无靠背","SF-条形/梳背靠背","SF-板面壳体靠背","SF-编织镂空靠背","SF-翼形包裹靠背","SF-连续靠背","SF-靠包可移动","SF-靠背两档高度","SF-高屏围背","SF-高靠背"]},"C":{"description":"看两端扶手和模块接边，核对角件、端几与扣件。左右方向按同一观察基准确认。","optionCodes":["SF-一体成型扶手","SF-低扶手","SF-侧置小几","SF-侧边供电","SF-卷边外翻扶手","SF-宽厚扶手","SF-异形/其他","SF-斜面/梯形扶手","SF-无扶手","SF-木面扶手","SF-标准方扶手","SF-环形/圈形扶手","SF-端几","SF-端挡","SF-细杆金属扶手","SF-中央连接件","SF-无扶中间件","SF-无扶连接端","SF-组合卡扣","SF-开放式贵妃端"]},"D":{"description":"查看各模块是否独立落地，或由共用框架、箱体或滑轨承重。软包遮挡时查看底部图。","optionCodes":["SF-共享框架底座","SF-内收底脚","SF-实木腿","SF-异形/其他","SF-悬浮底座","SF-抬升底盘","SF-敦实柱腿","SF-模块独立底脚","SF-滚轮脚","SF-细金属腿","SF-落地底座","SF-落地箱体","SF-金属框架底座","SF-隐藏滑轨","SF-雪橇底座"]},"E":{"description":"分清坐垫、靠背、外包和露脚的表层材料。皮纹不能代替真皮成分证明。","optionCodes":[]},"F":{"description":"核对脚托伸展、卧面展开、储物和外套拆洗。电机与手动机构按对应配置确认。","optionCodes":["SF-伸展脚托","SF-供电","SF-储物","SF-储物箱","SF-光面软包","SF-分块面包块","SF-可拆洗套","SF-头靠调节","SF-局部软包","SF-异形/其他","SF-手动调节","SF-拉扣","SF-无软包","SF-模块重组","SF-电动调节","SF-绗缝","SF-置物","SF-薄垫紧凑软包","SF-褶皱/抽褶","SF-饱满蓬松软包"]}}'::jsonb, '按同向坐席总宽和靠背后缘量深，双人位以规格确认。', 'cddf348e7db778ed86fa7d42e3d83d9d'),
('RECLINER_SOFA', '功能沙发', '{"A":{"description":"整组看坐席如何转向，单件看本身轮廓与拼接端。延伸躺位和独立脚凳分开判断。","optionCodes":["SF-L形","SF-S形","SF-U形","SF-一字型","SF-低矮阔坐形","SF-分节柱形","SF-圆弧扇段","SF-外露骨架形","SF-开放转角","SF-异形/其他","SF-弧形","SF-方盒形","SF-模块化组合","SF-沙漏形/收腰","SF-独立单座","SF-端头长躺位","SF-蛋形/球形","SF-贝壳/花瓣形","SF-环抱形"]},"B":{"description":"看靠背是否连续、分段、双向或形成高屏。靠包接缝与整块靠背上的装饰线分开判断。","optionCodes":["SF-Y形/叉骨靠背","SF-一体长靠","SF-中高靠背","SF-低靠背","SF-分段靠包","SF-可调节/翻折靠背","SF-头靠翻起","SF-异形/其他","SF-条形/梳背靠背","SF-板面壳体靠背","SF-编织镂空靠背","SF-翼形包裹靠背","SF-连续靠背","SF-靠包可移动","SF-靠背两档高度","SF-高屏围背","SF-高靠背"]},"C":{"description":"看两端扶手和模块接边，核对角件、端几与扣件。左右方向按同一观察基准确认。","optionCodes":["SF-一体成型扶手","SF-中央连接件","SF-低扶手","SF-侧置小几","SF-侧边供电","SF-卷边外翻扶手","SF-回转端件","SF-宽厚扶手","SF-开放式贵妃端","SF-异形/其他","SF-斜接楔形角件","SF-斜面/梯形扶手","SF-无扶中间件","SF-无扶手","SF-无扶连接端","SF-木面扶手","SF-标准方扶手","SF-环形/圈形扶手","SF-端几","SF-端挡","SF-组合卡扣","SF-细杆金属扶手"]},"D":{"description":"查看各模块是否独立落地，或由共用框架、箱体或滑轨承重。软包遮挡时查看底部图。","optionCodes":["SF-落地底座","SF-实木腿","SF-细金属腿","SF-敦实柱腿","SF-金属框架底座","SF-雪橇底座","SF-悬臂底座","SF-中央柱底座","SF-摇椅底座","SF-悬浮底座","SF-滚轮脚","SF-异形/其他","SF-模块独立底脚","SF-共享框架底座","SF-抬升底盘","SF-隐藏滑轨","SF-转向底盘","SF-内收底脚","SF-落地箱体"]},"E":{"description":"分清坐垫、靠背、外包和露脚的表层材料。皮纹不能代替真皮成分证明。","optionCodes":[]},"F":{"description":"核对脚托伸展、卧面展开、储物和外套拆洗。电机与手动机构按对应配置确认。","optionCodes":["SF-伸展脚托","SF-供电","SF-储物","SF-储物箱","SF-光面软包","SF-分块面包块","SF-可拆洗套","SF-头靠调节","SF-局部软包","SF-异形/其他","SF-手动调节","SF-拉扣","SF-无软包","SF-模块重组","SF-电动调节","SF-绗缝","SF-置物","SF-薄垫紧凑软包","SF-褶皱/抽褶","SF-饱满蓬松软包"]}}'::jsonb, '核对展开脚托和躺背后的占地，区别固定坐深。', 'b90de183d6b0f80b50b32670196701ef'),
('SOFA_BED', '沙发床', '{"A":{"description":"整组看坐席如何转向，单件看本身轮廓与拼接端。延伸躺位和独立脚凳分开判断。","optionCodes":["SF-L形","SF-S形","SF-U形","SF-一字型","SF-低矮阔坐形","SF-分节柱形","SF-圆弧扇段","SF-外露骨架形","SF-开放转角","SF-异形/其他","SF-弧形","SF-方盒形","SF-模块化组合","SF-独立单座","SF-端头长躺位","SF-环抱形"]},"B":{"description":"看靠背是否连续、分段、双向或形成高屏。靠包接缝与整块靠背上的装饰线分开判断。","optionCodes":["SF-Y形/叉骨靠背","SF-一体长靠","SF-中高靠背","SF-低靠背","SF-分段靠包","SF-可调节/翻折靠背","SF-头靠翻起","SF-异形/其他","SF-无背模块","SF-无靠背","SF-条形/梳背靠背","SF-板面壳体靠背","SF-编织镂空靠背","SF-翼形包裹靠背","SF-连续靠背","SF-靠包可移动","SF-靠背两档高度","SF-高屏围背","SF-高靠背"]},"C":{"description":"看两端扶手和模块接边，核对角件、端几与扣件。左右方向按同一观察基准确认。","optionCodes":["SF-一体成型扶手","SF-中央连接件","SF-低扶手","SF-侧置小几","SF-侧边供电","SF-内弧接边","SF-卷边外翻扶手","SF-回转端件","SF-外弧接边","SF-宽厚扶手","SF-开放式贵妃端","SF-异形/其他","SF-斜接楔形角件","SF-斜面/梯形扶手","SF-无扶中间件","SF-无扶手","SF-无扶连接端","SF-木面扶手","SF-标准方扶手","SF-环形/圈形扶手","SF-端几","SF-端挡","SF-组合卡扣","SF-细杆金属扶手"]},"D":{"description":"查看各模块是否独立落地，或由共用框架、箱体或滑轨承重。软包遮挡时查看底部图。","optionCodes":["SF-共享框架底座","SF-内收底脚","SF-实木腿","SF-异形/其他","SF-悬浮底座","SF-抬升底盘","SF-敦实柱腿","SF-模块独立底脚","SF-滚轮脚","SF-细金属腿","SF-落地底座","SF-落地箱体","SF-金属框架底座","SF-隐藏滑轨","SF-雪橇底座"]},"E":{"description":"分清坐垫、靠背、外包和露脚的表层材料。皮纹不能代替真皮成分证明。","optionCodes":[]},"F":{"description":"核对脚托伸展、卧面展开、储物和外套拆洗。电机与手动机构按对应配置确认。","optionCodes":["SF-光面软包","SF-饱满蓬松软包","SF-薄垫紧凑软包","SF-绗缝","SF-拉扣","SF-褶皱/抽褶","SF-分块面包块","SF-局部软包","SF-无软包","SF-异形/其他","SF-储物箱","SF-抽拉卧面","SF-整座翻床","SF-伸展脚托","SF-头靠调节","SF-可拆洗套","SF-模块重组","SF-手动调节","SF-电动调节","SF-储物","SF-置物","SF-供电"]}}'::jsonb, '区分抽拉或翻折方向，核对展开卧面的宽深和通路。', '3f8fbeb71825fc5c0612425377a7f12d'),
('C_TABLE', 'C形沙发边桌', '{"A":{"description":"俯视主桌面的外边界。全周弯曲、两侧有平直段或仅一侧靠墙平直，分别判断。套几先分件再看组合。","optionCodes":["TB-C形","TB-D形","TB-圆形","TB-异形/其他","TB-方形","TB-椭圆","TB-矩形","TB-鹅卵石形"]},"B":{"description":"看主面与下层、托盘或盖板的分界。只有装饰线时不判成两块台面。","optionCodes":["TB-其他","TB-内嵌/下沉台面","TB-半开收纳面","TB-厚台面","TB-双层台面","TB-可升起桌面","TB-可取托盘","TB-可滑移面","TB-异形拼色/拼接台面","TB-悬浮台面","TB-薄台面","TB-高位台面"]},"C":{"description":"确认围边、托臂和拼接件连到哪里。局部倒角不改变桌面整体形状。","optionCodes":["TB-倒角边","TB-前伸托臂","TB-围边","TB-圆弧边","TB-异形/其他","TB-直边","TB-自然边","TB-马肚边"]},"D":{"description":"沿台面追到落地点。底脚能否伸入沙发下方要核对横杆、底板与净高。","optionCodes":["TB-可插入底座","TB-异形/其他","TB-框架脚","TB-线框底座","TB-金属框架"]},"E":{"description":"分别核对台面、托盘、柜壳和底座，透明罩面下的纹理与罩面本身可以是不同材料。","optionCodes":[]},"F":{"description":"看桌体能否套入、拆分、折叠或升起。托盘拿取与整块桌面抬升分开判断。","optionCodes":["TB-供电","TB-其他","TB-升降台面","TB-层板","TB-托盘可取","TB-折叠","TB-推拉台面","TB-无功能件","TB-桌面旋转","TB-滚轮"]}}'::jsonb, '核对底座插入深度、净空及前伸托臂。', 'c7ad62b4f1966168e403f3da023f14c8'),
('CONSOLE_TABLE', '玄关台/窄边桌', '{"A":{"description":"俯视主桌面的外边界。全周弯曲、两侧有平直段或仅一侧靠墙平直，分别判断。套几先分件再看组合。","optionCodes":["TB-D形","TB-半圆靠墙","TB-半岛端头","TB-圆形","TB-异形/其他","TB-弧边三角","TB-托盘式","TB-方形","TB-有机拼组","TB-椭圆","TB-矩形","TB-跑道形","TB-长条形","TB-鹅卵石形"]},"B":{"description":"看主面与下层、托盘或盖板的分界。只有装饰线时不判成两块台面。","optionCodes":["TB-薄台面","TB-厚台面","TB-悬浮台面","TB-内嵌/下沉台面","TB-双层台面","TB-异形拼色/拼接台面","TB-其他","TB-可取托盘","TB-可升起桌面","TB-可滑移面","TB-半开收纳面","TB-高位台面","TB-拼接副台"]},"C":{"description":"确认围边、托臂和拼接件连到哪里。局部倒角不改变桌面整体形状。","optionCodes":["TB-倒角边","TB-围边","TB-圆弧边","TB-墙面接边","TB-并桌拼边","TB-异形/其他","TB-拼桌连接扣","TB-水波纹边","TB-瀑布边","TB-直边","TB-站靠边","TB-自然边","TB-靠墙固定边","TB-马肚边"]},"D":{"description":"沿台面追到落地点。底脚能否伸入沙发下方要核对横杆、底板与净高。","optionCodes":["TB-中央柱底座","TB-交叉底座","TB-储物箱支撑","TB-单柱圆盘底座","TB-四直腿","TB-外伸十字脚","TB-外八腿","TB-异形/其他","TB-悬浮底座","TB-无腿墩式","TB-框架脚","TB-粗柱腿","TB-线框底座","TB-细直腿","TB-落地式","TB-落地箱体","TB-金属框架","TB-锥形腿"]},"E":{"description":"分别核对台面、托盘、柜壳和底座，透明罩面下的纹理与罩面本身可以是不同材料。","optionCodes":[]},"F":{"description":"看桌体能否套入、拆分、折叠或升起。托盘拿取与整块桌面抬升分开判断。","optionCodes":["TB-交叉架抬升","TB-供电","TB-其他","TB-分体独用","TB-升起后储物","TB-升降台面","TB-可拼接","TB-增板扩展","TB-层板","TB-托盘可取","TB-折叠","TB-抽屉","TB-推拉台面","TB-收脚折叠","TB-旋转功能件","TB-无功能件","TB-桌面旋转","TB-滚轮","TB-脚踏"]}}'::jsonb, '核对沿墙长度与走道突出，抽拉件单独验位。', 'e315f2df390818f3b04eb12c8a84cdf3'),
('DRUM_TABLE', '鼓形几', '{"A":{"description":"俯视主桌面的外边界。全周弯曲、两侧有平直段或仅一侧靠墙平直，分别判断。套几先分件再看组合。","optionCodes":["TB-圆形","TB-异形/其他","TB-椭圆","TB-鹅卵石形","TB-鼓形/墩式"]},"B":{"description":"看主面与下层、托盘或盖板的分界。只有装饰线时不判成两块台面。","optionCodes":["TB-其他","TB-内嵌/下沉台面","TB-半开收纳面","TB-厚台面","TB-双层台面","TB-可升起桌面","TB-可取托盘","TB-可滑移面","TB-异形拼色/拼接台面","TB-悬浮台面","TB-薄台面","TB-高位台面"]},"C":{"description":"确认围边、托臂和拼接件连到哪里。局部倒角不改变桌面整体形状。","optionCodes":["TB-倒角边","TB-围边","TB-圆弧边","TB-并桌拼边","TB-异形/其他","TB-拼桌连接扣","TB-水波纹边","TB-瀑布边","TB-直边","TB-自然边","TB-马肚边"]},"D":{"description":"沿台面追到落地点。底脚能否伸入沙发下方要核对横杆、底板与净高。","optionCodes":["TB-储物箱支撑","TB-单柱圆盘底座","TB-异形/其他","TB-无腿墩式","TB-粗柱腿","TB-落地式","TB-落地箱体"]},"E":{"description":"分别核对台面、托盘、柜壳和底座，透明罩面下的纹理与罩面本身可以是不同材料。","optionCodes":[]},"F":{"description":"看桌体能否套入、拆分、折叠或升起。托盘拿取与整块桌面抬升分开判断。","optionCodes":["TB-供电","TB-其他","TB-分体独用","TB-升起后储物","TB-升降台面","TB-可拼接","TB-层板","TB-托盘可取","TB-折叠","TB-抽屉","TB-推拉台面","TB-旋转功能件","TB-无功能件","TB-桌面旋转","TB-滚轮"]}}'::jsonb, '按墩体最宽处量径，核对顶盖和收纳开口。', '1d839d8e24ad24d797e489702c4d27a6'),
('END_TABLE', '角几', '{"A":{"description":"俯视主桌面的外边界。全周弯曲、两侧有平直段或仅一侧靠墙平直，分别判断。套几先分件再看组合。","optionCodes":["TB-C形","TB-D形","TB-半圆靠墙","TB-圆形","TB-异形/其他","TB-弧边三角","TB-托盘式","TB-方形","TB-有机拼组","TB-椭圆","TB-矩形","TB-组合套几","TB-跑道形","TB-长条形","TB-鹅卵石形","TB-鼓形/墩式"]},"B":{"description":"看主面与下层、托盘或盖板的分界。只有装饰线时不判成两块台面。","optionCodes":["TB-薄台面","TB-厚台面","TB-悬浮台面","TB-内嵌/下沉台面","TB-双层台面","TB-异形拼色/拼接台面","TB-其他","TB-可取托盘","TB-可升起桌面","TB-可滑移面","TB-半开收纳面","TB-高位台面","TB-拼接副台"]},"C":{"description":"确认围边、托臂和拼接件连到哪里。局部倒角不改变桌面整体形状。","optionCodes":["TB-倒角边","TB-前伸托臂","TB-围边","TB-圆弧边","TB-墙面接边","TB-并桌拼边","TB-异形/其他","TB-拼桌连接扣","TB-水波纹边","TB-瀑布边","TB-直边","TB-自然边","TB-靠墙固定边","TB-马肚边"]},"D":{"description":"沿台面追到落地点。底脚能否伸入沙发下方要核对横杆、底板与净高。","optionCodes":["TB-细直腿","TB-锥形腿","TB-外八腿","TB-粗柱腿","TB-金属框架","TB-交叉底座","TB-单柱圆盘底座","TB-悬浮底座","TB-落地式","TB-无腿墩式","TB-异形/其他","TB-可插入底座","TB-外伸十字脚","TB-线框底座","TB-储物箱支撑","TB-嵌套错高脚架","TB-中央柱底座","TB-四直腿","TB-框架脚","TB-落地箱体"]},"E":{"description":"分别核对台面、托盘、柜壳和底座，透明罩面下的纹理与罩面本身可以是不同材料。","optionCodes":[]},"F":{"description":"看桌体能否套入、拆分、折叠或升起。托盘拿取与整块桌面抬升分开判断。","optionCodes":["TB-交叉架抬升","TB-供电","TB-其他","TB-分体独用","TB-升起后储物","TB-升降台面","TB-可拼接","TB-增板扩展","TB-套叠收纳","TB-层板","TB-托盘可取","TB-折叠","TB-抽屉","TB-推拉台面","TB-收脚折叠","TB-旋转功能件","TB-无功能件","TB-桌面旋转","TB-滚轮"]}}'::jsonb, '按沙发端部或墙角净距核对外廓，保留取物侧。', '9fd153c458d41d9af8bc83885dfc0a18'),
('NESTING_TABLE', '子母/套几', '{"A":{"description":"俯视主桌面的外边界。全周弯曲、两侧有平直段或仅一侧靠墙平直，分别判断。套几先分件再看组合。","optionCodes":["TB-D形","TB-半圆靠墙","TB-圆形","TB-异形/其他","TB-弧边三角","TB-托盘式","TB-方形","TB-有机拼组","TB-椭圆","TB-矩形","TB-组合套几","TB-跑道形","TB-长条形","TB-鹅卵石形","TB-鼓形/墩式"]},"B":{"description":"看主面与下层、托盘或盖板的分界。只有装饰线时不判成两块台面。","optionCodes":["TB-薄台面","TB-厚台面","TB-悬浮台面","TB-内嵌/下沉台面","TB-双层台面","TB-异形拼色/拼接台面","TB-其他","TB-可取托盘","TB-可升起桌面","TB-可滑移面","TB-半开收纳面","TB-高位台面","TB-拼接副台"]},"C":{"description":"确认围边、托臂和拼接件连到哪里。局部倒角不改变桌面整体形状。","optionCodes":["TB-倒角边","TB-围边","TB-圆弧边","TB-并桌拼边","TB-异形/其他","TB-拼桌连接扣","TB-水波纹边","TB-瀑布边","TB-直边","TB-自然边","TB-马肚边"]},"D":{"description":"沿台面追到落地点。底脚能否伸入沙发下方要核对横杆、底板与净高。","optionCodes":["TB-细直腿","TB-锥形腿","TB-外八腿","TB-粗柱腿","TB-金属框架","TB-交叉底座","TB-单柱圆盘底座","TB-悬浮底座","TB-落地式","TB-无腿墩式","TB-异形/其他","TB-可插入底座","TB-外伸十字脚","TB-线框底座","TB-储物箱支撑","TB-嵌套错高脚架","TB-中央柱底座","TB-四直腿","TB-框架脚","TB-落地箱体"]},"E":{"description":"分别核对台面、托盘、柜壳和底座，透明罩面下的纹理与罩面本身可以是不同材料。","optionCodes":[]},"F":{"description":"看桌体能否套入、拆分、折叠或升起。托盘拿取与整块桌面抬升分开判断。","optionCodes":["TB-交叉架抬升","TB-供电","TB-其他","TB-分体独用","TB-升起后储物","TB-升降台面","TB-可拼接","TB-增板扩展","TB-套叠收纳","TB-层板","TB-托盘可取","TB-折叠","TB-抽屉","TB-推拉台面","TB-收脚折叠","TB-旋转功能件","TB-无功能件","TB-桌面旋转","TB-滚轮"]}}'::jsonb, '分开记录嵌套、错开及单件摆放的外廓。', '9e34531c42e8f3f5b0542c1ed666a72a'),
('PEDESTAL_TABLE', '柱式小几', '{"A":{"description":"俯视主桌面的外边界。全周弯曲、两侧有平直段或仅一侧靠墙平直，分别判断。套几先分件再看组合。","optionCodes":["TB-D形","TB-半圆靠墙","TB-半岛端头","TB-圆形","TB-异形/其他","TB-弧边三角","TB-托盘式","TB-方形","TB-有机拼组","TB-椭圆","TB-矩形","TB-跑道形","TB-长条形","TB-鹅卵石形","TB-鼓形/墩式"]},"B":{"description":"看主面与下层、托盘或盖板的分界。只有装饰线时不判成两块台面。","optionCodes":["TB-薄台面","TB-厚台面","TB-悬浮台面","TB-内嵌/下沉台面","TB-双层台面","TB-异形拼色/拼接台面","TB-其他","TB-可取托盘","TB-可升起桌面","TB-可滑移面","TB-半开收纳面","TB-高位台面","TB-拼接副台"]},"C":{"description":"确认围边、托臂和拼接件连到哪里。局部倒角不改变桌面整体形状。","optionCodes":["TB-倒角边","TB-围边","TB-圆弧边","TB-并桌拼边","TB-异形/其他","TB-拼桌连接扣","TB-水波纹边","TB-瀑布边","TB-直边","TB-自然边","TB-马肚边"]},"D":{"description":"沿台面追到落地点。底脚能否伸入沙发下方要核对横杆、底板与净高。","optionCodes":["TB-中央柱底座","TB-单柱圆盘底座","TB-外伸十字脚","TB-异形/其他","TB-粗柱腿","TB-落地式"]},"E":{"description":"分别核对台面、托盘、柜壳和底座，透明罩面下的纹理与罩面本身可以是不同材料。","optionCodes":[]},"F":{"description":"看桌体能否套入、拆分、折叠或升起。托盘拿取与整块桌面抬升分开判断。","optionCodes":["TB-交叉架抬升","TB-供电","TB-其他","TB-分体独用","TB-升起后储物","TB-升降台面","TB-可拼接","TB-增板扩展","TB-层板","TB-托盘可取","TB-折叠","TB-抽屉","TB-推拉台面","TB-旋转功能件","TB-无功能件","TB-桌面旋转","TB-滚轮"]}}'::jsonb, '对照台面和柱脚底盘，按外缘较大者核对占地。', 'ec32e9f3fcd0420f5da2c3908b0736be')
), corrected AS (UPDATE knowledge_six_dim_profile d SET dims=p.axes,profile_name=p.n,layout_note=p.note FROM plan p
 WHERE d.product_type_code=p.t AND d.profile_code=p.t AND md5(jsonb_build_array(d.profile_name,d.dims,d.layout_note)::text)=p.previous_hash
 AND (d.dims,d.profile_name,d.layout_note) IS DISTINCT FROM (p.axes,p.n,p.note))
INSERT INTO knowledge_six_dim_profile (profile_code,product_type_code,profile_name,dims,layout_note)
SELECT p.t,p.t,p.n,p.axes,p.note FROM plan p WHERE NOT EXISTS (SELECT 1 FROM knowledge_six_dim_profile d WHERE d.product_type_code=p.t)
ON CONFLICT DO NOTHING;

-- BEGIN STRUCTURE SUPPLEMENT
INSERT INTO category_dict (dict_type,dict_code,dict_name,parent_code,sort_order,aliases,remark) VALUES
('six_dim_B', 'FS-张拉座面', '张拉座面', 'FS', 4000, '["张拉皮面座","绷面坐面"]', '整幅非网状软面跨坐框张紧，直接承托坐者。看侧下方有无底板。皮面包覆硬板、网布和独立坐垫均不选。'),
('six_dim_B', 'FS-张拉靠背', '张拉靠背', 'FS', 4001, '["绷面靠背","张紧靠背","张拉皮面靠背"]', '非网状柔性面在背架间张紧，靠面背后悬空。只见连续皮面时先核对背面与固定边。网布承托选张拉网面。'),
('six_dim_B', 'FS-悬空靠背', '悬空靠背', 'FS', 4002, '["悬浮背板","离座靠背"]', '独立背部承托件下缘与座面之间留有贯通空隙。核对背板下缘和两侧支点。接缝、深色滚边和靠背内部开孔不算。'),
('six_dim_B', 'FS-横档靠背', '横档靠背', 'FS', 4003, '["横杆靠背","横条椅背"]', '一根或多根分离的横档跨接背柱并承托背部。竖向梳背、整板上的横纹及座下横撑不算。'),
('six_dim_B', 'FS-环形靠背', '环形靠背', 'FS', 4004, '["回环椅背","封闭环背"]', '背部外框首尾相接，中间形成完整通孔。背部的孔洞要能透视。向前延伸的圈椅扶手另核前臂承托。'),
('six_dim_B', 'FS-圆柱靠背', '圆柱靠背', 'FS', 4005, '["滚筒靠背","圆辊靠背"]', '横置圆柱是主要的背部承托件，端部近圆。只在高背顶部附加的圆枕或圆形背板不算。'),
('six_dim_B', 'FS-条带编织座面', '条带编织座面', 'FS', 4006, '["交错带座面","带编坐面"]', '多条带材交错跨过坐框形成承坐面。只有格纹印花、硬板压纹或靠背编织时不选。'),
('six_dim_C', 'FS-框架扶手', '框架扶手', 'FS', 4007, '["框式扶手","开口框扶手"]', '座面上方可见带空口的侧框，上沿托住前臂。侧框止于坐面或仅有背柱时不选。框架材质在可见材质中另记。'),
('six_dim_C', 'FS-单侧扶手', '单侧扶手', 'FS', 4008, '["单边扶手","单扶手"]', '两侧均可见，只有一侧设前臂承托件。远侧被挡时不能推断单边。单个写字板不能证明设有扶手。'),
('six_dim_D', 'FS-闭合侧框', '闭合侧框', 'FS', 4009, '["封闭侧架","回字形侧脚"]', '侧视前后支脚由上下横档闭合成框，底边着地。确认上边连接和落地边连续。单根悬臂弯管或仅有离地横撑不算。材质另记。'),
('six_dim_D', 'FS-板式侧脚', '板式侧脚', 'FS', 4010, '["椅凳板脚","侧板凳腿"]', '座面下由宽侧板承重，板的下缘直接落地。确认是整片受力面。空心侧框、四根窄腿和座下装饰挡板不算。'),
('six_dim_D', 'FS-外撇腿', '外撇腿', 'FS', 4011, '["斜张椅腿","外八椅脚"]', '独立支腿由座下向外倾斜，脚端比上端更外展。从正侧视图复核落点。透视缩短或腿身收细不能证明外撇。'),
('six_dim_D', 'FS-腿间横撑', '腿间横撑', 'FS', 4012, '["椅腿横档","腿间拉档"]', '前后或左右腿之间另有离地的加固横杆。贴座的座框、着地底杆和扶手不算。是否兼作脚踏需另查。'),
('six_dim_F', 'FS-无填充绷面', '无填充绷面', 'FS', 4013, '["无垫张拉面"]', '坐靠处为绷紧的柔性面，确认整椅无填充垫层。须有边缘剖面、背面或型号资料。仅凭皮纹和坐面下凹无法排除薄垫。'),
('six_dim_B', 'BS-悬空靠背', '悬空靠背', 'BS', 4014, '["离座吧椅背","悬浮背板"]', '背托下方与高座面之间留有贯通空隙。必须看见上方背托，只有背后空白不能判断。座高需另核。'),
('six_dim_B', 'BS-横档靠背', '横档靠背', 'BS', 4015, '["横杆椅背","横条椅背"]', '高座上方由跨接两根背柱的横档承托腰背。坐面以下的脚踏杆及靠背上的横缝不算。'),
('six_dim_B', 'BS-张拉座面', '张拉座面', 'BS', 4016, '["绷面高凳","绷面坐面"]', '非网状软面跨高座边框绷紧并承重，底部悬空。核实底面。包板、厚垫、编织网和马鞍形硬座不算。'),
('six_dim_D', 'BS-外撇腿', '外撇腿', 'BS', 4017, '["外张高脚","外八凳脚"]', '高脚由座下向外张开，脚端超出上端安装点。从两面对照连接位置。脚踏框较宽不能单独证明外撇。'),
('six_dim_D', 'BS-闭合侧框', '闭合侧框', 'BS', 4018, '["闭口凳架","回字形侧脚"]', '高座两侧支架各自上下闭合，底边连续触地。脚踏圈连着四条独立落地腿时不选。'),
('six_dim_C', 'BS-侧向踏杆', '侧向踏杆', 'BS', 4019, '["侧脚踏杆","侧置踏脚"]', '一侧或两侧有供脚踩踏的短杆，前方不贯通。查使用方向和踩踏位置。普通结构横撑不直接当脚踏。'),
('six_dim_D', 'DT-双侧板脚', '双侧板脚', 'DT', 4020, '["双板腿","双侧板支撑","两端板脚"]', '两片分立的宽板分别在桌面两端承重并直接落地。沿板宽看连续落地边。四根独立细腿、空心框和下接横脚的 T 架要分开。'),
('six_dim_D', 'DT-开孔板脚', '开孔板脚', 'DT', 4021, '["镂空板腿","穿孔板式桌脚"]', '承重宽板自身开出贯通孔，孔周仍有连续板面。透空处需能看穿。几根杆拼成的框、装饰贴片和表面凹槽不算。'),
('six_dim_D', 'DT-弧板桌脚', '弧板桌脚', 'DT', 4022, '["曲板脚","弯板支撑"]', '承重板沿宽度连续弯曲，俯视为开口弧段。对照俯视图或板边。闭合圆柱、直板圆角和弧纹饰面不算。'),
('six_dim_D', 'DT-双柱底座', '双柱底座', 'DT', 4023, '["双墩脚","双立柱桌座"]', '桌面下分设两个柱状承重体，各有独立柱身。核对柱身数量。两片薄宽板、单柱分叉或两组四腿脚架不选。'),
('six_dim_D', 'DT-三脚底座', '三脚底座', 'DT', 4024, '["三点桌脚","三足餐桌架"]', '三个分离脚端呈三角形布置，共同承托桌面。应从侧下方数清全部落点。第四腿被遮挡时留空。'),
('six_dim_C', 'DT-下斜切边', '下斜切边', 'DT', 4025, '["下削边","刀锋边"]', '桌面下侧向外斜削，边口比主体明显薄。看截面斜削方向。只在上沿倒角或整块等厚的薄板不算。'),
('six_dim_B', 'DT-条板台面', '条板台面', 'DT', 4026, '["排条桌面","留缝条板面"]', '多根并排条板组成桌面，条板间有贯通缝。核对端面及缝隙。木纹拼花、伸缩分缝和表面刻槽不算。'),
('six_dim_D', 'TB-双侧板脚', '双侧板脚', 'TB', 4027, '["双板几脚","两端板腿"]', '几面两端各有一片宽板承重，下沿连续接地。空心口字架、四角独立支腿和通体储物箱不算。'),
('six_dim_D', 'TB-弧板桌脚', '弧板桌脚', 'TB', 4028, '["曲板几脚","弧片支架"]', '几面下由开口的弧形立板连续承重。查看板端或俯视轮廓，区分圆柱、封闭鼓形和直板圆角。'),
('six_dim_D', 'TB-三脚底座', '三脚底座', 'TB', 4029, '["三足几架","三点落地脚"]', '三支脚分散到三个可辨认的落地点。需看全底架，缺失的一侧被遮住时不根据可见数量猜测。'),
('six_dim_C', 'TB-下斜切边', '下斜切边', 'TB', 4030, '["下削边","刀锋边"]', '几面底部向外缘斜削，末端形成薄口。观察侧下方的斜面，排除普通小倒角与边缘阴影。'),
('six_dim_B', 'SF-座背一体', '座背一体', 'SF', 4031, '["连体坐靠","连体座背"]', '座面与靠背直接连续过渡，形成共同承托面。核对侧面接合。靠包紧贴坐垫或面料同色不足以认定一体。'),
('six_dim_B', 'SF-悬空靠背', '悬空靠背', 'SF', 4032, '["悬浮靠背","离座背托"]', '靠背由支件架离坐面，背下有贯通空隙。被深色阴影遮住的软垫接缝不算，需能看清两端支点。'),
('six_dim_C', 'SF-单侧扶手', '单侧扶手', 'SF', 4033, '["单扶沙发","单边扶手"]', '同一模块或独立沙发只有一端有托臂构件。看清另一端是否开放。左右方向按图另记，不能把遮挡当缺失。'),
('six_dim_C', 'SF-扶手储物格', '扶手储物格', 'SF', 4034, '["扶手置物格","扶手书格"]', '扶手体内有可取放物品的开口格。独立边几、沙发背后书架及软包接缝不算。'),
('six_dim_D', 'SF-跨模块长梁', '跨模块长梁', 'SF', 4035, '["贯通底梁","通长承重梁"]', '同一根外露底梁横跨两个以上座模块并承重。需确认接缝下方结构连续。相邻短梁对齐或装饰带不算。'),
('six_dim_F', 'SF-滚边装饰', '滚边装饰', 'SF', 4036, '["嵌绳包边","滚条装饰"]', '软包接缝沿边缘形成凸起的连续绳状滚条。平缝线、色块界线和绗缝产生的凹线不算。'),
('six_dim_B', 'BD-横档床头', '横档床头', 'BD', 4037, '["横板条床头","横栅床头"]', '床头用一组留有贯通间隙的横杆或横板条承靠。竖杆排列核对竖琴床头。排除软包压线、实板开槽及床侧护栏。'),
('six_dim_B', 'BD-翼板床头', '翼板床头', 'BD', 4038, '["翼式床头","两翼床头"]', '床头左右各有一片短侧板向床尾方向伸出。只看床头处。延伸到床尾的是床帮，独立床头柜和软枕折角不算。'),
('six_dim_B', 'BD-悬挂靠垫床头', '悬挂靠垫床头', 'BD', 4039, '["吊带靠垫床头","挂枕床头"]', '靠垫由可见吊带或挂件悬在床头横杆上。放在床头的散枕和表面装饰带不算，确认挂点连接。'),
('six_dim_D', 'BD-中梁支撑', '中梁支撑', 'BD', 4040, '["床中梁","中纵梁"]', '沿床头到床尾有居中纵梁承接两侧床板或板条。需见床底、拆解图或装配说明。床垫拼缝与表面压线不能证明有梁。'),
('six_dim_D', 'BD-整板床基', '整板床基', 'BD', 4041, '["平板床板","整面床板"]', '连续平板在床垫下直接承重，表面无成排宽缝。核对承重层。包布挡住板条、箱底板和装饰床围不算。'),
('six_dim_B', 'FC-框芯门', '框芯门', 'FC', 4042, '["框板门","框嵌门"]', '门扇外框围合独立芯板，能核实框芯接合处。整板表面铣出的装饰线不算，玻璃或藤编芯材可另记。'),
('six_dim_B', 'FC-镜面门', '镜面门', 'FC', 4043, '["镜片柜门","带镜门板"]', '镜片随门扇开合并构成外侧使用面。固定在柜侧的镜片、内藏妆镜和高光漆板不算。'),
('six_dim_B', 'FC-侧向折叠门', '侧向折叠门', 'FC', 4044, '["平折门","横向折门"]', '相邻门扇以竖向铰轴相连，向侧边折合。确认折合方向。两扇独立对开、单纯推拉和上翻折门不算。'),
('six_dim_C', 'FC-挖孔拉手', '挖孔拉手', 'FC', 4045, '["穿孔拉手","手扣孔"]', '门板或抽面上有供手指穿入的贯通抓孔。核对抓握位置与背面。浅铣槽、理线孔和透气孔不选。'),
('six_dim_D', 'FC-侧板落地', '侧板落地', 'FC', 4046, '["柜侧板支撑","落地柜侧板"]', '两侧柜板延伸到地面，托住抬高的底板。看底角与离地间隙，区分整箱落地、独立脚和非承重封板。'),
('six_dim_F', 'FC-下翻鞋斗', '下翻鞋斗', 'FC', 4047, '["翻斗鞋架","翻板鞋斗"]', '鞋格固定在前板背后，开门时随板向外翻转。需看开启图。单独下翻门、抽屉和固定斜层板不算。'),
('six_dim_F', 'FC-升降挂衣杆', '升降挂衣杆', 'FC', 4048, '["下拉挂衣杆","升降衣通"]', '柜内挂衣横杆由两侧活动臂带动升降。确认连杆或动作图。普通固定挂杆和推车设备架升降不算。'),
('six_dim_F', 'FC-下拉吊篮', '下拉吊篮', 'FC', 4049, '["升降拉篮","下拉拉篮"]', '高处篮架通过连杆向外下方移动，取物时位置降低。只有水平滑轨时核对外拉篮。上翻门或柜体整体升降不选。'),
('six_dim_B', 'DK-前缘内凹桌面', '前缘内凹桌面', 'DK', 4050, '["内弧工作面","弧口桌面"]', '工作位前缘局部向桌内退让形成可坐入的凹口。整体弧形外边、走线缺口和装饰倒角不算。'),
('six_dim_C', 'DK-抽拉副台面', '抽拉副台面', 'DK', 4051, '["抽拉副桌板","拉出副台"]', '主桌下方有可水平抽出的附加工作板。查拉出后的工作面。抽屉、专用键盘托及固定双层台面不选。'),
('six_dim_D', 'DK-交叉腿架', '交叉腿架', 'DK', 4052, '["交叉桌脚","X形桌腿"]', '两根承重斜腿相交后分别落地。只在背面拉设的细斜撑不算，是否可折叠另核机构。'),
('six_dim_D', 'DK-三角支架', '三角支架', 'DK', 4053, '["三角桌脚架","三角形腿架"]', '每组桌脚由斜撑与边杆闭合成三角并落地。墙托、两根斜脚无闭合边和透视形成的夹角不算。'),
('six_dim_B', 'OF-张拉网座', '张拉网座', 'OF', 4054, '["悬网座面","绷网坐面"]', '受力网布沿座框固定，网下留空且直接承重。仅有网背、坐垫表面包网或开孔塑料板不选。'),
('six_dim_C', 'OF-座背连接架', '座背连接架', 'OF', 4055, '["靠背连接臂","椅背支架"]', '座底到靠背有外露独立支架，跨接两者。只见装饰背条或扶手时不选，调节功能另核。'),
('six_dim_D', 'OF-双柱底座', '双柱底座', 'OF', 4056, '["双墩桌脚","双立柱桌座"]', '两根分开的柱形支座各自承托固定台面。桌下两侧宽板及带行程的升降柱不选，先核对柱脚。'),
('six_dim_D', 'OF-斜撑桌架', '斜撑桌架', 'OF', 4057, '["斜向支撑架","斜拉桌架"]', '桌架立柱与横梁之间有可见的斜向加固杆。只有腿向外斜伸、后挡板斜纹或吊线时不选。'),
('six_dim_D', 'MT-侧围透气孔', '侧围透气孔', 'MT', 4058, '["侧透气扣","侧围气眼"]', '床垫侧围分布独立通气孔，能看清孔口与边圈。区分装饰铆钉、拉扣和连续网眼带。通气性能另查资料。'),
('six_dim_C', 'MT-凹入式接边', '凹入式接边', 'MT', 4059, '["内凹接边","凹缝接边"]', '上下两层沿外周接合处向内退让形成连续凹线。查看侧面转角。绗缝、撞色边条和上下独立两张垫不算。'),
('six_dim_B', 'PD-穿孔屏面', '穿孔屏面', 'PD', 4060, '["冲孔屏板","孔阵面板"]', '连续板材上可见成排贯穿的小孔。需确认孔贯通。网布、格栅和印点不算，吸声性能不由开孔推断。'),
('six_dim_B', 'PD-上透下实屏面', '上透下实屏面', 'PD', 4061, '["下实上透隔断","上透下实隔断"]', '同一片屏下部为实板，上部为透视面板。先确认上段确有面板，实板上方空着或反光造成的分区不算。'),
('six_dim_B', 'LT-双层灯罩', '双层灯罩', 'LT', 4062, '["内外双罩","套层灯罩"]', '内外两个实体罩体相套，边口之间可见间隙。同一罩体的反射重影、双色涂层和光晕不算。'),
('six_dim_C', 'LT-剪叉灯臂', '剪叉灯臂', 'LT', 4063, '["伸缩剪刀臂","菱形伸缩灯臂"]', '交叉杆以多个铰点串接成可伸缩的菱形灯臂。确认中间铰点和连接方向。单段摆臂及固定交叉装饰不算。'),
('six_dim_B', 'MR-悬浮镜框', '悬浮镜框', 'MR', 4064, '["离缝镜框","悬空镜框"]', '镜片边沿与外框之间有贯通或内退的连续间隙。核对侧面结构，镜面黑边、背光光晕和双层饰线不算。'),
('six_dim_C', 'MR-磨砂透光带', '磨砂透光带', 'MR', 4065, '["磨砂灯窗","透光砂带"]', '镜片局部去除反射层，磨砂带能从背后透光。查背面、点亮图或剖面，反射高光和外置灯条不选。'),
('six_dim_C', 'RG-内折收边', '内折收边', 'RG', 4066, '["反包毯边","折返毯边"]', '毯面边缘向背面翻折并固定，正面不露包条。需看背面转角。另缝包边带和只锁线的边口不算。'),
('six_dim_D', 'RG-点状背衬', '点状背衬', 'RG', 4067, '["滴点毯底","点胶背面"]', '毯底分布独立凸点，与连续底层可分辨。看底面近照。正面点纹和整面涂层不选，防滑性能另核。'),
('six_dim_B', 'CW-吊袢帘头', '吊袢帘头', 'CW', 4068, '["布袢帘头","吊耳帘头"]', '帘顶有分开的布袢，帘杆逐个穿过布袢。杆穿连续布袋、金属孔圈或另配挂钩时不选。'),
('six_dim_B', 'CW-底部配重杆', '底部配重杆', 'CW', 4069, '["帘底横杆","下坠杆"]', '帘布下端包入或夹持一根随帘体升降的横杆。需看底部端头或结构图。窗台、固定下轨和单纯折边不算。'),
('six_dim_D', 'FS-单点悬挂', '单点悬挂', 'FS', 4070, '["单吊点","单点吊挂"]', '所有吊索向上汇合，最终由一个独立吊点承重。按最上方受力点计数，多条索不等于多吊点。看不清顶端时暂不判断。'),
('six_dim_C', 'FS-分腿挡杆', '分腿挡杆', 'FS', 4071, '["座前挡杆","胯部挡柱"]', '座面前缘中部设有连接上方护围或托盘的竖挡。仅记录可见构造，腹带、桌腿和支撑托盘的两根侧杆不算。'),
('six_dim_C', 'FS-座背铰链', '座背铰链', 'FS', 4072, '["靠背转轴","坐背铰接"]', '靠背下端与座架以可辨认的枢轴相接。布套折痕和圆形螺帽不足以确认转动，调节档数另查。'),
('six_dim_D', 'FS-软体直接落地', '软体直接落地', 'FS', 4073, '["无脚软底","软包底面落地"]', '下方整片柔性底面直接接触地面，无独立脚架。看底面或翻面图。低底座被面料遮住或仅有软包外观时不选。'),
('six_dim_D', 'FS-箱体承托', '箱体承托', 'FS', 4074, '["箱式凳座","箱形承重底座"]', '座面由下方连续箱壁承重，底部形成完整箱体。不由箱形外观推断可以储物。实心软墩、裙布遮腿不选。'),
('six_dim_C', 'BS-独立脚踏板', '独立脚踏板', 'BS', 4075, '["踏脚托板","板式脚踏"]', '座面下有供脚掌平放的独立板状踏面。须确认是踏面，连接腿部的窄杆、圆环和底盘不算。'),
('six_dim_D', 'SF-连续地台', '连续地台', 'SF', 4076, '["通长地台","座下平台"]', '整排座位安在一块连续且外露的落地平台上。仅底部收边或若干短箱拼齐不算，需辨清座体和平台的分界。'),
('six_dim_A', 'TB-沙漏形几', '沙漏形几', 'TB', 4077, '["束腰几","收腰墩几"]', '上下两端均较宽，几身中段连续收窄成腰。看整个几身的侧轮廓，普通细柱加圆底盘或单向锥台不选。'),
('six_dim_B', 'TB-可掀盖几面', '可掀盖几面', 'TB', 4078, '["翻盖几面","上翻盖板"]', '几面通过一侧铰链向上翻起并露出内部空间。整面升起平移、可取托盘及未打开的装饰分缝不算。'),
('six_dim_B', 'DT-悬挑台面', '悬挑台面', 'DT', 4079, '["悬臂台面","外挑桌面"]', '工作台面明显越过承重柜或支架，悬出区下方留空。核对底面有无外侧支腿。四周均匀的小出沿不算。'),
('six_dim_D', 'DT-翻转支腿', '翻转支腿', 'DT', 4080, '["折收支腿","收折桌腿"]', '桌腿根部有铰轴，可向桌面背侧翻转收平。查收合图。绕竖轴侧摆的门腿和整架交叉折叠不算。'),
('six_dim_C', 'DT-穿伞孔', '穿伞孔', 'DT', 4081, '["桌面伞孔","遮阳伞插孔"]', '桌面有供伞杆穿过的贯通孔，配定位件或有用途说明。只有圆孔时先核对配件，排除理线孔和转盘轴孔。'),
('six_dim_C', 'BD-竖杆护栏', '竖杆护栏', 'BD', 4082, '["竖条床栏","栅栏床围"]', '睡位边缘由多根竖杆连接上下两道横档形成护栏。看所在位置和连接范围，只有床头装饰格栅时不选。'),
('six_dim_C', 'BD-床侧爬梯', '床侧爬梯', 'BD', 4083, '["上铺梯","床边直梯"]', '成组踏杆沿床侧或床端通向上铺，并与床架连接。单根横撑、独立收纳箱和旁置活动梯不算。'),
('six_dim_C', 'BD-床垫限位杆', '床垫限位杆', 'BD', 4084, '["床尾挡杆","床垫挡架"]', '床板边部装有高出承托面的挡杆，限制床垫滑移。看床垫与挡杆的接触位置。高床尾屏、护栏和收纳把手不算。'),
('six_dim_D', 'BD-翻转床脚', '翻转床脚', 'BD', 4085, '["折收床腿","翻折床脚"]', '床脚以铰轴连接床框，可随床体收放而转动。需有铰接特写或收展对照图。床体有翻转机构不代表床脚可折。'),
('six_dim_D', 'BD-分段铰接床板', '分段铰接床板', 'BD', 4086, '["多段活动床板","铰接床面"]', '相邻承托板在横向转轴处分段，能分别改变倾角。固定拼板和床垫车缝线不算，驱动方式须另核。'),
('six_dim_C', 'DK-图纸挡条', '图纸挡条', 'DK', 4087, '["图板止滑条","挡纸条"]', '斜工作面低端横向设置窄挡条以截住图纸或笔具。核实与倾斜板的对应关系。固定书架上的挡书条不算。'),
('six_dim_D', 'DK-伸缩套管桌腿', '伸缩套管桌腿', 'DK', 4088, '["套节升降腿","套筒式桌腿"]', '内外腿管逐节套接，沿同一轴线改变桌面高度。查伸缩行程或结构图。装饰套圈和底部调平脚不算。'),
('six_dim_C', 'DK-侧拉索', '侧拉索', 'DK', 4089, '["侧边拉索","拉绳限位"]', '台面侧缘通过受拉索带连接上方支架或柜体。应能追踪两端固定点，电源线、装饰绳与刚性铰臂不算。'),
('six_dim_D', 'DK-墙面挂轨', '墙面挂轨', 'DK', 4090, '["挂轨承托","壁轨桌架"]', '桌面托臂或框架扣挂在固定墙轨上承担桌面荷载。辨认挂轨及托臂。仅有防倾拉片、靠墙摆放或墙面铰轴不选。'),
('six_dim_C', 'FC-管线避让口', '管线避让口', 'FC', 4091, '["管道缺口","水管避让槽"]', '柜背、底板或抽屉后侧有按管道位置裁出的缺口。确认管道走向，普通通风孔、理线孔和缺失背板不算。'),
('six_dim_B', 'FC-电器嵌入格', '电器嵌入格', 'FC', 4092, '["电器安装腔","嵌入式电器位"]', '柜面留有与设备外廓匹配的安装腔和固定界面。查安装图或设备实装图。开放层板上摆了电器不算嵌入。'),
('six_dim_B', 'FC-抽取式收纳盒', '抽取式收纳盒', 'FC', 4093, '["可抽取箱格","活动收纳箱"]', '独立盒体嵌在格架中，可整体抽出带走。核对箱体可完全取下。与导轨固定的抽屉及摆拍篮子不算。'),
('six_dim_C', 'FC-层板围栏', '层板围栏', 'FC', 4094, '["层板护杆","搁板挡杆"]', '层板边沿有高出板面的连续挡杆，防止物品滑落。区别推手、置物架侧框和仅用于加厚的封边。'),
('six_dim_D', 'FC-立柱挂接', '立柱挂接', 'FC', 4095, '["立柱挂架","挂柱层架"]', '层板托件或柜箱挂入竖向立柱的孔槽，由立柱承重。确认卡扣或挂钩入槽。侧板上的普通层板孔不算。'),
('six_dim_C', 'FC-背部交叉撑', '背部交叉撑', 'FC', 4096, '["背面拉撑","背部十字拉杆"]', '架背两条斜杆交叉并分别连接相对的框角。背板印花、侧面折叠脚和沿边走线不算。'),
('six_dim_B', 'FC-分隔插槽', '分隔插槽', 'FC', 4097, '["竖插格","分隔槽位"]', '多片立隔板形成逐个插放设备或资料的窄槽。看见插槽不能推断带电。普通宽层格和单个走线槽不算。'),
('six_dim_C', 'FC-设备绑带', '设备绑带', 'FC', 4098, '["固定束带","器材扎带"]', '带扣束带两端连接推车，横跨设备限制移动。查连接对象。用于捆扎导线的短带和独立包装带不算。'),
('six_dim_C', 'OF-理线夹', '理线夹', 'OF', 4099, '["线缆卡扣","走线夹"]', '线缆由局部卡夹扣在支架、托盘或桌缘上。整段线槽、线孔或悬垂的散线不算。先确认夹具附着位置。'),
('six_dim_C', 'OF-前缘挡条', '前缘挡条', 'OF', 4100, '["止滑挡条","托面前挡"]', '托面前方有凸起窄条，挡住书稿或设备下缘。需核对朝向和突出高度。装饰封边、软质腕垫和下方笔槽不选。'),
('six_dim_C', 'OF-铰接侧臂', '铰接侧臂', 'OF', 4101, '["侧铰臂","侧连杆"]', '侧部刚性连杆以可辨认的转轴连接活动面和支座。固定斜撑不算。未核实驱动和活动范围时不推断电动或行程。'),
('six_dim_C', 'OF-挂钩排', '挂钩排', 'OF', 4102, '["多钩挂条","排钩"]', '多个挂钩固定在同一条承载件上，形成连续挂位。零散独立挂钩或供衣架套入的横杆不算。'),
('six_dim_C', 'OF-穿线刷条', '穿线刷条', 'OF', 4103, '["穿线毛刷","出线刷条"]', '穿线开口有密排柔性刷毛，线缆穿过刷毛间隙。核实刷毛和排线用途，普通盖板或门缝密封条不算。'),
('six_dim_C', 'OF-门扇密封条', '门扇密封条', 'OF', 4104, '["门边密封条","门缝胶条"]', '门边或框槽内有沿闭合线铺设的连续弹性条。外观不能证明隔声、防火或防水等级，须查对应资料。'),
('six_dim_C', 'OF-可插拔隔板', '可插拔隔板', 'OF', 4105, '["抽插隔片","插槽分隔板"]', '隔板插入成对槽口，可完整抽出重排空间。需看空槽或拆装示意。固定隔板与普通活动层板不算。'),
('six_dim_B', 'OF-独立内胆', '独立内胆', 'OF', 4106, '["可取内盆","嵌套花盆"]', '外部花箱中有可单独取出的种植容器。仅有分色边缘或覆土时不选，须见内外两层及可分离依据。'),
('six_dim_B', 'OF-分体座壳', '分体座壳', 'OF', 4107, '["独立座壳","分隔座斗"]', '每个座位有独立壳体，座壳间有可见分界。同一块长板绘有分位线或只分坐垫不算。固定方式另核。'),
('six_dim_C', 'OF-脚踏板', '脚踏板', 'OF', 4108, '["板式踏脚","踏脚平台"]', '坐位下方设独立板件承托脚掌，宽于杆状踏脚。脚踏环、底部圆盘和普通横梁不选，调节方式另核。'),
('six_dim_D', 'MT-充放气阀', '充放气阀', 'MT', 4109, '["充气口","排气阀"]', '垫身有带封口或止回结构的充放气接口。外罩透气眼不算。阀门不能单独证明有内置泵。'),
('six_dim_C', 'MT-角部固定带', '角部固定带', 'MT', 4110, '["四角松紧带","床垫角带"]', '垫角背面有跨接相邻两侧、用于套住下层的带子。只缝在一侧的搬运提带和整包运输绑带不选。'),
('six_dim_A', 'MT-二折垫', '二折垫', 'MT', 4111, '["对折垫","两折床垫"]', '展开后有两段相连垫体，沿一条折线对折。确认折合状态或折点。两片独立摆放和单条压线不算。'),
('six_dim_D', 'PD-桌面穿孔固定', '桌面穿孔固定', 'PD', 4112, '["穿桌螺栓安装","桌板穿孔座"]', '紧固件从屏风支座穿过桌板，由桌下固定。桌边夹和只供穿线的孔不算。需见下端紧固件或安装图。'),
('six_dim_C', 'PD-吊轮组件', '吊轮组件', 'PD', 4113, '["轨内吊轮","滑动吊轮"]', '屏片上端通过吊杆连接轨内滚轮并承重。仅有顶轨或防摆导向件时不选，须核对轨道截面或吊挂件。'),
('six_dim_C', 'PD-片间密封条', '片间密封条', 'PD', 4114, '["隔断边封","竖缝密封条"]', '两相邻活动片闭合时侧缘有连续贴合的密封型材。核对接缝剖面，装饰包边不算。不能据此断定隔声性能。'),
('six_dim_C', 'MR-拼片留缝', '拼片留缝', 'MR', 4115, '["分片间隔","分片露底"]', '独立镜片之间留有可见墙体或背板的间隔。贴合拼缝、镜片磨斜边产生的亮线和镜上装饰条不算。'),
('six_dim_D', 'LT-弹簧卡扣嵌装', '弹簧卡扣嵌装', 'LT', 4116, '["弹簧夹安装","卡簧嵌装"]', '灯体两侧或周边有弹性卡脚夹住安装孔边缘。只见开孔或面环时不选。需要拆装图或侧视结构。'),
('six_dim_D', 'LT-型材灯槽', '型材灯槽', 'LT', 4117, '["灯带铝槽","线性安装槽"]', '条形光源沿长槽安装，截面有容纳光源的槽腔。仅有墙顶反光或成条光斑不能证明有槽，材质另核。'),
('six_dim_C', 'LT-万向接头', '万向接头', 'LT', 4118, '["球铰灯头","球形转向节"]', '灯头和支架之间有可向多轴转动的球形关节。只看到球形外壳或单一转轴不选，应看连接细节或调向图。'),
('six_dim_D', 'LT-地脚法兰', '地脚法兰', 'LT', 4119, '["落地法兰盘","螺栓底法兰"]', '灯杆下部的底板通过周向锚栓孔固定在基础上。核对孔位和紧固方式，配重圆盘或直接插地的尖杆不选。'),
('six_dim_B', 'LT-穿孔灯罩', '穿孔灯罩', 'LT', 4120, '["冲孔罩","孔阵灯罩"]', '罩体由连续片材构成，光从成组穿孔透出。笼状杆架、编织孔隙和投影花纹不算。'),
('six_dim_D', 'RG-网格背衬', '网格背衬', 'RG', 4121, '["网格毯底","网状底衬"]', '背面具有连续交叉的网格承托层。翻面或查剖面，区分表面几何纹和底衬。防滑能力另核。'),
('six_dim_D', 'RG-整幅胶背', '整幅胶背', 'RG', 4122, '["整片胶底","满幅胶背"]', '整张毯背面有连续胶层，覆盖主体且无拼块分界。看背面并核对背衬说明，独立拼块、零散胶点或另铺衬垫不选。'),
('six_dim_C', 'RG-拼皮接缝', '拼皮接缝', 'RG', 4123, '["皮块拼缝","拼接皮边"]', '多块皮片的真实边缘逐块缝接，背面可见接合线。印花色块和整张皮面的毛色分界不算。'),
('six_dim_D', 'RG-刮泥条', '刮泥条', 'RG', 4124, '["刮沙棱条","凸棱刮条"]', '门垫表面有多道平行突出且可接触鞋底的刮条。平面条纹、单纯压花不算，清洁效果另查资料。'),
('six_dim_B', 'CW-横向叶片', '横向叶片', 'CW', 4125, '["横百叶片","水平叶片"]', '相互平行的横向长叶片逐层覆盖窗面。核实独立叶片的边缘和间隙。帘布横纹及罗马帘折线不算。'),
('six_dim_B', 'CW-竖向叶片', '竖向叶片', 'CW', 4126, '["垂直帘片","竖百叶片"]', '独立窄长帘片由上轨并排垂下，可见片间搭接。整片打褶布、宽幅平移面板和竖条图案不选。'),
('six_dim_B', 'CW-竹条编帘面', '竹条编帘面', 'CW', 4127, '["编连竹片","竹篾编帘"]', '多根细竹片由纵向绳线编接成连续帘面。仿竹纹印花和独立翻转的百叶不选。竹材需用料资料支持。'),
('six_dim_D', 'CW-多槽并行轨道', '多槽并行轨道', 'CW', 4128, '["多通道帘轨","多槽滑轨"]', '同一轨道截面中有多个平行滑槽，分别承载帘片。查端头或截面。单槽内多个滑轮及前后分装的两根单轨不算。'),
('six_dim_C', 'CW-叶片底链', '叶片底链', 'CW', 4129, '["底部串珠链","垂帘连接链"]', '链条依次连接相邻竖帘片的底端。区分侧边操作拉珠、每片独立配重和上轨传动链。')
ON CONFLICT DO NOTHING;

WITH additions(profile, product, previous_hash, extra) AS (VALUES
('DINING_CHAIR', 'DINING_CHAIR', 'bcefe1b073d55cab3152cd8ffa300a5d', '{"B":["FS-张拉座面","FS-张拉靠背","FS-悬空靠背","FS-横档靠背","FS-环形靠背","FS-圆柱靠背","FS-条带编织座面"],"C":["FS-框架扶手","FS-单侧扶手"],"D":["FS-闭合侧框","FS-板式侧脚","FS-外撇腿","FS-腿间横撑"],"F":["FS-无填充绷面"]}'::jsonb),
('ARMCHAIR', 'ARMCHAIR', '42eb171e5ed4316693b570376e211ccc', '{"B":["FS-张拉座面","FS-张拉靠背","FS-悬空靠背","FS-横档靠背","FS-环形靠背","FS-圆柱靠背","FS-条带编织座面"],"C":["FS-框架扶手","FS-单侧扶手"],"D":["FS-闭合侧框","FS-板式侧脚","FS-外撇腿","FS-腿间横撑"],"F":["FS-无填充绷面"]}'::jsonb),
('ACCENT_CHAIR', 'ACCENT_CHAIR', '35770711c67420b2f21ad0d1c3b0e72f', '{"B":["FS-张拉座面","FS-张拉靠背","FS-悬空靠背","FS-横档靠背","FS-环形靠背","FS-圆柱靠背","FS-条带编织座面"],"C":["FS-框架扶手","FS-单侧扶手"],"D":["FS-闭合侧框","FS-板式侧脚","FS-外撇腿","FS-腿间横撑"],"F":["FS-无填充绷面"]}'::jsonb),
('OFFICE_LOUNGE_SEATING', 'LOUNGE_CHAIR', 'e6308cbcc768dc6262f025ce99b878f9', '{"B":["FS-张拉座面","FS-张拉靠背","FS-悬空靠背","FS-横档靠背","FS-环形靠背","FS-圆柱靠背","FS-条带编织座面"],"C":["FS-框架扶手","FS-单侧扶手"],"D":["FS-闭合侧框","FS-板式侧脚","FS-外撇腿","FS-腿间横撑"],"F":["FS-无填充绷面"]}'::jsonb),
('ROCKING_CHAIR', 'ROCKING_CHAIR', 'ad5d9935916b568387351a2bffa2b3b2', '{"B":["FS-张拉座面","FS-张拉靠背","FS-悬空靠背","FS-横档靠背","FS-环形靠背","FS-圆柱靠背","FS-条带编织座面"],"C":["FS-框架扶手","FS-单侧扶手"],"D":["FS-闭合侧框","FS-板式侧脚","FS-外撇腿","FS-腿间横撑"],"F":["FS-无填充绷面"]}'::jsonb),
('FOLDING_CHAIR', 'FOLDING_CHAIR', 'fde2ca1830dfac9c252bff80863930e6', '{"B":["FS-张拉座面","FS-张拉靠背","FS-悬空靠背","FS-横档靠背","FS-环形靠背","FS-圆柱靠背","FS-条带编织座面"],"C":["FS-框架扶手","FS-单侧扶手","FS-座背铰链"],"D":["FS-闭合侧框","FS-板式侧脚","FS-外撇腿","FS-腿间横撑"],"F":["FS-无填充绷面"]}'::jsonb),
('CHAIR_LOUNGER', 'CHAIR_LOUNGER', '193d5a9b0f7517e827be9f38cca36957', '{"B":["FS-张拉座面","FS-张拉靠背","FS-条带编织座面"],"C":["FS-框架扶手","FS-单侧扶手","FS-座背铰链"],"D":["FS-闭合侧框"],"F":["FS-无填充绷面"]}'::jsonb),
('SUN_LOUNGER', 'SUN_LOUNGER', '6b0b3d62258c62369e1448c43fee85b7', '{"B":["FS-张拉座面","FS-张拉靠背","FS-条带编织座面"],"C":["FS-框架扶手","FS-单侧扶手"],"D":["FS-闭合侧框"],"F":["FS-无填充绷面"]}'::jsonb),
('STOOL', 'STOOL', 'ef0da9bfaa05ac8a033cf467de5b6bbf', '{"B":["FS-张拉座面","FS-条带编织座面"],"D":["FS-闭合侧框","FS-板式侧脚","FS-外撇腿","FS-腿间横撑"],"F":["FS-无填充绷面"]}'::jsonb),
('VANITY_STOOL', 'VANITY_STOOL', 'a3c14af2eff7b091324462ea609fcda6', '{"B":["FS-张拉座面","FS-条带编织座面"],"D":["FS-闭合侧框","FS-板式侧脚","FS-外撇腿","FS-腿间横撑"],"F":["FS-无填充绷面"]}'::jsonb),
('DINING_BENCH', 'DINING_BENCH', '124a45654e3d5ec7e39f9fd7208b3e27', '{"B":["FS-张拉座面","FS-条带编织座面"],"D":["FS-闭合侧框","FS-板式侧脚","FS-外撇腿","FS-腿间横撑"],"F":["FS-无填充绷面"]}'::jsonb),
('SHOE_BENCH', 'SHOE_BENCH', 'd0639700b4d53da5ce4acd9ba1706c67', '{"B":["FS-张拉座面","FS-条带编织座面"],"D":["FS-闭合侧框","FS-板式侧脚","FS-外撇腿","FS-腿间横撑","FS-箱体承托"],"F":["FS-无填充绷面"]}'::jsonb),
('OFFICE_LOUNGE_SEATING', 'BENCH', 'a806a8fee0a359521fd4f130259a4050', '{"B":["FS-张拉座面","FS-条带编织座面"],"D":["FS-闭合侧框","FS-板式侧脚","FS-外撇腿","FS-腿间横撑","FS-箱体承托"],"F":["FS-无填充绷面"]}'::jsonb),
('OFFICE_LOUNGE_SEATING', 'BAR_CHAIR', '008cc8578b04a972c00eb4133f9ee0ce', '{"B":["BS-悬空靠背","BS-横档靠背","BS-张拉座面"],"D":["BS-外撇腿","BS-闭合侧框"],"C":["BS-侧向踏杆","BS-独立脚踏板"]}'::jsonb),
('COUNTER_STOOL', 'COUNTER_STOOL', '23e3a7e4e0cb7bb154ef1a843d94ad97', '{"B":["BS-悬空靠背","BS-横档靠背","BS-张拉座面"],"D":["BS-外撇腿","BS-闭合侧框"],"C":["BS-侧向踏杆","BS-独立脚踏板"]}'::jsonb),
('ADJUSTABLE_STOOL', 'ADJUSTABLE_STOOL', '2221f5ac0ad14f44bc3dca294c77c4e5', '{"B":["BS-悬空靠背","BS-横档靠背","BS-张拉座面"],"D":["BS-外撇腿","BS-闭合侧框"],"C":["BS-侧向踏杆","BS-独立脚踏板"]}'::jsonb),
('OFFICE_LOUNGE_SEATING', 'BAR_STOOL', '262bca2cc67152f9f83d3f16517ea1e3', '{"B":["BS-张拉座面"],"D":["BS-外撇腿","BS-闭合侧框"],"C":["BS-侧向踏杆"]}'::jsonb),
('BACKLESS_STOOL', 'BACKLESS_STOOL', '672aa39c0a51e4b730afc5fac1cf1e5c', '{"B":["BS-张拉座面"],"D":["BS-外撇腿","BS-闭合侧框"],"C":["BS-侧向踏杆","BS-独立脚踏板"]}'::jsonb),
('DINING_TABLE', 'DINING_TABLE', 'f7e22d3166190e635fefe0d292d50103', '{"D":["DT-双侧板脚","DT-开孔板脚","DT-弧板桌脚","DT-双柱底座","DT-三脚底座"],"C":["DT-下斜切边","DT-穿伞孔"],"B":["DT-条板台面"]}'::jsonb),
('EXTENDABLE_DINING_TABLE', 'EXTENDABLE_DINING_TABLE', 'd98e746cffbd8307446567f36b6c53e1', '{"D":["DT-双侧板脚","DT-开孔板脚","DT-弧板桌脚","DT-双柱底座","DT-三脚底座"],"C":["DT-下斜切边"],"B":["DT-条板台面"]}'::jsonb),
('ROUND_DINING_TABLE', 'ROUND_DINING_TABLE', '4af171a50d92e4d146650567d1e34fb0', '{"D":["DT-双侧板脚","DT-开孔板脚","DT-弧板桌脚","DT-双柱底座","DT-三脚底座"],"C":["DT-下斜切边","DT-穿伞孔"]}'::jsonb),
('COLLABORATION_TABLE', 'BAR_TABLE', '9a96dbc01d80efa0933fb2eaa1c63a2b', '{"D":["DT-双侧板脚","DT-开孔板脚","DT-弧板桌脚","DT-双柱底座","DT-三脚底座"],"C":["DT-下斜切边"],"B":["DT-悬挑台面"]}'::jsonb),
('BANQUET_TABLE', 'BANQUET_TABLE', 'd01f60492dc20112994114ebda18b9bc', '{"B":["DT-条板台面"],"D":["DT-翻转支腿"]}'::jsonb),
('COLLABORATION_TABLE', 'COFFEE_TABLE', '8e1368643fffbe7d2e2c0fe810a1bfc0', '{"D":["TB-双侧板脚","TB-弧板桌脚","TB-三脚底座"],"C":["TB-下斜切边"],"B":["TB-可掀盖几面"]}'::jsonb),
('COLLABORATION_TABLE', 'SIDE_TABLE', '669536b2a76f31d68e83c39047b594af', '{"D":["TB-双侧板脚","TB-弧板桌脚","TB-三脚底座"],"C":["TB-下斜切边"],"A":["TB-沙漏形几"]}'::jsonb),
('END_TABLE', 'END_TABLE', '9fd153c458d41d9af8bc83885dfc0a18', '{"D":["TB-双侧板脚","TB-弧板桌脚","TB-三脚底座"],"C":["TB-下斜切边"],"B":["TB-可掀盖几面"]}'::jsonb),
('CONSOLE_TABLE', 'CONSOLE_TABLE', 'e315f2df390818f3b04eb12c8a84cdf3', '{"D":["TB-双侧板脚","TB-弧板桌脚","TB-三脚底座"],"C":["TB-下斜切边"]}'::jsonb),
('NESTING_TABLE', 'NESTING_TABLE', '9e34531c42e8f3f5b0542c1ed666a72a', '{"D":["TB-弧板桌脚","TB-三脚底座"],"C":["TB-下斜切边"]}'::jsonb),
('C_TABLE', 'C_TABLE', 'c7ad62b4f1966168e403f3da023f14c8', '{"D":["TB-弧板桌脚","TB-三脚底座"],"C":["TB-下斜切边"]}'::jsonb),
('PEDESTAL_TABLE', 'PEDESTAL_TABLE', 'ec32e9f3fcd0420f5da2c3908b0736be', '{"D":["TB-弧板桌脚","TB-三脚底座"],"C":["TB-下斜切边"],"A":["TB-沙漏形几"]}'::jsonb),
('OFFICE_SOFA', 'STRAIGHT_SOFA', 'd555bc2cef3f8fc5fae041c7dc25c0b0', '{"B":["SF-座背一体","SF-悬空靠背"],"C":["SF-单侧扶手","SF-扶手储物格"],"F":["SF-滚边装饰"]}'::jsonb),
('OFFICE_SOFA', 'SINGLE_SOFA', '6c3d0fa8e8279f9db827d0654a7ee8ff', '{"B":["SF-座背一体","SF-悬空靠背"],"C":["SF-单侧扶手","SF-扶手储物格"],"F":["SF-滚边装饰"]}'::jsonb),
('OFFICE_SOFA', 'MODULAR_SOFA', '5754f786013c6090bd2c423c0826b2dd', '{"B":["SF-座背一体","SF-悬空靠背"],"C":["SF-单侧扶手","SF-扶手储物格"],"D":["SF-跨模块长梁","SF-连续地台"],"F":["SF-滚边装饰"]}'::jsonb),
('OFFICE_SOFA', 'SECTIONAL_SOFA', 'e73f14a7c2c3f6989acc82472affdece', '{"B":["SF-座背一体","SF-悬空靠背"],"C":["SF-单侧扶手","SF-扶手储物格"],"D":["SF-跨模块长梁"],"F":["SF-滚边装饰"]}'::jsonb),
('CHAISE_SOFA', 'CHAISE_SOFA', 'c94db36b77c692e693eba998ab139323', '{"B":["SF-座背一体","SF-悬空靠背"],"C":["SF-单侧扶手","SF-扶手储物格"],"D":["SF-跨模块长梁"],"F":["SF-滚边装饰"]}'::jsonb),
('CURVED_SOFA', 'CURVED_SOFA', 'aa4658ae8db4501b8f6e222f207342d5', '{"B":["SF-座背一体","SF-悬空靠背"],"C":["SF-单侧扶手","SF-扶手储物格"],"D":["SF-跨模块长梁"],"F":["SF-滚边装饰"]}'::jsonb),
('LOVESEAT', 'LOVESEAT', '83c1d3d29602d690f296586c74cf0aa7', '{"B":["SF-座背一体","SF-悬空靠背"],"C":["SF-单侧扶手","SF-扶手储物格"],"F":["SF-滚边装饰"]}'::jsonb),
('SOFA_BED', 'SOFA_BED', '208fb3c9391ea50561b815d2fc8528e1', '{"B":["SF-座背一体","SF-悬空靠背"],"C":["SF-单侧扶手","SF-扶手储物格"],"F":["SF-滚边装饰"]}'::jsonb),
('RECLINER_SOFA', 'RECLINER_SOFA', '90e46c78e3319fb55217b8abd54b143a', '{"B":["SF-座背一体","SF-悬空靠背"],"C":["SF-单侧扶手","SF-扶手储物格"],"F":["SF-滚边装饰"]}'::jsonb),
('UPHOLSTERED_BED', 'UPHOLSTERED_BED', 'fa24879325e1e532bc631bb1cc006502', '{"B":["BD-横档床头","BD-翼板床头","BD-悬挂靠垫床头"],"D":["BD-中梁支撑","BD-整板床基"]}'::jsonb),
('PLATFORM_BED', 'PLATFORM_BED', '76a1795aa1dd6972b0d0751b1b9b5687', '{"B":["BD-横档床头","BD-翼板床头","BD-悬挂靠垫床头"],"D":["BD-中梁支撑","BD-整板床基"]}'::jsonb),
('STORAGE_BED', 'STORAGE_BED', 'f3806b951f4c6ab68ec16f43d9683c00', '{"B":["BD-横档床头","BD-翼板床头","BD-悬挂靠垫床头"],"D":["BD-中梁支撑","BD-整板床基"]}'::jsonb),
('CANOPY_BED', 'CANOPY_BED', '8846166651c59601bb98fc8b1ea0af92', '{"B":["BD-横档床头","BD-翼板床头","BD-悬挂靠垫床头"],"D":["BD-中梁支撑","BD-整板床基"]}'::jsonb),
('KIDS_BED', 'KIDS_BED', '333ba2d12432fe3f2b950883c71c3d1f', '{"B":["BD-横档床头","BD-翼板床头","BD-悬挂靠垫床头"],"D":["BD-中梁支撑","BD-整板床基"],"C":["BD-竖杆护栏","BD-床侧爬梯"]}'::jsonb),
('DAY_BED', 'DAY_BED', '9dffed428e934547f13c6e07c89ef614', '{"B":["BD-横档床头","BD-翼板床头","BD-悬挂靠垫床头"],"D":["BD-中梁支撑","BD-整板床基"]}'::jsonb),
('TRUNDLE_BED', 'TRUNDLE_BED', 'd21f1041ae4b5bf9020dad3af17fdfda', '{"B":["BD-横档床头","BD-翼板床头","BD-悬挂靠垫床头"],"D":["BD-中梁支撑","BD-整板床基","BD-翻转床脚"]}'::jsonb),
('WARDROBE', 'WARDROBE', 'dbb7df376dfd5d1197335e8235004516', '{"B":["FC-框芯门","FC-镜面门","FC-侧向折叠门"],"C":["FC-挖孔拉手"],"D":["FC-侧板落地"],"F":["FC-升降挂衣杆","FC-下拉吊篮"]}'::jsonb),
('LINEN_CABINET', 'LINEN_CABINET', 'ab40c80b674a52ca7f089f6d4eaca1c6', '{"B":["FC-框芯门","FC-镜面门","FC-侧向折叠门"],"C":["FC-挖孔拉手"],"D":["FC-侧板落地"],"F":["FC-升降挂衣杆"]}'::jsonb),
('MIRRORED_STORAGE_CABINET', 'MIRRORED_STORAGE_CABINET', '360d7ce2577f234e79c45ea22b60bb66', '{"B":["FC-框芯门","FC-镜面门","FC-侧向折叠门"],"C":["FC-挖孔拉手"],"D":["FC-侧板落地"]}'::jsonb),
('DRESSER', 'DRESSER', '9727c87322edeecbd4ee901917c1348f', '{"B":["FC-框芯门","FC-镜面门","FC-侧向折叠门"],"C":["FC-挖孔拉手"],"D":["FC-侧板落地"]}'::jsonb),
('CREDENZA', 'CREDENZA', '2d26b77e334fcbed824935ebf0bcf179', '{"B":["FC-框芯门","FC-镜面门","FC-侧向折叠门"],"C":["FC-挖孔拉手"],"D":["FC-侧板落地"]}'::jsonb),
('SIDEBOARD', 'SIDEBOARD', '4497d310e399695e12da62f273fe31df', '{"B":["FC-框芯门","FC-镜面门","FC-侧向折叠门"],"C":["FC-挖孔拉手"],"D":["FC-侧板落地"]}'::jsonb),
('ENTRY_CABINET', 'ENTRY_CABINET', 'd87a6cf7540a8d9493912d886e11e8d3', '{"B":["FC-框芯门","FC-镜面门","FC-侧向折叠门"],"C":["FC-挖孔拉手"],"D":["FC-侧板落地"],"F":["FC-下翻鞋斗"]}'::jsonb),
('TV_STAND', 'TV_STAND', '5c24dc40d79873f559ac9eb3ae74b59d', '{"B":["FC-框芯门","FC-镜面门","FC-侧向折叠门"],"C":["FC-挖孔拉手"],"D":["FC-侧板落地"]}'::jsonb),
('SHOE_CABINET', 'SHOE_CABINET', 'd6f9c6bc7088f5e076f0b8a5da5f25aa', '{"B":["FC-框芯门","FC-镜面门","FC-侧向折叠门"],"C":["FC-挖孔拉手"],"D":["FC-侧板落地"],"F":["FC-下翻鞋斗"]}'::jsonb),
('NIGHTSTAND', 'NIGHTSTAND', '88294cae8501bde90f7ee7fe62c5c0c0', '{"B":["FC-框芯门","FC-镜面门","FC-侧向折叠门"],"C":["FC-挖孔拉手"],"D":["FC-侧板落地"]}'::jsonb),
('OFFICE_BOOKCASE', 'DISPLAY_CABINET', 'cbd4e8262a68b897970a69f23c519a4a', '{"B":["FC-框芯门","FC-侧向折叠门"],"C":["FC-挖孔拉手"],"D":["FC-侧板落地"]}'::jsonb),
('BOOKCASE', 'BOOKCASE', 'dc445cc7b3a6a43fff8608a590b30ade', '{"B":["FC-框芯门","FC-侧向折叠门"],"C":["FC-挖孔拉手","FC-背部交叉撑"],"D":["FC-侧板落地","FC-立柱挂接"]}'::jsonb),
('WINE_CABINET', 'WINE_CABINET', '6030330cf08fe8b5dab2a0be74dbf855', '{"B":["FC-框芯门","FC-侧向折叠门"],"C":["FC-挖孔拉手"],"D":["FC-侧板落地"]}'::jsonb),
('KITCHEN_WALL_UNIT', 'KITCHEN_WALL_UNIT', '69d3990db1ca4293451a880432270ff6', '{"F":["FC-下拉吊篮"],"B":["FC-电器嵌入格"],"C":["FC-层板围栏"]}'::jsonb),
('APPLIANCE_TALL_UNIT', 'APPLIANCE_TALL_UNIT', 'c36297de2d2376de08617fcae19436e8', '{"F":["FC-下拉吊篮"],"C":["FC-管线避让口"],"B":["FC-电器嵌入格"]}'::jsonb),
('WRITING_DESK', 'WRITING_DESK', '9276cd2ea5b706f7f930721d5d8121a5', '{"B":["DK-前缘内凹桌面"],"C":["DK-抽拉副台面"],"D":["DK-交叉腿架","DK-三角支架"]}'::jsonb),
('COMPUTER_DESK', 'COMPUTER_DESK', '44f5f95455d3c5f32d06a8a744620bdf', '{"B":["DK-前缘内凹桌面"],"C":["DK-抽拉副台面"],"D":["DK-交叉腿架","DK-三角支架"]}'::jsonb),
('DRESSING_TABLE', 'DRESSING_TABLE', '61c7063c1868a9b36072cdf8961d2b90', '{"B":["DK-前缘内凹桌面"],"C":["DK-抽拉副台面"],"D":["DK-交叉腿架","DK-三角支架"]}'::jsonb),
('KIDS_STUDY_DESK', 'KIDS_STUDY_DESK', '4132522e7f5f1b03358698a08d8c5c78', '{"B":["DK-前缘内凹桌面"],"C":["DK-抽拉副台面","DK-图纸挡条"],"D":["DK-交叉腿架","DK-三角支架","DK-伸缩套管桌腿"]}'::jsonb),
('CORNER_DESK', 'CORNER_DESK', '99a1f0bd4131c46774f148205e08dd0e', '{"B":["DK-前缘内凹桌面"],"C":["DK-抽拉副台面"],"D":["DK-交叉腿架","DK-三角支架"]}'::jsonb),
('GAMING_DESK', 'GAMING_DESK', 'b3acf1b7b6ee0128ac07ed016dea608c', '{"B":["DK-前缘内凹桌面"],"C":["DK-抽拉副台面"],"D":["DK-交叉腿架","DK-三角支架"]}'::jsonb),
('TASK_CHAIR', 'TASK_CHAIR', 'b795530a15a79000babe54c32e1e4c8a', '{"B":["OF-张拉网座"],"C":["OF-座背连接架"]}'::jsonb),
('EXECUTIVE_CHAIR', 'EXECUTIVE_CHAIR', '475f1fa07a264dbcafe609dd6115b524', '{"B":["OF-张拉网座"],"C":["OF-座背连接架"]}'::jsonb),
('GUEST_CHAIR', 'GUEST_CHAIR', '28cf85a881f1749715dba571e3b3d2d8', '{"B":["OF-张拉网座"],"C":["OF-座背连接架"]}'::jsonb),
('GUEST_CHAIR', 'MEETING_CHAIR', '0e677404e00d3ca20a04afd3f5973238', '{"B":["OF-张拉网座"],"C":["OF-座背连接架"]}'::jsonb),
('GUEST_CHAIR', 'TRAINING_CHAIR', 'f9cd02ca745733f4a7eec02073dcf6a8', '{"B":["OF-张拉网座"],"C":["OF-座背连接架"]}'::jsonb),
('CONFERENCE_TABLE', 'CONFERENCE_TABLE', '0499dbf7e3a79159592d74d89d5267d1', '{"D":["OF-双柱底座","OF-斜撑桌架"]}'::jsonb),
('HUDDLE_TABLE', 'HUDDLE_TABLE', 'cc5462452f017bdc408b1f4893ea4d80', '{"D":["OF-双柱底座","OF-斜撑桌架"]}'::jsonb),
('TRAINING_TABLE', 'TRAINING_TABLE', '6eab41ec910c4445e294e44601be73be', '{"D":["OF-双柱底座","OF-斜撑桌架"]}'::jsonb),
('STAFF_DESK', 'STAFF_DESK', '1299016afb4095345e96ee0c6e252789', '{"D":["OF-斜撑桌架"]}'::jsonb),
('EXECUTIVE_DESK', 'EXECUTIVE_DESK', 'b0b0ab24e9148c04b11c751810cb8287', '{"D":["OF-斜撑桌架"]}'::jsonb),
('EXECUTIVE_DESK', 'MANAGER_DESK', '2a9e3ff2b0e1b304395ec4e5e0392cb9', '{"D":["OF-斜撑桌架"]}'::jsonb),
('WORKSTATION', 'WORKSTATION', '685898f00014bfc43a8f1d0c7abd1900', '{"D":["OF-斜撑桌架"]}'::jsonb),
('FOAM_MATTRESS', 'FOAM_MATTRESS', '26cbc3e0f137bd7b084158f6b61c8af1', '{"D":["MT-侧围透气孔"],"C":["MT-凹入式接边"]}'::jsonb),
('HYBRID_MATTRESS', 'HYBRID_MATTRESS', '5546ba6a79794fbf89af443bf8ae820d', '{"D":["MT-侧围透气孔"],"C":["MT-凹入式接边"]}'::jsonb),
('LATEX_MATTRESS', 'LATEX_MATTRESS', '6e212f64dc603af5aa9cdb64bab3bd6e', '{"D":["MT-侧围透气孔"],"C":["MT-凹入式接边"]}'::jsonb),
('SPRING_MATTRESS', 'SPRING_MATTRESS', 'e1874872981442794e40d1be6249799f', '{"D":["MT-侧围透气孔"],"C":["MT-凹入式接边"]}'::jsonb),
('FIBER_CORE_MATTRESS', 'FIBER_CORE_MATTRESS', '6ffbfdb98b6084d6ae176bc362cd5203', '{"D":["MT-侧围透气孔"],"C":["MT-凹入式接边"]}'::jsonb),
('KIDS_MATTRESS', 'KIDS_MATTRESS', '88b3ba43cb4a4e0845ccc26727098529', '{"D":["MT-侧围透气孔"],"C":["MT-凹入式接边"]}'::jsonb),
('SPLIT_MATTRESS', 'SPLIT_MATTRESS', 'ec76b6879b1caa3a442fb8250453871d', '{"D":["MT-侧围透气孔"],"C":["MT-凹入式接边"]}'::jsonb),
('FLOOR_PARTITION', 'FIXED_SCREEN', 'efbbca73d761fa7d6d2172328cfb9698', '{"B":["PD-穿孔屏面","PD-上透下实屏面"]}'::jsonb),
('FLOOR_PARTITION', 'MOBILE_SCREEN', '6cd7acaf860d119379360795130531ba', '{"B":["PD-穿孔屏面","PD-上透下实屏面"]}'::jsonb),
('FLOOR_PARTITION', 'FOLDING_SCREEN', 'd5fa2be52336e55a74f709c9b930131e', '{"B":["PD-穿孔屏面","PD-上透下实屏面"]}'::jsonb),
('FLOOR_PARTITION', 'ACOUSTIC_PARTITION', '66a3e499b4437c72c3669af0b7476334', '{"B":["PD-穿孔屏面","PD-上透下实屏面"],"C":["PD-片间密封条"]}'::jsonb),
('ROOM_DIVIDER', 'ROOM_DIVIDER', 'e1a8435f5d34ed33d5fb7f2183118d60', '{"B":["PD-穿孔屏面","PD-上透下实屏面"]}'::jsonb),
('GRILLE_PARTITION', 'GRILLE_PARTITION', 'c345b11dfd1beca52ac688dff77609d0', '{"B":["PD-穿孔屏面","PD-上透下实屏面"]}'::jsonb),
('PENDANT_LIGHT', 'PENDANT_LIGHT', '039b08231b08c37f4ba23f649fe6b13d', '{"B":["LT-双层灯罩","LT-穿孔灯罩"]}'::jsonb),
('CHANDELIER', 'CHANDELIER', '0b5b0b0530d1868ed55505c688d7dd26', '{"B":["LT-双层灯罩","LT-穿孔灯罩"]}'::jsonb),
('CEILING_LIGHT', 'CEILING_LIGHT', '7554af09b095b80b2bcb9e447c7a35d3', '{"B":["LT-双层灯罩","LT-穿孔灯罩"]}'::jsonb),
('TABLE_LAMP', 'TABLE_LAMP', 'de704b677fdbcbec2286d8f756601947', '{"B":["LT-双层灯罩","LT-穿孔灯罩"],"C":["LT-剪叉灯臂","LT-万向接头"]}'::jsonb),
('FLOOR_LAMP', 'FLOOR_LAMP', 'e786f5d9da95ee8c35147ce65fdbe165', '{"B":["LT-双层灯罩","LT-穿孔灯罩"],"C":["LT-剪叉灯臂"]}'::jsonb),
('WALL_LIGHT', 'WALL_LIGHT', '9399002b15aadba538f2d39b90f876e7', '{"B":["LT-双层灯罩","LT-穿孔灯罩"],"C":["LT-剪叉灯臂","LT-万向接头"]}'::jsonb),
('CLAMP_LIGHT', 'CLAMP_LIGHT', '7397133c9cecaf6b59bd25b5198eb4ed', '{"C":["LT-剪叉灯臂"]}'::jsonb),
('DECORATIVE_MIRROR', 'DECORATIVE_MIRROR', '5f4f2fbfecaa0f09909e709031da48b2', '{"B":["MR-悬浮镜框"],"C":["MR-磨砂透光带","MR-拼片留缝"]}'::jsonb),
('WALL_MIRROR', 'WALL_MIRROR', 'a9399de10b018d7dd558e3a6e5ce0b8b', '{"B":["MR-悬浮镜框"],"C":["MR-磨砂透光带"]}'::jsonb),
('FLOOR_MIRROR', 'FLOOR_MIRROR', '3a8a42eea87ca5aef94b9eb28c56b3ed', '{"B":["MR-悬浮镜框"],"C":["MR-磨砂透光带"]}'::jsonb),
('LIGHTED_MIRROR', 'LIGHTED_MIRROR', '161867179d2afa4dab9d9751a25a0767', '{"B":["MR-悬浮镜框"],"C":["MR-磨砂透光带"]}'::jsonb),
('TABLE_MIRROR', 'TABLE_MIRROR', '31f6a00ddc38331fdab9660f23aca6a2', '{"B":["MR-悬浮镜框"],"C":["MR-磨砂透光带"]}'::jsonb),
('VANITY_MIRROR', 'VANITY_MIRROR', 'a3a16bc689129ad1f0deaff7c0d4091f', '{"B":["MR-悬浮镜框"],"C":["MR-磨砂透光带"]}'::jsonb),
('PIVOT_WALL_MIRROR', 'PIVOT_WALL_MIRROR', 'b45e82bf54bf92345d6c2f0d9121930b', '{"B":["MR-悬浮镜框"],"C":["MR-磨砂透光带"]}'::jsonb),
('AREA_RUG', 'AREA_RUG', '5a39a6774c3caa6044244622f0f3b7ac', '{"C":["RG-内折收边"],"D":["RG-点状背衬","RG-整幅胶背"]}'::jsonb),
('RUNNER_RUG', 'RUNNER_RUG', '92d69f598fd7430a00c1f66776615859', '{"C":["RG-内折收边"],"D":["RG-点状背衬","RG-整幅胶背"]}'::jsonb),
('IRREGULAR_RUG', 'IRREGULAR_RUG', 'de8622aaa64b8c3cf295754af956e4b9', '{"C":["RG-内折收边"],"D":["RG-点状背衬","RG-整幅胶背"]}'::jsonb),
('ROUND_RUG', 'ROUND_RUG', '0c1879c1a47cc52687132681f116448a', '{"C":["RG-内折收边"],"D":["RG-点状背衬","RG-整幅胶背"]}'::jsonb),
('OUTDOOR_RUG', 'OUTDOOR_RUG', '4a4817cafcc69087b9a48107836978cc', '{"C":["RG-内折收边"],"D":["RG-点状背衬","RG-整幅胶背"]}'::jsonb),
('DRAPE_CURTAIN', 'DRAPE_CURTAIN', '9a9b1b0ae7c81caec4cde4aeda121e8d', '{"B":["CW-吊袢帘头"]}'::jsonb),
('SHEER_CURTAIN', 'SHEER_CURTAIN', '9957a5b175374149c1dbbf020ce4648d', '{"B":["CW-吊袢帘头"]}'::jsonb),
('ROLLER_BLIND', 'ROLLER_BLIND', '9e5ae97f5ff90721db31e2aff31ec819', '{"B":["CW-底部配重杆"]}'::jsonb),
('ROMAN_SHADE', 'ROMAN_SHADE', '9bbba8e5c36e3b89d2caf0ce81ccc9df', '{"B":["CW-底部配重杆"]}'::jsonb),
('ZEBRA_BLIND', 'ZEBRA_BLIND', '19d2cd02ba0a3053774ebe66c6c91a57', '{"B":["CW-底部配重杆"]}'::jsonb),
('CELLULAR_SHADE', 'CELLULAR_SHADE', 'a09fc968c4ffd43f584dc94037827d3b', '{"B":["CW-底部配重杆"]}'::jsonb),
('HANGING_CHAIR', 'HANGING_CHAIR', 'c5dab4307feb14cfb2112a350f9698aa', '{"D":["FS-单点悬挂"]}'::jsonb),
('HIGH_CHAIR', 'HIGH_CHAIR', 'eb0f91c4b61970f3bbeabffc159bbe9d', '{"C":["FS-分腿挡杆"]}'::jsonb),
('FLOOR_CHAIR', 'FLOOR_CHAIR', 'a9ac90da142292ca81de7c1342748222', '{"C":["FS-座背铰链"],"D":["FS-软体直接落地"]}'::jsonb),
('POUF', 'POUF', '915edbb7450697ea49640359764a5015', '{"D":["FS-软体直接落地"]}'::jsonb),
('OTTOMAN', 'OTTOMAN', 'fa933d8b56fcf2dc5e64b8c5bb473189', '{"D":["FS-软体直接落地","FS-箱体承托"]}'::jsonb),
('WINDOW_BENCH', 'WINDOW_BENCH', 'ee9788487f0797c7ab13701bee78e4b7', '{"D":["FS-箱体承托"]}'::jsonb),
('DRAFTING_STOOL', 'BAR_STOOL', 'a074cbcdaa0f173e75cdbcb6e617f51e', '{"C":["BS-独立脚踏板"]}'::jsonb),
('BACK_TO_BACK_SOFA', 'BACK_TO_BACK_SOFA', '1ff1dd112c34a2810ff61616f3fc0fae', '{"D":["SF-连续地台"]}'::jsonb),
('OFFICE_SOFA', 'LOUNGE_BOOTH', '142fcb639e30a2076d0bda28c7f4b162', '{"D":["SF-连续地台"]}'::jsonb),
('DRUM_TABLE', 'DRUM_TABLE', '1d839d8e24ad24d797e489702c4d27a6', '{"A":["TB-沙漏形几"],"B":["TB-可掀盖几面"]}'::jsonb),
('KITCHEN_ISLAND_TABLE', 'KITCHEN_ISLAND_TABLE', 'd3a8253f71e9a48088118e38177bb90a', '{"B":["DT-悬挑台面"]}'::jsonb),
('WALL_FOLD_DINING_TABLE', 'WALL_FOLD_DINING_TABLE', 'baafa8225d8bec17ebbd6d59de781092', '{"D":["DT-翻转支腿"]}'::jsonb),
('INTEGRATED_CAFE_SET', 'PICNIC_TABLE_SET', '8862872963228ad04a33fb09fbf753f1', '{"D":["DT-翻转支腿"],"C":["DT-穿伞孔"]}'::jsonb),
('CRIB', 'CRIB', 'a0b63b18a9e4dfe44de3a73d260ded38', '{"C":["BD-竖杆护栏"]}'::jsonb),
('BUNK_BED', 'BUNK_BED', '46a4f4b1a7bb70c8220d997d0c0afa7e', '{"C":["BD-竖杆护栏","BD-床侧爬梯"]}'::jsonb),
('LOFT_BED', 'LOFT_BED', '710b9c61bff62e9f5716eef74a687f29', '{"C":["BD-竖杆护栏","BD-床侧爬梯"]}'::jsonb),
('ADJUSTABLE_BED', 'ADJUSTABLE_BED', '481c6b62fc4535fe19341fb8a95e6f10', '{"C":["BD-床垫限位杆"],"D":["BD-分段铰接床板"]}'::jsonb),
('MURPHY_BED', 'MURPHY_BED', '3ffa9e0a36a72514d9bd8c61d3ae7bcd', '{"C":["BD-床垫限位杆"],"D":["BD-翻转床脚"]}'::jsonb),
('DIVAN_BASE', 'DIVAN_BASE', 'fd1b04d71c64d556ef84370798f835dd', '{"C":["BD-床垫限位杆"]}'::jsonb),
('DRAFTING_TABLE', 'DRAFTING_TABLE', 'ce26c205a5adb596d0d21024a3554bfc', '{"C":["DK-图纸挡条"],"D":["DK-伸缩套管桌腿"]}'::jsonb),
('HOME_SIT_STAND_DESK', 'HOME_SIT_STAND_DESK', 'c4a5b91c68bfc677d5e3aa99bf7813ee', '{"D":["DK-伸缩套管桌腿"]}'::jsonb),
('SECRETARY_DESK', 'SECRETARY_DESK', 'ebee163aec729655474cf6c576008742', '{"C":["DK-侧拉索"]}'::jsonb),
('WALL_DESK', 'WALL_DESK', '27832a9ebdfa92a993315705d12a8c03', '{"C":["DK-侧拉索"],"D":["DK-墙面挂轨"]}'::jsonb),
('LADDER_DESK', 'LADDER_DESK', '9e2f4a867d69d01a4c17c12ffd1e9e59', '{"C":["DK-侧拉索"],"D":["DK-墙面挂轨"]}'::jsonb),
('BATHROOM_VANITY', 'BATHROOM_VANITY', '67171918b91598a2f1c7251c93346d17', '{"C":["FC-管线避让口"]}'::jsonb),
('KITCHEN_BASE_UNIT', 'KITCHEN_BASE_UNIT', '121cb776a8784c2f4357a27b481d82fe', '{"C":["FC-管线避让口"],"B":["FC-电器嵌入格"]}'::jsonb),
('KIDS_STORAGE_CABINET', 'KIDS_STORAGE_CABINET', 'a9d588732df0eab1a6791dbdd5bb98d3', '{"B":["FC-抽取式收纳盒"]}'::jsonb),
('MODULAR_STORAGE_SYSTEM', 'MODULAR_STORAGE_SYSTEM', '9de801524d9f9a5df8cf612dd7a154c1', '{"B":["FC-抽取式收纳盒"],"C":["FC-层板围栏","FC-背部交叉撑"],"D":["FC-立柱挂接"]}'::jsonb),
('ARCHIVE_SHELVING', 'OPEN_SHELVING_UNIT', 'ae7ea60ebef845eea2b23d1bb7397a30', '{"B":["FC-抽取式收纳盒"],"C":["FC-层板围栏","FC-背部交叉撑"],"D":["FC-立柱挂接"]}'::jsonb),
('SERVICE_CART', 'MOBILE_CART', '778769547e9604ecac15419a321e98f7', '{"B":["FC-抽取式收纳盒"],"C":["FC-层板围栏"]}'::jsonb),
('CHARGING_STORAGE', 'MOBILE_CART', 'd679fd3f47351250129058fbe574c598', '{"B":["FC-分隔插槽"]}'::jsonb),
('MAIL_STORAGE', 'OPEN_SHELVING_UNIT', '13993314b933174b7ca04283bb212d1e', '{"B":["FC-分隔插槽"]}'::jsonb),
('MEDIA_CART', 'MOBILE_CART', 'cd4615db7991eea3b4095ca7ab9e2e77', '{"C":["FC-设备绑带"]}'::jsonb),
('DESK_ATTACHMENT', 'MONITOR_MOUNT', '1341ad125c82b05662ab70f0ecb3f53b', '{"C":["OF-理线夹"]}'::jsonb),
('DESK_ATTACHMENT', 'DEVICE_HOLDER', 'f11b4376bb6bec73b1236976b990f59d', '{"C":["OF-理线夹","OF-前缘挡条"]}'::jsonb),
('DESK_ATTACHMENT', 'DESK_POWER_CABLE', '4f10c79e753dc7ce68a10e3a86de9520', '{"C":["OF-理线夹"]}'::jsonb),
('DESK_ATTACHMENT', 'KEYBOARD_TRAY', 'f5927fe4fc152c6cfb0592e0e476c2ec', '{"C":["OF-理线夹","OF-铰接侧臂"]}'::jsonb),
('HEIGHT_ADJUSTABLE_DESK', 'HEIGHT_ADJUSTABLE_DESK', '54205f713021f42ca8d77ccdc47943eb', '{"C":["OF-理线夹"]}'::jsonb),
('MEDIA_CART', 'MEDIA_CART', '7bbe72876c0e593ba08bb3aac001e164', '{"C":["OF-理线夹"]}'::jsonb),
('COLLABORATION_BOARD', 'LECTERN', '1b1c152f1478a6300642373543821247', '{"C":["OF-前缘挡条"]}'::jsonb),
('DESK_ATTACHMENT', 'DESK_CONVERTER', '59accfc94df25934d280a5c5431a1c05', '{"C":["OF-前缘挡条","OF-铰接侧臂"]}'::jsonb),
('DESK_ATTACHMENT', 'MONITOR_RISER', '65273c59ab763093f77da17245b06266', '{"C":["OF-前缘挡条"]}'::jsonb),
('COLLABORATION_BOARD', 'COLLABORATION_BOARD', 'b8d300fe8e8a443858c08031c719ecdd', '{"C":["OF-铰接侧臂"]}'::jsonb),
('OFFICE_COAT_STAND', 'OFFICE_COAT_STAND', 'c10e8a2d6381534689792a1f895e004e', '{"C":["OF-挂钩排"]}'::jsonb),
('LOCKER', 'LOCKER', 'dcf79d14e37afeca71a9e68f6176816a', '{"C":["OF-挂钩排"]}'::jsonb),
('CONTROL_CONSOLE', 'CONTROL_CONSOLE', 'f8bd41dfc7536acc595b9e37b68ec692', '{"C":["OF-穿线刷条"]}'::jsonb),
('RECEPTION_DESK', 'RECEPTION_DESK', 'c9105fb174ff1706d16ed36b07b7102d', '{"C":["OF-穿线刷条"]}'::jsonb),
('VIDEO_TABLE', 'CONFERENCE_TABLE', '028039bb49f85501de2637d413ff1bd6', '{"C":["OF-穿线刷条"]}'::jsonb),
('VIDEO_TABLE', 'HUDDLE_TABLE', '86832e1d6885e98aab93d66232a4cbef', '{"C":["OF-穿线刷条"]}'::jsonb),
('FOCUS_DESK', 'WORKSTATION', 'da7b07adf2645daf3bde1944b669840d', '{"C":["OF-穿线刷条"]}'::jsonb),
('FOCUS_DESK', 'STAFF_DESK', '5eee7ae1034f1d2c8649a17b75970fe0', '{"C":["OF-穿线刷条"]}'::jsonb),
('CHARGING_STORAGE', 'LOCKER', 'c2521986e7f4ef9456891be43b00a968', '{"C":["OF-穿线刷条"]}'::jsonb),
('ACOUSTIC_POD', 'ACOUSTIC_POD', 'e37623b9fcc74d9038b2a44732d6721b', '{"C":["OF-门扇密封条"]}'::jsonb),
('SECURITY_CABINET', 'SECURITY_CABINET', '6f3e6a0d01a83a1477530bda0e547795', '{"C":["OF-门扇密封条"]}'::jsonb),
('FILING_CABINET', 'FILING_CABINET', 'c7a644c415ea67f161e052cfd100d874', '{"C":["OF-可插拔隔板"]}'::jsonb),
('MAIL_STORAGE', 'LOCKER', '16e9305cf96f126b7d71ebbfa6b49865', '{"C":["OF-可插拔隔板"]}'::jsonb),
('MOBILE_PEDESTAL', 'MOBILE_PEDESTAL', 'de34359e9994926f8873479706a25bc5', '{"C":["OF-可插拔隔板"]}'::jsonb),
('ARCHIVE_SHELVING', 'MOBILE_ARCHIVE_SHELVING', '16cf2a98ac4fa41ae9d3405e6af40f41', '{"C":["OF-可插拔隔板"]}'::jsonb),
('OFFICE_BOOKCASE', 'OFFICE_BOOKCASE', '4477193808c99ec856a8821ce5a38ae3', '{"C":["OF-可插拔隔板"]}'::jsonb),
('OFFICE_CREDENZA', 'OFFICE_CREDENZA', '23960e47cd21409c5a7353868a71c0ff', '{"C":["OF-可插拔隔板"]}'::jsonb),
('OFFICE_CREDENZA', 'PANTRY_CABINET', '69ef09b68cbed1a9770ad5e39d5517b2', '{"C":["OF-可插拔隔板"]}'::jsonb),
('PLANTER_PARTITION', 'PLANTER_PARTITION', '91008822270b3848eb2c5f5f803fb84d', '{"B":["OF-独立内胆"]}'::jsonb),
('BEAM_SEATING', 'BEAM_SEATING', 'cbdb1490ac14665326c4a19db0d184c4', '{"B":["OF-分体座壳"],"C":["OF-脚踏板"]}'::jsonb),
('AUDITORIUM_SEATING', 'AUDITORIUM_SEATING', '244d8ec7451bbc342886c68934e09406', '{"B":["OF-分体座壳"]}'::jsonb),
('INTEGRATED_CAFE_SET', 'INTEGRATED_CAFE_SET', '8316021f0926f29b1e4cf09a6bb0ca79', '{"B":["OF-分体座壳"]}'::jsonb),
('DRAFTING_STOOL', 'TASK_CHAIR', '5897f11cf4840def408b50e2c2c220b7', '{"C":["OF-脚踏板"]}'::jsonb),
('AIR_MATTRESS', 'AIR_MATTRESS', '5c4dbf202662b2922453fe3d2e84d833', '{"D":["MT-充放气阀"]}'::jsonb),
('MATTRESS_TOPPER', 'MATTRESS_TOPPER', '9e78a5155ca5de464e7b168c0737430d', '{"C":["MT-角部固定带"]}'::jsonb),
('CUSTOM_SHAPE_MATTRESS', 'CUSTOM_SHAPE_MATTRESS', '1075dd7557ac3da4fc92de66c4754c2d', '{"C":["MT-角部固定带"],"A":["MT-二折垫"]}'::jsonb),
('FOLDING_MATTRESS', 'FOLDING_MATTRESS', 'c0abb74fd8c3e007a9dffb73c0244fd0', '{"C":["MT-角部固定带"],"A":["MT-二折垫"]}'::jsonb),
('DESK_SCREEN', 'DESK_SCREEN', 'fb1baa9b673c47b3c22265ed9429ac91', '{"D":["PD-桌面穿孔固定"]}'::jsonb),
('HANGING_DIVIDER', 'HANGING_DIVIDER', '03054b101cc9dc3799309271127d132a', '{"C":["PD-吊轮组件"]}'::jsonb),
('OPERABLE_PARTITION', 'OPERABLE_PARTITION', 'b42b5d2b58ec8cf2c9bfc57f6d816161', '{"C":["PD-吊轮组件","PD-片间密封条"]}'::jsonb),
('OPERABLE_PARTITION', 'SLIDING_PARTITION', '083648a4528e19b357d18d39924c368a', '{"C":["PD-吊轮组件"]}'::jsonb),
('OPERABLE_PARTITION', 'FOLDING_SCREEN', '4942da963528c5596f4e5a3f1797c025', '{"C":["PD-吊轮组件"]}'::jsonb),
('FLOOR_PARTITION', 'SLIDING_PARTITION', 'f0d1e14c88a4f2fd6151c8153feff32a', '{"C":["PD-片间密封条"]}'::jsonb),
('MIRROR_SET', 'MIRROR_SET', 'e30203cc1a0c4290a4e72fa518f764d2', '{"C":["MR-拼片留缝"]}'::jsonb),
('RECESSED_LIGHT', 'RECESSED_LIGHT', 'b550a0ed60c96c07b3860d4e798bbd37', '{"D":["LT-弹簧卡扣嵌装"]}'::jsonb),
('CABINET_LIGHT', 'CABINET_LIGHT', '88feff82bdda7b6f756ab0680925e61c', '{"D":["LT-弹簧卡扣嵌装","LT-型材灯槽"]}'::jsonb),
('LOW_LEVEL_STEP_LIGHT', 'LOW_LEVEL_STEP_LIGHT', '57adb459635b948153294af83c69c585', '{"D":["LT-弹簧卡扣嵌装"]}'::jsonb),
('FLEX_LED_STRIP', 'FLEX_LED_STRIP', '9548c0369a5e93ffe0b39656f400d6dc', '{"D":["LT-型材灯槽"]}'::jsonb),
('VANITY_LIGHT', 'VANITY_LIGHT', 'f4d10b6643c332667992d7318eb9eb9b', '{"D":["LT-型材灯槽"]}'::jsonb),
('TRACK_LIGHT', 'TRACK_LIGHT', '6e10bbc61baa24c091950078d489b930', '{"C":["LT-万向接头"]}'::jsonb),
('OUTDOOR_LIGHT', 'OUTDOOR_LIGHT', '958347ddec5c4b58d1a384aa1afa2a53', '{"C":["LT-万向接头"],"D":["LT-地脚法兰"]}'::jsonb),
('GARDEN_LIGHT', 'GARDEN_LIGHT', '28f874d4c0fb09798bb6a24465dda640', '{"C":["LT-万向接头"],"D":["LT-地脚法兰"]}'::jsonb),
('DECORATIVE_LIGHT', 'DECORATIVE_LIGHT', 'd6a2ecc8def3e01e3950888f7430d030', '{"B":["LT-穿孔灯罩"]}'::jsonb),
('RUG_UNDERLAY', 'RUG_UNDERLAY', '7a5756e3292fc2f1b31b5855f8439fbb', '{"D":["RG-网格背衬"]}'::jsonb),
('CARPET_TILE', 'CARPET_TILE', '2ae4aaac3c27406462a9538e40be68a8', '{"D":["RG-网格背衬"]}'::jsonb),
('WALL_TO_WALL_CARPET', 'WALL_TO_WALL_CARPET', 'ff718477a55f973d9ade527b987ce1c1', '{"D":["RG-网格背衬","RG-整幅胶背"]}'::jsonb),
('DOORMAT', 'DOORMAT', '41cf3d777d52a6b6f15f0b0d78a18424', '{"D":["RG-网格背衬","RG-整幅胶背","RG-刮泥条"]}'::jsonb),
('HIDE_RUG', 'HIDE_RUG', '1022a77f10b84769ac158fe72a7e68e3', '{"C":["RG-拼皮接缝"]}'::jsonb),
('VENETIAN_BLIND', 'VENETIAN_BLIND', 'f3efa60f237f16836c08e92a1ca7380d', '{"B":["CW-横向叶片"]}'::jsonb),
('INTERIOR_SHUTTER', 'INTERIOR_SHUTTER', 'f1d412ab47af1477068b4de5047b39c5', '{"B":["CW-横向叶片"]}'::jsonb),
('VERTICAL_BLIND', 'VERTICAL_BLIND', '97a7e70ec2745d5fc593d96a986178e8', '{"B":["CW-竖向叶片"],"C":["CW-叶片底链"]}'::jsonb),
('BAMBOO_BLIND', 'BAMBOO_BLIND', '3eda98be6b8766095145a25c070885a6', '{"B":["CW-竹条编帘面"]}'::jsonb),
('PANEL_TRACK_CURTAIN', 'PANEL_TRACK_CURTAIN', '1e3b54e4422a9ed6416abafef44276b8', '{"D":["CW-多槽并行轨道"]}'::jsonb),
('CURTAIN_TRACK', 'CURTAIN_TRACK', '4d49d31646d09593a0f0fb85810e4b7c', '{"D":["CW-多槽并行轨道"]}'::jsonb)
)
UPDATE knowledge_six_dim_profile d SET dims = d.dims || (
  SELECT jsonb_object_agg(a.dim, jsonb_set(d.dims->a.dim, '{optionCodes}',
    (d.dims->a.dim->'optionCodes') || a.codes))
  FROM jsonb_each(p.extra) a(dim,codes)
)
FROM additions p
WHERE d.profile_code=p.profile AND d.product_type_code=p.product
  AND md5(jsonb_build_array(d.profile_name,d.dims,d.layout_note)::text)=p.previous_hash
  AND NOT EXISTS (
    SELECT 1 FROM jsonb_each(p.extra) a(dim,codes)
    CROSS JOIN LATERAL jsonb_array_elements_text(a.codes) t(code)
    WHERE NOT EXISTS (SELECT 1 FROM category_dict c
      WHERE c.dict_type='six_dim_'||a.dim AND c.dict_code=t.code AND c.status='active'
        AND c.parent_code=left(t.code,2) AND c.dict_name=substr(t.code,4))
  );
-- END STRUCTURE SUPPLEMENT

-- BEGIN DAILY STRUCTURES
INSERT INTO category_dict (dict_type,dict_code,dict_name,parent_code,sort_order,aliases,remark)
SELECT n.* FROM (VALUES
('six_dim_B', 'FS-交叉靠背', '交叉靠背', 'FS', 5000, '["交叉背","X形椅背"]', '背框内两根斜向背条交叠形成叉形。核对交点与背框。椅腿之间的交叉拉杆不选。'),
('six_dim_B', 'FS-穿绳座面', '穿绳座面', 'FS', 5001, '["绳编座","纸绳编座"]', '细绳反复绕过座框并交织形成承坐面。区分宽扁带、整幅网布和表面印纹。绳的成分看规格。'),
('six_dim_B', 'FS-独立座垫', '独立座垫', 'FS', 5002, '["分离座垫","另置坐垫"]', '座板或座框上叠置有独立包边的垫体。沿侧面找垫体和下方承托层，能否拆洗另核。'),
('six_dim_C', 'FS-扶手软垫', '扶手软垫', 'FS', 5003, '["扶手垫","托臂软垫"]', '支臂顶面另覆有明显厚度的承肘软垫。要能看见托臂位置和垫体。包边或座垫外翻不算。'),
('six_dim_C', 'FS-可调脚踏板', '可调脚踏板', 'FS', 5004, '["分档脚踏板","脚踏板调高"]', '脚踏板在儿童椅立架上可换到不同高度。需见安装槽位或调节说明。固定脚踏与腿间横撑不选。'),
('six_dim_D', 'FS-三脚支撑', '三脚支撑', 'FS', 5005, '["三腿椅","三足凳"]', '三个分立支腿分别落地并共同承托座面。用侧后图确认没有被挡住的第四条腿。'),
('six_dim_D', 'FS-折叠平行架', '折叠平行架', 'FS', 5006, '["折合侧架","平行折椅架"]', '座架和背架由侧面连杆带动贴合收平。查展开和折起图。两组支脚在中部交叉的选折叠交叉架。'),
('six_dim_D', 'FS-滑翔摇架', '滑翔摇架', 'FS', 5007, '["滑摆底架","滑翔椅架"]', '座架通过摆杆在固定底架上前后摆动。地面底架不滚动，沿弧形摇木滚动的选摇椅底座。'),
('six_dim_F', 'FS-上翻座盖储物', '上翻座盖储物', 'FS', 5008, '["掀座收纳","掀盖储物凳"]', '整个坐面或坐面的一段绕铰链掀起露出储物腔。查开启图。敞开底架、抽屉和直接取下的活动垫不选。'),
('six_dim_F', 'FS-椅裙', '椅裙', 'FS', 5009, '["围裙式椅套","垂地椅裙"]', '座沿以下有独立下垂的围布遮挡部分或全部椅腿。看垂边或开衩。紧贴底框的包布不算。'),
('six_dim_B', 'BS-编绳座面', '编绳座面', 'BS', 5010, '["高凳绳编座","编织凳面"]', '承坐面由绳线绕座框编结并跨过中空区域。背部编织和面料印花不算。绳材另核。'),
('six_dim_C', 'BS-半环脚踏', '半环脚踏', 'BS', 5011, '["弧形脚踏","半圈踏杆"]', '踏杆从一侧绕到正前方并止于另一侧。核实后侧开口。闭合圆圈选脚踏环，直横档按前横杆判断。'),
('six_dim_D', 'BS-悬臂架', '悬臂架', 'BS', 5012, '["悬臂凳架","弓形悬挑架"]', '前支杆延伸成落地横杆，座面后端无直落支腿。核对背侧悬空和弯折点。两端都有落地腿的闭合侧框不选。'),
('six_dim_D', 'BS-腿间加固撑', '腿间加固撑', 'BS', 5013, '["高凳拉枨","凳腿横拉杆"]', '高凳各腿之间另有固定杆件连接加固。脚踏与拉撑可并存。仅凭横杆位置不能推定可踏。'),
('six_dim_F', 'BS-多人共座', '多人共座', 'BS', 5014, '["多人高凳","吧台长凳共座"]', '一条连续高座面按两个或以上坐位整体交付。核对席数、座高和框架。多把单凳并放不选。'),
('six_dim_B', 'SF-通长坐垫', '通长坐垫', 'SF', 5015, '["整条坐垫","一体长座包"]', '横跨多个席位的承坐垫从一端连续延伸到另一端。看端面和分缝是否贯通。单条靠枕按靠背记录。'),
('six_dim_B', 'SF-分席坐垫', '分席坐垫', 'SF', 5016, '["分体座包","独立坐包"]', '各席位由独立收边的坐垫并置组成。看相邻垫侧壁或可取下的坐包。单垫的装饰压线不算。'),
('six_dim_B', 'SF-靠背前后移位', '靠背前后移位', 'SF', 5017, '["推拉靠背","滑移靠背"]', '整个靠背沿导向件前后移动改变有效坐深。需有导向件或多位置示意。挪动散靠包、调节倾角不选。'),
('six_dim_C', 'SF-可调扶手', '可调扶手', 'SF', 5018, '["翻折扶手","调角扶手"]', '扶手通过铰点调节外展角度或支承高度。对照同一型号的不同姿态。固定斜面或散垫不选。'),
('six_dim_C', 'SF-扶手杯座', '扶手杯座', 'SF', 5019, '["扶手杯架","中托杯槽"]', '侧扶手或中间托台上有定位杯底的槽或环。需与沙发部件固定连接，旁置边几上的杯子不算。'),
('six_dim_D', 'SF-滑出抬升床架', '滑出抬升床架', 'SF', 5020, '["抽拉升起床架","抽升式沙发床架"]', '座下框架先水平拉出再抬高至与座面齐平。要看到升起的连杆或动作图，普通拖箱或前伸脚托不选。'),
('six_dim_F', 'SF-贵妃位可换向', '贵妃位可换向', 'SF', 5021, '["左右通用贵妃","左右互换躺位"]', '同一套部件可把长躺位从一侧移装到另一侧。区分订购时选左或右。须有互换说明或两种装配图。'),
('six_dim_F', 'SF-靠背放平成床', '靠背放平成床', 'SF', 5022, '["翻背成床","靠背倒平"]', '靠背向后放平后直接成为卧面的一部分。后仰休息但不能齐平的靠背不算，另拉出床架要看机构。'),
('six_dim_F', 'SF-座深伸缩', '座深伸缩', 'SF', 5023, '["电动伸座","前移坐包"]', '承坐平台向前移出以加长坐深。核实坐面本身有行程，脚托伸出或靠背后仰不选。'),
('six_dim_F', 'SF-靠墙前移躺', '靠墙前移躺', 'SF', 5024, '["近墙伸展","前移躺靠"]', '躺倒时座架沿底座向前移动以减少背后净空。需有联动示意或厂家说明，实际离墙距离按型号记录。'),
('six_dim_F', 'SF-垂边裙摆', '垂边裙摆', 'SF', 5025, '["沙发裙边","围布裙摆"]', '沙发下沿围布自由垂落到脚部并有活动下摆。区分包覆底座的固定软包，是否可拆看连接方式。'),
('six_dim_A', 'DT-三角餐桌', '三角餐桌', 'DT', 5026, '["三角桌","圆角三角桌"]', '俯视主台面有三条主要外边和三个转角。允许转角圆滑。三脚底座和只有局部斜切的矩形桌不据此定形。'),
('six_dim_B', 'DT-蝶形折藏增板', '蝶形折藏增板', 'DT', 5027, '["蝴蝶叶","蝴蝶板","蝶形延伸板"]', '增板本身沿中缝折合并收在主台面下。查增板铰链或展开步骤。整块藏板和桌边垂落的翻板不选。'),
('six_dim_B', 'DT-嵌入转盘', '嵌入转盘', 'DT', 5028, '["嵌平转盘","齐平台面转盘"]', '旋转圆盘嵌入主台面圆槽且盘面与外圈接近平齐。查剖面或侧照。独立搁在桌上的转盘和固定拼色圆芯不选。'),
('six_dim_C', 'DT-同步拉伸导轨', '同步拉伸导轨', 'DT', 5029, '["对拉联动滑轨","双向同步拉轨"]', '拉动一端时另一端沿导轨同时反向移动。查动作演示或同步机构，能分别拉出两头不代表联动。'),
('six_dim_C', 'DT-底部穿枨', '底部穿枨', 'DT', 5030, '["桌腿横枨","纵向拉枨"]', '桌下低位长杆连接两端的腿架或立板。靠近台面的围板按立水判断。是否可脚踏单独核对。'),
('six_dim_D', 'DT-斜撑排架', '斜撑排架', 'DT', 5031, '["马凳式桌脚","A字排架"]', '桌面下两端各由斜腿和横杆组成独立排架。正对端部看支撑，四根各自固定的斜腿不选。'),
('six_dim_D', 'DT-星形辐射脚', '星形辐射脚', 'DT', 5032, '["放射桌脚","星芒底座"]', '多支脚从中心节点向四周放射并分别落地。区别连续圆盘和两条相交底梁。核实各分支接地位置。'),
('six_dim_F', 'DT-转盘可取', '转盘可取', 'DT', 5033, '["活动餐桌转盘","可移除转盘"]', '整套转盘能从桌面直接取走且主面仍可独立使用。查产品配置和拆装说明，不能据圆形拼缝推断。'),
('six_dim_B', 'TB-对开滑盖', '对开滑盖', 'TB', 5034, '["双向滑盖","分体滑动台面"]', '两片几面朝相反方向滑开露出下层。核对滑轨或开合对照，固定拼缝或单板前移不选。'),
('six_dim_C', 'TB-托盘提手', '托盘提手', 'TB', 5035, '["托盘挖手","盘沿把手"]', '托盘侧缘有提握开口或凸出手柄。区分抽屉拉手。整盘能否取下另看连接处。'),
('six_dim_D', 'TB-连杆前移升架', '连杆前移升架', 'TB', 5036, '["平行连杆举升架","前伸升降架"]', '成对摆杆带动几面上升并向使用者一侧前移。对照侧面升起图。竖直剪叉抬升和只绕固定铰链翻盖不选。'),
('six_dim_D', 'TB-镂空篮筐底座', '镂空篮筐底座', 'TB', 5037, '["篮架几座","筐体支承"]', '敞口篮筐连续围合并直接承托上方几面。查台面下缘。层板上另放的篮子不算。'),
('six_dim_F', 'TB-可摘盖储物', '可摘盖储物', 'TB', 5038, '["取盖收纳","揭盖藏物"]', '整个几面向上取离后可使用底座内腔。盖板留有铰链时按掀盖记录。能取托盘但下面无腔体不算。'),
('six_dim_B', 'FC-平行上移门', '平行上移门', 'FC', 5039, '["垂直提升门","平移上翻门"]', '整片柜门开启时保持竖直并向上平移。看门板与柜面夹角，绕顶边转动和对折上翻要分开。'),
('six_dim_B', 'FC-越顶上翻门', '越顶上翻门', 'FC', 5040, '["上翻越顶门","转至柜顶门"]', '整片门沿摆臂轨迹越过柜体上缘停在柜顶上方。查完全开启位置。仅门板下沿抬起不选，另量上方净空。'),
('six_dim_B', 'FC-洞洞挂板', '洞洞挂板', 'FC', 5041, '["孔板收纳墙","多孔挂板"]', '背板成排通孔可插挂钩、托件或小盒。需有收纳配件或用法说明。通风孔与设备固定孔另判。'),
('six_dim_B', 'FC-斜置鞋层板', '斜置鞋层板', 'FC', 5042, '["倾斜鞋板","斜层鞋架"]', '鞋底承托板整体倾斜且低边有挡条或止挡。查开门图，随门一起转动的鞋斗另记。'),
('six_dim_B', 'FC-水槽嵌入面', '水槽嵌入面', 'FC', 5043, '["台盆安装面","嵌盆台面"]', '台面留有盆槽开孔或与盆体整体成形。核对开孔及安装图。洗手盆摆在完整台面上不能只凭正视图判断。'),
('six_dim_C', 'FC-上吊移门轨', '上吊移门轨', 'FC', 5044, '["吊轮移门","上承重滑门"]', '门重经上方滑轮传给顶轨，底部仅导向。查轨道截面或安装说明，不凭上方有轨就选。'),
('six_dim_C', 'FC-下承重移门轨', '下承重移门轨', 'FC', 5045, '["地轮移门","下滑轮轨道"]', '滑门重量经门底滚轮压在柜体底轨上。需见承重滚轮或装配图，底部定位销不算。'),
('six_dim_C', 'FC-背板走线缺口', '背板走线缺口', 'FC', 5046, '["背板过线槽","靠墙出线缺口"]', '背板边缘留有向外敞开的过线豁口。封闭圆孔另记走线孔。需辨认用途，管道及踢脚避让不选。'),
('six_dim_C', 'FC-抽屉底装滑轨', '抽屉底装滑轨', 'FC', 5047, '["隐藏抽轨","托底滑轨"]', '滑轨沿抽屉底部两侧安装并从下承托抽箱。核对抽底图或装配单。侧面看不到导轨不足以确认。'),
('six_dim_C', 'FC-抽屉侧装滑轨', '抽屉侧装滑轨', 'FC', 5048, '["侧滑轨","侧装抽轨"]', '成对轨件连接抽箱侧面和柜内侧板。查拉开图。能否全拉出、有无缓冲分别判断。'),
('six_dim_F', 'FC-电视升降机', '电视升降机', 'FC', 5049, '["隐藏式升降电视架","电视机升降台"]', '屏幕通过柜内竖向机构升出或降回柜体。核实整机藏入路径和型号说明。带轮推车的支架调高不选。'),
('six_dim_F', 'FC-厨电抬升台', '厨电抬升台', 'FC', 5050, '["厨师机升降台","电器升降托板"]', '柜内托板通过两侧连杆向外抬升至工作高度。需见抬升动作或安装图。水平拉板、上翻门和吊柜下拉篮不选。'),
('six_dim_F', 'FC-抽拉裤架', '抽拉裤架', 'FC', 5051, '["拉出式裤架","伸缩裤抽"]', '平行挂裤杆装在可向外拉出的框架上。固定挂杆、篮筐和一般抽屉不能替代。'),
('six_dim_F', 'FC-抽拉穿衣镜', '抽拉穿衣镜', 'FC', 5052, '["抽出旋转镜","柜内拉镜"]', '独立镜片随滑架从柜内向外拉出。确认镜片和滑架，镜面柜门沿柜面平移不选。'),
('six_dim_F', 'FC-内置分类桶', '内置分类桶', 'FC', 5053, '["抽拉垃圾桶","柜内分拣桶"]', '一只或多只投放桶定位在专用柜架或门内。看内框和桶体，柜边独立垃圾桶不算。是否随门联动另核。'),
('six_dim_F', 'FC-可取内盘', '可取内盘', 'FC', 5054, '["活动首饰盘","取出式内托"]', '浅盘嵌入柜格或抽屉并可整体提出。查取出示意，固定分隔板、推车托盘和不能取下的抽板不选。'),
('six_dim_A', 'BD-圆床', '圆床', 'BD', 5055, '["圆形床","圆形床架"]', '使用时整个床体的主要外轮廓呈圆形。按床体外缘判断，弧形床头或圆角矩形床不算。'),
('six_dim_A', 'BD-屋架床', '屋架床', 'BD', 5056, '["小屋床","房子床"]', '床体上方两侧斜杆相交形成屋脊式框架。区分普通四柱平顶和床头印花。'),
('six_dim_B', 'BD-藤编床头', '藤编床头', 'BD', 5057, '["编织床头","藤面床屏"]', '床头框内有交织条带形成的成片编织面。看交叠或孔隙，压纹和印花不选。天然藤或仿藤另核。'),
('six_dim_C', 'BD-顶框连杆', '顶框连杆', 'BD', 5058, '["床顶横杆","床幔架横杆"]', '床上方横杆将多根高立柱接成上框。核对与床柱的接头，吊顶蚊帐杆不选。'),
('six_dim_C', 'BD-踏步柜梯', '踏步柜梯', 'BD', 5059, '["储物楼梯","楼梯柜"]', '箱式踏步逐级升高并与上铺入口相接。需有可使用的柜格或抽屉，普通梯杆另选床侧爬梯。'),
('six_dim_C', 'BD-床侧滑梯', '床侧滑梯', 'BD', 5060, '["滑道床","儿童床滑道"]', '连续倾斜滑道由床侧开口通向地面。查整体连接图。踏板斜梯和旁放玩具不选。'),
('six_dim_C', 'BD-一体下铺书桌', '一体下铺书桌', 'BD', 5061, '["床下连桌","高架床书台"]', '工作面固定在高架床下并与床柱或侧框相连。对照安装图，独立书桌推入床下不选。'),
('six_dim_D', 'BD-中部支撑脚', '中部支撑脚', 'BD', 5062, '["床中脚","中梁落地脚"]', '床面内部另有支脚从中梁或床板下抵地。与中梁可同时选。无底部图时不能据床宽推定。'),
('six_dim_D', 'BD-床板高度可调', '床板高度可调', 'BD', 5063, '["多档床板","床底板调高"]', '同一床板可移装到侧框不同高度的支承位。核对档位孔排或说明书。调腿长和改变床垫厚度不选。'),
('six_dim_F', 'BD-床长可伸缩', '床长可伸缩', 'BD', 5064, '["成长床","伸长床架"]', '床架沿长度方向拉伸或移装以改变睡眠长度。查同一套床体的不同使用长度，另拉出第二个睡位不算。'),
('six_dim_F', 'BD-左右独立调姿', '左右独立调姿', 'BD', 5065, '["双侧独立调节","双控分体床"]', '左右睡位可各自改变姿态而另一侧保持不动。必须核对分侧驱动说明。双拼床垫、双遥控或单侧头脚分段不能证明。'),
('six_dim_F', 'BD-床桌联动', '床桌联动', 'BD', 5066, '["壁床联动桌","翻床带桌"]', '桌板与翻床机构相连并随床架收放改变位置。查联动动作，床旁独立书桌或固定床下桌不选。'),
('six_dim_B', 'MT-连续方格气室', '连续方格气室', 'MT', 5067, '["气垫格仓","充气格面"]', '充气后垫面由成排凹接点分成规则鼓起的格仓。查充气状态和剖面，普通方格绗缝不选。'),
('six_dim_C', 'MT-拉链拼床', '拉链拼床', 'MT', 5068, '["拉链联垫","双垫拼接拉链"]', '拉链沿两块独立垫体的相邻长边将其连接。外罩拆洗拉链与可组合的两张独立垫体不同。'),
('six_dim_D', 'MT-独立袋装弹簧', '独立袋装弹簧', 'MT', 5069, '["独立筒弹簧","独立袋簧"]', '剖面或规格确认每枚弹簧有独立包袋。须核对对应型号剖面或规格。面料绗缝和弹簧床垫名称不能证明。'),
('six_dim_D', 'MT-连结式弹簧', '连结式弹簧', 'MT', 5070, '["整网弹簧","连体弹簧"]', '剖面或规格确认相邻弹簧由金属线连接成网。须核实弹簧之间的连接方式，袋体相连的独立袋簧不算。'),
('six_dim_D', 'MT-围边支撑条', '围边支撑条', 'MT', 5071, '["周边支撑框","床垫边框条"]', '剖面中有沿垫体周缘连续布置的承托条。核对内芯边界，不能用装饰滚边或侧围颜色推断。'),
('six_dim_F', 'MT-内置充气泵', '内置充气泵', 'MT', 5072, '["自带电泵","内嵌气泵"]', '泵体嵌入气垫侧壁并有独立控制或供电位置。仅气阀或外接泵不选。'),
('six_dim_F', 'MT-双面不同硬度', '双面不同硬度', 'MT', 5073, '["正反双硬度","软硬两用"]', '同一床垫正反两面标明不同的软硬等级。核实两面的规格，双面花纹或可翻转不等于软硬不同。'),
('six_dim_B', 'DK-翻盖藏镜', '翻盖藏镜', 'DK', 5074, '["翻板镜台","上翻梳妆镜"]', '梳妆镜固定在活动桌盖的内侧，合盖后镜面隐藏。看同款开合图，外挂镜与独立台镜不选。'),
('six_dim_C', 'DK-侧挂主机架', '侧挂主机架', 'DK', 5075, '["桌侧主机托","悬挂电脑架"]', '电脑主机承托架直接连接桌侧或桌底。检查固定点，单独落地的主机小车不算。'),
('six_dim_C', 'DK-耳机挂钩', '耳机挂钩', 'DK', 5076, '["耳麦架","桌边耳机钩"]', '桌缘有专门承托耳机头带的外伸挂件。查实装部件及用途，挂线夹和背包钩不能代替。'),
('six_dim_C', 'DK-台下线篮', '台下线篮', 'DK', 5077, '["桌底网篮","挂式理线篮"]', '桌板下悬挂有承放插排和线缆的开口网篮。区分封闭线盒和抽屉。供电情况另查。'),
('six_dim_D', 'DK-偏心立柱脚', '偏心立柱脚', 'DK', 5078, '["C字升降腿","后置立柱桌脚"]', '立柱靠近底脚一端，底脚向就坐侧伸出更长。看侧面支柱与地脚的接点，居中对称的选T形。'),
('six_dim_F', 'DK-桌高记忆', '桌高记忆', 'DK', 5079, '["记忆高度","桌高预设"]', '可存储并再次调用预设桌面高度。核对控制面板及说明，只有升降箭头或数显不算。'),
('six_dim_F', 'DK-桌面角度调节', '桌面角度调节', 'DK', 5080, '["桌板调斜","斜度可调"]', '工作板可绕轴在不同倾角保持使用位置。需见锁定支撑或角度档，固定斜面与完全收起的翻板不选。'),
('six_dim_B', 'OF-分离头靠', '分离头靠', 'OF', 5081, '["独立头枕","独立颈靠"]', '头颈支承块通过独立支架装在靠背上方。与靠背一体的加厚顶端分开判断，可调方向另查。'),
('six_dim_C', 'OF-可调腰托', '可调腰托', 'OF', 5082, '["升降腰靠","可调腰枕"]', '腰部支撑块有独立调高或调深装置。区分随背联动和固定凸起，调节方式查对应机构。'),
('six_dim_D', 'OF-前后滑座导轨', '前后滑座导轨', 'OF', 5083, '["椅座滑轨","座深导轨"]', '座壳下方设有相对底盘前后移动的轨件。核对座下机构。可调座深不直接证明导轨形式。'),
('six_dim_F', 'OF-后仰阻力调节', '后仰阻力调节', 'OF', 5084, '["倾仰松紧调节","后仰张力调节"]', '旋钮或手柄能改变靠背后仰所需的力。需查功能图，仰角锁定、座高调节和自动回位不选。'),
('six_dim_F', 'OF-独立升降工位', '独立升降工位', 'OF', 5085, '["分位升降","分桌独立升降"]', '连排工作位可分别升降且不带动邻位。查独立驱动或分位控制说明，双柱同步升降不选。'),
('six_dim_C', 'OF-桌下吊篮', '桌下吊篮', 'OF', 5086, '["办公理线篮","桌底线篮"]', '工作面下方悬挂开口篮体承放线缆。核实连接件和开口，封闭桥架与储物吊抽另记。'),
('six_dim_C', 'OF-折板锁扣', '折板锁扣', 'OF', 5087, '["翻板安全扣","台面定位锁"]', '扣件将可翻台面锁在工作或收纳位置。应能看见扣件或装配说明。拼桌扣与脚轮制动不选。'),
('six_dim_F', 'OF-双面翻板', '双面翻板', 'OF', 5088, '["白板双面翻转","旋转书写板"]', '书写板可绕支架中轴翻转切换使用面。需有轴和转动空间。固定双面板或整架转向不算。'),
('six_dim_F', 'OF-舱内换气扇', '舱内换气扇', 'OF', 5089, '["舱体排风","主动换气"]', '舱体有进排风通道和实际驱动气流的风机。核实风机与型号，格栅或开孔本身不能证明主动换气。'),
('six_dim_B', 'PD-上下分段屏', '上下分段屏', 'PD', 5090, '["上下分体屏","横档分段屏"]', '横档把同一屏面分成上下独立安装的板片。核对边框接头，表面分色和印刷分隔线不选。'),
('six_dim_B', 'PD-垂挂条片', '垂挂条片', 'PD', 5091, '["垂帘式隔断","条片隔断"]', '多根窄片由上端分别悬挂形成连排分隔面。看单片能否独立摆动，与整框固定格栅分开。'),
('six_dim_C', 'PD-联动滑轮', '联动滑轮', 'PD', 5092, '["联动移门器","滑屏联动件"]', '牵拉首片通过传动件带动其余板片依次滑移。查联动件或演示，平行多轨不表示联动。'),
('six_dim_C', 'PD-调平顶撑', '调平顶撑', 'PD', 5093, '["伸缩顶撑","顶压螺杆"]', '隔断立柱端部用伸缩件调节并压紧顶面。核对顶端受力点，吊轨滑轮或普通封顶饰条不选。'),
('six_dim_D', 'PD-无轨自立底脚', '无轨自立底脚', 'PD', 5094, '["独立落地脚","免轨支脚"]', '屏体由自身独立底脚承重，无需地轨和墙体连接。核对底脚与侧视图。轮式和必须锚固的屏体另记。'),
('six_dim_F', 'PD-可钉贴面', '可钉贴面', 'PD', 5095, '["图钉板面","可插针展示"]', '屏面可直接用图钉固定纸张等展示物。确认厂家允许钉贴，不能从布面、软包或吸声说明推断。'),
('six_dim_A', 'LT-筒形嵌灯', '筒形嵌灯', 'LT', 5096, '["圆筒筒灯","圆筒射灯"]', '短筒灯体沿安装孔轴向嵌入，主要从端面出光。查灯体侧图。只见圆形光斑不能推断筒体。'),
('six_dim_B', 'LT-深藏光源', '深藏光源', 'LT', 5097, '["深杯灯体","内凹光口"]', '发光面明显退入开口形成可见深腔。从侧面确认开口与光源高差，不推断防眩等级。'),
('six_dim_B', 'LT-线性连续光面', '线性连续光面', 'LT', 5098, '["连续发光带","条形出光面"]', '沿长轴形成整条连续的出光面。核对光口细节。曝光过度导致灯珠连成白线不选。'),
('six_dim_C', 'LT-独立提环', '独立提环', 'LT', 5099, '["提灯环","携行把手"]', '灯体设有可握持提起整灯的环或柄。结合提携示意核实，固定吊线和装饰圆环不选。'),
('six_dim_D', 'LT-背胶贴装', '背胶贴装', 'LT', 5100, '["自粘安装","粘贴式灯带"]', '灯体或灯带背面的胶层直接承担安装固定。查背面和安装步骤，安装槽内有胶也要另核型材。'),
('six_dim_D', 'LT-磁吸底座', '磁吸底座', 'LT', 5101, '["磁贴灯座","磁吸固定座"]', '灯体以磁件吸附在固定底片或金属表面。区别靠电轨取电的磁吸轨道灯。是否能拆下独立照明另核。'),
('six_dim_F', 'LT-感应亮灭', '感应亮灭', 'LT', 5102, '["感应开关","人体感应灯"]', '控制器按人体活动或门板开合自动开关光源。按传感配置核实，触摸开关、遥控和普通灯带不选。'),
('six_dim_F', 'LT-色温可调', '色温可调', 'LT', 5103, '["调色温","冷暖光切换"]', '同一灯具可在不同白光色温之间切换。须查控制说明。单个固定色温、亮度调节或可选购色温不算。'),
('six_dim_F', 'LT-按标记裁剪', '按标记裁剪', 'LT', 5104, '["剪裁灯带","可裁切灯条"]', '灯带上标明允许分段的专用剪切位置。核对同型号标记及说明。仅看到一条接缝不能判断可剪。'),
('six_dim_F', 'LT-脱离外接电源照明', '脱离外接电源照明', 'LT', 5105, '["脱线照明","无线便携照明"]', '灯具脱离固定供电后可由自身电源独立照明。按供电方式确认。只带手机充电口、无线控制或备用应急电源不选。'),
('six_dim_C', 'MR-折翼侧镜', '折翼侧镜', 'MR', 5106, '["折叠三面镜","活动侧镜"]', '主镜两侧或一侧有独立镜翼可向内折合。查铰链与折合图，固定角度拼片及柜门另记。'),
('six_dim_D', 'MR-双柱侧轴架', '双柱侧轴架', 'MR', 5107, '["双柱转镜架","两侧枢轴架"]', '镜体两侧同高转轴分别接到两根直立支柱。核对左右支点和底架。背撑落地镜与单轴壁挂镜不选。'),
('six_dim_D', 'MR-门后挂钩', '门后挂钩', 'MR', 5108, '["挂门镜架","门顶挂架"]', '镜体经跨过现有门扇顶边的挂钩承重。门扇是安装宿主，镜片本身未充当门。'),
('six_dim_D', 'MR-隐藏挂片', '隐藏挂片', 'MR', 5109, '["镜背挂片","背挂扣板"]', '镜背固接薄挂件并与墙钉或墙板相扣。看背面或安装图。仅正面看不到挂件不能确定。'),
('six_dim_F', 'MR-置物搁板', '置物搁板', 'MR', 5110, '["镜下托板","置物镜板"]', '镜框或背板固定一块外伸的开放承物板。独立壁架和有柜腔的镜柜另判，不能由下框宽度推定。'),
('six_dim_C', 'RG-跨阶连续铺边', '跨阶连续铺边', 'RG', 5111, '["梯段通铺","楼梯跑毯"]', '同一幅条毯连续覆盖多个踏面和相邻立面。核实楼梯铺装路径，单阶防滑垫、楼梯口长毯不选。'),
('six_dim_C', 'RG-卷材拼缝', '卷材拼缝', 'RG', 5112, '["整幅对接缝","毯幅接缝"]', '两幅卷材沿长边对接形成连续铺装面。查排版或背面接缝。拼块之间的模数缝另判。'),
('six_dim_D', 'RG-毡层背衬', '毡层背衬', 'RG', 5113, '["毡底","毡背层"]', '背面有连续致密的毡状纤维层。查背面及截面，另铺的独立衬垫和正面短绒不选。'),
('six_dim_D', 'RG-独立毡垫', '独立毡垫', 'RG', 5114, '["毡质垫层","毡衬垫"]', '独立成张的毡状纤维衬垫可与面毯分离。核对交付清单与铺层图。与毯体粘合的背衬不选。'),
('six_dim_D', 'RG-发泡垫层', '发泡垫层', 'RG', 5115, '["泡棉底垫","发泡衬垫"]', '独立铺设的垫材截面有连续泡孔或发泡层。核实垫材剖面，面毯胶背和独立网格衬垫不据此判断。'),
('six_dim_F', 'RG-可分离毯面', '可分离毯面', 'RG', 5116, '["拆卸面毯","可揭式毯面"]', '上层面毯可整张揭离配套底垫并重新贴合。需有成套分离与贴合说明，普通地毯另加垫层不选，能否水洗另核。'),
('six_dim_B', 'CW-蜂巢截面', '蜂巢截面', 'CW', 5117, '["蜂窝帘面","中空蜂巢"]', '帘面侧向截面形成连续封闭的中空小室。核对端部或剖面。单片布压出的折痕和装饰图案不选。'),
('six_dim_B', 'CW-透遮相间帘面', '透遮相间帘面', 'CW', 5118, '["透光遮光条带","斑马条带"]', '同一幅帘布由透光带与较密实带交替构成。透光差异需有实拍或规格证据，印花明暗条纹不算。'),
('six_dim_B', 'CW-背带暗袢', '背带暗袢', 'CW', 5119, '["背袢帘头","隐形穿带"]', '挂杆穿过帘头背面间隔缝制的布袢。看背面，顶部外露吊袢与连续穿杆袋分开判断。'),
('six_dim_C', 'CW-板片侧铰', '板片侧铰', 'CW', 5120, '["窗板铰链","侧开窗板"]', '整扇实框窗板由侧边合页连接窗框或相邻板片。叶片翻转轴、窗扇本身的合页不选。'),
('six_dim_C', 'CW-叶片联动杆', '叶片联动杆', 'CW', 5121, '["翻叶拉杆","百叶联动条"]', '一根连杆与多片叶片相接并同步改变叶片角度。查叶片边缘和杆件。帘底连接链和单根操作棒不选。'),
('six_dim_D', 'CW-伸缩帘杆', '伸缩帘杆', 'CW', 5122, '["套管伸缩杆","长度可调窗帘杆"]', '帘杆由相互套接的杆段组成，可改变安装跨度。核对接合处或伸缩范围。定尺拼接杆和可移挂环不算。'),
('six_dim_D', 'CW-免钻撑杆', '免钻撑杆', 'CW', 5123, '["顶压帘杆","张力伸缩杆"]', '杆端靠轴向顶压力固定在两侧相对表面之间。查安装方式。粘贴底座和普通伸缩杆不选。'),
('six_dim_F', 'CW-叶片调角', '叶片调角', 'CW', 5124, '["调光翻叶","百叶翻转"]', '叶片可绕自身长轴转动改变透光开口。区分整帘升降、整扇窗板开启和固定格栅。'),
('six_dim_F', 'CW-无拉绳升降', '无拉绳升降', 'CW', 5125, '["无绳帘","手推升降帘"]', '直接推拉底杆或专用操作杆可停在不同高度。须有无绳升降机构说明。电动遥控或图中看不见拉绳不选。'),
('six_dim_F', 'CW-双层错位调光', '双层错位调光', 'CW', 5126, '["斑马帘调光","透遮条错位"]', '前后两层帘布通过条带相对滑移改变透光量。看两种错位状态。两幅独立布纱和卷帘整体升起不算。')
) n(t,code,name,parent,sort_order,aliases,remark)
WHERE NOT EXISTS (
  SELECT 1 FROM category_dict d
  WHERE d.dict_type=n.t AND d.parent_code=n.parent AND d.status='active' AND d.dict_code<>n.code
    AND EXISTS (
      SELECT 1 FROM jsonb_array_elements_text(n.aliases::jsonb || to_jsonb(n.name)) w(word)
      WHERE lower(w.word)=lower(d.dict_name) OR jsonb_exists(
        CASE WHEN pg_input_is_valid(d.aliases,'jsonb') THEN d.aliases::jsonb ELSE '[]'::jsonb END,w.word)
    )
)
ON CONFLICT DO NOTHING;

WITH additions(profile, product, previous_hash, extra, remove_codes) AS (VALUES
('APPLIANCE_TALL_UNIT', 'APPLIANCE_TALL_UNIT', '78c54ecf5bc1e75c8f8a14a661bd7b0e', '{"B":["FC-平行上移门","FC-越顶上翻门"],"C":["FC-背板走线缺口"],"F":["FC-厨电抬升台"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"]}'::jsonb),
('AREA_RUG', 'AREA_RUG', 'dc7531ba7f30b3750a23efa7201d42c8', '{"D":["RG-网格背衬","RG-毡层背衬"],"F":["RG-可分离毯面"]}'::jsonb, '{"D":["RG-块毯胶背"],"F":["RG-非定向"]}'::jsonb),
('BANQUET_TABLE', 'BANQUET_TABLE', '6b1975c60ad69d3c3d2300f4a9ac53d6', '{"C":["DT-底部穿枨"],"D":["DT-斜撑排架","DT-星形辐射脚"]}'::jsonb, '{"A":["DT-并列连体"],"F":["DT-整组折叠","DT-移动"]}'::jsonb),
('BATHROOM_VANITY', 'BATHROOM_VANITY', '2cb65fd2d21ff2df76390fae235fed7f', '{"B":["FC-镜面门","FC-水槽嵌入面"],"C":["FC-抽屉底装滑轨","FC-抽屉侧装滑轨"],"F":["FC-内置分类桶"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"],"A":["FC-柜式"]}'::jsonb),
('BOOKCASE', 'BOOKCASE', 'b0a2c2078b831bac0e4685da5ac12ebb', '{"B":["FC-洞洞挂板"],"C":["FC-上吊移门轨","FC-下承重移门轨","FC-背板走线缺口"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"],"A":["FC-柜式"]}'::jsonb),
('COLLABORATION_TABLE', 'BAR_TABLE', '4bfeb69fed15d6050d0fc52dd2de21dc', '{"A":["DT-三角餐桌"],"B":["DT-蝶形折藏增板"],"C":["DT-同步拉伸导轨","DT-底部穿枨"],"D":["DT-斜撑排架","DT-星形辐射脚"]}'::jsonb, '{"A":["DT-并列连体"],"F":["DT-移动"]}'::jsonb),
('CREDENZA', 'CREDENZA', 'faedc81074b261bd0524ee75b1b3ee49', '{"C":["FC-上吊移门轨","FC-下承重移门轨","FC-背板走线缺口","FC-抽屉底装滑轨","FC-抽屉侧装滑轨"],"F":["FC-电视升降机","FC-可取内盘"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"],"A":["FC-柜式"]}'::jsonb),
('DECORATIVE_MIRROR', 'DECORATIVE_MIRROR', '43879b3702b58070e09d31aa9e315dab', '{"D":["MR-门后挂钩","MR-隐藏挂片"],"F":["MR-置物搁板"]}'::jsonb, '{"C":["MR-翻镜门","MR-左铰","MR-右铰"]}'::jsonb),
('DINING_TABLE', 'DINING_TABLE', '125bee9616073402d01889254db72532', '{"A":["DT-三角餐桌"],"B":["DT-蝶形折藏增板","DT-嵌入转盘"],"C":["DT-同步拉伸导轨","DT-底部穿枨"],"D":["DT-斜撑排架","DT-星形辐射脚"],"F":["DT-转盘可取"]}'::jsonb, '{"B":["DT-连体坐板"],"A":["DT-圆桌连凳","DT-并列连体"],"C":["DT-连体凳支架","DT-凳桌联动铰链"],"D":["DT-固定连凳底座"],"F":["DT-座位连体","DT-整组折叠","DT-座位翻转","DT-移动"]}'::jsonb),
('DOORMAT', 'DOORMAT', '03e00d5cc3e78b7ea19fa1867d221aa8', '{"D":["RG-点状背衬","RG-毡层背衬"],"F":["RG-可分离毯面"]}'::jsonb, '{"D":["RG-块毯胶背"],"F":["RG-非定向"]}'::jsonb),
('DRAPE_CURTAIN', 'DRAPE_CURTAIN', '67899603fe7e7eff34229f6ea6019b3a', '{"B":["CW-背带暗袢"],"D":["CW-伸缩帘杆","CW-免钻撑杆"]}'::jsonb, '{"F":["CW-上沿可调","CW-下沿可调"]}'::jsonb),
('DRESSER', 'DRESSER', '4305a74318cde6e34610ccb7a6c54996', '{"C":["FC-上吊移门轨","FC-下承重移门轨","FC-抽屉底装滑轨","FC-抽屉侧装滑轨"],"F":["FC-可取内盘"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"],"A":["FC-柜式"]}'::jsonb),
('ENTRY_CABINET', 'ENTRY_CABINET', '09b701bca56937af98bb6f4161ce7891', '{"B":["FC-洞洞挂板","FC-斜置鞋层板"],"C":["FC-上吊移门轨","FC-下承重移门轨","FC-背板走线缺口","FC-抽屉底装滑轨","FC-抽屉侧装滑轨"],"F":["FC-抽拉穿衣镜","FC-可取内盘"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"],"A":["FC-柜式"]}'::jsonb),
('EXTENDABLE_DINING_TABLE', 'EXTENDABLE_DINING_TABLE', '97ecdb4b3b9420ebfd5f1fbda87d5a59', '{"A":["DT-三角餐桌"],"B":["DT-蝶形折藏增板","DT-嵌入转盘"],"C":["DT-同步拉伸导轨","DT-底部穿枨"],"D":["DT-斜撑排架","DT-星形辐射脚"],"F":["DT-转盘可取"]}'::jsonb, '{"A":["DT-并列连体"],"F":["DT-移动"]}'::jsonb),
('FLOOR_MIRROR', 'FLOOR_MIRROR', '345d1fc9e5fb537275be7fd991b694f4', '{"C":["MR-折翼侧镜"],"D":["MR-双柱侧轴架"],"F":["MR-置物搁板"]}'::jsonb, '{"C":["MR-翻镜门","MR-左铰","MR-右铰"]}'::jsonb),
('HIDE_RUG', 'HIDE_RUG', '07f0211f10a73415a0aa59d9dda22686', '{"D":["RG-点状背衬","RG-网格背衬","RG-整幅胶背","RG-毡层背衬"]}'::jsonb, '{"D":["RG-块毯胶背"],"F":["RG-非定向"]}'::jsonb),
('INTERIOR_SHUTTER', 'INTERIOR_SHUTTER', '84d0022c88f7a4c24044848c48af8a5c', '{"C":["CW-板片侧铰","CW-叶片联动杆"],"F":["CW-叶片调角"]}'::jsonb, '{"F":["CW-上沿可调","CW-下沿可调"]}'::jsonb),
('IRREGULAR_RUG', 'IRREGULAR_RUG', '4a99d6f92f9d5ff26023dd93673da27f', '{"D":["RG-网格背衬","RG-毡层背衬"],"F":["RG-可分离毯面"]}'::jsonb, '{"D":["RG-块毯胶背"],"F":["RG-非定向"]}'::jsonb),
('KIDS_STORAGE_CABINET', 'KIDS_STORAGE_CABINET', '53713ccd608fda092625c315625c73c1', '{"B":["FC-洞洞挂板"],"C":["FC-抽屉底装滑轨","FC-抽屉侧装滑轨"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"],"A":["FC-柜式"]}'::jsonb),
('KITCHEN_BASE_UNIT', 'KITCHEN_BASE_UNIT', '7813e8b436f8c515d91409a5c49964bd', '{"B":["FC-洞洞挂板","FC-水槽嵌入面"],"C":["FC-抽屉底装滑轨","FC-抽屉侧装滑轨"],"F":["FC-厨电抬升台","FC-内置分类桶"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"],"A":["FC-柜式"]}'::jsonb),
('KITCHEN_ISLAND_TABLE', 'KITCHEN_ISLAND_TABLE', '72c23ddfa8d475a0180adfe72df09381', '{"C":["DT-底部穿枨"]}'::jsonb, '{"A":["DT-并列连体"],"F":["DT-移动"]}'::jsonb),
('KITCHEN_WALL_UNIT', 'KITCHEN_WALL_UNIT', '3e465b8156f3750c12608e0587be6ecf', '{"C":["FC-管线避让口"],"B":["FC-平行上移门","FC-越顶上翻门"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"],"A":["FC-柜式"]}'::jsonb),
('LINEN_CABINET', 'LINEN_CABINET', '8876840a9e49d4b35020127afec8d288', '{"C":["FC-上吊移门轨","FC-下承重移门轨","FC-抽屉底装滑轨","FC-抽屉侧装滑轨"],"F":["FC-可取内盘"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"],"A":["FC-柜式"]}'::jsonb),
('MIRRORED_STORAGE_CABINET', 'MIRRORED_STORAGE_CABINET', 'a13a20dd3754939f43febc0591da88bc', '{"C":["FC-上吊移门轨","FC-下承重移门轨","FC-抽屉底装滑轨","FC-抽屉侧装滑轨"],"F":["FC-抽拉穿衣镜","FC-可取内盘"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"],"A":["FC-柜式"]}'::jsonb),
('MIRROR_SET', 'MIRROR_SET', 'c0239ae310edb1aa379255228c8101a5', '{"C":["MR-折翼侧镜"],"D":["MR-隐藏挂片"]}'::jsonb, '{"C":["MR-翻镜门","MR-左铰","MR-右铰"]}'::jsonb),
('MODULAR_STORAGE_SYSTEM', 'MODULAR_STORAGE_SYSTEM', '518c72e242be2424be2cc99237f402ca', '{"B":["FC-镜面门","FC-平行上移门","FC-越顶上翻门","FC-洞洞挂板"],"C":["FC-上吊移门轨","FC-下承重移门轨","FC-背板走线缺口","FC-抽屉底装滑轨","FC-抽屉侧装滑轨"],"F":["FC-电视升降机","FC-抽拉裤架","FC-抽拉穿衣镜","FC-可取内盘"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"]}'::jsonb),
('NIGHTSTAND', 'NIGHTSTAND', '19ecc6d140a8b41970c45b414a9cdb8a', '{"C":["FC-上吊移门轨","FC-下承重移门轨","FC-背板走线缺口","FC-抽屉底装滑轨","FC-抽屉侧装滑轨"],"F":["FC-可取内盘"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"],"A":["FC-柜式"]}'::jsonb),
('OFFICE_BOOKCASE', 'DISPLAY_CABINET', '441f0e083b20581cd1cc7c812ac9a8e7', '{"B":["FC-镜面门"],"C":["FC-上吊移门轨","FC-下承重移门轨"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"],"A":["FC-柜式"]}'::jsonb),
('OUTDOOR_RUG', 'OUTDOOR_RUG', '61de3499d828e6f0e5ba8920d475c259', '{"D":["RG-网格背衬","RG-毡层背衬"],"F":["RG-可分离毯面"]}'::jsonb, '{"D":["RG-块毯胶背"],"F":["RG-非定向"]}'::jsonb),
('PANEL_TRACK_CURTAIN', 'PANEL_TRACK_CURTAIN', '1364ce249a1d79d22f965a269d43cd70', '{}'::jsonb, '{"F":["CW-上沿可调","CW-下沿可调"]}'::jsonb),
('PIVOT_WALL_MIRROR', 'PIVOT_WALL_MIRROR', '352cef6d1a4d2fac161aa5f564fa5851', '{"F":["MR-置物搁板"]}'::jsonb, '{"C":["MR-左铰","MR-右铰"]}'::jsonb),
('ROUND_DINING_TABLE', 'ROUND_DINING_TABLE', 'cb04fccbc1ce12b9c1d014d726f2a0a3', '{"B":["DT-蝶形折藏增板","DT-嵌入转盘"],"C":["DT-同步拉伸导轨"],"D":["DT-星形辐射脚"],"F":["DT-转盘可取"]}'::jsonb, '{"F":["DT-移动"]}'::jsonb),
('ROUND_RUG', 'ROUND_RUG', '1317db251717f9596457f84f65963d33', '{"D":["RG-网格背衬","RG-毡层背衬"],"F":["RG-可分离毯面"]}'::jsonb, '{"D":["RG-块毯胶背"],"F":["RG-非定向"]}'::jsonb),
('RUG_UNDERLAY', 'RUG_UNDERLAY', 'e1e38e96b66512e2ea562bdd1542f30a', '{"D":["RG-点状背衬","RG-独立毡垫","RG-发泡垫层"]}'::jsonb, '{"D":["RG-块毯胶背","RG-拼块独立背衬"],"A":["RG-拼接模块","RG-长条拼块","RG-圆拼块"],"F":["RG-拼块组合","RG-可局部换片","RG-同向拼铺","RG-交错铺装","RG-砖式交错","RG-人字铺装","RG-非定向"]}'::jsonb),
('RUNNER_RUG', 'RUNNER_RUG', '54385fc80df1e420db9b25351fcbb67f', '{"D":["RG-网格背衬","RG-毡层背衬"],"C":["RG-跨阶连续铺边"],"F":["RG-可分离毯面"]}'::jsonb, '{"D":["RG-块毯胶背"],"F":["RG-非定向"]}'::jsonb),
('SHEER_CURTAIN', 'SHEER_CURTAIN', '7de74abf3441e45e156f8e6d5eb96495', '{"B":["CW-背带暗袢"],"D":["CW-伸缩帘杆","CW-免钻撑杆"]}'::jsonb, '{"F":["CW-上沿可调","CW-下沿可调"]}'::jsonb),
('SHOE_CABINET', 'SHOE_CABINET', '6cb49e9663356d05247e2989364de150', '{"B":["FC-斜置鞋层板"],"C":["FC-上吊移门轨","FC-下承重移门轨","FC-背板走线缺口","FC-抽屉底装滑轨","FC-抽屉侧装滑轨"],"F":["FC-可取内盘"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"],"A":["FC-柜式"]}'::jsonb),
('SIDEBOARD', 'SIDEBOARD', '470c9feb8d82709a05eac6c515442a30', '{"B":["FC-平行上移门","FC-越顶上翻门"],"C":["FC-上吊移门轨","FC-下承重移门轨","FC-背板走线缺口","FC-抽屉底装滑轨","FC-抽屉侧装滑轨"],"F":["FC-电视升降机","FC-厨电抬升台","FC-内置分类桶","FC-可取内盘"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"],"A":["FC-柜式"]}'::jsonb),
('TABLE_MIRROR', 'TABLE_MIRROR', '12a3c5ba3b4be2a12c091b8552bbd368', '{"C":["MR-折翼侧镜"],"D":["MR-双柱侧轴架"],"F":["MR-置物搁板"]}'::jsonb, '{"C":["MR-左铰","MR-右铰"]}'::jsonb),
('TV_STAND', 'TV_STAND', '918bcbf965b6e52c7b203e87231da217', '{"C":["FC-上吊移门轨","FC-下承重移门轨","FC-背板走线缺口","FC-抽屉底装滑轨","FC-抽屉侧装滑轨"],"F":["FC-电视升降机","FC-可取内盘"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"]}'::jsonb),
('VANITY_MIRROR', 'VANITY_MIRROR', '5579505e7b55aa7a4ec21aebce212e5c', '{"C":["MR-折翼侧镜"],"D":["MR-双柱侧轴架","MR-隐藏挂片"],"F":["MR-置物搁板"]}'::jsonb, '{"C":["MR-翻镜门","MR-左铰","MR-右铰"]}'::jsonb),
('VERTICAL_BLIND', 'VERTICAL_BLIND', 'ffad810f13fb34ec93524616ac7cee8d', '{"F":["CW-叶片调角"]}'::jsonb, '{"F":["CW-上沿可调","CW-下沿可调"]}'::jsonb),
('WALL_FOLD_DINING_TABLE', 'WALL_FOLD_DINING_TABLE', '2c509bc7cc17ee04cf1077c618783901', '{}'::jsonb, '{"F":["DT-整组折叠"]}'::jsonb),
('WALL_TO_WALL_CARPET', 'WALL_TO_WALL_CARPET', 'b5ac5942c8a502d2f481228560c82014', '{"C":["RG-跨阶连续铺边","RG-卷材拼缝"],"D":["RG-毡层背衬"]}'::jsonb, '{"D":["RG-拼块独立背衬"],"A":["RG-拼接模块","RG-长条拼块"],"B":["RG-同向重复","RG-反向错铺"],"F":["RG-拼块组合","RG-可局部换片","RG-同向拼铺","RG-交错铺装","RG-砖式交错","RG-人字铺装","RG-非定向"]}'::jsonb),
('WARDROBE', 'WARDROBE', 'd41a977801ecabe67bbd7d2153eef15c', '{"B":["FC-斜置鞋层板"],"C":["FC-上吊移门轨","FC-下承重移门轨","FC-抽屉底装滑轨","FC-抽屉侧装滑轨"],"F":["FC-抽拉裤架","FC-抽拉穿衣镜","FC-可取内盘"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"],"A":["FC-柜式"]}'::jsonb),
('WINE_CABINET', 'WINE_CABINET', '297ee3636a9665ce0cfddf54ae62d9e4', '{"C":["FC-上吊移门轨","FC-下承重移门轨"]}'::jsonb, '{"F":["FC-升降","FC-旋转","FC-收纳","FC-可拆托盘"],"A":["FC-柜式"]}'::jsonb),
('HANGING_CHAIR', 'HANGING_CHAIR', '77906543b1dbd099441d1558c247bf0e', '{"B":["FS-张拉座面","FS-条带编织座面"],"F":["FS-无填充绷面"]}'::jsonb, '{}'::jsonb),
('WINDOW_BENCH', 'WINDOW_BENCH', '602aaa728374492d3c1cb14b91513f06', '{"B":["FS-张拉座面","FS-条带编织座面"],"F":["FS-无填充绷面","FS-上翻座盖储物"]}'::jsonb, '{}'::jsonb),
('OTTOMAN', 'OTTOMAN', '47298bb0083cd55c299acfc8e4fd9ef6', '{"B":["FS-条带编织座面"],"D":["FS-三脚支撑"],"F":["FS-上翻座盖储物","FS-椅裙"]}'::jsonb, '{}'::jsonb),
('DINING_BENCH', 'DINING_BENCH', 'd67708b6b93ac484f4f7856b67f4527c', '{"D":["FS-箱体承托"],"B":["FS-交叉靠背","FS-穿绳座面","FS-独立座垫"],"F":["FS-上翻座盖储物"]}'::jsonb, '{}'::jsonb),
('VANITY_STOOL', 'VANITY_STOOL', '87259f8eb7e2601dcc87518fd48dc937', '{"D":["FS-箱体承托","FS-三脚支撑"],"B":["FS-穿绳座面","FS-独立座垫"],"F":["FS-上翻座盖储物","FS-椅裙"]}'::jsonb, '{}'::jsonb),
('STOOL', 'STOOL', 'c12a9f84fc548aee34a4da933cb51df7', '{"D":["FS-箱体承托","FS-三脚支撑"],"B":["FS-穿绳座面","FS-独立座垫"],"F":["FS-上翻座盖储物"]}'::jsonb, '{}'::jsonb),
('POUF', 'POUF', '6a792796456121eab8f009f90f915e28', '{"D":["FS-箱体承托"],"F":["FS-上翻座盖储物"]}'::jsonb, '{}'::jsonb),
('HIGH_CHAIR', 'HIGH_CHAIR', '24167cc2782b84dadad91c52017b1f10', '{"D":["FS-腿间横撑","FS-折叠平行架"],"C":["FS-可调脚踏板"]}'::jsonb, '{}'::jsonb),
('CHAIR_LOUNGER', 'CHAIR_LOUNGER', 'fba90c9acca17cb7a5a77026ed130fb1', '{"D":["FS-腿间横撑"],"B":["FS-独立座垫"],"C":["FS-扶手软垫"]}'::jsonb, '{}'::jsonb),
('COUNTER_STOOL', 'COUNTER_STOOL', 'a18a50c8195074f52cf7c6c63f0a0a12', '{"D":["BS-长梁承重","BS-悬臂架","BS-腿间加固撑"],"B":["BS-编绳座面"],"C":["BS-半环脚踏"],"F":["BS-多人共座"]}'::jsonb, '{}'::jsonb),
('BUNK_BED', 'BUNK_BED', '877fdacc141b7b8a8cb447df7487f212', '{"D":["BD-中梁支撑","BD-床板高度可调"],"A":["BD-屋架床"],"B":["BD-藤编床头"],"C":["BD-踏步柜梯","BD-床侧滑梯","BD-一体下铺书桌"]}'::jsonb, '{}'::jsonb),
('LOFT_BED', 'LOFT_BED', '69f9760fce2449ea0ff69e41a0ea0e53', '{"D":["BD-中梁支撑","BD-床板高度可调"],"A":["BD-屋架床"],"B":["BD-藤编床头"],"C":["BD-踏步柜梯","BD-床侧滑梯","BD-一体下铺书桌"]}'::jsonb, '{}'::jsonb),
('DIVAN_BASE', 'DIVAN_BASE', '9c38341d86af58791aff730822bfea91', '{"D":["BD-中梁支撑","BD-中部支撑脚"],"F":["BD-左右独立调姿"]}'::jsonb, '{}'::jsonb),
('MEDIA_CART', 'MEDIA_CART', '577685b98bc66fc9f6edafe0f9798094', '{"C":["OF-前缘挡条"]}'::jsonb, '{}'::jsonb),
('BAMBOO_BLIND', 'BAMBOO_BLIND', 'b07b09a5e829127d714abfacc98446fa', '{"B":["CW-底部配重杆"],"F":["CW-无拉绳升降"]}'::jsonb, '{}'::jsonb),
('DINING_CHAIR', 'DINING_CHAIR', '2c9f0ffa6575a7d2b7797e4249096819', '{"B":["FS-交叉靠背","FS-穿绳座面","FS-独立座垫"],"C":["FS-扶手软垫"],"D":["FS-三脚支撑"],"F":["FS-椅裙"]}'::jsonb, '{}'::jsonb),
('ARMCHAIR', 'ARMCHAIR', 'd6fde81c86015eea4c425cb8a14c2742', '{"B":["FS-交叉靠背","FS-穿绳座面","FS-独立座垫"],"C":["FS-扶手软垫"],"D":["FS-滑翔摇架"],"F":["FS-椅裙"]}'::jsonb, '{}'::jsonb),
('ACCENT_CHAIR', 'ACCENT_CHAIR', 'd1bb3baf68fbd4fb64791c816e09d6dd', '{"B":["FS-交叉靠背","FS-穿绳座面","FS-独立座垫"],"C":["FS-扶手软垫"],"D":["FS-三脚支撑"],"F":["FS-椅裙"]}'::jsonb, '{}'::jsonb),
('OFFICE_LOUNGE_SEATING', 'LOUNGE_CHAIR', '6e1c8e1297c23abbcd8bcb43e79bb828', '{"B":["FS-交叉靠背","FS-穿绳座面","FS-独立座垫"],"C":["FS-扶手软垫"],"D":["FS-三脚支撑","FS-滑翔摇架"],"F":["FS-椅裙"]}'::jsonb, '{}'::jsonb),
('ROCKING_CHAIR', 'ROCKING_CHAIR', '78f5b159472fbfebc481e2644ecf33fb', '{"B":["FS-交叉靠背","FS-穿绳座面","FS-独立座垫"],"C":["FS-扶手软垫"],"D":["FS-滑翔摇架"],"F":["FS-椅裙"]}'::jsonb, '{}'::jsonb),
('FOLDING_CHAIR', 'FOLDING_CHAIR', '0cf686680ce3f25e66a70705cbfd5b01', '{"B":["FS-交叉靠背","FS-穿绳座面","FS-独立座垫"],"C":["FS-扶手软垫"],"D":["FS-折叠平行架"],"F":["FS-椅裙"]}'::jsonb, '{}'::jsonb),
('SHOE_BENCH', 'SHOE_BENCH', 'd019293f17205582b64b87733666587d', '{"B":["FS-穿绳座面","FS-独立座垫"],"F":["FS-上翻座盖储物"]}'::jsonb, '{}'::jsonb),
('OFFICE_LOUNGE_SEATING', 'BENCH', '2b919ea23fffbec2797a628a09c138ab', '{"B":["FS-穿绳座面","FS-独立座垫"],"F":["FS-上翻座盖储物","FS-椅裙"]}'::jsonb, '{}'::jsonb),
('SUN_LOUNGER', 'SUN_LOUNGER', '216a81fb45fcbec251af3287d963ea14', '{"B":["FS-独立座垫"],"C":["FS-扶手软垫"],"D":["FS-折叠平行架"]}'::jsonb, '{}'::jsonb),
('OFFICE_LOUNGE_SEATING', 'BAR_CHAIR', '5b47ffa1bf27a2b0747d5e70e1327ec7', '{"B":["BS-编绳座面"],"C":["BS-半环脚踏"],"D":["BS-悬臂架","BS-腿间加固撑"]}'::jsonb, '{}'::jsonb),
('ADJUSTABLE_STOOL', 'ADJUSTABLE_STOOL', 'c2fb12586e1302b86f8f985d6d345ec7', '{"B":["BS-编绳座面"],"C":["BS-半环脚踏"],"D":["BS-腿间加固撑"]}'::jsonb, '{}'::jsonb),
('OFFICE_LOUNGE_SEATING', 'BAR_STOOL', '3a99df687114334875530e95ac33d8e2', '{"B":["BS-编绳座面"],"C":["BS-半环脚踏"],"D":["BS-悬臂架","BS-腿间加固撑"]}'::jsonb, '{}'::jsonb),
('BACKLESS_STOOL', 'BACKLESS_STOOL', 'c530c99714823d49e53669de14505807', '{"B":["BS-编绳座面"],"C":["BS-半环脚踏"],"D":["BS-悬臂架","BS-腿间加固撑"],"F":["BS-多人共座"]}'::jsonb, '{}'::jsonb),
('OFFICE_SOFA', 'STRAIGHT_SOFA', 'd9764f020df86fa4fc34fc7d2598ca3c', '{"B":["SF-通长坐垫","SF-分席坐垫","SF-靠背前后移位"],"C":["SF-可调扶手","SF-扶手杯座"],"F":["SF-座深伸缩","SF-垂边裙摆"]}'::jsonb, '{}'::jsonb),
('LOVESEAT', 'LOVESEAT', 'a9a18aadc96bcdb93780ece2a60c421b', '{"B":["SF-通长坐垫","SF-分席坐垫","SF-靠背前后移位"],"C":["SF-可调扶手","SF-扶手杯座"],"F":["SF-座深伸缩","SF-垂边裙摆"]}'::jsonb, '{}'::jsonb),
('OFFICE_SOFA', 'MODULAR_SOFA', '665c416b3ce83382236acb78f7aae4bd', '{"B":["SF-通长坐垫","SF-分席坐垫","SF-靠背前后移位"],"C":["SF-可调扶手","SF-扶手杯座"],"D":["SF-滑出抬升床架"],"F":["SF-贵妃位可换向","SF-座深伸缩","SF-靠墙前移躺","SF-垂边裙摆"]}'::jsonb, '{}'::jsonb),
('OFFICE_SOFA', 'SECTIONAL_SOFA', '11a5af2da7b391a57e9ab88af214242e', '{"B":["SF-通长坐垫","SF-分席坐垫","SF-靠背前后移位"],"C":["SF-可调扶手","SF-扶手杯座"],"D":["SF-滑出抬升床架"],"F":["SF-贵妃位可换向","SF-座深伸缩","SF-垂边裙摆"]}'::jsonb, '{}'::jsonb),
('SOFA_BED', 'SOFA_BED', '9c7913f66af851d4a439b0a511a87ae0', '{"B":["SF-通长坐垫","SF-分席坐垫","SF-靠背前后移位"],"C":["SF-可调扶手","SF-扶手杯座"],"D":["SF-滑出抬升床架"],"F":["SF-贵妃位可换向","SF-靠背放平成床","SF-座深伸缩","SF-垂边裙摆"]}'::jsonb, '{}'::jsonb),
('CURVED_SOFA', 'CURVED_SOFA', '6320226c7412355aab305af2a327c62d', '{"B":["SF-通长坐垫","SF-分席坐垫","SF-靠背前后移位"],"C":["SF-可调扶手","SF-扶手杯座"],"F":["SF-座深伸缩","SF-垂边裙摆"]}'::jsonb, '{}'::jsonb),
('CHAISE_SOFA', 'CHAISE_SOFA', '640b89ebaa8ef5719a2805151ec40033', '{"B":["SF-通长坐垫","SF-靠背前后移位"],"C":["SF-可调扶手","SF-扶手杯座"],"F":["SF-贵妃位可换向","SF-座深伸缩","SF-垂边裙摆"]}'::jsonb, '{}'::jsonb),
('BACK_TO_BACK_SOFA', 'BACK_TO_BACK_SOFA', 'cdd04a60e2eea6c05de63217c58098fa', '{"B":["SF-通长坐垫","SF-分席坐垫"]}'::jsonb, '{}'::jsonb),
('OFFICE_SOFA', 'LOUNGE_BOOTH', '577e284c291bdfde8da1fbf8972573ff', '{"B":["SF-通长坐垫","SF-分席坐垫"],"C":["SF-扶手杯座"]}'::jsonb, '{}'::jsonb),
('RECLINER_SOFA', 'RECLINER_SOFA', '6d8c039f86ae53fefb212d780b843af4', '{"B":["SF-分席坐垫","SF-靠背前后移位"],"C":["SF-可调扶手","SF-扶手杯座"],"F":["SF-座深伸缩","SF-靠墙前移躺","SF-垂边裙摆"]}'::jsonb, '{}'::jsonb),
('OFFICE_SOFA', 'SINGLE_SOFA', '9d413057e9f10457db5771b6d5dc4cef', '{"B":["SF-靠背前后移位"],"C":["SF-可调扶手","SF-扶手杯座"],"F":["SF-座深伸缩","SF-靠墙前移躺","SF-垂边裙摆"]}'::jsonb, '{}'::jsonb),
('INTEGRATED_CAFE_SET', 'PICNIC_TABLE_SET', '95c07c7d80645556aa1d2b2abf503314', '{"C":["DT-底部穿枨"],"D":["DT-斜撑排架"]}'::jsonb, '{}'::jsonb),
('COLLABORATION_TABLE', 'COFFEE_TABLE', 'afdc709f5cb821e5197299d746d3bcfe', '{"B":["TB-对开滑盖"],"C":["TB-托盘提手"],"D":["TB-连杆前移升架","TB-镂空篮筐底座"],"F":["TB-可摘盖储物"]}'::jsonb, '{}'::jsonb),
('COLLABORATION_TABLE', 'SIDE_TABLE', '85f1f016a64ea216169303e27195ce57', '{"C":["TB-托盘提手"],"D":["TB-连杆前移升架","TB-镂空篮筐底座"],"F":["TB-可摘盖储物"]}'::jsonb, '{}'::jsonb),
('END_TABLE', 'END_TABLE', '67f527abb9c405d8bd5a9fb804616fae', '{"C":["TB-托盘提手"],"D":["TB-连杆前移升架","TB-镂空篮筐底座"],"F":["TB-可摘盖储物"]}'::jsonb, '{}'::jsonb),
('CONSOLE_TABLE', 'CONSOLE_TABLE', '851a4d9e5d7a5468f3c7b3e87ad28c16', '{"C":["TB-托盘提手"],"D":["TB-镂空篮筐底座"]}'::jsonb, '{}'::jsonb),
('NESTING_TABLE', 'NESTING_TABLE', 'e4f215c318e109d99ae87f0458854679', '{"C":["TB-托盘提手"],"D":["TB-镂空篮筐底座"]}'::jsonb, '{}'::jsonb),
('DRUM_TABLE', 'DRUM_TABLE', '682fe9a569e22edb76a4b0fdfb3acea7', '{"C":["TB-托盘提手"],"D":["TB-镂空篮筐底座"],"F":["TB-可摘盖储物"]}'::jsonb, '{}'::jsonb),
('PEDESTAL_TABLE', 'PEDESTAL_TABLE', '4ec5e8012a01f507242448c8d1e4102c', '{"C":["TB-托盘提手"],"F":["TB-可摘盖储物"]}'::jsonb, '{}'::jsonb),
('MAIL_STORAGE', 'OPEN_SHELVING_UNIT', 'be8507dbae290a78c9b98c9418dd6c36', '{"B":["FC-洞洞挂板"]}'::jsonb, '{}'::jsonb),
('UPHOLSTERED_BED', 'UPHOLSTERED_BED', '7e7708e023e8b6524f27dbef918ad8d0', '{"A":["BD-圆床"],"B":["BD-藤编床头"],"D":["BD-中部支撑脚"]}'::jsonb, '{}'::jsonb),
('PLATFORM_BED', 'PLATFORM_BED', 'd60fbfb242e92bb67817fae62445a467', '{"A":["BD-圆床"],"B":["BD-藤编床头"],"D":["BD-中部支撑脚"]}'::jsonb, '{}'::jsonb),
('STORAGE_BED', 'STORAGE_BED', 'd3277fbbb0de0e57104081faa2632f31', '{"A":["BD-圆床"],"B":["BD-藤编床头"],"D":["BD-中部支撑脚"]}'::jsonb, '{}'::jsonb),
('KIDS_BED', 'KIDS_BED', '5050544cead5a1a43e86c5decc40e15f', '{"A":["BD-圆床","BD-屋架床"],"B":["BD-藤编床头"],"C":["BD-顶框连杆","BD-踏步柜梯","BD-床侧滑梯","BD-一体下铺书桌"],"D":["BD-中部支撑脚","BD-床板高度可调"],"F":["BD-床长可伸缩"]}'::jsonb, '{}'::jsonb),
('CANOPY_BED', 'CANOPY_BED', '505742c211b8bd5e7d54556c8b9b7acf', '{"A":["BD-屋架床"],"B":["BD-藤编床头"],"C":["BD-顶框连杆"],"D":["BD-中部支撑脚"]}'::jsonb, '{}'::jsonb),
('DAY_BED', 'DAY_BED', 'b09277f1966d61886c7e62e5904ea4df', '{"B":["BD-藤编床头"],"C":["BD-顶框连杆"],"D":["BD-中部支撑脚"],"F":["BD-床长可伸缩"]}'::jsonb, '{}'::jsonb),
('TRUNDLE_BED', 'TRUNDLE_BED', 'dd77241b8352a49d71c5e01cedcc370f', '{"B":["BD-藤编床头"],"D":["BD-中部支撑脚"]}'::jsonb, '{}'::jsonb),
('CRIB', 'CRIB', 'd003e5294afe6c91471dc4d3f8672a02', '{"D":["BD-床板高度可调"],"F":["BD-床长可伸缩"]}'::jsonb, '{}'::jsonb),
('ADJUSTABLE_BED', 'ADJUSTABLE_BED', '3c5303da49691e25264a07721a4646f1', '{"F":["BD-左右独立调姿"]}'::jsonb, '{}'::jsonb),
('MURPHY_BED', 'MURPHY_BED', '8c60c6148a0d1dfa810cb4e567a822f4', '{"F":["BD-床桌联动"]}'::jsonb, '{}'::jsonb),
('AIR_MATTRESS', 'AIR_MATTRESS', 'fd3cbbae5537c776a100bc2201f6e47d', '{"B":["MT-连续方格气室"],"F":["MT-内置充气泵"]}'::jsonb, '{}'::jsonb),
('SPLIT_MATTRESS', 'SPLIT_MATTRESS', '91fa609ed572b3192295df6dfc961afe', '{"C":["MT-拉链拼床"],"D":["MT-独立袋装弹簧","MT-连结式弹簧","MT-围边支撑条"],"F":["MT-双面不同硬度"]}'::jsonb, '{}'::jsonb),
('HYBRID_MATTRESS', 'HYBRID_MATTRESS', '65e05397110f3307191ceb987cd34ce8', '{"C":["MT-拉链拼床"],"D":["MT-独立袋装弹簧","MT-连结式弹簧","MT-围边支撑条"],"F":["MT-双面不同硬度"]}'::jsonb, '{}'::jsonb),
('SPRING_MATTRESS', 'SPRING_MATTRESS', 'f164d310d7ec4fbc9237e0629e2bb967', '{"C":["MT-拉链拼床"],"D":["MT-独立袋装弹簧","MT-连结式弹簧","MT-围边支撑条"],"F":["MT-双面不同硬度"]}'::jsonb, '{}'::jsonb),
('FOAM_MATTRESS', 'FOAM_MATTRESS', '192fe3c9892e1886f15a328db3df6303', '{"C":["MT-拉链拼床"],"D":["MT-围边支撑条"],"F":["MT-双面不同硬度"]}'::jsonb, '{}'::jsonb),
('LATEX_MATTRESS', 'LATEX_MATTRESS', '8348389ff7b4f872e07272bd1ce20571', '{"C":["MT-拉链拼床"],"D":["MT-围边支撑条"],"F":["MT-双面不同硬度"]}'::jsonb, '{}'::jsonb),
('KIDS_MATTRESS', 'KIDS_MATTRESS', '17e4f750d65ccb7dd35d6ec84f8ddf5c', '{"D":["MT-独立袋装弹簧","MT-连结式弹簧","MT-围边支撑条"],"F":["MT-双面不同硬度"]}'::jsonb, '{}'::jsonb),
('CUSTOM_SHAPE_MATTRESS', 'CUSTOM_SHAPE_MATTRESS', '06ee5642c05beb0bba0bd171d7df9cc3', '{"D":["MT-独立袋装弹簧","MT-连结式弹簧","MT-围边支撑条"],"F":["MT-双面不同硬度"]}'::jsonb, '{}'::jsonb),
('FIBER_CORE_MATTRESS', 'FIBER_CORE_MATTRESS', 'a0a665580cb9d4446a97fc50ad3fb36b', '{"D":["MT-围边支撑条"],"F":["MT-双面不同硬度"]}'::jsonb, '{}'::jsonb),
('MATTRESS_TOPPER', 'MATTRESS_TOPPER', '9dbacdeac5236d78ceb3bfcef6bdeef5', '{"F":["MT-双面不同硬度"]}'::jsonb, '{}'::jsonb),
('FOLDING_MATTRESS', 'FOLDING_MATTRESS', '35e37d090a28acd430c6f62a03ba1fca', '{"F":["MT-双面不同硬度"]}'::jsonb, '{}'::jsonb),
('DRESSING_TABLE', 'DRESSING_TABLE', '4453946b111441e2178f6d71bf87cebe', '{"B":["DK-翻盖藏镜"],"C":["DK-侧挂主机架","DK-台下线篮"]}'::jsonb, '{}'::jsonb),
('WRITING_DESK', 'WRITING_DESK', '5af016e9f5a4cd0a9aee65426e841e82', '{"B":["DK-翻盖藏镜"],"C":["DK-侧挂主机架","DK-台下线篮"],"D":["DK-偏心立柱脚"],"F":["DK-桌高记忆","DK-桌面角度调节"]}'::jsonb, '{}'::jsonb),
('COMPUTER_DESK', 'COMPUTER_DESK', '26f1c4b865b6e14f7511bf361f2f9848', '{"C":["DK-侧挂主机架","DK-耳机挂钩","DK-台下线篮"],"D":["DK-偏心立柱脚"],"F":["DK-桌高记忆"]}'::jsonb, '{}'::jsonb),
('KIDS_STUDY_DESK', 'KIDS_STUDY_DESK', 'aeb1bba8e18b9ac4e3ebae977d07586c', '{"C":["DK-侧挂主机架","DK-台下线篮"],"D":["DK-偏心立柱脚"],"F":["DK-桌高记忆","DK-桌面角度调节"]}'::jsonb, '{}'::jsonb),
('CORNER_DESK', 'CORNER_DESK', '058d1d51f8e0665a38e96513dfbfb511', '{"C":["DK-侧挂主机架","DK-台下线篮"]}'::jsonb, '{}'::jsonb),
('GAMING_DESK', 'GAMING_DESK', 'b7e208d54932787195aeb290c4dbc0d1', '{"C":["DK-侧挂主机架","DK-耳机挂钩","DK-台下线篮"],"D":["DK-偏心立柱脚"],"F":["DK-桌高记忆"]}'::jsonb, '{}'::jsonb),
('HOME_SIT_STAND_DESK', 'HOME_SIT_STAND_DESK', 'f956f1e8a8b81471bf628fd629c3260e', '{"C":["DK-侧挂主机架","DK-耳机挂钩","DK-台下线篮"],"D":["DK-偏心立柱脚"],"F":["DK-桌高记忆"]}'::jsonb, '{}'::jsonb),
('DRAFTING_TABLE', 'DRAFTING_TABLE', 'da490338539234df3fd0a762960d385e', '{"F":["DK-桌面角度调节"]}'::jsonb, '{}'::jsonb),
('WALL_DESK', 'WALL_DESK', 'c922d49911d4669a6a3f48aebde6f759', '{"F":["DK-桌面角度调节"]}'::jsonb, '{}'::jsonb),
('TASK_CHAIR', 'TASK_CHAIR', '8336dcc8f9d0688f5d74746667b984dd', '{"B":["OF-分离头靠"],"C":["OF-可调腰托"],"D":["OF-前后滑座导轨"],"F":["OF-后仰阻力调节"]}'::jsonb, '{}'::jsonb),
('EXECUTIVE_CHAIR', 'EXECUTIVE_CHAIR', '5d806fb2f0e2e13985060c0395e7cafe', '{"B":["OF-分离头靠"],"C":["OF-可调腰托"],"D":["OF-前后滑座导轨"],"F":["OF-后仰阻力调节"]}'::jsonb, '{}'::jsonb),
('GUEST_CHAIR', 'GUEST_CHAIR', '1ed60822e5607dbb6fb2df1a9ede7d50', '{"B":["OF-分离头靠"]}'::jsonb, '{}'::jsonb),
('GUEST_CHAIR', 'MEETING_CHAIR', 'be43287f12bea6fff78c55817a26eefb', '{"B":["OF-分离头靠"],"C":["OF-可调腰托"],"D":["OF-前后滑座导轨"],"F":["OF-后仰阻力调节"]}'::jsonb, '{}'::jsonb),
('GUEST_CHAIR', 'TRAINING_CHAIR', 'b7d5da5da42f738ca2e67f751493cb68', '{"B":["OF-分离头靠"]}'::jsonb, '{}'::jsonb),
('WORKSTATION', 'WORKSTATION', 'c4a1e33c7565b1201f737cca33efd707', '{"F":["OF-独立升降工位"],"C":["OF-桌下吊篮"]}'::jsonb, '{}'::jsonb),
('STAFF_DESK', 'STAFF_DESK', '058ea8f8d450b2b8bcfd6632bfa3b883', '{"F":["OF-独立升降工位"],"C":["OF-桌下吊篮"]}'::jsonb, '{}'::jsonb),
('HEIGHT_ADJUSTABLE_DESK', 'HEIGHT_ADJUSTABLE_DESK', 'aa4b1a220cf7f6df0c25020e7663468a', '{"F":["OF-独立升降工位"],"C":["OF-桌下吊篮"]}'::jsonb, '{}'::jsonb),
('EXECUTIVE_DESK', 'EXECUTIVE_DESK', '6dbceada3604ce516430067152324680', '{"C":["OF-桌下吊篮"]}'::jsonb, '{}'::jsonb),
('EXECUTIVE_DESK', 'MANAGER_DESK', 'd2f6984e515a81d6d1cf93384054606d', '{"C":["OF-桌下吊篮"]}'::jsonb, '{}'::jsonb),
('CONFERENCE_TABLE', 'CONFERENCE_TABLE', 'cb4649697b301d10a743987c289684a3', '{"C":["OF-桌下吊篮","OF-折板锁扣"]}'::jsonb, '{}'::jsonb),
('HUDDLE_TABLE', 'HUDDLE_TABLE', 'f0f430ac08bda8657ca3c4a7e616fdef', '{"C":["OF-桌下吊篮","OF-折板锁扣"]}'::jsonb, '{}'::jsonb),
('TRAINING_TABLE', 'TRAINING_TABLE', 'c4dde81bbbf0b561dd38b2b87d1752e0', '{"C":["OF-桌下吊篮","OF-折板锁扣"]}'::jsonb, '{}'::jsonb),
('CONTROL_CONSOLE', 'CONTROL_CONSOLE', '2024c51f53f307da71519a82d2a2b18b', '{"C":["OF-桌下吊篮"]}'::jsonb, '{}'::jsonb),
('COLLABORATION_BOARD', 'COLLABORATION_BOARD', '7e75d0fa68044c80d6b02590c6448f53', '{"F":["OF-双面翻板"]}'::jsonb, '{}'::jsonb),
('ACOUSTIC_POD', 'ACOUSTIC_POD', 'bc8fa6cc2ee842dcb3e44282a141ca2d', '{"F":["OF-舱内换气扇"]}'::jsonb, '{}'::jsonb),
('FLOOR_PARTITION', 'FIXED_SCREEN', 'a7a65931028338480a3b63a9522dda6d', '{"B":["PD-上下分段屏"],"C":["PD-调平顶撑"],"D":["PD-无轨自立底脚"],"F":["PD-可钉贴面"]}'::jsonb, '{}'::jsonb),
('FLOOR_PARTITION', 'MOBILE_SCREEN', '22f924317b726495b308984da39d5503', '{"B":["PD-上下分段屏"],"D":["PD-无轨自立底脚"],"F":["PD-可钉贴面"]}'::jsonb, '{}'::jsonb),
('FLOOR_PARTITION', 'FOLDING_SCREEN', 'cb94f681bac09f2798ebdd0542eb4467', '{"B":["PD-上下分段屏"],"D":["PD-无轨自立底脚"],"F":["PD-可钉贴面"]}'::jsonb, '{}'::jsonb),
('FLOOR_PARTITION', 'ACOUSTIC_PARTITION', 'e9cdd3b7c3903e366401eee0a4ae794e', '{"B":["PD-上下分段屏"],"D":["PD-无轨自立底脚"],"F":["PD-可钉贴面"]}'::jsonb, '{}'::jsonb),
('ROOM_DIVIDER', 'ROOM_DIVIDER', '2ac3276de65eb610c399b962488a7e86', '{"B":["PD-上下分段屏","PD-垂挂条片"],"C":["PD-调平顶撑"],"D":["PD-无轨自立底脚"],"F":["PD-可钉贴面"]}'::jsonb, '{}'::jsonb),
('GRILLE_PARTITION', 'GRILLE_PARTITION', 'f3caccd227310d3b439bc4666baccfb7', '{"B":["PD-上下分段屏","PD-垂挂条片"],"C":["PD-调平顶撑"],"D":["PD-无轨自立底脚"],"F":["PD-可钉贴面"]}'::jsonb, '{}'::jsonb),
('FLOOR_PARTITION', 'SLIDING_PARTITION', '97b93b36fd71ed8a6c08f461340e906d', '{"B":["PD-上下分段屏"],"C":["PD-联动滑轮"]}'::jsonb, '{}'::jsonb),
('DESK_SCREEN', 'DESK_SCREEN', 'd2303aea69a9a14a3f91953ff81b7808', '{"B":["PD-上下分段屏"],"F":["PD-可钉贴面"]}'::jsonb, '{}'::jsonb),
('OPERABLE_PARTITION', 'OPERABLE_PARTITION', 'f78e2c4ddc4ae0261b61cb9d2767cd70', '{"B":["PD-上下分段屏"],"C":["PD-联动滑轮"]}'::jsonb, '{}'::jsonb),
('HANGING_DIVIDER', 'HANGING_DIVIDER', 'f8ecaf425ebfdfba778e57c7c0384ec2', '{"B":["PD-垂挂条片"],"F":["PD-可钉贴面"]}'::jsonb, '{}'::jsonb),
('RECESSED_LIGHT', 'RECESSED_LIGHT', '8fdc834775764e2a3fe7e4bb6981e6a2', '{"A":["LT-筒形嵌灯"],"B":["LT-深藏光源"],"F":["LT-色温可调"]}'::jsonb, '{}'::jsonb),
('CABINET_LIGHT', 'CABINET_LIGHT', 'cf6624cc878174166004b02b2c74b6e0', '{"A":["LT-筒形嵌灯"],"B":["LT-深藏光源","LT-线性连续光面"],"D":["LT-背胶贴装","LT-磁吸底座"],"F":["LT-感应亮灭","LT-色温可调","LT-脱离外接电源照明"]}'::jsonb, '{}'::jsonb),
('LOW_LEVEL_STEP_LIGHT', 'LOW_LEVEL_STEP_LIGHT', 'e812b3789ff9e77a2b45ae6f29383eef', '{"A":["LT-筒形嵌灯"],"B":["LT-深藏光源"],"D":["LT-背胶贴装"],"F":["LT-感应亮灭"]}'::jsonb, '{}'::jsonb),
('TRACK_LIGHT', 'TRACK_LIGHT', 'bf1a1a3eaf58d073f0a5bbc8e2a0eff5', '{"B":["LT-深藏光源","LT-线性连续光面"],"F":["LT-色温可调"]}'::jsonb, '{}'::jsonb),
('CEILING_LIGHT', 'CEILING_LIGHT', '0dd48a65a8f5ed9b6a5e79a552b5be93', '{"B":["LT-深藏光源","LT-线性连续光面"],"F":["LT-感应亮灭","LT-色温可调"]}'::jsonb, '{}'::jsonb),
('PENDANT_LIGHT', 'PENDANT_LIGHT', 'f62df2f499c90ea76e36d238e85f9c39', '{"B":["LT-深藏光源","LT-线性连续光面"],"F":["LT-色温可调"]}'::jsonb, '{}'::jsonb),
('FLEX_LED_STRIP', 'FLEX_LED_STRIP', '7911da949e6f63495a24e551fca6fe37', '{"B":["LT-线性连续光面"],"D":["LT-背胶贴装"],"F":["LT-色温可调","LT-按标记裁剪"]}'::jsonb, '{}'::jsonb),
('VANITY_LIGHT', 'VANITY_LIGHT', '10b253536b678f3df57ff4aa59c21e2f', '{"B":["LT-线性连续光面"],"D":["LT-背胶贴装","LT-磁吸底座"],"F":["LT-感应亮灭","LT-色温可调"]}'::jsonb, '{}'::jsonb),
('WALL_LIGHT', 'WALL_LIGHT', '8c86e68baab3f45a66228f8c20428846', '{"B":["LT-线性连续光面"],"D":["LT-磁吸底座"],"F":["LT-感应亮灭","LT-色温可调","LT-脱离外接电源照明"]}'::jsonb, '{}'::jsonb),
('TABLE_LAMP', 'TABLE_LAMP', '6154fdfda428836ad2e6268b1495efdb', '{"C":["LT-独立提环"],"D":["LT-磁吸底座"],"F":["LT-色温可调","LT-脱离外接电源照明"]}'::jsonb, '{}'::jsonb),
('DECORATIVE_LIGHT', 'DECORATIVE_LIGHT', '8539d8c8ade525e76326c931d5f5840b', '{"C":["LT-独立提环"],"D":["LT-背胶贴装","LT-磁吸底座"],"F":["LT-感应亮灭","LT-色温可调","LT-脱离外接电源照明"]}'::jsonb, '{}'::jsonb),
('OUTDOOR_LIGHT', 'OUTDOOR_LIGHT', '4c2923cccaaa5c427ac3e44104a97e49', '{"C":["LT-独立提环"],"F":["LT-感应亮灭","LT-脱离外接电源照明"]}'::jsonb, '{}'::jsonb),
('GARDEN_LIGHT', 'GARDEN_LIGHT', 'ac8b0c723104a8ff534023ee17b61b3e', '{"C":["LT-独立提环"],"F":["LT-感应亮灭","LT-脱离外接电源照明"]}'::jsonb, '{}'::jsonb),
('FLOOR_LAMP', 'FLOOR_LAMP', '6aafa24d1a14c35dfc28caddec9e78a6', '{"C":["LT-独立提环"],"F":["LT-色温可调","LT-脱离外接电源照明"]}'::jsonb, '{}'::jsonb),
('CLAMP_LIGHT', 'CLAMP_LIGHT', '61020b0e7500b3124092d46813872ada', '{"D":["LT-磁吸底座"],"F":["LT-色温可调"]}'::jsonb, '{}'::jsonb),
('CHANDELIER', 'CHANDELIER', 'a5946d959c0e0a96ee17352bc9c6769f', '{"F":["LT-色温可调"]}'::jsonb, '{}'::jsonb),
('WALL_MIRROR', 'WALL_MIRROR', 'b9a0ba29218d36880b9d64a9365f8c5b', '{"C":["MR-折翼侧镜"],"D":["MR-门后挂钩","MR-隐藏挂片"],"F":["MR-置物搁板"]}'::jsonb, '{}'::jsonb),
('LIGHTED_MIRROR', 'LIGHTED_MIRROR', 'db31132c6d89043b1dad3292601fc71b', '{"C":["MR-折翼侧镜"],"D":["MR-双柱侧轴架","MR-隐藏挂片"],"F":["MR-置物搁板"]}'::jsonb, '{}'::jsonb),
('CARPET_TILE', 'CARPET_TILE', '605705273cf07f7caf22384fa6199759', '{"D":["RG-毡层背衬"]}'::jsonb, '{}'::jsonb),
('CELLULAR_SHADE', 'CELLULAR_SHADE', '514eb1409809843de037c5c3122ccbee', '{"B":["CW-蜂巢截面"],"F":["CW-无拉绳升降"]}'::jsonb, '{}'::jsonb),
('ZEBRA_BLIND', 'ZEBRA_BLIND', 'ad0155626ba88f136811ae7b2bcc0b0f', '{"B":["CW-透遮相间帘面"],"F":["CW-无拉绳升降","CW-双层错位调光"]}'::jsonb, '{}'::jsonb),
('VENETIAN_BLIND', 'VENETIAN_BLIND', '596df981922cefe5b3efc7dac2cee085', '{"C":["CW-叶片联动杆"],"F":["CW-叶片调角","CW-无拉绳升降"]}'::jsonb, '{}'::jsonb),
('CURTAIN_TRACK', 'CURTAIN_TRACK', '5ef57f06f01fc6afc3d77bd6c38718bc', '{"D":["CW-伸缩帘杆","CW-免钻撑杆"]}'::jsonb, '{}'::jsonb),
('ROLLER_BLIND', 'ROLLER_BLIND', 'fe1ef703dda8f8cd7685673d031782a6', '{"F":["CW-无拉绳升降"]}'::jsonb, '{}'::jsonb),
('ROMAN_SHADE', 'ROMAN_SHADE', '9324f3fbd0a18c9f3ef2d044ea5a3fb0', '{"F":["CW-无拉绳升降"]}'::jsonb, '{}'::jsonb)
)
UPDATE knowledge_six_dim_profile d SET dims = d.dims || (
  SELECT jsonb_object_agg(a.dim, jsonb_set(a.value, '{optionCodes}',
    ((a.value->'optionCodes') - ARRAY(SELECT jsonb_array_elements_text(p.remove_codes->a.dim)))
      || coalesce(p.extra->a.dim, '[]'::jsonb)))
  FROM jsonb_each(d.dims) a(dim,value)
  WHERE jsonb_exists(p.extra,a.dim) OR jsonb_exists(p.remove_codes,a.dim)
)
FROM additions p
WHERE d.profile_code=p.profile AND d.product_type_code=p.product
  AND md5(jsonb_build_array(d.profile_name,d.dims,d.layout_note)::text)=p.previous_hash
  AND NOT EXISTS (
    SELECT 1 FROM jsonb_each(p.extra) a(dim,codes)
    CROSS JOIN LATERAL jsonb_array_elements_text(a.codes) t(code)
    WHERE NOT EXISTS (SELECT 1 FROM category_dict c
      WHERE c.dict_type='six_dim_'||a.dim AND c.dict_code=t.code AND c.status='active'
        AND c.parent_code=left(t.code,2) AND c.dict_name=substr(t.code,4))
  );
-- END DAILY STRUCTURES

UPDATE six_dim_schema s SET label = revised.label, description = revised.description
FROM (VALUES
('FS', 'A', '整体形态', '看正常使用时的承坐面。圆座和椭圆看俯视长短轴，长凳沿左右延伸，躺椅沿腿部方向延伸。座高与席数另记。', '从正常使用姿态识别坐具主轮廓，例如桶形、马鞍座、长凳。单座与多座以规格确认，前倾或可折叠写成动作。', '轮廓形态', '整体造型，如弧形、方盒形、蛋形、模块化组合'),
('FS', 'B', '主面结构', '看座背是否连体、背板分块及表层构造。张拉网面与硬板贴网要看边缘如何固定。', '看座面和背部的构成，高背、壳背、网背和分段背可按同一产品的可见部位并存。', '靠背/背部特征', '靠背高度、包裹性、编织镂空等'),
('FS', 'C', '侧部与连接', '沿座侧找扶手、侧翼、托盘和排联件。没有扶手与装有扶手不能同时选，选配件以实装为准。', '看扶手、侧翼、托盘和排联扣。无扶手与实际带固定扶手互斥，出厂可选另记。', '扶手特征', '扶手形态，如无扶手、环形扶手、实木扶手'),
('FS', 'D', '支撑与安装', '从座底沿支撑件看到地面或吊点。星脚要数分支并看末端是轮还是脚垫。', '看承重底座和与地面或顶面的连接。四脚、雪橇、悬臂、脚轮与吊挂按实际结构，叠放与套叠属 F。', '腿部/底座特征', '腿部形态，如细腿、落地底座、金属框架'),
('FS', 'E', '可见材质', '分别核对座面、靠背和脚架。薄壳外形不能证明塑料种类，织纹也不能证明纤维成分。', '分别确认坐面、靠背、脚架的可见材料。壳面形状由 B 表达，具体塑料种类需资料确认。', '表面材质', '实木、皮革、布艺、金属等表面材质'),
('FS', 'F', '功能与表现', '根据动作前后对照图或机构确认倾仰、摇摆与收纳。向上堆高是叠放，前后嵌入是套叠。', '记录可叠放、套叠、前倾、摇摆、后仰和座垫更换。使用与收纳分别有几何。', '软包填充形态', '软包饱满度、绗缝、拉扣等填充形态'),
('SF', 'A', '整体形态', '整组看坐席如何转向，单件看本身轮廓与拼接端。延伸躺位和独立脚凳分开判断。', '按整组实际坐席路径选择直排、L、U、弧形、S 形或双面。模块单体优先记录自身形状；席数与组装数量另记。', '轮廓形态', '整体造型，如L型、弧形、一字型、模块化组合'),
('SF', 'B', '主面结构', '看靠背是否连续、分段、双向或形成高屏。靠包接缝与整块靠背上的装饰线分开判断。', '看靠背连续或分块、两面可坐、围屏与高低差。软包外观由此观察，内部填充需来源证明。', '靠背/背部特征', '靠背高度、倾斜角度、包裹性'),
('SF', 'C', '侧部与连接', '看两端扶手和模块接边，核对角件、端几与扣件。左右方向按同一观察基准确认。', '记录无扶、单扶、双扶、内转角、斜角件、端挡、附几和平接边。真实左/右按统一正面归一。', '扶手特征', '扶手形态，如无扶手、低扶手、宽厚扶手'),
('SF', 'D', '支撑与安装', '查看各模块是否独立落地，或由共用框架、箱体或滑轨承重。软包遮挡时查看底部图。', '记录独立底脚、共享框架、整落地、悬浮或滑轨底座。模块脚的位置不代替模块外廓。', '腿部/底座特征', '落地式、细腿、金属脚、悬浮底座'),
('SF', 'E', '可见材质', '分清坐垫、靠背、外包和露脚的表层材料。皮纹不能代替真皮成分证明。', '坐垫、靠背、外包和露脚可对应不同材料。图册只显示纹理时记录观察值与置信度。', '表面材质', '皮革、布艺、羊羔绒、天鹅绒等'),
('SF', 'F', '功能与表现', '核对脚托伸展、卧面展开、储物和外套拆洗。电机与手动机构按对应配置确认。', '记录收纳、脚托、电动或手动、沙发床和可拆洗。打开后的卧面和扫掠必须跟随具体规格。', '软包填充形态', '坐垫/靠背填充饱满度、绗缝、拉扣'),
('TB', 'A', '整体形态', '俯视主桌面的外边界。全周弯曲、两侧有平直段或仅一侧靠墙平直，分别判断。套几先分件再看组合。', '根据平面主体外轮廓选方、圆、跑道、D 形或自由曲线。套几作为组件组合，至少保存各单桌轮廓。', '整体造型/轮廓', '茶几整体形态，如圆形、方形、异形、组合式'),
('TB', 'B', '主面结构', '看主面与下层、托盘或盖板的分界。只有装饰线时不判成两块台面。', '记录托盘、层叠、翻起主面、滑移盖和固定面。同一商品上的主台面和附加面分别注明。', '台面形态', '台面形状、厚度、悬浮/内嵌设计'),
('TB', 'C', '侧部与连接', '确认围边、托臂和拼接件连到哪里。局部倒角不改变桌面整体形状。', '记录桌沿、前伸托臂、拼接边、固定点。圆角描述边缘工艺时归 C，影响整体角部占地时给半径。', '台面边缘/连接部', '台面边缘处理、与支撑结构的连接方式'),
('TB', 'D', '支撑与安装', '沿台面追到落地点。底脚能否伸入沙发下方要核对横杆、底板与净高。', '记录中央柱、交叉脚、箱底、可插入 C 脚和脚轮。高度可调写 F，支撑展开外廓另记。', '桌腿/底座', '桌腿形态，如细腿、敦实柱腿、金属框架、悬浮底座'),
('TB', 'E', '可见材质', '分别核对台面、托盘、柜壳和底座，透明罩面下的纹理与罩面本身可以是不同材料。', '台面、托盘、柜壳和底座分开归类。玻璃、金属、木皮与石面可以组合。', '表面材质', '大理石、玻璃、实木、金属等台面/框架材质'),
('TB', 'F', '功能与表现', '看桌体能否套入、拆分、折叠或升起。托盘拿取与整块桌面抬升分开判断。', '记录可嵌套、拆分、托盘可取、升至餐桌高度和折叠。不同状态分别核对外廓及高度。', '收纳/功能件', '抽屉、层板、旋转功能件等附加功能'),
('DT', 'A', '整体形态', '按当前使用状态看桌面外缘，圆桌拉长后另核展开尺寸。连体桌凳按整组判断，活动餐椅不计入。', '记录每个主要使用状态的整桌轮廓，如闭合圆形、展开椭圆。岛台连体和连凳组合的形状按总成。', '造型', '餐桌整体俯视轮廓，如长桌、圆桌、方桌、跑道形、岛台一体桌'),
('DT', 'B', '主面结构', '核对固定面、加长板、翻片和转盘的分界，判断延长板是另放还是藏在桌内。', '记录固定面、隐藏增页、双边翻片、分片旋转和升降副面。展开尺寸和人数另记。', '台面形态', '台面厚度与构造，如平板薄面、厚台面、悬浮台面、转盘台面'),
('DT', 'C', '侧部与连接', '看桌沿、加接端、墙铰及连凳接口。旋开后承托活动桌板的门腿要核实支点。', '记录桌沿、加接端、墙铰、门腿和连凳接口。门腿例子需要记录旋开后的实体占地。', '边缘/结构', '台面边缘工艺与附属结构，如直边、马肚边、瀑布边、裙边/立水'),
('DT', 'D', '支撑与安装', '看受力落在中心柱、分腿还是底架上。扩展时腿位是否移动要对照两种状态。', '把桌腿与底盘结构、是否随台面移动、椅子能否推进分别记录。中心柱不能替代桌下净空数据。', '桌腿/底座', '支撑形态，如四直腿、外八腿、喇叭/郁金香底座、落地箱式'),
('DT', 'E', '可见材质', '主台面、加长板和脚架分别核对。两块表面同色不能据此认定内部用材相同。', '分别记录台面、扩展片和框架的可见材质，保留官方样本和原厂表述。', '表面材质', '岩板、实木、玻璃、大理石等台面/框架材质'),
('DT', 'F', '功能与表现', '按插板、翻片、滑轨伸缩、桌凳折合及移位的实际动作选值，席位和展开尺寸查规格。', '按插页、翻板、滑轨伸缩、桌凳折叠、移动等动作记录，并对工作、组合、收起状态分别量测。', '功能/展开方式', '固定式、伸缩、折叠、旋转展开、升降、储物等'),
('BS', 'A', '整体形态', '看高凳坐面或整条连座的外缘。圆脚盘不能证明坐面为圆形，吧台与中岛适配另查座高。', '按俯视座面或整条吧凳轮廓归一。吧台与中岛用途结合实际座高单列。', '座面轮廓', '座面形状，如圆形、方形、马蹄形'),
('BS', 'B', '主面结构', '看背部支撑范围和座壳构成。低腰挡、包围靠背与无背分别判断，拆装背按当前配置记录。', '看低背、腰托、围背、无背、壳背或网背。可拆背归实际结构配置。', '靠背/背部特征', '靠背高度、包裹性，无靠背/低靠背/高靠背'),
('BS', 'C', '侧部与连接', '看脚圈、踏杆、扶手和锁扣的实际连接。脚圈外伸量需计入布局。', '记录脚踏环、横杆、扶手前伸、折叠扣。脚圈若超出座面，跟随整体外廓校验。', '扶手特征', '扶手形态，如无扶手、小扶手、环形扶手'),
('BS', 'D', '支撑与安装', '从坐面下方查立柱、分腿、圆盘或星脚，核对轮与脚垫。升降方式看气杆或螺杆。', '记录固定脚、盘底、雪橇或脚轮。气压与螺杆是机构，具体升降区间另存。', '底座/升降杆', '固定底座、三脚/四脚底座、气压升降杆'),
('BS', 'E', '可见材质', '分别核对座面、靠背、踏脚和底座表层。金属亮面不能证明是不锈钢。', '分别记座面、靠背、踏脚与外露底座。防滑和耐候属性按型号证据。', '表面材质', '皮革、金属、实木、塑料等'),
('BS', 'F', '功能与表现', '看座面是否升降、回转或自动回位。脚圈与座面同升同降和脚圈单独调高要分别验证。', '记录旋转、回位、升降、配重、折叠和可叠放，具备运动的款式另存范围。', '软包填充形态', '座面/靠背软包形态、厚度、绗缝'),
('FC', 'A', '整体形态', '看柜门关闭时的整柜轮廓、转角、开口方向与高低组合。单个抽屉拉出不改变主形。', '看柜体关闭状态的外形，包括低长、L 角、凹位嵌入、双面或高低组合；高度和进深是数值。', '整体造型/轮廓', '柜体整体形态，如高柜、矮柜、组合柜、悬浮柜'),
('FC', 'B', '主面结构', '先看门板、抽面和开放格，再核实门扇开启方式。透明玻璃门不能算开放格。', '区分门面外观与开启机构。玻璃、平板、格栅是主面特征，掩门、上翻、折滑、卷帘另保留结构或开启字段。', '门板/抽屉特征', '门板分割方式、抽屉排列、开放格/封闭格比例'),
('FC', 'C', '侧部与连接', '找拉手、封板、并柜接件和设备开口。门扇收进侧袋需看到收纳槽或导向件。', '记录拉手、并柜件、靠墙封板、回收门侧袋和设备走线。门扇实际开启方向另存。', '拉手/五金特征', '拉手形态，如无拉手、明装拉手、隐藏拉手、金属拉手'),
('FC', 'D', '支撑与安装', '核对柜底或柜背怎样承重。只防倾倒的墙上拉件不等于悬挂承重。', '记录落地、吊柜挂轨、嵌装、调平脚、滚动底盘。壁挂镜柜与其他壁柜共享墙装规则。', '底座/支脚', '落地式、高脚、金属支脚、悬浮挂墙'),
('FC', 'E', '可见材质', '区分柜身、门面、台面和拉手的外露材料。木纹、天然木皮和板芯要分别核实。', '柜身、门面、台面、拉手和玻璃分别归料；需区分木纹、木皮及板芯，避免表面推断基材。', '表面材质', '实木、板材、岩板、藤编、烤漆等表面材质'),
('FC', 'F', '功能与表现', '核对抽屉全拉、门扇回收、反弹或缓冲动作。无把手不能单独证明按压开启。', '记录缓冲、反弹、全拉、互锁、转角旋篮和检修。关闭、开启及水平回收分别验外廓。', '内部结构/功能分区', '内部隔层、抽屉、灯带、视听设备位等功能分区'),
('BD', 'A', '整体形态', '看床架在使用时的外廓，以及床位上下、并排或抽拉的关系。床垫标称宽度不等于床架总宽。', '按床架外轮廓和床位拓扑归一，区分上下、抽拉并列、横/纵翻收。床垫标称尺寸不决定床架外廓。', '整体造型', '床体整体形态，如齐边床、内嵌床、地台床、箱体床、上下床'),
('BD', 'B', '主面结构', '看床头、靠包、床尾和床面分段。装饰分缝不能证明床板可独立调节。', '观察床头、靠包、床尾屏、床围与外接边台。床面分区由可验证机构或结构支持。', '床头', '床头/床屏形态（识别置信度最高维度），如软包大靠包、拉扣床头、平板薄床头、拱形床头'),
('BD', 'C', '侧部与连接', '核对床梯、护栏开口、侧围、拖床导向与墙箱铰接，确认附桌是否与床相连。', '记录床梯、护栏开口、床下抽拉方向、墙箱铰接和附边桌。把拖床和柜门运动体显式关联。', '床尾/床边', '床尾屏板与床沿形态，如齐边无床尾、高床尾屏、宽边床沿'),
('BD', 'D', '支撑与安装', '查看床脚、箱体、排骨架及分区底座各自承托的位置，壁床另核实墙地固定点。', '看床脚、床箱、板条架和电动分区底座，壁床还需要墙体和地面锚点。', '床脚/底座', '支脚与底座形态，如实木脚、金属脚、落地无脚、悬浮底座'),
('BD', 'E', '可见材质', '分别看床屏、床帮和外露底架。随床销售的床垫面料按床垫资料确认。', '床屏、侧围和外露底架分别识别。附售床垫的面料和内部承托仍按 MT。', '表面材质', '真皮、布艺、实木、绒布等床体表面材质'),
('BD', 'F', '功能与表现', '核对拖床拉出、床面上掀、分区调节及翻床收起的动作，左右联动以机构或型号资料为准。', '记录抽拉睡位、分区调节、上掀储物和壁床。对打开时范围、夹床适配及左右同步按说明核对。', '储物/功能', '气压上掀储物、床体抽屉、床头功能区、床底灯带等'),
('MT', 'A', '整体形态', '床垫铺平后看外缘和整体分片。可折叠与已分成独立两片分别判断，厚度另按规格。', '以打开的床垫外廓判断矩形、圆角、圆、异形或分体。厚度与单双面另记，折叠床垫保留状态。', '整体厚度/轮廓', '床垫整体厚度、层级与可见轮廓'),
('MT', 'B', '主面结构', '观察针织、绗缝、透气孔、加厚顶层和分块。表面的压线不等于内部承托分区。', '可见的针织、绗缝、针孔、顶层软包与拼接分面可以有多值；内芯资料单独读取。', '顶面绗缝/表层', '顶面缝线、花纹与可见分区'),
('MT', 'C', '侧部与连接', '沿边缘找包边、折点与分缝。分缝止于垫身中途还是贯穿到脚端，决定能否分成两片。', '记录边缘包边、折点、拼缝和独立两片的接边。防滑边与围边材料可分别保留。', '边缘工艺', '床垫上下边缘的包边与收口工艺'),
('MT', 'D', '支撑与安装', '查看侧围网、拉链、提手和可确认的边缘支撑。内部弹簧与垫芯结构以剖面资料为准。', '侧围及边缘支撑记录可证侧结构，标签如侧围网、拉链、提手。弹簧或支撑层用内芯属性。', '侧围结构', '侧围纹理、拼接、提手与拉链结构'),
('MT', 'E', '可见材质', '外罩和可见承托面按成分标识确认。外层面料无法说明芯材是泡棉、棕还是弹簧。', '面罩和可见承托面归纺织材料。内部泡棉、棕、弹簧由剖面或型号说明确定。', '表层材质', '统一引用 material/fabric 字典'),
('MT', 'F', '功能与表现', '核对双面使用、拆洗、充气、折叠和独立调节。能拉开局部拉链不代表整套可洗。', '记录拆洗、双面、分体、充气、折叠和局部换层。配分体床基时逐件核对净长宽厚。', '可见功能/结构特征', '仅记录图片或明确商品文字可确认的功能'),
('DK', 'A', '整体形态', '按使用时的完整工作面判断直线、转角与柜桌组合。收起的翻板按展开图复核。', '按工作面完整足迹区分直线、L、U、窄墙桌、梯架桌和书桌柜组。翻板收起形态另记状态。', '整体布局/轮廓', '桌体俯视与整体布局'),
('DK', 'B', '主面结构', '看工作面分区、斜板、架高面、柜内翻板和键盘托。分辨可动板块与固定高差。', '记录固定平面、分区斜面、装置抬高面、柜内翻出面和副键盘托板。角度从规格读取。', '台面形态', '工作台面的厚薄、层级与构造'),
('DK', 'C', '侧部与连接', '核查侧柜、书架、挡条和设备臂与主桌的连接。独立摆放的书架不计入。', '记录侧柜、支架、上架连接、挡书条、铰链和可安装的显示器臂。附板对占地有影响时保留外伸。', '侧部/连接结构', '侧柜、挡板、走线与上架连接'),
('DK', 'D', '支撑与安装', '沿桌板确定桌腿、墙轨、柜体或升降柱的承重点。设备夹具与桌体支撑分开。', '记录独立桌腿、前后安装墙轨、壁挂铰链、箱柜承重和升降柱。夹装设备按宿主件处理。', '桌腿/支撑', '桌面以下的承重结构'),
('DK', 'E', '可见材质', '分清可见饰面、包边和支架，只有板芯或截面资料明确时才选具体基材。', '基材、饰面、包边和承力框架分开。儿童桌防护数据取实证。', '表面材质', '统一引用 material/fabric 字典'),
('DK', 'F', '功能与表现', '区分整桌升降、局部调斜、翻板收折及托板调节。理线槽不能代替电源接口。', '升降、倾斜、翻出、收拢、理线和可调托板区分。可倾台面和显示器托盘分别描述操作范围。', '收纳/功能', '抽屉、升降、充电、折叠等可见功能'),
('LT', 'A', '整体形态', '看灯体是单点、线段、环、分枝还是阵列。多个灯头的朝向与轨道走向分开判断。', '按灯体主形选光点、线、环、枝、杆或矩阵。多头的朝向与铺轨拓扑单独附参数。', '灯体造型', '灯体整体剪影，如球形、长条形、枝形、分子式'),
('LT', 'B', '主面结构', '观察灯罩、透镜、反射面和格栅，出光方向看实际光口。防眩等级查型号资料。', '罩面和光路分开描述为扩散、透镜、反射、格栅、防眩和轴向或双向出光。从型号核对。', '灯罩/出光', '灯罩形态与出光方式，如玻璃罩、布艺罩、无罩裸光源'),
('LT', 'C', '侧部与连接', '核对吊点、支臂、轨道接头和供电连接，区分结构接头与仅供调角的转轴。', '记录吊点、支臂、轨道转接、曲线供电段和配件连接。可调动作放 F。', '灯臂/连接', '灯体与安装面的连接结构，如吊线吊杆、弧形悬臂、折叠摇臂'),
('LT', 'D', '支撑与安装', '沿支架找地面、桌面、墙面或顶面的安装点，侧看底盘是否嵌入安装面。', '按落地、台面、壁装、吊挂、吸顶或嵌入确认，另存底盘深度、开孔和安装平面。', '安装/底座', '安装方式与底座形态，如吊挂式、吸顶式、落地立式、壁挂式'),
('LT', 'E', '可见材质', '分清灯壳、灯罩、光学件和底座的材料。透明外观不足以区分玻璃与塑料。', '壳体、罩、光学件、底座和线材外套可以分材质记录。屏显辨认不确定时保留原始证据。', '表面材质', '金属、玻璃、亚克力、藤竹、布艺等灯体材质'),
('LT', 'F', '功能与表现', '按控制器、活动关节和型号资料核对调光、转向、变焦、换模组或充电能力。', '记录调光、变向、可调焦、换模块、充电等工厂允许能力。功率、色温和防护证据用规格属性。', '装饰元素', '附加装饰构件，如水晶挂饰、流苏穗边、彩色玻璃'),
('MR', 'A', '整体形态', '正视镜面外缘、拼片排列和主轴方向。俯视占地还要看底座、墙面突出量和支架张角。', '看镜体正面主形、拼片阵列与主轴；平面摆放外廓由安装类型和支撑方式推导。', '镜面整体轮廓', '镜面主体的几何轮廓与组合方式'),
('MR', 'B', '主面结构', '区分无框、单框、双框及软包覆框。反射影像与实物边框需分清。', '记录有无框、边框层级、背板和包覆。镜柜整件另有使用面和门体。', '边框形态', '边框宽度、层级、包覆与装饰形态'),
('MR', 'C', '侧部与连接', '看斜切边、拼片接缝、翻门铰轴和折臂转接，区分镜片拼接与镜面装饰线。', '记录斜切边、拼接、翻门、铰接、折臂连接和组合镜片间距。', '镜面/边缘工艺', '镜面颜色、分割与磨边、车边等工艺'),
('MR', 'D', '支撑与安装', '确认重量由地面、台面、墙面还是柜体承担。靠墙倾放与固定壁挂分开判定。', '地面自立、斜靠、壁挂、台面、嵌装和柜体一体按实际锚点判断。可转角度由 F 与规格提供。', '安装/支撑', '壁挂、落地、台面、悬挂与嵌墙方式'),
('MR', 'E', '可见材质', '分别记录镜面、边框和支撑件。镜背镀层、抗氧化处理等以型号资料为准。', '分别记镜面、框与支撑材料。镜背镀层需要厂家声明。', '边框/主体材质', '统一引用 material/fabric 字典'),
('MR', 'F', '功能与表现', '核对照明位置、放大区域、转动及伸缩。防雾和储物要有对应装置或产品资料。', '防雾、灯光、放大、转动、伸缩、开启与储物等可以并存。带镜门时检查门扇净空。', '附加功能', '灯光、储物、角度调节与智能显示等'),
('RG', 'A', '整体形态', '区分单张地毯外缘、单块拼片和铺完的总区域。图案边界不能代替地毯实际边界。', '按单张覆盖轮廓或拼块总区域归一。拼块几何和铺设后的总形分别提供。', '外轮廓', '地毯平面外轮廓与模块组合方式'),
('RG', 'B', '主面结构', '看毯面图案、方向和拼色。由铺设方向产生的棋盘效果与单片自带图案分开。', '看图案、主方向、拼色和棋盘格。施工拼铺可产生新图案，作为布置规则单独保存。', '图案构成', '毯面主要图案、色块与构图类型'),
('RG', 'C', '侧部与连接', '沿外缘核对锁边、包边、流苏、压条和拼接边。流苏外伸另计入尺寸。', '看包边、锁边、流苏、压条、拼接边和可裁边，标明门口是否越界。', '边缘处理', '直切、包边、锁边、流苏与随形边'),
('RG', 'D', '支撑与安装', '看绒圈是否剪开、毯底如何衬托。背衬结构与防滑性能分开，绒高按实测记录。', '沿用织面与背衬语义，绒高和厚度用真实数值。防滑背衬形态归结构。', '绒高/织造表面', '平织、绒高、圈割结构与立体纹理'),
('RG', 'E', '可见材质', '毯面纤维、底布和背胶分别查成分。仿皮纹或自然皮形不能证明是真皮。', '表面纤维和背衬分别映射，材质成分按厂方说明。自然皮形先记录形态。', '材质', '统一引用 material/fabric 字典'),
('RG', 'F', '功能与表现', '查水洗、双面使用、防滑或局部替换说明。拼铺方向按背面箭头和铺装图确认。', '记录可水洗、双面、换片、耐候、防滑。顺铺、交错、四分之一转向和人字按铺装规则校验。', '工艺/功能', '可确认的织造工艺、洗护、耐候与防滑功能'),
('PD', 'A', '整体形态', '按展开时的分隔线或轨道路径判断直线、折角和弧线。收起停在哪一侧另记。', '按使用时的分隔线或围合主形选直线、L、U、弧或多联。收拢状态另保留轮廓。', '整体组合形态', '屏风片数、围合、滑动、悬挂与架体形态'),
('PD', 'B', '主面结构', '看面板是否透光、镂空、包覆或由多层构成，区分格栅空隙与透明实板。', '看面板实心、格栅、透明、半透、软包、可书写或同一面板的复合构造。', '面板结构', '实体板、格栅、镂空、编织、玻璃与声学面'),
('PD', 'C', '侧部与连接', '核对屏片铰链、磁吸、插接和转角节点，找清连接的是相邻屏片、端墙还是收纳仓。', '记录铰链、磁吸、插接、T 形转接、四通、回收仓。展开路径另记。', '连接结构', '合页、转轴、插接、轨道与吊线等面板连接'),
('PD', 'D', '支撑与安装', '核对桌夹、落地脚、脚轮及上下轨道。分清承担重量的吊轨和只限方向的导轨。', '记录台夹、落地、顶轨、地轨、固定、移动脚轮等及宿主类型，确定可用边界。', '安装/底座', '落地脚、脚轮、顶地支撑、壁固、吊装与地轨'),
('PD', 'E', '可见材质', '查看屏面、边框及支脚。软包外观不能替代吸声或隔声性能资料。', '按面板、边框、支脚及玻璃/布面记录材质。隔声性能需要实物型号证据。', '表面材质', '统一引用 material/fabric 字典'),
('PD', 'F', '功能与表现', '按屏片移动过程区分滚动、滑移和折叠，再看收拢位置和锁止方式。', '记录滚动、折叠、滑移、居中收拢、侧向收拢、锁止。按展开和堆叠状态保存几何。', '附加功能', '折叠、移动、置物、挂衣、吸音、展示与绿植等'),
('CW', 'A', '整体形态', '先看帘体形式，再按安装图判断直窗、转角、飘窗或弧形轨迹。布帘褶皱不改变轨道走向。', '同时维护窗饰类型与窗洞轨道形态。直窗、L 角、U 飘窗、弧轨等按安装图确认。帘片本身主形与窗洞形状分开。', '窗饰类型', '开合帘、纱帘、罗马帘、卷帘、百叶等主体类型'),
('CW', 'B', '主面结构', '查看罩盒、卷筒、帘头、叶片和端盖。卷筒藏在盒内与整套装在窗洞内分开判断。', '看盒式、明装卷筒、帘头、叶片和轨道端盖，结合罩盒尺寸建图。', '帘头/上部结构', '挂钩、波浪、穿杆、孔环、轨道带与帘盒'),
('CW', 'C', '侧部与连接', '面对窗户核对收帘方向、帘层数量及中缝搭接。左右两幅并排不算前后两层。', '记录左收、右收、对开、单双层、导向、搭接和转角接头，收拢宽度按实际规格。', '帘身褶型/组合', '单双层、开合方向、波浪褶与分幅拼接'),
('CW', 'D', '支撑与安装', '核对顶装或壁装、窗洞内外与轨道数量。侧导轨和主承重轨分别记录。', '记录顶装、壁装、洞内或洞外、嵌入帘盒、单轨/双轨和侧导轨。驱动方式另存。', '安装/驱动', '帘杆、壁装/顶装轨道、内装、手动与电动驱动'),
('CW', 'E', '可见材质', '查看布面、纱、叶片和轨道材质。遮光率、阻燃等性能需对应资料。', '按布面、纱、叶片、帘轨分别记材质。遮光性能须厂方资料。', '面料/主体材质', '统一引用 material/fabric 字典'),
('CW', 'F', '功能与表现', '按实际动作区分卷收、升降、横移和旋叶。拉珠、直接手拉和电机驱动分别确认。', '记录升降、卷收、旋叶、联动、电动和手动。洞内尺寸、成品宽高、左右布堆、窗扇开启分开量测。', '遮光/功能', '遮光、隐私、隔热、吸音、电动、阻燃与洗护功能'),
('OF', 'A', '整体形态', '先选二级品类，再看工作面、承坐面、柜体或设备主体的轮廓。用途、人数与座高不占主形。', '先选二级产品类型，再按主工作面、座面或柜体轮廓选值。旧类别标签保留用于历史筛选。', '整体造型/轮廓', '家具整体形态，如班台、职员桌、会议桌、文件柜'),
('OF', 'B', '主面结构', '看实际使用面的板块、开口与高差。门面、背板或接口面按所选品类判断。', '按二级类型核对实际台面、靠背、门面、屏面与设备主面。', '工作面/背部特征', '台面/工作面形态，或柜类背板/门板特征'),
('OF', 'C', '侧部与连接', '找相连的两个部件和连接位置。旁放柜体与连体侧柜分开，线孔与设备安装孔分开。', '按二级类型记录屏风、柜侧、扶手、桌侧附件和部件之间的真实连接。', '侧部/连接部', '侧板、挡板、线槽、扶手/侧翼结构'),
('OF', 'D', '支撑与安装', '从主体查到地面、墙面或宿主的承重点。经桌板穿孔、夹住桌边和自立配重分别判断。', '按二级类型记录承重桌脚、底盘、柜体、脚轮、导轨、挂点和固定方式。', '支撑/底座', '桌腿、桌架、柜脚、人体工学底盘'),
('OF', 'E', '可见材质', '逐一核对台面、座背、屏风、柜门及外露底架。不能由表面纹理推断板芯或纤维比例。', '分别记录台面、靠背、座面、扶手、屏风、柜门和外露底架的观察值。', '表面材质', '实木皮、板材、金属、网布、皮革等'),
('OF', 'F', '功能与表现', '按实装附件、运动机构或型号资料确认功能。开孔不等于供电，可选配置不等于已安装。', '记录实际安装的线盒、屏风附件、锁、头枕、腰靠、脚踏、升降或折叠功能。', '功能件/软包', '抽屉、线槽、升降机构、坐垫软包等功能件')
) revised(category_code, dim_key, label, description, previous, base_label, base_description)
WHERE s.category_code = revised.category_code AND s.dim_key = revised.dim_key
  AND s.created_at = s.updated_at AND ((s.label,s.description)=(revised.label,revised.previous)
    OR (s.label,s.description)=(revised.base_label,revised.base_description))
  AND (s.label,s.description) IS DISTINCT FROM (revised.label,revised.description);
-- END REVIEWED SIX DIM CATALOG
