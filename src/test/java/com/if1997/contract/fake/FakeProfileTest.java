package com.if1997.contract.fake;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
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
	@DisplayName("fake 프로파일이 없으면 가짜 구현은 등록되지 않는다")
	void registersNoFakesWithoutFakeProfile() {
		runner.run(context -> {
			assertThat(context).doesNotHaveBean(CurrentPrincipalProvider.class);
			assertThat(context).doesNotHaveBean(RoomBroadcaster.class);
			assertThat(context).doesNotHaveBean(MarketView.class);
			assertThat(context).doesNotHaveBean(LedgerView.class);
		});
	}

	@Test
	@DisplayName("fake 프로파일이면 가짜 구현이 하나씩 등록된다")
	void registersEachFakeOnceWithFakeProfile() {
		runner.withPropertyValues("spring.profiles.active=fake").run(context -> {
			assertThat(context).hasSingleBean(RoomBroadcaster.class);
			assertThat(context).hasSingleBean(MarketView.class);
			assertThat(context).hasSingleBean(LedgerView.class);
		});
	}

	@Test
	@DisplayName("고정 손님은 fake auth 프로파일에서만 등록된다")
	void registersFixedGuestOnlyWithFakeAuthProfile() {
		runner.withPropertyValues("spring.profiles.active=fake").run(context ->
				assertThat(context).doesNotHaveBean(CurrentPrincipalProvider.class));
		runner.withPropertyValues("spring.profiles.active=fake-auth").run(context ->
				assertThat(context).hasSingleBean(CurrentPrincipalProvider.class));
	}
}
