-- 지표 값의 시점 이력. 규칙과 백테스트가 "그 시각에 값이 얼마였나"를 묻는다.
-- observed_at은 출처가 말하는 값의 시각이다. 지표 하나에 분당 한 줄을 넘기지 않는다(앱이 거른다).
create table indicator_observation (
    indicator_id varchar(60) not null,
    observed_at timestamp with time zone not null,
    observed_value numeric(24, 8) not null,
    change_rate numeric(20, 8),
    source varchar(100) not null,
    primary key (indicator_id, observed_at)
);
