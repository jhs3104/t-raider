-- ADR-0037 2단계: 에이전트 팀 회의(그림자). H2(fake 프로필) 판이다. 운영 판은 db/vendor/postgresql/V45__agent_team_meeting.sql이다.
-- H2는 jsonb와 plpgsql 트리거를 받지 않고, 2.4.240의 메모리 DB에서는 in·= 비교로 쓴 CHECK가 그것을 만든 연결이 닫힌 뒤
-- 모든 INSERT를 거절한다(V44 참고). 그래서 열과 키만 같고 CHECK는 두지 않는다. 값은 코드(도메인 모델)가 검사하고,
-- 넣기만 하는 규칙은 코드(JdbcTeamMeetingStore)가 지킨다. 화면을 보는 가짜 실행에만 쓴다.

create table team_meeting (
    id uuid primary key,
    market varchar(2) not null,
    session_date date not null,
    slot varchar(10) not null,
    model_id varchar(100) not null,
    max_rounds integer not null,
    max_calls integer not null,
    max_duration_seconds integer not null,
    agenda_pool varchar(1000) not null,
    started_at timestamp with time zone not null
);
create unique index ux_team_meeting_slot on team_meeting (market, session_date, slot);

create table team_meeting_end (
    meeting_id uuid primary key references team_meeting (id),
    ended_at timestamp with time zone not null,
    end_reason varchar(20) not null,
    rounds integer not null,
    llm_calls integer not null,
    budget_exceeded boolean not null,
    agenda varchar(1000) not null
);

create table team_meeting_post (
    id uuid primary key,
    meeting_id uuid not null references team_meeting (id),
    seq integer not null,
    role varchar(20) not null,
    phase varchar(12) not null,
    round integer not null,
    model_id varchar(100) not null,
    prompt_version varchar(50) not null,
    check_version varchar(30) not null,
    status varchar(10) not null,
    text varchar(600),
    fields varchar(100000),
    discard_reason varchar(30),
    raw_excerpt varchar(500),
    input_refs varchar(100000) not null,
    input_hash char(64) not null,
    latency_ms integer,
    created_at timestamp with time zone not null
);
create unique index ux_team_meeting_post_seq on team_meeting_post (meeting_id, seq);

create table team_meeting_tool_call (
    id uuid primary key,
    meeting_id uuid not null references team_meeting (id),
    role varchar(20) not null,
    tool varchar(20) not null,
    input varchar(100000) not null,
    result_ids varchar(100000) not null,
    result_snapshot varchar(100000),
    failed boolean not null,
    called_at timestamp with time zone not null
);
create index ix_team_meeting_tool_call_meeting on team_meeting_tool_call (meeting_id);

create table team_decision (
    id uuid primary key,
    meeting_id uuid not null references team_meeting (id),
    market varchar(2) not null,
    model_id varchar(100) not null,
    prompt_version varchar(50) not null,
    status varchar(12) not null,
    discard_reason varchar(30),
    budget_exceeded boolean not null,
    valid_until timestamp with time zone not null,
    payload varchar(100000) not null,
    input_refs varchar(100000) not null,
    raw_excerpt varchar(500),
    input_hash char(64) not null,
    latency_ms integer,
    created_at timestamp with time zone not null
);
create index ix_team_decision_market_created on team_decision (market, created_at);
create index ix_team_decision_meeting on team_decision (meeting_id);
create index ix_team_decision_valid_until on team_decision (valid_until);

create table team_decision_item (
    decision_id uuid not null references team_decision (id),
    seq integer not null,
    market varchar(2) not null,
    symbol varchar(12) not null,
    action varchar(4) not null,
    target_weight numeric(5, 4) not null,
    stop_price numeric(20, 6),
    target_price numeric(20, 6),
    holding_days integer not null,
    reason_codes varchar(200) not null,
    supporters varchar(100) not null,
    opposers varchar(100) not null,
    primary key (decision_id, seq)
);
create unique index ux_team_decision_item_symbol on team_decision_item (decision_id, symbol);
