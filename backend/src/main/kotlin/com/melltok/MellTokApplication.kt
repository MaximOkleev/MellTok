package com.melltok

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.context.annotation.Bean
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.web.client.RestTemplate
import org.springframework.http.client.SimpleClientHttpRequestFactory

@EnableScheduling
@SpringBootApplication
class MellTokApplication {
    @Bean
    fun restTemplate(): RestTemplate = RestTemplate(SimpleClientHttpRequestFactory().apply {
        setConnectTimeout(10_000)
        setReadTimeout(900_000)
    })
}

fun main(args: Array<String>) {
    runApplication<MellTokApplication>(*args)
}
