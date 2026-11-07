-- 판정 하나의 결과. judgment_id로 한 행이고, 늦게 오는 5거래일 값은 같은 행을 갱신한다.
-- 집계가 판정 테이블을 다시 읽지 않도록 모델·시장·확률·보류·늦은 판정을 같이 둔다.
create table outcome (
    judgment_id uuid primary key,
    model_id varchar(100) not null,
    market varchar(10) not null,
    probability numeric(10, 8) not null,
    withheld boolean not null,
    late boolean not null,
    reference_day date not null,
    reference_price numeric(24, 6) not null,
    return_1d numeric(24, 12),
    return_5d numeric(24, 12),
    excess_1d numeric(24, 12),
    excess_5d numeric(24, 12),
    hit_1d boolean,
    hit_5d boolean,
    evaluated_at timestamp with time zone not null
);
