package com.traid.trading.infra.persistence

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.application.BacktestRecord
import com.traid.trading.command.application.BacktestResult
import com.traid.trading.command.application.BacktestResultStore
import com.traid.trading.command.application.BrokerFill
import com.traid.trading.command.application.BrokerOrderRequest
import com.traid.trading.command.application.BrokerOrderStatus
import com.traid.trading.command.application.BrokerPosition
import com.traid.trading.command.application.EngineHeartbeatStore
import com.traid.trading.command.application.EngineRuntime
import com.traid.trading.command.application.EngineStatus
import com.traid.trading.command.application.EngineStatusStore
import com.traid.trading.command.application.EquityPoint
import com.traid.trading.command.application.KillSwitchStore
import com.traid.trading.command.application.MembershipStatus
import com.traid.trading.command.application.MoodStatus
import com.traid.trading.command.application.PaperBrokerSnapshot
import com.traid.trading.command.application.PaperBrokerStore
import com.traid.trading.command.application.PaperEntrySnapshot
import com.traid.trading.command.application.PathStatus
import com.traid.trading.command.application.RuleStat
import com.traid.trading.command.application.ScanStatus
import com.traid.trading.command.application.SelectionStatus
import com.traid.trading.command.application.TransactionRunner
import com.traid.trading.command.domain.entity.ClosedTrade
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.entity.Order
import com.traid.trading.command.domain.entity.PendingFxSettlement
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.repository.ClosedTradeRepository
import com.traid.trading.command.domain.repository.DailyLedgerRepository
import com.traid.trading.command.domain.repository.OrderRepository
import com.traid.trading.command.domain.repository.PendingFxRepository
import com.traid.trading.command.domain.repository.PositionRepository
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.Fill
import com.traid.trading.command.domain.vo.FxSettled
import com.traid.trading.command.domain.vo.InputSnapshot
import com.traid.trading.command.domain.vo.KillLevel
import com.traid.trading.command.domain.vo.LimitsState
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.Side
import com.traid.trading.command.domain.vo.TradingMode
import com.traid.trading.command.domain.vo.UnsettledTrade
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class RulesFingerprint(
    val version: String,
    val hash: String,
)

internal object TradingJson {
    val mapper: JsonMapper = JsonMapper.builder().build()

    fun write(value: Any?): String = mapper.writeValueAsString(value)

    fun read(text: String?): JsonNode = if (text.isNullOrBlank()) mapper.createObjectNode() else mapper.readTree(text)
}

private fun ts(at: Instant) = Timestamp.from(at)

private fun JsonNode.str(name: String): String? = path(name).takeIf { !it.isNull && !it.isMissingNode }?.asString()

private fun JsonNode.dec(name: String): BigDecimal = BigDecimal(str(name) ?: error("missing $name"))

/** ADR-0018: 여러 애그리거트를 함께 바꾸는 쓰기에만 쓴다. */
class SpringTransactionRunner(
    txManager: PlatformTransactionManager,
) : TransactionRunner {
    private val template = TransactionTemplate(txManager)

    override fun <T> inTransaction(block: () -> T): T = template.execute { block() } as T
}

