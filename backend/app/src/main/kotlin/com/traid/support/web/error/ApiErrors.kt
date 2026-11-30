package com.traid.support.web.error

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

class BadRequestException(
    message: String,
) : RuntimeException(message)

class ApiStatusException(
    val status: HttpStatus,
    message: String,
) : RuntimeException(message)

class NotFoundException(
    message: String,
) : RuntimeException(message)

@RestControllerAdvice(basePackages = ["com.traid"])
class ApiErrors {
    @ExceptionHandler(BadRequestException::class)
    fun badRequest(e: BadRequestException) = error(HttpStatus.BAD_REQUEST, e.message.orEmpty())

    @ExceptionHandler(NotFoundException::class)
    fun notFound(e: NotFoundException) = error(HttpStatus.NOT_FOUND, e.message.orEmpty())

    @ExceptionHandler(ApiStatusException::class)
    fun status(e: ApiStatusException) = error(e.status, e.message.orEmpty())

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun unreadable() = error(HttpStatus.BAD_REQUEST, "요청 본문을 읽을 수 없습니다")

    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    fun mismatch(e: MethodArgumentTypeMismatchException) = error(HttpStatus.BAD_REQUEST, "'${e.name}' 값이 올바르지 않습니다")

    @ExceptionHandler(MissingServletRequestParameterException::class)
    fun missing(e: MissingServletRequestParameterException) = error(HttpStatus.BAD_REQUEST, "'${e.parameterName}' 값이 필요합니다")

    private fun error(
        status: HttpStatus,
        message: String,
    ) = ResponseEntity.status(status).body(ErrorDto(message))
}

data class ErrorDto(
    val error: String,
)
