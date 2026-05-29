package com.tgfeed.controller

import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

@RestControllerAdvice
class ErrorController {
    @ExceptionHandler(NoSuchElementException::class)
    fun notFound(e: NoSuchElementException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(404).body(mapOf("error" to (e.message ?: "Not found")))

    @ExceptionHandler(Exception::class)
    fun error(e: Exception): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(500).body(mapOf("error" to (e.message ?: "Server error")))
}
