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

/** 저장하기 전에 새 키로 토큰을 발급해 확인한다. 실패하면 아무것도 저장하지 않고, 예외에는 키도 토큰도 없다. */
class TossCredentialService(
    private val credentials: TossCredentialProvider,
    http: RestClient,
    clock: Clock,
    private val tokens: TossTokenStore,
) {
    private val issuer = TossTokenIssuer(http, clock)

    /** 토큰 행 잠금 안에서 한다. 동시에 일어나는 401 재발급이 죽은 토큰으로 덮어쓰지 못하게 한다. */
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
    @Bean
    fun tossCredentialCipher(props: TraidProperties) = TossCredentialCipher(Path.of(props.secrets.masterKeyFile))

    @Bean
    fun tossCredentialProvider(
        props: TraidProperties,
        jdbc: ObjectProvider<JdbcTemplate>,
        cipher: TossCredentialCipher,
        clock: Clock,
    ) = TossCredentialProvider(props.toss, jdbc.ifAvailable?.let { JdbcTossCredentialStore(it) }, cipher, clock)

    @Bean
    fun tossCredentialImport(credentials: TossCredentialProvider) = ApplicationRunner { credentials.importFromEnvIfEmpty() }
}
