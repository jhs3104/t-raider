package com.traid.support.web.controller

import com.traid.support.web.assembler.OverviewAssembler
import com.traid.support.web.dto.OverviewDto
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class OverviewController(
    private val assembler: OverviewAssembler,
) {
    @GetMapping("/api/overview")
    fun overview(): OverviewDto = assembler.overview()
}
