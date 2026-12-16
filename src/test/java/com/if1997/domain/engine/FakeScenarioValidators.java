package com.if1997.domain.engine;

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

	/** 가짜가 아니라 실제 {@link ScenarioValidator}를 그대로 돌리면서 호출 횟수만 센다 — 재시도 횟수 회귀 테스트용. */
	static CountingValidator countingReal() {
		return new CountingValidator() {
			private final ScenarioValidator real = new ScenarioValidator();

			@Override
			List<String> validate(GameScript script) {
				callCount++;
				return real.validate(script);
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
