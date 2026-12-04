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
        insert(old, "000660", null, null)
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

        assertEquals(2, jdbc.queryForObject("select count(*) from judgment", Int::class.java))
        val row = jdbc.queryForMap("select threshold, withheld from judgment where id = ?", decided)
        assertEquals(0, java.math.BigDecimal("0.7").compareTo(row["threshold"] as java.math.BigDecimal))
        assertEquals(true, row["withheld"])
        val oldRow = jdbc.queryForMap("select threshold, withheld from judgment where id = ?", old)
        assertNull(oldRow["threshold"])
        assertNull(oldRow["withheld"])
        assertFailsWith<Exception> { insert(UUID.randomUUID(), "035720", "0.6", null) }
        assertFailsWith<Exception> { insert(UUID.randomUUID(), "035420", null, false) }
        assertNull(jdbc.queryForMap("select threshold, withheld from chart_judgment").let { it["withheld"] })
        val columns =
            jdbc.queryForList(
                "select column_name from information_schema.columns where table_name = 'trading_judgment_v'",
                String::class.java,
            )
        assertEquals(false, "outcome_withheld" in columns)
        assertEquals(true, "withheld" in columns && "threshold" in columns)
        assertEquals(2, jdbc.queryForObject("select count(*) from trading_judgment_v", Int::class.java))
    }

    @Test
    fun aPopulatedV29SchemaUpgradesToTheIndexMemberViewAndKeepsTheEngineStatus() {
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

            val rows = jdbc.queryForList("select index_id, market, symbol, refreshed_at from trading_index_member_v")
            assertEquals(1, rows.size)
            assertEquals("SP500", rows[0]["index_id"])
            assertEquals("US", rows[0]["market"])
            assertEquals("BRK.B", rows[0]["symbol"])
            jdbc.update(
                "insert into index_constituent (index_id, symbol, name, sector, weight) values ('NASDAQ100', 'AAPL', 'Apple', '-', null)",
            )
            val status = jdbc.queryForMap("select last_cycle_summary, selection_status from trading_engine_status where id = 1")
            assertEquals("old", status["last_cycle_summary"])
            assertNull(status["selection_status"])
        }
    }

    @Test
    fun backtestRowsStoredBeforeTheKindColumnBecomeSingleBacktests() {
        EmbeddedPostgres.builder().start().use { own ->
            fun flywayOn(target: String?) =
                Flyway
                    .configure()
                    .dataSource(own.getPostgresDatabase())
                    .locations("classpath:db/migration", "classpath:db/vendor/postgresql")
                    .apply { if (target != null) target(target) }
                    .load()
            flywayOn("39").migrate()
            val jdbc = JdbcTemplate(DriverManagerDataSource(own.getJdbcUrl("postgres", "postgres"), "postgres", "postgres"))
            jdbc.update(
                """insert into trading_backtest_result (id, ran_at, rules_version, from_date, to_date, price_only, result_json)
                   values ('old', ?, 'v0', '2026-07-26', '2026-11-22', true, '{}')""",
                Timestamp.from(Instant.parse("2026-11-28T00:00:00Z")),
            )
            assertEquals(true, flywayOn(null).migrate().success)
            assertEquals("SINGLE", jdbc.queryForObject("select kind from trading_backtest_result where id = 'old'", String::class.java))
            assertFailsWith<Exception> {
                jdbc.update(
                    """insert into trading_backtest_result (id, ran_at, rules_version, price_only, result_json, kind)
                       values ('bad', now(), 'v0', true, '{}', 'OTHER')""",
                )
            }
        }
    }

    @Test
    fun backtestResultKindsStoredBeforeV41SurviveAndDisclosureCountsAreAccepted() {
        EmbeddedPostgres.builder().start().use { own ->
            fun flywayOn(target: String?) =
                Flyway
                    .configure()
                    .dataSource(own.getPostgresDatabase())
                    .locations("classpath:db/migration", "classpath:db/vendor/postgresql")
                    .apply { if (target != null) target(target) }
                    .load()
            flywayOn("40").migrate()
            val jdbc = JdbcTemplate(DriverManagerDataSource(own.getJdbcUrl("postgres", "postgres"), "postgres", "postgres"))
            for (kind in listOf("SINGLE", "SIGNAL_SCORE", "ROLLING")) {
                jdbc.update(
                    """insert into trading_backtest_result (id, ran_at, rules_version, from_date, to_date, price_only, result_json, kind)
                       values (?, now(), 'v0', '2026-07-26', '2026-11-22', true, '{}', ?)""",
                    kind.lowercase(),
                    kind,
                )
            }
            assertEquals(true, flywayOn(null).migrate().success)
            assertEquals(
                mapOf("single" to "SINGLE", "signal_score" to "SIGNAL_SCORE", "rolling" to "ROLLING"),
                jdbc.queryForList("select id, kind from trading_backtest_result").associate { it["id"] as String to it["kind"] as String },
            )
            jdbc.update(
                """insert into trading_backtest_result (id, ran_at, rules_version, price_only, result_json, kind)
                   values ('count', now(), 'v0', true, '{}', 'DISCLOSURE_COUNT')""",
            )
            assertFailsWith<Exception> {
                jdbc.update(
                    """insert into trading_backtest_result (id, ran_at, rules_version, price_only, result_json, kind)
                       values ('bad', now(), 'v0', true, '{}', 'OTHER')""",
                )
            }
        }
    }
}
