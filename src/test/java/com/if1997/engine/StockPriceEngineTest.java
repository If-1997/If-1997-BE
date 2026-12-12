package com.if1997.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.if1997.contract.model.BoomSector;
import com.if1997.contract.model.Candle;
import com.if1997.contract.model.GameScript;
import com.if1997.contract.model.NewsEvent;
import com.if1997.contract.model.NewsTarget;
import com.if1997.contract.model.RumorEvent;
import com.if1997.contract.model.Scenario;

class StockPriceEngineTest {

	private final StockPriceEngine engine = new StockPriceEngine();

	@Test
	void 같은_seed로_생성하면_항상_같은_결과가_나온다() {
		GameScript a = engine.generate(42L, 4);
		GameScript b = engine.generate(42L, 4);

		assertThat(a).isEqualTo(b);
	}

	@Test
	void 많은_seed에서_18가지_시나리오_조합이_모두_나온다() {
		Set<Scenario> scenarios = new HashSet<>();
		for (long seed = 0; seed < 2000; seed++) {
			scenarios.add(engine.generate(seed, 4).scenario());
		}

		assertThat(scenarios).hasSize(18);
	}

	@Test
	void 회사마다_주봉이_520개_생성된다() {
		GameScript script = engine.generate(1L, 4);

		for (Company company : Company.values()) {
			assertThat(script.candles().get(company.code())).hasSize(520);
		}
	}

	@Test
	void 일턴_일주차_시가는_회사의_basePrice다() {
		GameScript script = engine.generate(1L, 4);

		for (Company company : Company.values()) {
			Candle firstWeek = script.candles().get(company.code()).get(0);
			assertThat(firstWeek.open()).isEqualTo(company.basePrice());
		}
	}

	@Test
	void 매주_시가는_이전_주_종가와_같다() {
		GameScript script = engine.generate(7L, 4);

		for (Company company : Company.values()) {
			List<Candle> weeks = script.candles().get(company.code());
			for (int i = 1; i < weeks.size(); i++) {
				assertThat(weeks.get(i).open()).isEqualTo(weeks.get(i - 1).close());
			}
		}
	}

	@Test
	void 모든_캔들의_저가와_고가는_시가_종가를_포함한다() {
		for (long seed = 0; seed < 50; seed++) {
			GameScript script = engine.generate(seed, 4);
			for (Company company : Company.values()) {
				for (Candle candle : script.candles().get(company.code())) {
					assertThat(candle.low()).isLessThanOrEqualTo(Math.min(candle.open(), candle.close()));
					assertThat(candle.high()).isGreaterThanOrEqualTo(Math.max(candle.open(), candle.close()));
				}
			}
		}
	}

	@Test
	void 턴마다_뉴스는_2개다() {
		GameScript script = engine.generate(3L, 4);

		for (int year = 1; year <= 10; year++) {
			assertThat(script.news().get(year)).hasSize(2);
		}
	}

	@Test
	void 턴마다_자리_수만큼_소문이_생성된다() {
		for (int seatCount : List.of(1, 2, 3, 4)) {
			GameScript script = engine.generate(5L, seatCount);
			for (int year = 1; year <= 10; year++) {
				assertThat(script.rumors().get(year)).hasSize(seatCount);
			}
		}
	}

	@Test
	void 소문은_진짜와_가짜가_둘_다_나온다() {
		boolean sawGenuine = false;
		boolean sawFake = false;
		for (long seed = 0; seed < 200 && !(sawGenuine && sawFake); seed++) {
			GameScript script = engine.generate(seed, 4);
			for (List<RumorEvent> yearRumors : script.rumors().values()) {
				for (RumorEvent rumor : yearRumors) {
					if (rumor.genuine()) {
						sawGenuine = true;
					} else {
						sawFake = true;
					}
				}
			}
		}

		assertThat(sawGenuine).isTrue();
		assertThat(sawFake).isTrue();
	}

	@Test
	void 같은_seed는_인원수와_무관하게_시나리오와_뉴스가_같다() {
		GameScript twoSeats = engine.generate(99L, 2);
		GameScript fourSeats = engine.generate(99L, 4);

		assertThat(fourSeats.scenario()).isEqualTo(twoSeats.scenario());
		assertThat(fourSeats.news()).isEqualTo(twoSeats.news());
	}

	@Test
	void seatCount가_음수여도_예외_없이_빈_소문_리스트를_반환한다() {
		GameScript script = engine.generate(1L, -1);

		for (int year = 1; year <= 10; year++) {
			assertThat(script.rumors().get(year)).isEmpty();
		}
	}

	@Test
	void seatCount가_0이어도_예외없이_빈_소문_리스트를_반환한다() {
		GameScript script = engine.generate(1L, 0);

		for (int year = 1; year <= 10; year++) {
			assertThat(script.rumors().get(year)).isEmpty();
		}
	}

	@Test
	void SECTOR_뉴스는_같은_뜨는_업종의_회사_전부에_적용된다() {
		assertThat(engine.companiesInBoomSector(BoomSector.EXPORT)).hasSize(2);
		assertThat(engine.companiesInBoomSector(BoomSector.DOMESTIC)).hasSize(3);
		assertThat(engine.companiesInBoomSector(BoomSector.INTERNET)).hasSize(1);
	}

	@Test
	void SECTOR_뉴스의_targetId는_회사_코드가_아니라_뜨는_업종_이름이다() {
		Set<String> boomSectorNames = new HashSet<>();
		for (BoomSector boomSector : BoomSector.values()) {
			boomSectorNames.add(boomSector.name());
		}

		boolean sawSectorNews = false;
		for (long seed = 0; seed < 200; seed++) {
			GameScript script = engine.generate(seed, 4);
			for (List<NewsEvent> yearNews : script.news().values()) {
				for (NewsEvent news : yearNews) {
					if (news.target() == NewsTarget.SECTOR) {
						sawSectorNews = true;
						assertThat(news.targetId()).isIn(boomSectorNames);
					}
				}
			}
		}

		assertThat(sawSectorNews).isTrue();
	}
}
