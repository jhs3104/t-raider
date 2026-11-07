package com.traid.common

import java.security.MessageDigest

/** 문자열(UTF-8)의 SHA-256을 소문자 16진수 64자로 낸다. */
fun sha256Hex(text: String): String =
    MessageDigest
        .getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
