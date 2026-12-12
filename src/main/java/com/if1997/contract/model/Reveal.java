package com.if1997.contract.model;

import java.util.List;

/**
 * 게임이 끝난 뒤에 공개하는 것 (F9-2, G3). 6 시장 공개가 만든다: 경제 시나리오와 모든 자리의 소문 진위.
 * 결과 화면 전까지 클라이언트로 보내면 안 된다 (S2).
 */
public record Reveal(Scenario scenario, List<RevealedRumor> rumors) {

	public Reveal {
		rumors = List.copyOf(rumors);
	}
}
