package com.traid.trading.infra.persistence

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.application.DisclosureCountGroup
import com.traid.trading.command.application.DisclosureCountRecord
import com.traid.trading.command.application.DisclosureCountStore
import com.traid.trading.command.application.DisclosureFetchFailure
import com.traid.trading.command.application.DisclosureGroupCount
import com.traid.trading.command.application.DisclosureKindScore
import com.traid.trading.command.application.DisclosureNameCount
import com.traid.trading.command.application.DisclosureScoreRecord
import com.traid.trading.command.application.DisclosureScoreStore
import com.traid.trading.command.application.RollingBacktestRecord
import com.traid.trading.command.application.RollingBacktestStore
import com.traid.trading.command.application.RollingRun
import com.traid.trading.command.application.SignalKindScore
import com.traid.trading.command.application.SignalScoreRecord
import com.traid.trading.command.application.SignalScoreStore
import com.traid.trading.command.domain.vo.ChartSignalKind
import com.traid.trading.command.domain.vo.DisclosureConfidence
import com.traid.trading.command.domain.vo.DisclosureExit
import com.traid.trading.command.domain.vo.DisclosureOutcome
import com.traid.trading.command.domain.vo.DisclosureScoreCriteria
import com.traid.trading.command.domain.vo.DisclosureScoreSummary
import com.traid.trading.command.domain.vo.DisclosureSignal
import com.traid.trading.command.domain.vo.DisclosureSignalKind
import com.traid.trading.command.domain.vo.DisclosureSignalUse
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.LevelPlan
import com.traid.trading.command.domain.vo.PricePoint
import com.traid.trading.command.domain.vo.RollingBacktestSummary
import com.traid.trading.command.domain.vo.RollingWindow
import com.traid.trading.command.domain.vo.ScoredDisclosure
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

/** ADR-0033 2단계 전에 저장한 결과에는 없다. */
private fun JsonNode.marketCounts(name: String): Map<Market, Int> =
    path(name)
        .properties()
        .mapNotNull { (k, v) -> Market.entries.firstOrNull { it.name == k }?.let { it to v.asInt() } }
        .toMap()

