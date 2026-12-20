-- ============================================================
-- RSDP 基线 DDL · 02 产品域（02_product.sql）
-- 包含表：rspu_master, rspu_style, rspu_scene, rspu_variant, rspu_relation, rspu_duplicate_suspect, rspu_code_counter, rsku_code_counter, variant_code_counter, rsku_supply, price_history, rspu_price_summary
-- 执行顺序：schema/ 目录按文件名 01 → 12 → 99 依次执行（编号即执行顺序，基线由原 V1__init_db.sql 按域拆分而来）
-- 同步约定：新增/修改本域表结构时须同步 ops/reset_db.sql，约定详见 database/README.md
-- ============================================================
-- RSPU 设计原型主表（款式概念，不含工厂/价格/SKU 信息）
CREATE TABLE IF NOT EXISTS rspu_master (
    rspu_id VARCHAR(64) PRIMARY KEY,
    external_code VARCHAR(64),                       -- 外部编码（Excel/ERP 导入用）
    rspu_code VARCHAR(32),                             -- 业务编码，如 FS-MC-001-M（唯一性见 uk_rspu_code_alive 部分索引，V5）
    category_code VARCHAR(16) NOT NULL,
    category_path TEXT NOT NULL,
    positioning_label VARCHAR(64) NOT NULL,        -- 主风格/主职级，如 中古风 / 总裁级
    product_name VARCHAR(256),                     -- 商品名称（AI OCR/录入表单/Excel导入填充，可空）
    description TEXT,                                -- 长文本描述原文（Excel 导入材质解析/功能配置等，V18 并入）
    retail_price NUMERIC(14,2),                      -- 零售参考价（销售价/含税价，不加密，V18 并入）
    six_dim_tags JSONB,                            -- 六维标签 JSON：{"A":["A字架形"],"B":["编织镂空"],...}
    color_primary_name VARCHAR(64),                -- AI识别主色名称
    color_primary_hsv JSONB,                       -- AI识别主色HSV值 [H,S,V]
    color_secondary VARCHAR(64),                   -- AI识别辅色名称
    material_tags JSONB,                           -- AI识别材质标签
    fabric_tags JSONB DEFAULT '[]',                -- 面料标签字典码 JSON 数组（V22），如 ["LI","KJ"]
    scene_tags JSONB,                              -- AI识别适用场景标签
    reference_price_band VARCHAR(16),              -- 参考价格带 low/mid/high
    product_level VARCHAR(16),                     -- 产品档次：经济型/中端/高端/轻奢/豪华
    warranty_years INTEGER,                        -- 款式级典型质保年限
    key_specs JSONB,                               -- 关键规格：框架材质、海绵密度等
    status VARCHAR(16) DEFAULT 'active',           -- active/discontinued/draft
    aesthetics_confidence VARCHAR(16),             -- high/mid/low
    source_agent_version VARCHAR(64),              -- Ollama 模型版本
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    deleted_at TIMESTAMPTZ,
    created_by VARCHAR(64),                        -- 录入人（sys_user.user_id，V3 增量并入；历史未知行留 NULL）
    manual_override_fields JSONB NOT NULL DEFAULT '{}'::jsonb,  -- 字段级人工修正权威标记（v3.3 §34.1，Flyway V14）
    owner_type VARCHAR(16) NOT NULL DEFAULT 'PLATFORM',  -- 录入归属类型：PLATFORM=平台录入，FACTORY=工厂录入（V28/INTEG-001）
    owner_factory_code VARCHAR(16),                      -- 录入工厂编码（owner_type=FACTORY 时必填；外键后置 cross_domain_fk.sql，factory_master 在 03 创建）
    CONSTRAINT ck_rspu_manual_override_fields_object
        CHECK (jsonb_typeof(manual_override_fields) = 'object'),
    CONSTRAINT ck_rspu_owner
        CHECK ((owner_type = 'FACTORY' AND owner_factory_code IS NOT NULL)
            OR (owner_type <> 'FACTORY' AND owner_factory_code IS NULL))
);
CREATE INDEX IF NOT EXISTS idx_rspu_owner_factory ON rspu_master(owner_factory_code);
COMMENT ON COLUMN rspu_master.owner_type IS '录入归属类型：PLATFORM=平台录入，FACTORY=工厂录入（INTEG-001）';
COMMENT ON COLUMN rspu_master.owner_factory_code IS '录入工厂编码（owner_type=FACTORY 时必填），上下架/维护权判定依据';
COMMENT ON COLUMN rspu_master.manual_override_fields IS '字段级人工修正权威标记（§34.1）：JSON Pointer → {active, correctedBy, correctedAt, source}；Excel/AI/重试不得覆盖 active 字段';

