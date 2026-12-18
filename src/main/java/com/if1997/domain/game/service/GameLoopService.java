package com.if1997.domain.game.service;

import static com.if1997.global.notification.RoomNotifications.notifyRoom;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.event.RoomBroadcaster;
import com.if1997.contract.game.PhaseListener;
import com.if1997.contract.game.SnapshotPart;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.GameRules;
import com.if1997.contract.model.Phase;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.Seat;
import com.if1997.contract.room.RoomAccess;
import com.if1997.contract.room.RoomCloseListener;
import com.if1997.contract.room.RoomContext;
import com.if1997.contract.room.RoomLifecycle;
import com.if1997.domain.game.config.GameLoopProperties;
import com.if1997.domain.game.dto.event.GameStartedPayload;
import com.if1997.domain.game.dto.event.PhaseChangedPayload;
import com.if1997.domain.game.dto.event.ReadyUpdatedPayload;
import com.if1997.domain.game.dto.event.SpeedChangedPayload;
import com.if1997.domain.game.dto.response.GameLoopSnapshot;
import com.if1997.domain.game.service.GameRegistry.ActiveGame;
import com.if1997.domain.game.timer.GameTimer;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

/**
 * 게임 루프 (모듈 4): 게임 시작(F4-1), 턴 진행(F4-2), 준비 완료(F4-3), 단계 알림(F4-4).
 *
 * 상태 변경은 모두 방 락(withLock) 안에서 한다. 타이머는 예약할 때의 phaseVersion을 들고 있다가,
 * 락 안에서 지금 값과 다르면 아무것도 하지 않는다. 그래서 타이머 만료와 마지막 준비 완료가 동시에 와도
 * 먼저 락을 잡은 쪽만 단계를 넘기고, 나중 쪽은 이미 넘어간 단계를 보고 물러난다.
 *
 * 알림과 PhaseListener 호출도 락 안에서 해서, 받는 쪽이 보는 순서가 상태가 바뀐 순서와 같게 한다.
 * 초기화에 실패하면 대기실을 유지하고 주차 처리 실패는 재시도한다. 알림 전송 실패는 진행을 막지 않는다.
 */
@Service
public class GameLoopService implements RoomCloseListener, SnapshotPart {

	private static final Logger log = LoggerFactory.getLogger(GameLoopService.class);

	/** 같이 하기를 시작할 수 있는 최소 인원 (F4-1). */
	static final int MIN_MULTI_PLAYERS = 2;
	static final String READY_PHASE_CLOSED_MESSAGE = "지금은 준비 완료를 누를 수 없습니다.";
	static final String SNAPSHOT_KEY = "loop";

	private final RoomAccess roomRegistry;
	private final RoomLifecycle roomService;
	private final GameRegistry gameRegistry;
	private final RoomBroadcaster roomBroadcaster;
	private final List<PhaseListener> listeners;
	private final GameTimer timer;
	private final Clock clock;
	private final GameLoopProperties properties;
	private final MeterRegistry registry;

	@Autowired
	public GameLoopService(RoomAccess roomRegistry, RoomLifecycle roomService, GameRegistry gameRegistry,
			RoomBroadcaster roomBroadcaster, ObjectProvider<PhaseListener> listeners, GameTimer timer, Clock clock,
			GameLoopProperties properties, MeterRegistry registry) {
		this(roomRegistry, roomService, gameRegistry, roomBroadcaster, listeners.stream().toList(), timer, clock,
				properties, registry);
	}

	/** listeners는 순서와 상관없이 넘겨도 @Order(PhaseListenerOrder)로 정렬해 쓴다. 테스트에서 지표 없이 바로 쓸 때. */
	GameLoopService(RoomAccess roomRegistry, RoomLifecycle roomService, GameRegistry gameRegistry,
			RoomBroadcaster roomBroadcaster, List<PhaseListener> listeners, GameTimer timer, Clock clock,
			GameLoopProperties properties) {
		this(roomRegistry, roomService, gameRegistry, roomBroadcaster, listeners, timer, clock, properties,
				new SimpleMeterRegistry());
	}

