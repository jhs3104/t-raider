-- ADR-0034 2단계: 공시 신호 채점(DISCLOSURE_SCORE)도 측정 결과 표에 남긴다. kind는 varchar(20)이라 이 이름(16자)이 들어간다.
alter table trading_backtest_result drop constraint ck_trading_backtest_result_kind;
alter table trading_backtest_result add constraint ck_trading_backtest_result_kind
    check (kind in ('SINGLE', 'SIGNAL_SCORE', 'ROLLING', 'DISCLOSURE_COUNT', 'DISCLOSURE_SCORE'));