-- RSPU 多风格关联表（一个款式可属于多个风格）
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

-- 主风格唯一：每 RSPU 最多一条 is_primary = true（V15；「必须有一个」由业务事务保证）
CREATE UNIQUE INDEX IF NOT EXISTS uk_rspu_style_primary ON rspu_style(rspu_id) WHERE is_primary = true;

-- RSPU 编码流水计数器（按品类+风格维度生成流水号）
CREATE TABLE IF NOT EXISTS rspu_code_counter (
    category_code VARCHAR(16) NOT NULL,
    style_code VARCHAR(16) NOT NULL,
    sequence_value BIGINT NOT NULL DEFAULT 1,
    updated_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (category_code, style_code)
);

-- RSKU 编码流水计数器（按 RSPU 业务编码+工厂维度生成流水号；V25 起剔除材质维度，
-- 材质是报价属性而非供应单元身份，不再进入业务编码）
CREATE TABLE IF NOT EXISTS rsku_code_counter (
    rspu_code VARCHAR(32) NOT NULL,
    factory_code VARCHAR(16) NOT NULL,
    sequence_value BIGINT NOT NULL DEFAULT 1,
    updated_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (rspu_code, factory_code)
);

-- RSPU 多场景关联表（一个款式可适用于多个场景）
CREATE TABLE IF NOT EXISTS rspu_scene (
    rspu_id VARCHAR(64) NOT NULL,
    dict_type VARCHAR(32) NOT NULL DEFAULT 'scene',
    scene_code VARCHAR(32) NOT NULL,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (rspu_id, scene_code),
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id),
    FOREIGN KEY (dict_type, scene_code) REFERENCES category_dict(dict_type, dict_code)
);

-- RSPU 变体表（尺寸 × 颜色 × 材质 的具体组合）
-- 建议变体编码使用无业务含义顺序号，如 {rspu_id}-V001，避免尺寸/材质变化导致编码变更
-- 可读名称存入 display_name 字段，尺寸/材质等业务属性存入对应字段
CREATE TABLE IF NOT EXISTS rspu_variant (
    variant_id VARCHAR(64) PRIMARY KEY,            -- 建议格式：{rspu_id}-V001/V002，不嵌入尺寸/材质
    rspu_id VARCHAR(64) NOT NULL,
    display_name VARCHAR(128),                     -- 变体显示名称，如"兰卡沙发 2450mm A级布"
    variant_code VARCHAR(32),                      -- 业务变体编码，如 单人位/S/M/L
    size_code VARCHAR(32),                         -- 尺寸码（可空；归一化索引字段，非身份字段）
    size_text VARCHAR(64),                         -- 尺寸/规格原文（工厂方言，如 "贵妃A位"）
    dimensions JSONB,                              -- 具体尺寸 {"w":560,"d":580,"h":780,"unit":"mm"}
    color_code VARCHAR(32),                        -- 颜色码（可空；归一化索引字段）
    color_text VARCHAR(64),                        -- 颜色原文（工厂方言）
    material_code VARCHAR(32),                     -- 主材质码（可空；归一化索引字段）
    material_text VARCHAR(128),                    -- 材质原文（工厂方言，如 "A级布" "半皮"）
    material_mix JSONB,                            -- 多种材质组合 ["实木框架","布艺座包"]
    reference_price_band VARCHAR(16),              -- 该变体的参考价格带
    product_level VARCHAR(8),                      -- 产品等级，继承/覆盖 RSPU 等级
    status VARCHAR(16) DEFAULT 'active',
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    deleted_at TIMESTAMPTZ,
    quantity INTEGER,                                -- 数量/件数（V8 增量并入；Excel 导入时携带，可选）
    manual_override_fields JSONB NOT NULL DEFAULT '{}'::jsonb,  -- 字段级人工修正权威标记（v3.3 §34.1，Flyway V14）
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id),
    -- 组合候选键（v3.3 §15，Flyway V14）：支撑 rsku_supply 组合 FK，
    -- 数据库直接阻止「RSPU-A + 属于 RSPU-B 的 Variant」写入 Fingerprint 表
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

