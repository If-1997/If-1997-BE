package com.if1997.domain.room.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.Seat;
import com.if1997.contract.room.RoomAccess;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

/**
 * 진행 중인 방. 서버 메모리에만 둔다 (PRD "게임 중 메모리 상태").
 * 바뀌는 필드(hostSeat, seats, status, lastActivityAt, closed)는 방 락(F3-5) 안에서만 바꾼다.
 * 읽기 접근자는 스스로 락을 잡으므로 락 밖에서 불러도 안전하다. 다만 읽은 값으로 판단해서 바꾸는 일은
 * 하나의 withLock으로 묶어야 한다.
 */
public class Room implements RoomAccess.View {

	static final int HOST_SEAT_OF_CREATOR = 0;
	/** 방장을 포함한 한 방의 최대 인원 (F3-2). 게임 규칙이라 설정값으로 빼지 않는다. */
	public static final int MAX_SEATS = 10;
	private int maxPlayers;
	static final String NICKNAME_NUMBER_PREFIX = "#";

	private final String roomId;
	private final String inviteCode;
	private final GameMode mode;
	private final List<Seat> seats = new ArrayList<>();
	private final ReentrantLock lock = new ReentrantLock();
	private int hostSeat;
	private RoomStatus status;
	private Instant lastActivityAt;
	private Instant finishedAt;
	private boolean closed;

	private Room(String roomId, String inviteCode, GameMode mode, Instant createdAt) {
		this.roomId = roomId;
		this.inviteCode = inviteCode;
		this.mode = mode;
		this.status = RoomStatus.LOBBY;
		this.lastActivityAt = createdAt;
	}

