package com.if1997.contract.room;

/**
 * 방이 정리됐다는 알림을 받는다 (F3-4). 게임 루프(모듈 4)가 구현해, 게임 중인 방이 정리되면 타이머를 멈추고 게임을 끝낸다.
 * room 패키지가 game 패키지를 직접 부르지 않도록(game이 room에 기대므로) 이 인터페이스로 거꾸로 알린다.
 * RoomLifecycle가 방 락 안에서, 방을 닫고 레지스트리에서 지운 직후에 부른다.
 */
public interface RoomCloseListener {

	void onRoomClosed(RoomContext room);
}