-- RSKU 供应单元子表（工厂对某变体的报价）
-- v3.3 P0-D（Flyway V14）收口：
--   Identity = (variant_id, factory_code, supplier_configuration_key)（§32.1，唯一性见
--   uk_rsku_variant_factory_config_alive 部分索引）；rspu_id 保留查询用途、不再参与 Identity；
--   variant_id NOT NULL（§33）；组合 FK 对齐 rspu_variant（§32.2）；
--   supplier_configuration_key 无数据库 DEFAULT，新写入由 Java 侧显式赋值（§34）
CREATE TABLE IF NOT EXISTS rsku_supply (
    rsku_id VARCHAR(64) PRIMARY KEY,
    rsku_code VARCHAR(64),                             -- 业务编码，如 FS-MC-001-M-A004-PE-001（唯一性见 uk_rsku_code_alive 部分索引，V5）
    rspu_id VARCHAR(64) NOT NULL,
    variant_id VARCHAR(64) NOT NULL,                 -- 关联具体变体（§33：与 rspu_id 组成组合 FK）
    factory_code VARCHAR(16) NOT NULL,
    factory_sku VARCHAR(64),                       -- 工厂原始编码
    factory_price TEXT,                              -- 出厂价（AES 加密存储）
    price_band VARCHAR(16),                        -- low/mid/high
    product_level VARCHAR(8),                      -- 产品等级，继承自 RSPU/变体
    material_code VARCHAR(32),                      -- 材质版本码
    material_description TEXT,                     -- 工厂提供的详细材质说明
    lead_time_days INTEGER,                        -- 交期
    moq INTEGER,                                   -- 最小起订量
    warranty_years INTEGER,                        -- 工厂对该变体的质保年限
    shipping_from VARCHAR(128),                    -- 发货地（省/市，快速展示用）
    shipping_warehouse_id VARCHAR(64),             -- 关联 factory_warehouse
    diff_notes TEXT,                               -- 差异备注：旋转底座、加宽 2cm 等
    quote_confidence VARCHAR(16),                  -- high/mid/low
    price_updated DATE,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ,
    deleted_at TIMESTAMPTZ,
    -- 以下为 Flyway V14（v3.3 §34/§34.1）追加列；列序与 ALTER TABLE 追加顺序一致（结构同步校验要求）
    status VARCHAR(16) NOT NULL DEFAULT 'active',  -- RSKU 状态机（§36，V22）
    currency_code VARCHAR(8) NOT NULL DEFAULT 'CNY',  -- 报价币种（§34，V22）
    tax_included BOOLEAN,                          -- 是否含税（§34，V22）
    quote_date DATE,                               -- 报价日期（§34，V22）
    effective_from DATE,                           -- 生效日期（§34，V22）
    effective_to DATE,                             -- 失效日期（§34，V22）
    supplier_material_grade_code VARCHAR(64),      -- 供应商原始等级码（§18.2，V22）
    supplier_material_grade_text VARCHAR(128),     -- 供应商原始等级原文（§18.2，V22）
    supplier_configuration_key VARCHAR(192) NOT NULL,  -- 供应配置身份（§18.2，V22）：CODE:/TEXT:/BASE
    supplier_configuration_normalizer_version VARCHAR(64) NOT NULL,  -- 配置 Key 归一规则集版本（§18.2，V22）
    source_batch_id VARCHAR(64),                   -- 来源导入批次（§34，V22）
    source_row_id BIGINT,                          -- 来源行号（§34，V22）
    quote_version INTEGER NOT NULL DEFAULT 1,      -- 报价乐观并发版本（§37，V22）
    manual_override_fields JSONB NOT NULL DEFAULT '{}'::jsonb,  -- 字段级人工修正权威标记（§34.1，V22）
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id),
    -- 组合 FK（v3.3 §32.2，Flyway V14）：rsku.rspu_id 必须等于 variant 所属 rspu_id，
    -- 取代仅依赖 variant_id 的旧孤立 FK
    CONSTRAINT fk_rsku_rspu_variant
        FOREIGN KEY (rspu_id, variant_id)
        REFERENCES rspu_variant(rspu_id, variant_id)
        ON DELETE RESTRICT DEFERRABLE INITIALLY IMMEDIATE,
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
    -- 状态机五值枚举以§36 为准；显式拒绝 NULL 形态，不依赖 CHECK 的 UNKNOWN 语义
    CONSTRAINT ck_rsku_status
        CHECK (
            status IS NOT NULL
            AND status IN ('active', 'inactive', 'expired', 'suspended', 'discontinued')
        ),
    CONSTRAINT ck_rsku_manual_override_fields_object
        CHECK (jsonb_typeof(manual_override_fields) = 'object')
    -- factory_code / shipping_warehouse_id 外键跨域（03_factory 在 02 之后执行），在 cross_domain_fk.sql 补加
);
COMMENT ON COLUMN rsku_supply.status IS 'RSKU 状态机（§36）：active/inactive/expired/suspended/discontinued';
COMMENT ON COLUMN rsku_supply.supplier_configuration_key IS '工厂内稳定供应配置身份（§18.2）：CODE:<归一码> / TEXT:<归一原文> / BASE；RSKU Identity 三元组之一';
COMMENT ON COLUMN rsku_supply.supplier_configuration_normalizer_version IS '生成 supplier_configuration_key 的归一规则集版本（§18.2/§18.3）；升级须先 Dry Run 治理';
COMMENT ON COLUMN rsku_supply.quote_version IS '报价乐观并发版本（§37）：报价更新 quote_version+1，冲突返回 quote_version_conflict';
COMMENT ON COLUMN rsku_supply.manual_override_fields IS '字段级人工修正权威标记（§34.1），同 rspu_master.manual_override_fields';

