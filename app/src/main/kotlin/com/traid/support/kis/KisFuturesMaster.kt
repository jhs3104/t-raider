package com.traid.support.kis

import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import java.io.ByteArrayInputStream
import java.net.URI
import java.util.zip.ZipInputStream

/** 지수선물옵션 마스터(zip, cp949, `|` 구분)에서 코스피200 최근월 선물의 단축코드를 찾는다. */
object KisFuturesMaster {
    private const val PRODUCT_FUTURES = "1"
    private const val NEAREST_MONTH = "1"
    private const val UNDERLYING = "KOSPI200"
    private const val COL_PRODUCT = 0
    private const val COL_SHORT_CODE = 1
    private const val COL_MONTH = 6
    private const val COL_UNDERLYING_NAME = 8

    fun nearestKospi200(zipBytes: ByteArray): String? {
        val text = unzip(zipBytes) ?: return null
        return text
            .lineSequence()
            .map { line -> line.split('|').map { it.trim() } }
            .firstOrNull { c ->
                c.size > COL_UNDERLYING_NAME &&
                    c[COL_PRODUCT] == PRODUCT_FUTURES &&
                    c[COL_UNDERLYING_NAME] == UNDERLYING &&
                    c[COL_MONTH] == NEAREST_MONTH
            }?.get(COL_SHORT_CODE)
            ?.takeIf { it.isNotEmpty() }
    }

    fun download(url: String): ByteArray {
        val uri = URI(url)
        KisOrderPathGuard.check(uri.path ?: "")
        return try {
            HttpClients
                .restClient()
                .get()
                .uri(uri)
                .retrieve()
                .body(ByteArray::class.java)
        } catch (e: RuntimeException) {
            throw IllegalStateException("한투 마스터 내려받기 실패: ${e.javaClass.simpleName}")
        } ?: throw IllegalStateException("한투 마스터 내려받기 실패: 빈 응답")
    }

    private fun unzip(zipBytes: ByteArray): String? =
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
            generateSequence { zip.nextEntry }
                .firstOrNull { !it.isDirectory }
                ?.let { String(zip.readBytes(), charset("MS949")) }
        }
}

/** 구독할 종목코드. 설정값이 우선이고 없으면 마스터의 최근월이다. 최근월이 바뀌므로 캐시하지 않는다. */
class KisFuturesCodeResolver(
    private val props: TraidProperties.Kis,
    private val loadMaster: () -> ByteArray = { KisFuturesMaster.download(props.masterUrl) },
) {
    fun resolve(): String? = props.nightFuturesCode.trim().takeIf { it.isNotEmpty() } ?: KisFuturesMaster.nearestKospi200(loadMaster())
}
