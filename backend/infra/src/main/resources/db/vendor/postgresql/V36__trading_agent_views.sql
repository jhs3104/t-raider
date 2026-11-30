-- DB 계약 뷰 (ADR-0021 10절). 매매 엔진은 에이전트 메시지를 이 두 뷰로만 읽는다(agent 패키지를 import하지 않는다).
-- 엔진은 시점 기준으로 읽는다(decided_at <= asOf).
create view trading_opinion_v as
select m.id as message_id, m.symbol, m.market, m.model_id, m.prompt_version,
       m.label as action, m.probability, m.threshold, m.withheld, m.late,
       m.created_at as decided_at, m.trigger_cluster_id
from agent_message m
where m.agent = 'TRADE_OPINION';

create view trading_mood_v as
select m.id as message_id, m.market, m.session_date, m.prompt_version, m.rule_version,
       m.label as state, m.probability, m.late, m.created_at as decided_at,
       (m.payload ->> 'numericScore')::numeric as numeric_score,
       (m.payload ->> 'combinedScore')::numeric as combined_score
from agent_message m
where m.agent = 'MARKET_MOOD';
