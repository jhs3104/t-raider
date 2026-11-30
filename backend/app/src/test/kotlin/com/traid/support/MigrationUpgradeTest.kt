package com.traid.support

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * 운영 DB는 V27까지 적용되어 있다. 판정 행이 쌓인 V27 스키마를 최신으로 올려도 행이 그대로 남고 새 제약을 만족하는지 본다.
 * 별도의 임베디드 PostgreSQL을 쓰므로 다른 테스트의 DB와 겹치지 않는다.
 */
class MigrationUpgradeTest {
    private companion object {
        val pg: EmbeddedPostgres by lazy { EmbeddedPostgres.builder().start() }

        @JvmStatic
        @AfterAll
        fun stop() {
            pg.close()
        }
    }

    private fun flyway(target: String?) =
        Flyway
            .configure()
            .dataSource(pg.getPostgresDatabase())
            .locations("classpath:db/migration", "classpath:db/vendor/postgresql")
            .apply { if (target != null) target(target) }
            .load()

    @Test
    fun aPopulatedV27SchemaUpgradesToTheNewestAndKeepsEveryJudgment() {
        flyway("27").migrate()
        val jdbc = JdbcTemplate(DriverManagerDataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres"))
        val t = Timestamp.from(Instant.parse("2026-11-20T00:00:00Z"))
        val article = UUID.randomUUID()
        jdbc.update(
            """insert into article (id, source_type, external_key, kind, title, summary, url, published_at, collected_at, language, backfill, target_priority)
               values (?, 'TEST', ?, 'NEWS', 't', 's', 'http://x', ?, ?, 'ko', false, 'NORMAL')""",
            article,
            "k-$article",
            t,
            t,
        )
        val decided = UUID.randomUUID()
        val old = UUID.randomUUID()

        fun insert(
            id: UUID,
            symbol: String,
            threshold: String?,
            withheld: Boolean?,
        ) = jdbc.update(
            """insert into judgment (id, article_id, target_symbol, target_market, model_id, prompt_version, verdict, probability,
                   published_at, judged_at, late, backfill, threshold, withheld)
               values (?, ?, ?, 'KR', 'jev', 'p1', 'POSITIVE', 0.65, ?, ?, false, false, ?::numeric, ?)""",
            id,
            article,
            symbol,
            t,
            t,
            threshold,
            withheld,
        )
        insert(decided, "005930", "0.7", true)
        insert(old, "000660", null, null) // 이 필드가 생기기 전의 옛 행
        jdbc.update(
            """insert into outcome (judgment_id, model_id, market, probability, withheld, late, reference_day, reference_price, evaluated_at)
               values (?, 'jev', 'KR', 0.65, true, false, '2026-11-20', 100, ?)""",
            decided,
            t,
        )
        jdbc.update(
            """insert into chart_judgment (id, symbol, market, bar_interval, as_of_bar, model_id, prompt_version, direction, probability,
                   reasons, input_snapshot, judged_at)
               values (?, '005930', 'KR', '1d', '2026-11-19', 'ollama:x', 'chart-v1', 'UP', 0.7, '[]', '{}', ?)""",
            UUID.randomUUID(),
            t,
        )
        jdbc.update("insert into judgment_threshold (model_id, threshold, updated_at) values ('jev', 0.7, ?)", t)

        val result = flyway(null).migrate()
        assertEquals(true, result.success)

        // 행은 모두 남고 값도 그대로다.
        assertEquals(2, jdbc.queryForObject("select count(*) from judgment", Int::class.java))
        val row = jdbc.queryForMap("select threshold, withheld from judgment where id = ?", decided)
        assertEquals(0, java.math.BigDecimal("0.7").compareTo(row["threshold"] as java.math.BigDecimal))
        assertEquals(true, row["withheld"])
        val oldRow = jdbc.queryForMap("select threshold, withheld from judgment where id = ?", old)
        assertNull(oldRow["threshold"])
        assertNull(oldRow["withheld"])
        // 새 제약: 기준값과 판단 보류 여부는 함께 있거나 함께 없다.
        assertFailsWith<Exception> { insert(UUID.randomUUID(), "035720", "0.6", null) }
        assertFailsWith<Exception> { insert(UUID.randomUUID(), "035420", null, false) }
        // 차트 판정의 새 열은 옛 행에서 null이다.
        assertNull(jdbc.queryForMap("select threshold, withheld from chart_judgment").let { it["withheld"] })
        // 계약 뷰는 저장된 판단 보류와 기준값을 내고 쓰지 않는 outcome_withheld는 없다.
        val columns =
            jdbc.queryForList(
                "select column_name from information_schema.columns where table_name = 'trading_judgment_v'",
                String::class.java,
            )
        assertEquals(false, "outcome_withheld" in columns)
        assertEquals(true, "withheld" in columns && "threshold" in columns)
        assertEquals(2, jdbc.queryForObject("select count(*) from trading_judgment_v", Int::class.java))
    }

    /** 운영 DB는 V29까지 적용되어 있다. 구성 종목과 엔진 상태가 쌓인 V29를 올려도 그대로 남고 새 뷰와 열이 생긴다. */
    @Test
    fun aPopulatedV29SchemaUpgradesToTheIndexMemberViewAndKeepsTheEngineStatus() {
        // 이 클래스의 다른 시험이 같은 서버를 쓰므로 V29로 되돌릴 수 없다. 별도의 서버를 쓴다.
        EmbeddedPostgres.builder().start().use { own ->
            fun flywayOn(target: String?) =
                Flyway
                    .configure()
                    .dataSource(own.getPostgresDatabase())
                    .locations("classpath:db/migration", "classpath:db/vendor/postgresql")
                    .apply { if (target != null) target(target) }
                    .load()
            flywayOn("29").migrate()
            val jdbc = JdbcTemplate(DriverManagerDataSource(own.getJdbcUrl("postgres", "postgres"), "postgres", "postgres"))
            val t = Timestamp.from(Instant.parse("2026-11-20T00:00:00Z"))
            jdbc.update(
                "insert into index_constituent_set (index_id, source, as_of, refreshed_at) values ('SP500', 'SPY', '2026-11-19', ?)",
                t,
            )
            jdbc.update(
                "insert into index_constituent (index_id, symbol, name, sector, weight) values ('SP500', 'BRK.B', 'Berkshire', 'Financials', 1.6)",
            )
            jdbc.update(
                "insert into index_constituent (index_id, symbol, name, sector, weight) values ('KOSPI200', '005930', '삼성전자', 'IT', 20)",
            )
            jdbc.update("insert into trading_engine_status (id, mode, kill_level, last_cycle_summary) values (1, 'PAPER', 'NONE', 'old')")

            val result = flywayOn(null).migrate()
            assertEquals(true, result.success)
            assertEquals(
                true,
                jdbc.queryForObject("select max(version::int) >= 30 from flyway_schema_history where success", Boolean::class.java),
            )

            // 새 뷰: 묶음 줄이 있는 지수의 종목만, 시장은 지수에서 정한다. 묶음 줄이 없는 코스피200은 없는 것이다.
            val rows = jdbc.queryForList("select index_id, market, symbol, refreshed_at from trading_index_member_v")
            assertEquals(1, rows.size)
            assertEquals("SP500", rows[0]["index_id"])
            assertEquals("US", rows[0]["market"])
            assertEquals("BRK.B", rows[0]["symbol"])
            // V31: 비중 출처가 없는 지수(나스닥100)는 비중을 null로 둘 수 있다.
            jdbc.update(
                "insert into index_constituent (index_id, symbol, name, sector, weight) values ('NASDAQ100', 'AAPL', 'Apple', '-', null)",
            )
            // 엔진 상태 줄은 그대로이고 새 열은 비어 있다.
            val status = jdbc.queryForMap("select last_cycle_summary, selection_status from trading_engine_status where id = 1")
            assertEquals("old", status["last_cycle_summary"])
            assertNull(status["selection_status"])
        }
    }
}
