package com.traid.support.web

import com.traid.common.Market
import com.traid.evaluation.command.application.InvalidLabelException
import com.traid.evaluation.command.application.ModelCheckService
import com.traid.evaluation.query.LabelEntryView
import com.traid.evaluation.query.LabelQueueItemView
import com.traid.evaluation.query.LabelValueView
import com.traid.evaluation.query.ModelCheckGateView
import com.traid.evaluation.query.ModelCheckReportView
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

data class LabelTargetRequest(
    /** 시장 전체 대상이면 null. */
    val symbol: String? = null,
    val market: String? = null,
)

data class PutLabelRequest(
    val articleId: String? = null,
    val target: LabelTargetRequest? = null,
    val label: String? = null,
    val note: String? = null,
)

data class DeleteLabelRequest(
    val articleId: String? = null,
    val target: LabelTargetRequest? = null,
)

/** 판정 모델 확인 관문(ADR-0019). 정답 표시 대기열에는 모델의 답이 없다. */
@RestController
class ModelCheckController(
    private val service: ModelCheckService,
) {
    @GetMapping("/api/model-check/queue")
    fun queue(
        @RequestParam(required = false) market: String?,
        @RequestParam(defaultValue = "10") limit: Int,
    ): List<LabelQueueItemView> {
        val m = market?.takeIf { it.isNotBlank() }?.let { parseMarket(it) }
        return service.nextToLabel(m, checkLimit(limit))
    }

    @PutMapping("/api/model-check/labels")
    fun put(
        @RequestBody request: PutLabelRequest,
    ): LabelEntryView {
        val value =
            LabelValueView.entries.firstOrNull { it.name == request.label }
                ?: throw BadRequestException("label은 POSITIVE, NEGATIVE, NEUTRAL 중 하나여야 합니다")
        if (request.note != null && request.note.trim().length > MAX_NOTE) throw BadRequestException("메모는 ${MAX_NOTE}자까지 쓸 수 있습니다")
        val (symbol, market) = parseTarget(request.target)
        return try {
            service.label(parseArticleId(request.articleId), symbol, market, value, request.note)
        } catch (e: InvalidLabelException) {
            throw BadRequestException(e.message.orEmpty())
        }
    }

    @DeleteMapping("/api/model-check/labels")
    fun delete(
        @RequestBody request: DeleteLabelRequest,
    ) {
        val (symbol, market) = parseTarget(request.target)
        val removed =
            try {
                service.unlabel(parseArticleId(request.articleId), symbol, market)
            } catch (e: InvalidLabelException) {
                throw BadRequestException(e.message.orEmpty())
            }
        if (!removed) throw NotFoundException("그 정답 표시가 없습니다")
    }

    @GetMapping("/api/model-check/labels")
    fun labels(
        @RequestParam(defaultValue = "20") limit: Int,
    ): List<LabelEntryView> = service.recentLabels(checkLimit(limit))

    @GetMapping("/api/model-check/report")
    fun report(): ModelCheckReportView = service.report()

    @GetMapping("/api/model-check/status")
    fun status(): ModelCheckGateView = service.status()

    private fun checkLimit(limit: Int): Int {
        if (limit !in 1..ModelCheckService.MAX_LIMIT) throw BadRequestException("limit은 1~${ModelCheckService.MAX_LIMIT}이어야 합니다")
        return limit
    }

    private fun parseMarket(raw: String): Market =
        Market.entries.firstOrNull { it.name == raw } ?: throw BadRequestException("시장은 KR 또는 US여야 합니다")

    private fun parseArticleId(raw: String?): UUID =
        try {
            UUID.fromString(raw ?: throw BadRequestException("articleId가 필요합니다"))
        } catch (_: IllegalArgumentException) {
            throw BadRequestException("articleId가 올바르지 않습니다")
        }

    private fun parseTarget(target: LabelTargetRequest?): Pair<String?, Market> {
        if (target == null) throw BadRequestException("target이 필요합니다")
        val market = parseMarket(target.market.orEmpty())
        return target.symbol?.trim()?.takeIf { it.isNotEmpty() } to market
    }

    private companion object {
        const val MAX_NOTE = 500
    }
}
