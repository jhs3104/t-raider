-- ADR-0038: 사건이 생기면 팀 회의를 연다. PostgreSQL 판이다. H2 판(db/vendor/h2/V47__agent_event_meeting.sql)에는 CHECK, jsonb, 트리거가 없다.
-- 회의 종류는 slot 열이다: 정해진 회의 PRE_OPEN과 사건 회의 EVENT. MIDDAY·PRE_CLOSE는 ADR-0037 일정의 옛 기록이라 CHECK에 남긴다.
-- 사건 회의는 가장 이른 사건의 종류·입력 ID와, 그 사건에서 회의 시작까지 걸린 시간(ms)을 회의 줄에 남긴다.
-- 회의에 모인 사건과 회의를 열지 못한 사건(이유 포함)은 모두 team_meeting_trigger에 한 줄씩 넣는다. 표는 넣기만 한다.

alter table team_meeting drop constraint team_meeting_slot_check;
alter table team_meeting add constraint ck_team_meeting_slot check (slot in ('PRE_OPEN', 'MIDDAY', 'PRE_CLOSE', 'EVENT'));

alter table team_meeting add column trigger_kind varchar(12);
alter table team_meeting add column trigger_ref varchar(200);
alter table team_meeting add column trigger_delay_ms bigint;
-- CHECK는 NULL로 평가되면 통과하므로, 사건 회의의 세 열은 is not null을 따로 적는다.
alter table team_meeting add constraint ck_team_meeting_trigger check (
    (slot = 'EVENT' and trigger_kind is not null and trigger_ref is not null and trigger_delay_ms is not null
        and trigger_kind in ('DISCLOSURE', 'NEWS', 'PRICE_MOVE', 'INDEX_MOVE') and trigger_delay_ms >= 0)
    or (slot <> 'EVENT' and trigger_kind is null and trigger_ref is null and trigger_delay_ms is null)
);

-- 정해진 회의는 같은 시장·매매일·회의 때에 한 번만 연다. 사건 회의는 하루 여러 번 열린다(상한은 코드가 센다).
drop index ux_team_meeting_slot;
create unique index ux_team_meeting_slot on team_meeting (market, session_date, slot) where slot <> 'EVENT';
create index ix_team_meeting_market_started on team_meeting (market, started_at);

-- input_ref는 사건 입력 ID다: disclosure:<공시 판정 ID>, cluster:<사건 묶음 ID>, price:<종목>@<매매일>:<단계>, index:<지수>@<매매일>:<단계>.
-- 같은 입력은 시장마다 한 번만 기록한다. input_values는 사건을 정한 값(확률, 가격, 등락률 등)이다.
-- meeting_id가 있으면 그 회의를 연(그 회의에 모인) 사건이고, 없으면 skip_reason이 회의를 열지 못한 이유다.
-- holding은 보유 종목 사건인지다(ADR-0041): 가격·지수 사건은 늘 true, 공시·뉴스는 그때 TEAM 보유 종목에 대한 것이면 true.
-- 보유 종목 사건이 하나도 없는 사건 회의가 그 밖의 사건 회의이고, 하루 상한(4번)을 코드가 센다. 걸리면 skip_reason이 OTHER_CAP이다.
create table team_meeting_trigger (
    id uuid primary key,
    market varchar(2) not null check (market in ('KR', 'US')),
    kind varchar(12) not null check (kind in ('DISCLOSURE', 'NEWS', 'PRICE_MOVE', 'INDEX_MOVE')),
    symbol varchar(12),
    index_id varchar(20),
    input_ref varchar(200) not null,
    input_values jsonb not null,
    observed_at timestamp with time zone not null,
    meeting_id uuid references team_meeting (id),
    skip_reason varchar(20)
        check (skip_reason in ('OUTSIDE_SESSION', 'DAILY_CAP', 'SUBJECT_COOLDOWN', 'STALE', 'NO_HOLDINGS', 'OTHER_CAP')),
    recorded_at timestamp with time zone not null,
    holding boolean not null,
    constraint ck_team_meeting_trigger_holding check (holding or kind not in ('PRICE_MOVE', 'INDEX_MOVE')),
    constraint ck_team_meeting_trigger_outcome check ((meeting_id is null) <> (skip_reason is null)),
    constraint ck_team_meeting_trigger_subject check (
        (kind = 'INDEX_MOVE' and symbol is null and index_id is not null)
        or (kind <> 'INDEX_MOVE' and symbol is not null and index_id is null)
    )
);
create unique index ux_team_meeting_trigger_ref on team_meeting_trigger (market, input_ref);
create index ix_team_meeting_trigger_meeting on team_meeting_trigger (meeting_id) where meeting_id is not null;

-- 넣기만 한다: V34의 agent_message_insert_only()로 UPDATE·DELETE·TRUNCATE를 거절한다.
create trigger team_meeting_trigger_no_update_delete before update or delete on team_meeting_trigger
    for each row execute function agent_message_insert_only();
create trigger team_meeting_trigger_no_truncate before truncate on team_meeting_trigger
    for each statement execute function agent_message_insert_only();
