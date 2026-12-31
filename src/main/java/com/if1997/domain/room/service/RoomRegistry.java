package com.if1997.domain.room.service;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.room.RoomAccess;

/**
 * 진행 중인 방의 메모리 저장소. 서버를 재시작하면 비워진다.
 * "자리 잡기"(assign, reserve)는 putIfAbsent 한 번으로 끝나므로 동시에 와도 하나만 성공한다.
 */
@Component
public class RoomRegistry implements RoomAccess {

	// 결과 조회용으로 남아 있는 방을 제외하고, 수집할 때마다 방 전체를 잠그지 않는다.
	private final Set<String> activeRoomIds = ConcurrentHashMap.newKeySet();
	private final ConcurrentMap<String, Room> roomsById = new ConcurrentHashMap<>();
	private final ConcurrentMap<String, String> roomIdsByInviteCode = new ConcurrentHashMap<>();
	private record Assignment(String memberKey, GameMode mode) {}

	private final ConcurrentMap<Assignment, String> roomIdsByMember = new ConcurrentHashMap<>();

	/** 테스트에서 지표 없이 바로 쓸 때. */
	public RoomRegistry() {
		this(new SimpleMeterRegistry());
	}

	@Autowired
	public RoomRegistry(MeterRegistry registry) {
		registry.gauge("game.rooms.active", activeRoomIds, Set::size);
	}

	public void save(Room room) {
		activeRoomIds.add(room.roomId());
		roomsById.put(room.roomId(), room);
	}

	public Optional<Room> findById(String roomId) {
		return Optional.ofNullable(roomsById.get(roomId));
	}

	public Optional<Room> findByInviteCode(String inviteCode) {
		return Optional.ofNullable(roomIdsByInviteCode.get(inviteCode))
				.map(roomsById::get);
	}

	/** 지금 있는 방들의 복사본. 정리 작업(F3-4)이 훑을 때 쓴다. */
	public List<Room> findAll() {
		return List.copyOf(roomsById.values());
	}

	/**
	 * 방과 그 초대 코드를 지운다 (F3-4). 같은 id에 이 방 객체가 있을 때만 지우므로, 다른 방을 잘못 지우지 않는다.
	 * 사람별 방 배정은 지우지 않으니, 자리에 있던 사람은 부르는 쪽에서 먼저 releaseMember 한다.
	 */
	public void remove(Room room) {
		if (!roomsById.remove(room.roomId(), room)) {
			return;
		}
		deactivate(room);
	}

	/** 정상 종료와 방 삭제 양쪽에서 호출한다. 멀티 결산 조회에는 방 배정과 초대 코드가 필요 없다. */
	void deactivate(Room room) {
		activeRoomIds.remove(room.roomId());
		if (room.inviteCode() != null) {
			roomIdsByInviteCode.remove(room.inviteCode(), room.roomId());
		}
	}

	/** 모드마다 한 방에 배정한다. 같은 모드의 다른 방에 있으면 false. */
	public boolean assignMember(String memberKey, GameMode mode, String roomId) {
		return roomIdsByMember.putIfAbsent(new Assignment(memberKey, mode), roomId) == null;
	}

	/**
	 * 이 사람이 지금 어느 방에 배정돼 있는지. 없으면 empty. 끝난 방은 배정이 풀려 있어 나오지 않는다.
	 * /me가 로비 새로고침(#67)과 이어서 하기(#69)에 쓴다.
	 */
	public Optional<String> roomIdOfMember(String memberKey, GameMode mode) {
		return Optional.ofNullable(roomIdsByMember.get(new Assignment(memberKey, mode)));
	}

	/** 이 사람이 roomId 방에 배정되어 있을 때만 배정을 푼다. */
	public void releaseMember(String memberKey, GameMode mode, String roomId) {
		roomIdsByMember.remove(new Assignment(memberKey, mode), roomId);
	}

	/** 초대 코드를 이 방 것으로 잡는다. 다른 방이 이미 쓰고 있으면 false. */
	public boolean reserveInviteCode(String inviteCode, String roomId) {
		return roomIdsByInviteCode.putIfAbsent(inviteCode, roomId) == null;
	}
}
