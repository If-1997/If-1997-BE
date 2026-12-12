package com.if1997.contract.model;

import java.util.List;

/**
 * 10턴을 끝까지 마친 게임 한 판의 결과 (9 → 10a).
 * players는 순위 순서(같은 순위면 자리 번호 순서)다. seed는 9가 알지 못하므로 담지 않는다.
 */
public record GameResult(String gameId, String roomId, GameMode mode, Reveal reveal, List<PlayerResult> players) {

	public GameResult {
		players = List.copyOf(players);
	}
}
