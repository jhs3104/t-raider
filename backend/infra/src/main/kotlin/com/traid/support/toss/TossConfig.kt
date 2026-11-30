package com.traid.support.toss

import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import org.springframework.beans.factory.ObjectProvider
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import java.time.Clock

@Configuration
@Profile("!fake")
class TossConfig {
    /** DataSource가 있으면 DB로 토큰을 다른 프로세스와 공유하고, 없으면 메모리에만 둔다. */
    @Bean
    fun tossTokenStore(
        jdbc: ObjectProvider<JdbcTemplate>,
        txManager: ObjectProvider<PlatformTransactionManager>,
        cipher: TossCredentialCipher,
    ): TossTokenStore {
        val j = jdbc.ifAvailable
        val t = txManager.ifAvailable
        return if (j != null && t != null) JdbcTossTokenStore(j, t, cipher) else InMemoryTossTokenStore()
    }

    @Bean
    fun tossClient(
        props: TraidProperties,
        clock: Clock,
        tokenStore: TossTokenStore,
        credentials: TossCredentialProvider,
    ) = TossClient(props.toss, HttpClients.restClient(props.toss.baseUrl), clock, tokenStore = tokenStore, credentials = credentials)

    @Bean
    fun tossCredentialService(
        props: TraidProperties,
        clock: Clock,
        tokenStore: TossTokenStore,
        credentials: TossCredentialProvider,
    ) = TossCredentialService(credentials, HttpClients.restClient(props.toss.baseUrl), clock, tokenStore)
}
