create table judgment (
    id uuid primary key,
    article_id uuid not null references article (id),
    -- 시장 전체 판정은 target_symbol을 빈 문자열로 둔다. null이면 유일 제약이 중복을 못 막는다.
    target_symbol varchar(12) not null,
    target_market varchar(10) not null,
    model_id varchar(100) not null,
    prompt_version varchar(50) not null,
    verdict varchar(20) not null,
    probability numeric(10, 8) not null,
    prob_positive numeric(10, 8),
    prob_negative numeric(10, 8),
    prob_neutral numeric(10, 8),
    reason varchar(500),
    published_at timestamp with time zone not null,
    judged_at timestamp with time zone not null,
    late boolean not null,
    backfill boolean not null
);

create unique index ux_judgment_article_target_model on judgment (article_id, target_symbol, target_market, model_id, prompt_version);
create index ix_judgment_judged_at on judgment (judged_at);

create table call_counter (
    model_id varchar(100) not null,
    month_key varchar(7) not null,
    call_count integer not null,
    primary key (model_id, month_key)
);
