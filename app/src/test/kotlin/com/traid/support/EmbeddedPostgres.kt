package com.traid.support

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.TestPropertySource

/** 테스트용 PostgreSQL. 프로세스당 한 번만 띄운다. Docker가 필요 없다. */
object EmbeddedPostgresHolder {
    val instance: EmbeddedPostgres by lazy { EmbeddedPostgres.builder().start() }
}

/**
 * embedded PostgreSQL + Flyway를 쓰는 테스트의 기반 클래스.
 * traid.* 키(모델별 URL·키 포함)는 환경변수가 설정돼 있어도 비운다 (실제 외부 서비스를 부르지 않는다).
 * 주 판정 모델도 셸의 PRIMARY_MODEL과 상관없이 jev로 고정한다.
 */
@TestPropertySource(
    properties = [
        "traid.scheduling.enabled=false",
        "traid.toss.client-id=",
        "traid.toss.client-secret=",
        "traid.naver.client-id=",
        "traid.naver.client-secret=",
        "traid.dart.api-key=",
        "traid.sec.user-agent=",
        "traid.fred.api-key=",
        "traid.kis.app-key=",
        "traid.kis.app-secret=",
        "traid.kis.night-futures-code=",
        "traid.upbit.enabled=false",
        "traid.ollama.base-url=",
        "traid.ollama.model=",
        "traid.judgment.models.jev.base-url=",
        "traid.judgment.models.jev.api-key=",
        "traid.judgment.models.kev.base-url=",
        "traid.judgment.models.kev.api-key=",
        "traid.judgment.models.laya.base-url=",
        "traid.judgment.models.laya.api-key=",
        "traid.judgment.models.ollama.base-url=",
        "traid.judgment.models.ollama.api-key=",
        "traid.judgment.primary-model=jev",
    ],
)
annotation class BlankExternalKeys

@SpringBootTest
@BlankExternalKeys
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
