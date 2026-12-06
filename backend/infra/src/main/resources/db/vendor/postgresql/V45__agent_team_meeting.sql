-- ADR-0037 2단계: 에이전트 팀 회의(그림자). agent 컨텍스트가 갖는다. PostgreSQL 판이다. H2 판(db/vendor/h2/V45__agent_team_meeting.sql)에는
-- CHECK, jsonb, 트리거가 없다. 표는 모두 넣기만 한다: 회의의 끝은 team_meeting을 고치지 않고 team_meeting_end에 따로 넣는다.
-- 버린 글과 버린 결정도 이유와 함께 남긴다. 2단계에서는 엔진이 결정을 읽지 않는다(계약 뷰 trading_team_decision_v는 3단계).

create table team_meeting (
    id uuid primary key,
    market varchar(2) not null check (market in ('KR', 'US')),
    session_date date not null,
    slot varchar(10) not null check (slot in ('PRE_OPEN', 'MIDDAY', 'PRE_CLOSE')),
    model_id varchar(100) not null,
    max_rounds integer not null,
    max_calls integer not null,
    max_duration_seconds integer not null,
    -- 쉼표로 이은 종목 코드: 브리핑에서 본 후보 범위(TEAM 보유 종목 포함).
    agenda_pool varchar(1000) not null,
    started_at timestamp with time zone not null
);
-- 같은 시장·매매일·회의 때는 한 번만 연다.
create unique index ux_team_meeting_slot on team_meeting (market, session_date, slot);

create table team_meeting_end (
    meeting_id uuid primary key references team_meeting (id),
    ended_at timestamp with time zone not null,
    end_reason varchar(20) not null
        check (end_reason in ('TRADER_READY', 'QUIET_ROUND', 'BUDGET_ROUNDS', 'BUDGET_CALLS', 'BUDGET_TIME')),
    rounds integer not null,
    llm_calls integer not null check (llm_calls >= 0),
    budget_exceeded boolean not null,
    agenda varchar(1000) not null
);

-- 게시글. fields는 정해진 칸(stances, reasonCodes, to, readyToDecide)이고 버린 글은 null이다.
-- input_refs는 이 글을 쓸 때 본 도구 호출(tool:<id>)과 게시글(post:<id>)이다. check_version은 이 글에 건 글 검사 규칙의 버전이다
-- (MeetingPostCheckService.VERSION). 버린 글의 비율을 규칙 버전별로 견준다.
create table team_meeting_post (
    id uuid primary key,
    meeting_id uuid not null references team_meeting (id),
    seq integer not null,
    role varchar(20) not null check (role in ('STOCK_ANALYST', 'NEWS_ANALYST', 'MARKET_ANALYST', 'RISK', 'TRADER')),
    phase varchar(12) not null check (phase in ('BRIEFING', 'ROUND', 'RISK_REVIEW')),
    round integer not null,
    model_id varchar(100) not null,
    prompt_version varchar(50) not null,
    check_version varchar(30) not null,
    status varchar(10) not null check (status in ('POSTED', 'PASSED', 'DISCARDED')),
    text varchar(600),
    fields jsonb,
    discard_reason varchar(30),
    raw_excerpt varchar(500),
    input_refs jsonb not null,
    input_hash char(64) not null,
    latency_ms integer,
    created_at timestamp with time zone not null,
    constraint ck_team_meeting_post_status check (
        (status = 'DISCARDED' and discard_reason is not null and fields is null)
        or (status <> 'DISCARDED' and discard_reason is null and fields is not null and text is not null)
    )
);
create unique index ux_team_meeting_post_seq on team_meeting_post (meeting_id, seq);

-- 도구 호출. 결과의 ID를 남기고, 나중에 바뀌는 값(TEAM 장부, 지수, 글로벌 지표, 분위기, 일봉 지표)은 역할이 본 그대로
-- result_snapshot에 남긴다. 고치지 않는 기록(판정, 공시 판정, 기사)을 주는 도구는 ID만 남기고 result_snapshot이 null이다.
create table team_meeting_tool_call (
    id uuid primary key,
    meeting_id uuid not null references team_meeting (id),
    role varchar(20) not null check (role in ('STOCK_ANALYST', 'NEWS_ANALYST', 'MARKET_ANALYST', 'RISK', 'TRADER')),
    tool varchar(20) not null
        check (tool in ('CHART_LEVELS', 'DISCLOSURES', 'PRIMARY_JUDGMENTS', 'HEADLINES', 'MARKET_MOOD', 'TEAM_BOOK')),
    input jsonb not null,
    result_ids jsonb not null,
    result_snapshot jsonb,
    failed boolean not null,
    called_at timestamp with time zone not null,
    -- 기사 원문을 주는 도구는 뉴스 역할만 부른다(ADR-0037 4절).
    constraint ck_team_meeting_tool_headlines check (tool <> 'HEADLINES' or role = 'NEWS_ANALYST')
);
create index ix_team_meeting_tool_call_meeting on team_meeting_tool_call (meeting_id);

