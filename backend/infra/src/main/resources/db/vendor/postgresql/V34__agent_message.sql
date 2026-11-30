-- 에이전트 메시지 (ADR-0021 3절, agent 컨텍스트 소유). 공시 판정, 시장 분위기, 매매 의견을 넣기만 한다.
-- 다시 판단하면 새 메시지다. 입력은 ID로만 가리킨다(agent_message_input). 시장 전체(분위기)의 symbol은 ''이다.
create table agent_message (
    id uuid primary key,
    agent varchar(20) not null check (agent in ('DISCLOSURE', 'MARKET_MOOD', 'TRADE_OPINION')),
    model_id varchar(100) not null,
    prompt_version varchar(50) not null,
    rule_version varchar(30),
    market varchar(2) not null check (market in ('KR', 'US')),
    symbol varchar(12) not null,
    session_date date,
    subject_article_id uuid,
    trigger_cluster_id uuid,
    label varchar(20) not null,
    probability numeric(10, 8) not null check (probability >= 0 and probability <= 1),
    threshold numeric(10, 8) not null,
    withheld boolean not null,
    late boolean not null,
    payload jsonb not null,
    input_snapshot jsonb not null,
    input_hash char(64) not null,
    trigger_kind varchar(12) not null check (trigger_kind in ('EVENT', 'SCHEDULE', 'CATCH_UP')),
    latency_ms integer,
    created_at timestamp with time zone not null,
    constraint agent_message_decision check (threshold is not null and withheld is not null),
    constraint agent_message_required_by_agent check (
        (agent = 'DISCLOSURE' and subject_article_id is not null and symbol <> ''
            and label in ('positive', 'negative', 'neutral'))
        or (agent = 'MARKET_MOOD' and session_date is not null and rule_version is not null and symbol = ''
            and label in ('risk_on', 'neutral', 'risk_off', 'unknown'))
        or (agent = 'TRADE_OPINION' and trigger_cluster_id is not null and symbol <> ''
            and label in ('buy', 'sell', 'hold'))
    ),
    constraint agent_message_unknown_mood check (label <> 'unknown' or (probability = 0 and withheld))
);

-- 공시 하나는 모델·프롬프트 버전마다 한 번만 판정한다.
create unique index ux_agent_message_disclosure on agent_message (subject_article_id, model_id, prompt_version)
    where agent = 'DISCLOSURE';
-- 매매일마다 분위기는 하나다.
create unique index ux_agent_message_mood on agent_message (market, session_date, prompt_version)
    where agent = 'MARKET_MOOD';
create unique index ux_agent_message_opinion_trigger on agent_message (trigger_cluster_id, prompt_version)
    where agent = 'TRADE_OPINION';
-- 같은 종목 최근 기록(화면, 의견 입력), 채점과 상태.
create index ix_agent_message_symbol on agent_message (symbol, market, agent, created_at desc);
create index ix_agent_message_agent_created on agent_message (agent, created_at);

-- 입력 링크. 메시지와 한 트랜잭션으로 넣는다. 링크 없는 메시지는 없다.
create table agent_message_input (
    message_id uuid not null references agent_message (id),
    input_kind varchar(20) not null check (input_kind in ('ARTICLE', 'JUDGMENT', 'CLUSTER', 'TRIGGER_CLUSTER', 'MESSAGE', 'INDICATOR')),
    input_ref varchar(120) not null,
    primary key (message_id, input_kind, input_ref)
);

-- 한 사건 묶음은 의견을 딱 한 번 부른다(쉬는 시간에 함께 모인 묶음도 이 링크로 소비된다).
create unique index ux_agent_input_trigger on agent_message_input (input_ref) where input_kind = 'TRIGGER_CLUSTER';
-- 기사에서 메시지를 거꾸로 찾는다(흐름 화면).
create index ix_agent_input_ref on agent_message_input (input_kind, input_ref);

-- 메시지는 주문 사유의 사슬이라 판정 표보다 한 단계 세게 막는다: UPDATE와 DELETE(그리고 TRUNCATE)는 DB가 거절한다.
create function agent_message_insert_only() returns trigger as $$
begin
    raise exception 'agent messages are insert-only (% on %)', tg_op, tg_table_name;
end;
$$ language plpgsql;

create trigger agent_message_no_update_delete
    before update or delete on agent_message
    for each row execute function agent_message_insert_only();

create trigger agent_message_input_no_update_delete
    before update or delete on agent_message_input
    for each row execute function agent_message_insert_only();

create trigger agent_message_no_truncate
    before truncate on agent_message
    for each statement execute function agent_message_insert_only();

create trigger agent_message_input_no_truncate
    before truncate on agent_message_input
    for each statement execute function agent_message_insert_only();

-- 버린 출력과 실패. 운영 기록이라 불변 규칙 밖이고 90일이 지나면 지운다.
create table agent_rejection (
    id uuid primary key,
    agent varchar(20) not null check (agent in ('DISCLOSURE', 'MARKET_MOOD', 'TRADE_OPINION')),
    model_id varchar(100) not null,
    prompt_version varchar(50) not null,
    market varchar(2) not null,
    symbol varchar(12) not null,
    trigger_ref varchar(120) not null,
    input_hash char(64),
    reason varchar(30) not null check (reason in ('unreachable', 'timeout', 'not_json', 'schema_invalid', 'enum_unknown',
                                                  'out_of_range', 'too_long', 'save_failed')),
    raw_excerpt varchar(500),
    created_at timestamp with time zone not null
);

create index ix_agent_rejection_trigger on agent_rejection (agent, trigger_ref);
create index ix_agent_rejection_created on agent_rejection (created_at);