	GameLoopService(RoomAccess roomRegistry, RoomLifecycle roomService, GameRegistry gameRegistry,
			RoomBroadcaster roomBroadcaster, List<PhaseListener> listeners, GameTimer timer, Clock clock,
			GameLoopProperties properties, MeterRegistry registry) {
		this.roomRegistry = roomRegistry;
		this.roomService = roomService;
		this.gameRegistry = gameRegistry;
		this.roomBroadcaster = roomBroadcaster;
		this.listeners = PhaseListenerSorter.sorted(listeners);
		this.timer = timer;
		this.clock = clock;
		this.properties = properties;
		this.registry = registry;
		// 0으로 미리 등록해 둔다 — 안 그러면 첫 발생이 Prometheus increase()에 안 잡힌다(AI 리뷰 지적).
		registry.counter("game.playback.tick.retry", "outcome", "retried");
		registry.counter("game.playback.tick.retry", "outcome", "aborted");
		registry.counter("notification.send.failed", "source", "room_notification");
	}

	/**
	 * 게임을 시작하고 gameId를 돌려준다 (F4-1).
	 * 방장만 시작할 수 있고(NOT_HOST), 같이 하기는 2명 이상 모두 연결되어 준비해야 한다. 혼자 하기는 바로 시작한다.
	 * 확인과 시작을 하나의 락으로 묶어, 동시에 두 번 눌러도 게임은 하나만 생긴다(나중 요청은 GAME_ALREADY_STARTED).
	 */
	public String start(Principal principal, String roomId) {
		RoomAccess.View room = roomRegistry.findById(roomId)
				.orElseThrow(() -> new ApiException(ErrorCode.ROOM_NOT_FOUND));
		return room.withLock(() -> {
			if (room.isClosed()) {
				throw new ApiException(ErrorCode.ROOM_NOT_FOUND);
			}
			Seat seat = room.seatOf(principal)
					.orElseThrow(() -> new ApiException(ErrorCode.NOT_IN_ROOM));
			if (!room.isLobby()) {
				throw new ApiException(ErrorCode.GAME_ALREADY_STARTED);
			}
			if (seat.seat() != room.hostSeat()) {
				throw new ApiException(ErrorCode.NOT_HOST);
			}
			List<Seat> seats = room.seats();
			if (room.mode() == GameMode.MULTI && seats.size() < MIN_MULTI_PLAYERS) {
				throw new ApiException(ErrorCode.NOT_ENOUGH_PLAYERS);
			}

			if (room.mode() == GameMode.MULTI && seats.stream().anyMatch(s -> !s.connected() || !s.lobbyReady())) {
				throw new ApiException(ErrorCode.PLAYERS_NOT_READY);
			}

			ActiveGame game = new ActiveGame(room, new GameLoopState(UUID.randomUUID().toString()));
			initializeGame(room, game.gameId());
			roomService.markPlaying(room);
			// 시작도 플레이어 입력이다. 남기지 않으면 오래 열어 둔 혼자 하기 방이 시작하자마자 방치로 정리될 수 있다.
			room.recordActivity(clock.instant());
			gameRegistry.save(game);

			notifyRoom(roomBroadcaster, room.roomId(), GameEvents.GAME_STARTED, GameStartedPayload.of(game.gameId(), seats),
					registry);
			startTurn(game, 1);
			return game.gameId();
		});
	}

	/** 방 락 안에서 초기화를 마친 뒤에만 게임을 등록하고 시작을 알린다. */
	private void initializeGame(RoomAccess.View room, String gameId) {
		for (int i = 0; i < listeners.size(); i++) {
			try {
				listeners.get(i).onGameStart(room, gameId);
			} catch (RuntimeException failure) {
				// 일부 상태를 기록한 뒤 실패했을 수 있어 해당 리스너도 정리에 포함한다.
				for (int j = i; j >= 0; j--) {
					try {
						listeners.get(j).onGameStartFailed(room);
					} catch (RuntimeException cleanup) {
						log.error("게임 시작 취소 실패: roomId={}, listener={}", room.roomId(), listeners.get(j).getClass(), cleanup);
					}
				}
				log.error("게임 초기화 실패: roomId={}, listener={}", room.roomId(), listeners.get(i).getClass(), failure);
				throw new ApiException(ErrorCode.GAME_START_FAILED);
			}
		}
	}

