package com.if1997.contract.model;

/** 10턴 뒤 최종 자산으로 정하는 결과 (F9-2). game_players.outcome과 1:1로 대응한다. */
public enum Outcome {
	/** 생존: 3,000만 원 이상. */
	SURVIVED,
	/** 겨우 버팀: 1,000만 원 이상 3,000만 원 미만. */
	BARELY,
	/** 파산: 1,000만 원 미만. */
	BANKRUPT
}
