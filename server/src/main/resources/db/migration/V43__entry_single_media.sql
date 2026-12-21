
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
