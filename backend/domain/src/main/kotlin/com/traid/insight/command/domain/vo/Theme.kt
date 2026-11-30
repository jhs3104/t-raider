package com.traid.insight.command.domain.vo

import com.traid.common.Symbol

data class Theme(
    val id: String,
    val name: String,
    val keywords: List<String>,
    val symbols: List<Symbol> = emptyList(),
)
