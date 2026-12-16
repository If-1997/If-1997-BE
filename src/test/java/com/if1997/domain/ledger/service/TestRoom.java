package com.if1997.domain.ledger.service;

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

/** 자리 번호를 마음대로 정할 수 있는 테스트용 방. */
public class TestRoom implements RoomContext {

	static final String ROOM_ID = "room-1";

	private final ReentrantLock lock = new ReentrantLock();
	private final List<Seat> seats = new ArrayList<>();
	private Instant lastActivity;

	public static TestRoom withSeats(int... seatNumbers) {
		TestRoom room = new TestRoom();
		for (int seat : seatNumbers) {
			room.seats.add(new Seat(seat, principal(seat), "손님" + seat, Instant.EPOCH));
		}
		return room;
	}

	public static Principal principal(int seat) {
		return new Principal(PrincipalType.GUEST, "guest-" + seat, "손님" + seat);
	}

	public Instant lastActivity() {
		return lastActivity;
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
		this.lastActivity = now;
	}
}
