package com.if1997.contract.fake;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

import com.if1997.contract.CurrentPrincipalProvider;
import com.if1997.contract.LedgerView;
import com.if1997.contract.MarketView;
import com.if1997.contract.RoomBroadcaster;

class FakeProfileTest {

	@Configuration(proxyBeanMethods = false)
	@ComponentScan(basePackageClasses = FixedMarketView.class)
	static class ScanFakes {
	}

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withUserConfiguration(ScanFakes.class);

	@Test
	void fake_프로파일이_없으면_가짜_구현은_등록되지_않는다() {
		runner.run(context -> {
			assertThat(context).doesNotHaveBean(CurrentPrincipalProvider.class);
			assertThat(context).doesNotHaveBean(RoomBroadcaster.class);
			assertThat(context).doesNotHaveBean(MarketView.class);
			assertThat(context).doesNotHaveBean(LedgerView.class);
		});
	}

	@Test
	void fake_프로파일이면_가짜_구현이_하나씩_등록된다() {
		runner.withPropertyValues("spring.profiles.active=fake").run(context -> {
			assertThat(context).hasSingleBean(RoomBroadcaster.class);
			assertThat(context).hasSingleBean(MarketView.class);
			assertThat(context).hasSingleBean(LedgerView.class);
		});
	}

	@Test
	void 고정_손님은_fake_auth_프로파일에서만_등록된다() {
		runner.withPropertyValues("spring.profiles.active=fake").run(context ->
				assertThat(context).doesNotHaveBean(CurrentPrincipalProvider.class));
		runner.withPropertyValues("spring.profiles.active=fake-auth").run(context ->
				assertThat(context).hasSingleBean(CurrentPrincipalProvider.class));
	}
}
