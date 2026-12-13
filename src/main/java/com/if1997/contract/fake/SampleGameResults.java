package com.if1997.contract.fake;

import java.util.List;

import com.if1997.contract.model.Direction;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.GameResult;
import com.if1997.contract.model.Outcome;
import com.if1997.contract.model.PlayerResult;
import com.if1997.contract.model.Reveal;
import com.if1997.contract.model.RevealedRumor;
import com.if1997.contract.model.Seat;

/**
 * GameResult(9 → 10a)의 샘플 결과 객체 (PRD "모듈 사이 인터페이스").
 * 진짜 GameResultView(9)가 이미 빈으로 있으므로 빈으로 등록하지 않고, 10a 테스트에서 sample()로 만들어 쓴다.
 * FixedRoomContext.twoPlayers()의 두 자리가 각각 생존과 파산으로 끝난 판이다.
 */
public final class SampleGameResults {

	public static final String GAME_ID = "00000000-0000-0000-0000-0000000000a1";

	private SampleGameResults() {
	}

	public static GameResult sample() {
		List<Seat> seats = FixedRoomContext.twoPlayers().seats();
		Seat first = seats.get(0);
		Seat second = seats.get(1);
		return new GameResult(GAME_ID, FixedRoomContext.ROOM_ID, GameMode.MULTI,
				new Reveal(FixedMarketView.FIXED_SCENARIO, List.of(
						new RevealedRumor(1, first.seat(), "TAESAN", Direction.UP, true),
						new RevealedRumor(1, second.seat(), "DAON", Direction.DOWN, false))),
				List.of(
						new PlayerResult(first.seat(), first.principal(), first.nickname(),
								2_000_000L, 15_000_000L, 1, Outcome.SURVIVED, true),
						new PlayerResult(second.seat(), second.principal(), second.nickname(),
								1_000_000L, 1_000_000L, 2, Outcome.BANKRUPT, true)));
	}
}