private fun JsonNode.marketErrors(name: String): Map<Market, String> =
    path(name)
        .properties()
        .mapNotNull { (k, v) -> Market.entries.firstOrNull { it.name == k }?.let { m -> v.asString()?.let { m to it } } }
        .toMap()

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
            TradingJson.write(
                mapOf(
                    "targets" to record.targets,
                    "kinds" to record.kinds.map(::kindMap),
                    "indexBars" to record.indexBars.mapKeys { it.key.name },
                    "indexErrors" to record.indexErrors.mapKeys { it.key.name },
                ),
            ),
        )

    override fun latest(): SignalScoreRecord? =
        rows.latest { ranAt, version, from, to, n ->
            SignalScoreRecord(
                ranAt,
                version,
                from,
                to,
                n.path("targets").asInt(),
                n.path("kinds").values().map(::readKind),
                n.marketCounts("indexBars"),
                n.marketErrors("indexErrors"),
            )
        }

    private fun kindMap(k: SignalKindScore) =
        mapOf(
            "kind" to k.kind.name,
            "ruleId" to k.ruleId,
            "marketTrendGate" to k.marketTrendGate,
            "trendGateBlocked" to k.trendGateBlocked,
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
            marketTrendGate = n.path("marketTrendGate").asBoolean(false),
            trendGateBlocked = n.counts("trendGateBlocked"),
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
                    "indexBars" to record.indexBars.mapKeys { it.key.name },
                    "indexErrors" to record.indexErrors.mapKeys { it.key.name },
                    "runs" to
                        record.runs.map { run ->
                            mapOf(
                                "marketTrendGate" to run.marketTrendGate,
                                "summary" to summaryMap(run.summary),
                                "windows" to run.windows.map(::windowMap),
                            )
                        },
                ),
            ),
        )
    }

    private fun summaryMap(s: RollingBacktestSummary) =
        mapOf(
            "windows" to s.windows,
            "positiveWindows" to s.positiveWindows,
            "medianNetPnlKrw" to s.medianNetPnlKrw?.toPlainString(),
            "medianMaxDrawdownKrw" to s.medianMaxDrawdownKrw?.toPlainString(),
            "drawdownLimitKrw" to s.drawdownLimitKrw.toPlainString(),
        )

    private fun windowMap(w: RollingWindow) =
        mapOf(
            "from" to w.from.toString(),
            "to" to w.to.toString(),
            "tradeCount" to w.tradeCount,
            "netPnlKrw" to w.netPnlKrw.toPlainString(),
            "maxDrawdownKrw" to w.maxDrawdownKrw.toPlainString(),
            "winRate" to w.winRate?.toPlainString(),
        )

    private fun readSummary(s: JsonNode) =
        RollingBacktestSummary(
            s.path("windows").asInt(),
            s.path("positiveWindows").asInt(),
            s.decimal("medianNetPnlKrw"),
            s.decimal("medianMaxDrawdownKrw"),
            s.decimal("drawdownLimitKrw")!!,
        )

    private fun readWindows(n: JsonNode) =
        n.path("windows").values().map {
            RollingWindow(
                it.date("from"),
                it.date("to"),
                it.path("tradeCount").asInt(),
                it.decimal("netPnlKrw")!!,
                it.decimal("maxDrawdownKrw")!!,
                it.decimal("winRate"),
            )
        }

    override fun latest(): RollingBacktestRecord? =
        rows.latest { ranAt, version, from, to, n ->
            val runs =
                if (n.has("runs")) {
                    n
                        .path(
                            "runs",
                        ).values()
                        .map {
                            RollingRun(
                                it.path("marketTrendGate").asBoolean(false),
                                readSummary(it.path("summary")),
                                readWindows(it),
                            )
                        }
                } else {
                    // ADR-0033 2단계 전에 저장한 결과는 관문을 끈 실행 하나다.
                    listOf(RollingRun(false, readSummary(n.path("summary")), readWindows(n)))
                }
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
                runs = runs,
                indexBars = n.marketCounts("indexBars"),
                indexErrors = n.marketErrors("indexErrors"),
            )
        }
}

class JdbcDisclosureCountStore(
    jdbc: JdbcTemplate,
) : DisclosureCountStore {
    private val rows = MeasurementRows(jdbc, "DISCLOSURE_COUNT")

    override fun save(record: DisclosureCountRecord) =
        rows.insert(
            record.ranAt,
            record.ruleSetVersion,
            record.from,
            record.to,
            TradingJson.write(
                mapOf(
                    "calls" to record.calls,
                    "windowsPlanned" to record.windowsPlanned,
                    "windowsFetched" to record.windowsFetched,
                    "rows" to record.rows,
                    "stored" to record.stored,
                    "failures" to
                        record.failures.map {
                            mapOf(
                                "windowFrom" to it.windowFrom.toString(),
                                "windowTo" to it.windowTo.toString(),
                                "page" to it.page,
                                "reason" to it.reason,
                            )
                        },
                    "groups" to
                        record.groups.map { g ->
                            mapOf(
                                "group" to g.group.name,
                                "symbols" to g.symbols,
                                "counts" to g.counts.mapKeys { it.key.name },
                                "byYear" to g.byYear.entries.associate { (k, years) -> k.name to years.mapKeys { it.key.toString() } },
                            )
                        },
                    "names" to
                        record.names.map { mapOf("name" to it.name, "count" to it.count, "tagged" to it.tagged, "kind" to it.kind?.name) },
                    "namesTruncated" to record.namesTruncated,
                    "nameKeywords" to record.nameKeywords,
                ),
            ),
        )

    override fun latest(): DisclosureCountRecord? =
        rows.latest { ranAt, version, from, to, n ->
            DisclosureCountRecord(
                ranAt = ranAt,
                ruleSetVersion = version,
                from = from,
                to = to,
                calls = n.path("calls").asInt(),
                windowsPlanned = n.path("windowsPlanned").asInt(),
                windowsFetched = n.path("windowsFetched").asInt(),
                rows = n.path("rows").asInt(),
                stored = n.path("stored").asInt(),
                failures =
                    n.path("failures").values().map {
                        DisclosureFetchFailure(
                            LocalDate.parse(it.path("windowFrom").asString()),
                            LocalDate.parse(it.path("windowTo").asString()),
                            it.path("page").asInt(),
                            it.path("reason").asString(""),
                        )
                    },
                groups =
                    n.path("groups").values().map { g ->
                        DisclosureGroupCount(
                            group = DisclosureCountGroup.valueOf(g.path("group").asString()),
                            symbols = g.path("symbols").takeIf { it.isNumber }?.asInt(),
                            counts = kinds(g.path("counts")) { it.asInt() },
                            byYear = kinds(g.path("byYear"), ::years),
                        )
                    },
                names =
                    n.path("names").values().map {
                        DisclosureNameCount(
                            it.path("name").asString(""),
                            it.path("count").asInt(),
                            it.path("tagged").asInt(),
                            it.path("kind").takeIf { k -> k.isString }?.let { k -> DisclosureSignalKind.valueOf(k.asString()) },
                        )
                    },
                namesTruncated = n.path("namesTruncated").asBoolean(false),
                nameKeywords = n.path("nameKeywords").values().mapNotNull { it.asString() },
            )
        }

    private fun years(node: JsonNode): Map<Int, Int> = node.properties().associate { it.key.toInt() to it.value.asInt() }

    private fun <T> kinds(
        node: JsonNode,
        read: (JsonNode) -> T,
    ): Map<DisclosureSignalKind, T> =
        node
            .properties()
            .mapNotNull { (k, v) -> DisclosureSignalKind.entries.firstOrNull { it.name == k }?.let { it to read(v) } }
            .toMap()
}

