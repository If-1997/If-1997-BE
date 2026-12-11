package com.if1997.contract.fake;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.if1997.contract.RoomBroadcaster;

/** 모듈 2 게이트웨이의 가짜 구현. 보낸 이벤트를 목록에 쌓기만 한다. */
@Component
@Profile("fake")
public class RecordingRoomBroadcaster implements RoomBroadcaster {

	/** seat이 null이면 방 전체에 보낸 것이다. */
	public record Sent(String roomId, Integer seat, String type, Object payload) {
	}

	private final List<Sent> sent = new CopyOnWriteArrayList<>();

	@Override
	public void toRoom(String roomId, String type, Object payload) {
		sent.add(new Sent(roomId, null, type, payload));
	}

	@Override
	public void toSeat(String roomId, int seat, String type, Object payload) {
		sent.add(new Sent(roomId, seat, type, payload));
	}

	public List<Sent> sent() {
		return List.copyOf(sent);
	}

	public void clear() {
		sent.clear();
	}
}
