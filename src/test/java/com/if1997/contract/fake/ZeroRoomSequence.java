package com.if1997.contract.fake;

import com.if1997.contract.event.RoomSequence;

/** 모듈 2 게이트웨이의 가짜 구현. 이벤트를 보내지 않으므로 마지막 번호는 늘 0이다. 테스트에서 직접 만들어 쓴다. */
public class ZeroRoomSequence implements RoomSequence {

	@Override
	public long lastSeq(String roomId) {
		return 0;
	}
}
