-- H2(fake 프로필) 판. 운영 판은 db/vendor/postgresql/V34__agent_message.sql이다(ADR-0021 3절).
-- H2는 jsonb, 조건부(partial) 유일 인덱스, plpgsql 트리거를 받지 않는다. 열과 CHECK는 같고, JSON은 글자로 두며,
-- 넣기만 하는 규칙과 유일성은 코드(JdbcAgentMessageStore)가 지킨다. 화면을 보는 가짜 실행에만 쓴다.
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
    payload varchar(1000000) not null,
    input_snapshot varchar(1000000) not null,
    input_hash char(64) not null,
    trigger_kind varchar(12) not null check (trigger_kind in ('EVENT', 'SCHEDULE', 'CATCH_UP')),
    latency_ms integer,
    created_at timestamp with time zone not null
);

create index ix_agent_message_symbol on agent_message (symbol, market, agent, created_at);
create index ix_agent_message_agent_created on agent_message (agent, created_at);

create table agent_message_input (
    message_id uuid not null references agent_message (id),
    input_kind varchar(20) not null check (input_kind in ('ARTICLE', 'JUDGMENT', 'CLUSTER', 'TRIGGER_CLUSTER', 'MESSAGE', 'INDICATOR')),
    input_ref varchar(120) not null,
    primary key (message_id, input_kind, input_ref)
);

create index ix_agent_input_ref on agent_message_input (input_kind, input_ref);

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
