-- ADR-0035 3단계, 설계 6절: 뉴스 관문(entryNewsGate)에 막힌 진입 후보. engine만 쓴다.
-- 막지 않았다면 냈을 진입 주문(지정가, 수량, 입력 스냅샷의 계획)을 남겨, 30건 이상 쌓이면 통과한 후보와 수익을 견준다.
-- 후보는 시장·종목·완결일마다 하나다. 순환마다 다시 막히므로 처음 막힌 것(처음 경로)만 남기고,
-- engine은 이 표를 다시 읽어 같은 완결일의 신호를 판정이 창을 벗어난 뒤에도 사지 않는다.
-- bar_date는 차트 신호가 나온 완결 일봉 날짜이고, 일봉 신호가 없는 경로는 그 시장의 마지막 완결 일봉 날짜다.
-- 판정의 prompt_version은 계약 뷰 trading_judgment_v에 없어서 판정이 막은 행은 비어 있다.
create table trading_news_gate_block (
    id varchar(64) primary key,
    blocked_at timestamp with time zone not null,
    market varchar(10) not null,
    symbol varchar(12) not null,
    entry_rule_id varchar(100) not null,
    bar_date date not null,
    signal_id varchar(200),
    reason varchar(30) not null,
    judgment_id varchar(64),
    opinion_id varchar(64),
    model_id varchar(100) not null,
    prompt_version varchar(50),
    probability numeric(10, 8) not null,
    decided_at timestamp with time zone not null,
    limit_price numeric(24, 8) not null,
    last_price numeric(24, 8) not null,
    quantity integer not null,
    input_snapshot text not null,
    rules_version varchar(100) not null,
    rules_hash varchar(64) not null,
    constraint ck_trading_news_gate_block_evidence check (
        (reason = 'news_negative' and judgment_id is not null and opinion_id is null)
        or (reason = 'opinion_sell' and opinion_id is not null and judgment_id is null)
    )
);

-- symbol이 앞이라 엔진이 후보 종목들로 막힌 기록을 읽을 때(symbol in ...)도 이 색인을 쓴다.
create unique index ux_trading_news_gate_block_candidate on trading_news_gate_block (symbol, market, bar_date);
create index ix_trading_news_gate_block_blocked_at on trading_news_gate_block (blocked_at);
