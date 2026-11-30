-- 상장 종목(코스피·나스닥 주식). 한투 종목 마스터에서 하루 한 번 시장 단위로 통째로 바꾼다.
-- id는 "시장:코드"(예: KR:005930, US:NVDA). name은 한글 종목명.
create table listed_stock (
    id varchar(20) primary key,
    market varchar(2) not null,
    symbol varchar(12) not null,
    name varchar(200) not null,
    refreshed_at timestamp with time zone not null
);

create index listed_stock_market_idx on listed_stock (market);
