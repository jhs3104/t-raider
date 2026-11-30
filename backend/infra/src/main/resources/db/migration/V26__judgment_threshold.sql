-- 판정할 때 실제로 적용한 기준값과 판단 보류 여부를 판정 행에 남긴다. 옛 행은 null이다. 판정 행은 넣은 뒤 고치지 않는다.
alter table judgment add column threshold numeric(10, 8);
alter table judgment add column withheld boolean;

-- 모델별로 지금 적용하는 기준값. app이 시작할 때 갱신한다. 매매 엔진이 규칙 파일을 검사하는 데 쓴다.
create table judgment_threshold (
    model_id varchar(100) primary key,
    threshold numeric(10, 8) not null,
    updated_at timestamp with time zone not null
);
