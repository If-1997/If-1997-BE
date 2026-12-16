package com.if1997.domain.game.service;

import java.util.Optional;

import org.springframework.stereotype.Service;

import com.if1997.contract.game.PlayerActivityView;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.room.RoomAccess;

@Service
final class PlayerActivityQuery implements PlayerActivityView {
	private final RoomAccess rooms;
	private final GameRegistry games;

	PlayerActivityQuery(RoomAccess rooms, GameRegistry games) {
		this.rooms = rooms;
		this.games = games;
	}

	@Override
	public boolean hasAssignment(Principal principal) {
		return rooms.roomIdOfMember(principal.identityKey()).isPresent();
	}

	@Override
	public Optional<Activity> current(Principal principal, GameMode mode) {
		return rooms.roomIdOfMember(principal.identityKey(), mode).flatMap(rooms::findById)
				.flatMap(room -> room.withLock(() -> {
					if (room.isClosed() || room.isFinished() || room.seatOf(principal).isEmpty()) return Optional.empty();
					String gameId = room.isPlaying() ? games.gameIdOfRoom(room.roomId()).orElse(null) : null;
					return Optional.of(new Activity(room.roomId(), gameId, room.mode()));
				}));
	}
}