class JdbcOrderRepository(
    private val jdbc: JdbcTemplate,
    private val fingerprint: () -> RulesFingerprint,
) : OrderRepository {
    override fun save(order: Order) {
        val f = order.fill
        val updated =
            jdbc.update(
                """update trading_order set status = ?, reason = ?, updated_at = ?, limits_state = ?,
                   fill_id = ?, fill_quantity = ?, fill_price = ?, fill_fee = ?, filled_at = ?, fill_optimistic = ? where id = ?""",
                order.status.name,
                order.reason,
                ts(order.updatedAt),
                limitsJson(order.limitsState),
                f?.fillId,
                f?.quantity,
                f?.price,
                f?.fee,
                f?.at?.let(::ts),
                f?.optimistic,
                order.id.value,
            )
        if (updated > 0) return
        val fp = fingerprint()
        jdbc.update(
            """insert into trading_order (id, book, mode, kind, rule_id, symbol, market, side, quantity, limit_price, last_price_at_decision,
               protects, input_snapshot, limits_state, status, reason, created_at, updated_at, rules_version, rules_hash,
               fill_id, fill_quantity, fill_price, fill_fee, filled_at, fill_optimistic)
               values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            order.id.value,
            order.book.name,
            order.mode.name,
            order.kind.name,
            order.ruleId,
            order.symbol.value,
            order.market.name,
            order.side.name,
            order.quantity,
            order.limitPrice,
            order.lastPriceAtDecision,
            order.protects?.value,
            snapshotJson(order.inputSnapshot),
            limitsJson(order.limitsState),
            order.status.name,
            order.reason,
            ts(order.createdAt),
            ts(order.updatedAt),
            fp.version,
            fp.hash,
            f?.fillId,
            f?.quantity,
            f?.price,
            f?.fee,
            f?.at?.let(::ts),
            f?.optimistic,
        )
    }

    override fun find(id: OrderId): Order? = jdbc.query("select * from trading_order where id = ?", ROW, id.value).firstOrNull()

    override fun findByStatus(statuses: Set<OrderStatus>): List<Order> {
        if (statuses.isEmpty()) return emptyList()
        val marks = statuses.joinToString(",") { "?" }
        return jdbc.query(
            "select * from trading_order where status in ($marks) order by created_at, id",
            ROW,
            *statuses.map { it.name }.toTypedArray(),
        )
    }

    override fun findByStatus(
        book: PaperBook,
        statuses: Set<OrderStatus>,
    ): List<Order> {
        if (statuses.isEmpty()) return emptyList()
        val marks = statuses.joinToString(",") { "?" }
        return jdbc.query(
            "select * from trading_order where book = ? and status in ($marks) order by created_at, id",
            ROW,
            book.name,
            *statuses.map { it.name }.toTypedArray(),
        )
    }

    override fun findCreatedSince(from: Instant): List<Order> =
        jdbc.query("select * from trading_order where created_at >= ? order by created_at, id", ROW, ts(from))

    override fun findCreatedSince(
        book: PaperBook,
        from: Instant,
    ): List<Order> =
        jdbc.query("select * from trading_order where book = ? and created_at >= ? order by created_at, id", ROW, book.name, ts(from))

    fun fingerprintOf(id: OrderId): RulesFingerprint? =
        jdbc
            .query(
                "select rules_version, rules_hash from trading_order where id = ?",
                { rs, _ -> RulesFingerprint(rs.getString(1), rs.getString(2)) },
                id.value,
            ).firstOrNull()

    private fun snapshotJson(s: InputSnapshot) =
        TradingJson.write(
            mapOf("at" to s.at.toString(), "values" to s.values, "judgmentIds" to s.judgmentIds, "agentMessageIds" to s.agentMessageIds),
        )

    private fun limitsJson(s: LimitsState) =
        TradingJson.write(
            mapOf(
                "date" to s.date.toString(),
                "ordersToday" to s.ordersToday,
                "maxOrdersPerDay" to s.maxOrdersPerDay,
                "realizedPnlKrw" to s.realizedPnlKrw.toPlainString(),
                "dailyLossKrw" to s.dailyLossKrw.toPlainString(),
                "holdings" to s.holdings,
                "maxHoldings" to s.maxHoldings,
                "symbolExposureKrw" to s.symbolExposureKrw?.toPlainString(),
                "perSymbolMaxKrw" to s.perSymbolMaxKrw.toPlainString(),
                "buysHalted" to s.buysHalted,
                "quoteStale" to s.quoteStale,
                "quoteAgeSeconds" to s.quoteAgeSeconds,
                "fxMissing" to s.fxMissing,
            ),
        )

    private companion object {
        val ROW =
            RowMapper<Order> { rs, _ ->
                val snap = TradingJson.read(rs.getString("input_snapshot"))
                val lim = TradingJson.read(rs.getString("limits_state"))
                val symbol = Symbol(rs.getString("symbol"))
                val market = Market.valueOf(rs.getString("market"))
                val side = Side.valueOf(rs.getString("side"))
                val id = OrderId(rs.getString("id"))
                val fillId = rs.getString("fill_id")
                val fill =
                    fillId?.let {
                        Fill(
                            it,
                            id,
                            symbol,
                            market,
                            side,
                            rs.getInt("fill_quantity"),
                            rs.getBigDecimal("fill_price"),
                            rs.getBigDecimal("fill_fee"),
                            rs.getTimestamp("filled_at").toInstant(),
                            rs.getBoolean("fill_optimistic"),
                        )
                    }
                Order(
                    id = id,
                    book = PaperBook.valueOf(rs.getString("book")),
                    mode = TradingMode.valueOf(rs.getString("mode")),
                    kind = OrderKind.valueOf(rs.getString("kind")),
                    ruleId = rs.getString("rule_id"),
                    symbol = symbol,
                    market = market,
                    side = side,
                    quantity = rs.getInt("quantity"),
                    limitPrice = rs.getBigDecimal("limit_price"),
                    lastPriceAtDecision = rs.getBigDecimal("last_price_at_decision"),
                    protects = rs.getString("protects")?.let(::OrderId),
                    inputSnapshot =
                        InputSnapshot(
                            Instant.parse(snap.str("at")),
                            snap.path("values").properties().associate { it.key to it.value.asString() },
                            snap.path("judgmentIds").values().map { it.asString() },
                            snap.path("agentMessageIds").values().map { it.asString() },
                        ),
                    limitsState =
                        LimitsState(
                            LocalDate.parse(lim.str("date")),
                            lim.path("ordersToday").asInt(),
                            lim.path("maxOrdersPerDay").asInt(),
                            lim.dec("realizedPnlKrw"),
                            lim.dec("dailyLossKrw"),
                            lim.path("holdings").asInt(),
                            lim.path("maxHoldings").asInt(),
                            lim.str("symbolExposureKrw")?.let(::BigDecimal),
                            lim.dec("perSymbolMaxKrw"),
                            lim.path("buysHalted").asBoolean(),
                            lim.path("quoteStale").asBoolean(false),
                            lim.path("quoteAgeSeconds").takeIf { !it.isNull && !it.isMissingNode }?.asLong(),
                            lim.path("fxMissing").asBoolean(false),
                        ),
                    status = OrderStatus.valueOf(rs.getString("status")),
                    createdAt = rs.getTimestamp("created_at").toInstant(),
                    updatedAt = rs.getTimestamp("updated_at").toInstant(),
                    reason = rs.getString("reason"),
                    fill = fill,
                )
            }
    }
}

class JdbcPositionRepository(
    private val jdbc: JdbcTemplate,
) : PositionRepository {
    override fun findAll(): List<Position> = jdbc.query("select * from trading_position order by book, symbol", ROW)

    override fun findAll(book: PaperBook): List<Position> =
        jdbc.query("select * from trading_position where book = ? order by symbol", ROW, book.name)

    override fun find(
        book: PaperBook,
        symbol: Symbol,
    ): Position? = jdbc.query("select * from trading_position where book = ? and symbol = ?", ROW, book.name, symbol.value).firstOrNull()

    override fun save(position: Position) {
        val updated =
            jdbc.update(
                """update trading_position set market = ?, quantity = ?, avg_cost = ?, entry_fee = ?, opened_at = ?, entry_rule_id = ?,
                   entry_order_id = ?, initial_quantity = ?, realized_native = ?, exit_policy = ?, stop_price = ?, target_price = ?,
                   entry_atr = ?, highest_close = ?, trail_started = ?, max_holding_days = ? where book = ? and symbol = ?""",
                position.market.name,
                position.quantity,
                position.avgCost,
                position.entryFee,
                ts(position.openedAt),
                position.entryRuleId,
                position.entryOrderId.value,
                position.initialQuantity,
                position.realizedNative,
                position.exitPolicy.name,
                position.stopPrice,
                position.targetPrice,
                position.entryAtr,
                position.highestClose,
                position.trailing,
                position.maxHoldingTradingDays,
                position.book.name,
                position.symbol.value,
            )
        if (updated > 0) return
        jdbc.update(
            """insert into trading_position (book, symbol, market, quantity, avg_cost, entry_fee, opened_at, entry_rule_id, entry_order_id,
               initial_quantity, realized_native, exit_policy, stop_price, target_price, entry_atr, highest_close, trail_started,
               max_holding_days) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            position.book.name,
            position.symbol.value,
            position.market.name,
            position.quantity,
            position.avgCost,
            position.entryFee,
            ts(position.openedAt),
            position.entryRuleId,
            position.entryOrderId.value,
            position.initialQuantity,
            position.realizedNative,
            position.exitPolicy.name,
            position.stopPrice,
            position.targetPrice,
            position.entryAtr,
            position.highestClose,
            position.trailing,
            position.maxHoldingTradingDays,
        )
    }

    override fun delete(
        book: PaperBook,
        symbol: Symbol,
    ) {
        jdbc.update("delete from trading_position where book = ? and symbol = ?", book.name, symbol.value)
    }

    private companion object {
        val ROW =
            RowMapper<Position> { rs, _ ->
                Position(
                    PaperBook.valueOf(rs.getString("book")),
                    Symbol(rs.getString("symbol")),
                    Market.valueOf(rs.getString("market")),
                    rs.getInt("quantity"),
                    rs.getBigDecimal("avg_cost"),
                    rs.getBigDecimal("entry_fee"),
                    rs.getTimestamp("opened_at").toInstant(),
                    rs.getString("entry_rule_id"),
                    OrderId(rs.getString("entry_order_id")),
                    rs.getInt("initial_quantity"),
                    rs.getBigDecimal("realized_native"),
                    // 이 변경 전의 줄은 열 기본값(FIXED)이라 옛 고정 규칙을 그대로 따른다.
                    ExitPolicy.valueOf(rs.getString("exit_policy")),
                    rs.getBigDecimal("stop_price"),
                    rs.getBigDecimal("target_price"),
                    rs.getBigDecimal("entry_atr"),
                    rs.getBigDecimal("highest_close"),
                    rs.getBoolean("trail_started"),
                    rs.getObject("max_holding_days") as Int?,
                )
            }
    }
}

