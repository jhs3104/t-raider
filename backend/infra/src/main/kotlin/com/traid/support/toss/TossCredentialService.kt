package com.traid.support.toss

import com.traid.support.config.TraidProperties
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.ApplicationRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.web.client.RestClient
import java.nio.file.Path
import java.time.Clock

/**
 * 새 키 한 쌍을 저장하기 전에 그 키로 토큰을 발급해 확인한다. 실패하면 아무것도 저장하지 않는다(예외에는 키도 토큰도 없다).
 * 성공하면 암호화해서 저장하고 발급한 토큰을 toss_token에 둔다. 키가 바뀌면 키 해시가 달라 토큰 행도 새로 생긴다.
 */
class TossCredentialService(
    private val credentials: TossCredentialProvider,
    http: RestClient,
    clock: Clock,
    private val tokens: TossTokenStore,
) {
    private val issuer = TossTokenIssuer(http, clock)

    /**
     * 새 키로 토큰을 발급하고 키를 저장하는 일을 그 키의 토큰 행 잠금 안에서 한다. 동시에 일어나는 401 재발급이
     * 죽은 토큰으로 덮어쓰지 못한다. 발급이 실패하면 아무것도 저장하지 않는다.
     */
    fun replace(
        clientId: String,
        clientSecret: String,
        replaceUnreadable: Boolean = false,
    ) {
        tokens.locked(TossClientKey.of(clientId)) {
            val token = issuer.issue(clientId, clientSecret)
            credentials.save(clientId, clientSecret, replaceUnreadable)
            token
        }
    }

    fun remove() = credentials.delete()
}

@Configuration
class TossCredentialConfig {
    /** DB에 줄이 있으면 DB 키, 없으면 환경변수. DataSource가 없으면 환경변수뿐이다. */
    @Bean
    fun tossCredentialCipher(props: TraidProperties) = TossCredentialCipher(Path.of(props.secrets.masterKeyFile))

    @Bean
    fun tossCredentialProvider(
        props: TraidProperties,
        jdbc: ObjectProvider<JdbcTemplate>,
        cipher: TossCredentialCipher,
        clock: Clock,
    ) = TossCredentialProvider(props.toss, jdbc.ifAvailable?.let { JdbcTossCredentialStore(it) }, cipher, clock)

    /** 기동 뒤(마이그레이션이 끝난 뒤) DB가 비어 있고 환경변수에 키가 있으면 한 번 가져온다. */
    @Bean
    fun tossCredentialImport(credentials: TossCredentialProvider) = ApplicationRunner { credentials.importFromEnvIfEmpty() }
}
