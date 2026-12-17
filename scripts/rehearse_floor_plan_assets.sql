-- 仅对隔离数据库 rehearsal 使用。archive.oct/nov 为两次历史备份按原列读入的 image_assets。
-- 在当前快照恢复 pre-data 与 data 后、加载 post-data 外键前运行。保留原始 ID，不生成替代图片。
\set ON_ERROR_STOP on
BEGIN;
DO $$
BEGIN
    IF current_database() <> 'rehearsal' OR inet_server_addr() IS NOT NULL THEN
        RAISE EXCEPTION '仅允许在离线演练库经本地套接字执行';
    END IF;
END $$;
LOCK TABLE image_assets, floor_plan_analysis, floor_plan_scene_revision IN SHARE ROW EXCLUSIVE MODE;
CREATE TEMP TABLE missing_asset ON COMMIT DROP AS
WITH refs AS (
    SELECT image_id, 'floor_plan' AS kind FROM floor_plan_analysis
    UNION SELECT preview_image_id, 'floor_plan_cad_preview' FROM floor_plan_analysis
    UNION SELECT preview_image_id, 'floor_plan_cad_preview' FROM floor_plan_scene_revision
)
SELECT * FROM refs r WHERE image_id IS NOT NULL AND NOT EXISTS (
    SELECT FROM image_assets i WHERE i.image_id = r.image_id
);
DO $$
BEGIN
    IF EXISTS (
        SELECT FROM missing_asset m
        LEFT JOIN archive.oct o USING (image_id)
        LEFT JOIN archive.nov n USING (image_id)
        WHERE o.image_id IS NULL OR n.image_id IS NULL OR o IS DISTINCT FROM n
           OR n.image_type IS DISTINCT FROM m.kind OR n.deleted_at IS NOT NULL
           OR n.rspu_id IS NOT NULL OR n.variant_id IS NOT NULL OR n.rsku_id IS NOT NULL
           OR n.storage_path IS DISTINCT FROM
               (CASE m.kind WHEN 'floor_plan' THEN 'images/' ELSE 'images/cad-preview/' END)
               || m.image_id || '.' || n.format
           OR EXISTS (SELECT FROM image_assets i WHERE i.storage_path = n.storage_path)
    ) THEN
        RAISE EXCEPTION '快照不完整、相互冲突或来源不符，停止恢复';
    END IF;
END $$;
INSERT INTO image_assets SELECT n.* FROM archive.nov n JOIN missing_asset USING (image_id);
COMMIT;
