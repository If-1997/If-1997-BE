package com.if1997.architecture;

import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.if1997.If1997BeApplication;
import com.if1997.contract.room.RoomAccess;

class DomainDependencyTest {
	static final JavaClasses MAIN = new ClassFileImporter()
			.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
			.importPackages("com.if1997");

	private static final String ROOT = "com.if1997.";
	private static final String CHAT = ROOT + "domain.chat.service.ChatService";
	private static final String HANDLER = ROOT + "gateway.handler.ChatGatewayController";

	@Test
	@DisplayName("기능 패키지 사이에 순환 의존이 없다")
	void domainsAreAcyclic() {
		slices().matching("com.if1997.domain.(*)..").should().beFreeOfCycles().check(MAIN);
	}

	@Test
	@DisplayName("계약은 구현과 프레임워크를 모르며 다른 기능의 구현을 직접 참조하지 않는다")
	void dependenciesFollowPackageBoundaries() {
		var violations = new ArrayList<String>();
		for (var type : MAIN) {
			for (var dependency : type.getDirectDependenciesFromSelf()) {
				if (!allowed(type, dependency.getTargetClass())) violations.add(dependency.getDescription());
			}
		}
		assertThat(violations).isEmpty();
	}

	private boolean allowed(JavaClass from, JavaClass to) {
		String source = from.getPackageName().replaceFirst("^com[.]if1997[.]?", "");
		String target = to.getPackageName();
		if (source.startsWith("contract.")) {
			return target.startsWith(ROOT + "contract.") || target.startsWith("java.")
					|| to.isPrimitive() || to.isArray();
		}
		if (!target.startsWith(ROOT)) return true;
		String dest = target.substring(ROOT.length());
		if (source.isEmpty()) return from.isEquivalentTo(If1997BeApplication.class);
		if (source.startsWith("global.")) return dest.startsWith("global.") || dest.startsWith("contract.");
		if (dest.startsWith("global.")) return true;
		if (source.startsWith("infrastructure.")) {
			return dest.startsWith("infrastructure.") || dest.equals("contract.auth") || dest.equals("contract.model");
		}
		if (dest.startsWith("contract.")) return true;
		if (source.startsWith("gateway.")) {
			return dest.startsWith("gateway.") || (from.getName().equals(HANDLER) && to.getName().equals(CHAT));
		}
		if (!source.startsWith("domain.")) return false;
		String feature = "domain." + source.split("\\.")[1];
		return dest.equals(feature) || dest.startsWith(feature + ".");
	}

	@Test
	@DisplayName("게이트웨이가 직접 호출하는 도메인 메서드는 채팅 전송 하나다")
	void gatewayOnlySendsChat() {
		var direct = new ArrayList<String>();
		for (var type : MAIN) {
			if (!type.getPackageName().startsWith(ROOT + "gateway.")) continue;
			for (var call : type.getMethodCallsFromSelf()) {
				if (call.getTargetOwner().getName().equals(CHAT)) direct.add(call.getTarget().getFullName());
				if (call.getTargetOwner().isEquivalentTo(RoomAccess.class)) {
					// 구버전 /ws 연결에 한해 방 지정이 없으면 현재 배정을 조회한다.
					if (type.getName().equals(ROOT + "gateway.transport.CookieJwtHandshakeInterceptor")) {
						assertThat(call.getName()).isIn("canSubscribe", "roomIdOfMember");
					} else {
						assertThat(call.getName()).isIn("canSubscribe", "recipient");
					}
				}
			}
			assertThat(type.getConstructorCallsFromSelf()).noneMatch(call -> call.getTargetOwner().getName().equals(CHAT));
		}
		assertThat(direct).containsOnly(CHAT + ".send(com.if1997.contract.model.Principal, java.lang.String, java.lang.String)");
	}
}
