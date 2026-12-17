package com.if1997.domain.ranking.service;

import static com.if1997.global.notification.RoomNotifications.notifyRoom;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;

import io.micrometer.core.instrument.MeterRegistry;

import com.if1997.contract.event.RoomBroadcaster;
import com.if1997.contract.game.PhaseListener;
import com.if1997.contract.game.PhaseListenerOrder;
import com.if1997.contract.game.SnapshotPart;
import com.if1997.contract.ledger.LedgerView;
import com.if1997.contract.market.MarketView;
import com.if1997.contract.model.GameResult;
import com.if1997.contract.model.GameRules;
import com.if1997.contract.model.Phase;
import com.if1997.contract.model.PlayerResult;
import com.if1997.contract.model.Portfolio;
import com.if1997.contract.model.Seat;
import com.if1997.contract.room.RoomContext;
import com.if1997.domain.ranking.dto.event.GameFinishedPayload;
import com.if1997.domain.ranking.dto.event.RankingUpdatedPayload;

/**
 * 순위·결과 (모듈 9, F9-1, F9-2). 게임 루프(4)가 방 락 안에서 PhaseListener로 부른다.
 *
 * <ul>
 * <li>매 턴 지켜보기의 52번째 틱(onPlaybackTick(turn, 52))에서 그 해 마지막 종가로 자산과 순위를 계산하고
 * RANKING_UPDATED를 보낸다. 게임 루프는 52번째 틱을 부른 뒤에 다음 단계로 넘기거나 onGameEnd를 부른다.</li>
 * <li>정상 종료(onGameEnd(false))에서는 마지막 턴(10턴)의 순위를 장부에서 다시 계산해 outcome과 결과 공개를 붙여
 * 결과로 남기고 GAME_FINISHED를 보낸다. 52번째 틱에서 계산한 순위에 기대지 않으므로, 틱이 먼저 오지 않았거나
 * 그때 계산이 실패했어도 결과가 생긴다.</li>
 * <li>중단(onGameEnd(true))이면 결과를 남기지 않는다. 어느 쪽이든 끝나면 방의 순위 상태를 지운다.</li>
 * </ul>
 *
 * 호출 순서 6 → 8 → 9 → 10a는 게임 루프가 @Order(PhaseListenerOrder)로 정렬해 지킨다.
 */
@Service
@Order(PhaseListenerOrder.RANKING)
public class RankingService implements PhaseListener, SnapshotPart {

	private static final Logger log = LoggerFactory.getLogger(RankingService.class);

	/** 1턴 = 주봉 52개 (G4). 이 주의 종가가 그 해 종가다. */
	static final int LAST_WEEK_OF_YEAR = GameRules.WEEKS_PER_TURN;
	/** 게임은 10턴이다 (G4). 이 턴의 순위가 최종 순위다. */
	static final int FINAL_TURN = GameRules.TURNS;
	static final String SNAPSHOT_KEY = "ranking";

	private final MarketView marketView;
	private final LedgerView ledgerView;
	private final RoomBroadcaster roomBroadcaster;
	private final GameResultStore gameResultStore;
	private final ConcurrentMap<String, RankingState> statesByRoomId = new ConcurrentHashMap<>();
	private final MeterRegistry registry;

	public RankingService(MarketView marketView, LedgerView ledgerView, RoomBroadcaster roomBroadcaster,
			GameResultStore gameResultStore, MeterRegistry registry) {
		this.marketView = marketView;
		this.ledgerView = ledgerView;
		this.roomBroadcaster = roomBroadcaster;
		this.gameResultStore = gameResultStore;
		this.registry = registry;
		// 0으로 미리 등록해 둔다 — 안 그러면 첫 발생이 Prometheus increase()에 안 잡힌다(AI 리뷰 지적).
		registry.counter("game.request.orphaned", "listener", "RankingService", "event", "playbackTick");
		registry.counter("game.request.orphaned", "listener", "RankingService", "event", "gameEnd");
		registry.counter("notification.send.failed", "source", "room_notification");
	}

	/** 게임이 이미 끝났거나 시작 전인데 요청이 온 경우를 listener·event 태그로 모은다(F15-2, 이슈 #106). */
	private void orphanedRequest(String event) {
		registry.counter("game.request.orphaned", "listener", "RankingService", "event", event).increment();
	}

	@Override
	public void onGameStart(RoomContext room, String gameId) {
		statesByRoomId.put(room.roomId(), new RankingState(gameId));
	}

	@Override
	public void onGameStartFailed(RoomContext room) {
		statesByRoomId.remove(room.roomId());
	}

	@Override
	public void onPhaseStart(RoomContext room, int turn, Phase phase) {
		// 순위는 지켜보기의 마지막 틱에서만 바뀐다.
	}

