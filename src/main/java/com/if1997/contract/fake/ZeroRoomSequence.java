package com.if1997.contract.fake;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.if1997.contract.RoomSequence;

/** 모듈 2 게이트웨이의 가짜 구현. 이벤트를 보내지 않으므로 마지막 번호는 늘 0이다. */
@Component
@Profile("fake")
public class ZeroRoomSequence implements RoomSequence {

	@Override
	public long lastSeq(String roomId) {
		return 0;
	}
}
