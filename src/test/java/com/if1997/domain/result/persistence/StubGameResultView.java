package com.if1997.domain.result.persistence;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import com.if1997.contract.model.GameResult;
import com.if1997.contract.result.GameResultView;

/** 정해 둔 gameId만 결과가 있는 척하는 테스트용 결과 저장소. */
class StubGameResultView implements GameResultView {

	private final Map<String, GameResult> results = new HashMap<>();

	void put(GameResult result) {
		results.put(result.gameId(), result);
	}

	@Override
	public Optional<GameResult> result(String gameId) {
		return Optional.ofNullable(results.get(gameId));
	}
}
