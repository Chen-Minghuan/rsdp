create table if not exists office_product_review (
    review_id uuid primary key,
    workspace_id varchar(64) not null,
    batch_id uuid not null,
    actor_id varchar(64) not null,
    actor_name varchar(255) not null,
    request_hash varchar(64) not null,
    created_at timestamptz not null default now(),
    unique (workspace_id, batch_id)
);

create table if not exists office_product_review_item (
    item_id uuid primary key,
    review_id uuid not null references office_product_review(review_id),
    office_product_id uuid not null,
    source_revision integer not null check (source_revision > 0),
    snapshot jsonb not null,
    state varchar(16) not null check (state in ('PENDING','ACCEPTED','DECLINED','SUPERSEDED')),
    reviewer_id varchar(64),
    reviewed_at timestamptz,
    reason text,
    rspu_id varchar(64) references rspu_master(rspu_id),
    unique (review_id, office_product_id)
);
create index if not exists idx_office_review_item_product on office_product_review_item(office_product_id, source_revision);
create index if not exists idx_office_review_created on office_product_review(created_at desc, review_id);

create table if not exists office_product_review_image (
    item_id uuid not null references office_product_review_item(item_id),
    image_id uuid not null,
    media_type varchar(32) not null,
    content bytea not null,
    primary key (item_id, image_id)
);

create table if not exists office_product_review_source (
    workspace_id varchar(64) not null,
    office_product_id uuid not null,
    latest_revision integer not null check (latest_revision > 0),
    rspu_id varchar(64) references rspu_master(rspu_id),
    managed boolean not null default false,
    factory_code varchar(16),
    factory_model varchar(64),
    variant_mapping jsonb not null default '{}'::jsonb,
    image_mapping jsonb not null default '{}'::jsonb,
    primary key (workspace_id, office_product_id)
);
create index if not exists idx_office_review_source_model
    on office_product_review_source(factory_code, factory_model) where rspu_id is not null;