-- 价格历史表
CREATE TABLE IF NOT EXISTS price_history (
    history_id BIGSERIAL PRIMARY KEY,
    rsku_id VARCHAR(64) NOT NULL,
    old_price TEXT,                                  -- AES 加密后密文
    new_price TEXT,                                  -- AES 加密后密文
    changed_by VARCHAR(64),
    change_reason TEXT,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (rsku_id) REFERENCES rsku_supply(rsku_id)
);

-- RSPU 关系表（原厂搭配 / AI 确认搭配 / 互斥排除）
CREATE TABLE IF NOT EXISTS rspu_relation (
    relation_id VARCHAR(64) PRIMARY KEY,
    anchor_rspu_id VARCHAR(64) NOT NULL,
    related_rspu_id VARCHAR(64) NOT NULL,
    relation_type VARCHAR(16) NOT NULL,              -- official / ai_verified / exclude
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

-- =================== 索引 ===================

-- RSPU 索引
CREATE INDEX IF NOT EXISTS idx_rspu_category ON rspu_master(category_code, status);
-- 核心分页索引（V43）：产品列表 orderByDesc created_at，常见过滤 status / category_code
CREATE INDEX IF NOT EXISTS idx_rspu_status_created ON rspu_master(status, created_at DESC) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_rspu_category_status_created ON rspu_master(category_code, status, created_at DESC) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_rspu_positioning ON rspu_master(positioning_label, category_code);
CREATE INDEX IF NOT EXISTS idx_rspu_meta ON rspu_master(category_code, positioning_label, status) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_rspu_external_code ON rspu_master(external_code) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_rspu_created_by ON rspu_master(created_by);
-- uk_rspu_external_code（外部编码部分唯一索引）已于 V14 合并迁移删除（§9 Phase 5 Contract）：
-- external_code 降为只读历史兼容投影，不再承担全局身份唯一性；列与非唯一索引保留
-- 业务编码部分唯一索引（V5）：与软删兼容（回收站中的产品不占用编码），对齐 external_code 先例
CREATE UNIQUE INDEX IF NOT EXISTS uk_rspu_code_alive ON rspu_master(rspu_code) WHERE deleted_at IS NULL AND rspu_code IS NOT NULL;

-- 多值标签索引
CREATE INDEX IF NOT EXISTS idx_rspu_style ON rspu_style(style_code);
CREATE INDEX IF NOT EXISTS idx_rspu_scene ON rspu_scene(scene_code);
-- idx_rspu_style_rspu 已于 V43 删除：与 rspu_style 复合 PK (rspu_id, style_code) 完全同列，冗余

-- 变体表索引
CREATE INDEX IF NOT EXISTS idx_variant_rspu ON rspu_variant(rspu_id, status);
CREATE INDEX IF NOT EXISTS idx_variant_color ON rspu_variant(color_code);
CREATE INDEX IF NOT EXISTS idx_variant_material ON rspu_variant(material_code);
CREATE INDEX IF NOT EXISTS idx_variant_size ON rspu_variant(size_code);

-- 变体属性组合唯一约束（防并发导入产生重复变体；NULL 归一为空串；仅约束未软删除记录）
-- V19 起改为"码或原文"语义：COALESCE(code, text, '')，有码按码、无码按工厂原文判重
ALTER TABLE rspu_variant ADD COLUMN IF NOT EXISTS plan_evidence jsonb;
ALTER TABLE rspu_variant ADD COLUMN IF NOT EXISTS plan_preset_override jsonb;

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

-- RSKU 索引
CREATE INDEX IF NOT EXISTS idx_rsku_rspu ON rsku_supply(rspu_id);
CREATE INDEX IF NOT EXISTS idx_rsku_variant ON rsku_supply(variant_id);
CREATE INDEX IF NOT EXISTS idx_rsku_factory ON rsku_supply(factory_code);
CREATE INDEX IF NOT EXISTS idx_rsku_warehouse ON rsku_supply(shipping_warehouse_id);
-- RSKU Identity（v3.3 §32.1/§32.3，Flyway V14）：Variant + Factory + Supplier Configuration
-- = 当前唯一供应单元；旧 idx_rsku_unique(rspu_id, variant_id, factory_code) 已由 V14 合并迁移删除
CREATE UNIQUE INDEX IF NOT EXISTS uk_rsku_variant_factory_config_alive
    ON rsku_supply(variant_id, factory_code, supplier_configuration_key)
    WHERE deleted_at IS NULL;
COMMENT ON INDEX uk_rsku_variant_factory_config_alive IS 'RSKU Identity（§32.1）：同一 Factory + 同一 Variant + 同一 Supplier Configuration 只有一个当前有效 RSKU；A/AA/S 等横向等级以不同 supplier_configuration_key 并存、互不覆盖';
-- rsku_code 部分唯一索引（V5）：与软删兼容，对齐 uk_rspu_code_alive
CREATE UNIQUE INDEX IF NOT EXISTS uk_rsku_code_alive ON rsku_supply(rsku_code) WHERE deleted_at IS NULL AND rsku_code IS NOT NULL;

-- 价格历史索引
CREATE INDEX IF NOT EXISTS idx_price_history ON price_history(rsku_id, created_at);

-- JSONB GIN 索引（按需启用，可加速标签查询）
CREATE INDEX IF NOT EXISTS idx_rspu_six_dim_gin ON rspu_master USING GIN (six_dim_tags jsonb_path_ops);
-- 材质标签 GIN（V43）：ProductQueryService / PublicCatalogService 均用 material_tags @> {0}::jsonb
CREATE INDEX IF NOT EXISTS idx_rspu_material_tags_gin ON rspu_master USING GIN (material_tags jsonb_path_ops);
-- 座位数筛选（公开端 seatCount 查询）用表达式索引；原 dimensions 全列 GIN 已于 V15 移除
--（jsonb_path_ops 不服务 ->> 取值比较）
CREATE INDEX IF NOT EXISTS idx_variant_seat_count
    ON rspu_variant ((COALESCE(dimensions->>'seat_count', dimensions->>'seatCount')))
    WHERE deleted_at IS NULL;

-- RSPU 价格投影汇总表（V44 并入）：每 RSPU 一行，只存业务允许暴露的聚合指标
-- （min/max 出厂价、有效 RSKU 数）。安全口径：产品列表对工厂管理员/平台人员本就展示
-- RSPU 级最低出厂价，该聚合值属业务允许暴露；单 RSKU 精确报价仍只存于
-- rsku_supply.factory_price 加密列。由 RSKU 写路径 Java 侧重算 upsert 维护，
-- 存量由 PriceSummaryBackfillMigration 回填。
CREATE TABLE IF NOT EXISTS rspu_price_summary (
    rspu_id            VARCHAR(64) PRIMARY KEY,
    min_factory_price  NUMERIC(14, 2),              -- 有效 RSKU 最低出厂价（明文聚合值）
    max_factory_price  NUMERIC(14, 2),              -- 有效 RSKU 最高出厂价
    active_rsku_count  INTEGER NOT NULL DEFAULT 0,  -- 有效（未软删）RSKU 数
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    FOREIGN KEY (rspu_id) REFERENCES rspu_master(rspu_id)
);
CREATE INDEX IF NOT EXISTS idx_rspu_price_summary_min ON rspu_price_summary(min_factory_price);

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


CREATE TABLE IF NOT EXISTS factory_product_entry_receipt (
    factory_code VARCHAR(16) NOT NULL,
    actor_id VARCHAR(64) NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    request_sha256 CHAR(64) NOT NULL,
    result_json JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (factory_code, actor_id, request_id)
);
