package com.if1997.domain.room.service;

import java.util.List;

import org.springframework.stereotype.Service;

import com.if1997.contract.game.SnapshotPart;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.room.dto.response.RoomSnapshot;
import com.if1997.domain.room.dto.response.RoomSnapshot.Participant;

/**
 * 방·대기실의 SnapshotPart("room", F12-1). RoomContext에는 hostSeat()/status()가 없어서
 * (Room 구체 클래스에만 있음) RoomRegistry로 직접 Room을 찾는다 — ChatService와 같은 이유.
 */
@Service
public class RoomSnapshotPart implements SnapshotPart {

	static final String SNAPSHOT_KEY = "room";

	private final RoomRegistry roomRegistry;

	public RoomSnapshotPart(RoomRegistry roomRegistry) {
		this.roomRegistry = roomRegistry;
	}

	@Override
	public String key() {
		return SNAPSHOT_KEY;
	}

	/** 모든 참가자가 같은 것을 본다 — seat은 쓰지 않는다. */
	@Override
	public Object snapshotFor(String roomId, int seat) {
		Room room = roomRegistry.findById(roomId).orElse(null);
		if (room == null) {
			return null;
		}
		List<Participant> participants = room.seats().stream()
				.map(s -> new Participant(s.seat(), s.nickname(), s.connected(), s.principal().type() == PrincipalType.GUEST))
				.toList();
		return new RoomSnapshot(participants, room.hostSeat(), room.status(), room.mode(), room.inviteCode());
	}
}
