-- 보유 종목마다 청산 정책을 저장한다 (ADR-0020). 이 변경 전에 연 종목은 모두 FIXED(고정 손절·익절)이고 다시 계획하지 않는다.
-- LEVEL 종목만 손절·목표 가격, 진입 때 ATR, 진입 이후 최고 종가, 추적 시작 여부를 갖는다.
-- max_holding_days가 null이면 규칙 파일의 exit.maxHoldingTradingDays를 쓴다(옛 종목).
alter table trading_position add column exit_policy varchar(10) not null default 'FIXED';
alter table trading_position add column stop_price numeric(24, 8);
alter table trading_position add column target_price numeric(24, 8);
alter table trading_position add column entry_atr numeric(24, 8);
alter table trading_position add column highest_close numeric(24, 8);
alter table trading_position add column trail_started boolean not null default false;
alter table trading_position add column max_holding_days integer;
