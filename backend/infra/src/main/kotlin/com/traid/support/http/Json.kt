package com.traid.support.http

import tools.jackson.databind.JsonNode

/** 필드가 없거나 null이거나 공백이면 null, 아니면 문자열 그대로. */
fun JsonNode.text(name: String): String? =
    path(name)
        .takeIf { !it.isNull && !it.isMissingNode }
        ?.asString()
        ?.takeIf { it.isNotBlank() }

/** 필드가 없으면 빈 문자열, 있으면 앞뒤 공백을 뗀 문자열. */
fun JsonNode.trimmedText(name: String): String = path(name).asString("").trim()
