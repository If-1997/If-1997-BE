package com.if1997.contract.auth;

public interface MemberSessionManager {
	void renameMember(String id, String nickname);
	void revokeOtherSessions(String id, String keepSessionId);
}
