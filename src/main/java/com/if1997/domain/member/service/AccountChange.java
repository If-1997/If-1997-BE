package com.if1997.domain.member.service;

import com.if1997.contract.member.AccountChangePlan;
import com.if1997.contract.member.AccountChangePlan.Operation;
import com.if1997.contract.member.VerifiedAccountChange;
import com.if1997.contract.model.Principal;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

final class AccountChange {
	private AccountChange() {}

	static AccountChangePlan prepare(VerifiedAccountChange verified, Principal owner, Principal current) {
		boolean mine = owner != null && owner.id().equals(current.id());
		if (verified.proofProvider() == verified.target() || verified.intent() == Operation.MERGE
				|| (verified.intent() == Operation.UNLINK) != mine) {
			throw new ApiException(ErrorCode.ACCOUNT_CONFLICT);
		}
		var action = owner != null && !mine ? Operation.MERGE : verified.intent();
		return new AccountChangePlan(verified, owner, action);
	}
}
