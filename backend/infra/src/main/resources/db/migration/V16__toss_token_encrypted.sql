-- access_token은 이제 마스터 키로 암호화한 값이다. 평문 토큰은 버린다(토큰은 다시 발급하면 된다).
delete from toss_token;
