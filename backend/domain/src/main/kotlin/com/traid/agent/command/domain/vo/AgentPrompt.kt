package com.traid.agent.command.domain.vo

import com.traid.common.CanonicalJson
import com.traid.common.sha256Hex

/** user 메시지에는 데이터(JSON)만 들어간다. */
data class AgentPrompt(
    val version: String,
    val system: String,
    val schema: OutputSchema,
) {
    /** 기록에 남은 버전의 내용은 바꾸지 않으므로 테스트가 이 해시를 고정한다(ADR-0021 3절). */
    val fingerprint: String get() = sha256Hex(system + "\n" + CanonicalJson.write(schema.format()))
}
