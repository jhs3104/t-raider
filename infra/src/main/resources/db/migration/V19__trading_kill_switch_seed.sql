-- 비상 정지 DB 상태의 줄을 처음 한 번 채워 둔다. 읽는 쪽은 이 줄이 없으면 전체 정지(HALT)로 본다(ADR-0018).
insert into trading_kill_switch (id, level, reason, changed_at, changed_by)
select 1, 'NONE', 'initial row', current_timestamp, 'migration'
where not exists (select 1 from trading_kill_switch where id = 1);
