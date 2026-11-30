package com.traid.judgment.api.controller

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.api.dto.ChartJudgmentCreatedDto
import com.traid.judgment.api.dto.ChartJudgmentDto
import com.traid.judgment.api.dto.ChartJudgmentsDto
import com.traid.judgment.command.application.ChartJudgeResult
import com.traid.judgment.command.application.JudgeChartUseCase
import com.traid.judgment.query.ChartJudgmentQuery
import com.traid.judgment.query.ChartJudgmentView
import com.traid.support.web.error.ApiStatusException
import com.traid.support.web.error.BadRequestException
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 차트 판정(AI 의견). 계산한 선은 사실이고 이 판정은 그것을 모델이 해석한 의견이다. */
@RestController
class ChartJudgmentController(
    private val service: JudgeChartUseCase,
    private val query: ChartJudgmentQuery,
) {
    @GetMapping("/api/instruments/{symbol}/chart-judgments")
    fun list(
        @PathVariable symbol: String,
        @RequestParam(defaultValue = "10") limit: Int,
    ): ChartJudgmentsDto {
        val sym = parseSymbol(symbol)
        return ChartJudgmentsDto(
            service.enabled,
            service.modelId.takeIf { service.enabled },
            query.forSymbol(sym, limit.coerceIn(1, MAX_LIMIT)).map { it.toDto() },
        )
    }

    /** 동기로 판정한다(모델 호출은 최대 약 60초). 같은 기준 봉을 이미 판정했으면 그 기록을 돌려주고 created=false다. */
    @PostMapping("/api/instruments/{symbol}/chart-judgments")
    fun judge(
        @PathVariable symbol: String,
    ): ChartJudgmentCreatedDto {
        val sym = parseSymbol(symbol)
        return when (val r = service.judge(sym, Market.inferFrom(sym.value))) {
            is ChartJudgeResult.Created -> ChartJudgmentCreatedDto(true, view(r.id, sym).toDto())
            is ChartJudgeResult.AlreadyJudged -> ChartJudgmentCreatedDto(false, view(r.id, sym).toDto())
            ChartJudgeResult.Disabled ->
                throw ApiStatusException(HttpStatus.SERVICE_UNAVAILABLE, "차트 판정 모델이 설정되지 않았습니다 (OLLAMA_BASE_URL, OLLAMA_MODEL)")
            ChartJudgeResult.NoData -> throw ApiStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "판정할 만큼 일봉이 없습니다")
            is ChartJudgeResult.Unreachable -> throw ApiStatusException(HttpStatus.BAD_GATEWAY, "차트 판정 모델에 연결하지 못했습니다")
            is ChartJudgeResult.Invalid -> throw ApiStatusException(HttpStatus.BAD_GATEWAY, "모델 출력이 형식에 맞지 않아 버렸습니다")
        }
    }

    private fun view(
        id: java.util.UUID,
        sym: Symbol,
    ): ChartJudgmentView = query.forSymbol(sym, VIEW_LOOKUP).first { it.id == id }

    private fun ChartJudgmentView.toDto() =
        ChartJudgmentDto(
            id.toString(),
            symbol.value,
            exchange,
            asOfBar,
            modelId,
            promptVersion,
            direction,
            directionLabel,
            probability,
            withheld,
            reasons,
            keyLevel,
            judgedAt,
        )

    private fun parseSymbol(raw: String): Symbol =
        try {
            Symbol(raw.trim())
        } catch (_: IllegalArgumentException) {
            throw BadRequestException("종목 코드가 올바르지 않습니다")
        }

    private companion object {
        const val MAX_LIMIT = 50
        const val VIEW_LOOKUP = 50
    }
}
