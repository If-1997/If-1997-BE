package com.if1997.contract.fake;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.contract.model.Seat;
import com.if1997.contract.room.RoomContext;

/**
 * 모듈 3 방·대기실의 가짜 구현. 참가자 두 명이 정해진 방이다.
 * 방마다 하나씩 만들어 쓰는 객체라 빈으로 등록하지 않는다. 테스트에서 twoPlayers()로 만든다.
 */
public class FixedRoomContext implements RoomContext {

	public static final String ROOM_ID = "fake-room";

	private final ReentrantLock lock = new ReentrantLock();
	private final List<Seat> seats;
	private Instant lastActivityAt;

	private FixedRoomContext(List<Seat> seats) {
		this.seats = seats;
	}

	public static FixedRoomContext twoPlayers() {
		return new FixedRoomContext(List.of(
				new Seat(0, guest("00000000-0000-0000-0000-000000000001", "손님1"), "손님1", Instant.EPOCH),
				new Seat(1, guest("00000000-0000-0000-0000-000000000002", "손님2"), "손님2", Instant.EPOCH)));
	}

	private static Principal guest(String id, String nickname) {
		return new Principal(PrincipalType.GUEST, id, nickname);
	}

	@Override
	public String roomId() {
		return ROOM_ID;
	}

	@Override
	public GameMode mode() {
		return GameMode.MULTI;
	}

	@Override
	public List<Seat> seats() {
		return seats;
	}

	/** 받은 시각을 남기기만 한다. 부르는 쪽 테스트에서 lastActivityAt()으로 불렀는지 확인한다. */
	@Override
	public void recordActivity(Instant now) {
		if (!lock.isHeldByCurrentThread()) {
			throw new IllegalStateException("recordActivity는 withLock 안에서 불러야 합니다.");
		}
		lastActivityAt = now;
	}

	/** 마지막으로 recordActivity에 받은 시각. 한 번도 안 불렸으면 null. */
	public Instant lastActivityAt() {
		return lastActivityAt;
	}

	@Override
	public <T> T withLock(Supplier<T> action) {
		lock.lock();
		try {
			return action.get();
		} finally {
			lock.unlock();
		}
	}
}
