-- 画册候选在联合任务内独占，撤销关联或放弃 Excel 草稿时释放未完成项。
ALTER TABLE product_entry_draft ADD COLUMN IF NOT EXISTS joined_by varchar(64) REFERENCES product_entry_task(task_id);
CREATE INDEX IF NOT EXISTS idx_entry_joined_by ON product_entry_draft(joined_by) WHERE joined_by IS NOT NULL;
