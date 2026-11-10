-- 차트 판정: 계산한 차트 선과 숫자를 모델이 해석한 결과. 추가만 하고 고치지 않는다. 다시 판정하면 새 행이다.
-- 같은 입력(종목, 기준 봉, 모델, 프롬프트 버전)은 한 번만 판정한다.
create table chart_judgment (
    id uuid primary key,
    symbol varchar(12) not null,
    market varchar(2) not null,
    exchange varchar(8),
    bar_interval varchar(2) not null,
    as_of_bar date not null,
    model_id varchar(80) not null,
    prompt_version varchar(40) not null,
    direction varchar(8) not null,
    probability numeric(5, 4) not null,
    reasons text not null,
    key_level double precision,
    input_snapshot text not null,
    judged_at timestamp with time zone not null,
    constraint chart_judgment_unique unique (symbol, as_of_bar, model_id, prompt_version)
);

create index chart_judgment_symbol_idx on chart_judgment (symbol, judged_at);

-- 차트 판정의 5거래일 결과. 판정마다 한 번만 채점해 저장한다.
create table chart_judgment_outcome (
    judgment_id uuid primary key,
    model_id varchar(80) not null,
    market varchar(2) not null,
    probability numeric(5, 4) not null,
    withheld boolean not null,
    as_of_bar date not null,
    end_bar date not null,
    return_5d numeric(19, 8) not null,
    benchmark_return_5d numeric(19, 8) not null,
    excess_5d numeric(19, 8) not null,
    hit boolean not null,
    evaluated_at timestamp with time zone not null
);
