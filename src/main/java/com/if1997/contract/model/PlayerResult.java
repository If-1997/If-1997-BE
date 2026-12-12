package com.if1997.contract.model;

/**
 * 한 자리의 최종 결과. game_players 테이블의 컬럼과 대응한다.
 * 금액은 원 단위 long이다. rank는 밀집 순위(자산이 같으면 같은 순위, 다음 순위는 건너뛰지 않음)다.
 */
public record PlayerResult(
		int seat,
		Principal principal,
		String nickname,
		long finalCash,
		long finalAsset,
		int rank,
		Outcome outcome,
		boolean finishedConnected) {
}
