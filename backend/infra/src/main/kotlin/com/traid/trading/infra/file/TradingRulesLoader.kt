package com.traid.trading.infra.file

import com.traid.trading.command.domain.service.RuleSetValidatorService
import com.traid.trading.command.domain.vo.BreakoutRule
import com.traid.trading.command.domain.vo.ChartFilterRule
import com.traid.trading.command.domain.vo.CostAssumptions
import com.traid.trading.command.domain.vo.EntryNewsGate
import com.traid.trading.command.domain.vo.EntryRule
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.ExitRules
import com.traid.trading.command.domain.vo.LevelExitRules
import com.traid.trading.command.domain.vo.MarketTrendGate
import com.traid.trading.command.domain.vo.MoodGate
import com.traid.trading.command.domain.vo.NasdaqHalving
import com.traid.trading.command.domain.vo.OpinionRule
import com.traid.trading.command.domain.vo.PricingOptions
import com.traid.trading.command.domain.vo.PullbackRule
import com.traid.trading.command.domain.vo.ReboundRule
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.SelectionOptions
import com.traid.trading.command.domain.vo.SizingOptions
import com.traid.trading.command.domain.vo.TeamRule
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingScope
import org.slf4j.LoggerFactory
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

/** 엔진은 시작하지 않는다(fail closed). */
class TradingRulesException(
    message: String,
) : IllegalStateException(message)

/** [hash]는 파일 내용의 SHA-256이고 주문마다 [version]과 함께 남는다. */
data class LoadedRules(
    val rules: RuleSet,
    val limits: TradingLimits,
    val hash: String,
    val source: String,
    val legacyExitsEnabled: Boolean? = null,
) {
    val version: String get() = rules.version

    val alerts: List<String>
        get() =
            when (legacyExitsEnabled) {
                true -> listOf("옛 규칙 파일 모양(exits.enabled): 판정 경로도 지지선 손절을 씀. entry.exitPolicy와 breakout.exitPolicy로 바꾸세요")
                false -> listOf("옛 규칙 파일 모양(exits.enabled): 두 경로 모두 고정 손절. entry.exitPolicy와 breakout.exitPolicy로 바꾸세요")
                null -> emptyList()
            }
}

/**
 * ADR-0018. 경로를 줬는데 파일이 없으면 기본값으로 넘어가지 않고 실패한다(fail closed).
 * 모르는 키, 잘못된 값, 앞뒤가 맞지 않는 규칙도 모두 실패다.
 */
object TradingRulesLoader {
    const val DEFAULT_RESOURCE = "trading-rules.yml"

    private val log = LoggerFactory.getLogger(TradingRulesLoader::class.java)
    private val legacyWarned = AtomicBoolean(false)

    fun load(externalPath: String?): LoadedRules {
        val (text, source) = readText(externalPath)
        val parsed =
            try {
                Yaml(SafeConstructor(LoaderOptions())).load<Any?>(text)
            } catch (e: Exception) {
                throw TradingRulesException("trading rules file is not valid YAML ($source): ${e.javaClass.simpleName}")
            }
        val root = parsed as? Map<*, *> ?: throw TradingRulesException("trading rules file must be a mapping ($source)")
        try {
            val (rules, limits) = parse(Section("root", root))
            val problems = RuleSetValidatorService.problems(rules, limits)
            if (problems.isNotEmpty()) {
                throw TradingRulesException(
                    "trading rules are inconsistent ($source): ${problems.joinToString("; ")}",
                )
            }
            return LoadedRules(rules, limits, sha256(text), source, (root["exits"] as? Map<*, *>)?.get("enabled") as? Boolean)
        } catch (e: TradingRulesException) {
            throw e
        } catch (e: IllegalArgumentException) {
            throw TradingRulesException("trading rules are invalid ($source): ${e.message}")
        }
    }

    private fun readText(externalPath: String?): Pair<String, String> {
        if (!externalPath.isNullOrBlank()) {
            val path = Path.of(externalPath.trim())
            if (!Files.isRegularFile(path)) throw TradingRulesException("TRADING_RULES_FILE does not point to a readable file: $path")
            return Files.readString(path, StandardCharsets.UTF_8) to "file:$path"
        }
        val stream =
            TradingRulesLoader::class.java.classLoader.getResourceAsStream(DEFAULT_RESOURCE)
                ?: throw TradingRulesException("default rules resource $DEFAULT_RESOURCE is missing")
        return stream.use { String(it.readAllBytes(), StandardCharsets.UTF_8) } to "classpath:$DEFAULT_RESOURCE"
    }

