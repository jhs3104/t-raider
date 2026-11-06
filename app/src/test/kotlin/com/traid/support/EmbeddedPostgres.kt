package com.traid.support

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

/** 테스트용 PostgreSQL. 프로세스당 한 번만 띄운다. Docker가 필요 없다. */
object EmbeddedPostgresHolder {
    val instance: EmbeddedPostgres by lazy { EmbeddedPostgres.builder().start() }
}

/**
 * embedded PostgreSQL + Flyway를 쓰는 테스트의 기반 클래스.
 * traid.* 키는 환경변수가 설정돼 있어도 비운다 (실제 외부 서비스를 부르지 않는다).
 */
@SpringBootTest(
    properties = [
        "traid.toss.client-id=",
        "traid.toss.client-secret=",
        "traid.naver.client-id=",
        "traid.naver.client-secret=",
        "traid.dart.api-key=",
        "traid.sec.user-agent=",
        "traid.fred.api-key=",
        "traid.ollama.base-url=",
        "traid.ollama.model=",
    ],
)
abstract class DbTest {
    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            val pg = EmbeddedPostgresHolder.instance
            registry.add("spring.datasource.url") { pg.getJdbcUrl("postgres", "postgres") }
            registry.add("spring.datasource.username") { "postgres" }
            registry.add("spring.datasource.password") { "postgres" }
        }
    }
}
