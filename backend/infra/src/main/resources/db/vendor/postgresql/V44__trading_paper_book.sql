-- ADR-0037 1단계: 모의 상태를 장부(RULES, TEAM)마다 나눈다. PostgreSQL 판이다. H2 판(db/vendor/h2/V44__trading_paper_book.sql)과는 기본 키를 지우는 문장과 CHECK의 식만 다르다.
-- 이 변경 전의 줄은 모두 RULES 장부다. 기본값 'RULES'는 배포 중에 아직 도는 옛 엔진이 book 없이 쓰는 줄을 RULES로 남기려고 둔다.
-- 새 코드는 book을 늘 적는다.
-- 장부로 나누지 않는 표: trading_paper_meta(fill_seq)는 모의 증권사 하나의 체결 번호라서 두 장부가 함께 쓴다(체결 ID가 겹치지 않게).
-- trading_news_gate_block은 RULES 장부의 뉴스 관문 기록이다(TEAM은 뉴스 관문을 따르지 않는다, ADR-0037 6절).
-- trading_kill_switch와 trading_engine_status는 두 장부에 같이 걸린다. 계약 뷰 trading_*_v는 장부와 상관없다.

alter table trading_order add column book varchar(10) not null default 'RULES';
alter table trading_order add constraint ck_trading_order_book check (book in ('RULES', 'TEAM'));

alter table trading_position add column book varchar(10) not null default 'RULES';
alter table trading_position add constraint ck_trading_position_book check (book in ('RULES', 'TEAM'));

alter table trading_daily_ledger add column book varchar(10) not null default 'RULES';
alter table trading_daily_ledger add constraint ck_trading_daily_ledger_book check (book in ('RULES', 'TEAM'));

alter table trading_closed_trade add column book varchar(10) not null default 'RULES';
alter table trading_closed_trade add constraint ck_trading_closed_trade_book check (book in ('RULES', 'TEAM'));

alter table trading_fx_pending add column book varchar(10) not null default 'RULES';
alter table trading_fx_pending add constraint ck_trading_fx_pending_book check (book in ('RULES', 'TEAM'));

alter table trading_fx_settled add column book varchar(10) not null default 'RULES';
alter table trading_fx_settled add constraint ck_trading_fx_settled_book check (book in ('RULES', 'TEAM'));

alter table trading_paper_order add column book varchar(10) not null default 'RULES';
alter table trading_paper_order add constraint ck_trading_paper_order_book check (book in ('RULES', 'TEAM'));

alter table trading_paper_position add column book varchar(10) not null default 'RULES';
alter table trading_paper_position add constraint ck_trading_paper_position_book check (book in ('RULES', 'TEAM'));

-- 같은 종목·같은 날을 두 장부가 따로 가지므로 키에 장부를 넣는다.
alter table trading_position drop constraint trading_position_pkey;
alter table trading_position add constraint pk_trading_position primary key (book, symbol);

alter table trading_daily_ledger drop constraint trading_daily_ledger_pkey;
alter table trading_daily_ledger add constraint pk_trading_daily_ledger primary key (book, ledger_date);

alter table trading_paper_position drop constraint trading_paper_position_pkey;
alter table trading_paper_position add constraint pk_trading_paper_position primary key (book, symbol);
