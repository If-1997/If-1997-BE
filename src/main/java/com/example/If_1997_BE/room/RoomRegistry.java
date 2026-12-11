package com.example.If_1997_BE.room;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.springframework.stereotype.Component;

/**
 * 진행 중인 방의 메모리 저장소. 서버를 재시작하면 비워진다.
 * "자리 잡기"(assign, reserve)는 putIfAbsent 한 번으로 끝나므로 동시에 와도 하나만 성공한다.
 */
@Component
public class RoomRegistry {

	private final ConcurrentMap<String, Room> roomsById = new ConcurrentHashMap<>();
	private final ConcurrentMap<String, String> roomIdsByInviteCode = new ConcurrentHashMap<>();
	private final ConcurrentMap<String, String> roomIdsByMember = new ConcurrentHashMap<>();

	public void save(Room room) {
		roomsById.put(room.roomId(), room);
	}

	public Optional<Room> findById(String roomId) {
		return Optional.ofNullable(roomsById.get(roomId));
	}

	public Optional<Room> findByInviteCode(String inviteCode) {
		return Optional.ofNullable(roomIdsByInviteCode.get(inviteCode))
				.map(roomsById::get);
	}

	/** 이 사람을 방에 배정한다. 이미 다른 방에 있으면 false. */
	public boolean assignMember(String memberKey, String roomId) {
		return roomIdsByMember.putIfAbsent(memberKey, roomId) == null;
	}

	/** 이 사람이 roomId 방에 배정되어 있을 때만 배정을 푼다. */
	public void releaseMember(String memberKey, String roomId) {
		roomIdsByMember.remove(memberKey, roomId);
	}

	/** 초대 코드를 이 방 것으로 잡는다. 다른 방이 이미 쓰고 있으면 false. */
	public boolean reserveInviteCode(String inviteCode, String roomId) {
		return roomIdsByInviteCode.putIfAbsent(inviteCode, roomId) == null;
	}
}
