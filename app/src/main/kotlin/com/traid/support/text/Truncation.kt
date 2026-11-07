package com.traid.support.text

/** 서로게이트 쌍을 자르지 않고 최대 max개의 UTF-16 단위로 줄인다(코드 포인트 수가 아니다). */
fun String.takeUtf16Safe(max: Int): String {
    if (length <= max) return this
    val end = if (Character.isHighSurrogate(this[max - 1])) max - 1 else max
    return substring(0, end)
}
