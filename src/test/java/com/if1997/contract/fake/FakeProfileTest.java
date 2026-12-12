package com.if1997.contract.fake;

import static org.assertj.core.api.Assertions.assertThat;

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
	void fake_프로파일이_없으면_가짜_구현은_등록되지_않고_진짜_엔진만_등록된다() {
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
	void fake_프로파일이면_가짜_구현이_하나씩만_등록된다() {
		runner.withPropertyValues("spring.profiles.active=fake").run(context -> {
			assertThat(context).hasSingleBean(CurrentPrincipalProvider.class);
			assertThat(context).hasSingleBean(RoomBroadcaster.class);
			assertThat(context).hasSingleBean(MarketView.class);
			assertThat(context).hasSingleBean(LedgerView.class);
			assertThat(context).hasSingleBean(GameScriptGenerator.class);
			assertThat(context.getBean(GameScriptGenerator.class)).isInstanceOf(FixedGameScriptGenerator.class);
		});
	}
}
