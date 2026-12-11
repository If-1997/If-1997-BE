package com.example.If_1997_BE.auth;

/**
 * 요청한 사람. 회원과 손님을 같은 모양으로 다룬다 (PRD "인증, 손님, 권한").
 * id는 회원이면 users.id, 손님이면 guestId(UUID)를 문자열로 담는다.
 */
public record Principal(PrincipalType type, String id, String nickname) {

	/** 회원 id와 손님 id가 겹쳐도 다른 사람으로 구분되는 키. */
	public String identityKey() {
		return type + ":" + id;
	}
}
