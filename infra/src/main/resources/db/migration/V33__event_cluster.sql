-- 사건 묶음 (ADR-0021 6절, news 컨텍스트 소유). 같은 대상(종목이나 시장 전체)의 같은 사건을 다룬 기사들을 결정적 코드(cluster-v1)가 묶는다.
-- 두 표 모두 넣기만 한다. 기사 수 같은 집계는 저장하지 않고 조회로 센다. 시장 전체 묶음의 symbol은 ''이다(판정 표와 같은 이유).
create table event_cluster (
    id uuid primary key,
    market varchar(2) not null check (market in ('KR', 'US')),
    symbol varchar(12) not null,
    kind varchar(20) not null check (kind in ('NEWS', 'DISCLOSURE')),
    first_article_id uuid not null references article (id),
    first_published_at timestamp with time zone not null,
    algorithm_version varchar(20) not null,
    created_at timestamp with time zone not null
);

create index ix_event_cluster_target on event_cluster (symbol, market, kind, first_published_at);
create index ix_event_cluster_first_published on event_cluster (first_published_at);

-- (기사, 대상)마다 한 줄. 묶음을 연 첫 기사는 NEW, 이미 있던 묶음에 든 기사는 REPEAT다.
-- similarity는 들어갈 때 견준 값(공시는 정해진 키가 같으면 1)이고, 묶음을 연 기사는 null이다.
create table event_cluster_member (
    cluster_id uuid not null references event_cluster (id),
    article_id uuid not null references article (id),
    symbol varchar(12) not null,
    market varchar(2) not null check (market in ('KR', 'US')),
    algorithm_version varchar(20) not null,
    role varchar(10) not null check (role in ('NEW', 'REPEAT')),
    similarity numeric(6, 5),
    matched_article_id uuid,
    joined_at timestamp with time zone not null,
    primary key (article_id, symbol, market, algorithm_version)
);

create index ix_event_cluster_member_cluster on event_cluster_member (cluster_id, joined_at);
