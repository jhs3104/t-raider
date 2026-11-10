-- 상장 종목의 거래소(KOSPI, KOSDAQ, NASDAQ, NYSE, AMEX). 옛 행은 null이고 다음 갱신 때 채워진다.
alter table listed_stock add column exchange varchar(10);
