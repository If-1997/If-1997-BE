package com.if1997.contract.game;

import com.if1997.contract.model.GameScript;

/**
 * 모듈 5 주가 엔진이 만든다. 같은 seed는 항상 같은 GameScript를 낸다 (S4).
 */
public interface GameScriptGenerator {

	GameScript generate(long seed, int seatCount);
}
