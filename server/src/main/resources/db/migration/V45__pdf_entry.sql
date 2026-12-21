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
