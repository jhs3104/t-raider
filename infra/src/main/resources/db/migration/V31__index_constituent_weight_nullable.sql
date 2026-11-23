-- 나스닥100 구성 종목은 한투 해외 지수 마스터에서 오고 비중 열이 없다. 비중 출처가 없는 지수는 비중을 null로 둔다.
-- 히트맵은 비중이 있는 지수(S&P500, 코스피200)만 그린다.
alter table index_constituent alter column weight drop not null;
