-- 사용자가 차트에 직접 그은 선. 종목+봉 간격마다 따로 둔다.
-- kind=HORIZONTAL이면 price, kind=TREND이면 from_*·to_* 두 점을 쓴다.
create table chart_drawing (
    id uuid primary key,
    symbol varchar(12) not null,
    bar_interval varchar(2) not null,
    kind varchar(12) not null,
    price double precision,
    from_time timestamp with time zone,
    from_price double precision,
    to_time timestamp with time zone,
    to_price double precision,
    created_at timestamp with time zone not null
);

create index chart_drawing_symbol_idx on chart_drawing (symbol, bar_interval);
