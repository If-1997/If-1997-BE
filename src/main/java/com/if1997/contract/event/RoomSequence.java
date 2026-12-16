package com.if1997.contract.event;

/**
 * 방 전체 이벤트의 마지막 번호(seq). 모듈 2 게이트웨이가 만들고, 모듈 12가 스냅샷에 넣는다.
 * 클라이언트는 스냅샷의 seq보다 작거나 같은 이벤트를 버리므로, 스냅샷을 만들 때의 상태와 같은 시점의 값이어야 한다.
 * 그래서 스냅샷은 방 락(withLock) 안에서 이 값을 읽는다. 방 모듈은 이벤트를 방 락 안에서 보내므로,
 * 락을 쥔 동안에는 번호가 늘지 않는다.
 */
public interface RoomSequence {

	/** 이 방에서 마지막으로 보낸 방 전체 이벤트의 번호. 아직 보낸 것이 없으면 0. */
	long lastSeq(String roomId);
}
