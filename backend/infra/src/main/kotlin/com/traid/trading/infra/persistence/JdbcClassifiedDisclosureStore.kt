package com.traid.trading.infra.persistence

import com.traid.common.Exchange
import com.traid.common.Symbol
import com.traid.trading.command.application.ClassifiedDisclosure
import com.traid.trading.command.application.ClassifiedDisclosureStore
import com.traid.trading.command.domain.vo.DisclosureSignalKind
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.LocalDate

/** H2(fake)에서도 돌도록 upsert를 고치기·넣기 둘로 한다. 측정은 한 번에 하나만 돌아서 둘 사이에 다른 쓰기가 없다. */
class JdbcClassifiedDisclosureStore(
    private val jdbc: JdbcTemplate,
) : ClassifiedDisclosureStore {
    override fun upsert(disclosures: List<ClassifiedDisclosure>) {
        for (d in disclosures) {
            val args =
                arrayOf<Any?>(
                    d.symbol?.value,
                    d.exchange?.name,
                    d.corpName,
                    d.reportName,
                    java.sql.Date.valueOf(d.receivedOn),
                    d.kind.name,
                    d.kindRuleVersion,
                    Timestamp.from(d.fetchedAt),
                    d.rceptNo,
                )
            val updated =
                jdbc.update(
                    """update trading_disclosure_signal
                       set stock_code = ?, exchange = ?, corp_name = ?, report_nm = ?, rcept_dt = ?, kind = ?, kind_rule_version = ?,
                           fetched_at = ?
                       where rcept_no = ?""",
                    *args,
                )
            if (updated == 0) {
                jdbc.update(
                    """insert into trading_disclosure_signal
                       (stock_code, exchange, corp_name, report_nm, rcept_dt, kind, kind_rule_version, fetched_at, rcept_no)
                       values (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                    *args,
                )
            }
        }
    }

    override fun read(
        kindRuleVersion: String,
        from: LocalDate,
        to: LocalDate,
    ): List<ClassifiedDisclosure> =
        jdbc.query(
            """select * from trading_disclosure_signal
               where kind_rule_version = ? and rcept_dt between ? and ?
               order by rcept_dt, rcept_no""",
            { rs, _ ->
                ClassifiedDisclosure(
                    rceptNo = rs.getString("rcept_no"),
                    symbol = rs.getString("stock_code")?.let(::Symbol),
                    exchange = rs.getString("exchange")?.let { Exchange.valueOf(it) },
                    corpName = rs.getString("corp_name"),
                    reportName = rs.getString("report_nm"),
                    receivedOn = rs.getDate("rcept_dt").toLocalDate(),
                    kind = DisclosureSignalKind.valueOf(rs.getString("kind")),
                    kindRuleVersion = rs.getString("kind_rule_version"),
                    fetchedAt = rs.getTimestamp("fetched_at").toInstant(),
                )
            },
            kindRuleVersion,
            java.sql.Date.valueOf(from),
            java.sql.Date.valueOf(to),
        )
}
