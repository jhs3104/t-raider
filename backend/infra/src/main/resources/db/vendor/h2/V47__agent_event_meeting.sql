-- ADR-0038: 사건이 생기면 팀 회의를 연다. H2(fake 프로필) 판이다. 운영 판은 db/vendor/postgresql/V47__agent_event_meeting.sql이다.
-- V45 H2 판처럼 열과 키만 같고 CHECK, jsonb, 트리거는 두지 않는다(H2 2.4.240의 CHECK 문제는 V44 참고). 값은 도메인 모델이 검사한다.
-- H2는 조건부 유일 인덱스가 없어서 (시장, 매매일, 회의 때)의 유일 인덱스를 일반 인덱스로 바꾼다. 정해진 회의를 한 번만 여는 것은
-- 코드(TeamMeetingRepository.held)가 지킨다. 화면을 보는 가짜 실행에만 쓴다.

alter table team_meeting add column trigger_kind varchar(12);
alter table team_meeting add column trigger_ref varchar(200);
alter table team_meeting add column trigger_delay_ms bigint;

drop index ux_team_meeting_slot;
create index ix_team_meeting_slot on team_meeting (market, session_date, slot);
create index ix_team_meeting_market_started on team_meeting (market, started_at);

create table team_meeting_trigger (
    id uuid primary key,
    market varchar(2) not null,
    kind varchar(12) not null,
    symbol varchar(12),
    index_id varchar(20),
    input_ref varchar(200) not null,
    input_values varchar(100000) not null,
    observed_at timestamp with time zone not null,
    meeting_id uuid references team_meeting (id),
    skip_reason varchar(20),
    recorded_at timestamp with time zone not null,
    holding boolean not null
);
create unique index ux_team_meeting_trigger_ref on team_meeting_trigger (market, input_ref);
create index ix_team_meeting_trigger_meeting on team_meeting_trigger (meeting_id);
