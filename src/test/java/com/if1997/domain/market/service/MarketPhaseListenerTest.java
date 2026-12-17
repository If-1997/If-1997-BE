package com.if1997.domain.market.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.RecordComponent;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.fake.FixedRoomContext;
import com.if1997.contract.fake.RecordingRoomBroadcaster;
import com.if1997.contract.fake.RecordingRoomBroadcaster.Sent;
import com.if1997.contract.game.GameScriptGenerator;
import com.if1997.contract.market.MarketContent;
import com.if1997.contract.model.BoomSector;
import com.if1997.contract.model.Candle;
import com.if1997.contract.model.CrisisSeverity;
import com.if1997.contract.model.Direction;
import com.if1997.contract.model.GameScript;
import com.if1997.contract.model.NewsEvent;
import com.if1997.contract.model.NewsTarget;
import com.if1997.contract.model.Phase;
import com.if1997.contract.model.RecoverySpeed;
import com.if1997.contract.model.Reveal;
import com.if1997.contract.model.RevealedRumor;
import com.if1997.contract.model.RumorEvent;
import com.if1997.contract.model.Scenario;
import com.if1997.domain.content.ContentService;
import com.if1997.domain.engine.ScenarioConfig;
import com.if1997.domain.engine.StockPriceEngine;
import com.if1997.domain.market.dto.event.CandlePayload;
import com.if1997.domain.market.dto.event.CompanyDefaultedPayload;
import com.if1997.domain.market.dto.event.NewsPublishedPayload;
import com.if1997.domain.market.dto.event.RumorReceivedPayload;

class MarketPhaseListenerTest {

	/** 테스트를 재현 가능하게 만드는 고정 seed. 엔진 자체는 그대로 쓰되, 바깥에서 받은 seed를 무시하고 이 값으로 고정한다. */
	private static final long FIXED_SEED = 42L;
	private static final int WEEKS_PER_TURN = 52;

	private final RecordingRoomBroadcaster broadcaster = new RecordingRoomBroadcaster();
	private final ContentService contentService =
			new ContentService(new ObjectMapper(), new CompanyService(new ObjectMapper()));

	private MarketPhaseListener listenerWithSeed(long seed) {
		StockPriceEngine engine = new StockPriceEngine();
		GameScriptGenerator fixedSeedGenerator = (ignoredSeed, seatCount) -> engine.generate(seed, seatCount);
		return new MarketPhaseListener(fixedSeedGenerator, contentService, broadcaster, new ScenarioConfig(), new SimpleMeterRegistry());
	}

	private MarketPhaseListener listener() {
		return listenerWithSeed(FIXED_SEED);
	}

	private List<Sent> sentOfType(String type) {
		return broadcaster.sent().stream().filter(sent -> sent.type().equals(type)).toList();
	}

	@Test
	@DisplayName("NEWS 단계가 시작되면 뉴스 3개가 방 전체에 정확히 1번 간다")
	void publishesExactlyOneNewsEventWithThreeItems() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		listener.onPhaseStart(room, 1, Phase.NEWS);

