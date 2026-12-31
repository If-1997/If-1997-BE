package com.if1997.domain.game.service;

import static com.if1997.domain.game.service.GameLoopFixture.NEWS;
import static com.if1997.domain.game.service.GameLoopFixture.NOW;
import static com.if1997.domain.game.service.GameLoopFixture.PLAYBACK;
import static com.if1997.domain.game.service.GameLoopFixture.TRADING;
import static com.if1997.domain.game.service.GameLoopFixture.guest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.if1997.contract.event.RoomBroadcaster;
import com.if1997.contract.fake.RecordingRoomBroadcaster.Sent;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.GameRules;
import com.if1997.contract.model.Phase;
import com.if1997.domain.game.dto.event.GameStartedPayload;
import com.if1997.domain.game.dto.event.GameStartedPayload.SeatSummary;
import com.if1997.domain.game.dto.event.PhaseChangedPayload;
import com.if1997.domain.game.dto.event.ReadyUpdatedPayload;
import com.if1997.domain.room.service.Room;
import com.if1997.domain.room.service.RoomService;
import com.if1997.domain.room.service.RoomStatus;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

class GameLoopServiceTest {

	private final GameLoopFixture f = new GameLoopFixture();

	private static ErrorCode codeOf(Throwable thrown) {
		return ((ApiException) thrown).errorCode();
	}

	private List<PhaseChangedPayload> phaseChanges() {
		return f.sent(GameEvents.PHASE_CHANGED).stream().map(sent -> (PhaseChangedPayload) sent.payload()).toList();
	}

	private PhaseChangedPayload lastPhaseChange() {
		List<PhaseChangedPayload> changes = phaseChanges();
		return changes.get(changes.size() - 1);
	}

	private List<List<Integer>> readyUpdates() {
		return f.sent(GameEvents.READY_UPDATED).stream()
				.map(sent -> ((ReadyUpdatedPayload) sent.payload()).readySeats())
				.toList();
	}

	/** 같이 하기 게임을 시작해 1턴 사고팔기까지 넘긴다. */
	private String multiGameInTrading(int players) {
		String gameId = f.startMulti(players);
		f.timer.advance(NEWS);
		assertThat(f.state(gameId).phase()).isEqualTo(Phase.TRADING);
		return gameId;
	}

	// ---- F4-1 게임 시작 ----

	@Test
	void 방장이_시작하면_PLAYING이_되고_GAME_STARTED와_1턴_NEWS가_차례로_나간다() {
		Room room = f.multiRoom(2);

		String gameId = f.service.start(GameLoopFixture.host(), room.roomId());

		assertThat(gameId).isNotBlank();
		assertThat(room.status()).isEqualTo(RoomStatus.PLAYING);
		List<Sent> gameEvents = f.broadcaster.sent().stream()
				.filter(sent -> !sent.type().startsWith("PLAYER_"))
				.toList();
		assertThat(gameEvents).extracting(Sent::type)
				.containsExactly(GameEvents.GAME_STARTED, GameEvents.PHASE_CHANGED);
		assertThat(gameEvents.get(0).roomId()).isEqualTo(room.roomId());
		assertThat(gameEvents.get(0).payload()).isEqualTo(new GameStartedPayload(gameId, List.of(
				new SeatSummary(0, "방장"), new SeatSummary(1, "손님1"))));
		assertThat(gameEvents.get(1).payload())
				.isEqualTo(new PhaseChangedPayload(1, Phase.NEWS, NOW.plus(NEWS).toEpochMilli()));
	}

