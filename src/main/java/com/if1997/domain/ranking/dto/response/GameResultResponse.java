package com.if1997.domain.ranking.dto.response;

import java.util.List;

import com.if1997.contract.model.GameResult;
import com.if1997.contract.model.Outcome;
import com.if1997.contract.model.PlayerResult;
import com.if1997.contract.model.RevealedRumor;
import com.if1997.contract.model.Scenario;

/**
 * GET /api/games/{gameId}/result 응답: 최종 순위, outcome, 시나리오, 소문 진위.
 * 시나리오와 소문 진위는 미래 정보라 10턴을 끝까지 마친 뒤에만 이 응답으로 나간다 (S2).
 * 소문 진위는 요청한 사람이 받은 소문만 담는다. 다른 사람의 비밀 소문은 끝난 뒤에도 보여 주지 않는다.
 */
public record GameResultResponse(
		String gameId,
		List<FinalRanking> rankings,
		Scenario scenario,
		List<RevealedRumor> rumors) {

	public record FinalRanking(int seat, String nickname, long asset, int rank, Outcome outcome) {

		static FinalRanking from(PlayerResult player) {
			return new FinalRanking(player.seat(), player.nickname(), player.finalAsset(), player.rank(),
					player.outcome());
		}
	}

	/** requesterSeat는 요청한 사람의 자리 번호다. 그 자리가 받은 소문의 진위만 담는다. */
	public static GameResultResponse from(GameResult result, int requesterSeat) {
		return new GameResultResponse(
				result.gameId(),
				result.players().stream().map(FinalRanking::from).toList(),
				result.reveal().scenario(),
				result.reveal().rumors().stream().filter(rumor -> rumor.seat() == requesterSeat).toList());
	}
}
