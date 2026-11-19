-- 매매 엔진(trading 컨텍스트)의 테이블. 주문 기록은 규칙, 입력 스냅샷, 한도 상태, 모드, 규칙 버전·해시와 함께 남긴다 (ADR-0018).
create table trading_order (
    id varchar(64) primary key,
    mode varchar(10) not null,
    kind varchar(20) not null,
    rule_id varchar(100) not null,
    symbol varchar(12) not null,
    market varchar(10) not null,
    side varchar(4) not null,
    quantity integer not null,
    limit_price numeric(24, 8) not null,
    last_price_at_decision numeric(24, 8) not null,
    protects varchar(64),
    input_snapshot text not null,
    limits_state text not null,
    status varchar(12) not null,
    reason varchar(500),
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    rules_version varchar(100) not null,
    rules_hash varchar(64) not null,
    -- 체결은 주문의 일부다. 체결이 없으면 null.
    fill_id varchar(100),
    fill_quantity integer,
    fill_price numeric(24, 8),
    fill_fee numeric(24, 8),
    filled_at timestamp with time zone,
    fill_optimistic boolean
);

create index ix_trading_order_status on trading_order (status);
create index ix_trading_order_created_at on trading_order (created_at);

create table trading_position (
    symbol varchar(12) primary key,
    market varchar(10) not null,
    quantity integer not null,
    avg_cost numeric(24, 8) not null,
    entry_fee numeric(24, 8) not null,
    opened_at timestamp with time zone not null,
    entry_rule_id varchar(100) not null,
    entry_order_id varchar(64) not null,
    initial_quantity integer not null,
    realized_native numeric(24, 8) not null
);

create table trading_daily_ledger (
    ledger_date date primary key,
    realized_pnl_krw numeric(24, 4) not null,
    orders_submitted integer not null,
    fees_krw numeric(24, 4) not null
);

create table trading_closed_trade (
    id varchar(64) primary key,
    symbol varchar(12) not null,
    market varchar(10) not null,
    quantity integer not null,
    entry_price numeric(24, 8) not null,
    exit_price numeric(24, 8) not null,
    entry_at timestamp with time zone not null,
    exit_at timestamp with time zone not null,
    entry_rule_id varchar(100) not null,
    exit_rule_id varchar(100) not null,
    net_pnl_krw numeric(24, 4) not null
);

create index ix_trading_closed_trade_exit_at on trading_closed_trade (exit_at);

-- 한 줄짜리 엔진 상태. 순환 요약은 순환이, 심장박동과 실행 정보는 엔진 프로세스가 쓴다.
create table trading_engine_status (
    id integer primary key,
    mode varchar(10) not null,
    kill_level varchar(20) not null,
    kill_source varchar(20),
    kill_reason varchar(500),
    last_cycle_at timestamp with time zone,
    last_cycle_summary varchar(2000),
    heartbeat_at timestamp with time zone,
    rules_version varchar(100),
    rules_hash varchar(64),
    toss_configured boolean,
    entries_disabled_reason varchar(500),
    stale_inputs text,
    alerts text
);

-- 비상 정지의 DB 상태. 화면(app)이 쓰고 engine이 읽는다. 한 줄이다.
create table trading_kill_switch (
    id integer primary key,
    level varchar(20) not null,
    reason varchar(500),
    changed_at timestamp with time zone not null,
    changed_by varchar(50) not null
);

create table trading_backtest_result (
    id varchar(64) primary key,
    ran_at timestamp with time zone not null,
    rules_version varchar(100) not null,
    from_date date,
    to_date date,
    price_only boolean not null,
    result_json text not null
);

create index ix_trading_backtest_ran_at on trading_backtest_result (ran_at);

-- 모의 증권사(PaperBroker)의 상태. 재시작해도 미체결 주문, 보호 주문, 보유 종목이 남는다.
create table trading_paper_order (
    order_id varchar(64) primary key,
    symbol varchar(12) not null,
    market varchar(10) not null,
    side varchar(4) not null,
    kind varchar(20) not null,
    quantity integer not null,
    limit_price numeric(24, 8) not null,
    status varchar(12) not null,
    reason varchar(500),
    fill_id varchar(100),
    fill_price numeric(24, 8),
    fill_fee numeric(24, 8),
    fill_at timestamp with time zone,
    fill_optimistic boolean
);

create table trading_paper_position (
    symbol varchar(12) primary key,
    market varchar(10) not null,
    quantity integer not null,
    avg_price numeric(24, 8) not null
);

create table trading_paper_meta (
    id integer primary key,
    fill_seq integer not null
);
