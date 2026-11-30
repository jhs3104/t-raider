package com.traid.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class SymbolTest {
    @Test
    fun symbolRejectsInvalidCharacters() {
        assertEquals("005930", Symbol("005930").value)
        assertEquals("BRK.B", Symbol("BRK.B").value)
        assertThrows(IllegalArgumentException::class.java) { Symbol("삼성") }
        assertThrows(IllegalArgumentException::class.java) { Symbol("") }
    }
}
