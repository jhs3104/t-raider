-- 에이전트 메시지의 채점 (ADR-0021 9절, evaluation 컨텍스트 소유). 판정의 outcome, 차트 판정의 chart_judgment_outcome과 섞지 않는다.
-- (메시지, 변형, 지평)마다 한 번만 넣고 고치지 않는다. 해당 일봉이 생길 때까지 넣지 않고 기다린다.
-- agent와 label은 evaluation이 정한 문자열이다(agent 컨텍스트의 enum을 가져오지 않는다).
create table agent_outcome (
    message_id uuid not null,
    variant varchar(10) not null check (variant in ('main', 'combined', 'numeric', 'llm')),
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
