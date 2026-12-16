package com.if1997.contract.result;

import java.util.Optional;

import com.if1997.contract.model.GameResult;

/**
 * 모듈 9 순위·결과가 만들고 10a 결과 저장이 쓴다.
 * 10턴을 끝까지 마친 게임만 결과가 있다. 진행 중이거나 중단된 게임은 비어 있다.
 * PhaseListener 호출 순서가 9 → 10a라서, 10a의 onGameEnd에서는 이미 결과가 들어 있다.
 */
public interface GameResultView {

	Optional<GameResult> result(String gameId);
}
