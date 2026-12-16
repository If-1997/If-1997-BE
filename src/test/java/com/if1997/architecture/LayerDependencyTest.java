package com.if1997.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Set;

import com.tngtech.archunit.core.domain.JavaClass;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;
import org.springframework.stereotype.Service;

import com.if1997.domain.ledger.controller.OrderController;
import com.if1997.domain.ledger.service.LedgerPhaseListener;

class LayerDependencyTest {
	private static final Set<String> INTERNAL = Set.of("GameLoopState", "LedgerState", "MarketState",
			"GameRegistry", "RoomRegistry", "GameResultStore", "Room");

	private static boolean service(JavaClass type) {
		String pkg = type.getPackageName();
		return pkg.endsWith(".service") || pkg.contains(".service.") || type.isAnnotatedWith(Service.class);
	}

	private static boolean repository(JavaClass type) {
		return type.getPackageName().endsWith(".repository")
				|| type.isAnnotatedWith(org.springframework.stereotype.Repository.class)
				|| type.isAssignableTo(Repository.class);
	}

	@Test
	@DisplayName("컨트롤러는 저장소와 내부 상태에 접근하지 않고 하위 계층은 상위 계층을 참조하지 않는다")
	void layersKeepTheirDirection() {
		var violations = new ArrayList<String>();
		for (var from : DomainDependencyTest.MAIN) {
			String layer = from.getPackageName();
			for (var dependency : from.getDirectDependenciesFromSelf()) {
				var to = dependency.getTargetClass();
				String target = to.getPackageName();
				if (!target.startsWith("com.if1997.domain.")) continue;
				boolean controller = target.endsWith(".controller");
				boolean targetService = service(to);
				if ((layer.endsWith(".controller") && (repository(to) || INTERNAL.contains(to.getSimpleName())))
						|| (repository(from) && (targetService || controller))
						|| (service(from) && controller)
						|| ((layer.endsWith(".dto") || layer.contains(".dto.")) && (controller || repository(to)
								|| (targetService && !to.isRecord() && !to.isEnum())))) {
					violations.add(dependency.getDescription());
				}
			}
		}
		assertThat(violations).isEmpty();
	}

	@Test
	@DisplayName("서비스 패키지 밖의 @Service도 계층 검사에 포함한다")
	void recognizesServicesOutsideServicePackages() {
		var content = DomainDependencyTest.MAIN.get(com.if1997.domain.content.ContentService.class);
		assertThat(service(content)).isTrue();
	}

	@Test
	@DisplayName("주문 컨트롤러는 주문과 긴급 매도 및 자산 조회만 호출한다")
	void orderControllerUsesOnlyLedgerEntryPoints() {
		var calls = DomainDependencyTest.MAIN.get(OrderController.class).getMethodCallsFromSelf().stream()
				.filter(call -> call.getTargetOwner().isEquivalentTo(LedgerPhaseListener.class))
				.map(call -> call.getName()).toList();
		assertThat(calls).containsOnly("placeOrder", "emergencySell", "viewPortfolio");
	}
}
