-- ADR-0039: 회의 역할이 도구를 요청하고 의장이 검사해서 실행한다. ADR-0040: 회의 예산은 라운드와 시간뿐이다.
-- PostgreSQL 판이다. H2 판(db/vendor/h2/V48__agent_team_tool_requests.sql)에는 CHECK와 트리거가 없다. 새 표도 넣기만 한다.

-- LLM 호출 수 상한이 없어졌다(ADR-0040). 옛 회의 줄의 max_calls는 그대로 두고 새 줄은 null이다.
-- max_tool_requests는 회의 하나에서 도구 요청을 실행하는 상한이다(정해진 회의 30, 사건 회의 15). 옛 줄은 null이다.
alter table team_meeting alter column max_calls drop not null;
alter table team_meeting add column max_tool_requests integer;
alter table team_meeting add constraint ck_team_meeting_max_tool_requests check (max_tool_requests between 0 and 30);

-- TIME_RESERVE: 남은 시간이 리스크 검토와 결정 몫(2분)뿐이라 토론을 멈췄다. 예산 초과가 아니다. BUDGET_CALLS는 옛 줄에만 있다.
alter table team_meeting_end drop constraint team_meeting_end_end_reason_check;
alter table team_meeting_end add constraint ck_team_meeting_end_reason
    check (end_reason in ('TRADER_READY', 'QUIET_ROUND', 'TIME_RESERVE', 'BUDGET_ROUNDS', 'BUDGET_CALLS', 'BUDGET_TIME'));

-- SUPERSEDED: 도구를 요청해서 다시 부른 차례의 첫 글. 칸은 남기고 게시판에는 오르지 않는다.
alter table team_meeting_post drop constraint team_meeting_post_status_check;
alter table team_meeting_post add constraint ck_team_meeting_post_status_value
    check (status in ('POSTED', 'PASSED', 'DISCARDED', 'SUPERSEDED'));

-- 도구 호출이 회의 처음의 기본 호출(BASE)인지 역할의 요청(REQUEST)인지. 옛 줄은 모두 기본 호출이다.
alter table team_meeting_tool_call add column origin varchar(10) not null default 'BASE';
alter table team_meeting_tool_call add constraint ck_team_meeting_tool_call_origin check (origin in ('BASE', 'REQUEST'));

-- 요청이 가리키는 글과 도구 호출이 같은 회의의 것이어야 해서 (id, meeting_id)로 묶는 외래 키를 둔다. id가 이미 기본 키라 같은 줄을 가리킨다.
alter table team_meeting_post add constraint ux_team_meeting_post_meeting unique (id, meeting_id);
alter table team_meeting_tool_call add constraint ux_team_meeting_tool_call_meeting unique (id, meeting_id);

-- 역할이 글과 함께 낸 도구 요청. post_id는 요청을 낸 글이고 seq는 그 글 안의 순서다. symbols는 쉼표로 이은 종목 코드(비면 의제 전체).
-- 실행했거나 같은 회의의 앞 결과를 줬으면(reused) tool_call_id가 그 호출이고, 거절했으면 reject_reason이 이유다.
-- SAVE_FAILED는 도구를 불렀지만 그 호출을 저장하지 못한 것, FOLLOW_UP은 다시 부른 글의 요청이다. 둘 다 실행하지 않은 요청이다.
create table team_meeting_tool_request (
    id uuid primary key,
    meeting_id uuid not null references team_meeting (id),
    post_id uuid not null,
    seq integer not null check (seq >= 1),
    role varchar(20) not null check (role in ('STOCK_ANALYST', 'NEWS_ANALYST', 'MARKET_ANALYST', 'RISK', 'TRADER')),
    tool varchar(20) not null
        check (tool in ('CHART_LEVELS', 'DISCLOSURES', 'PRIMARY_JUDGMENTS', 'HEADLINES', 'MARKET_MOOD', 'TEAM_BOOK')),
    market varchar(2) not null check (market in ('KR', 'US')),
    symbols varchar(200) not null,
    tool_call_id uuid,
    reused boolean not null,
    reject_reason varchar(20)
        check (reject_reason in ('PER_TURN_LIMIT', 'NOT_ALLOWED', 'HEADLINES_NEWS_ONLY', 'OTHER_MARKET', 'OFF_AGENDA', 'MEETING_LIMIT',
                                 'NO_TIME', 'POST_DISCARDED', 'SAVE_FAILED', 'FOLLOW_UP')),
    requested_at timestamp with time zone not null,
    constraint fk_team_meeting_tool_request_post foreign key (post_id, meeting_id) references team_meeting_post (id, meeting_id),
    constraint fk_team_meeting_tool_request_call foreign key (tool_call_id, meeting_id) references team_meeting_tool_call (id, meeting_id),
    constraint ck_team_meeting_tool_request_outcome check ((tool_call_id is null) <> (reject_reason is null)),
    constraint ck_team_meeting_tool_request_reused check (not reused or tool_call_id is not null),
    -- 기사 원문을 주는 도구는 뉴스 역할에게만 준다(ADR-0037 4절). 다른 역할의 요청은 거절로만 남는다.
    constraint ck_team_meeting_tool_request_headlines check (tool <> 'HEADLINES' or role = 'NEWS_ANALYST' or tool_call_id is null)
);
create unique index ux_team_meeting_tool_request_seq on team_meeting_tool_request (post_id, seq);
create index ix_team_meeting_tool_request_meeting on team_meeting_tool_request (meeting_id);

-- 넣기만 한다: V34의 agent_message_insert_only()로 UPDATE·DELETE·TRUNCATE를 거절한다.
create trigger team_meeting_tool_request_no_update_delete before update or delete on team_meeting_tool_request
    for each row execute function agent_message_insert_only();
create trigger team_meeting_tool_request_no_truncate before truncate on team_meeting_tool_request
    for each statement execute function agent_message_insert_only();
