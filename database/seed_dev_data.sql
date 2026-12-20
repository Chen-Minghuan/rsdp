-- ============================================================================
-- RSDP 开发/演示种子数据（seed_dev_data.sql）
--
-- ⚠️ 仅开发 / 演示环境使用，绝不进生产！
--    - 本文件含弱口令测试账号（admin/editor/designer/factory/user，密码统一为 rsdp-dev-2026!）
--    - 本文件含虚构演示数据（演示工厂 F001/F002、DEMO-* 产品/变体/图片/报价）
--    - 生产环境初始化只执行 database/schema/（含 zz_seed.sql，docker-compose initdb 即如此）
--
-- 前置条件（必须先执行）：
--    1. database/schema/*.sql      —— 基线 DDL（全部表结构）
--    2. database/schema/zz_seed.sql —— 必需种子：字典（类别/风格/材质等）、角色权限
--       依赖明细：sys_role（角色关联）、category_dict 风格码 MC/WJ/CR/MD/IO/IL/ZS/FN/HH/MB、
--       类别码 SF、材质码 LE/LI/SF/PL/MT/NP/WO/VE 等
--
-- 幂等：可重复执行，全部使用 ON CONFLICT DO NOTHING / UPDATE WHERE。
-- 图片：演示图片文件本身不在数据库内，如需页面展示图片，先运行 scripts/seed-demo-data.sh
--       （它会复制本地样例图到 server/data/uploads/images/ 并执行本文件）。
-- ============================================================================

-- =================== 开发测试账号 ===================

-- 测试工厂（演示 RSKU 报价挂在此工厂下）
INSERT INTO factory_master (factory_code, factory_name, factory_level, region, status) VALUES
('TEST', '测试工厂', 'A', '广东', 'active')
ON CONFLICT (factory_code) DO NOTHING;

-- 开发/演示环境测试账号（密码均为：rsdp-dev-2026!）
-- 生产环境部署后应立即通过管理后台修改或删除这些账号。
-- DefaultAdminInitializer 仅在新库且无用户时生成随机密码。
-- 注意：ON CONFLICT 必须 DO NOTHING —— 重复执行种子脚本时绝不能覆盖用户已修改的密码
-- （否则任何一次 make seed-dev 都会把账号密码回退为公开的开发弱口令，属认证回退风险，
--  见 docs/07-issues/2026-07-23-全量代码健壮性审查报告.md 问题 #7）。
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

-- =================== rsdp-office 服务账号（工装子项目读写主库商品用） ===================
-- 密码：rsdp-office-dev-2026!（仅开发库；office 侧经 RSDP_MAIN_USERNAME/PASSWORD 配置注入）。
-- 注意：ON CONFLICT 必须 DO NOTHING —— 重复执行种子脚本时绝不能覆盖已修改的密码。

-- 工装供应商工厂（office 转发录入的商品归属此工厂）
INSERT INTO factory_master (factory_code, factory_name, factory_level, region, status) VALUES
('A034', 'RSDP Office 工装供应商', 'A', '广东', 'active')
ON CONFLICT (factory_code) DO NOTHING;

-- 服务账号：工厂管理员 + 关联 A034 + view_full_catalog（office 侧读全库、写本厂）
INSERT INTO sys_user (user_id, username, password_hash, nickname, company_name, group_name, status, view_full_catalog) VALUES
('USER-OFFICE-SVC-00001', 'rsdp-office', '$2y$10$7IbB35GjYBXgXTWfOQAHceiSb8PmbzhSICwGqupP55N1bqVZkr5Wm', '工装服务账号', 'RSDP Office', '平台对接组', 'active', true)
ON CONFLICT (username) DO NOTHING;

INSERT INTO sys_user_role (user_id, role_id)
SELECT 'USER-OFFICE-SVC-00001', r.role_id FROM sys_role r WHERE r.role_code = 'FACTORY_ADMIN'
ON CONFLICT (user_id, role_id) DO NOTHING;

INSERT INTO sys_user_factory (user_id, factory_code)
VALUES ('USER-OFFICE-SVC-00001', 'A034')
ON CONFLICT (user_id, factory_code) DO NOTHING;

-- 能力等级声明：office 转发录入默认 B 级（rsdp.main.default-product-level），A 级为主等级
INSERT INTO factory_level_capability (factory_code, level_code, is_primary) VALUES
('A034', 'A', true),
('A034', 'B', false)
ON CONFLICT DO NOTHING;

-- =================== 演示数据（演示工厂 / 产品 / 报价） ===================
-- 前置条件：scripts/seed-demo-data.sh 已将对应图片复制到 server/data/uploads/images/
-- 说明：本段幂等，可重复执行（ON CONFLICT DO NOTHING / UPDATE WHERE）

-- =================== 演示工厂 ===================
INSERT INTO factory_master (
    factory_code, factory_name, factory_level, home_commercial_tag,
    region, address, contact_person, contact_phone, notes,
    certification, engineering_cases,
    factory_area, employee_count, monthly_capacity, founded_year,
    equipment_list, frame_wood, sponge_supplier, leather_fabric_source, hardware_supplier,
    qc_items, qc_staff_count, shipping_from, logistics_methods, default_packaging,
    auditor_signature, factory_images,
    status, created_at, updated_at
) VALUES
(
    'F001', '东莞高端定制家具厂', 'S', '家用级',
    '广东东莞', '东莞市厚街镇家具大道1号', '张经理', '13800138001', '专注高端沙发/休闲椅定制',
    '["ISO9001","FSC"]'::jsonb, '[{"name":"某五星酒店大堂"}]'::jsonb,
    8000.00, 320, 5000, 2008,
    '["CNC","CUTTING","SEWING","PAINTING"]'::jsonb, '橡木', '东亚海绵', '意大利进口头层牛皮', 'DTC五金',
    '["INCOMING","PROCESS","FINAL","THIRD_PARTY"]'::jsonb, 18, '东莞', '["SPECIAL","SF"]'::jsonb, '["CARTON","WOODEN"]'::jsonb,
    '王审核', '["images/demo-test-01.png","images/demo-test-02.png"]'::jsonb,
    'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
),
(
    'F002', '佛山软体家具厂', 'B', '家用级',
    '广东佛山', '佛山市顺德区龙江镇工业二路8号', '李厂长', '13900139002', '擅长布艺沙发批量生产',
    NULL, NULL,
    12000.00, 450, 8000, 2012,
    '["CUTTING","SEWING","HOT_PRESS"]'::jsonb, '松木', '恒业海绵', '国产棉麻面料', '国产五金',
    '["INCOMING","PROCESS","FINAL"]'::jsonb, 12, '佛山', '["SF","DEBANG"]'::jsonb, '["CARTON"]'::jsonb,
    '刘审核', '[]'::jsonb,
    'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
)
ON CONFLICT (factory_code) DO NOTHING;

-- 演示工厂能力等级
INSERT INTO factory_level_capability (factory_code, level_code, is_primary) VALUES
('F001', 'S', true),
('F001', 'A', false),
('F002', 'B', true),
('TEST', 'A', true),
('TEST', 'B', false)
ON CONFLICT DO NOTHING;

-- 补全 TEST 工厂资料
UPDATE factory_master SET
    home_commercial_tag = '家用级',
    certification = '["ISO9001"]'::jsonb,
    engineering_cases = '[{"name":"测试酒店项目"}]'::jsonb,
    address = '广州市番禺区测试路88号',
    contact_person = '陈经理',
    contact_phone = '13700137000',
    notes = '系统默认测试工厂',
    factory_area = 5000.00,
    employee_count = 200,
    monthly_capacity = 3000,
    founded_year = 2015,
    equipment_list = '["CNC","CUTTING","SEWING"]'::jsonb,
    frame_wood = '桦木',
    sponge_supplier = '测试海绵厂',
    leather_fabric_source = '测试皮行',
    hardware_supplier = '测试五金',
    qc_items = '["INCOMING","PROCESS","FINAL"]'::jsonb,
    qc_staff_count = 8,
    shipping_from = '广州',
    logistics_methods = '["SF","SPECIAL"]'::jsonb,
    default_packaging = '["CARTON"]'::jsonb,
    auditor_signature = '赵审核',
    factory_images = '["images/demo-test-01.png","images/demo-test-02.png"]'::jsonb,
    updated_at = CURRENT_TIMESTAMP
WHERE factory_code = 'TEST';

-- =================== 演示 RSPU（按风格各一条） ===================
INSERT INTO rspu_master (
    rspu_id, external_code, category_code, category_path, positioning_label,
    status, created_at, updated_at
) VALUES
('DEMO-RSPU-MC', 'DEMO-MC-001', 'SF', '/SF', 'MC', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSPU-WJ', 'DEMO-WJ-001', 'SF', '/SF', 'WJ', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSPU-CR', 'DEMO-CR-001', 'SF', '/SF', 'CR', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSPU-MD', 'DEMO-MD-001', 'SF', '/SF', 'MD', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSPU-IO', 'DEMO-IO-001', 'SF', '/SF', 'IO', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSPU-IL', 'DEMO-IL-001', 'SF', '/SF', 'IL', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSPU-ZS', 'DEMO-ZS-001', 'SF', '/SF', 'ZS', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSPU-FN', 'DEMO-FN-001', 'SF', '/SF', 'FN', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSPU-HH', 'DEMO-HH-001', 'SF', '/SF', 'HH', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSPU-MB', 'DEMO-MB-001', 'SF', '/SF', 'MB', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
ON CONFLICT (rspu_id) DO NOTHING;

-- RSPU 主风格关联
INSERT INTO rspu_style (rspu_id, style_code, is_primary) VALUES
('DEMO-RSPU-MC', 'MC', true),
('DEMO-RSPU-WJ', 'WJ', true),
('DEMO-RSPU-CR', 'CR', true),
('DEMO-RSPU-MD', 'MD', true),
('DEMO-RSPU-IO', 'IO', true),
('DEMO-RSPU-IL', 'IL', true),
('DEMO-RSPU-ZS', 'ZS', true),
('DEMO-RSPU-FN', 'FN', true),
('DEMO-RSPU-HH', 'HH', true),
('DEMO-RSPU-MB', 'MB', true)
ON CONFLICT DO NOTHING;

-- =================== 演示变体 ===================
INSERT INTO rspu_variant (
    variant_id, rspu_id, display_name, variant_code,
    dimensions, material_code, product_level, status, created_at, updated_at
) VALUES
('DEMO-RSPU-MC-V001', 'DEMO-RSPU-MC', '中古风休闲椅 中号', 'M', '{"w":620,"d":620,"h":820,"unit":"mm"}'::jsonb, 'LE', 'A', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSPU-WJ-V001', 'DEMO-RSPU-WJ', '侘寂风单椅 中号', 'M', '{"w":600,"d":600,"h":780,"unit":"mm"}'::jsonb, 'LI', 'A', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSPU-CR-V001', 'DEMO-RSPU-CR', '奶油风沙发 三人位', 'M', '{"w":2100,"d":900,"h":850,"unit":"mm"}'::jsonb, 'SF', 'B', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSPU-MD-V001', 'DEMO-RSPU-MD', '孟菲斯多巴胺边椅 中号', 'M', '{"w":480,"d":520,"h":820,"unit":"mm"}'::jsonb, 'PL', 'B', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSPU-IO-V001', 'DEMO-RSPU-IO', '工业风LOFT吧椅 中号', 'M', '{"w":450,"d":450,"h":750,"unit":"mm"}'::jsonb, 'MT', 'B', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSPU-IL-V001', 'DEMO-RSPU-IL', '意式极简轻奢沙发 三人位', 'M', '{"w":2200,"d":950,"h":800,"unit":"mm"}'::jsonb, 'NP', 'S', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSPU-ZS-V001', 'DEMO-RSPU-ZS', '新中式宋式圈椅 中号', 'M', '{"w":620,"d":580,"h":920,"unit":"mm"}'::jsonb, 'WO', 'A', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSPU-FN-V001', 'DEMO-RSPU-FN', '法式复古南洋休闲椅 中号', 'M', '{"w":650,"d":650,"h":850,"unit":"mm"}'::jsonb, 'VE', 'A', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSPU-HH-V001', 'DEMO-RSPU-HH', '混搭风组合沙发 三人位', 'M', '{"w":2300,"d":900,"h":820,"unit":"mm"}'::jsonb, 'LE', 'B', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSPU-MB-V001', 'DEMO-RSPU-MB', '现代极简包豪斯扶手椅 中号', 'M', '{"w":580,"d":600,"h":790,"unit":"mm"}'::jsonb, 'LE', 'A', 'active', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
ON CONFLICT (variant_id) DO NOTHING;

-- =================== 演示图片 ===================
INSERT INTO image_assets (
    image_id, rspu_id, image_type, storage_path, storage_url,
    format, is_primary, ai_processed, uploaded_by, created_at
) VALUES
('DEMO-IMG-MC', 'DEMO-RSPU-MC', 'original', 'images/demo-mc-001.png', '/api/v1/images/DEMO-IMG-MC', 'png', true, false, 'SYSTEM', CURRENT_TIMESTAMP),
('DEMO-IMG-WJ', 'DEMO-RSPU-WJ', 'original', 'images/demo-wj-001.png', '/api/v1/images/DEMO-IMG-WJ', 'png', true, false, 'SYSTEM', CURRENT_TIMESTAMP),
('DEMO-IMG-CR', 'DEMO-RSPU-CR', 'original', 'images/demo-cr-001.png', '/api/v1/images/DEMO-IMG-CR', 'png', true, false, 'SYSTEM', CURRENT_TIMESTAMP),
('DEMO-IMG-MD', 'DEMO-RSPU-MD', 'original', 'images/demo-md-001.png', '/api/v1/images/DEMO-IMG-MD', 'png', true, false, 'SYSTEM', CURRENT_TIMESTAMP),
('DEMO-IMG-IO', 'DEMO-RSPU-IO', 'original', 'images/demo-io-001.png', '/api/v1/images/DEMO-IMG-IO', 'png', true, false, 'SYSTEM', CURRENT_TIMESTAMP),
('DEMO-IMG-IL', 'DEMO-RSPU-IL', 'original', 'images/demo-il-001.png', '/api/v1/images/DEMO-IMG-IL', 'png', true, false, 'SYSTEM', CURRENT_TIMESTAMP),
('DEMO-IMG-ZS', 'DEMO-RSPU-ZS', 'original', 'images/demo-zs-001.png', '/api/v1/images/DEMO-IMG-ZS', 'png', true, false, 'SYSTEM', CURRENT_TIMESTAMP),
('DEMO-IMG-FN', 'DEMO-RSPU-FN', 'original', 'images/demo-fn-001.png', '/api/v1/images/DEMO-IMG-FN', 'png', true, false, 'SYSTEM', CURRENT_TIMESTAMP),
('DEMO-IMG-HH', 'DEMO-RSPU-HH', 'original', 'images/demo-hh-001.png', '/api/v1/images/DEMO-IMG-HH', 'png', true, false, 'SYSTEM', CURRENT_TIMESTAMP),
('DEMO-IMG-MB', 'DEMO-RSPU-MB', 'original', 'images/demo-mb-001.png', '/api/v1/images/DEMO-IMG-MB', 'png', true, false, 'SYSTEM', CURRENT_TIMESTAMP)
ON CONFLICT (image_id) DO NOTHING;

-- =================== 演示 RSKU（TEST 工厂报价） ===================
INSERT INTO rsku_supply (
    rsku_id, rspu_id, variant_id, factory_code, factory_sku, factory_price,
    price_band, product_level, material_code, material_description,
    lead_time_days, moq, warranty_years, shipping_from,
    supplier_configuration_key, supplier_configuration_normalizer_version,
    created_at, updated_at
) VALUES
('DEMO-RSKU-MC', 'DEMO-RSPU-MC', 'DEMO-RSPU-MC-V001', 'TEST', 'TEST-MC-001', '3200.00', 'mid', 'A', 'LE', '头层牛皮+实木框架', 30, 10, 3, '广州', 'BASE', '1', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSKU-WJ', 'DEMO-RSPU-WJ', 'DEMO-RSPU-WJ-V001', 'TEST', 'TEST-WJ-001', '2900.00', 'mid', 'A', 'LI', '亚麻布艺+实木框架', 25, 10, 3, '广州', 'BASE', '1', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSKU-CR', 'DEMO-RSPU-CR', 'DEMO-RSPU-CR-V001', 'TEST', 'TEST-CR-001', '2500.00', 'mid', 'B', 'SF', '羊羔绒+松木框架', 28, 5, 2, '广州', 'BASE', '1', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSKU-MD', 'DEMO-RSPU-MD', 'DEMO-RSPU-MD-V001', 'TEST', 'TEST-MD-001', '1800.00', 'mid', 'B', 'PL', '塑料+金属支架', 20, 20, 2, '广州', 'BASE', '1', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSKU-IO', 'DEMO-RSPU-IO', 'DEMO-RSPU-IO-V001', 'TEST', 'TEST-IO-001', '1500.00', 'mid', 'B', 'MT', '金属+皮革座面', 22, 15, 2, '广州', 'BASE', '1', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSKU-IL', 'DEMO-RSPU-IL', 'DEMO-RSPU-IL-V001', 'TEST', 'TEST-IL-001', '6800.00', 'high', 'S', 'NP', '纳帕皮+实木框架', 35, 5, 5, '广州', 'BASE', '1', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSKU-ZS', 'DEMO-RSPU-ZS', 'DEMO-RSPU-ZS-V001', 'TEST', 'TEST-ZS-001', '3100.00', 'mid', 'A', 'WO', '实木榫卯结构', 32, 8, 3, '广州', 'BASE', '1', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSKU-FN', 'DEMO-RSPU-FN', 'DEMO-RSPU-FN-V001', 'TEST', 'TEST-FN-001', '3300.00', 'mid', 'A', 'VE', '绒布+实木框架', 30, 10, 3, '广州', 'BASE', '1', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSKU-HH', 'DEMO-RSPU-HH', 'DEMO-RSPU-HH-V001', 'TEST', 'TEST-HH-001', '2600.00', 'mid', 'B', 'LE', '皮革+布艺混搭', 28, 5, 2, '广州', 'BASE', '1', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSKU-MB', 'DEMO-RSPU-MB', 'DEMO-RSPU-MB-V001', 'TEST', 'TEST-MB-001', '3400.00', 'mid', 'A', 'LE', '头层牛皮+金属支架', 26, 10, 3, '广州', 'BASE', '1', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
ON CONFLICT (rsku_id) DO NOTHING;

-- 为 F001/F002 补充部分报价
INSERT INTO rsku_supply (
    rsku_id, rspu_id, variant_id, factory_code, factory_sku, factory_price,
    price_band, product_level, material_code, material_description,
    lead_time_days, moq, warranty_years, shipping_from,
    supplier_configuration_key, supplier_configuration_normalizer_version,
    created_at, updated_at
) VALUES
('DEMO-RSKU-MC-F001', 'DEMO-RSPU-MC', 'DEMO-RSPU-MC-V001', 'F001', 'F001-MC-001', '7800.00', 'high', 'S', 'LE', '进口头层牛皮+橡木框架', 45, 5, 5, '东莞', 'BASE', '1', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('DEMO-RSKU-CR-F002', 'DEMO-RSPU-CR', 'DEMO-RSPU-CR-V001', 'F002', 'F002-CR-001', '1600.00', 'low', 'B', 'SF', '羊羔绒+松木框架', 18, 20, 2, '佛山', 'BASE', '1', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
ON CONFLICT (rsku_id) DO NOTHING;

-- 幂等更新：为已存在的演示 RSKU 补齐价格（允许脚本重复执行）
UPDATE rsku_supply SET factory_price = '3200.00', updated_at = CURRENT_TIMESTAMP WHERE rsku_id = 'DEMO-RSKU-MC';
UPDATE rsku_supply SET factory_price = '2900.00', updated_at = CURRENT_TIMESTAMP WHERE rsku_id = 'DEMO-RSKU-WJ';
UPDATE rsku_supply SET factory_price = '2500.00', updated_at = CURRENT_TIMESTAMP WHERE rsku_id = 'DEMO-RSKU-CR';
UPDATE rsku_supply SET factory_price = '1800.00', updated_at = CURRENT_TIMESTAMP WHERE rsku_id = 'DEMO-RSKU-MD';
UPDATE rsku_supply SET factory_price = '1500.00', updated_at = CURRENT_TIMESTAMP WHERE rsku_id = 'DEMO-RSKU-IO';
UPDATE rsku_supply SET factory_price = '6800.00', updated_at = CURRENT_TIMESTAMP WHERE rsku_id = 'DEMO-RSKU-IL';
UPDATE rsku_supply SET factory_price = '3100.00', updated_at = CURRENT_TIMESTAMP WHERE rsku_id = 'DEMO-RSKU-ZS';
UPDATE rsku_supply SET factory_price = '3300.00', updated_at = CURRENT_TIMESTAMP WHERE rsku_id = 'DEMO-RSKU-FN';
UPDATE rsku_supply SET factory_price = '2600.00', updated_at = CURRENT_TIMESTAMP WHERE rsku_id = 'DEMO-RSKU-HH';
UPDATE rsku_supply SET factory_price = '3400.00', updated_at = CURRENT_TIMESTAMP WHERE rsku_id = 'DEMO-RSKU-MB';
UPDATE rsku_supply SET factory_price = '7800.00', updated_at = CURRENT_TIMESTAMP WHERE rsku_id = 'DEMO-RSKU-MC-F001';
UPDATE rsku_supply SET factory_price = '1600.00', updated_at = CURRENT_TIMESTAMP WHERE rsku_id = 'DEMO-RSKU-CR-F002';
