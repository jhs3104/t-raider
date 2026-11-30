package com.traid.judgment.infra.adapter

import com.traid.judgment.command.application.DecisionModel
import com.traid.judgment.infra.client.OllamaDecisionModel
import com.traid.judgment.infra.client.SystemOneDecisionModel
import com.traid.support.config.TraidProperties
import com.traid.support.ollama.LocalLlmGate
import java.math.BigDecimal
import java.time.Duration

/**
 * traid.judgment.models 항목마다 모델을 하나씩 만든다. 한도와 기준값은 모델 ID로 키를 맞춘다.
 * models는 설정 순서(jev, kev, laya, ollama)를 지킨다. aliases는 설정 키 → 모델 ID ("ollama" → "ollama:qwen3:8b").
 */
class DecisionModelRegistry(
    val models: List<DecisionModel>,
    val limits: Map<String, Int> = emptyMap(),
    val thresholds: Map<String, BigDecimal> = emptyMap(),
    val aliases: Map<String, String> = emptyMap(),
) {
    /**
     * 화면과 통계가 기준으로 삼는 주 판정 모델. 설정한 모델(ID 또는 설정 키)이 켜져 있으면 그대로 쓰고,
     * 꺼져 있으면 설정 순서에서 처음 켜진 모델을 쓴다. 켜진 모델이 하나도 없으면 설정값을 그대로 돌려준다.
     */
    fun primaryModelId(configured: String): String {
        val id = aliases[configured] ?: configured
        if (models.any { it.modelId == id && it.enabled }) return id
        return models.firstOrNull { it.enabled }?.modelId ?: id
    }

    companion object {
        fun from(
            props: TraidProperties,
            systemOneTimeout: Duration = SystemOneDecisionModel.DEFAULT_TIMEOUT,
            /** 로컬 LLM 판정이 지나는 문(ADR-0021 12절). */
            gate: LocalLlmGate = LocalLlmGate(),
        ): DecisionModelRegistry {
            val models = mutableListOf<DecisionModel>()
            val limits = linkedMapOf<String, Int>()
            val thresholds = linkedMapOf<String, BigDecimal>()
            val aliases = linkedMapOf<String, String>()
            for ((key, entry) in props.judgment.models) {
                val model =
                    when (entry.type) {
                        "systemone" -> SystemOneDecisionModel(key, entry.baseUrl, entry.apiKey, systemOneTimeout, entry.model)
                        "ollama" ->
                            OllamaDecisionModel(
                                entry.baseUrl.ifBlank { props.ollama.baseUrl },
                                props.ollama.model,
                                gate = gate,
                            )
                        else -> throw IllegalArgumentException("unknown model type '${entry.type}' for '$key'")
                    }
                models += model
                limits[model.modelId] = entry.monthlyCallLimit
                entry.threshold?.let { thresholds[model.modelId] = it }
                aliases[key] = model.modelId
            }
            return DecisionModelRegistry(models, limits, thresholds, aliases)
        }
    }
}
