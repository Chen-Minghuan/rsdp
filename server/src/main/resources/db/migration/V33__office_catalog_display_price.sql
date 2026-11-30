create table if not exists office_catalog_display_price (
    workspace_id varchar(64) not null,
    variant_id varchar(64) not null references rspu_variant(variant_id) on delete cascade,
    amount numeric(12,2) not null check (amount > 0),
    primary key (workspace_id, variant_id)
);
