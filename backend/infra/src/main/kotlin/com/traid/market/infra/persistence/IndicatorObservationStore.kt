package com.traid.market.infra.persistence

import com.traid.market.command.domain.entity.IndicatorObservation
import com.traid.market.command.domain.repository.IndicatorObservationRepository
import com.traid.market.query.IndicatorHistoryQuery
import com.traid.market.query.IndicatorObservationView
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant

/** indicator_observation의 JDBC 구현. PostgreSQL과 H2(PostgreSQL 모드) 양쪽에서 같은 SQL이 돈다. */
@Repository
class IndicatorObservationStore(
    private val jdbc: JdbcTemplate,
) : IndicatorObservationRepository,
    IndicatorHistoryQuery {
    override fun latest(indicatorId: String): IndicatorObservation? =
        jdbc
            .query(
                "select $COLUMNS from indicator_observation where indicator_id = ? order by observed_at desc limit 1",
                { rs, _ ->
                    IndicatorObservation(
                        rs.getString("indicator_id"),
                        rs.getTimestamp("observed_at").toInstant(),
                        rs.getBigDecimal("observed_value"),
                        rs.getBigDecimal("change_rate"),
                        rs.getString("source"),
                    )
                },
                indicatorId,
            ).firstOrNull()

    override fun save(observation: IndicatorObservation) {
        try {
            jdbc.update(
                "insert into indicator_observation (indicator_id, observed_at, observed_value, change_rate, source) values (?, ?, ?, ?, ?)",
                observation.indicatorId,
                Timestamp.from(observation.observedAt),
                observation.value,
                observation.changeRate,
                observation.source,
            )
        } catch (e: DuplicateKeyException) {
            // 같은 시각 점이 이미 있다. 이력은 고치지 않는다.
        }
    }

    override fun latestAtOrBefore(
        id: String,
        at: Instant,
    ): IndicatorObservationView? =
        jdbc
            .query(
                "select $COLUMNS from indicator_observation where indicator_id = ? and observed_at <= ? order by observed_at desc limit 1",
                VIEW,
                id,
                Timestamp.from(at),
            ).firstOrNull()

    override fun between(
        id: String,
        from: Instant,
        to: Instant,
    ): List<IndicatorObservationView> =
        jdbc.query(
            "select $COLUMNS from indicator_observation where indicator_id = ? and observed_at >= ? and observed_at <= ? order by observed_at",
            VIEW,
            id,
            Timestamp.from(from),
            Timestamp.from(to),
        )

    private companion object {
        const val COLUMNS = "indicator_id, observed_at, observed_value, change_rate, source"
        val VIEW =
            RowMapper { rs, _ ->
                IndicatorObservationView(
                    rs.getString("indicator_id"),
                    rs.getTimestamp("observed_at").toInstant(),
                    rs.getBigDecimal("observed_value"),
                    rs.getBigDecimal("change_rate"),
                    rs.getString("source"),
                )
            }
    }
}
