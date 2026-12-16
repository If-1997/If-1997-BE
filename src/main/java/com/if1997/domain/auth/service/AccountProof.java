package com.if1997.domain.auth.service;

import com.if1997.contract.auth.LoginProvider;
import com.if1997.contract.member.AccountChangePlan.Operation;
import com.if1997.contract.member.VerifiedAccountChange;

record AccountProof(String sessionId, LoginProvider target, Operation intent, String proofKey) {
	LoginProvider proofProvider() {
		return target == LoginProvider.GOOGLE ? LoginProvider.NAVER : LoginProvider.GOOGLE;
	}

	AccountProof verified(String key) {
		return new AccountProof(sessionId, target, intent, key);
	}

	VerifiedAccountChange change(String key) {
		return new VerifiedAccountChange(proofProvider(), proofKey, target, key, intent);
	}

	@Override
	public String toString() {
		return "AccountProof[redacted]";
	}
}
