package com.traid.support.http

import tools.jackson.databind.JsonNode

fun JsonNode.text(name: String): String? =
    path(name)
        .takeIf { !it.isNull && !it.isMissingNode }
        ?.asString()
        ?.takeIf { it.isNotBlank() }

fun JsonNode.trimmedText(name: String): String = path(name).asString("").trim()
