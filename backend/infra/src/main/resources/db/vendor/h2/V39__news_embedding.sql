-- H2(fake 프로필) 판. 운영 판은 db/vendor/postgresql/V39__news_embedding.sql이다(ADR-0030).
-- H2에는 pgvector가 없어서 표를 만들지 않는다. fake 프로필에서 cluster-v2는 늘 꺼진다. 버전 번호를 맞추려고 둔다.
select 1;
