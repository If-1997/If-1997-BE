package com.if1997.snapshot;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
import com.if1997.contract.RoomContext;
import com.if1997.contract.RoomSequence;
import com.if1997.contract.SnapshotPart;
import com.if1997.contract.model.Principal;
import com.if1997.game.GameRoomLookup;
import com.if1997.snapshot.dto.GameStateResponse;

/**
 * 새로고침 복구 (모듈 12, F12-1). 3·4·6·8·9·11의 SnapshotPart를 한 방 락 안에서 모아
 * GET /games/{gameId}/state로 돌려준다 — seq·각 모듈 상태가 서로 다른 시점을 보지 않게 하려는 것이다.
 */
@Service
public class GameStateService {

	private final GameRoomLookup gameRoomLookup;
	private final RoomSequence roomSequence;
	private final Clock clock;
	private final Map<String, SnapshotPart> partsByKey;

	public GameStateService(GameRoomLookup gameRoomLookup, RoomSequence roomSequence, Clock clock,
			List<SnapshotPart> parts) {
		this.gameRoomLookup = gameRoomLookup;
		this.roomSequence = roomSequence;
		this.clock = clock;
		this.partsByKey = parts.stream().collect(Collectors.toMap(SnapshotPart::key, Function.identity()));
	}

	/** 게임이 없으면 GAME_NOT_FOUND, 내 자리가 없으면 NOT_IN_GAME. */
	public GameStateResponse stateOf(Principal requester, String gameId) {
		RoomContext room = gameRoomLookup.roomOf(gameId)
				.orElseThrow(() -> new ApiException(ErrorCode.GAME_NOT_FOUND));
		return room.withLock(() -> {
			int seat = seatOf(room, requester);
			String roomId = room.roomId();
			return new GameStateResponse(
					snapshotOf("room", roomId, seat), snapshotOf("loop", roomId, seat),
					snapshotOf("market", roomId, seat), snapshotOf("ledger", roomId, seat),
					snapshotOf("ranking", roomId, seat), snapshotOf("chat", roomId, seat),
					roomSequence.lastSeq(roomId), clock.instant().toEpochMilli());
		});
	}

	private Object snapshotOf(String key, String roomId, int seat) {
		SnapshotPart part = partsByKey.get(key);
		return part == null ? null : part.snapshotFor(roomId, seat);
	}

	private int seatOf(RoomContext room, Principal requester) {
		String requesterKey = requester.identityKey();
		return room.seats().stream()
				.filter(seat -> seat.principal().identityKey().equals(requesterKey))
				.findFirst()
				.orElseThrow(() -> new ApiException(ErrorCode.NOT_IN_GAME))
				.seat();
	}
}
