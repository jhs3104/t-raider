package com.traid.news.infra.client

import com.traid.support.cache.TimedValue
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import java.time.Clock
import java.time.Duration

/** SEC에 보내는 요청 공통: User-Agent 헤더와 초당 10회 이하 제한(간단한 sleep 기반). */
@Component
@Profile("!fake")
class EdgarHttp(
    private val userAgent: String,
    private val minInterval: Duration,
    private val client: RestClient,
) {
    @Autowired
    constructor(props: TraidProperties) : this(props.sec.userAgent, Duration.ofMillis(110), HttpClients.restClient())

    constructor(userAgent: String) : this(userAgent, Duration.ofMillis(110), HttpClients.restClient())

    private var lastRequestNanos = 0L

    @Synchronized
    private fun throttle() {
        val wait = lastRequestNanos + minInterval.toNanos() - System.nanoTime()
        if (lastRequestNanos != 0L && wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
        lastRequestNanos = System.nanoTime()
    }

    fun get(url: String): String {
        throttle()
        return client
            .get()
            .uri(url)
            .header("User-Agent", userAgent)
            .retrieve()
            .body(String::class.java) ?: ""
    }
}

/** company_tickers.json의 티커→CIK 표. 24시간 메모리 캐시. */
@Component
@Profile("!fake")
class EdgarCikDirectory(
    private val http: EdgarHttp,
    private val config: TraidProperties.Sec,
    private val clock: Clock,
) {
    @Autowired
    constructor(http: EdgarHttp, props: TraidProperties, clock: Clock) : this(http, props.sec, clock)

    private val ciks = TimedValue<Map<String, Long>>(clock, TTL)

    fun cikFor(ticker: String): Long? = ciks.get { load() }[ticker.uppercase()]

    private fun load(): Map<String, Long> {
        val root = HttpClients.json.readTree(http.get(config.wwwBaseUrl.trimEnd('/') + "/files/company_tickers.json"))
        return root.associate { it.path("ticker").asString("").uppercase() to it.path("cik_str").asLong() }
    }

    private companion object {
        val TTL: Duration = Duration.ofHours(24)
    }
}
