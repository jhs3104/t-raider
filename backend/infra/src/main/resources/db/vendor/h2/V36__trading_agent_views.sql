-- H2(fake 프로필) 판. 운영 판은 db/vendor/postgresql/V36__trading_agent_views.sql이다(ADR-0021 10절).
-- 열 이름과 형은 같다. H2는 JSON 연산자(->>)가 없어서 점수 두 열은 비어 있다(엔진은 이 두 열을 규칙에 쓰지 않는다).
create view trading_opinion_v as
select m.id as message_id, m.symbol, m.market, m.model_id, m.prompt_version,
       m.label as action, m.probability, m.threshold, m.withheld, m.late,
       m.created_at as decided_at, m.trigger_cluster_id
from agent_message m
where m.agent = 'TRADE_OPINION';

create view trading_mood_v as
select m.id as message_id, m.market, m.session_date, m.prompt_version, m.rule_version,
       m.label as state, m.probability, m.late, m.created_at as decided_at,
       cast(null as numeric(24, 12)) as numeric_score,
       cast(null as numeric(24, 12)) as combined_score
from agent_message m
where m.agent = 'MARKET_MOOD';
