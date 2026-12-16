package com.if1997.domain.ranking.service;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.springframework.stereotype.Component;

import com.if1997.contract.model.GameResult;
import com.if1997.contract.result.GameResultView;

/**
 * 끝난 게임의 결과를 gameId로 보관한다. 서버를 재시작하면 비워진다.
 * 지금은 지우지 않는다. DB 저장(10a)과 기록 조회(10b)가 생기면 보관 기간을 다시 정한다.
 */
@Component
public class GameResultStore implements GameResultView {

	private final ConcurrentMap<String, GameResult> resultsByGameId = new ConcurrentHashMap<>();

	void save(GameResult result) {
		resultsByGameId.put(result.gameId(), result);
	}

	@Override
	public Optional<GameResult> result(String gameId) {
		return Optional.ofNullable(resultsByGameId.get(gameId));
	}
}
