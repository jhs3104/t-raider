package com.traid.trading.infra.persistence

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.application.RollingBacktestRecord
import com.traid.trading.command.application.RollingBacktestStore
import com.traid.trading.command.application.SignalKindScore
import com.traid.trading.command.application.SignalScoreRecord
import com.traid.trading.command.application.SignalScoreStore
import com.traid.trading.command.domain.vo.ChartSignalKind
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.LevelPlan
import com.traid.trading.command.domain.vo.PricePoint
import com.traid.trading.command.domain.vo.RollingBacktestSummary
import com.traid.trading.command.domain.vo.RollingWindow
import com.traid.trading.command.domain.vo.ScoredSignal
import com.traid.trading.command.domain.vo.SignalOutcome
import com.traid.trading.command.domain.vo.SignalScoreSummary
import org.springframework.jdbc.core.JdbcTemplate
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** 두 측정(ADR-0033)은 일반 백테스트와 같은 표에 종류(kind)로 갈라 남긴다. 저장한 결과는 고치지 않는다. */
private class MeasurementRows(
    private val jdbc: JdbcTemplate,
    private val kind: String,
) {
    fun insert(
        ranAt: Instant,
        version: String,
        from: LocalDate,
        to: LocalDate,
        json: String,
    ) {
        jdbc.update(
            """insert into trading_backtest_result (id, ran_at, rules_version, from_date, to_date, price_only, result_json, kind)
               values (?, ?, ?, ?, ?, true, ?, ?)""",
            UUID.randomUUID().toString(),
            Timestamp.from(ranAt),
            version,
            java.sql.Date.valueOf(from),
            java.sql.Date.valueOf(to),
            json,
            kind,
        )
    }

    fun <T> latest(read: (Instant, String, LocalDate, LocalDate, JsonNode) -> T): T? =
        jdbc
            .query(
                "select * from trading_backtest_result where kind = ? order by ran_at desc, id desc limit 1",
                { rs, _ ->
                    read(
                        rs.getTimestamp("ran_at").toInstant(),
                        rs.getString("rules_version"),
                        rs.getDate("from_date").toLocalDate(),
                        rs.getDate("to_date").toLocalDate(),
                        TradingJson.read(rs.getString("result_json")),
                    )
                },
                kind,
            ).firstOrNull()
}

private fun JsonNode.text(name: String): String? = path(name).takeIf { !it.isNull && !it.isMissingNode }?.asString()

private fun JsonNode.decimal(name: String): BigDecimal? = text(name)?.let(::BigDecimal)

private fun JsonNode.date(name: String): LocalDate = LocalDate.parse(text(name)!!)

private fun JsonNode.counts(name: String): Map<String, Int> = path(name).properties().associate { it.key to it.value.asInt() }

class JdbcSignalScoreStore(
    jdbc: JdbcTemplate,
) : SignalScoreStore {
    private val rows = MeasurementRows(jdbc, "SIGNAL_SCORE")

    override fun save(record: SignalScoreRecord) =
        rows.insert(
            record.ranAt,
            record.ruleSetVersion,
            record.from,
            record.to,
            TradingJson.write(mapOf("targets" to record.targets, "kinds" to record.kinds.map(::kindMap))),
        )

    override fun latest(): SignalScoreRecord? =
        rows.latest { ranAt, version, from, to, n ->
            SignalScoreRecord(ranAt, version, from, to, n.path("targets").asInt(), n.path("kinds").values().map(::readKind))
        }

    private fun kindMap(k: SignalKindScore) =
        mapOf(
            "kind" to k.kind.name,
            "ruleId" to k.ruleId,
            "summary" to
                with(k.summary) {
                    mapOf(
                        "signals" to signals,
                        "days" to days,
                        "meanExcessOverMembersPct" to meanExcessOverMembersPct?.toPlainString(),
                        "ci95LowerPct" to ci95LowerPct?.toPlainString(),
                        "ci95UpperPct" to ci95UpperPct?.toPlainString(),
                        "firstHalfMeanPct" to firstHalfMeanPct?.toPlainString(),
                        "secondHalfMeanPct" to secondHalfMeanPct?.toPlainString(),
                    )
                },
            "detected" to k.detected,
            "overlapping" to k.overlapping,
            "notEntered" to k.notEntered,
            "unfinished" to k.unfinished,
            "unscored" to k.unscored,
            "scored" to k.scored,
            "exitRules" to k.exitRules,
            "signals" to k.signals.map(::signalMap),
            "signalsTruncated" to k.signalsTruncated,
        )

    private fun signalMap(s: ScoredSignal): Map<String, Any?> {
        val o = s.outcome
        return mapOf(
            "kind" to s.kind.name,
            "hitId" to s.hitId,
            "symbol" to s.symbol.value,
            "market" to s.market.name,
            "barDate" to s.barDate.toString(),
            "entryDate" to o.entryDate.toString(),
            "entryPrice" to o.entryPrice.toPlainString(),
            "plan" to
                mapOf(
                    "entry" to o.plan.entry.toPlainString(),
                    "stop" to o.plan.stop.toPlainString(),
                    "target" to o.plan.target.toPlainString(),
                    "supportUsed" to o.plan.supportUsed?.toPlainString(),
                    "resistanceUsed" to o.plan.resistanceUsed?.toPlainString(),
                    "rewardRisk" to o.plan.rewardRisk?.toPlainString(),
                ),
            "exitDate" to o.exitDate.toString(),
            "exitPoint" to o.exitPoint.name,
            "exitPrice" to o.exitPrice.toPlainString(),
            "exitRuleId" to o.exitRuleId,
            "heldTradingDays" to o.heldTradingDays,
            "grossReturnPct" to o.grossReturnPct.toPlainString(),
            "netReturnPct" to o.netReturnPct.toPlainString(),
            "membersReturnPct" to s.membersReturnPct.toPlainString(),
        )
    }

    private fun readKind(n: JsonNode): SignalKindScore {
        val s = n.path("summary")
        return SignalKindScore(
            kind = ChartSignalKind.valueOf(n.text("kind")!!),
            ruleId = n.text("ruleId")!!,
            summary =
                SignalScoreSummary(
                    s.path("signals").asInt(),
                    s.path("days").asInt(),
                    s.decimal("meanExcessOverMembersPct"),
                    s.decimal("ci95LowerPct"),
                    s.decimal("ci95UpperPct"),
                    s.decimal("firstHalfMeanPct"),
                    s.decimal("secondHalfMeanPct"),
                ),
            detected = n.path("detected").asInt(),
            overlapping = n.path("overlapping").asInt(),
            notEntered = n.counts("notEntered"),
            unfinished = n.path("unfinished").asInt(),
            unscored = n.path("unscored").asInt(),
            scored = n.path("scored").asInt(),
            exitRules = n.counts("exitRules"),
            signals = n.path("signals").values().map(::readSignal),
            signalsTruncated = n.path("signalsTruncated").asBoolean(false),
        )
    }

    private fun readSignal(n: JsonNode): ScoredSignal {
        val p = n.path("plan")
        return ScoredSignal(
            kind = ChartSignalKind.valueOf(n.text("kind")!!),
            hitId = n.text("hitId")!!,
            symbol = Symbol(n.text("symbol")!!),
            market = Market.valueOf(n.text("market")!!),
            barDate = n.date("barDate"),
            outcome =
                SignalOutcome.Closed(
                    entryDate = n.date("entryDate"),
                    entryPrice = n.decimal("entryPrice")!!,
                    plan =
                        LevelPlan(
                            p.decimal("entry")!!,
                            p.decimal("stop")!!,
                            p.decimal("target")!!,
                            p.decimal("supportUsed"),
                            p.decimal("resistanceUsed"),
                            p.decimal("rewardRisk"),
                        ),
                    exitDate = n.date("exitDate"),
                    exitPoint = PricePoint.valueOf(n.text("exitPoint")!!),
                    exitPrice = n.decimal("exitPrice")!!,
                    exitRuleId = n.text("exitRuleId")!!,
                    heldTradingDays = n.path("heldTradingDays").asInt(),
                    grossReturnPct = n.decimal("grossReturnPct")!!,
                    netReturnPct = n.decimal("netReturnPct")!!,
                ),
            membersReturnPct = n.decimal("membersReturnPct")!!,
        )
    }
}

