package com.if1997.domain.result.persistence;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.contract.model.Seat;
import com.if1997.contract.room.RoomContext;

/** mode를 마음대로 정할 수 있는 테스트용 방 (중단+MULTI, 중단+SINGLE을 가르는 분기를 확인하려고). */
class TestRoom implements RoomContext {

	static final String ROOM_ID = "room-1";

	private final ReentrantLock lock = new ReentrantLock();
	private final List<Seat> seats = new ArrayList<>();
	private final GameMode mode;

	private TestRoom(GameMode mode) {
		this.mode = mode;
	}

	static TestRoom withSeats(GameMode mode, int... seatNumbers) {
		TestRoom room = new TestRoom(mode);
		for (int seat : seatNumbers) {
			room.seats.add(new Seat(seat, principal(seat), "손님" + seat, Instant.EPOCH));
		}
		return room;
	}

	static Principal principal(int seat) {
		return new Principal(PrincipalType.GUEST, "guest-" + seat, "손님" + seat);
	}

	boolean isLockedByCurrentThread() {
		return lock.isHeldByCurrentThread();
	}

	@Override
	public String roomId() {
		return ROOM_ID;
	}

	@Override
	public GameMode mode() {
		return mode;
	}

	@Override
	public List<Seat> seats() {
		return List.copyOf(seats);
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

	@Override
	public void recordActivity(Instant now) {
	}
}
