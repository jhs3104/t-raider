-- 토스는 클라이언트당 유효 토큰이 하나이고 재발급하면 이전 토큰이 바로 무효가 된다.
-- 앱과 매매 엔진이 같은 토큰을 쓰도록 DB에 둔다. client_key는 client_id의 SHA-256 앞 16자리(16진수)이고 id와 secret은 저장하지 않는다.
create table toss_token (
    client_key varchar(16) primary key,
    access_token text not null,
    expires_at timestamp with time zone not null,
    issued_at timestamp with time zone not null
);