    private fun parse(root: Section): Pair<RuleSet, TradingLimits> {
        root.only(
            "version",
            "primaryModel",
            "scope",
            "staleness",
            "indicatorStaleness",
            "entry",
            "exit",
            "sizing",
            "pricing",
            "costs",
            "selection",
            "breakout",
            "exits",
            "limits",
            "opinion",
            "moodGate",
            "rebound",
            "pullback",
            "marketTrendGate",
            "entryNewsGate",
            "team",
        )
        val defaults = RuleSet(version = "x", primaryModel = "x")
        val entry = root.section("entry")
        entry?.only("enabled", "id", "minProbability", "smaDays", "exitPolicy", "chartFilter")
        // ADR-0024. 반등 경로는 백테스트 전용이라 enabled: true면 RuleSetValidatorService가 거절한다.
        val chartFilter = entry?.section("chartFilter")
        chartFilter?.only("enabled", "minRoomAtr", "rejectBelowFallingTrendline")
        val rebound = root.section("rebound")
        rebound?.only("enabled", "id", "lookbackBars", "minDrawdownAtr", "minBounceAtr", "smaDays", "maxHoldingTradingDays", "exitPolicy")
        // ADR-0033에서 측정하고 ADR-0035 2단계부터 모의 엔진에서 켤 수 있다.
        val pullback = root.section("pullback")
        pullback?.only(
            "enabled",
            "id",
            "lookbackBars",
            "trendSmaDays",
            "pullbackSmaDays",
            "resumeSmaDays",
            "highLookbackBars",
            "minPullbackAtr",
            "touchLookbackBars",
            "touchAtr",
            "minRewardRisk",
            "maxHoldingTradingDays",
            "exitPolicy",
        )
        val trendGate = root.section("marketTrendGate")
        trendGate?.only("enabled", "smaDays")
        // ADR-0035 3단계. 절이 없으면 관문이 없다(옛 동작).
        val newsGate = root.section("entryNewsGate")
        newsGate?.only("enabled", "windowHours", "negativeJudgmentMinProbability", "opinionSellMinProbability")
        // ADR-0037 3단계. 절이 없으면 팀은 꺼져 있다.
        val team = root.section("team")
        team?.only("enabled", "defaultStopPct", "minStopPct", "maxStopPct", "maxHoldingTradingDays")
        val exit = root.section("exit")
        exit?.only("stopLossPct", "takeProfitPct", "negativeJudgmentMinProbability", "maxHoldingTradingDays", "opinionSellMinProbability")
        val sizing = root.section("sizing")
        sizing?.only("targetAmountKrw", "nasdaqHalving")
        val halving = sizing?.section("nasdaqHalving")
        halving?.only("enabled", "thresholdPct", "factor")
        val pricing = root.section("pricing")
        pricing?.only("buyOffsetPct", "sellOffsetPct")
        val costs = root.section("costs")
        costs?.only("roundTripKrPct", "roundTripUsPct")
        val selection = root.section("selection")
        selection?.only("maxCandidates", "membershipMaxAge", "backtestMembers")
        val breakout = root.section("breakout")
        breakout?.only(
            "enabled",
            "id",
            "minTouches",
            "breakoutAtr",
            "minVolumeRatio",
            "smaDays",
            "minRewardRisk",
            "maxHoldingTradingDays",
            "lookbackBars",
            "scanMaxPerMarket",
            "scanBatchPerCycle",
            "exitPolicy",
        )
        val exits = root.section("exits")
        exits?.only(
            "enabled",
            "stopAtr",
            "minStopPct",
            "maxStopPct",
            "fallbackStopPct",
            "fallbackTargetPct",
            "trailStartAtr",
            "trailAtr",
            "riskBudgetKrw",
        )
        val limits = root.section("limits")
        limits?.only("dailyLossKrw", "perSymbolMaxKrw", "maxOrdersPerDay", "maxHoldings", "priceBandPct")
        // ADR-0021.
        val opinion = root.section("opinion")
        opinion?.only("enabled", "id", "model", "promptVersion", "minProbability", "smaDays", "exitPolicy")
        val moodGate = root.section("moodGate")
        moodGate?.only("enabled", "paths", "promptVersion", "neutralFactor")

        val legacyEnabled = exits?.bool("enabled")
        if (legacyEnabled != null && legacyWarned.compareAndSet(false, true)) {
            log.warn(
                "trading rules: 'exits.enabled' is the old shape; mapped to exitPolicy {} for both entry paths. " +
                    "Use entry.exitPolicy and breakout.exitPolicy instead.",
                if (legacyEnabled) "LEVEL" else "FIXED",
            )
        }
        val legacyPolicy = legacyEnabled?.let { if (it) ExitPolicy.LEVEL else ExitPolicy.FIXED }
        val entryPolicy = entry?.policy() ?: legacyPolicy ?: defaults.entry.exitPolicy
        val breakoutPolicy = breakout?.policy() ?: legacyPolicy ?: defaults.breakout.exitPolicy
        val opinionPolicy = opinion?.policy() ?: defaults.opinion.exitPolicy
        val opinionEnabled = opinion?.bool("enabled") ?: defaults.opinion.enabled
        val anyLevel =
            entryPolicy == ExitPolicy.LEVEL || breakoutPolicy == ExitPolicy.LEVEL || (opinionEnabled && opinionPolicy == ExitPolicy.LEVEL)
        if (anyLevel && exits == null) {
            throw TradingRulesException("exitPolicy LEVEL requires an 'exits' section with the level parameters")
        }

        // 비었거나 모르는 값이면 기본값으로 넘어가지 않고 실패한다(fail closed).
        val scope =
            if ("scope" in root.map) {
                root.text("scope") ?: throw TradingRulesException("scope must not be empty")
            } else {
                TradingScope.INDEX_MEMBERS.name
            }
        val rules =
            RuleSet(
                version = root.required("version"),
                primaryModel = root.required("primaryModel"),
                scope =
                    runCatching {
                        TradingScope.valueOf(
                            scope,
                        )
                    }.getOrElse { throw TradingRulesException("scope '$scope' is not supported") },
                staleness = root.duration("staleness") ?: defaults.staleness,
                indicatorStaleness = root.duration("indicatorStaleness") ?: defaults.indicatorStaleness,
                entry =
                    EntryRule(
                        enabled = entry?.bool("enabled") ?: defaults.entry.enabled,
                        id = entry?.text("id") ?: defaults.entry.id,
                        minProbability = entry?.decimal("minProbability") ?: defaults.entry.minProbability,
                        smaDays = entry?.int("smaDays") ?: defaults.entry.smaDays,
                        exitPolicy = entryPolicy,
                        chartFilter =
                            ChartFilterRule(
                                enabled = chartFilter?.bool("enabled") ?: defaults.entry.chartFilter.enabled,
                                minRoomAtr = chartFilter?.decimal("minRoomAtr") ?: defaults.entry.chartFilter.minRoomAtr,
                                rejectBelowFallingTrendline =
                                    chartFilter?.bool("rejectBelowFallingTrendline")
                                        ?: defaults.entry.chartFilter.rejectBelowFallingTrendline,
                            ),
                    ),
                exit =
                    ExitRules(
                        stopLossPct = exit?.decimal("stopLossPct") ?: defaults.exit.stopLossPct,
                        takeProfitPct = if (exit.has("takeProfitPct")) exit?.decimal("takeProfitPct") else defaults.exit.takeProfitPct,
                        negativeJudgmentMinProbability =
                            if (exit.has("negativeJudgmentMinProbability")) {
                                exit?.decimal("negativeJudgmentMinProbability")
                            } else {
                                defaults.exit.negativeJudgmentMinProbability
                            },
                        maxHoldingTradingDays =
                            if (exit.has(
                                    "maxHoldingTradingDays",
                                )
                            ) {
                                exit?.int("maxHoldingTradingDays")
                            } else {
                                defaults.exit.maxHoldingTradingDays
                            },
                        opinionSellMinProbability =
                            if (exit.has("opinionSellMinProbability")) {
                                exit?.decimal("opinionSellMinProbability")
                            } else {
                                defaults.exit.opinionSellMinProbability
                            },
                    ),
                sizing =
                    SizingOptions(
                        targetAmountKrw = sizing?.decimal("targetAmountKrw") ?: defaults.sizing.targetAmountKrw,
                        nasdaqHalving =
                            NasdaqHalving(
                                enabled = halving?.bool("enabled") ?: false,
                                thresholdPct = halving?.decimal("thresholdPct") ?: defaults.sizing.nasdaqHalving.thresholdPct,
                                factor = halving?.decimal("factor") ?: defaults.sizing.nasdaqHalving.factor,
                            ),
                    ),
                pricing =
                    PricingOptions(
                        buyOffsetPct = pricing?.decimal("buyOffsetPct") ?: defaults.pricing.buyOffsetPct,
                        sellOffsetPct = pricing?.decimal("sellOffsetPct") ?: defaults.pricing.sellOffsetPct,
                    ),
                selection =
                    SelectionOptions(
                        maxCandidates = selection?.int("maxCandidates") ?: defaults.selection.maxCandidates,
                        membershipMaxAge = selection?.duration("membershipMaxAge") ?: defaults.selection.membershipMaxAge,
                        backtestMembers = selection?.int("backtestMembers") ?: defaults.selection.backtestMembers,
                    ),
                breakout =
                    BreakoutRule(
                        enabled = breakout?.bool("enabled") ?: defaults.breakout.enabled,
                        id = breakout?.text("id") ?: defaults.breakout.id,
                        minTouches = breakout?.int("minTouches") ?: defaults.breakout.minTouches,
                        breakoutAtr = breakout?.decimal("breakoutAtr") ?: defaults.breakout.breakoutAtr,
                        minVolumeRatio = breakout?.decimal("minVolumeRatio") ?: defaults.breakout.minVolumeRatio,
                        smaDays = breakout?.int("smaDays") ?: defaults.breakout.smaDays,
                        minRewardRisk = breakout?.decimal("minRewardRisk") ?: defaults.breakout.minRewardRisk,
                        maxHoldingTradingDays = breakout?.int("maxHoldingTradingDays") ?: defaults.breakout.maxHoldingTradingDays,
                        lookbackBars = breakout?.int("lookbackBars") ?: defaults.breakout.lookbackBars,
                        scanMaxPerMarket = breakout?.int("scanMaxPerMarket") ?: defaults.breakout.scanMaxPerMarket,
                        scanBatchPerCycle = breakout?.int("scanBatchPerCycle") ?: defaults.breakout.scanBatchPerCycle,
                        exitPolicy = breakoutPolicy,
                    ),
                levelExits =
                    LevelExitRules(
                        stopAtr = exits?.decimal("stopAtr") ?: defaults.levelExits.stopAtr,
                        minStopPct = exits?.decimal("minStopPct") ?: defaults.levelExits.minStopPct,
                        maxStopPct = exits?.decimal("maxStopPct") ?: defaults.levelExits.maxStopPct,
                        fallbackStopPct = exits?.decimal("fallbackStopPct") ?: defaults.levelExits.fallbackStopPct,
                        fallbackTargetPct = exits?.decimal("fallbackTargetPct") ?: defaults.levelExits.fallbackTargetPct,
                        trailStartAtr = exits?.decimal("trailStartAtr") ?: defaults.levelExits.trailStartAtr,
                        trailAtr = exits?.decimal("trailAtr") ?: defaults.levelExits.trailAtr,
                        riskBudgetKrw = exits?.decimal("riskBudgetKrw") ?: defaults.levelExits.riskBudgetKrw,
                    ),
                costs =
                    CostAssumptions(
                        roundTripKrPct = costs?.decimal("roundTripKrPct") ?: defaults.costs.roundTripKrPct,
                        roundTripUsPct = costs?.decimal("roundTripUsPct") ?: defaults.costs.roundTripUsPct,
                    ),
                opinion =
                    OpinionRule(
                        enabled = opinionEnabled,
                        id = opinion.textOrFail("id") ?: defaults.opinion.id,
                        model = opinion.textOrFail("model") ?: defaults.opinion.model,
                        promptVersion = opinion.textOrFail("promptVersion") ?: defaults.opinion.promptVersion,
                        minProbability = opinion?.decimal("minProbability") ?: defaults.opinion.minProbability,
                        smaDays = opinion?.int("smaDays") ?: defaults.opinion.smaDays,
                        exitPolicy = opinionPolicy,
                    ),
                rebound =
                    ReboundRule(
                        enabled = rebound?.bool("enabled") ?: defaults.rebound.enabled,
                        id = rebound.textOrFail("id") ?: defaults.rebound.id,
                        lookbackBars = rebound?.int("lookbackBars") ?: defaults.rebound.lookbackBars,
                        minDrawdownAtr = rebound?.decimal("minDrawdownAtr") ?: defaults.rebound.minDrawdownAtr,
                        minBounceAtr = rebound?.decimal("minBounceAtr") ?: defaults.rebound.minBounceAtr,
                        smaDays = rebound?.int("smaDays") ?: defaults.rebound.smaDays,
                        maxHoldingTradingDays = rebound?.int("maxHoldingTradingDays") ?: defaults.rebound.maxHoldingTradingDays,
                        exitPolicy = rebound?.policy() ?: defaults.rebound.exitPolicy,
                    ),
                pullback =
                    PullbackRule(
                        enabled = pullback?.bool("enabled") ?: defaults.pullback.enabled,
                        id = pullback.textOrFail("id") ?: defaults.pullback.id,
                        lookbackBars = pullback?.int("lookbackBars") ?: defaults.pullback.lookbackBars,
                        trendSmaDays = pullback?.int("trendSmaDays") ?: defaults.pullback.trendSmaDays,
                        pullbackSmaDays = pullback?.int("pullbackSmaDays") ?: defaults.pullback.pullbackSmaDays,
                        resumeSmaDays = pullback?.int("resumeSmaDays") ?: defaults.pullback.resumeSmaDays,
                        highLookbackBars = pullback?.int("highLookbackBars") ?: defaults.pullback.highLookbackBars,
                        minPullbackAtr = pullback?.decimal("minPullbackAtr") ?: defaults.pullback.minPullbackAtr,
                        touchLookbackBars = pullback?.int("touchLookbackBars") ?: defaults.pullback.touchLookbackBars,
                        touchAtr = pullback?.decimal("touchAtr") ?: defaults.pullback.touchAtr,
                        minRewardRisk = pullback?.decimal("minRewardRisk") ?: defaults.pullback.minRewardRisk,
                        maxHoldingTradingDays = pullback?.int("maxHoldingTradingDays") ?: defaults.pullback.maxHoldingTradingDays,
                        exitPolicy = pullback?.policy() ?: defaults.pullback.exitPolicy,
                    ),
                marketTrendGate =
                    MarketTrendGate(
                        enabled = trendGate?.bool("enabled") ?: defaults.marketTrendGate.enabled,
                        smaDays = trendGate?.int("smaDays") ?: defaults.marketTrendGate.smaDays,
                    ),
                entryNewsGate =
                    EntryNewsGate(
                        enabled = newsGate?.bool("enabled") ?: defaults.entryNewsGate.enabled,
                        windowHours = newsGate?.int("windowHours") ?: defaults.entryNewsGate.windowHours,
                        negativeJudgmentMinProbability =
                            newsGate?.decimal("negativeJudgmentMinProbability") ?: defaults.entryNewsGate.negativeJudgmentMinProbability,
                        opinionSellMinProbability =
                            newsGate?.decimal("opinionSellMinProbability") ?: defaults.entryNewsGate.opinionSellMinProbability,
                    ),
                team =
                    TeamRule(
                        enabled = team?.bool("enabled") ?: defaults.team.enabled,
                        defaultStopPct = team?.decimal("defaultStopPct") ?: defaults.team.defaultStopPct,
                        minStopPct = team?.decimal("minStopPct") ?: defaults.team.minStopPct,
                        maxStopPct = team?.decimal("maxStopPct") ?: defaults.team.maxStopPct,
                        maxHoldingTradingDays = team?.int("maxHoldingTradingDays") ?: defaults.team.maxHoldingTradingDays,
                    ),
                moodGate =
                    MoodGate(
                        enabled = moodGate?.bool("enabled") ?: defaults.moodGate.enabled,
                        paths = moodGate?.textList("paths") ?: defaults.moodGate.paths,
                        promptVersion = moodGate.textOrFail("promptVersion") ?: defaults.moodGate.promptVersion,
                        neutralFactor = moodGate?.decimal("neutralFactor") ?: defaults.moodGate.neutralFactor,
                    ),
            )
        val d = TradingLimits()
        val lim =
            TradingLimits(
                dailyLossKrw = limits?.decimal("dailyLossKrw") ?: d.dailyLossKrw,
                perSymbolMaxKrw = limits?.decimal("perSymbolMaxKrw") ?: d.perSymbolMaxKrw,
                maxOrdersPerDay = limits?.int("maxOrdersPerDay") ?: d.maxOrdersPerDay,
                maxHoldings = limits?.int("maxHoldings") ?: d.maxHoldings,
                priceBandPct = limits?.decimal("priceBandPct") ?: d.priceBandPct,
            )
        return rules to lim
    }