class JdbcDailyLedgerRepository(
    private val jdbc: JdbcTemplate,
) : DailyLedgerRepository {
    override fun get(
        book: PaperBook,
        date: LocalDate,
    ): DailyLedger =
        jdbc
            .query(
                "select * from trading_daily_ledger where book = ? and ledger_date = ?",
                { rs, _ ->
                    DailyLedger(
                        book,
                        date,
                        rs.getBigDecimal("realized_pnl_krw"),
                        rs.getInt("orders_submitted"),
                        rs.getBigDecimal("fees_krw"),
                    )
                },
                book.name,
                java.sql.Date.valueOf(date),
            ).firstOrNull() ?: DailyLedger(book, date)

    override fun save(ledger: DailyLedger) {
        val updated =
            jdbc.update(
                "update trading_daily_ledger set realized_pnl_krw = ?, orders_submitted = ?, fees_krw = ? where book = ? and ledger_date = ?",
                ledger.realizedPnlKrw,
                ledger.ordersSubmitted,
                ledger.feesKrw,
                ledger.book.name,
                java.sql.Date.valueOf(ledger.date),
            )
        if (updated > 0) return
        jdbc.update(
            "insert into trading_daily_ledger (book, ledger_date, realized_pnl_krw, orders_submitted, fees_krw) values (?, ?, ?, ?, ?)",
            ledger.book.name,
            java.sql.Date.valueOf(ledger.date),
            ledger.realizedPnlKrw,
            ledger.ordersSubmitted,
            ledger.feesKrw,
        )
    }
}

