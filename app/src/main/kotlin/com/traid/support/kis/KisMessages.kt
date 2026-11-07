package com.traid.support.kis

import com.traid.support.http.HttpClients
import java.math.BigDecimal
import java.time.LocalTime

/** changeRate는 소수 비율(0.0045 = 0.45%)이다. 하락이면 change와 changeRate가 음수다. */
data class NightFuturesTick(
    val code: String,
    val tradedAt: LocalTime,
    val change: BigDecimal,
    val changeRate: BigDecimal,
    val price: BigDecimal,
)

/** 웹소켓으로 받은 문자열 해석. 키와 접속키는 다루지 않는다. */
object KisMessages {
    private const val TR_ID = "H0MFCNT0"
    private const val FIELDS_PER_RECORD = 49
    private const val USED_FIELDS = 6
    private const val PREFIX = "0|$TR_ID|"
    private val FALLING_SIGNS = setOf("4", "5")

    /** `0|H0MFCNT0|<건수>|<값^값^…>` 평문 체결만 받는다. 깨진 레코드는 건너뛴다. */
    fun parseTicks(raw: String): List<NightFuturesTick> {
        if (!raw.startsWith(PREFIX)) return emptyList()
        val parts = raw.split('|', limit = 4)
        val count = parts.getOrNull(2)?.toIntOrNull() ?: return emptyList()
        val fields = parts.getOrNull(3)?.split('^') ?: return emptyList()
        return (0 until count).mapNotNull { i ->
            val start = i * FIELDS_PER_RECORD
            if (start + USED_FIELDS > fields.size) null else toTick(fields.subList(start, start + USED_FIELDS))
        }
    }

    private fun toTick(f: List<String>): NightFuturesTick? =
        try {
            val falling = f[3].trim() in FALLING_SIGNS
            NightFuturesTick(
                code = f[0].trim(),
                tradedAt = LocalTime.of(f[1].substring(0, 2).toInt(), f[1].substring(2, 4).toInt(), f[1].substring(4, 6).toInt()),
                change = BigDecimal(f[2].trim()).signed(falling),
                // futs_prdy_ctrt는 % 단위다.
                changeRate = BigDecimal(f[4].trim()).movePointLeft(2).signed(falling),
                price = BigDecimal(f[5].trim()),
            )
        } catch (e: RuntimeException) {
            null
        }

    private fun BigDecimal.signed(falling: Boolean) = if (falling && signum() > 0) negate() else this

    fun isPingPong(raw: String): Boolean {
        if (!raw.startsWith("{")) return false
        return try {
            HttpClients.json
                .readTree(raw)
                .path("header")
                .path("tr_id")
                .asString() == "PINGPONG"
        } catch (e: RuntimeException) {
            false
        }
    }
}
