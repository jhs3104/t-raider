package com.traid.trading.command.application

import com.traid.common.Exchange
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.DisclosureSignalKind
import java.time.Instant
import java.time.LocalDate

/** 국내 공시 목록의 한 줄. 접수 시각은 없고 접수일만 있다. 코스피·코스닥이 아니면 [exchange]가, 비상장이면 [symbol]이 없다. */
data class DisclosureListing(
    val rceptNo: String,
    val exchange: Exchange?,
    val corpName: String,
    val symbol: Symbol?,
    val reportName: String,
    val receivedOn: LocalDate,
)

/** 받지 못한 기간과 쪽. [reason]에 비밀값을 넣지 않는다(DART 키는 URL에 들어간다). */
data class DisclosureFetchFailure(
    val windowFrom: LocalDate,
    val windowTo: LocalDate,
    val page: Int,
    val reason: String,
)

/** [failures]는 첫 실패 하나다. 실패하면 거기서 멈추므로 그 뒤 기간은 받지 않았다. */
data class DisclosureFetchStats(
    val calls: Int,
    val windowsPlanned: Int,
    val windowsFetched: Int,
    val failures: List<DisclosureFetchFailure>,
)

class DisclosureHistoryUnavailable : IllegalStateException("DART is not configured (DART_API_KEY)")

/** 시장 전체 과거 공시(ADR-0034 1단계). 운영에서는 DART `list.json`이다. */
interface DisclosureHistorySource {
    val enabled: Boolean

    /** [from]..[to]를 오래된 기간부터 받아 쪽마다 [onPage]에 넘긴다. */
    fun fetch(
        from: LocalDate,
        to: LocalDate,
        onPage: (List<DisclosureListing>) -> Unit,
    ): DisclosureFetchStats
}

/** 공시 종류로 나뉜 공시 한 건. 2단계 채점이 다시 받지 않고 읽는다. [kindRuleVersion]은 나눌 때 쓴 이름 목록의 버전이다. */
data class ClassifiedDisclosure(
    val rceptNo: String,
    val symbol: Symbol?,
    val exchange: Exchange?,
    val corpName: String,
    val reportName: String,
    val receivedOn: LocalDate,
    val kind: DisclosureSignalKind,
    val kindRuleVersion: String,
    val fetchedAt: Instant,
)

/** 접수 번호가 같으면 덮어쓴다. 다시 받아도 한 줄이다. */
interface ClassifiedDisclosureStore {
    fun upsert(disclosures: List<ClassifiedDisclosure>)

    /** 이름 목록 버전이 [kindRuleVersion]이고 접수일이 [from]..[to]인 것. 2단계 채점이 읽는다. */
    fun read(
        kindRuleVersion: String,
        from: LocalDate,
        to: LocalDate,
    ): List<ClassifiedDisclosure>
}

/** fake 프로필과 DART 키가 없을 때 쓴다. */
object DisabledDisclosureHistory : DisclosureHistorySource {
    override val enabled: Boolean = false

    override fun fetch(
        from: LocalDate,
        to: LocalDate,
        onPage: (List<DisclosureListing>) -> Unit,
    ): DisclosureFetchStats = throw DisclosureHistoryUnavailable()
}
