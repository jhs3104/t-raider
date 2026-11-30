package com.traid.agent.command.domain.vo

import com.traid.agent.command.domain.service.CanonicalJson
import com.traid.common.sha256Hex

/** 프롬프트 한 벌: system 지시와 출력 스키마. user 메시지에는 데이터(JSON)만 들어간다. */
data class AgentPrompt(
    val version: String,
    val system: String,
    val schema: OutputSchema,
) {
    /** 프롬프트 문자열과 스키마의 해시. 기록에 남은 버전의 내용은 바꾸지 않으므로 테스트가 이 값을 고정한다(ADR-0021 3절). */
    val fingerprint: String get() = sha256Hex(system + "\n" + CanonicalJson.write(schema.format()))
}
