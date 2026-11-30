package com.traid.news.command.domain.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HtmlTextTest {
    @Test
    fun naverTitleIsCleaned() {
        assertEquals("삼성전자, \"실적\" 개선", HtmlText.clean("<b>삼성전자</b>, &quot;실적&quot; 개선"))
    }

    @Test
    fun numericEntitiesAndWhitespaceAreNormalized() {
        assertEquals("A & B <C> 'D' 'E' F", HtmlText.clean("A &amp; B  &lt;C&gt;\n&#39;D&#39; &apos;E&apos;\t&#70;"))
    }
}
