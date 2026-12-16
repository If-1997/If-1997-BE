package com.if1997.domain.auth.dto.response;

import java.time.Instant;
import java.util.List;

import com.if1997.contract.auth.LoginProvider;
import com.if1997.contract.member.MemberAccountReader;

public record MemberResponse(String nickname, Instant nicknameChangeAllowedAt, List<LoginProvider> providers) {
	public static MemberResponse from(MemberAccountReader.Account account) {
		return new MemberResponse(account.nickname(), account.nicknameChangeAllowedAt(), account.providers());
	}
}
