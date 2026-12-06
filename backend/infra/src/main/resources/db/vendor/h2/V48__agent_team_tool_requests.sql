-- ADR-0039·0040: 도구 요청과 시간·라운드 예산. H2(fake 프로필) 판이다. 운영 판은 db/vendor/postgresql/V48__agent_team_tool_requests.sql이다.
-- V45 H2 판처럼 열과 키만 같고 CHECK와 트리거는 두지 않는다(H2 2.4.240의 CHECK 문제는 V44 참고). 값은 도메인 모델이 검사하고,
-- 넣기만 하는 규칙은 코드(JdbcTeamMeetingStore)가 지킨다. 화면을 보는 가짜 실행에만 쓴다.

alter table team_meeting alter column max_calls drop not null;
alter table team_meeting add column max_tool_requests integer;

alter table team_meeting_tool_call add column origin varchar(10) default 'BASE' not null;

alter table team_meeting_post add constraint ux_team_meeting_post_meeting unique (id, meeting_id);
alter table team_meeting_tool_call add constraint ux_team_meeting_tool_call_meeting unique (id, meeting_id);

create table team_meeting_tool_request (
    id uuid primary key,
    meeting_id uuid not null references team_meeting (id),
    post_id uuid not null,
    seq integer not null,
    role varchar(20) not null,
    tool varchar(20) not null,
    market varchar(2) not null,
    symbols varchar(200) not null,
    tool_call_id uuid,
    reused boolean not null,
    reject_reason varchar(20),
    requested_at timestamp with time zone not null,
    constraint fk_team_meeting_tool_request_post foreign key (post_id, meeting_id) references team_meeting_post (id, meeting_id),
    constraint fk_team_meeting_tool_request_call foreign key (tool_call_id, meeting_id) references team_meeting_tool_call (id, meeting_id)
);
create unique index ux_team_meeting_tool_request_seq on team_meeting_tool_request (post_id, seq);
create index ix_team_meeting_tool_request_meeting on team_meeting_tool_request (meeting_id);
