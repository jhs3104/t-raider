package com.traid

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication

@SpringBootApplication
@ConfigurationPropertiesScan
class TraidApplication

fun main(args: Array<String>) {
    runApplication<TraidApplication>(*args)
}