	/**
	 * 준비 완료를 누르거나 취소한다 (F4-3). 사고팔기 단계에서, 그 턴에 대한 요청만 받는다(아니면 PHASE_CLOSED).
	 * 같은 자리의 같은 requestId는 한 번만 반영하고, 다시 오면 아무것도 바꾸지 않고 성공으로 끝낸다 (S8).
	 * 접속 중인 사람이 모두 누르면 사고팔기를 바로 끝낸다.
	 */
	public boolean ready(Principal principal, String gameId, String requestId, int turn, boolean ready) {
		ActiveGame game = findGame(gameId);
		RoomAccess.View room = game.room();
		return room.withLock(() -> {
			if (room.isClosed()) {
				throw new ApiException(ErrorCode.GAME_NOT_FOUND);
			}
			int seat = room.seatOf(principal)
					.orElseThrow(() -> new ApiException(ErrorCode.NOT_IN_GAME))
					.seat();
			GameLoopState state = game.state();
			if (state.isReadyRequestProcessed(seat, requestId)) {
				return false;
			}
			if (state.finished() || state.phase() != Phase.TRADING || state.turn() != turn) {
				throw new ApiException(ErrorCode.PHASE_CLOSED, READY_PHASE_CLOSED_MESSAGE);
			}

			state.markReadyRequestProcessed(seat, requestId);
			if (!state.setReady(seat, ready)) {
				return false;
			}
			room.recordActivity(clock.instant());
			notifyRoom(roomBroadcaster, room.roomId(), GameEvents.READY_UPDATED, new ReadyUpdatedPayload(state.readySeats()),
					registry);
			advanceToPlaybackIfAllConnectedReady(game, state, room);
			return true;
		});
	}

	/** 접속 중인 사람이 모두 준비했으면 지켜보기로 넘긴다. ready()와 reevaluateReadiness()가 같이 쓴다. */
	private void advanceToPlaybackIfAllConnectedReady(ActiveGame game, GameLoopState state, RoomAccess.View room) {
		if (state.allConnectedReady(connectedSeats(room))) {
			enterPhase(game, state.turn(), Phase.PLAYBACK);
		}
	}

	/**
	 * 접속 상태가 바뀌면(F12-2) 그 사람의 방이 지금 사고팔기 중인지 다시 본다 — 접속 중인 사람이
	 * 이미 모두 준비했는데 한 명이 더 끊겨서 "접속 중인 사람 전부 준비됨"이 된 경우, 다음 준비 완료
	 * 요청이 올 때까지 기다리지 않고 바로 지켜보기로 넘어가게 한다.
	 * {@link GameLoopPresenceListener}(SessionPresenceListener를 대신 구현)가 부른다 — 이 클래스 자체는
	 * RoomCloseListener 순서(@Order)만 갖고 SessionPresenceListener 순서에는 끼어들지 않으려는 것이다.
	 * RoomPresenceListener(모듈 3, @Order로 먼저 불림)가 Seat.connected를 이미 바꾼 뒤에 불린다.
	 */
	void reevaluateReadiness(Principal principal, String roomId) {
		if (roomId == null) return;
		gameRegistry.findByRoomId(roomId).ifPresent(game -> {
			RoomAccess.View room = game.room();
			room.withLock(() -> {
				if (room.isClosed() || room.seatOf(principal).isEmpty()) {
					return null;
				}
				GameLoopState state = game.state();
				if (!state.finished() && state.phase() == Phase.TRADING) {
					advanceToPlaybackIfAllConnectedReady(game, state, room);
				}
				return null;
			});
		});
	}

	/** 없는 게임이거나, 방이 정리되어 더 진행할 수 없는 게임이면 GAME_NOT_FOUND. */
	private ActiveGame findGame(String gameId) {
		ActiveGame game = gameRegistry.findById(gameId)
				.orElseThrow(() -> new ApiException(ErrorCode.GAME_NOT_FOUND));
		if (game.room().isClosed()) {
			gameRegistry.remove(game);
			throw new ApiException(ErrorCode.GAME_NOT_FOUND);
		}
		return game;
	}

