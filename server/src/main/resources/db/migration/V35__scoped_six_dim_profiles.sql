ALTER TABLE rspu_master ADD COLUMN IF NOT EXISTS product_type_code VARCHAR(64)
    REFERENCES knowledge_product_type(type_code);

CREATE TABLE IF NOT EXISTS knowledge_six_dim_profile (
    profile_code VARCHAR(64) NOT NULL,
    product_type_code VARCHAR(64) NOT NULL REFERENCES knowledge_product_type(type_code),
    profile_name VARCHAR(64) NOT NULL,
    dims JSONB NOT NULL,
    layout_note TEXT NOT NULL,
    PRIMARY KEY (product_type_code, profile_code),
    CONSTRAINT chk_six_dim_profile_dims CHECK (jsonb_typeof(dims) = 'object')
);