		List<Sent> sent = sentOfType(MarketEvents.NEWS_PUBLISHED);
		assertThat(sent).hasSize(1);
		Sent newsSent = sent.get(0);
		assertThat(newsSent.seat()).isNull();
		assertThat(newsSent.roomId()).isEqualTo(FixedRoomContext.ROOM_ID);
		NewsPublishedPayload payload = (NewsPublishedPayload) newsSent.payload();
		assertThat(payload.turn()).isEqualTo(1);
		assertThat(payload.news()).hasSize(3);
		assertThat(payload.startPrices()).hasSize(9);
		payload.startPrices().values().forEach(price -> assertThat(price).isGreaterThan(0L));
	}

	@Test
	@DisplayName("1턴이 다 지나기 전에 2턴 NEWS를 부르면 턴 시작 가격 조회가 막힌다")
	void newsPublishingBlocksTurnStartPricesIfPreviousTurnNotFullyRevealed() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		assertThatThrownBy(() -> listener.onPhaseStart(room, 2, Phase.NEWS))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	@DisplayName("턴 시작 가격과 tradePrice는 1턴뿐 아니라 2턴에서도 같은 값을 가리킨다")
	void turnStartPriceAndTradePriceAgreeOnTurnTwo() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");
		for (int week = 1; week <= WEEKS_PER_TURN; week++) {
			listener.onPlaybackTick(room, 1, week); // 2턴 시작 가격은 1턴이 다 지나야 공개된다
		}

		listener.onPhaseStart(room, 2, Phase.NEWS);

		NewsPublishedPayload payload = (NewsPublishedPayload) sentOfType(MarketEvents.NEWS_PUBLISHED).get(0).payload();
		assertThat(payload.turn()).isEqualTo(2);
		for (Map.Entry<String, Long> entry : payload.startPrices().entrySet()) {
			long tradePrice = listener.tradePrice(FixedRoomContext.ROOM_ID, entry.getKey(), 2);
			assertThat(tradePrice).isEqualTo(entry.getValue());
		}
	}

	@Test
	@DisplayName("tradePrice도 아직 안 지난 턴을 조회하면 예외가 나고, 1턴은 처음부터 바로 조회된다")
	void tradePriceBlocksAFutureTurnButTurnOneIsAlwaysAvailable() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		assertThat(listener.tradePrice(FixedRoomContext.ROOM_ID, "NEULBOM", 1)).isGreaterThan(0L);

		assertThatThrownBy(() -> listener.tradePrice(FixedRoomContext.ROOM_ID, "NEULBOM", 2))
				.isInstanceOf(IllegalStateException.class);

		for (int week = 1; week <= WEEKS_PER_TURN; week++) {
			listener.onPlaybackTick(room, 1, week);
		}
		assertThat(listener.tradePrice(FixedRoomContext.ROOM_ID, "NEULBOM", 2)).isGreaterThanOrEqualTo(0L);
	}

	@Test
	@DisplayName("각 자리는 자기 소문 1개만 자기 seat 번호로만 받는다")
	void deliversExactlyOneRumorPerSeatToThatSeatOnly() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		listener.onPhaseStart(room, 1, Phase.NEWS);

		List<Sent> sent = sentOfType(MarketEvents.RUMOR_RECEIVED);
		assertThat(sent).hasSize(2);
		Set<Integer> seats = sent.stream().map(Sent::seat).collect(Collectors.toSet());
		assertThat(seats).containsExactlyInAnyOrder(0, 1);
		for (Sent s : sent) {
			RumorReceivedPayload payload = (RumorReceivedPayload) s.payload();
			assertThat(payload.turn()).isEqualTo(1);
			assertThat(payload.text()).isNotBlank();
		}
	}

	@Test
	@DisplayName("RumorReceivedPayload는 turn과 text 필드만 가진다")
	void rumorReceivedPayloadOnlyHasTurnAndText() {
		RecordComponent[] components = RumorReceivedPayload.class.getRecordComponents();

		assertThat(components).extracting(RecordComponent::getName).containsExactlyInAnyOrder("turn", "text");
	}

	@Test
	@DisplayName("onPlaybackTick이 호출될 때마다 CANDLE이 정확히 1개 전송되고 52번 호출되면 그 턴 전체가 공개된다")
	void publishesOneCandlePerTickAndFiftyTwoRevealsTheWholeTurn() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		for (int week = 1; week <= WEEKS_PER_TURN; week++) {
			listener.onPlaybackTick(room, 1, week);
		}

		List<Sent> sent = sentOfType(MarketEvents.CANDLE);
		assertThat(sent).hasSize(WEEKS_PER_TURN);
		for (int week = 1; week <= WEEKS_PER_TURN; week++) {
			CandlePayload payload = (CandlePayload) sent.get(week - 1).payload();
			assertThat(payload.turn()).isEqualTo(1);
			assertThat(payload.week()).isEqualTo(week);
			assertThat(payload.companies()).hasSize(9);
		}
	}

	@Test
	@DisplayName("아직 공개되지 않은 주차를 조회하면 예외가 나고 방금 공개된 주차는 정상적으로 나온다")
	void blocksUnrevealedWeekAndAllowsJustRevealedWeek() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		assertThatThrownBy(() -> listener.revealedClose(FixedRoomContext.ROOM_ID, "NEULBOM", 1, 1))
				.isInstanceOf(IllegalStateException.class);

		listener.onPlaybackTick(room, 1, 1);
		assertThat(listener.revealedClose(FixedRoomContext.ROOM_ID, "NEULBOM", 1, 1)).isGreaterThanOrEqualTo(0L);

		assertThatThrownBy(() -> listener.revealedClose(FixedRoomContext.ROOM_ID, "NEULBOM", 1, 2))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	@DisplayName("부도 여부도 아직 공개되지 않은 주차를 조회하면 예외가 나고 방금 공개된 주차는 정상적으로 나온다")
	void blocksUnrevealedWeekForDefaultCheckToo() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		assertThatThrownBy(() -> listener.isDefaulted(FixedRoomContext.ROOM_ID, "NEULBOM", 1, 1))
				.isInstanceOf(IllegalStateException.class);

		listener.onPlaybackTick(room, 1, 1);
		assertThat(listener.isDefaulted(FixedRoomContext.ROOM_ID, "NEULBOM", 1, 1)).isFalse();

		assertThatThrownBy(() -> listener.isDefaulted(FixedRoomContext.ROOM_ID, "NEULBOM", 1, 2))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	@DisplayName("실제로 부도난 회사는 부도 전엔 false, 부도난 주부터는 true를 돌려준다")
	void isDefaultedTurnsTrueExactlyFromTheDefaultWeek() {
		long seedWithDefault = -1;
		String defaultedCompany = null;
		int defaultWeek = -1;
		for (long seed = 0; seed < 500; seed++) {
			GameScript script = new StockPriceEngine().generate(seed, 2);
			if (!script.defaults().isEmpty()) {
				seedWithDefault = seed;
				Map.Entry<String, Integer> entry = script.defaults().entrySet().iterator().next();
				defaultedCompany = entry.getKey();
				defaultWeek = entry.getValue();
				break;
			}
		}
		assertThat(seedWithDefault).as("500개 seed 안에서 부도가 한 번도 안 나서 검증 못 함").isNotEqualTo(-1);

		MarketPhaseListener listener = listenerWithSeed(seedWithDefault);
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		int turn = ((defaultWeek - 1) / WEEKS_PER_TURN) + 1;
		int localWeek = ((defaultWeek - 1) % WEEKS_PER_TURN) + 1;
		int globalWeek = 0;
		for (int t = 1; t <= turn; t++) {
			int upTo = (t == turn) ? localWeek : WEEKS_PER_TURN;
			for (int week = 1; week <= upTo; week++) {
				globalWeek++;
				listener.onPlaybackTick(room, t, week);
				boolean expectedDefaulted = globalWeek >= defaultWeek;
				assertThat(listener.isDefaulted(FixedRoomContext.ROOM_ID, defaultedCompany, t, week))
						.as("globalWeek=%d, defaultWeek=%d", globalWeek, defaultWeek)
						.isEqualTo(expectedDefaulted);
			}
		}

		if (turn < 10) {
			// 부도 다음 턴의 매매 가격이 0인지 확인하려면, 부도난 턴의 나머지 주차도 끝까지 틱해야
			// 그 턴이 "공개 완료"로 넘어가서 다음 턴 tradePrice가 막히지 않는다.
			for (int week = localWeek + 1; week <= WEEKS_PER_TURN; week++) {
				listener.onPlaybackTick(room, turn, week);
			}
			assertThat(listener.tradePrice(FixedRoomContext.ROOM_ID, defaultedCompany, turn + 1)).isZero();
		}
	}

	@Test
	@DisplayName("이미 부도난 회사를 가리키는 COMPANY 뉴스는 부도난 턴 다음부터 부도로 판정된다")
	void isAlreadyDefaultedIsTrueOnlyFromTheTurnAfterTheDefault() {
		GameScript script = new GameScript(
				new Scenario(CrisisSeverity.NORMAL, RecoverySpeed.FAST, BoomSector.DOMESTIC),
				Map.of(), Map.of(), Map.of(),
				Map.of("TAESAN", WEEKS_PER_TURN + 1)); // 2턴 1주차에 부도
		MarketState state = new MarketState(1L, script, List.of(0, 1));
		MarketPhaseListener listener = listener();
		NewsEvent companyNews = new NewsEvent(NewsTarget.COMPANY, "TAESAN", Direction.UP, 2);

		assertThat(listener.isAlreadyDefaulted(state, companyNews, 1)).isFalse();
		assertThat(listener.isAlreadyDefaulted(state, companyNews, 2)).isFalse();
		assertThat(listener.isAlreadyDefaulted(state, companyNews, 3)).isTrue();

		NewsEvent sectorNews = new NewsEvent(NewsTarget.SECTOR, "DOMESTIC", Direction.UP, 2);
		assertThat(listener.isAlreadyDefaulted(state, sectorNews, 3))
				.as("SECTOR 뉴스는 특정 회사를 콕 집지 않으니 그대로 둔다")
				.isFalse();
	}

	@Test
	@DisplayName("asMarketNews는 target만 MARKET으로 바꾸고, 방향은 원래 값과 무관하게 그 해 실제 거시 성장률 부호로 새로 정한다 (이슈 #60 리뷰 반영)")
	void asMarketNewsRecomputesDirectionFromThatYearsMarketGrowth() {
		MarketPhaseListener listener = listener();
		// 위기 STRONG + 회복 SLOW(recoveryYear=7)는 1턴이 위기 최저점이라 그 해 실제 거시 성장률이 음수다.
		Scenario crisisScenario = new Scenario(CrisisSeverity.STRONG, RecoverySpeed.SLOW, BoomSector.DOMESTIC);
		GameScript script = new GameScript(crisisScenario, Map.of(), Map.of(), Map.of(), Map.of());

		// 원래 COMPANY 뉴스는 "뜨는 업종과 같아서" UP으로 뽑혔다고 해도, 1턴의 실제 흐름은 음수라 DOWN으로 바뀌어야 한다.
		NewsEvent companyNewsDuringCrisis = new NewsEvent(NewsTarget.COMPANY, "TAESAN", Direction.UP, 3);
		NewsEvent convertedDuringCrisis = listener.asMarketNews(companyNewsDuringCrisis, script, 1);
		assertThat(convertedDuringCrisis.target()).isEqualTo(NewsTarget.MARKET);
		assertThat(convertedDuringCrisis.targetId()).isNull();
		assertThat(convertedDuringCrisis.direction()).isEqualTo(Direction.DOWN);
		assertThat(convertedDuringCrisis.strength()).isEqualTo(3);

		// 회복(recoveryYear=7) 이후인 10턴은 거시 성장률이 항상 양수다 — 원래 DOWN이었어도 UP으로 바뀌어야 한다.
		NewsEvent companyNewsAfterRecovery = new NewsEvent(NewsTarget.COMPANY, "TAESAN", Direction.DOWN, 1);
		NewsEvent convertedAfterRecovery = listener.asMarketNews(companyNewsAfterRecovery, script, 10);
		assertThat(convertedAfterRecovery.direction()).isEqualTo(Direction.UP);
		assertThat(convertedAfterRecovery.strength()).isEqualTo(1);
	}

	@Test
	@DisplayName("결과 공개에서 치환된 소문은 항상 거짓으로 보이고, 치환 안 된 소문은 원래 진위를 그대로 보여준다 (이슈 #60 리뷰 반영)")
	void revealForcesGenuineFalseOnlyForSubstitutedRumors() {
		Map<String, List<Candle>> candles = new LinkedHashMap<>();
		for (String code : List.of("NEULBOM", "BYEOLBIT", "TAESAN", "DAON", "ONNURI", "PUREUN")) {
			candles.put(code, List.of());
		}
		Map<Integer, List<RumorEvent>> rumors = Map.of(
				1, List.of(new RumorEvent("TAESAN", Direction.UP, true)),
				2, List.of(new RumorEvent("TAESAN", Direction.UP, true)));
		GameScript script = new GameScript(
				new Scenario(CrisisSeverity.NORMAL, RecoverySpeed.FAST, BoomSector.DOMESTIC),
				candles, Map.of(), rumors,
				Map.of("TAESAN", 1)); // 1턴 1주차에 바로 부도
		MarketPhaseListener listener =
				new MarketPhaseListener((ignoredSeed, seatCount) -> script, contentService, broadcaster, new ScenarioConfig(), new SimpleMeterRegistry());
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");
		listener.onGameEnd(room, false);

		Reveal reveal = listener.reveal(FixedRoomContext.ROOM_ID);
		RevealedRumor turn1 = reveal.rumors().stream().filter(r -> r.turn() == 1 && r.seat() == 0).findFirst().orElseThrow();
		RevealedRumor turn2 = reveal.rumors().stream().filter(r -> r.turn() == 2 && r.seat() == 0).findFirst().orElseThrow();

		// 1턴 시작 시점(0주차)엔 아직 부도 전이라 그대로 TAESAN이고, 원래 genuine=true가 그대로 보인다.
		assertThat(turn1.companyCode()).isEqualTo("TAESAN");
		assertThat(turn1.genuine()).isTrue();
		// 2턴은 이미 부도 후라 다른 회사로 치환되고, 그 회사엔 실제로 아무 충격도 안 갔으니 거짓으로 보인다.
		assertThat(turn2.companyCode()).isNotEqualTo("TAESAN");
		assertThat(turn2.genuine()).isFalse();
	}

	@Test
	@DisplayName("이미 부도난 회사를 가리키던 뉴스는 실제 방송에서 시장 전체 뉴스로 바뀐다 (이슈 #60)")
	void publishedNewsReplacesAlreadyDefaultedCompanyWithMarketNews() {
		long seed = -1;
		String defaultedCompany = null;
		int defaultWeek = -1;
		int turnWithStaleNews = -1;
		searching:
		for (long candidate = 0; candidate < 3000; candidate++) {
			GameScript script = new StockPriceEngine().generate(candidate, 2);
			if (script.defaults().isEmpty()) {
				continue;
			}
			Map.Entry<String, Integer> entry = script.defaults().entrySet().iterator().next();
			int defaultTurn = ((entry.getValue() - 1) / WEEKS_PER_TURN) + 1;
			for (int turn = defaultTurn + 1; turn <= 10; turn++) {
				for (NewsEvent event : script.news().get(turn)) {
					if (event.target() == NewsTarget.COMPANY && event.targetId().equals(entry.getKey())) {
						seed = candidate;
						defaultedCompany = entry.getKey();
						defaultWeek = entry.getValue();
						turnWithStaleNews = turn;
						break searching;
					}
				}
			}
		}
		assertThat(seed).as("3000개 seed 안에서 부도 후 그 회사를 가리키는 뉴스가 한 번도 안 나와서 검증 못 함").isNotEqualTo(-1);

		MarketPhaseListener listener = listenerWithSeed(seed);
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");
		for (int t = 1; t < turnWithStaleNews; t++) {
			for (int week = 1; week <= WEEKS_PER_TURN; week++) {
				listener.onPlaybackTick(room, t, week);
			}
		}

		listener.onPhaseStart(room, turnWithStaleNews, Phase.NEWS);

		int staleTurn = turnWithStaleNews;
		List<Sent> sent = sentOfType(MarketEvents.NEWS_PUBLISHED).stream()
				.filter(s -> ((NewsPublishedPayload) s.payload()).turn() == staleTurn)
				.toList();
		assertThat(sent).hasSize(1);
		NewsPublishedPayload payload = (NewsPublishedPayload) sent.get(0).payload();
		String company = defaultedCompany;
		assertThat(payload.news())
				.as("부도난 회사(%s, %d주차 부도)를 가리키는 COMPANY 뉴스가 남아 있으면 안 됨", company, defaultWeek)
				.noneMatch(item -> item.target() == NewsTarget.COMPANY && company.equals(item.targetId()));
	}

	@Test
	@DisplayName("이미 부도난 회사를 가리키는 소문은 다른 회사로 바뀌고, 같은 입력이면 항상 같은 회사로 바뀐다")
	void effectiveRumorCompanySubstitutesADifferentCompanyOnceDefaulted() {
		Map<String, List<Candle>> candles = new LinkedHashMap<>();
		for (String code : List.of("NEULBOM", "BYEOLBIT", "TAESAN", "DAON", "ONNURI", "PUREUN")) {
			candles.put(code, List.of());
		}
		GameScript script = new GameScript(
				new Scenario(CrisisSeverity.NORMAL, RecoverySpeed.FAST, BoomSector.DOMESTIC),
				candles, Map.of(), Map.of(),
				Map.of("TAESAN", WEEKS_PER_TURN + 1)); // 2턴 1주차에 부도
		MarketPhaseListener listener = listener();

		assertThat(listener.effectiveRumorCompany(script, 1, 0, "TAESAN")).isEqualTo("TAESAN");
		assertThat(listener.effectiveRumorCompany(script, 2, 0, "TAESAN")).isEqualTo("TAESAN");
		String substituted = listener.effectiveRumorCompany(script, 3, 0, "TAESAN");
		assertThat(substituted).isNotEqualTo("TAESAN").isIn("NEULBOM", "BYEOLBIT", "DAON", "ONNURI", "PUREUN");
		assertThat(listener.effectiveRumorCompany(script, 3, 0, "TAESAN")).isEqualTo(substituted);
	}

	@Test
	@DisplayName("이미 부도난 회사를 가리키던 소문은 결과 공개에서도 다른 회사로 보인다 (이슈 #60)")
	void revealSubstitutesADifferentCompanyForAnAlreadyDefaultedRumor() {
		long seed = -1;
		String defaultedCompany = null;
		int turnWithStaleRumor = -1;
		int seatWithStaleRumor = -1;
		searching:
		for (long candidate = 0; candidate < 3000; candidate++) {
			GameScript script = new StockPriceEngine().generate(candidate, 2);
			if (script.defaults().isEmpty()) {
				continue;
			}
			Map.Entry<String, Integer> entry = script.defaults().entrySet().iterator().next();
			int defaultTurn = ((entry.getValue() - 1) / WEEKS_PER_TURN) + 1;
			for (int turn = defaultTurn + 1; turn <= 10; turn++) {
				List<RumorEvent> rumors = script.rumors().get(turn);
				for (int i = 0; i < Math.min(rumors.size(), 2); i++) {
					if (rumors.get(i).companyCode().equals(entry.getKey())) {
						seed = candidate;
						defaultedCompany = entry.getKey();
						turnWithStaleRumor = turn;
						seatWithStaleRumor = i;
						break searching;
					}
				}
			}
		}
		assertThat(seed).as("3000개 seed 안에서 부도 후 그 회사를 가리키는 소문이 한 번도 안 나와서 검증 못 함").isNotEqualTo(-1);

		MarketPhaseListener listener = listenerWithSeed(seed);
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");
		for (int t = 1; t <= 10; t++) {
			for (int week = 1; week <= WEEKS_PER_TURN; week++) {
				listener.onPlaybackTick(room, t, week);
			}
		}
		listener.onGameEnd(room, false);

		Reveal reveal = listener.reveal(FixedRoomContext.ROOM_ID);
		int turn = turnWithStaleRumor;
		int seat = seatWithStaleRumor;
		String originalCompany = defaultedCompany;
		RevealedRumor revealedRumor = reveal.rumors().stream()
				.filter(r -> r.turn() == turn && r.seat() == seat)
				.findFirst()
				.orElseThrow();

		assertThat(revealedRumor.companyCode())
				.as("이미 부도난 회사(%s)를 그대로 가리키면 안 됨", originalCompany)
				.isNotEqualTo(originalCompany);
	}

	@Test
	@DisplayName("같은 턴 안에서 같은 조합(대상·방향·세기)의 뉴스가 겹쳐도 이미 쓴 문구 id는 다시 안 고른다")
	void doesNotPickTheSameNewsTemplateTwiceInTheSameTurn() {
		MarketContent.News first = new MarketContent.News("n1", "첫 번째 문구", "본문1");
		MarketContent.News second = new MarketContent.News("n2", "두 번째 문구", "본문2");
		List<MarketContent.News> candidates = List.of(first, second);
		Set<String> usedIds = new HashSet<>();

		MarketContent.News pickedFirst = MarketPhaseListener.pickUnused(candidates, usedIds, 1, "같은 키", "같은 키");
		usedIds.add(pickedFirst.id());
		MarketContent.News pickedSecond = MarketPhaseListener.pickUnused(candidates, usedIds, 1, "같은 키", "같은 키");

		assertThat(pickedSecond.id()).isNotEqualTo(pickedFirst.id());
	}

	@Test
	@DisplayName("pick은 같은 키면 항상 같은 값을 고른다")
	void pickIsDeterministicForTheSameKey() {
		List<String> candidates = List.of("a", "b", "c", "d", "e");

		String first = MarketPhaseListener.pick(candidates, 3, "TAESAN", Direction.UP);
		String second = MarketPhaseListener.pick(candidates, 3, "TAESAN", Direction.UP);

		assertThat(first).isEqualTo(second);
	}

	@Test
	@DisplayName("reveal은 시나리오와 모든 턴·모든 자리의 소문 진위를 정확히 돌려준다")
	void revealReturnsScenarioAndEveryRumorsTruth() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");
		listener.onGameEnd(room, false);

		Reveal reveal = listener.reveal(FixedRoomContext.ROOM_ID);

		assertThat(reveal.scenario()).isNotNull();
		assertThat(reveal.rumors()).hasSize(10 * 2);
		Set<String> turnSeatPairs = reveal.rumors().stream()
				.map(r -> r.turn() + ":" + r.seat())
				.collect(Collectors.toSet());
		assertThat(turnSeatPairs).hasSize(20);
		reveal.rumors().forEach(r -> assertThat(r.seat()).isIn(0, 1));
	}

	@Test
	@DisplayName("onGameEnd 이후에도 revealedClose와 reveal이 계속 동작한다")
	void keepsAnsweringQueriesAfterOnGameEnd() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");
		listener.onPlaybackTick(room, 1, 1);

		listener.onGameEnd(room, false);

		assertThat(listener.revealedClose(FixedRoomContext.ROOM_ID, "NEULBOM", 1, 1)).isGreaterThanOrEqualTo(0L);
		assertThat(listener.reveal(FixedRoomContext.ROOM_ID)).isNotNull();
	}

	@Test
	@DisplayName("게임이 끝나기 전에 reveal()을 부르면 예외가 난다")
	void revealBlocksBeforeTheGameEnds() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		assertThatThrownBy(() -> listener.reveal(FixedRoomContext.ROOM_ID))
				.isInstanceOf(IllegalStateException.class);

		for (int week = 1; week <= WEEKS_PER_TURN; week++) {
			listener.onPlaybackTick(room, 1, week);
		}
		assertThatThrownBy(() -> listener.reveal(FixedRoomContext.ROOM_ID))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	@DisplayName("seed는 onGameStart에서 뽑은 값을 게임이 끝난 뒤에 그대로 돌려주고, 끝나기 전엔 예외가 난다")
	void seedReturnsTheSameValueAfterTheGameEndsAndBlocksBeforeThat() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		assertThatThrownBy(() -> listener.seed(FixedRoomContext.ROOM_ID)).isInstanceOf(IllegalStateException.class);

		listener.onGameEnd(room, false);

		long seed = listener.seed(FixedRoomContext.ROOM_ID);
		assertThat(listener.seed(FixedRoomContext.ROOM_ID)).isEqualTo(seed);
	}

	@Test
	@DisplayName("release()를 부르면 정상 종료된 방의 상태도 지워져 더 이상 조회가 안 된다 (10a가 다 읽은 뒤에 부름)")
	void releaseCleansUpStateOfANormallyEndedGame() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");
		listener.onGameEnd(room, false);
		assertThat(listener.seed(FixedRoomContext.ROOM_ID)).isNotNull();

		listener.release(FixedRoomContext.ROOM_ID);

		assertThatThrownBy(() -> listener.seed(FixedRoomContext.ROOM_ID))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("시작하지 않은 게임");
	}

	@Test
	@DisplayName("중단(aborted)으로 끝나면 MarketState가 바로 정리돼 reveal()도 더 이상 안 된다")
	void abortedGameCleansUpMarketStateImmediately() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		listener.onGameEnd(room, true);

		// RankingService는 aborted면 reveal()을 애초에 안 부르니(결과를 안 남김), 정상 종료와
		// 달리 이 시점에 바로 지워도 안전하다(리뷰에서 제안받음) — "게임 중이라 막힘"이 아니라
		// "그런 게임 자체가 없음" 예외인지 메시지로 구분한다.
		assertThatThrownBy(() -> listener.reveal(FixedRoomContext.ROOM_ID))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("시작하지 않은 게임");
	}

	@Test
	@DisplayName("부도가 공개되는 바로 그 틱에 COMPANY_DEFAULTED가 정확히 1번 전송된다")
	void notifiesCompanyDefaultedExactlyOnTheTickItIsRevealed() {
		long seedWithDefault = -1;
		String defaultedCompany = null;
		int defaultWeek = -1;
		for (long seed = 0; seed < 500; seed++) {
			GameScript script = new StockPriceEngine().generate(seed, 2);
			if (!script.defaults().isEmpty()) {
				seedWithDefault = seed;
				Map.Entry<String, Integer> entry = script.defaults().entrySet().iterator().next();
				defaultedCompany = entry.getKey();
				defaultWeek = entry.getValue();
				break;
			}
		}
		assertThat(seedWithDefault).as("500개 seed 안에서 부도가 한 번도 안 나서 검증 못 함").isNotEqualTo(-1);

		MarketPhaseListener listener = listenerWithSeed(seedWithDefault);
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		int turn = ((defaultWeek - 1) / WEEKS_PER_TURN) + 1;
		int localWeek = ((defaultWeek - 1) % WEEKS_PER_TURN) + 1;
		int globalWeek = 0;
		for (int t = 1; t <= turn; t++) {
			int upTo = (t == turn) ? localWeek : WEEKS_PER_TURN;
			for (int week = 1; week <= upTo; week++) {
				globalWeek++;
				listener.onPlaybackTick(room, t, week);
				List<Sent> defaulted = sentOfType(MarketEvents.COMPANY_DEFAULTED);
				if (globalWeek == defaultWeek) {
					assertThat(defaulted).hasSize(1);
					CompanyDefaultedPayload payload = (CompanyDefaultedPayload) defaulted.get(0).payload();
					assertThat(payload.companyCode()).isEqualTo(defaultedCompany);
					assertThat(payload.turn()).isEqualTo(t);
					assertThat(payload.week()).isEqualTo(week);
				} else {
					assertThat(defaulted).isEmpty();
				}
			}
		}

		// 부도 틱 "이후"에도 다시 안 보내는지 확인 (AI 리뷰어 — 부도 틱까지만 확인하고 그 뒤는 확인
		// 안 한다는 지적 반영). notifyJustDefaulted가 globalWeek==defaultWeek일 때만 쏘게
		// 돼 있어 설계상 한 번만 발화해야 한다.
		for (int week = localWeek + 1; week <= WEEKS_PER_TURN; week++) {
			listener.onPlaybackTick(room, turn, week);
		}
		assertThat(sentOfType(MarketEvents.COMPANY_DEFAULTED)).hasSize(1);
	}
}