	/** 진행량은 1배속 시간으로 환산한다. 입력 대기 단계에는 타이머를 만들지 않는다. */
	public boolean changeSpeed(Principal principal, String gameId, String requestId, int speed) {
		ActiveGame game = findGame(gameId);
		RoomAccess.View room = game.room();
		return room.withLock(() -> {
			GameLoopState state = game.state();
			if (room.isClosed()) {
				throw new ApiException(ErrorCode.GAME_NOT_FOUND);
			}
			if (room.seatOf(principal).isEmpty()) {
				throw new ApiException(ErrorCode.NOT_IN_GAME);
			}
			if (room.mode() != GameMode.SINGLE || (speed != 1 && speed != 2)) {
				throw new ApiException(ErrorCode.INVALID_REQUEST);
			}
			if (state.finished()) {
				throw new ApiException(ErrorCode.PHASE_CLOSED, "이미 종료된 게임입니다.");
			}
			if (!state.firstSpeedRequest(requestId) || state.speed() == speed) {
				return false;
			}
			Instant now = clock.instant();
			room.recordActivity(now);
			Instant start = state.phaseStartedAt();
			Instant end = null;
			Duration base = durationOf(state.phase(), room.mode());
			if (base != null) {
				// 만료 직후 타이머가 방 락을 기다리는 경우에도 끝난 시간을 되돌리지 않는다.
				Instant cursor = now.isAfter(state.phaseEndsAt()) ? state.phaseEndsAt() : now;
				Duration played = Duration.between(start, cursor).multipliedBy(state.speed());
				start = cursor.minus(played.dividedBy(speed));
				end = start.plus(base.dividedBy(speed));
			}
			long version = state.rescale(speed, start, end);
			if (state.phase() == Phase.PLAYBACK) {
				scheduleTick(game, version, state.nextWeek());
			} else if (end != null) {
				state.schedule(timer.schedule(end, () -> onPhaseTimer(game, version)));
			}
			notifyRoom(roomBroadcaster, room.roomId(), GameEvents.SPEED_CHANGED,
					new SpeedChangedPayload(speed, end == null ? null : end.toEpochMilli()), registry);
			return true;
		});
	}

	private static Set<Integer> connectedSeats(RoomAccess.View room) {
		return room.seats().stream()
				.filter(Seat::connected)
				.map(Seat::seat)
				.collect(Collectors.toSet());
	}

	/** 혼자 하기는 뉴스·소문을 배포한 뒤 같은 방 락 안에서 곧바로 주문을 허용한다. */
	private void startTurn(ActiveGame game, int turn) {
		enterPhase(game, turn, Phase.NEWS);
		if (game.room().mode() == GameMode.SINGLE) {
			enterPhase(game, turn, Phase.TRADING);
		}
	}

	/**
	 * 새 단계에 들어간다: phaseVersion을 올리고, PHASE_CHANGED를 보내고, 리스너를 부르고, 다음 타이머를 건다.
	 * 방 락 안에서만 부른다.
	 */
	private void enterPhase(ActiveGame game, int turn, Phase phase) {
		RoomAccess.View room = game.room();
		GameLoopState state = game.state();
		Instant now = clock.instant();
		Duration duration = durationOf(phase, room.mode());
		Instant endsAt = duration == null ? null : now.plus(duration.dividedBy(state.speed()));
		long version = state.enter(turn, phase, now, endsAt);

		notifyRoom(roomBroadcaster, room.roomId(), GameEvents.PHASE_CHANGED,
				new PhaseChangedPayload(turn, phase, endsAt == null ? null : endsAt.toEpochMilli()), registry);
		callListeners("onPhaseStart", room.roomId(), game.gameId(), listener -> listener.onPhaseStart(room, turn, phase));

		if (phase == Phase.PLAYBACK) {
			scheduleTick(game, version, 1);
		} else if (endsAt != null) {
			state.schedule(timer.schedule(endsAt, () -> onPhaseTimer(game, version)));
		}
	}

	/** 혼자 하기의 뉴스와 매매에는 타이머가 없다. */
	private Duration durationOf(Phase phase, GameMode mode) {
		return switch (phase) {
			case NEWS -> mode == GameMode.SINGLE ? null : properties.newsDuration();
			case TRADING -> mode == GameMode.SINGLE ? null : properties.tradingDuration();
			case PLAYBACK -> properties.playbackDuration();
		};
	}

