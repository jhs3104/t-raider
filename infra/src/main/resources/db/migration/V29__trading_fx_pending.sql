-- 확정 대기: 환율을 전혀 몰라서 원화 금액을 확정하지 못한 체결. 체결(주문, 보유 종목)은 현지 통화로 이미 기록했고,
-- 하루 장부와 거래 기록의 원화 금액만 여기 미뤄 둔다. 주문마다 한 줄이다(키 위반이면 INSERT가 실패한다).
-- 환율이 오면 엔진이 줄을 먼저 지우고(정확히 한 줄이 지워졌을 때만) 장부와 거래에 반영한다.
-- 확정하지 못한 손실(realized_native < 0)이 있는 동안 신규 매수는 막힌다.
create table trading_fx_pending (
    order_id varchar(100) primary key,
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

-- 확정 기록: 어떤 환율을 언제 받은 값으로 확정했는지 남긴다.
create table trading_fx_settled (
    order_id varchar(100) primary key,
    rate numeric(24, 8) not null,
    rate_at timestamp with time zone not null,
    settled_at timestamp with time zone not null,
    realized_krw numeric(24, 4) not null,
    fee_krw numeric(24, 4) not null
);
