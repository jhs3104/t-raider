-- DB 계약 뷰 (ADR-0018). 매매 엔진은 다른 컨텍스트의 테이블을 직접 읽지 않고 이 뷰만 읽는다. 뷰를 바꾸면 양쪽이 같이 영향받는다.

-- 판정 + 결과(매매 가능 여부, 판단 보류) + 기사. outcome_*은 기준일 일봉이 확정되기 전에는 null이다.
-- 종목이 없는 시장 전체 판정은 symbol이 빈 문자열이다.
create view trading_judgment_v as
select
    j.id as judgment_id,
    j.article_id as article_id,
    j.target_symbol as symbol,
    j.target_market as market,
    j.model_id as model_id,
    j.verdict as verdict,
    j.probability as probability,
    j.judged_at as judged_at,
    j.published_at as published_at,
    j.late as late,
    j.backfill as backfill,
    a.backfill as article_backfill,
    o.withheld as outcome_withheld,
    o.actionable as outcome_actionable
from judgment j
join article a on a.id = j.article_id
left join outcome o on o.judgment_id = j.id;

-- 지표 이력. 나스닥 등락은 indicator_id가 'global:NASDAQ100'인 줄의 change_rate(소수 비율)다.
create view trading_indicator_v as
select indicator_id, observed_at, observed_value, change_rate, source
from indicator_observation;

create view trading_watchlist_v as
select symbol, market, name, added_at
from watchlist_item;
