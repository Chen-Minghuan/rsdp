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
