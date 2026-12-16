package com.if1997.contract.event;

/** 모듈 2 게이트웨이가 만든다. 이벤트 번호(seq)는 구현이 붙인다. */
public interface RoomBroadcaster {

	void toRoom(String roomId, String type, Object payload);

	void toSeat(String roomId, int seat, String type, Object payload);
}