class JdbcPendingFxRepository(
    private val jdbc: JdbcTemplate,
) : PendingFxRepository {
    override fun save(pending: PendingFxSettlement) {
        val t = pending.trade
        jdbc.update(
            """insert into trading_fx_pending (order_id, book, symbol, market, filled_at, realized_native, fee_native, t_quantity, t_entry_price,
               t_exit_price, t_entry_at, t_exit_at, t_entry_rule_id, t_exit_rule_id, t_net_native)
               values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            pending.orderId.value,
            pending.book.name,
            pending.symbol.value,
            pending.market.name,
            ts(pending.at),
            pending.realizedNative,
            pending.feeNative,
            t?.quantity,
            t?.entryPrice,
            t?.exitPrice,
            t?.entryAt?.let(::ts),
            t?.exitAt?.let(::ts),
            t?.entryRuleId,
            t?.exitRuleId,
            t?.netPnlNative,
        )
    }

    override fun findAll(): List<PendingFxSettlement> =
        jdbc.query("select * from trading_fx_pending order by filled_at, order_id") { rs, _ ->
            val book = PaperBook.valueOf(rs.getString("book"))
            val symbol = Symbol(rs.getString("symbol"))
            val market = Market.valueOf(rs.getString("market"))
            val trade =
                rs.getObject("t_quantity")?.let {
                    UnsettledTrade(
                        book,
                        symbol,
                        market,
                        rs.getInt("t_quantity"),
                        rs.getBigDecimal("t_entry_price"),
                        rs.getBigDecimal("t_exit_price"),
                        rs.getTimestamp("t_entry_at").toInstant(),
                        rs.getTimestamp("t_exit_at").toInstant(),
                        rs.getString("t_entry_rule_id"),
                        rs.getString("t_exit_rule_id"),
                        rs.getBigDecimal("t_net_native"),
                    )
                }
            PendingFxSettlement(
                book,
                OrderId(rs.getString("order_id")),
                symbol,
                market,
                rs.getTimestamp("filled_at").toInstant(),
                rs.getBigDecimal("realized_native"),
                rs.getBigDecimal("fee_native"),
                trade,
            )
        }

    /** 정확히 한 줄이 지워졌을 때만 true라서 동시에 확정하려는 둘 중 하나만 반영한다. */
    override fun take(orderId: OrderId): Boolean = jdbc.update("delete from trading_fx_pending where order_id = ?", orderId.value) == 1

    override fun recordSettled(settled: FxSettled) {
        jdbc.update(
            "insert into trading_fx_settled (order_id, book, rate, rate_at, settled_at, realized_krw, fee_krw) values (?, ?, ?, ?, ?, ?, ?)",
            settled.orderId.value,
            settled.book.name,
            settled.rate,
            ts(settled.rateAt),
            ts(settled.settledAt),
            settled.realizedKrw,
            settled.feeKrw,
        )
    }
}

class JdbcClosedTradeRepository(
    private val jdbc: JdbcTemplate,
) : ClosedTradeRepository {
    override fun save(trade: ClosedTrade) {
        jdbc.update(
            """insert into trading_closed_trade (id, book, symbol, market, quantity, entry_price, exit_price, entry_at, exit_at,
               entry_rule_id, exit_rule_id, net_pnl_krw) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            UUID.randomUUID().toString(),
            trade.book.name,
            trade.symbol.value,
            trade.market.name,
            trade.quantity,
            trade.entryPrice,
            trade.exitPrice,
            ts(trade.entryAt),
            ts(trade.exitAt),
            trade.entryRuleId,
            trade.exitRuleId,
            trade.netPnlKrw,
        )
    }

    override fun findAll(book: PaperBook): List<ClosedTrade> =
        jdbc.query(
            "select * from trading_closed_trade where book = ? order by exit_at, id",
            { rs, _ ->
                ClosedTrade(
                    PaperBook.valueOf(rs.getString("book")),
                    Symbol(rs.getString("symbol")),
                    Market.valueOf(rs.getString("market")),
                    rs.getInt("quantity"),
                    rs.getBigDecimal("entry_price"),
                    rs.getBigDecimal("exit_price"),
                    rs.getTimestamp("entry_at").toInstant(),
                    rs.getTimestamp("exit_at").toInstant(),
                    rs.getString("entry_rule_id"),
                    rs.getString("exit_rule_id"),
                    rs.getBigDecimal("net_pnl_krw"),
                )
            },
            book.name,
        )
}

