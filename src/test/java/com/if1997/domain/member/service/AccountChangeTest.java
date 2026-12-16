package com.if1997.domain.member.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.if1997.contract.auth.LoginProvider;
import com.if1997.contract.member.AccountChangePlan.Operation;
import com.if1997.contract.member.VerifiedAccountChange;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.global.exception.ApiException;

class AccountChangeTest {
	private final Principal current = new Principal(PrincipalType.USER, "10", "바람");
	private final Principal other = new Principal(PrincipalType.USER, "11", "여름");

	private VerifiedAccountChange verified(Operation intent) {
		return new VerifiedAccountChange(LoginProvider.GOOGLE, "origin", LoginProvider.NAVER, "target", intent);
	}

	@Test
	@DisplayName("대상 소유자가 있을 때만 연결 요청을 통합 예정으로 바꾼다")
	void plansMergeOnlyForAnotherOwner() {
		var link = verified(Operation.LINK);
		assertThat(AccountChange.prepare(link, null, current).operation()).isEqualTo(Operation.LINK);
		assertThat(AccountChange.prepare(link, other, current).operation()).isEqualTo(Operation.MERGE);
		assertThatThrownBy(() -> AccountChange.prepare(link, current, current)).isInstanceOf(ApiException.class);
	}

	@Test
	@DisplayName("본인 수단만 해제할 수 있고 외부에서 통합을 미리 지정할 수 없다")
	void checksOwnershipAndIntent() {
		var unlink = verified(Operation.UNLINK);
		assertThat(AccountChange.prepare(unlink, current, current).operation()).isEqualTo(Operation.UNLINK);
		assertThatThrownBy(() -> AccountChange.prepare(unlink, other, current)).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> AccountChange.prepare(verified(Operation.MERGE), other, current))
				.isInstanceOf(ApiException.class);
	}
}
