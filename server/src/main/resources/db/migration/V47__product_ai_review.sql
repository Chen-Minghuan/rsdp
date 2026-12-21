CREATE INDEX IF NOT EXISTS idx_async_product_review
ON async_task ((input_data->>'rspuId'), created_at DESC, task_id DESC)
WHERE task_type IN ('entry_media','product_entry');