class JdbcEngineStatusStore(
    private val jdbc: JdbcTemplate,
) : EngineStatusStore,
    EngineHeartbeatStore {
    override fun save(status: EngineStatus) {
        ensureRow(status.mode.name)
        jdbc.update(
            """update trading_engine_status set mode = ?, kill_level = ?, kill_source = ?, kill_reason = ?, last_cycle_at = ?,
               last_cycle_summary = ?, alerts = ?, selection_status = coalesce(?, selection_status) where id = 1""",
            status.mode.name,
            status.killSwitch.level.name,
            status.killSwitch.source?.take(KILL_SOURCE_MAX),
            status.killSwitch.reason?.take(REASON_MAX),
            status.lastCycleAt?.let(::ts),
            status.lastCycleSummary?.take(SUMMARY_MAX),
            TradingJson.write(status.alerts),
            status.selection?.let { TradingJson.write(selectionToJson(it)) },
        )
    }

    override fun heartbeat(
        mode: TradingMode,
        at: Instant,
        runtime: EngineRuntime,
    ) {
        ensureRow(mode.name)
        jdbc.update(
            """update trading_engine_status set heartbeat_at = ?, rules_version = ?, rules_hash = ?, toss_configured = ?,
               entries_disabled_reason = ?, stale_inputs = ? where id = 1""",
            ts(at),
            runtime.rulesVersion,
            runtime.rulesHash,
            runtime.tossConfigured,
            runtime.entriesDisabledReason?.take(REASON_MAX),
            TradingJson.write(runtime.staleInputs),
        )
    }

    override fun find(): EngineStatus? =
        jdbc
            .query(
                "select * from trading_engine_status where id = 1",
                { rs, _ ->
                    val stale = TradingJson.read(rs.getString("stale_inputs"))
                    val alerts = TradingJson.read(rs.getString("alerts"))
                    EngineStatus(
                        mode = TradingMode.valueOf(rs.getString("mode")),
                        killSwitch =
                            KillSwitchState(
                                KillLevel.valueOf(rs.getString("kill_level")),
                                rs.getString("kill_reason"),
                                null,
                                rs.getString("kill_source"),
                            ),
                        lastCycleAt = rs.getTimestamp("last_cycle_at")?.toInstant(),
                        lastCycleSummary = rs.getString("last_cycle_summary"),
                        heartbeatAt = rs.getTimestamp("heartbeat_at")?.toInstant(),
                        rulesVersion = rs.getString("rules_version"),
                        rulesHash = rs.getString("rules_hash"),
                        tossConfigured = rs.getObject("toss_configured")?.let { rs.getBoolean("toss_configured") },
                        entriesDisabledReason = rs.getString("entries_disabled_reason"),
                        staleInputs = stale.properties().associate { it.key to it.value.asBoolean() },
                        alerts = alerts.values().map { it.asString() },
                        selection = selectionFromJson(TradingJson.read(rs.getString("selection_status"))),
                    )
                },
            ).firstOrNull()

    private fun selectionToJson(s: SelectionStatus): Map<String, Any?> =
        linkedMapOf(
            "scope" to s.scope,
            "at" to s.at.toString(),
            "markets" to
                s.markets.map {
                    linkedMapOf(
                        "market" to it.market.name,
                        "usable" to it.usable,
                        "reason" to it.reason,
                        "refreshedAt" to it.refreshedAt?.toString(),
                        "memberCount" to it.memberCount,
                    )
                },
            "candidates" to s.candidates,
            "maxCandidates" to s.maxCandidates,
            "qualified" to s.qualified,
            "passedMembership" to s.passedMembership,
            "entered" to s.entered,
            "rejected" to s.rejected,
            "rejections" to s.rejections,
            "notEvaluated" to s.notEvaluated,
            "paths" to
                s.paths.map { p ->
                    linkedMapOf(
                        "id" to p.id,
                        "enabled" to p.enabled,
                        "candidates" to p.candidates,
                        "entered" to p.entered,
                        "rejected" to p.rejected,
                        "rejections" to p.rejections,
                        "scans" to
                            p.scans.map { c ->
                                linkedMapOf(
                                    "market" to c.market.name,
                                    "barDate" to c.barDate.toString(),
                                    "finished" to c.finished,
                                    "total" to c.total,
                                    "scanned" to c.scanned,
                                    "hits" to c.hits,
                                    "rejections" to c.rejections,
                                    "finishedAt" to c.finishedAt?.toString(),
                                )
                            },
                    )
                },
            "moods" to
                s.moods.map {
                    linkedMapOf(
                        "market" to it.market.name,
                        "state" to it.state,
                        "sessionDate" to it.sessionDate?.toString(),
                        "messageId" to it.messageId,
                        "factor" to it.factor.toPlainString(),
                        "blockedReason" to it.blockedReason,
                    )
                },
        )

    private fun selectionFromJson(node: JsonNode): SelectionStatus? =
        runCatching {
            if (!node.has("scope")) return null
            SelectionStatus(
                scope = node.path("scope").asString(),
                at = Instant.parse(node.path("at").asString()),
                markets =
                    node.path("markets").values().map {
                        MembershipStatus(
                            Market.valueOf(it.path("market").asString()),
                            it.path("usable").asBoolean(),
                            it.str("reason"),
                            it.str("refreshedAt")?.let(Instant::parse),
                            it.path("memberCount").asInt(),
                        )
                    },
                candidates = node.path("candidates").values().map { it.asString() },
                maxCandidates = node.path("maxCandidates").asInt(),
                qualified = node.path("qualified").asInt(),
                passedMembership = node.path("passedMembership").asInt(),
                entered = node.path("entered").asInt(),
                rejected = node.path("rejected").asInt(),
                rejections = node.path("rejections").properties().associate { it.key to it.value.asInt() },
                notEvaluated = node.str("notEvaluated"),
                paths =
                    node.path("paths").values().map { p ->
                        PathStatus(
                            p.path("id").asString(),
                            p.path("enabled").asBoolean(),
                            p.path("candidates").asInt(),
                            p.path("entered").asInt(),
                            p.path("rejected").asInt(),
                            p.path("rejections").properties().associate { it.key to it.value.asInt() },
                            p.path("scans").values().map { c ->
                                ScanStatus(
                                    Market.valueOf(c.path("market").asString()),
                                    LocalDate.parse(c.path("barDate").asString()),
                                    c.path("finished").asBoolean(),
                                    c.path("total").asInt(),
                                    c.path("scanned").asInt(),
                                    c.path("hits").asInt(),
                                    c.path("rejections").properties().associate { it.key to it.value.asInt() },
                                    c.str("finishedAt")?.let(Instant::parse),
                                )
                            },
                        )
                    },
                moods =
                    node.path("moods").values().map {
                        MoodStatus(
                            Market.valueOf(it.path("market").asString()),
                            it.path("state").asString(),
                            it.str("sessionDate")?.let(LocalDate::parse),
                            it.str("messageId"),
                            java.math.BigDecimal(it.path("factor").asString("0")),
                            it.str("blockedReason"),
                        )
                    },
            )
        }.getOrNull()

    /** 열 길이(V17)를 넘는 글자는 자른다. 길다고 쓰기가 실패하면 안 된다. */
    private companion object {
        const val REASON_MAX = 500
        const val KILL_SOURCE_MAX = 20
        const val SUMMARY_MAX = 2000
    }

    private fun ensureRow(mode: String) {
        val n = jdbc.queryForObject("select count(*) from trading_engine_status where id = 1", Int::class.java) ?: 0
        if (n == 0) {
            jdbc.update("insert into trading_engine_status (id, mode, kill_level) values (1, ?, 'NONE')", mode)
        }
    }
}

