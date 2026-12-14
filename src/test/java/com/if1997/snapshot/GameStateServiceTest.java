package com.if1997.snapshot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
import com.if1997.contract.SnapshotPart;
import com.if1997.contract.fake.FixedRoomContext;
import com.if1997.contract.fake.ZeroRoomSequence;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.game.GameRoomLookup;
import com.if1997.snapshot.dto.GameStateResponse;

class GameStateServiceTest {

	private static final Instant NOW = Instant.parse("2026-12-14T06:00:00Z");

	/** key별로 받은 (roomId, seat)을 그대로 문자열로 돌려주는 가짜 SnapshotPart. */
	private static final class EchoSnapshotPart implements SnapshotPart {

		private final String key;

		private EchoSnapshotPart(String key) {
			this.key = key;
		}

		@Override
		public String key() {
			return key;
		}

		@Override
		public Object snapshotFor(String roomId, int seat) {
			return key + ":" + roomId + ":" + seat;
		}
	}

	private final GameRoomLookup gameRoomLookup = gameId ->
			"game-1".equals(gameId) ? Optional.of(FixedRoomContext.twoPlayers()) : Optional.empty();
	private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
	private final GameStateService service = new GameStateService(gameRoomLookup, new ZeroRoomSequence(), clock,
			List.of(new EchoSnapshotPart("room"), new EchoSnapshotPart("loop"), new EchoSnapshotPart("market"),
					new EchoSnapshotPart("ledger"), new EchoSnapshotPart("ranking"), new EchoSnapshotPart("chat")));

	private static Principal seat0() {
		return new Principal(PrincipalType.GUEST, "00000000-0000-0000-0000-000000000001", "손님1");
	}

	@Test
	@DisplayName("각 SnapshotPart가 자기 키 아래 자기 roomId·seat으로 담긴다")
	void eachSnapshotPartIsAssembledUnderItsOwnKeyWithTheRequestersSeat() {
		GameStateResponse response = service.stateOf(seat0(), "game-1");

		assertThat(response.room()).isEqualTo("room:" + FixedRoomContext.ROOM_ID + ":0");
		assertThat(response.loop()).isEqualTo("loop:" + FixedRoomContext.ROOM_ID + ":0");
		assertThat(response.market()).isEqualTo("market:" + FixedRoomContext.ROOM_ID + ":0");
		assertThat(response.ledger()).isEqualTo("ledger:" + FixedRoomContext.ROOM_ID + ":0");
		assertThat(response.ranking()).isEqualTo("ranking:" + FixedRoomContext.ROOM_ID + ":0");
		assertThat(response.chat()).isEqualTo("chat:" + FixedRoomContext.ROOM_ID + ":0");
	}

	@Test
	@DisplayName("seq는 RoomSequence가, serverTime은 Clock이 준 값이다")
	void seqAndServerTimeComeFromRoomSequenceAndClock() {
		GameStateResponse response = service.stateOf(seat0(), "game-1");

		assertThat(response.seq()).isEqualTo(0L);
		assertThat(response.serverTime()).isEqualTo(NOW.toEpochMilli());
	}

	@Test
	@DisplayName("없는 게임이면 GAME_NOT_FOUND")
	void unknownGameFailsWithGameNotFound() {
		assertThatThrownBy(() -> service.stateOf(seat0(), "no-such-game"))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.GAME_NOT_FOUND);
	}

	@Test
	@DisplayName("그 게임의 참가자가 아니면 NOT_IN_GAME")
	void nonParticipantFailsWithNotInGame() {
		Principal stranger = new Principal(PrincipalType.GUEST, "stranger", "낯선사람");

		assertThatThrownBy(() -> service.stateOf(stranger, "game-1"))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.NOT_IN_GAME);
	}

	@Test
	@DisplayName("자기 키의 SnapshotPart가 없으면 그 자리는 null이다")
	void missingSnapshotPartForAKeyResultsInNull() {
		GameRoomLookup lookup = gameId -> Optional.of(FixedRoomContext.twoPlayers());
		GameStateService serviceWithoutChat = new GameStateService(lookup, new ZeroRoomSequence(), clock,
				List.of(new EchoSnapshotPart("room")));

		GameStateResponse response = serviceWithoutChat.stateOf(seat0(), "game-1");

		assertThat(response.room()).isNotNull();
		assertThat(response.chat()).isNull();
	}
}
