-- 코스피200 야간선물 마지막 체결. 계약당 한 줄만 두고 덮어쓴다(앱이 아침에 다시 떠도 밤새 마지막 값이 남게).
create table night_futures_tick (
    contract_code varchar(30) primary key,
    price numeric(20, 4) not null,
    change numeric(20, 4) not null,
    change_rate numeric(20, 8) not null,
    traded_at timestamp with time zone not null,
    received_at timestamp with time zone not null
);
