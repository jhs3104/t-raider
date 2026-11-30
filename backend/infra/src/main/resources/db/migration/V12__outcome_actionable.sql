-- 판정이 기준 가격 시각보다 먼저 끝났는가(매매 가능 판정). 옛 행은 null로 둔다.
alter table outcome add column actionable boolean;
