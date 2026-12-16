package com.if1997.contract.member;

import com.if1997.contract.auth.LoginProvider;
import com.if1997.contract.model.Principal;

public interface MemberAccountWriter {
	record RenameResult(MemberAccountReader.Account account, boolean changed) {}

	Principal findOrCreate(LoginProvider provider, String key, String nickname);
	/** 회원 작업 가드를 잡고 세션을 다시 확인한 뒤 호출한다. */
	RenameResult rename(long user, String nickname);
	AccountChangePlan prepare(VerifiedAccountChange verified, Principal owner, Principal current);
	/** 양쪽 회원을 잠근 상태에서 실행한다. 보류 조건을 통과해야 확인값을 소비한다. */
	void apply(Principal current, AccountChangePlan change, String sessionId, Runnable consumeConfirmation);
}
