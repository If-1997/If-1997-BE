package com.if1997.contract.member;

import com.if1997.contract.auth.LoginProvider;
import com.if1997.contract.member.AccountChangePlan.Operation;

/** 서버 내부에서만 사용하는 두 공급자의 검증 결과. */
public record VerifiedAccountChange(LoginProvider proofProvider, String proofKey,
		LoginProvider target, String targetKey, Operation intent) {
	@Override
	public String toString() {
		return "VerifiedAccountChange[redacted]";
	}
}
