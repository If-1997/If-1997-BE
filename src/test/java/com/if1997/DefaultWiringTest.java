package com.if1997;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import com.if1997.contract.auth.CurrentPrincipalProvider;
import com.if1997.contract.event.RoomBroadcaster;
import com.if1997.contract.event.RoomSequence;
import com.if1997.contract.game.GameScriptGenerator;
import com.if1997.contract.ledger.LedgerView;
import com.if1997.contract.market.MarketView;
import com.if1997.domain.engine.StockPriceEngine;
import com.if1997.domain.ledger.service.LedgerPhaseListener;
import com.if1997.domain.market.service.MarketPhaseListener;
import com.if1997.gateway.transport.StompRoomBroadcaster;

/**
 * 아무 가짜도 등록하지 않고 앱을 띄우면 진짜 구현이 하나씩 연결되는지 확인한다.
 * 가짜(contract.fake)는 src/test에만 있고 빈이 아니므로, 여기서 빈이 둘이 되거나 가짜가 섞이면 안 된다.
 */
@SpringBootTest
@ActiveProfiles("test")
class DefaultWiringTest {

	@Autowired
	private ApplicationContext context;

	private <T> T onlyBean(Class<T> type) {
		var beans = context.getBeansOfType(type);
		assertThat(beans).as(type.getSimpleName() + " 빈은 하나여야 한다").hasSize(1);
		return beans.values().iterator().next();
	}

	@Test
	@DisplayName("가짜 없이 띄우면 계약 인터페이스마다 진짜 구현이 하나씩 연결된다")
	void context_wiresRealImplementations_whenNoFakeIsRegistered() {
		assertThat(onlyBean(RoomBroadcaster.class)).isInstanceOf(StompRoomBroadcaster.class);
		assertThat(onlyBean(RoomSequence.class)).isInstanceOf(StompRoomBroadcaster.class);
		assertThat(onlyBean(GameScriptGenerator.class)).isInstanceOf(StockPriceEngine.class);
		assertThat(onlyBean(MarketView.class)).isInstanceOf(MarketPhaseListener.class);
		assertThat(onlyBean(LedgerView.class)).isInstanceOf(LedgerPhaseListener.class);
		assertThat(onlyBean(CurrentPrincipalProvider.class).getClass().getSimpleName())
				.isEqualTo("SecurityContextPrincipalProvider");
	}

	@Test
	@DisplayName("컨텍스트에는 contract.fake 패키지의 가짜 빈이 하나도 없다")
	void context_hasNoFakeBeans_whenNoFakeIsRegistered() {
		String[] fakeBeans = Arrays.stream(context.getBeanNamesForType(Object.class))
				.filter(name -> {
					Class<?> type = context.getType(name);
					return type != null && type.getPackageName().equals("com.if1997.contract.fake");
				})
				.toArray(String[]::new);

		assertThat(fakeBeans).isEmpty();
	}
}