	/**
	 * NEWS·TRADING 타이머. 늦게 울린 타이머(지나간 단계)는 무시한다.
	 * 예정 시각(phaseEndsAt) 대비 실제 실행 시각 차이를 지표로 남긴다(F15-2, 이슈 #106). room.withLock 안,
	 * enterPhase가 phaseEndsAt을 덮어쓰기 전에 읽어야 changeSpeed와의 레이스를 피한다.
	 */
	private void onPhaseTimer(ActiveGame game, long version) {
		runTimer(game, version, () -> {
			GameLoopState state = game.state();
			Instant expectedEndsAt = state.phaseEndsAt();
			registry.timer("game.phase.transition.lag").record(Duration.between(expectedEndsAt, clock.instant()));
			Phase next = state.phase() == Phase.NEWS ? Phase.TRADING : Phase.PLAYBACK;
			enterPhase(game, state.turn(), next);
		});
	}

	/**
	 * 지켜보기의 w번째 주. 단계 시작 + 지켜보기 시간 × w / 52 시각에 울린다.
	 * 절대 시각으로 예약하므로 타이머가 조금씩 늦어도 밀림이 쌓이지 않고, 52번째 주가 지켜보기 끝과 겹친다.
	 */
	private void scheduleTick(ActiveGame game, long version, int week) {
		GameLoopState state = game.state();
		Instant at = state.phaseStartedAt()
				.plus(properties.playbackDuration().dividedBy(state.speed())
						.multipliedBy(week).dividedBy(GameRules.WEEKS_PER_TURN));
		state.schedule(timer.schedule(state.nextTickAt(at), () -> onPlaybackTick(game, version, week)));
	}

	/**
	 * 주봉 하나를 알리고 다음 주를 예약한다. 52번째 주를 알린 뒤에 지켜보기를 끝낸다.
	 * 순위(9)는 52번째 틱에서 그 해 순위를 계산하므로, 다음 단계나 게임 끝보다 먼저 불러야 한다.
	 * 리스너를 재시도 때문에 callListeners가 아니라 직접(state.tickListener() 인덱스로) 부르므로,
	 * roomId·gameId MDC도 여기서 따로 채운다(F15-4) — 한 판에서 제일 자주 도는 경로(턴당 52회)라
	 * 빠뜨리면 로그 추적이 제일 아쉬운 지점이 빠진다(AI 리뷰에서 지적됨).
	 */
	private void onPlaybackTick(ActiveGame game, long version, int week) {
		runTimer(game, version, () -> {
			RoomAccess.View room = game.room();
			GameLoopState state = game.state();
			if (!state.isExpectedWeek(week)) {
				return;
			}
			String previousRoomId = MDC.get("roomId");
			String previousGameId = MDC.get("gameId");
			MDC.put("roomId", room.roomId());
			MDC.put("gameId", game.gameId());
			try {
				int turn = state.turn();
				// 이미 끝난 리스너(특히 시세 공개)를 다시 부르지 않는다. 배속 변경 때도 이 위치를 보존한다.
				while (state.tickListener() < listeners.size()) {
					PhaseListener listener = listeners.get(state.tickListener());
					try {
						listener.onPlaybackTick(room, turn, week);
						state.listenerCompleted();
					} catch (RuntimeException failure) {
						int attempt = state.retryTick(clock.instant());
						log.error("주차 처리 실패: gameId={}, turn={}, week={}, listener={}, attempt={}",
								game.gameId(), turn, week, listener.getClass().getName(), attempt, failure);
						boolean aborted = attempt > 3;
						registry.counter("game.playback.tick.retry", "outcome", aborted ? "aborted" : "retried")
								.increment();
						if (aborted) {
							roomService.abortPlayback(room);
						} else {
							scheduleTick(game, version, week);
						}
						return;
					}
				}
				state.completeWeek(week);
				if (week < GameRules.WEEKS_PER_TURN) {
					scheduleTick(game, version, week + 1);
				} else if (turn < GameRules.TURNS) {
					startTurn(game, turn + 1);
				} else {
					finish(game);
				}
			} finally {
				restoreMdc("roomId", previousRoomId);
				restoreMdc("gameId", previousGameId);
			}
		});
	}

