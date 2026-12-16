package com.if1997.domain.member.service;

import org.springframework.stereotype.Service;

import com.if1997.domain.member.repository.MemberRepository;
import com.if1997.domain.member.repository.OAuthAccountRepository;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

@Service
class AccountMergeService {
	private final MemberRepository users;
	private final OAuthAccountRepository accounts;

	AccountMergeService(MemberRepository users,
			OAuthAccountRepository accounts) {
		this.users = users;
		this.accounts = accounts;
	}

	void merge(long user, long other) {
		if (user == other || accounts.providers(user).size() != 1 || accounts.providers(other).size() != 1) {
			throw new ApiException(ErrorCode.ACCOUNT_CONFLICT);
		}
		if (users.overlap(user, other)) throw new ApiException(ErrorCode.ACCOUNT_OVERLAP);
		accounts.transfer(user, other);
		users.merge(user, other);
	}
}
