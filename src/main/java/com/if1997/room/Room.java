package com.if1997.room;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import com.if1997.contract.RoomContext;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.Seat;

/**
 * 진행 중인 방. 서버 메모리에만 둔다 (PRD "게임 중 메모리 상태").
 * 바뀌는 필드(hostSeat, seats, status, lastActivityAt)는 방 락(F3-5) 안에서만 읽고 바꾼다.
 */
public class Room implements RoomContext {

	static final int HOST_SEAT_OF_CREATOR = 0;

	private final String roomId;
	private final String inviteCode;
	private final GameMode mode;
	private final List<Seat> seats = new ArrayList<>();
	private final ReentrantLock lock = new ReentrantLock();
	private int hostSeat;
	private RoomStatus status;
	private Instant lastActivityAt;

	private Room(String roomId, String inviteCode, GameMode mode, Instant createdAt) {
		this.roomId = roomId;
		this.inviteCode = inviteCode;
		this.mode = mode;
		this.status = RoomStatus.LOBBY;
		this.lastActivityAt = createdAt;
	}

	/** 만든 사람을 0번 자리에 앉히고 방장으로 정한 새 방. 혼자 하기면 inviteCode는 null이다. */
	public static Room create(String roomId, String inviteCode, GameMode mode, Principal creator, Instant now) {
		Room room = new Room(roomId, inviteCode, mode, now);
		room.seats.add(new Seat(HOST_SEAT_OF_CREATOR, creator, creator.nickname(), now));
		room.hostSeat = HOST_SEAT_OF_CREATOR;
		return room;
	}

	/**
	 * 같은 방의 상태 변경을 한 번에 하나씩만 실행한다 (F3-5).
	 * 락은 재진입할 수 있으므로, 락 안에서 다시 withLock을 불러도 멈추지 않는다.
	 */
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
	public String roomId() {
		return roomId;
	}

	/** 혼자 하기 방이면 null. */
	public String inviteCode() {
		return inviteCode;
	}

	@Override
	public GameMode mode() {
		return mode;
	}

	/** 락 밖에서 읽으면 다른 요청이 바꾸는 중인 목록을 볼 수 있으므로 withLock 안에서 읽는다. */
	@Override
	public List<Seat> seats() {
		return Collections.unmodifiableList(seats);
	}

	public int hostSeat() {
		return hostSeat;
	}

	public RoomStatus status() {
		return status;
	}

	public Instant lastActivityAt() {
		return lastActivityAt;
	}
}
