-- ADR-0025: 다른 출처에서 온 같은 기사는 수집 때 한 줄로 합친다.
-- 대표가 아닌 사본의 외부 키를 "같은 기사의 다른 출처"로 기억해 다음 수집에서 중복으로 본다. 기사 줄은 바꾸지 않는다.
-- (V34, V36, V37은 db/vendor/{vendor}에 있다. 이 번호는 두 판과 겹치지 않는다.)
create table article_alias (
    external_key varchar not null primary key,
    article_id uuid not null references article (id),
    source_type varchar(20) not null,
    url varchar not null,
    collected_at timestamp with time zone not null
);

-- 기사별 출처 목록(뉴스 목록 화면)을 수집 순으로 읽는다.
create index ix_article_alias_article_id on article_alias (article_id, collected_at);

-- 이미 저장된 같은 기사 찾기: 시장과 발행 시각으로 좁힌 뒤 제목을 비교한다.
create index ix_article_market_published_at on article (market, published_at);
