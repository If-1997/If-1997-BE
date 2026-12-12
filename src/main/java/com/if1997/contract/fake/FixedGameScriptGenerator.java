package com.if1997.contract.fake;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.if1997.contract.GameScriptGenerator;
import com.if1997.contract.model.BoomSector;
import com.if1997.contract.model.Candle;
import com.if1997.contract.model.CrisisSeverity;
import com.if1997.contract.model.GameScript;
import com.if1997.contract.model.RecoverySpeed;
import com.if1997.contract.model.Scenario;

/**
 * 모듈 5 주가 엔진의 가짜 구현 (PRD "고정 가격과 고정 뉴스를 돌려주는 구현").
 * 어느 seed든 같은 시나리오와 고정 가격의 캔들 520개를 돌려주고, 뉴스·소문은 비워 둔다.
 */
@Component
@Profile("fake")
public class FixedGameScriptGenerator implements GameScriptGenerator {

	public static final long FIXED_PRICE = 10_000L;
	private static final int TOTAL_WEEKS = 520;
	private static final List<String> COMPANY_CODES =
			List.of("NEULBOM", "BYEOLBIT", "TAESAN", "DAON", "ONNURI", "PUREUN");

	@Override
	public GameScript generate(long seed, int seatCount) {
		Scenario scenario = new Scenario(CrisisSeverity.NORMAL, RecoverySpeed.FAST, BoomSector.EXPORT);

		Map<String, List<Candle>> candles = new LinkedHashMap<>();
		for (String code : COMPANY_CODES) {
			candles.put(code, fixedCandles());
		}

		return new GameScript(scenario, candles, Map.of(), Map.of(), Map.of());
	}

	private List<Candle> fixedCandles() {
		List<Candle> weeks = new ArrayList<>(TOTAL_WEEKS);
		for (int week = 1; week <= TOTAL_WEEKS; week++) {
			weeks.add(new Candle(week, FIXED_PRICE, FIXED_PRICE, FIXED_PRICE, FIXED_PRICE));
		}
		return weeks;
	}
}
