-- DB 계약 뷰 (ADR-0018 보강 5). 매매 엔진이 진입 후보를 고를 때 읽는 지수 구성 종목. 시장(market) 컨텍스트의
-- index_constituent(종목)와 index_constituent_set(출처, 기준일, 마지막으로 받은 시각)을 합친다. 엔진은 두 테이블을 직접 읽지 않는다.
-- 구성 목록 출처를 확인한 지수만 담는다: S&P500(미국), 나스닥100(미국, 한투 해외 지수 마스터), 코스피200(국내).
-- 한 시장에 지수가 둘이면(미국) 엔진은 합집합을 쓰고 최신성은 지수마다(refreshed_at) 따로 본다. 나스닥100은 비중이 없어 weight가 null이다.
-- 묶음 줄(index_constituent_set)이 없는 종목은 언제 받은 것인지 모르므로 제외한다(엔진은 "없음"으로 본다).
-- refreshed_at이 낡으면 엔진은 그 시장의 신규 진입을 하지 않는다(청산은 계속).
create view trading_index_member_v as
select
    c.index_id as index_id,
    case c.index_id when 'KOSPI200' then 'KR' when 'SP500' then 'US' when 'NASDAQ100' then 'US' end as market,
    c.symbol as symbol,
    c.name as name,
    c.weight as weight,
    s.source as source,
    s.as_of as as_of,
    s.refreshed_at as refreshed_at
from index_constituent c
join index_constituent_set s on s.index_id = c.index_id
where c.index_id in ('KOSPI200', 'SP500', 'NASDAQ100');

-- 엔진이 순환마다 남기는 후보 선정 결과(JSON): 범위, 시장별 구성 종목 상태, 후보 수, 진입·탈락 수와 사유별 건수.
alter table trading_engine_status add column selection_status text;
