-- 계약 뷰에 판정 때 저장한 판단 보류 여부와 기준값을 더한다. judgment_withheld가 null이면 옛 행이라서 엔진은 매매에 쓰지 않는다.
drop view trading_judgment_v;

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
    o.actionable as outcome_actionable,
    j.withheld as withheld,
    j.threshold as threshold
from judgment j
join article a on a.id = j.article_id
left join outcome o on o.judgment_id = j.id;

-- 모델별 현재 기준값.
create view trading_judgment_threshold_v as
select model_id, threshold, updated_at
from judgment_threshold;