/** 기준([DisclosureScoreCriteria])은 실행할 때의 것을 결과와 같이 남기고 그대로 읽는다. */
class JdbcDisclosureScoreStore(
    jdbc: JdbcTemplate,
) : DisclosureScoreStore {
    private val rows = MeasurementRows(jdbc, "DISCLOSURE_SCORE")

    override fun save(record: DisclosureScoreRecord) =
        rows.insert(
            record.ranAt,
            record.ruleSetVersion,
            record.from,
            record.to,
            TradingJson.write(
                mapOf(
                    "kindRuleVersion" to record.kindRuleVersion,
                    "targets" to record.targets,
                    "targetsWithBars" to record.targetsWithBars,
                    "disclosures" to record.disclosures,
                    "outsideTargets" to record.outsideTargets,
                    "kinds" to record.kinds.map(::kindMap),
                ),
            ),
        )

    override fun latest(): DisclosureScoreRecord? =
        rows.latest { ranAt, version, from, to, n ->
            DisclosureScoreRecord(
                ranAt = ranAt,
                ruleSetVersion = version,
                kindRuleVersion = n.text("kindRuleVersion")!!,
                from = from,
                to = to,
                targets = n.path("targets").asInt(),
                targetsWithBars = n.path("targetsWithBars").asInt(),
                disclosures = n.path("disclosures").asInt(),
                outsideTargets = n.path("outsideTargets").asInt(),
                kinds = n.path("kinds").values().map(::readKind),
            )
        }

    private fun kindMap(k: DisclosureKindScore) =
        mapOf(
            "kind" to k.kind.name,
            "criteria" to
                with(k.criteria) {
                    mapOf("use" to use.name, "minSignals" to minSignals, "confidence" to confidence.name, "bothHalves" to bothHalves)
                },
            "passed" to k.passed,
            "summary" to
                with(k.summary) {
                    mapOf(
                        "signals" to signals,
                        "days" to days,
                        "meanExcessOverMembersPct" to meanExcessOverMembersPct?.toPlainString(),
                        "ci95LowerPct" to ci95LowerPct?.toPlainString(),
                        "ci95UpperPct" to ci95UpperPct?.toPlainString(),
                        "ci975LowerPct" to ci975LowerPct?.toPlainString(),
                        "ci975UpperPct" to ci975UpperPct?.toPlainString(),
                        "firstHalfMeanPct" to firstHalfMeanPct?.toPlainString(),
                        "secondHalfMeanPct" to secondHalfMeanPct?.toPlainString(),
                    )
                },
            "detected" to k.detected,
            "overlapping" to k.overlapping,
            "unfinished" to k.unfinished,
            "withoutBars" to k.withoutBars,
            "entryMissing" to k.entryMissing,
            "unscored" to k.unscored,
            "scored" to k.scored,
            "exits" to k.exits,
            "signals" to k.signals.map(::signalMap),
            "signalsTruncated" to k.signalsTruncated,
        )

    private fun signalMap(s: ScoredDisclosure): Map<String, Any?> {
        val o = s.outcome
        return mapOf(
            "rceptNo" to s.signal.rceptNo,
            "kind" to s.signal.kind.name,
            "symbol" to s.signal.symbol.value,
            "receivedOn" to s.signal.receivedOn.toString(),
            "entryDate" to o.entryDate.toString(),
            "entryPrice" to o.entryPrice.toPlainString(),
            "stopPrice" to o.stopPrice.toPlainString(),
            "exitDate" to o.exitDate.toString(),
            "exitPoint" to o.exitPoint.name,
            "exitPrice" to o.exitPrice.toPlainString(),
            "exit" to o.exit.name,
            "heldTradingDays" to o.heldTradingDays,
            "grossReturnPct" to o.grossReturnPct.toPlainString(),
            "netReturnPct" to o.netReturnPct.toPlainString(),
            "membersReturnPct" to s.membersReturnPct.toPlainString(),
        )
    }

    private fun readKind(n: JsonNode): DisclosureKindScore {
        val kind = DisclosureSignalKind.valueOf(n.text("kind")!!)
        val c = n.path("criteria")
        val s = n.path("summary")
        return DisclosureKindScore(
            kind = kind,
            criteria =
                DisclosureScoreCriteria(
                    kind,
                    DisclosureSignalUse.valueOf(c.text("use")!!),
                    c.path("minSignals").asInt(),
                    DisclosureConfidence.valueOf(c.text("confidence")!!),
                    c.path("bothHalves").asBoolean(),
                ),
            summary =
                DisclosureScoreSummary(
                    s.path("signals").asInt(),
                    s.path("days").asInt(),
                    s.decimal("meanExcessOverMembersPct"),
                    s.decimal("ci95LowerPct"),
                    s.decimal("ci95UpperPct"),
                    s.decimal("ci975LowerPct"),
                    s.decimal("ci975UpperPct"),
                    s.decimal("firstHalfMeanPct"),
                    s.decimal("secondHalfMeanPct"),
                ),
            detected = n.path("detected").asInt(),
            overlapping = n.path("overlapping").asInt(),
            unfinished = n.path("unfinished").asInt(),
            withoutBars = n.path("withoutBars").asInt(),
            entryMissing = n.path("entryMissing").asInt(),
            unscored = n.path("unscored").asInt(),
            scored = n.path("scored").asInt(),
            exits = n.counts("exits"),
            signals = n.path("signals").values().map(::readSignal),
            signalsTruncated = n.path("signalsTruncated").asBoolean(false),
        )
    }

    private fun readSignal(n: JsonNode) =
        ScoredDisclosure(
            signal =
                DisclosureSignal(
                    n.text("rceptNo")!!,
                    DisclosureSignalKind.valueOf(n.text("kind")!!),
                    Symbol(n.text("symbol")!!),
                    n.date("receivedOn"),
                ),
            outcome =
                DisclosureOutcome.Closed(
                    entryDate = n.date("entryDate"),
                    entryPrice = n.decimal("entryPrice")!!,
                    stopPrice = n.decimal("stopPrice")!!,
                    exitDate = n.date("exitDate"),
                    exitPoint = PricePoint.valueOf(n.text("exitPoint")!!),
                    exitPrice = n.decimal("exitPrice")!!,
                    exit = DisclosureExit.valueOf(n.text("exit")!!),
                    heldTradingDays = n.path("heldTradingDays").asInt(),
                    grossReturnPct = n.decimal("grossReturnPct")!!,
                    netReturnPct = n.decimal("netReturnPct")!!,
                ),
            membersReturnPct = n.decimal("membersReturnPct")!!,
        )
}
