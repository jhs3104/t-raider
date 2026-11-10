-- 히트맵에 쓰는 지수 구성 종목. 지수(index_id)마다 출처 한 줄(index_constituent_set)과 종목 여러 줄(index_constituent)을 둔다.
-- sector는 화면에 쓰는 한글 업종명, weight는 지수 안의 비중(%).
create table index_constituent_set (
    index_id varchar(16) primary key,
    source varchar(200) not null,
    as_of date,
    refreshed_at timestamp with time zone not null
);

create table index_constituent (
    index_id varchar(16) not null,
    symbol varchar(12) not null,
    name varchar(120) not null,
    sector varchar(40) not null,
    weight double precision not null,
    primary key (index_id, symbol)
);
