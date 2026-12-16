package com.if1997.contract.model;

import java.time.Instant;

/**
 * 방 안의 자리. 사람이 아니라 자리 번호로 식별해야 재접속이 쉽다 (PRD "게임 중 메모리 상태").
 * connected는 방 락 안에서만 바꾼다.
 */
public class Seat {

	private final int seat;
	private final Principal principal;
	private final String nickname;
	private final Instant joinedAt;
	private boolean connected;

	public Seat(int seat, Principal principal, String nickname, Instant joinedAt) {
		this.seat = seat;
		this.principal = principal;
		this.nickname = nickname;
		this.joinedAt = joinedAt;
		this.connected = true;
	}

	public int seat() {
		return seat;
	}

	public Principal principal() {
		return principal;
	}

	public String nickname() {
		return nickname;
	}

	public Instant joinedAt() {
		return joinedAt;
	}

	public boolean connected() {
		return connected;
	}

	/** connected 값을 바꾼다. Room.withLock 안에서만 불러야 한다 (클래스 설명 참고). */
	public void markConnected(boolean connected) {
		this.connected = connected;
	}
}
