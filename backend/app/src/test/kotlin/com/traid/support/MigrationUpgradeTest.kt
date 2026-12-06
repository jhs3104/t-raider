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

    @Test
    fun paperStateStoredBeforeV44BecomesTheRulesBookAndEachBookKeysItsOwnRows() {
        EmbeddedPostgres.builder().start().use { own ->
            fun flywayOn(target: String?) =
                Flyway
                    .configure()
                    .dataSource(own.getPostgresDatabase())
                    .locations("classpath:db/migration", "classpath:db/vendor/postgresql")
                    .apply { if (target != null) target(target) }
                    .load()
            flywayOn("42").migrate()
            val jdbc = JdbcTemplate(DriverManagerDataSource(own.getJdbcUrl("postgres", "postgres"), "postgres", "postgres"))
            val t = Timestamp.from(Instant.parse("2026-12-01T01:00:00Z"))
            jdbc.update(
                """insert into trading_order (id, mode, kind, rule_id, symbol, market, side, quantity, limit_price, last_price_at_decision,
                   input_snapshot, limits_state, status, created_at, updated_at, rules_version, rules_hash)
                   values ('o-1', 'PAPER', 'ENTRY', 'entry.breakout', '005930', 'KR', 'BUY', 3, 100, 100, '{}', '{}', 'FILLED', ?, ?, 'v1', 'h')""",
                t,
                t,
            )
            jdbc.update(
                """insert into trading_position (symbol, market, quantity, avg_cost, entry_fee, opened_at, entry_rule_id, entry_order_id,
                   initial_quantity, realized_native) values ('005930', 'KR', 3, 100, 0, ?, 'entry.breakout', 'o-1', 3, 0)""",
                t,
            )
            jdbc.update(
                "insert into trading_daily_ledger (ledger_date, realized_pnl_krw, orders_submitted, fees_krw) values ('2026-12-01', -500, 4, 10)",
            )
            jdbc.update(
                """insert into trading_closed_trade (id, symbol, market, quantity, entry_price, exit_price, entry_at, exit_at, entry_rule_id,
                   exit_rule_id, net_pnl_krw) values ('t-1', '000660', 'KR', 1, 100, 90, ?, ?, 'entry.breakout', 'exit.stop_loss', -10)""",
                t,
                t,
            )
            jdbc.update(
                """insert into trading_fx_pending (order_id, symbol, market, filled_at, realized_native, fee_native)
                   values ('o-us', 'AAPL', 'US', ?, -1, 0.1)""",
                t,
            )
            jdbc.update(
                "insert into trading_fx_settled (order_id, rate, rate_at, settled_at, realized_krw, fee_krw) values ('o-us0', 1400, ?, ?, 1, 1)",
                t,
                t,
            )
            jdbc.update(
                "insert into trading_paper_order (order_id, symbol, market, side, kind, quantity, limit_price, status) values ('o-1', '005930', 'KR', 'BUY', 'ENTRY', 3, 100, 'FILLED')",
            )
            jdbc.update("insert into trading_paper_position (symbol, market, quantity, avg_price) values ('005930', 'KR', 3, 100)")
            jdbc.update("insert into trading_paper_meta (id, fill_seq) values (1, 7)")

            assertEquals(true, flywayOn(null).migrate().success)

            val tables =
                listOf(
                    "trading_order",
                    "trading_position",
                    "trading_daily_ledger",
                    "trading_closed_trade",
                    "trading_fx_pending",
                    "trading_fx_settled",
                    "trading_paper_order",
                    "trading_paper_position",
                )
            for (table in tables) {
                assertEquals(listOf("RULES"), jdbc.queryForList("select distinct book from $table", String::class.java), table)
            }
            assertEquals(7, jdbc.queryForObject("select fill_seq from trading_paper_meta where id = 1", Int::class.java))
            assertEquals(4, jdbc.queryForObject("select orders_submitted from trading_daily_ledger where book = 'RULES'", Int::class.java))

            jdbc.update(
                """insert into trading_position (book, symbol, market, quantity, avg_cost, entry_fee, opened_at, entry_rule_id, entry_order_id,
                   initial_quantity, realized_native) values ('TEAM', '005930', 'KR', 1, 100, 0, ?, 'team', 'o-2', 1, 0)""",
                t,
            )
            jdbc.update(
                "insert into trading_daily_ledger (book, ledger_date, realized_pnl_krw, orders_submitted, fees_krw) values ('TEAM', '2026-12-01', 0, 1, 0)",
            )
            jdbc.update(
                "insert into trading_paper_position (book, symbol, market, quantity, avg_price) values ('TEAM', '005930', 'KR', 1, 100)",
            )
            assertEquals(2, jdbc.queryForObject("select count(*) from trading_position where symbol = '005930'", Int::class.java))
            assertFailsWith<Exception> {
                jdbc.update(
                    "insert into trading_daily_ledger (book, ledger_date, realized_pnl_krw, orders_submitted, fees_krw) values ('TEAM', '2026-12-01', 0, 1, 0)",
                )
            }
            assertFailsWith<Exception> {
                jdbc.update(
                    "insert into trading_paper_position (book, symbol, market, quantity, avg_price) values ('OTHER', '000660', 'KR', 1, 100)",
                )
            }
        }
    }
}
