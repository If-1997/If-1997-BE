package com.example.If_1997_BE.common.error;

import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

	@ExceptionHandler(ApiException.class)
	public ResponseEntity<ErrorResponse> handleApiException(ApiException e) {
		ErrorCode errorCode = e.errorCode();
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
