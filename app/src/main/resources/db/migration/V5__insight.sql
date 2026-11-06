-- 분류 표시: 매칭된 테마가 없어도 기사당 프롬프트 버전마다 한 번만 분류한다.
create table theme_classification (
    article_id uuid not null,
    prompt_version varchar(50) not null,
    classified_at timestamp with time zone not null,
    primary key (article_id, prompt_version)
);

create table theme_assignment (
    article_id uuid not null,
    theme_id varchar(100) not null,
    published_at timestamp with time zone not null,
    primary key (article_id, theme_id)
);

create index ix_theme_assignment_published_at on theme_assignment (published_at);

create table theme_candidate (
    name varchar(60) primary key,
    first_seen_at timestamp with time zone not null,
    article_count integer not null,
    status varchar(20) not null
);

create table geopolitics_briefing (
    id uuid primary key,
    category varchar(20) not null,
    summary varchar(1000) not null,
    kr_impact varchar(20) not null,
    us_impact varchar(20) not null,
    source_article_ids varchar(2000) not null,
    generated_at timestamp with time zone not null,
    model_id varchar(100) not null,
    prompt_version varchar(50) not null
);

create index ix_geopolitics_briefing_category_generated on geopolitics_briefing (category, generated_at);
