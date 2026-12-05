package com.traid.trading.infra.persistence

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.application.NewsGateBlockStore
import com.traid.trading.command.domain.vo.NewsGateBlock
import com.traid.trading.command.domain.vo.NewsGateBlockedCandidate
import com.traid.trading.command.domain.vo.PlanKeys
import com.traid.trading.command.domain.vo.Rejection
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Date
import java.sql.Timestamp
import java.util.UUID

/** ADR-0035 3단계. engine만 만든다. 같은 후보(시장, 종목, 완결일)는 유일 색인이 막아 처음 것 하나만 남는다. */
class JdbcNewsGateBlockStore(
    private val jdbc: JdbcTemplate,
    private val fingerprint: () -> RulesFingerprint,
) : NewsGateBlockStore {
    override fun record(block: NewsGateBlock) {
        val i = block.intent
        val symbol = stored(i.market, i.symbol)
        val barDate = block.barDate
        val exists =
            jdbc.queryForObject(
                "select count(*) from trading_news_gate_block where market = ? and symbol = ? and bar_date = ?",
                Int::class.java,
                i.market.name,
                symbol,
                Date.valueOf(barDate),
            )!! > 0
        if (exists) return
        val e = block.evidence
        val byJudgment = block.reason == Rejection.NEWS_NEGATIVE
        val values = i.snapshot.values
        try {
            jdbc.update(
                """insert into trading_news_gate_block (id, blocked_at, market, symbol, entry_rule_id, bar_date, signal_id, reason,
                   judgment_id, opinion_id, model_id, prompt_version, probability, decided_at, limit_price, last_price, quantity,
                   input_snapshot, rules_version, rules_hash)
                   values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                UUID.randomUUID().toString(),
                Timestamp.from(block.at),
                i.market.name,
                symbol,
                i.ruleId,
                Date.valueOf(barDate),
                values[PlanKeys.HIT_ID] ?: values[PlanKeys.OPINION_ID] ?: i.snapshot.judgmentIds.firstOrNull(),
                block.reason,
                e.id.takeIf { byJudgment },
                e.id.takeIf { !byJudgment },
                e.modelId,
                e.promptVersion,
                e.probability,
                Timestamp.from(e.decidedAt),
                i.limitPrice,
                i.lastPrice,
                i.quantity,
                TradingJson.write(
                    mapOf(
                        "at" to i.snapshot.at.toString(),
                        "values" to values,
                        "judgmentIds" to i.snapshot.judgmentIds,
                        "agentMessageIds" to i.snapshot.agentMessageIds,
                    ),
                ),
                block.rulesVersion,
                fingerprint().hash,
            )
        } catch (_: DuplicateKeyException) {
            // 같은 후보가 이미 있다. 처음 것을 둔다.
        }
    }

    override fun blocked(symbols: Collection<Symbol>): List<NewsGateBlockedCandidate> {
        val values = symbols.flatMap { s -> Market.entries.map { stored(it, s) } + s.value }.distinct()
        if (values.isEmpty()) return emptyList()
        return jdbc.query(
            "select market, symbol, bar_date, reason from trading_news_gate_block where symbol in (${values.joinToString(",") { "?" }})",
            { rs, _ ->
                NewsGateBlockedCandidate(
                    Market.valueOf(rs.getString("market")),
                    Symbol(rs.getString("symbol")),
                    rs.getDate("bar_date").toLocalDate(),
                    rs.getString("reason"),
                )
            },
            *values.toTypedArray(),
        )
    }

    // 한투·토스·구성 종목 파일의 표기가 달라도(A005930, BRKb) 같은 후보가 한 줄이 되게 저장 전에 맞춘다.
    private fun stored(
        market: Market,
        symbol: Symbol,
    ): String = (Symbol.normalize(market, symbol.value) ?: symbol).value
}
