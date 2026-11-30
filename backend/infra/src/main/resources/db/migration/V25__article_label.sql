-- 사람이 기사마다 정해 둔 정답(호재/악재/중립). 모델 판정 테이블과 따로 둔다.
-- (기사, 대상)마다 현재 값 하나. 시장 전체 대상은 target_symbol이 빈 문자열이다(judgment와 같은 규칙).
create table article_label (
    article_id uuid not null,
    target_symbol varchar(12) not null,
    target_market varchar(10) not null,
    label varchar(10) not null,
    labeled_at timestamp with time zone not null,
    note varchar(500),
    revision integer not null,
    primary key (article_id, target_symbol, target_market)
);

create index article_label_labeled_at_idx on article_label (labeled_at);
