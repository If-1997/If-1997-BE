package com.if1997.engine;

import java.util.List;

import com.if1997.contract.model.GameScript;

/** 재시도 로직을 Mockito 없이 테스트하기 위한, 손으로 짠 {@link ScenarioValidator} 가짜들. */
final class FakeScenarioValidators {

	private FakeScenarioValidators() {
	}

	static ScenarioValidator alwaysValid() {
		return new ScenarioValidator() {
			@Override
			List<String> validate(GameScript script) {
				return List.of();
			}
		};
	}

	static CountingValidator alwaysFails() {
		return new CountingValidator() {
			@Override
			List<String> validate(GameScript script) {
				callCount++;
				return List.of("항상 실패하는 가짜 검증기");
			}
		};
	}

	static ScenarioValidator failsOnFirstCallThenValid() {
		return new ScenarioValidator() {
			private boolean first = true;

			@Override
			List<String> validate(GameScript script) {
				if (first) {
					first = false;
					return List.of("첫 호출에서만 실패하는 가짜 검증기");
				}
				return List.of();
			}
		};
	}

	abstract static class CountingValidator extends ScenarioValidator {
		int callCount;
	}
}
