package com.if1997.global.exception;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

@RestControllerAdvice
public class GlobalExceptionHandler {

	private final MeterRegistry registry;

	/** 테스트에서 지표 없이 바로 쓸 때. */
	public GlobalExceptionHandler() {
		this(new SimpleMeterRegistry());
	}

	@Autowired
	public GlobalExceptionHandler(MeterRegistry registry) {
		this.registry = registry;
		// errorCode마다 0으로 미리 등록해 둔다 — 그렇지 않으면 그 코드가 처음 발생한 순간 카운터가
		// 0 없이 1로 바로 생겨서, Prometheus의 increase()가 그 첫 발생을 못 잡는다(AI 리뷰에서 지적됨).
		for (ErrorCode errorCode : ErrorCode.values()) {
			registry.counter("api.errors", "errorCode", errorCode.name());
		}
	}

	/**
	 * API 에러 수를 errorCode 태그로 하나의 카운터에 모은다 (F15-2) — 주문 실패(INSUFFICIENT_CASH 등),
	 * SPEED_LIMIT, LOGIN_CAPACITY를 포함해 ApiException으로 던져지는 모든 ErrorCode가 여기 한 곳에서 잡힌다.
	 */
	@ExceptionHandler(ApiException.class)
	public ResponseEntity<ErrorResponse> handleApiException(ApiException e) {
		ErrorCode errorCode = e.errorCode();
		registry.counter("api.errors", "errorCode", errorCode.name()).increment();
		return ResponseEntity.status(errorCode.status())
				.body(ErrorResponse.of(errorCode, e.getMessage()));
	}

	/** 본문이 없거나, JSON이 깨졌거나, enum에 없는 값이 온 경우. */
	@ExceptionHandler(HttpMessageNotReadableException.class)
	public ResponseEntity<ErrorResponse> handleNotReadable(HttpMessageNotReadableException e) {
		ErrorCode errorCode = ErrorCode.INVALID_REQUEST;
		return ResponseEntity.status(errorCode.status())
				.body(ErrorResponse.of(errorCode, errorCode.defaultMessage()));
	}
}