	/**
	 * 게임 중인 방이 정리됐다 (지금은 혼자 하기 24시간 방치 정리와 포기뿐). RoomLifecycle가 방 락 안에서 부른다.
	 * 걸린 타이머를 취소하고 게임을 지운 뒤 onGameEnd(room, true)를 6 → 8 → 9 → 10a 순서로 부른다.
	 * 리스너가 방별 상태를 정리할 수 있게 하려는 것이고, 방치 정리되거나 포기한 혼자 하기 판은 10a가 저장하지 않는다 (PRD).
	 * 이미 끝난 게임이거나 게임이 없는 방(대기실)이면 게임만 지우고 onGameEnd는 부르지 않는다.
	 */
	@Override
	public void onRoomClosed(RoomContext room) {
		gameRegistry.findByRoomId(room.roomId()).ifPresent(game -> {
			GameLoopState state = game.state();
			gameRegistry.remove(game);
			if (state.finished()) {
				return;
			}
			state.finish();
			callListeners("onGameEnd", room.roomId(), game.gameId(), listener -> listener.onGameEnd(room, true));
		});
	}

	/** 10턴째 지켜보기가 끝났다. 방을 FINISHED로 바꾸고 참가자의 방 배정을 푼 뒤 onGameEnd를 부른다. */
	private void finish(ActiveGame game) {
		RoomAccess.View room = game.room();
		game.state().finish();
		roomService.finishGame(room);
		callListeners("onGameEnd", room.roomId(), game.gameId(), listener -> listener.onGameEnd(room, false));
	}

	/**
	 * 타이머 작업을 방 락 안에서 실행한다. 예약 뒤에 단계가 바뀌었거나(phaseVersion이 다름) 게임이 끝났으면 무시하고,
	 * 방이 정리됐으면 더 진행하지 않고 게임을 지운다. 타이머 스레드에서 예외가 새어 나가지 않게 로그로 남긴다.
	 */
	private void runTimer(ActiveGame game, long version, Runnable action) {
		RoomAccess.View room = game.room();
		try {
			room.withLock(() -> {
				GameLoopState state = game.state();
				if (room.isClosed()) {
					state.finish();
					gameRegistry.remove(game);
					return null;
				}
				if (state.finished() || state.phaseVersion() != version) {
					return null;
				}
				action.run();
				return null;
			});
		} catch (RuntimeException e) {
			log.error("게임 타이머 처리 실패: roomId={}, gameId={}", room.roomId(), game.gameId(), e);
		}
	}

	/**
	 * 리스너를 6 → 8 → 9 → 10a 순서로 부른다 (F4-4).
	 * 한 리스너가 실패해도 로그만 남기고 다음 리스너를 부른다.
	 * roomId·gameId를 MDC에 채워서, 이 호출로 리스너들이 남기는 로그가 전부 같은 판으로 묶여 보이게 한다(F15-4).
	 */
	private void callListeners(String event, String roomId, String gameId, Consumer<PhaseListener> call) {
		String previousRoomId = MDC.get("roomId");
		String previousGameId = MDC.get("gameId");
		MDC.put("roomId", roomId);
		MDC.put("gameId", gameId);
		try {
			for (PhaseListener listener : listeners) {
				try {
					call.accept(listener);
				} catch (RuntimeException e) {
					log.error("PhaseListener 실패: listener={}, event={}", listener.getClass().getName(), event, e);
				}
			}
		} finally {
			restoreMdc("roomId", previousRoomId);
			restoreMdc("gameId", previousGameId);
		}
	}

	/**
	 * onPlaybackTick이 startTurn/finish를 거쳐 callListeners를 중첩 호출할 수 있어(F15-4), 안쪽 호출이
	 * MDC.clear()로 바깥쪽 값까지 지우지 않도록 비우지 않고 호출 전 값으로 되돌린다(PR 리뷰에서 지적됨).
	 */
	private static void restoreMdc(String key, String previousValue) {
		if (previousValue == null) {
			MDC.remove(key);
		} else {
			MDC.put(key, previousValue);
		}
	}

	@Override
	public String key() {
		return SNAPSHOT_KEY;
	}

	@Override
	public Object snapshotFor(String roomId, int seat) {
		return gameRegistry.findByRoomId(roomId)
				.map(game -> {
					GameLoopState state = game.state();
					Instant endsAt = state.phaseEndsAt();
					return new GameLoopSnapshot(state.turn(), state.phase(),
							endsAt == null ? null : endsAt.toEpochMilli(), state.readySeats(), state.speed());
				})
				.orElse(null);
	}

	/** 테스트용. 돌려받은 상태는 방 락 안에서 읽는다. */
	GameLoopState stateOf(String gameId) {
		return gameRegistry.findById(gameId).map(ActiveGame::state).orElse(null);
	}
}
