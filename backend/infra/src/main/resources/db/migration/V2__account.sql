create table watchlist_item (
    symbol varchar(12) primary key,
    market varchar(10) not null,
    name varchar(200) not null,
    added_at timestamp with time zone not null
);
