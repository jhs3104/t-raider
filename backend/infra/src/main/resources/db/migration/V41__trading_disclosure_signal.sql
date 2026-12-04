-- ADR-0034 1단계: DART 과거 공시 가운데 공시 종류(DisclosureSignalKind)로 나뉜 것만 남긴다. 2단계 채점이 다시 받지 않고 읽는다.
-- 접수 번호가 같으면 덮어쓴다. rcept_dt는 접수일이고 시각은 DART가 주지 않는다.
-- exchange는 KOSPI·KOSDAQ이고 그 밖(코넥스, 기타)은 비운다. 비상장 회사는 stock_code가 없다.
-- kind_rule_version은 나눌 때 쓴 이름 목록의 버전(DisclosureSignalKindService.RULE_VERSION)이다. 2단계는 지금 버전의 행만 읽는다.
create table trading_disclosure_signal (
    rcept_no varchar(20) primary key,
    stock_code varchar(12),
    exchange varchar(10),
    corp_name varchar(200) not null,
    report_nm varchar(300) not null,
    rcept_dt date not null,
    kind varchar(30) not null,
    kind_rule_version varchar(40) not null,
    fetched_at timestamp with time zone not null,
    constraint ck_trading_disclosure_signal_kind check (kind in ('SHAREHOLDER_RETURN', 'SUPPLY_CONTRACT', 'DILUTION')),
    constraint ck_trading_disclosure_signal_exchange check (exchange is null or exchange in ('KOSPI', 'KOSDAQ'))
);

create index ix_trading_disclosure_signal_version_kind_dt on trading_disclosure_signal (kind_rule_version, kind, rcept_dt);

-- 공시 종류별 건수 세기(DISCLOSURE_COUNT)도 측정 결과 표에 남긴다.
alter table trading_backtest_result drop constraint ck_trading_backtest_result_kind;
alter table trading_backtest_result add constraint ck_trading_backtest_result_kind
    check (kind in ('SINGLE', 'SIGNAL_SCORE', 'ROLLING', 'DISCLOSURE_COUNT'));
