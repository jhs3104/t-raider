-- H2(fake 프로필) 판. 운영 판은 db/vendor/postgresql/V37__agent_deliberation.sql이다(ADR-0022 3절).
-- H2에서는 이름 없이 만든 CHECK를 이름으로 지울 수 없어서, 메모리 DB가 비어 있는 이 시점에 에이전트 표들을 새 정의로 다시 만든다.
-- 열과 CHECK는 운영 판과 같다. 조건부 유일 인덱스와 트리거는 H2에 없고, 유일성은 코드(JdbcAgentMessageStore)가 지킨다.
drop view trading_opinion_v;
drop view trading_mood_v;
drop table agent_message_input;
drop table agent_message;
drop table agent_rejection;
drop table agent_outcome;

create table agent_message (
    id uuid primary key,
    agent varchar(20) not null check (agent in ('DISCLOSURE', 'MARKET_MOOD', 'TRADE_OPINION', 'OPINION_REVIEW')),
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
    created_at timestamp with time zone not null,
    deliberation_id uuid,
    step varchar(10),
    copied_from_draft boolean default false not null,
    constraint agent_message_step check (
        (step is null and deliberation_id is null and copied_from_draft = false)
        or (agent = 'TRADE_OPINION' and step = 'DRAFT' and deliberation_id is not null and copied_from_draft = false)
        or (agent = 'TRADE_OPINION' and step = 'FINAL' and deliberation_id is not null)
        or (agent = 'OPINION_REVIEW' and step = 'REVIEW' and deliberation_id is not null and copied_from_draft = false)
    )
);

create index ix_agent_message_symbol on agent_message (symbol, market, agent, created_at);
create index ix_agent_message_agent_created on agent_message (agent, created_at);
create index ix_agent_message_deliberation on agent_message (deliberation_id, step);

create table agent_message_input (
    message_id uuid not null references agent_message (id),
    input_kind varchar(20) not null
        check (input_kind in ('ARTICLE', 'JUDGMENT', 'CLUSTER', 'TRIGGER_CLUSTER', 'MESSAGE', 'INDICATOR', 'REPLY_TO')),
    input_ref varchar(120) not null,
    primary key (message_id, input_kind, input_ref)
);

create index ix_agent_input_ref on agent_message_input (input_kind, input_ref);

create table agent_rejection (
    id uuid primary key,
    agent varchar(20) not null check (agent in ('DISCLOSURE', 'MARKET_MOOD', 'TRADE_OPINION', 'OPINION_REVIEW')),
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

create table agent_outcome (
    message_id uuid not null,
    variant varchar(10) not null check (variant in ('main', 'combined', 'numeric', 'llm', 'draft')),
    horizon_days smallint not null check (horizon_days > 0),
    agent varchar(20) not null,
    model_id varchar(100) not null,
    prompt_version varchar(50) not null,
    market varchar(2) not null,
    symbol varchar(12) not null,
    label varchar(20) not null,
    probability numeric(10, 8) not null,
    withheld boolean not null,
    late boolean not null,
    reference_day date not null,
    reference_price numeric(24, 6) not null,
    end_day date not null,
    return_value numeric(24, 12),
    benchmark_return numeric(24, 12),
    excess numeric(24, 12),
    hit boolean,
    actionable boolean not null,
    evaluated_at timestamp with time zone not null,
    primary key (message_id, variant, horizon_days)
);

create index ix_agent_outcome_agent on agent_outcome (agent, model_id, prompt_version, horizon_days);

create view trading_opinion_v as
select m.id as message_id, m.symbol, m.market, m.model_id, m.prompt_version,
       m.label as action, m.probability, m.threshold, m.withheld, m.late,
       m.created_at as decided_at, m.trigger_cluster_id
from agent_message m
where m.agent = 'TRADE_OPINION' and (m.step is null or m.step = 'FINAL');

create view trading_mood_v as
select m.id as message_id, m.market, m.session_date, m.prompt_version, m.rule_version,
       m.label as state, m.probability, m.late, m.created_at as decided_at,
       cast(null as numeric(24, 12)) as numeric_score,
       cast(null as numeric(24, 12)) as combined_score
from agent_message m
where m.agent = 'MARKET_MOOD';
