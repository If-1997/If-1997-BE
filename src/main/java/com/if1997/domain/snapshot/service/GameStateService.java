package com.if1997.domain.snapshot.service;

import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.if1997.contract.event.RoomSequence;
import com.if1997.contract.game.GameRoomLookup;
import com.if1997.contract.game.SnapshotPart;
import com.if1997.contract.model.Principal;
import com.if1997.contract.room.RoomContext;
import com.if1997.domain.snapshot.dto.response.GameStateResponse;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

/**
 * 새로고침 복구 (모듈 12, F12-1). 3·4·6·8·9·11의 SnapshotPart를 한 방 락 안에서 모아
 * GET /games/{gameId}/state로 돌려준다 — seq·각 모듈 상태가 서로 다른 시점을 보지 않게 하려는 것이다.
 */
@Service
public class GameStateService {

	/** 응답 모양(GameStateResponse)이 고정한 6개 키 — PRD "`/state`는 ... `{ room, loop, market,
	 * ledger, ranking, chat, seq }`로 돌려줍니다"와 같다. 여기 없는 키의 SnapshotPart가 들어오면
	 * 기동 때부터 시끄럽게 실패시켜서, 어느 모듈이 자기 key() 값을 조용히 바꿔 응답의 그 자리가
	 * 영원히 null로 새는 사고를 막는다. */
	static final Set<String> EXPECTED_KEYS = Set.of("room", "loop", "market", "ledger", "ranking", "chat");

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
		requireExpectedKeys(this.partsByKey.keySet());
	}

	private static void requireExpectedKeys(Set<String> actualKeys) {
		if (!actualKeys.containsAll(EXPECTED_KEYS)) {
			Set<String> missing = new HashSet<>(EXPECTED_KEYS);
			missing.removeAll(actualKeys);
			throw new IllegalStateException("SnapshotPart가 빠졌습니다: " + missing);
		}
	}

	/** 게임이 없으면 GAME_NOT_FOUND, 내 자리가 없으면 NOT_IN_GAME. */
	public GameStateResponse stateOf(Principal requester, String gameId) {
		RoomContext room = gameRoomLookup.roomOf(gameId)
				.orElseThrow(() -> new ApiException(ErrorCode.GAME_NOT_FOUND));
		return room.withLock(() -> {
			// 방 조회 후 락을 기다리는 동안 종료된 멀티의 빈 스냅샷을 반환하지 않는다.
			if (gameRoomLookup.roomOf(gameId).isEmpty()) {
				throw new ApiException(ErrorCode.GAME_NOT_FOUND);
			}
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
