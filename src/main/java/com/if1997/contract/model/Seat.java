package com.if1997.contract.model;

import java.time.Instant;
import java.util.UUID;

/**
 * 방 안의 자리. 사람이 아니라 자리 번호로 식별해야 재접속이 쉽다 (PRD "게임 중 메모리 상태").
 * 접속과 대기실 준비 상태는 방 락 안에서만 바꾼다.
 */
public class Seat {

	private final int seat;
	private final Principal principal;
	private final String nickname;
	private final Instant joinedAt;
	private boolean connected;
	private boolean lobbyReady;
	private String readyRequestId = UUID.randomUUID().toString();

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
		if (!connected) {
			lobbyReady = false;
			readyRequestId = UUID.randomUUID().toString();
		}
	}

	public boolean lobbyReady() {
		return lobbyReady;
	}

	public String readyRequestId() {
		return readyRequestId;
	}

	/** 방 락 안에서만 호출한다. 취소 뒤 이전 완료 요청이 재전송돼도 되돌리지 않는다. */
	public boolean setLobbyReady(String requestId, boolean ready) {
		if (!readyRequestId.equals(requestId)) {
			return false;
		}
		// 다음 명령 하나만 허용해 재전송 이력을 무제한 보관하지 않는다.
		readyRequestId = UUID.randomUUID().toString();
		lobbyReady = ready;
		return true;
	}
}
