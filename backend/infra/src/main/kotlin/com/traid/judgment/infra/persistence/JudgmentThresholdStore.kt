package com.traid.judgment.infra.persistence

import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant

/** 판정 행과 달리 이 표는 시작할 때마다 갱신한다. */
class JudgmentThresholdStore(
    private val jdbc: JdbcTemplate,
) {
    fun publish(
        thresholds: Map<String, BigDecimal>,
        at: Instant,
    ) {
        for ((model, value) in thresholds) {
            val updated =
                jdbc.update(
                    "update judgment_threshold set threshold = ?, updated_at = ? where model_id = ?",
                    value,
                    Timestamp.from(at),
                    model,
                )
            if (updated == 0) {
                jdbc.update(
                    "insert into judgment_threshold (model_id, threshold, updated_at) values (?, ?, ?)",
                    model,
                    value,
                    Timestamp.from(at),
                )
            }
        }
    }
}
