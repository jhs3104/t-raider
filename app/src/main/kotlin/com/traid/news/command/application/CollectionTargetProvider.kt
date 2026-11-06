package com.traid.news.command.application

import com.traid.news.command.domain.CollectionTarget

fun interface CollectionTargetProvider {
    fun targets(): List<CollectionTarget>
}
