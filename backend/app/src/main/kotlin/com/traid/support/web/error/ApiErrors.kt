package com.traid.support.web.error

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

/** 잘못된 요청. 메시지는 화면에 그대로 보여줄 한국어 문장이다. */
class BadRequestException(
    message: String,
) : RuntimeException(message)

/** 상태 코드를 정해서 돌려주는 오류. 모델이 꺼져 있거나 응답하지 않을 때처럼 요청 자체는 올바른 경우에 쓴다. */
class ApiStatusException(
    val status: HttpStatus,
    message: String,
) : RuntimeException(message)

class NotFoundException(
    message: String,
) : RuntimeException(message)

// 컨트롤러는 영역마다 ui.controller에 있다. 이 앱(com.traid)의 모든 컨트롤러에 건다.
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
