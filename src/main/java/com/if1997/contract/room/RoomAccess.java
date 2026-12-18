package com.if1997.contract.room;

import java.util.Optional;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.Seat;

public interface RoomAccess {
	// 방 상태 전환은 RoomLifecycle에 한정한다.
	interface View extends RoomContext {
		boolean isClosed();
		boolean isLobby();
		boolean isPlaying();
		boolean isFinished();
		int hostSeat();
		Optional<Seat> seatOf(Principal principal);
	}

	Optional<? extends View> findById(String roomId);
	Optional<String> roomIdOfMember(String identityKey, GameMode mode);

	/** 구버전 클라이언트의 단일 방 조회는 함께 하기를 우선한다. */
	default Optional<String> roomIdOfMember(String identityKey) {
		return roomIdOfMember(identityKey, GameMode.MULTI)
				.or(() -> roomIdOfMember(identityKey, GameMode.SINGLE));
	}

	default boolean canSubscribe(String roomId, Principal principal) {
		return findById(roomId).map(room -> room.withLock(() ->
				!room.isClosed() && !room.isFinished() && room.seatOf(principal).isPresent())).orElse(false);
	}

	default Optional<String> recipient(String roomId, int seat) {
		return findById(roomId)
				.flatMap(room -> room.seats().stream().filter(s -> s.seat() == seat).findFirst())
				.map(s -> s.principal().identityKey());
	}
}