-- 팀 결정. DISCARDED면 줄이 없다. budget_exceeded면 BUY 줄을 넣지 않는다(payload에는 원래 출력이 남는다).
-- valid_until은 그 시장의 다음 회의 예정 시각이다(ADR-0037 6절). input_refs는 결정을 낼 때 본 도구 호출과 게시글이다.
create table team_decision (
    id uuid primary key,
    meeting_id uuid not null references team_meeting (id),
    market varchar(2) not null check (market in ('KR', 'US')),
    model_id varchar(100) not null,
    prompt_version varchar(50) not null,
    status varchar(12) not null check (status in ('ACCEPTED', 'DISCARDED')),
    discard_reason varchar(30),
    budget_exceeded boolean not null,
    valid_until timestamp with time zone not null,
    payload jsonb not null,
    input_refs jsonb not null,
    raw_excerpt varchar(500),
    input_hash char(64) not null,
    latency_ms integer,
    created_at timestamp with time zone not null,
    constraint ck_team_decision_status check ((status = 'DISCARDED') = (discard_reason is not null))
);
create index ix_team_decision_market_created on team_decision (market, created_at);
create index ix_team_decision_meeting on team_decision (meeting_id);
-- 엔진은 유효 기간 안의 받아들여진 결정만 읽는다(trading_team_decision_v).
create index ix_team_decision_valid_until on team_decision (valid_until) where status = 'ACCEPTED';

create table team_decision_item (
    decision_id uuid not null references team_decision (id),
    seq integer not null,
    market varchar(2) not null check (market in ('KR', 'US')),
    symbol varchar(12) not null,
    action varchar(4) not null check (action in ('BUY', 'SELL', 'HOLD')),
    target_weight numeric(5, 4) not null check (target_weight >= 0 and target_weight <= 1),
    stop_price numeric(20, 6) check (stop_price > 0),
    target_price numeric(20, 6) check (target_price > 0),
    holding_days integer not null check (holding_days between 1 and 20),
    reason_codes varchar(200) not null,
    supporters varchar(100) not null,
    opposers varchar(100) not null,
    primary key (decision_id, seq)
);
create unique index ux_team_decision_item_symbol on team_decision_item (decision_id, symbol);

-- 넣기만 한다: V34의 agent_message_insert_only()로 UPDATE·DELETE·TRUNCATE를 거절한다.
create trigger team_meeting_no_update_delete before update or delete on team_meeting
    for each row execute function agent_message_insert_only();
create trigger team_meeting_end_no_update_delete before update or delete on team_meeting_end
    for each row execute function agent_message_insert_only();
create trigger team_meeting_post_no_update_delete before update or delete on team_meeting_post
    for each row execute function agent_message_insert_only();
create trigger team_meeting_tool_call_no_update_delete before update or delete on team_meeting_tool_call
    for each row execute function agent_message_insert_only();
create trigger team_decision_no_update_delete before update or delete on team_decision
    for each row execute function agent_message_insert_only();
create trigger team_decision_item_no_update_delete before update or delete on team_decision_item
    for each row execute function agent_message_insert_only();
create trigger team_meeting_no_truncate before truncate on team_meeting
    for each statement execute function agent_message_insert_only();
create trigger team_meeting_end_no_truncate before truncate on team_meeting_end
    for each statement execute function agent_message_insert_only();
create trigger team_meeting_post_no_truncate before truncate on team_meeting_post
    for each statement execute function agent_message_insert_only();
create trigger team_meeting_tool_call_no_truncate before truncate on team_meeting_tool_call
    for each statement execute function agent_message_insert_only();
create trigger team_decision_no_truncate before truncate on team_decision
    for each statement execute function agent_message_insert_only();
create trigger team_decision_item_no_truncate before truncate on team_decision_item
    for each statement execute function agent_message_insert_only();
