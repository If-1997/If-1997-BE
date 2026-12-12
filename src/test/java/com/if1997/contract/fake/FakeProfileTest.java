package com.if1997.contract.fake;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

import com.if1997.contract.CurrentPrincipalProvider;
import com.if1997.contract.GameScriptGenerator;
import com.if1997.contract.LedgerView;
import com.if1997.contract.MarketView;
import com.if1997.contract.RoomBroadcaster;
import com.if1997.engine.StockPriceEngine;

class FakeProfileTest {

	/**
	 * contract.fake뿐 아니라 engine도 스캔 범위에 넣는다. GameScriptGenerator는 다른
	 * 인터페이스와 달리 진짜 구현(StockPriceEngine)이 이미 있어서, 가짜 패키지만 스캔하면
	 * "둘 다 등록돼 기동이 깨지는" 문제를 이 테스트가 잡아내지 못한다.
	 */
	@Configuration(proxyBeanMethods = false)
	@ComponentScan(basePackageClasses = { FixedMarketView.class, StockPriceEngine.class })
	static class ScanFakes {
	}

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withUserConfiguration(ScanFakes.class);

	@Test
	@DisplayName("fake 프로파일이 없으면 가짜 구현은 등록되지 않고 진짜 엔진만 등록된다")
	void withoutFakeProfile_registersNoFakesAndOnlyRealEngine() {
		runner.run(context -> {
			assertThat(context).doesNotHaveBean(CurrentPrincipalProvider.class);
			assertThat(context).doesNotHaveBean(RoomBroadcaster.class);
			assertThat(context).doesNotHaveBean(MarketView.class);
			assertThat(context).doesNotHaveBean(LedgerView.class);
			assertThat(context).hasSingleBean(GameScriptGenerator.class);
			assertThat(context.getBean(GameScriptGenerator.class)).isInstanceOf(StockPriceEngine.class);
		});
	}

	@Test
	@DisplayName("fake 프로파일이면 가짜 구현이 하나씩만 등록된다 (고정 손님은 제외)")
	void withFakeProfile_registersEachFakeOnce() {
		runner.withPropertyValues("spring.profiles.active=fake").run(context -> {
			assertThat(context).doesNotHaveBean(CurrentPrincipalProvider.class);
			assertThat(context).hasSingleBean(RoomBroadcaster.class);
			assertThat(context).hasSingleBean(MarketView.class);
			assertThat(context).hasSingleBean(LedgerView.class);
			assertThat(context).hasSingleBean(GameScriptGenerator.class);
			assertThat(context.getBean(GameScriptGenerator.class)).isInstanceOf(FixedGameScriptGenerator.class);
		});
	}

	@Test
	@DisplayName("고정 손님은 fake-auth 프로파일에서만 등록된다")
	void withFakeAuthProfile_registersFixedGuestOnly() {
		runner.withPropertyValues("spring.profiles.active=fake").run(context ->
				assertThat(context).doesNotHaveBean(CurrentPrincipalProvider.class));
		runner.withPropertyValues("spring.profiles.active=fake-auth").run(context ->
				assertThat(context).hasSingleBean(CurrentPrincipalProvider.class));
	}
}