	@Override
	public void onPlaybackTick(RoomContext room, int turn, int week) {
		if (week != LAST_WEEK_OF_YEAR) {
			return;
		}
		RankingState state = statesByRoomId.get(room.roomId());
		if (state == null) {
			orphanedRequest("playbackTick");
			log.warn("시작하지 않은 게임의 순위 요청: roomId={}, turn={}", room.roomId(), turn);
			return;
		}
		room.withLock(() -> {
			Ranking ranking = rankAt(room, turn);
			state.latest = ranking;
			notifyRoom(roomBroadcaster, room.roomId(), RankingEvents.RANKING_UPDATED, RankingUpdatedPayload.from(ranking),
					registry);
			return null;
		});
	}

	@Override
	public void onGameEnd(RoomContext room, boolean aborted) {
		RankingState state = statesByRoomId.get(room.roomId());
		if (state == null) {
			orphanedRequest("gameEnd");
			log.warn("시작하지 않은 게임의 종료 요청: roomId={}, aborted={}", room.roomId(), aborted);
			return;
		}
		try {
			if (aborted) {
				return;
			}
			room.withLock(() -> {
				GameResult result = finalResult(room, state.gameId, rankAt(room, FINAL_TURN));
				// 결과를 먼저 남긴 뒤에 알린다. GAME_FINISHED를 받은 클라이언트가 바로 /result를 불러도 결과가 있게 하려는 것이다.
				gameResultStore.save(result);
				notifyRoom(roomBroadcaster, room.roomId(), RankingEvents.GAME_FINISHED, new GameFinishedPayload(state.gameId),
						registry);
				return null;
			});
		} finally {
			// 계산이 실패해도 끝난 게임의 상태는 남기지 않는다. 그 사이 같은 방에서 새 게임이 시작됐으면 지우지 않는다.
			statesByRoomId.remove(room.roomId(), state);
		}
	}

	/** 이 방의 순위 상태가 남아 있는지. 게임이 끝난 뒤 지워졌는지 테스트에서 확인한다. */
	boolean hasState(String roomId) {
		return statesByRoomId.containsKey(roomId);
	}

	@Override
	public String key() {
		return SNAPSHOT_KEY;
	}

	/** 1턴도 안 끝나 latest가 없으면(아직 순위를 모름) null — 다른 모듈의 "상태 없음→null" 규칙과 통일. */
	@Override
	public Object snapshotFor(String roomId, int seat) {
		RankingState state = statesByRoomId.get(roomId);
		if (state == null || state.latest == null) {
			return null;
		}
		return RankingUpdatedPayload.from(state.latest);
	}

	/** 그 해 마지막 종가로 모든 자리의 자산을 계산하고 순위를 매긴다. */
	private Ranking rankAt(RoomContext room, int turn) {
		String roomId = room.roomId();
		List<SeatAsset> assets = new ArrayList<>();
		for (Seat seat : room.seats()) {
			Portfolio portfolio = ledgerView.portfolio(roomId, seat.seat());
			long asset = AssetCalculator.assetOf(portfolio, code -> yearEndClose(roomId, code, turn));
			assets.add(new SeatAsset(seat.seat(), seat.nickname(), portfolio.cash(), asset));
		}
		return new Ranking(turn, RankingCalculator.rank(assets));
	}

	/** 그 해 52번째 주의 종가. 부도 종목은 0원이다. */
	private long yearEndClose(String roomId, String companyCode, int turn) {
		if (marketView.isDefaulted(roomId, companyCode, turn, LAST_WEEK_OF_YEAR)) {
			return 0L;
		}
		return marketView.revealedClose(roomId, companyCode, turn, LAST_WEEK_OF_YEAR);
	}

	private GameResult finalResult(RoomContext room, String gameId, Ranking ranking) {
		Map<Integer, Seat> seatsByNumber = room.seats().stream()
				.collect(Collectors.toMap(Seat::seat, Function.identity()));
		List<PlayerResult> players = ranking.seats().stream()
				.map(ranked -> {
					Seat seat = seatsByNumber.get(ranked.seat());
					return new PlayerResult(ranked.seat(), seat.principal(), ranked.nickname(), ranked.cash(),
							ranked.asset(), ranked.rank(), RankingCalculator.outcomeOf(ranked.asset()),
							seat.connected());
				})
				.toList();
		return new GameResult(gameId, room.roomId(), room.mode(), marketView.reveal(room.roomId()), players);
	}

	/** 방 하나의 순위 상태. latest는 방 락 안에서만 바꾸고, 스냅샷(SnapshotPart "ranking", 후속)에서 읽는다. */
	private static final class RankingState {

		private final String gameId;
		private volatile Ranking latest;

		private RankingState(String gameId) {
			this.gameId = gameId;
		}
	}
}