/** 읽지 못하면 예외가 나고, 읽는 쪽이 정지로 본다(fail closed). */
class JdbcKillSwitchStore(
    private val jdbc: JdbcTemplate,
) : KillSwitchStore {
    override fun read(): KillSwitchState? =
        jdbc
            .query(
                "select level, reason, changed_at from trading_kill_switch where id = 1",
                { rs, _ ->
                    KillSwitchState(
                        KillLevel.valueOf(rs.getString("level")),
                        rs.getString("reason"),
                        rs.getTimestamp("changed_at").toInstant(),
                        if (rs.getString("level") == KillLevel.NONE.name) null else "db",
                    )
                },
            ).firstOrNull()

    /** 읽은 뒤 바뀌었으면 0줄이라 false다. */
    override fun writeIfUnchanged(
        expected: KillSwitchState?,
        state: KillSwitchState,
        by: String,
        at: Instant,
    ): Boolean {
        if (expected == null) {
            return try {
                jdbc.update(
                    "insert into trading_kill_switch (id, level, reason, changed_at, changed_by) values (1, ?, ?, ?, ?)",
                    state.level.name,
                    state.reason?.take(500),
                    ts(at),
                    by,
                ) == 1
            } catch (e: org.springframework.dao.DuplicateKeyException) {
                false
            }
        }
        return jdbc.update(
            "update trading_kill_switch set level = ?, reason = ?, changed_at = ?, changed_by = ? where id = 1 and level = ? and changed_at = ?",
            state.level.name,
            state.reason?.take(500),
            ts(at),
            by,
            expected.level.name,
            ts(checkNotNull(expected.since) { "the row read from the store has a change time" }),
        ) == 1
    }

    override fun write(
        state: KillSwitchState,
        by: String,
        at: Instant,
    ) {
        val updated =
            jdbc.update(
                "update trading_kill_switch set level = ?, reason = ?, changed_at = ?, changed_by = ? where id = 1",
                state.level.name,
                state.reason?.take(500),
                ts(at),
                by,
            )
        if (updated == 0) {
            jdbc.update(
                "insert into trading_kill_switch (id, level, reason, changed_at, changed_by) values (1, ?, ?, ?, ?)",
                state.level.name,
                state.reason?.take(500),
                ts(at),
                by,
            )
        }
    }
}