    private fun Section?.has(key: String) = this != null && key in map

    /** 키가 있는데 비었으면 기본값으로 넘어가지 않고 실패한다(fail closed). */
    private fun Section?.textOrFail(key: String): String? {
        if (this == null || key !in map) return null
        return text(key) ?: throw TradingRulesException("'$name.$key' must not be empty")
    }

    private fun sha256(text: String): String {
        val normalized = text.replace("\r\n", "\n").trim()
        return MessageDigest
            .getInstance("SHA-256")
            .digest(normalized.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private class Section(
        val name: String,
        val map: Map<*, *>,
    ) {
        fun only(vararg keys: String) {
            val unknown = map.keys.map { it.toString() }.filter { it !in keys }
            if (unknown.isNotEmpty()) throw TradingRulesException("unknown key(s) in '$name': ${unknown.joinToString()}")
        }

        fun section(key: String): Section? =
            when (val v = map[key]) {
                null -> null
                is Map<*, *> -> Section(key, v)
                else -> throw TradingRulesException("'$key' must be a mapping")
            }

        fun text(key: String): String? = map[key]?.toString()?.trim()?.takeIf { it.isNotEmpty() }

        fun required(key: String): String = text(key) ?: throw TradingRulesException("'$key' is required")

        fun decimal(key: String): BigDecimal? =
            map[key]?.let {
                if (it is Boolean || it is Map<*, *> || it is List<*>) throw TradingRulesException("'$key' must be a number")
                try {
                    BigDecimal(it.toString().trim())
                } catch (e: NumberFormatException) {
                    throw TradingRulesException("'$key' must be a number")
                }
            }

        fun int(key: String): Int? =
            map[key]?.let {
                (it as? Number)?.toInt()?.takeIf { n -> n.toDouble() == it.toDouble() }
                    ?: throw TradingRulesException("'$key' must be an integer")
            }

        fun policy(): ExitPolicy? =
            if ("exitPolicy" in map) {
                val value = text("exitPolicy") ?: throw TradingRulesException("'${this.name}.exitPolicy' must not be empty")
                ExitPolicy.entries.firstOrNull { it.name == value }
                    ?: throw TradingRulesException("'${this.name}.exitPolicy' must be FIXED or LEVEL, got '${value.take(20)}'")
            } else {
                null
            }

        fun bool(key: String): Boolean? = map[key]?.let { it as? Boolean ?: throw TradingRulesException("'$key' must be true or false") }

        fun textList(key: String): List<String>? =
            map[key]?.let { v ->
                val list = v as? List<*> ?: throw TradingRulesException("'$name.$key' must be a list")
                list.map { item ->
                    item?.toString()?.trim()?.takeIf { it.isNotEmpty() && item !is Map<*, *> && item !is List<*> }
                        ?: throw TradingRulesException("'$name.$key' must be a list of rule ids")
                }
            }

        fun duration(key: String): Duration? =
            text(key)?.let {
                try {
                    Duration.parse(it)
                } catch (e: Exception) {
                    throw TradingRulesException("'$key' must be an ISO-8601 duration like PT30M")
                }
            }
    }
}
