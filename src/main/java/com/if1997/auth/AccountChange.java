package com.if1997.auth;

import java.util.UUID;

import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
import com.if1997.contract.model.Principal;

/** 공급자 원본 키는 서버에서만 보관한다. 화면에는 Preview만 전달한다. */
record AccountChange(Proof proof, String targetKey, Principal source, Operation operation, String confirmation) {
	enum Operation { LINK, UNLINK, MERGE }

	record Proof(String sessionId, LoginProvider target, Operation intent, String proofKey) {
		LoginProvider proofProvider() {
			return target == LoginProvider.GOOGLE ? LoginProvider.NAVER : LoginProvider.GOOGLE;
		}

		Proof verified(String key) {
			return new Proof(sessionId, target, intent, key);
		}
	}

	record Preview(Operation operation, LoginProvider provider, String sourceNickname, String confirmation) {}

	static AccountChange prepare(Proof proof, String key, Principal owner, Principal current) {
		boolean mine = owner != null && owner.id().equals(current.id());
		if ((proof.intent() == Operation.UNLINK) != mine) throw new ApiException(ErrorCode.ACCOUNT_CONFLICT);
		var action = owner != null && !mine ? Operation.MERGE : proof.intent();
		return new AccountChange(proof, key, owner, action, UUID.randomUUID().toString());
	}

	Preview preview() {
		return new Preview(operation, target(), source == null ? null : source.nickname(), confirmation);
	}

	Long sourceId() {
		return source == null ? null : Long.valueOf(source.id());
	}

	LoginProvider target() {
		return proof.target();
	}

	LoginProvider proofProvider() {
		return proof.proofProvider();
	}

	String proofKey() {
		return proof.proofKey();
	}
}