	@Test
	void 방장이_아니면_NOT_HOST로_거절하고_방은_대기실_그대로다() {
		Room room = f.multiRoom(2);

		assertThatThrownBy(() -> f.service.start(guest("1"), room.roomId()))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.NOT_HOST));
		assertThat(room.status()).isEqualTo(RoomStatus.LOBBY);
		assertThat(f.sent(GameEvents.GAME_STARTED)).isEmpty();
	}

	@Test
	void 같이_하기에서_1명이면_NOT_ENOUGH_PLAYERS로_거절한다() {
		Room room = f.multiRoom(1);

		assertThatThrownBy(() -> f.service.start(GameLoopFixture.host(), room.roomId()))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.NOT_ENOUGH_PLAYERS));
		assertThat(room.status()).isEqualTo(RoomStatus.LOBBY);
		assertThat(f.timer.pending()).isEmpty();
	}

	@Test
	@DisplayName("함께 하기는 네 명이 준비를 마치면 시작한다")
	void startsMultiplayerWithFourPlayers() {
		Room room = f.multiRoom(4);

		f.service.start(GameLoopFixture.host(), room.roomId());

		assertThat(room.status()).isEqualTo(RoomStatus.PLAYING);
	}

	@Test
	@DisplayName("혼자 하기는 한 명으로 시작하고 뉴스와 소문 공개 직후 거래할 수 있다")
	void soloOpensTradingImmediately() {
		Room room = f.singleRoom();

		String gameId = f.service.start(guest("0"), room.roomId());

		assertThat(room.status()).isEqualTo(RoomStatus.PLAYING);
		assertThat(f.state(gameId).phase()).isEqualTo(Phase.TRADING);
		assertThat(f.timer.pending()).isEmpty();
		assertThat(phaseChanges()).extracting(PhaseChangedPayload::phase).containsExactly(Phase.NEWS, Phase.TRADING);
	}

	@Test
	void 이미_시작한_방을_다시_시작하면_GAME_ALREADY_STARTED() {
		Room room = f.multiRoom(2);
		f.service.start(GameLoopFixture.host(), room.roomId());

		assertThatThrownBy(() -> f.service.start(GameLoopFixture.host(), room.roomId()))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.GAME_ALREADY_STARTED));
		assertThat(f.sent(GameEvents.GAME_STARTED)).hasSize(1);
	}

	@Test
	void 방_참가자가_아니면_NOT_IN_ROOM이고_없는_방이면_ROOM_NOT_FOUND() {
		Room room = f.multiRoom(2);

		assertThatThrownBy(() -> f.service.start(guest("stranger"), room.roomId()))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.NOT_IN_ROOM));
		assertThatThrownBy(() -> f.service.start(guest("0"), "no-such-room"))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.ROOM_NOT_FOUND));
	}

	@Test
	void 시작도_입력으로_남겨_오래_열어_둔_혼자_하기_방이_시작하자마자_정리되지_않는다() {
		Room room = f.singleRoom();
		Duration almostIdle = RoomService.SINGLE_IDLE_TIMEOUT.minus(Duration.ofMinutes(1));
		f.clock.advance(almostIdle);

		f.service.start(guest("0"), room.roomId());
		f.clock.advance(Duration.ofMinutes(2));

		assertThat(room.lastActivityAt()).isEqualTo(NOW.plus(almostIdle));
		assertThat(f.roomService.closeExpiredRooms()).isZero();
	}

	// ---- F4-2 턴 진행 ----

	@Test
	void 단계는_서버_시각으로_15초_50초_25초가_지나야_넘어간다() {
		String gameId = f.startMulti(2);

		f.timer.advance(NEWS.minusMillis(1));
		assertThat(f.state(gameId).phase()).isEqualTo(Phase.NEWS);
		f.timer.advance(Duration.ofMillis(1));
		assertThat(lastPhaseChange())
				.isEqualTo(new PhaseChangedPayload(1, Phase.TRADING, NOW.plus(NEWS).plus(TRADING).toEpochMilli()));

		f.timer.advance(TRADING.minusMillis(1));
		assertThat(f.state(gameId).phase()).isEqualTo(Phase.TRADING);
		f.timer.advance(Duration.ofMillis(1));
		Instant playbackStart = NOW.plus(NEWS).plus(TRADING);
		assertThat(lastPhaseChange())
				.isEqualTo(new PhaseChangedPayload(1, Phase.PLAYBACK, playbackStart.plus(PLAYBACK).toEpochMilli()));

		f.timer.advance(PLAYBACK.minusMillis(1));
		assertThat(f.state(gameId).turn()).isEqualTo(1);
		f.timer.advance(Duration.ofMillis(1));
		assertThat(lastPhaseChange()).isEqualTo(new PhaseChangedPayload(
				2, Phase.NEWS, playbackStart.plus(PLAYBACK).plus(NEWS).toEpochMilli()));
	}

	@Test
	@DisplayName("멀티 10턴 30단계를 마치면 한 번만 정상 종료하고 게임을 즉시 해제한다")
	void finishesMultiplayerOnceAndReleasesGame() {
		String gameId = f.startMulti(2);
		Room room = f.roomOf(gameId);

		f.timer.advance(Duration.ofHours(1));

		List<PhaseChangedPayload> changes = phaseChanges();
		assertThat(changes).hasSize(30);
		for (int i = 0; i < 30; i++) {
			assertThat(changes.get(i).turn()).isEqualTo(i / 3 + 1);
			assertThat(changes.get(i).phase()).isEqualTo(Phase.values()[i % 3]);
		}
		assertThat(room.status()).isEqualTo(RoomStatus.FINISHED);
		assertThat(f.gameRegistry.findById(gameId)).isEmpty();
		assertThat(room.isClosed()).isTrue();
		assertThat(f.calls).filteredOn(call -> call.startsWith("6:end")).containsExactly("6:end:false");
		assertThat(f.timer.pending()).isEmpty();
	}

	@Test
	void 한_판은_서버_시각으로_정확히_10턴_x_90초가_걸린다() {
		f.startMulti(2);

		f.timer.advance(NEWS.plus(TRADING).plus(PLAYBACK).multipliedBy(10).minusMillis(1));
		assertThat(f.calls).noneMatch(call -> call.contains(":end:"));

		f.timer.advance(Duration.ofMillis(1));
		assertThat(f.calls).contains("6:end:false");
	}

	@Test
	void 게임이_끝나면_참가자의_방_배정이_풀려_새_방을_만들_수_있다() {
		f.startMulti(2);
		f.timer.advance(Duration.ofHours(1));

		assertThatCode(() -> f.roomService.createRoom(GameLoopFixture.host(), GameMode.MULTI, 4)).doesNotThrowAnyException();
		assertThatCode(() -> f.roomService.createRoom(guest("1"), GameMode.SINGLE)).doesNotThrowAnyException();
	}

	@Test
	void 지켜보기_동안_주봉_틱이_1부터_52까지_차례로_불리고_52번째가_25초에_온다() {
		String gameId = f.startMulti(2);
		f.timer.advance(NEWS.plus(TRADING));
		f.calls.clear();

		f.timer.advance(PLAYBACK.minusMillis(1));
		assertThat(f.calls).filteredOn(call -> call.startsWith("6:tick"))
				.containsExactlyElementsOf(IntStream.rangeClosed(1, 51).mapToObj(w -> "6:tick:1:" + w).toList());

		f.timer.advance(Duration.ofMillis(1));
		List<String> market = f.calls.stream().filter(call -> call.startsWith("6:")).toList();
		assertThat(market.subList(market.size() - 2, market.size()))
				.containsExactly("6:tick:1:52", "6:phase:2:NEWS");
		assertThat(f.state(gameId).turn()).isEqualTo(2);
	}

	@Test
	void 마지막_턴은_52번째_틱을_부른_뒤에_onGameEnd를_부른다() {
		f.startMulti(2);

		f.timer.advance(Duration.ofHours(1));

		List<String> market = f.calls.stream().filter(call -> call.startsWith("6:")).toList();
		assertThat(market.subList(market.size() - 2, market.size()))
				.containsExactly("6:tick:10:52", "6:end:false");
		assertThat(market).filteredOn(call -> call.startsWith("6:tick")).hasSize(10 * 52);
	}

	@Test
	void 혼자_하기의_사고팔기는_endsAt이_null이고_시간이_지나도_넘어가지_않는다() {
		Room room = f.singleRoom();
		String gameId = f.service.start(guest("0"), room.roomId());

		f.timer.advance(NEWS);
		assertThat(lastPhaseChange()).isEqualTo(new PhaseChangedPayload(1, Phase.TRADING, null));
		assertThat(f.timer.pending()).isEmpty();

		f.timer.advance(Duration.ofMinutes(29));
		assertThat(f.state(gameId).phase()).isEqualTo(Phase.TRADING);
	}

	@Test
	@DisplayName("혼자 하기는 지켜보기가 끝나면 다음 턴 매매가 즉시 열린다")
	void soloOpensNextTurnWithoutWaiting() {
		Room room = f.singleRoom();
		String gameId = f.service.start(guest("0"), room.roomId());

		f.ready(gameId, 0, "r1", true);

		assertThat(f.state(gameId).phase()).isEqualTo(Phase.PLAYBACK);
		f.timer.advance(PLAYBACK);
		assertThat(lastPhaseChange().turn()).isEqualTo(2);
		assertThat(lastPhaseChange().phase()).isEqualTo(Phase.TRADING);
	}

	// ---- F4-3 준비 완료 ----

	@Test
	void 일부만_준비_완료를_누르면_READY_UPDATED만_나가고_사고팔기는_계속된다() {
		String gameId = multiGameInTrading(3);

		f.ready(gameId, 0, "r1", true);
		f.ready(gameId, 2, "r2", true);

		assertThat(readyUpdates()).containsExactly(List.of(0), List.of(0, 2));
		assertThat(f.state(gameId).phase()).isEqualTo(Phase.TRADING);
	}

	@Test
	void 모두_누르면_사고팔기가_바로_끝나고_남아_있던_타이머는_나중에_울려도_무시된다() {
		String gameId = multiGameInTrading(2);
		Instant readyAt = NOW.plus(NEWS).plus(Duration.ofSeconds(10));
		f.clock.set(readyAt);

		f.ready(gameId, 0, "r1", true);
		f.ready(gameId, 1, "r2", true);

		assertThat(readyUpdates()).containsExactly(List.of(0), List.of(0, 1));
		assertThat(lastPhaseChange())
				.isEqualTo(new PhaseChangedPayload(1, Phase.PLAYBACK, readyAt.plus(PLAYBACK).toEpochMilli()));

		f.timer.advance(PLAYBACK);
		assertThat(lastPhaseChange().turn()).isEqualTo(2);
		assertThat(lastPhaseChange().phase()).isEqualTo(Phase.NEWS);
		f.timer.advance(Duration.ofSeconds(40).minus(PLAYBACK)); // 원래 사고팔기 마감 시각(누른 뒤 40초)까지 간다
		assertThat(phaseChanges()).filteredOn(change -> change.turn() == 1 && change.phase() == Phase.PLAYBACK)
				.hasSize(1);
		assertThat(phaseChanges()).filteredOn(change -> change.turn() == 2).extracting(PhaseChangedPayload::phase)
				.containsExactly(Phase.NEWS, Phase.TRADING);
	}

	@Test
	void 지나간_단계의_타이머가_늦게_울리면_무시한다() {
		String gameId = multiGameInTrading(2);
		ManualGameTimer.Task staleTradingTimer = f.timer.pending().get(0);
		f.ready(gameId, 0, "r1", true);
		f.ready(gameId, 1, "r2", true);
		long version = f.state(gameId).phaseVersion();

		staleTradingTimer.run();

		assertThat(f.state(gameId).phaseVersion()).isEqualTo(version);
		assertThat(f.state(gameId).phase()).isEqualTo(Phase.PLAYBACK);
	}

	@Test
	void 준비_완료를_취소하면_자리가_빠진다() {
		String gameId = multiGameInTrading(2);

		f.ready(gameId, 0, "r1", true);
		f.ready(gameId, 0, "r2", false);

		assertThat(readyUpdates()).containsExactly(List.of(0), List.of());
		assertThat(f.state(gameId).readySeats()).isEmpty();
	}

	@Test
	void 바뀌지_않는_준비_완료는_다시_알리지_않는다() {
		String gameId = multiGameInTrading(2);

		f.ready(gameId, 0, "r1", true);
		f.ready(gameId, 0, "r2", true);
		f.ready(gameId, 1, "r3", false);

		assertThat(readyUpdates()).containsExactly(List.of(0));
	}

	@Test
	void 같은_requestId가_다시_오면_한_번만_반영하고_성공으로_끝낸다() {
		String gameId = multiGameInTrading(2);
		f.ready(gameId, 0, "same", true);
		f.ready(gameId, 0, "cancel", false);

		f.ready(gameId, 0, "same", true); // 네트워크 재시도로 늦게 다시 옴

		assertThat(f.state(gameId).readySeats()).isEmpty();
		assertThat(readyUpdates()).containsExactly(List.of(0), List.of());
	}

	@Test
	void 다른_사람이_같은_requestId를_써도_따로_센다() {
		String gameId = multiGameInTrading(3);

		f.ready(gameId, 0, "same", true);
		f.ready(gameId, 1, "same", true);

		assertThat(f.state(gameId).readySeats()).containsExactly(0, 1);
	}

	@Test
	void 사고팔기가_아닐_때_준비_완료는_PHASE_CLOSED로_거절한다() {
		String gameId = f.startMulti(2);

		assertThatThrownBy(() -> f.ready(gameId, 0, "r1", true))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.PHASE_CLOSED));

		f.timer.advance(NEWS.plus(TRADING));
		assertThat(f.state(gameId).phase()).isEqualTo(Phase.PLAYBACK);
		assertThatThrownBy(() -> f.ready(gameId, 0, "r2", true))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.PHASE_CLOSED));
		assertThat(readyUpdates()).isEmpty();
	}

	@Test
	void 지난_턴에_대한_준비_완료는_PHASE_CLOSED로_거절한다() {
		String gameId = f.startMulti(2);
		f.timer.advance(NEWS.plus(TRADING).plus(PLAYBACK).plus(NEWS));
		assertThat(f.state(gameId).turn()).isEqualTo(2);
		assertThat(f.state(gameId).phase()).isEqualTo(Phase.TRADING);

		assertThatThrownBy(() -> f.service.ready(GameLoopFixture.host(), gameId, "late", 1, true))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.PHASE_CLOSED));
		assertThat(f.state(gameId).readySeats()).isEmpty();
	}

	@Test
	void 거절된_요청의_requestId는_남기지_않아_다음_사고팔기에_다시_쓸_수_있다() {
		String gameId = f.startMulti(2);
		assertThatThrownBy(() -> f.ready(gameId, 0, "r1", true)).isInstanceOf(ApiException.class);

		f.timer.advance(NEWS);
		f.ready(gameId, 0, "r1", true);

		assertThat(f.state(gameId).readySeats()).containsExactly(0);
	}

	@Test
	@DisplayName("종료된 멀티에 준비 요청을 보내면 GAME_NOT_FOUND로 거절한다")
	void rejectsReadyAfterMultiplayerRemoval() {
		String gameId = f.startMulti(2);
		f.timer.advance(Duration.ofMinutes(15));

		assertThatThrownBy(() -> f.service.ready(GameLoopFixture.host(), gameId, "r1", 10, true))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.GAME_NOT_FOUND));
	}

	@Test
	@DisplayName("결산 보관 중인 싱글에 준비 요청을 보내면 PHASE_CLOSED로 거절한다")
	void rejectsReadyInFinishedSingle() {
		String gameId = f.service.start(guest("0"), f.singleRoom().roomId());
		playSingleToEnd(gameId);
		assertThatThrownBy(() -> f.service.ready(guest("0"), gameId, "again", 10, true))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.PHASE_CLOSED));
	}

	@Test
	void 다음_사고팔기에_들어가면_준비_완료가_비워진다() {
		String gameId = multiGameInTrading(2);
		f.ready(gameId, 0, "r1", true);

		f.timer.advance(TRADING.plus(PLAYBACK).plus(NEWS));
		assertThat(f.state(gameId).turn()).isEqualTo(2);
		assertThat(f.state(gameId).phase()).isEqualTo(Phase.TRADING);
		assertThat(f.state(gameId).readySeats()).isEmpty();

		f.ready(gameId, 1, "r2", true);
		assertThat(f.state(gameId).phase()).isEqualTo(Phase.TRADING);
	}

	@Test
	void 준비_완료를_처리하면_방에_입력_시각을_남긴다() {
		String gameId = multiGameInTrading(2);
		Instant pressedAt = f.clock.instant().plusSeconds(7);
		f.clock.set(pressedAt);

		f.ready(gameId, 0, "r1", true);

		assertThat(f.roomOf(gameId).lastActivityAt()).isEqualTo(pressedAt);
	}

	@Test
	void 없는_게임이면_GAME_NOT_FOUND이고_참가자가_아니면_NOT_IN_GAME() {
		String gameId = multiGameInTrading(2);

		assertThatThrownBy(() -> f.service.ready(guest("0"), "no-such-game", "r1", 1, true))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.GAME_NOT_FOUND));
		assertThatThrownBy(() -> f.service.ready(guest("stranger"), gameId, "r1", 1, true))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.NOT_IN_GAME));
	}

	// ---- F4-4 단계 알림 ----

	@Test
	void 리스너는_등록_순서와_상관없이_6_8_9_10a_순서로_불린다() {
		f.startMulti(2);
		f.timer.advance(NEWS.plus(TRADING).plus(PLAYBACK.dividedBy(52)));

		assertThat(f.calls).containsExactly(
				"6:start", "8:start", "9:start", "10a:start",
				"6:phase:1:NEWS", "8:phase:1:NEWS", "9:phase:1:NEWS", "10a:phase:1:NEWS",
				"6:phase:1:TRADING", "8:phase:1:TRADING", "9:phase:1:TRADING", "10a:phase:1:TRADING",
				"6:phase:1:PLAYBACK", "8:phase:1:PLAYBACK", "9:phase:1:PLAYBACK", "10a:phase:1:PLAYBACK",
				"6:tick:1:1", "8:tick:1:1", "9:tick:1:1", "10a:tick:1:1");
	}

	/**
	 * onPlaybackTick은 재시도 때문에 callListeners가 아니라 따로 MDC를 채운다(F15-4) — 한 판에서 제일
	 * 자주 도는 경로(턴당 52회)라 빠뜨리면 로그 추적이 제일 아쉬운 지점이 빠진다(AI 리뷰에서 지적됨).
	 */
	@Test
	void 지켜보기_틱_처리에도_roomId_gameId_MDC를_채운다() {
		List<String> seenMdc = new java.util.ArrayList<>();
		com.if1997.contract.game.PhaseListener probe = new com.if1997.contract.game.PhaseListener() {
			@Override
			public void onGameStart(com.if1997.contract.room.RoomContext room, String gameId) {
			}

			@Override
			public void onPhaseStart(com.if1997.contract.room.RoomContext room, int turn, Phase phase) {
			}

			@Override
			public void onPlaybackTick(com.if1997.contract.room.RoomContext room, int turn, int week) {
				seenMdc.add(org.slf4j.MDC.get("roomId") + ":" + org.slf4j.MDC.get("gameId"));
			}

			@Override
			public void onGameEnd(com.if1997.contract.room.RoomContext room, boolean aborted) {
			}
		};
		GameLoopFixture fx = new GameLoopFixture();
		GameLoopService service = new GameLoopService(fx.roomRegistry, fx.roomService, fx.gameRegistry, fx.broadcaster,
				List.of(probe), fx.timer, fx.clock, GameLoopFixture.PROPERTIES);
		Room room = fx.multiRoom(2);

		String gameId = service.start(GameLoopFixture.host(), room.roomId());
		fx.timer.advance(NEWS.plus(TRADING).plus(PLAYBACK.dividedBy(52)));

		assertThat(seenMdc).containsExactly(room.roomId() + ":" + gameId);
	}

	/**
	 * onPlaybackTick이 턴 넘김(startTurn)이나 게임 종료(finish)를 거쳐 callListeners를 중첩 호출하면,
	 * 예전에는 안쪽 callListeners의 finally가 MDC.clear()로 바깥 컨텍스트(이 테스트에선 "이미 있던" 값)까지
	 * 지워 버렸다(PR 리뷰에서 지적됨). 호출 전 값으로 복원하도록 고친 뒤에는 바깥 값이 그대로 남아야 한다.
	 */
	@Test
	void 턴_넘김이나_게임_종료로_리스너가_중첩_호출돼도_바깥_MDC를_지우지_않는다() {
		Room room = f.multiRoom(2);
		f.service.start(GameLoopFixture.host(), room.roomId());

		org.slf4j.MDC.put("roomId", "이미-있던-roomId");
		org.slf4j.MDC.put("gameId", "이미-있던-gameId");
		try {
			f.timer.advance(Duration.ofHours(1));

			assertThat(org.slf4j.MDC.get("roomId")).isEqualTo("이미-있던-roomId");
			assertThat(org.slf4j.MDC.get("gameId")).isEqualTo("이미-있던-gameId");
		} finally {
			org.slf4j.MDC.clear();
		}
	}

	@Test
	void 게임_끝_알림도_6_8_9_10a_순서로_불린다() {
		f.startMulti(2);
		f.timer.advance(Duration.ofHours(1));

		assertThat(f.calls.subList(f.calls.size() - 4, f.calls.size()))
				.containsExactly("6:end:false", "8:end:false", "9:end:false", "10a:end:false");
	}

	@Test
	@DisplayName("알림과 리스너가 실패해도 다음 리스너를 실행하고 게임을 정리한다")
	void closesMultiplayerAfterListenerAndNotificationFailures() {
		RoomBroadcaster failing = new RoomBroadcaster() {
			@Override
			public void toRoom(String roomId, String type, Object payload) {
				throw new IllegalStateException("전송 실패");
			}

			@Override
			public void toSeat(String roomId, int seat, String type, Object payload) {
				throw new IllegalStateException("전송 실패");
			}
		};
		GameLoopFixture fx = new GameLoopFixture(failing);
		List<String> calls = fx.calls;
		GameLoopService service = new GameLoopService(fx.roomRegistry, fx.roomService, fx.gameRegistry, failing,
				List.of(new RecordingPhaseListener.Market(calls) {
					@Override
					public void onPhaseStart(com.if1997.contract.room.RoomContext room, int turn, Phase phase) {
						throw new IllegalStateException("리스너 실패");
					}
				}, new RecordingPhaseListener.Ledger(calls)), fx.timer, fx.clock, GameLoopFixture.PROPERTIES);
		Room room = fx.multiRoom(2);

		String gameId = service.start(GameLoopFixture.host(), room.roomId());
		fx.timer.advance(Duration.ofHours(1));

		assertThat(calls).contains("8:phase:1:NEWS", "8:phase:10:PLAYBACK", "6:end:false", "8:end:false");
		assertThat(room.status()).isEqualTo(RoomStatus.FINISHED);
		assertThat(fx.gameRegistry.findById(gameId)).isEmpty();
		assertThat(room.isClosed()).isTrue();
	}

	// ---- 방 정리 ----

	/** 혼자 하기 게임을 10턴 끝까지 진행한다. 사고팔기마다 준비 완료를 누른다. */
	private void playSingleToEnd(String gameId) {
		for (int turn = 1; turn <= GameRules.TURNS; turn++) {
			f.ready(gameId, 0, "r" + turn, true);
			f.timer.advance(PLAYBACK);
		}
	}

	@Test
	void 혼자_하기_사고팔기_중에_방치로_정리되면_바로_게임을_지우고_onGameEnd_true를_순서대로_부른다() {
		Room room = f.singleRoom();
		String gameId = f.service.start(guest("0"), room.roomId());
		f.timer.advance(NEWS);
		f.calls.clear();
		f.clock.set(NOW.plus(RoomService.SINGLE_IDLE_TIMEOUT));

		assertThat(f.roomService.closeExpiredRooms()).isEqualTo(1);

		assertThat(f.calls).containsExactly("6:end:true", "8:end:true", "9:end:true", "10a:end:true");
		assertThat(f.gameRegistry.findById(gameId)).isEmpty();
		assertThatThrownBy(() -> f.service.ready(guest("0"), gameId, "r1", 1, true))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.GAME_NOT_FOUND));
	}

	@Test
	void 방치_정리는_onGameEnd를_ROOM_CLOSED보다_먼저_부른다() {
		Room room = f.singleRoom();
		f.service.start(guest("0"), room.roomId());
		f.timer.advance(NEWS);
		f.clock.set(NOW.plus(RoomService.SINGLE_IDLE_TIMEOUT));
		f.broadcaster.clear();
		f.calls.clear();
		List<String> order = new java.util.ArrayList<>();
		f.closeListeners.add(0, closed -> order.add("closeListener"));
		f.closeListeners.add(closed -> order.add("broadcastCount=" + f.broadcaster.sent().size()));

		f.roomService.closeExpiredRooms();

		assertThat(order).containsExactly("closeListener", "broadcastCount=0");
		assertThat(f.calls).hasSize(4);
		assertThat(f.broadcaster.sent()).extracting(Sent::type).containsExactly("ROOM_CLOSED");
	}

	@Test
	@DisplayName("지켜보기 중 방을 정리하면 타이머를 취소한다")
	void cleanupCancelsPlayback() {
		Room room = f.singleRoom();
		String gameId = f.service.start(guest("0"), room.roomId());
		f.ready(gameId, 0, "start", true);
		f.clock.set(NOW.plus(RoomService.SINGLE_IDLE_TIMEOUT));

		f.roomService.closeExpiredRooms();

		assertThat(f.timer.pending()).isEmpty();
		assertThat(f.gameRegistry.findById(gameId)).isEmpty();
		f.timer.advance(Duration.ofHours(1));
		assertThat(phaseChanges()).extracting(PhaseChangedPayload::phase)
				.containsExactly(Phase.NEWS, Phase.TRADING, Phase.PLAYBACK);
		assertThat(f.calls).filteredOn(call -> call.startsWith("6:end")).containsExactly("6:end:true");
	}

	@Test
	void 이미_끝난_게임의_방이_나중에_정리되면_onGameEnd를_다시_부르지_않는다() {
		Room room = f.singleRoom();
		String gameId = f.service.start(guest("0"), room.roomId());
		playSingleToEnd(gameId);
		assertThat(room.status()).isEqualTo(RoomStatus.FINISHED);
		f.clock.advance(RoomService.FINISHED_RETENTION);

		assertThat(f.roomService.closeExpiredRooms()).isEqualTo(1);

		assertThat(f.calls).filteredOn(call -> call.startsWith("6:end")).containsExactly("6:end:false");
		assertThat(f.gameRegistry.findById(gameId)).isEmpty();
	}

	@Test
	void 대기실_방이_정리돼도_게임_루프는_아무것도_하지_않는다() {
		Room room = f.multiRoom(1);

		f.roomService.leave(GameLoopFixture.host(), room.roomId());

		assertThat(room.isClosed()).isTrue();
		assertThat(f.calls).isEmpty();
	}

	@Test
	@DisplayName("정리된 방에서는 늦게 실행되는 주봉 타이머를 무시한다")
	void ignoreLateTickAfterCleanup() {
		Room room = f.singleRoom();
		String gameId = f.service.start(guest("0"), room.roomId());
		f.ready(gameId, 0, "start", true);
		ManualGameTimer.Task tickTimer = f.timer.pending().get(0);
		f.clock.set(NOW.plus(RoomService.SINGLE_IDLE_TIMEOUT));
		f.roomService.closeExpiredRooms();

		tickTimer.run(); // 취소가 늦어 이미 실행 중이던 타이머를 흉내 낸다

		assertThat(phaseChanges()).extracting(PhaseChangedPayload::phase)
				.containsExactly(Phase.NEWS, Phase.TRADING, Phase.PLAYBACK);
		assertThat(f.gameRegistry.findById(gameId)).isEmpty();
		assertThat(f.calls).filteredOn(call -> call.startsWith("6:end")).containsExactly("6:end:true");
	}

	// ---- 혼자 하기 포기 ----

	@Test
	@DisplayName("혼자 하기 포기 시 타이머와 게임을 정리하고 종료 처리를 순서대로 한 번만 실행한다")
	void abandonCancelsPlayback() {
		Room room = f.singleRoom();
		String gameId = f.service.start(guest("0"), room.roomId());
		f.ready(gameId, 0, "start", true);
		f.calls.clear();

		f.roomService.abandon(guest("0"), room.roomId());

		assertThat(f.calls).containsExactly("6:end:true", "8:end:true", "9:end:true", "10a:end:true");
		assertThat(f.timer.pending()).isEmpty();
		assertThat(f.gameRegistry.findById(gameId)).isEmpty();
		assertThat(f.gameRegistry.gameIdOfRoom(room.roomId())).isEmpty();
		f.timer.advance(Duration.ofHours(1));
		assertThat(phaseChanges()).extracting(PhaseChangedPayload::phase)
				.containsExactly(Phase.NEWS, Phase.TRADING, Phase.PLAYBACK);
		assertThatThrownBy(() -> f.service.ready(guest("0"), gameId, "r1", 1, true))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.GAME_NOT_FOUND));
	}

	@Test
	@DisplayName("혼자 하기 매매 중 포기하면 바로 새 판을 시작할 수 있다")
	void canRestartAfterAbandoningSolo() {
		Room abandoned = f.singleRoom();
		String oldGameId = f.service.start(guest("0"), abandoned.roomId());
		assertThat(f.state(oldGameId).phase()).isEqualTo(Phase.TRADING);

		f.roomService.abandon(guest("0"), abandoned.roomId());
		Room fresh = f.singleRoom();
		String newGameId = f.service.start(guest("0"), fresh.roomId());

		assertThat(newGameId).isNotEqualTo(oldGameId);
		assertThat(f.gameRegistry.gameIdOfRoom(fresh.roomId())).contains(newGameId);
		assertThat(f.state(newGameId).turn()).isEqualTo(1);
		assertThat(f.state(newGameId).phase()).isEqualTo(Phase.TRADING);
	}

	@Test
	void 포기는_onGameEnd를_ROOM_CLOSED_ABANDONED보다_먼저_부른다() {
		Room room = f.singleRoom();
		f.service.start(guest("0"), room.roomId());
		f.broadcaster.clear();
		f.calls.clear();
		List<String> order = new java.util.ArrayList<>();
		f.closeListeners.add(closed -> order.add("calls=" + f.calls.size() + ",broadcasts=" + f.broadcaster.sent().size()));

		f.roomService.abandon(guest("0"), room.roomId());

		assertThat(order).containsExactly("calls=4,broadcasts=0");
		assertThat(f.broadcaster.sent()).extracting(Sent::type).containsExactly("ROOM_CLOSED");
	}

	@Test
	void 진행_중인_게임의_id는_방으로_찾을_수_있고_정상_종료_뒤에는_방_배정이_풀린다() {
		Room room = f.singleRoom();
		String gameId = f.service.start(guest("0"), room.roomId());
		assertThat(f.gameRegistry.gameIdOfRoom(room.roomId())).contains(gameId);
		assertThat(f.roomRegistry.roomIdOfMember(guest("0").identityKey())).contains(room.roomId());

		playSingleToEnd(gameId);

		assertThat(room.status()).isEqualTo(RoomStatus.FINISHED);
		assertThat(f.roomRegistry.roomIdOfMember(guest("0").identityKey())).isEmpty();
	}

	@Test
	void requiresHostAndCurrentMembersReadyEvenWhenSeatsRemain() {
		var host = GameLoopFixture.host();
		var room = f.roomService.createRoom(host, GameMode.MULTI, 6);
		var id = room.roomId();
		var guest = guest("1");
		f.roomService.joinByInviteCode(guest, room.inviteCode());
		var guestSeat = room.seatOf(guest).orElseThrow();
		String first = guestSeat.readyRequestId();
		assertThatThrownBy(() -> f.roomService.setReady(guest, id, first, true))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.PLAYERS_NOT_READY));
		room.withLock(() -> {
			room.seats().forEach(seat -> seat.markConnected(true));
			return null;
		});
		f.roomService.setReady(guest, id, first, true);
		assertThatThrownBy(() -> f.service.start(host, id))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.PLAYERS_NOT_READY));
		f.roomService.setReady(host, id, room.seatOf(host).orElseThrow().readyRequestId(), true);
		assertThat(room.isLobby()).isTrue();
		f.roomService.setReady(guest, id, guestSeat.readyRequestId(), false);
		f.roomService.setReady(guest, id, first, true);
		assertThatThrownBy(() -> f.service.start(host, id))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.PLAYERS_NOT_READY));
		f.roomService.setReady(guest, id, guestSeat.readyRequestId(), true);
		f.roomService.joinByInviteCode(guest("2"), room.inviteCode());
		assertThatThrownBy(() -> f.service.start(host, id))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.PLAYERS_NOT_READY));
		f.roomService.leave(guest("2"), id);
		assertThat(f.service.start(host, id)).isNotBlank();
		assertThatThrownBy(() -> f.roomService.changeCapacity(host, id, 7))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.GAME_ALREADY_STARTED));
		assertThatThrownBy(() -> f.roomService.setReady(guest, id, "late", false))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.GAME_ALREADY_STARTED));
	}

	@Test
	void disconnectedPlayerMustReadyAgain() {
		Room room = f.multiRoom(2);
		var seat = room.seats().getLast();
		room.withLock(() -> {
			seat.markConnected(false);
			seat.markConnected(true);
			return null;
		});
		assertThat(seat.lobbyReady()).isFalse();
		assertThatThrownBy(() -> f.service.start(GameLoopFixture.host(), room.roomId()))
				.satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.PLAYERS_NOT_READY));
	}
}
