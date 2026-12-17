package com.if1997.global.exception;

import org.springframework.http.HttpStatus;

/** PRD "오류 코드" 표. 응답은 { code, message } 모양이다. */
public enum ErrorCode {
	NICKNAME_TAKEN(HttpStatus.CONFLICT, "이미 사용 중인 닉네임입니다."),
	NICKNAME_COOLDOWN(HttpStatus.CONFLICT, "닉네임은 변경 후 7일이 지나면 다시 변경할 수 있습니다."),
	ACCOUNT_CONFLICT(HttpStatus.CONFLICT, "연결 상태가 달라졌습니다. 다시 확인해 주세요."),
	LAST_PROVIDER(HttpStatus.CONFLICT, "로그인 수단을 하나 이상 유지해야 합니다."),
	ACCOUNT_IN_ROOM(HttpStatus.CONFLICT, "대기실이나 게임을 나간 뒤 다시 시도해 주세요."),
	ACCOUNT_RESULT_PENDING(HttpStatus.CONFLICT, "게임 결과를 저장 중입니다. 잠시 후 다시 확인해 주세요."),
	ACCOUNT_OVERLAP(HttpStatus.CONFLICT, "같은 판에 참가한 두 회원은 통합할 수 없습니다."),
	ACCOUNT_VERIFICATION_FAILED(HttpStatus.FORBIDDEN, "연결할 계정을 다시 인증해 주세요."),
	SPEED_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "이 판의 배속 변경 요청 한도를 초과했습니다."),
	NICKNAME_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "닉네임 조회가 많습니다. 잠시 후 다시 시도해 주세요."),
	LOGIN_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "로그인 시도가 많습니다. 잠시 후 다시 시도해 주세요."),
	LOGIN_CAPACITY(HttpStatus.SERVICE_UNAVAILABLE, "접속자가 많습니다. 잠시 후 다시 시도해 주세요."),
	SOCIAL_LOGIN_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "소셜 로그인을 처리할 수 없습니다."),
	INVALID_REQUEST(HttpStatus.BAD_REQUEST, "요청 값이 없거나 형식이 잘못되었습니다."),
	UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "로그인 정보가 없거나 만료되었습니다."),
	ALREADY_IN_ROOM(HttpStatus.CONFLICT, "이미 다른 방에 있습니다."),
	ROOM_NOT_FOUND(HttpStatus.NOT_FOUND, "방을 찾을 수 없습니다."),
	ROOM_FULL(HttpStatus.CONFLICT, "방이 가득 찼습니다."),
	NOT_IN_ROOM(HttpStatus.CONFLICT, "이 방의 참가자가 아닙니다."),
	GAME_START_FAILED(HttpStatus.SERVICE_UNAVAILABLE, "게임을 준비하지 못했습니다. 다시 시작해 주세요."),
	GAME_ALREADY_STARTED(HttpStatus.CONFLICT, "이미 게임이 시작된 방입니다."),
	NOT_HOST(HttpStatus.FORBIDDEN, "방장만 할 수 있습니다."),
	PLAYERS_NOT_READY(HttpStatus.CONFLICT, "방장을 포함해 모두 준비해야 시작할 수 있습니다."),
	NOT_ENOUGH_PLAYERS(HttpStatus.CONFLICT, "같이 하기는 2명 이상이어야 시작할 수 있습니다."),
	GAME_NOT_FOUND(HttpStatus.NOT_FOUND, "게임을 찾을 수 없습니다."),
	NOT_IN_GAME(HttpStatus.FORBIDDEN, "이 게임의 참가자가 아닙니다."),
	LOGIN_REQUIRED(HttpStatus.FORBIDDEN, "로그인이 필요합니다."),
	PHASE_CLOSED(HttpStatus.CONFLICT, "지금은 주문할 수 없습니다."),
	INSUFFICIENT_CASH(HttpStatus.UNPROCESSABLE_ENTITY, "현금이 부족합니다."),
	INSUFFICIENT_SHARES(HttpStatus.UNPROCESSABLE_ENTITY, "가진 주식이 부족합니다."),
	COMPANY_DEFAULTED(HttpStatus.UNPROCESSABLE_ENTITY, "부도난 회사입니다."),
	NO_EMERGENCY_SELL_LEFT(HttpStatus.UNPROCESSABLE_ENTITY, "긴급 매도를 모두 사용했습니다."),
	CHAT_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "채팅을 너무 빨리 보내고 있습니다.");

	private final HttpStatus status;
	private final String defaultMessage;

	ErrorCode(HttpStatus status, String defaultMessage) {
		this.status = status;
		this.defaultMessage = defaultMessage;
	}

	public HttpStatus status() {
		return status;
	}

	public String defaultMessage() {
		return defaultMessage;
	}
}
