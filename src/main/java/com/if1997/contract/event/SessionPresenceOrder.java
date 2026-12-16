package com.if1997.contract.event;

/**
 * SessionPresenceListener 구현이 붙일 @Order 값 (F12-2). 방(3)이 먼저 Seat.connected를 바꾸고,
 * 그다음 게임 루프(4)가 그 바뀐 값으로 "접속 중인 사람이 모두 준비했는지"를 다시 판단한다.
 * 게이트웨이(2)의 SessionPresenceTracker가 ObjectProvider.orderedStream()으로 자동 정렬해 부르므로,
 * 각 구현체는 이 상수로 @Order만 붙이면 된다.
 */
public final class SessionPresenceOrder {

	public static final int ROOM = 100;
	public static final int GAME_LOOP = 200;

	private SessionPresenceOrder() {
	}
}