	/** 만든 사람을 0번 자리에 앉히고 방장으로 정한 새 방. 혼자 하기면 inviteCode는 null이다. */
	public static Room create(String roomId, String inviteCode, GameMode mode, Principal creator, Instant now,
			int maxPlayers) {
		Room room = new Room(roomId, inviteCode, mode, now);
		room.maxPlayers = mode == GameMode.MULTI ? checkedCapacity(maxPlayers) : 1;
		Seat host = new Seat(HOST_SEAT_OF_CREATOR, creator, creator.nickname(), now);
		host.markConnected(mode == GameMode.SINGLE);
		room.seats.add(host);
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

	/** 이 사람이 앉은 자리. 회원과 손님은 id가 같아도 다른 사람으로 본다. */
	public Optional<Seat> seatOf(Principal principal) {
		String identityKey = principal.identityKey();
		return withLock(() -> seats.stream()
				.filter(seat -> seat.principal().identityKey().equals(identityKey))
				.findFirst());
	}

	/**
	 * 대기실에 들어온 사람을 비어 있는 가장 작은 자리 번호에 앉힌다 (F3-2).
	 * 정리된 방이면 ROOM_NOT_FOUND, 시작한 방이면 GAME_ALREADY_STARTED, 정원이 찼으면 ROOM_FULL.
	 */
	Seat addSeat(Principal principal, Instant now) {
		requireLocked();
		if (closed) {
			throw new ApiException(ErrorCode.ROOM_NOT_FOUND);
		}
		if (status != RoomStatus.LOBBY) {
			throw new ApiException(ErrorCode.GAME_ALREADY_STARTED);
		}
		if (seats.size() >= maxPlayers) {
			throw new ApiException(ErrorCode.ROOM_FULL);
		}
		Seat seat = new Seat(lowestEmptySeat(), principal, uniqueNickname(principal.nickname()), now);
		seat.markConnected(false);
		seats.add(seat);
		seats.sort(Comparator.comparingInt(Seat::seat));
		lastActivityAt = now;
		return seat;
	}

	/** 자리를 비운다. 방장이 나간 경우의 이어받기는 하지 않는다. */
	void removeSeat(Seat seat, Instant now) {
		requireLocked();
		if (!seats.remove(seat)) {
			throw new IllegalArgumentException("이 방에 없는 자리입니다: " + seat.seat());
		}
		lastActivityAt = now;
	}

	/**
	 * 남은 사람 중 가장 먼저 들어온 사람에게 방장을 넘긴다 (F3-3). 들어온 시각이 같으면 자리 번호가 작은 사람.
	 * 남은 사람이 없으면 넘기지 않고 비어 있는 값을 돌려준다.
	 */
	OptionalInt passHostToEarliest() {
		requireLocked();
		Optional<Seat> next = seats.stream()
				.min(Comparator.comparing(Seat::joinedAt).thenComparingInt(Seat::seat));
		if (next.isEmpty()) {
			return OptionalInt.empty();
		}
		hostSeat = next.get().seat();
		return OptionalInt.of(hostSeat);
	}

	/** 게임이 시작된 방으로 표시한다. 게임 시작(F4-1)이 RoomService.markPlaying으로 부른다. */
	void markPlaying() {
		requireLocked();
		status = RoomStatus.PLAYING;
	}

	/** 게임이 끝난 방으로 표시한다 (F4-2). 멀티는 이 표시 직후 방을 닫는다. */
	void markFinished(Instant now) {
		requireLocked();
		status = RoomStatus.FINISHED;
		finishedAt = now;
	}

	/** 플레이어가 입력한 시각을 남긴다. 혼자 하기 방치 정리(F3-4)의 기준이다. withLock 밖에서 부르면 실패한다. */
	@Override
	public void recordActivity(Instant now) {
		requireLocked();
		lastActivityAt = now;
	}

	/**
	 * 정리된 방으로 표시한다 (F3-4). 한 번 닫히면 다시 열리지 않는다.
	 * 레지스트리에서 지우기 전에 락을 기다리던 요청이 이 방을 들고 있을 수 있어서,
	 * 그런 요청이 지워진 방에 자리를 만들지 않도록 표시를 남긴다.
	 */
	void close() {
		requireLocked();
		closed = true;
	}

	boolean hasExpiredResult(Instant now, Duration retention) {
		requireLocked();
		return finishedAt != null && !finishedAt.plus(retention).isAfter(now);
	}

	/** 혼자 하기이고 마지막 입력 뒤로 idleTimeout 이상 지났는지. 락 안에서 불러야 판단과 정리가 어긋나지 않는다. */
	boolean isIdleSingle(Instant now, Duration idleTimeout) {
		requireLocked();
		return mode == GameMode.SINGLE && !lastActivityAt.plus(idleTimeout).isAfter(now);
	}

	public int maxPlayers() {
		return withLock(() -> maxPlayers);
	}

	static int checkedCapacity(Integer value) {
		if (value == null || value < 2 || value > MAX_SEATS) {
			throw new ApiException(ErrorCode.INVALID_REQUEST, "정원은 2~10명 중 선택해 주세요.");
		}
		return value;
	}

	boolean resize(int capacity) {
		requireLocked();
		checkedCapacity(capacity);
		if (capacity < seats.size()) {
			throw new ApiException(ErrorCode.INVALID_REQUEST, "현재 참가자 수보다 정원을 줄일 수 없습니다.");
		}
		boolean changed = maxPlayers != capacity;
		maxPlayers = capacity;
		return changed;
	}

	private int lowestEmptySeat() {
		Set<Integer> taken = seats.stream().map(Seat::seat).collect(Collectors.toSet());
		for (int seat = 0; seat < maxPlayers; seat++) {
			if (!taken.contains(seat)) {
				return seat;
			}
		}
		throw new IllegalStateException("빈자리가 없습니다.");
	}

	/**
	 * 방 안에서 겹치지 않는 닉네임. 겹치면 "손님#2", "손님#3"처럼 지금 방에 없는 가장 작은 번호를 붙인다.
	 * 번호 없는 원래 이름을 1번으로 보므로, 원래 이름이 비어 있으면 그대로 쓴다.
	 */
	private String uniqueNickname(String nickname) {
		Set<String> taken = seats.stream().map(Seat::nickname).collect(Collectors.toSet());
		if (!taken.contains(nickname)) {
			return nickname;
		}
		for (int number = 2; ; number++) {
			String candidate = nickname + NICKNAME_NUMBER_PREFIX + number;
			if (!taken.contains(candidate)) {
				return candidate;
			}
		}
	}

	private void requireLocked() {
		if (!lock.isHeldByCurrentThread()) {
			throw new IllegalStateException("방 상태는 withLock 안에서만 바꿀 수 있습니다.");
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

	/** 락 안에서 찍은 복사본. 받은 뒤에 방이 바뀌어도 이 목록은 바뀌지 않는다. */
	@Override
	public List<Seat> seats() {
		return withLock(() -> List.copyOf(seats));
	}

	public int hostSeat() {
		return withLock(() -> hostSeat);
	}

	public RoomStatus status() {
		return withLock(() -> status);
	}

	public Instant lastActivityAt() {
		return withLock(() -> lastActivityAt);
	}

	public boolean isClosed() {
		return withLock(() -> closed);
	}

	@Override
	public boolean isLobby() {
		return status() == RoomStatus.LOBBY;
	}

	@Override
	public boolean isPlaying() {
		return status() == RoomStatus.PLAYING;
	}

	@Override
	public boolean isFinished() {
		return status() == RoomStatus.FINISHED;
	}
}
