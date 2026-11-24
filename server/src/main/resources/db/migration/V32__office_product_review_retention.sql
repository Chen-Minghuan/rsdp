create table if not exists office_product_review_receipt (
    review_id uuid primary key,
    workspace_id varchar(64) not null,
    batch_id uuid not null,
    actor_id varchar(64) not null,
    request_hash varchar(64) not null,
    completed_at timestamptz not null,
    purged_at timestamptz not null default now(),
    decisions jsonb not null check (jsonb_typeof(decisions) = 'array'),
    unique (workspace_id, batch_id)
);
create index if not exists idx_office_review_receipt_decisions
    on office_product_review_receipt using gin (decisions jsonb_path_ops);
