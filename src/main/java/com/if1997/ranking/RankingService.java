package com.if1997.ranking;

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

import com.if1997.contract.LedgerView;
import com.if1997.contract.MarketView;
import com.if1997.contract.PhaseListener;
import com.if1997.contract.RoomBroadcaster;
import com.if1997.contract.RoomContext;
import com.if1997.contract.model.GameResult;
import com.if1997.contract.model.Phase;
import com.if1997.contract.model.PlayerResult;
import com.if1997.contract.model.Portfolio;
import com.if1997.contract.model.Seat;
import com.if1997.ranking.dto.GameFinishedPayload;
import com.if1997.ranking.dto.RankingUpdatedPayload;

/**
 * 순위·결과 (모듈 9, F9-1, F9-2). 게임 루프(4)가 방 락 안에서 PhaseListener로 부른다.
 *
 * <ul>
 * <li>매 턴 지켜보기의 52번째 틱(onPlaybackTick(turn, 52))에서 그 해 마지막 종가로 자산과 순위를 계산하고
 * RANKING_UPDATED를 보낸다. 게임 루프는 52번째 틱을 부른 뒤에 다음 단계로 넘기거나 onGameEnd를 부른다.</li>
 * <li>정상 종료(onGameEnd(false))에서는 마지막 턴의 순위를 다시 계산해 outcome과 결과 공개를 붙여 결과로 남기고
 * GAME_FINISHED를 보낸다. 마지막 틱 뒤에 바뀐 장부가 있어도(예: 긴급 매도, P2) 최종 결과에 반영하기 위해서다.</li>
 * <li>중단(onGameEnd(true))이면 결과를 남기지 않는다.</li>
 * </ul>
 *
 * 호출 순서는 6 → 8 → 9 → 10a다. 900은 게임 루프의 PhaseListenerOrder.RANKING과 같은 값이다 (#40이 머지되면 그 상수로 바꾼다).
 */
@Service
@Order(900)
public class RankingService implements PhaseListener {

	private static final Logger log = LoggerFactory.getLogger(RankingService.class);

	/** 1턴 = 주봉 52개 (G4). 이 주의 종가가 그 해 종가다. */
	static final int LAST_WEEK_OF_YEAR = 52;

	private final MarketView marketView;
	private final LedgerView ledgerView;
	private final RoomBroadcaster roomBroadcaster;
	private final GameResultStore gameResultStore;
	private final ConcurrentMap<String, RankingState> statesByRoomId = new ConcurrentHashMap<>();

	public RankingService(MarketView marketView, LedgerView ledgerView, RoomBroadcaster roomBroadcaster,
			GameResultStore gameResultStore) {
		this.marketView = marketView;
		this.ledgerView = ledgerView;
		this.roomBroadcaster = roomBroadcaster;
		this.gameResultStore = gameResultStore;
	}

	@Override
	public void onGameStart(RoomContext room, String gameId) {
		statesByRoomId.put(room.roomId(), new RankingState(gameId));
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
			log.warn("시작하지 않은 게임의 순위 요청: roomId={}, turn={}", room.roomId(), turn);
			return;
		}
		room.withLock(() -> {
			Ranking ranking = rankAt(room, turn);
			state.latest = ranking;
			notifyRoom(room.roomId(), RankingEvents.RANKING_UPDATED, RankingUpdatedPayload.from(ranking));
			return null;
		});
	}

	@Override
	public void onGameEnd(RoomContext room, boolean aborted) {
		RankingState state = statesByRoomId.remove(room.roomId());
		if (aborted || state == null) {
			return;
		}
		Ranking last = state.latest;
		if (last == null) {
			log.error("순위가 한 번도 계산되지 않은 채 게임이 끝났습니다: roomId={}, gameId={}", room.roomId(), state.gameId);
			return;
		}
		room.withLock(() -> {
			GameResult result = finalResult(room, state.gameId, rankAt(room, last.turn()));
			// 결과를 먼저 남긴 뒤에 알린다. GAME_FINISHED를 받은 클라이언트가 바로 /result를 불러도 결과가 있게 하려는 것이다.
			gameResultStore.save(result);
			notifyRoom(room.roomId(), RankingEvents.GAME_FINISHED, new GameFinishedPayload(state.gameId));
			return null;
		});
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

	/** 방 전체에 알린다. 실패해도 계산한 순위·결과를 되돌리지 않고 로그만 남긴다 (RoomService.notifyRoom과 같은 이유). */
	private void notifyRoom(String roomId, String type, Object payload) {
		try {
			roomBroadcaster.toRoom(roomId, type, payload);
		} catch (RuntimeException e) {
			log.warn("방 알림 전송 실패: roomId={}, type={}", roomId, type, e);
		}
	}

	/** 방 하나의 순위 상태. latest는 방 락 안에서만 바꾼다. */
	private static final class RankingState {

		private final String gameId;
		private volatile Ranking latest;

		private RankingState(String gameId) {
			this.gameId = gameId;
		}
	}
}
