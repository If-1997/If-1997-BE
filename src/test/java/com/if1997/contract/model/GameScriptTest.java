package com.if1997.contract.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class GameScriptTest {

	private GameScript sample() {
		Scenario scenario = new Scenario(CrisisSeverity.NORMAL, RecoverySpeed.FAST, BoomSector.EXPORT);

		Map<String, List<Candle>> candles = new LinkedHashMap<>();
		candles.put("NEULBOM", new java.util.ArrayList<>(List.of(new Candle(1, 10_000, 10_000, 10_000, 10_000))));

		Map<Integer, List<NewsEvent>> news = new LinkedHashMap<>();
		news.put(1, new java.util.ArrayList<>());

		Map<Integer, List<RumorEvent>> rumors = new LinkedHashMap<>();
		rumors.put(1, new java.util.ArrayList<>());

		Map<String, Integer> defaults = new LinkedHashMap<>();
		defaults.put("TAESAN", 300);

		return new GameScript(scenario, candles, news, rumors, defaults);
	}

	@Test
	void candles_뉴스_소문_안의_리스트는_수정할_수_없다() {
		GameScript script = sample();

		assertThatThrownBy(() -> script.candles().get("NEULBOM").add(new Candle(2, 1, 1, 1, 1)))
				.isInstanceOf(UnsupportedOperationException.class);
		assertThatThrownBy(() -> script.news().get(1).add(null)).isInstanceOf(UnsupportedOperationException.class);
		assertThatThrownBy(() -> script.rumors().get(1).add(null)).isInstanceOf(UnsupportedOperationException.class);
	}

	@Test
	void 바깥_맵도_수정할_수_없다() {
		GameScript script = sample();

		assertThatThrownBy(() -> script.candles().put("BYEOLBIT", List.of()))
				.isInstanceOf(UnsupportedOperationException.class);
	}

	@Test
	void 생성자에_넘긴_원본_리스트를_나중에_바꿔도_GameScript는_영향받지_않는다() {
		List<Candle> original = new java.util.ArrayList<>(List.of(new Candle(1, 10_000, 10_000, 10_000, 10_000)));
		Map<String, List<Candle>> candles = new LinkedHashMap<>();
		candles.put("NEULBOM", original);

		GameScript script = new GameScript(
				new Scenario(CrisisSeverity.NORMAL, RecoverySpeed.FAST, BoomSector.EXPORT),
				candles,
				Map.of(),
				Map.of(),
				Map.of());

		original.add(new Candle(2, 1, 1, 1, 1));

		assertThat(script.candles().get("NEULBOM")).hasSize(1);
	}

	@Test
	void defaults_맵은_수정할_수_없다() {
		GameScript script = sample();

		assertThatThrownBy(() -> script.defaults().put("X", 1)).isInstanceOf(UnsupportedOperationException.class);
	}

	@Test
	void 생성자에_넘긴_원본_defaults_맵을_나중에_바꿔도_GameScript는_영향받지_않는다() {
		Map<String, Integer> originalDefaults = new LinkedHashMap<>();
		originalDefaults.put("TAESAN", 300);

		GameScript script = new GameScript(
				new Scenario(CrisisSeverity.NORMAL, RecoverySpeed.FAST, BoomSector.EXPORT),
				Map.of(),
				Map.of(),
				Map.of(),
				originalDefaults);

		originalDefaults.put("DAON", 400);

		assertThat(script.defaults()).hasSize(1);
	}
}
