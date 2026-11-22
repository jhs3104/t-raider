-- 환율을 전혀 몰라서 원화 금액을 확정하지 못한 체결. 체결(주문, 보유 종목)은 현지 통화로 이미 기록했고,
-- 하루 장부와 거래 기록의 원화 금액만 여기 미뤄 둔다. 환율이 오면 엔진이 한 번만 확정하고 행을 지운다.
-- 확정하지 못한 손실(realized_native < 0)이 있는 동안 신규 매수는 막힌다.
create table trading_fx_pending (
    fill_id varchar(100) primary key,
    symbol varchar(12) not null,
    market varchar(10) not null,
    filled_at timestamp with time zone not null,
    realized_native numeric(24, 8) not null,
    fee_native numeric(24, 8) not null,
    -- 포지션이 닫힌 체결이면 그 거래. t_net_native는 원화가 아니라 현지 통화 순손익이다.
    t_quantity integer,
    t_entry_price numeric(24, 8),
    t_exit_price numeric(24, 8),
    t_entry_at timestamp with time zone,
    t_exit_at timestamp with time zone,
    t_entry_rule_id varchar(100),
    t_exit_rule_id varchar(100),
    t_net_native numeric(24, 8)
);
