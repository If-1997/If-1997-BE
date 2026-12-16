package com.if1997.contract.member;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.if1997.contract.auth.LoginProvider;
import com.if1997.contract.model.Principal;

public interface MemberAccountReader {
	record Account(String nickname, Instant nicknameChangeAllowedAt, List<LoginProvider> providers) {
		public Account {
			providers = List.copyOf(providers);
		}
	}

	Optional<Principal> find(LoginProvider provider, String key);
	Account account(long user);
	boolean available(String nickname);
	String validNickname(String nickname);
}
