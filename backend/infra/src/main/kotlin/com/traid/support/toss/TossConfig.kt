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
