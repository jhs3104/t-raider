-- 사건 묶기 cluster-v2의 제목 임베딩 (ADR-0030 3·5절, news 컨텍스트 소유). 묶기의 재료이고 판정 기록이 아니다.
-- 표 모양은 Spring AI PgVectorStore(2.0.3)가 initializeSchema로 만드는 것과 같다. 앱은 initializeSchema를 끄고 이 표를 쓴다.
-- 문서 하나 = (기사, 대상). id는 (기사 ID, 대상, 모델)에서 정해지는 UUID다.
-- pgvector가 없는 DB(테스트용 embedded PostgreSQL, Windows 예비 기계)나, 확장·표·인덱스 가운데 하나라도 만들지 못하면
-- (권한 없음, 확장 라이브러리 로드 실패, hnsw 미지원 등) 아무것도 남기지 않고 넘어간다. 안쪽 블록의 예외 처리가 그 블록에서
-- 만든 것을 모두 되돌리므로 표만 있고 인덱스가 없는 반쪽 상태는 남지 않는다. 그때 cluster-v2는 꺼지고 앱은 그대로 뜬다.
-- 이 마이그레이션은 한 번만 돌므로, 나중에 pgvector를 넣으면 이 블록을 손으로 다시 돌린다.
do $$
begin
    if not exists (select 1 from pg_available_extensions where name = 'vector') then
        raise notice 'pgvector is not available: news_embedding is not created';
        return;
    end if;
    begin
        create extension if not exists vector;
        create table if not exists news_embedding (
            id uuid primary key,
            content text,
            metadata json,
            embedding vector(1024)
        );
        create index if not exists news_embedding_index on news_embedding using hnsw (embedding vector_cosine_ops);
    exception when others then
        raise notice 'news_embedding is not created (%: %)', sqlstate, sqlerrm;
    end;
end
$$;