class JdbcBacktestResultStore(
    private val jdbc: JdbcTemplate,
) : BacktestResultStore {
    override fun save(record: BacktestRecord) {
        jdbc.update(
            """insert into trading_backtest_result (id, ran_at, rules_version, from_date, to_date, price_only, result_json, kind)
               values (?, ?, ?, ?, ?, ?, ?, 'SINGLE')""",
            UUID.randomUUID().toString(),
            ts(record.ranAt),
            record.ruleSetVersion,
            record.from?.let { java.sql.Date.valueOf(it) },
            record.to?.let { java.sql.Date.valueOf(it) },
            record.priceOnly,
            resultJson(record),
        )
    }

    override fun latest(): BacktestRecord? =
        jdbc
            .query(
                "select * from trading_backtest_result where kind = 'SINGLE' order by ran_at desc, id desc limit 1",
                { rs, _ ->
                    BacktestRecord(
                        rs.getTimestamp("ran_at").toInstant(),
                        rs.getString("rules_version"),
                        rs.getDate("from_date")?.toLocalDate(),
                        rs.getDate("to_date")?.toLocalDate(),
                        readResult(rs.getString("result_json")),
                        rs.getBoolean("price_only"),
                        readVariantPaths(rs.getString("result_json")),
                        readVariantPolicy(rs.getString("result_json")),
                        readExitByPath(rs.getString("result_json")),
                        TradingJson.read(rs.getString("result_json")).path("chartFilter").asBoolean(false),
                    )
                },
            ).firstOrNull()

    private fun readVariantPaths(text: String): List<String> =
        TradingJson
            .read(text)
            .path("entryPaths")
            .values()
            .mapNotNull { it.asString() }

    private fun readExitByPath(text: String): Map<String, ExitPolicy> =
        TradingJson
            .read(text)
            .path("exitByPath")
            .properties()
            .mapNotNull { (id, node) ->
                ExitPolicy.entries.firstOrNull { it.name == node.asString() }?.let { id to it }
            }.toMap()

    private fun readVariantPolicy(text: String): ExitPolicy? =
        TradingJson.read(text).str("exitPolicy")?.let { name -> ExitPolicy.entries.firstOrNull { it.name == name } }

    private fun resultJson(record: BacktestRecord): String {
        val r = record.result
        return TradingJson.write(
            mapOf(
                "entryPaths" to record.entryPaths,
                "exitPolicy" to record.exitPolicy?.name,
                "exitByPath" to record.exitByPath.mapValues { it.value.name },
                "chartFilter" to record.chartFilter,
                "netPnlKrw" to r.netPnlKrw.toPlainString(),
                "maxDrawdownKrw" to r.maxDrawdownKrw.toPlainString(),
                "winRate" to r.winRate?.toPlainString(),
                "tradeCount" to r.tradeCount,
                "ordersSubmitted" to r.ordersSubmitted,
                "optimistic" to r.optimistic,
                "refusals" to r.refusals,
                "byEntryRule" to r.byEntryRule.map(::statMap),
                "byExitRule" to r.byExitRule.map(::statMap),
                "equityCurve" to r.equityCurve.map { mapOf("at" to it.at.toString(), "pnlKrw" to it.pnlKrw.toPlainString()) },
                "trades" to
                    r.trades.map {
                        mapOf(
                            "symbol" to it.symbol.value,
                            "market" to it.market.name,
                            "quantity" to it.quantity,
                            "entryPrice" to it.entryPrice.toPlainString(),
                            "exitPrice" to it.exitPrice.toPlainString(),
                            "entryAt" to it.entryAt.toString(),
                            "exitAt" to it.exitAt.toString(),
                            "entryRuleId" to it.entryRuleId,
                            "exitRuleId" to it.exitRuleId,
                            "netPnlKrw" to it.netPnlKrw.toPlainString(),
                        )
                    },
            ),
        )
    }

    private fun statMap(s: RuleStat) =
        mapOf(
            "ruleId" to s.ruleId,
            "trades" to s.trades,
            "wins" to s.wins,
            "netPnlKrw" to s.netPnlKrw.toPlainString(),
        )

    private fun readResult(text: String): BacktestResult {
        val n = TradingJson.read(text)

        fun stats(name: String) =
            n.path(name).values().map {
                RuleStat(it.str("ruleId")!!, it.path("trades").asInt(), it.path("wins").asInt(), it.dec("netPnlKrw"))
            }
        return BacktestResult(
            trades =
                n.path("trades").values().map {
                    ClosedTrade(
                        PaperBook.RULES,
                        Symbol(it.str("symbol")!!),
                        Market.valueOf(it.str("market")!!),
                        it.path("quantity").asInt(),
                        it.dec("entryPrice"),
                        it.dec("exitPrice"),
                        Instant.parse(it.str("entryAt")),
                        Instant.parse(it.str("exitAt")),
                        it.str("entryRuleId")!!,
                        it.str("exitRuleId")!!,
                        it.dec("netPnlKrw"),
                    )
                },
            netPnlKrw = n.dec("netPnlKrw"),
            maxDrawdownKrw = n.dec("maxDrawdownKrw"),
            winRate = n.str("winRate")?.let(::BigDecimal),
            tradeCount = n.path("tradeCount").asInt(),
            byEntryRule = stats("byEntryRule"),
            byExitRule = stats("byExitRule"),
            refusals = n.path("refusals").properties().associate { it.key to it.value.asInt() },
            ordersSubmitted = n.path("ordersSubmitted").asInt(),
            openPositions = emptyList(),
            equityCurve = n.path("equityCurve").values().map { EquityPoint(Instant.parse(it.str("at")), it.dec("pnlKrw")) },
            optimistic = n.path("optimistic").asBoolean(true),
        )
    }
}

