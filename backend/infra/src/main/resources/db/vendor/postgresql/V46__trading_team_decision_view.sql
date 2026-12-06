-- DB 계약 뷰 (ADR-0037 1절, 3단계). 매매 엔진은 팀 결정을 이 뷰로만 읽는다(agent 패키지와 agent 표를 직접 모른다).
-- 받아들여진(ACCEPTED) 결정의 항목만, 결정과 시장이 같은 항목만 나간다. 버린 결정은 나가지 않는다.
-- 예산을 넘긴 회의의 결정에는 BUY 항목이 저장되지 않는다(ADR-0037 3절). 뷰도 그런 BUY를 한 번 더 거른다.
-- PostgreSQL 판과 H2 판의 내용은 같다.
create view trading_team_decision_v as
select i.decision_id, d.meeting_id, i.seq, i.market, i.symbol, i.action, i.target_weight, i.stop_price, i.target_price,
       i.holding_days, d.created_at as decided_at, d.valid_until
from team_decision_item i
join team_decision d on d.id = i.decision_id
where d.status = 'ACCEPTED'
  and i.market = d.market
  and not (d.budget_exceeded and i.action = 'BUY');
