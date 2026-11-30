-- 토스 client_id와 client_secret을 암호화해서 둔다(AES-256-GCM, 값마다 무작위 nonce를 앞에 붙인 base64).
-- 마스터 키는 DB 밖의 파일에 있어 DB 덤프만으로는 비밀을 알 수 없다. 줄은 하나뿐이다.
create table toss_credential (
    singleton_key smallint primary key check (singleton_key = 1),
    client_id_enc text not null,
    client_secret_enc text not null,
    client_id_hint varchar(8) not null,
    updated_at timestamp with time zone not null
);
