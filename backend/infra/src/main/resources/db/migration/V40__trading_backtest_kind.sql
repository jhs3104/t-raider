-- ADR-0033: 신호 채점(SIGNAL_SCORE)과 시작일을 옮기는 백테스트(ROLLING)도 이 표에 남긴다. 이 변경 전의 행은 모두 일반 백테스트(SINGLE)다.
-- 일반 백테스트의 "마지막 결과"는 SINGLE만 본다. engine과 app이 같은 마이그레이션 목록을 쓴다.
alter table trading_backtest_result add column kind varchar(20) not null default 'SINGLE';
alter table trading_backtest_result add constraint ck_trading_backtest_result_kind check (kind in ('SINGLE', 'SIGNAL_SCORE', 'ROLLING'));

create index ix_trading_backtest_kind_ran_at on trading_backtest_result (kind, ran_at);
