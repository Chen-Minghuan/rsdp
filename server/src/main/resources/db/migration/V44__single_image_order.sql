
-- 单品图片顺序独立于主图与变体绑定。历史未排序图片保留空值。
ALTER TABLE image_assets ADD COLUMN IF NOT EXISTS display_order integer;