class JdbcRollingBacktestStore(
    jdbc: JdbcTemplate,
) : RollingBacktestStore {
    private val rows = MeasurementRows(jdbc, "ROLLING")

    override fun save(record: RollingBacktestRecord) {
        val s = record.summary
        rows.insert(
            record.ranAt,
            record.ruleSetVersion,
            record.from,
            record.to,
            TradingJson.write(
                mapOf(
                    "entryPaths" to record.entryPaths,
                    "exitByPath" to record.exitByPath.mapValues { it.value.name },
                    "chartFilter" to record.chartFilter,
                    "windowDays" to record.windowDays,
                    "stepTradingDays" to record.stepTradingDays,
                    "summary" to
                        mapOf(
                            "windows" to s.windows,
                            "positiveWindows" to s.positiveWindows,
                            "medianNetPnlKrw" to s.medianNetPnlKrw?.toPlainString(),
                            "medianMaxDrawdownKrw" to s.medianMaxDrawdownKrw?.toPlainString(),
                            "drawdownLimitKrw" to s.drawdownLimitKrw.toPlainString(),
                        ),
                    "windows" to
                        record.windows.map {
                            mapOf(
                                "from" to it.from.toString(),
                                "to" to it.to.toString(),
                                "tradeCount" to it.tradeCount,
                                "netPnlKrw" to it.netPnlKrw.toPlainString(),
                                "maxDrawdownKrw" to it.maxDrawdownKrw.toPlainString(),
                                "winRate" to it.winRate?.toPlainString(),
                            )
                        },
                ),
            ),
        )
    }

    override fun latest(): RollingBacktestRecord? =
        rows.latest { ranAt, version, from, to, n ->
            val s = n.path("summary")
            RollingBacktestRecord(
                ranAt = ranAt,
                ruleSetVersion = version,
                from = from,
                to = to,
                entryPaths = n.path("entryPaths").values().mapNotNull { it.asString() },
                exitByPath =
                    n
                        .path("exitByPath")
                        .properties()
                        .mapNotNull { (id, v) -> ExitPolicy.entries.firstOrNull { it.name == v.asString() }?.let { id to it } }
                        .toMap(),
                chartFilter = n.path("chartFilter").asBoolean(false),
                windowDays = n.path("windowDays").asInt(),
                stepTradingDays = n.path("stepTradingDays").asInt(),
                summary =
                    RollingBacktestSummary(
                        s.path("windows").asInt(),
                        s.path("positiveWindows").asInt(),
                        s.decimal("medianNetPnlKrw"),
                        s.decimal("medianMaxDrawdownKrw"),
                        s.decimal("drawdownLimitKrw")!!,
                    ),
                windows =
                    n.path("windows").values().map {
                        RollingWindow(
                            it.date("from"),
                            it.date("to"),
                            it.path("tradeCount").asInt(),
                            it.decimal("netPnlKrw")!!,
                            it.decimal("maxDrawdownKrw")!!,
                            it.decimal("winRate"),
                        )
                    },
            )
        }
}
