create table article (
    id uuid primary key,
    source_type varchar(20) not null,
    external_key varchar(1000) not null,
    kind varchar(20) not null,
    title varchar(500) not null,
    summary varchar(2000) not null,
    url varchar(2000) not null,
    publisher varchar(200),
    published_at timestamp with time zone not null,
    collected_at timestamp with time zone not null,
    market varchar(10),
    language varchar(10) not null,
    backfill boolean not null,
    target_priority varchar(20) not null
);

create unique index ux_article_external_key on article (external_key);
create index ix_article_published_at on article (published_at);

create table article_symbol (
    article_id uuid not null references article (id),
    symbol varchar(12) not null,
    primary key (article_id, symbol)
);

create index ix_article_symbol_symbol on article_symbol (symbol);

create table collection_cursor (
    source_type varchar(20) primary key,
    last_collected_until timestamp with time zone not null
);

create table collection_gap (
    id uuid primary key,
    source_type varchar(20) not null,
    query varchar(500),
    from_at timestamp with time zone not null,
    to_at timestamp with time zone not null,
    reason varchar(50) not null,
    recorded_at timestamp with time zone not null
);

create table operation_state (
    state_key varchar(100) primary key,
    state_value varchar(500) not null
);
