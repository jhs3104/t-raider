package com.traid.account.infra

import com.traid.news.command.application.CollectionTargetProvider
import com.traid.news.infra.adapter.AccountCollectionTargets
import com.traid.support.DbTest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.ApplicationContext
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CollectionTargetWiringTest : DbTest() {
    @Autowired lateinit var context: ApplicationContext

    @Autowired lateinit var watchlistRepo: com.traid.account.command.domain.repository.WatchlistRepository

    @Test
    fun exactlyOneCollectionTargetProvider() {
        val beans = context.getBeansOfType(CollectionTargetProvider::class.java)
        assertEquals(1, beans.size)
        assertTrue(beans.values.single() is AccountCollectionTargets)
    }

    @Test
    fun watchlistPersists() {
        val s = com.traid.common.Symbol("TSLA")
        watchlistRepo.delete(s)
        watchlistRepo.save(
            com.traid.account.command.domain.entity
                .WatchlistItem(s, com.traid.common.Market.US, "테슬라", java.time.Instant.parse("2026-11-07T00:00:00Z")),
        )
        assertTrue(watchlistRepo.exists(s))
        assertEquals("테슬라", watchlistRepo.findAll().single { it.symbol == s }.name)
        watchlistRepo.delete(s)
        assertEquals(false, watchlistRepo.exists(s))
    }
}