class JdbcPaperBrokerStore(
    private val jdbc: JdbcTemplate,
) : PaperBrokerStore {
    override fun load(): PaperBrokerSnapshot? {
        val entries =
            jdbc.query(
                "select * from trading_paper_order order by order_id",
            ) { rs, _ ->
                val id = OrderId(rs.getString("order_id"))
                val symbol = Symbol(rs.getString("symbol"))
                val market = Market.valueOf(rs.getString("market"))
                val side = Side.valueOf(rs.getString("side"))
                val qty = rs.getInt("quantity")
                val fill =
                    rs.getString("fill_id")?.let {
                        BrokerFill(
                            it,
                            id,
                            symbol,
                            market,
                            side,
                            qty,
                            rs.getBigDecimal("fill_price"),
                            rs.getBigDecimal("fill_fee"),
                            rs.getTimestamp("fill_at").toInstant(),
                            rs.getBoolean("fill_optimistic"),
                        )
                    }
                PaperEntrySnapshot(
                    BrokerOrderRequest(
                        PaperBook.valueOf(rs.getString("book")),
                        id,
                        symbol,
                        market,
                        side,
                        qty,
                        rs.getBigDecimal("limit_price"),
                        OrderKind.valueOf(rs.getString("kind")),
                    ),
                    BrokerOrderStatus.valueOf(rs.getString("status")),
                    fill,
                    rs.getString("reason"),
                )
            }
        val positions =
            jdbc.query("select * from trading_paper_position order by book, symbol") { rs, _ ->
                BrokerPosition(
                    PaperBook.valueOf(rs.getString("book")),
                    Symbol(rs.getString("symbol")),
                    Market.valueOf(rs.getString("market")),
                    rs.getInt("quantity"),
                    rs.getBigDecimal("avg_price"),
                )
            }
        val seq = jdbc.query("select fill_seq from trading_paper_meta where id = 1", { rs, _ -> rs.getInt(1) }).firstOrNull() ?: 0
        if (entries.isEmpty() && positions.isEmpty() && seq == 0) return null
        return PaperBrokerSnapshot(entries, positions, seq)
    }

    override fun saveEntry(entry: PaperEntrySnapshot) {
        val r = entry.request
        val f = entry.fill
        val updated =
            jdbc.update(
                """update trading_paper_order set status = ?, reason = ?, fill_id = ?, fill_price = ?, fill_fee = ?, fill_at = ?,
                   fill_optimistic = ? where order_id = ?""",
                entry.status.name,
                entry.reason,
                f?.fillId,
                f?.price,
                f?.fee,
                f?.at?.let(::ts),
                f?.optimistic,
                r.orderId.value,
            )
        if (updated > 0) return
        jdbc.update(
            """insert into trading_paper_order (order_id, book, symbol, market, side, kind, quantity, limit_price, status, reason,
               fill_id, fill_price, fill_fee, fill_at, fill_optimistic) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            r.orderId.value,
            r.book.name,
            r.symbol.value,
            r.market.name,
            r.side.name,
            r.kind.name,
            r.quantity,
            r.limitPrice,
            entry.status.name,
            entry.reason,
            f?.fillId,
            f?.price,
            f?.fee,
            f?.at?.let(::ts),
            f?.optimistic,
        )
    }

    override fun savePositions(
        positions: List<BrokerPosition>,
        fillSeq: Int,
    ) {
        jdbc.update("delete from trading_paper_position")
        for (p in positions.filter { it.quantity > 0 }) {
            jdbc.update(
                "insert into trading_paper_position (book, symbol, market, quantity, avg_price) values (?, ?, ?, ?, ?)",
                p.book.name,
                p.symbol.value,
                p.market.name,
                p.quantity,
                p.avgPrice,
            )
        }
        val updated = jdbc.update("update trading_paper_meta set fill_seq = ? where id = 1", fillSeq)
        if (updated == 0) jdbc.update("insert into trading_paper_meta (id, fill_seq) values (1, ?)", fillSeq)
    }
}
