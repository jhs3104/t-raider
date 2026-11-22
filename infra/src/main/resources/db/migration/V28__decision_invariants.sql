-- 판정의 기준값과 판단 보류 여부는 함께 있거나 함께 없다(옛 행은 둘 다 null). 코드는 늘 둘을 함께 넣었으므로 기존 행은 모두 만족한다.
alter table judgment
    add constraint judgment_decision_both_or_neither check ((threshold is null) = (withheld is null));

-- 차트 판정도 판정할 때 적용한 기준값과 판단 보류 여부를 남긴다. 옛 행은 null이다.
alter table chart_judgment add column threshold numeric(10, 8);
alter table chart_judgment add column withheld boolean;
alter table chart_judgment
    add constraint chart_judgment_decision_both_or_neither check ((threshold is null) = (withheld is null));

-- 계약 뷰에서 쓰지 않는 outcome_withheld를 뺀다. 판단 보류는 판정 행에 저장한 withheld 하나만 말한다.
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
    o.actionable as outcome_actionable,
    j.withheld as withheld,
    j.threshold as threshold
from judgment j
join article a on a.id = j.article_id
left join outcome o on o.judgment_id = j.id;
