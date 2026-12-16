package com.if1997.domain.member.service;

import java.time.Clock;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.if1997.contract.auth.LoginProvider;
import com.if1997.contract.member.AccountChangePlan;
import com.if1997.contract.member.MemberAccountReader;
import com.if1997.contract.member.MemberAccountReader.Account;
import com.if1997.contract.member.MemberAccountWriter;
import com.if1997.contract.member.MemberAccountWriter.RenameResult;
import com.if1997.contract.member.VerifiedAccountChange;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.member.policy.NicknamePolicy;
import com.if1997.domain.member.repository.MemberRepository;
import com.if1997.domain.member.repository.OAuthAccountRepository;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

@Service
public class MemberService implements MemberAccountReader, MemberAccountWriter {
	private final MemberRepository users;
	private final OAuthAccountRepository accounts;
	private final NicknameService names;
	private final AccountLinkService links;
	private final TransactionTemplate transaction;
	private final Clock clock;

	MemberService(MemberRepository users,
			OAuthAccountRepository accounts,
			NicknameService names,
			AccountLinkService links,
			TransactionTemplate transaction,
			Clock clock) {
		this.users = users;
		this.accounts = accounts;
		this.names = names;
		this.links = links;
		this.transaction = transaction;
		this.clock = clock;
	}

	@Override
	public String validNickname(String nickname) {
		return NicknamePolicy.validNickname(nickname);
	}

	@Override
	public boolean available(String nickname) {
		return users.available(NicknamePolicy.nameKey(validNickname(nickname)));
	}

	@Override
	public Optional<Principal> find(LoginProvider provider, String key) {
		return accounts.find(provider, key);
	}

	@Override
	public Account account(long user) {
		return names.account(user);
	}

	@Override
	public Principal findOrCreate(LoginProvider provider, String key, String nickname) {
		var existing = find(provider, key);
		if (existing.isPresent()) return existing.get();
		String name = validNickname(nickname);
		try {
			return transaction.execute(status -> {
				long id = users.insert(name, NicknamePolicy.nameKey(name), clock.instant(), provider, key);
				accounts.attach(id, provider, key);
				return new Principal(PrincipalType.USER, Long.toString(id), name);
			});
		} catch (DuplicateKeyException duplicate) {
			// 충돌한 트랜잭션을 롤백한 뒤 동일 공급자 계정이 먼저 가입했는지 확인한다.
			return find(provider, key).orElseThrow(() -> new ApiException(ErrorCode.NICKNAME_TAKEN));
		}
	}

	@Override
	public RenameResult rename(long user, String nickname) {
		return names.rename(user, nickname);
	}

	@Override
	public AccountChangePlan prepare(VerifiedAccountChange verified, Principal owner, Principal current) {
		return links.prepare(verified, owner, current);
	}

	@Override
	public void apply(Principal current, AccountChangePlan change, String sessionId, Runnable consumeConfirmation) {
		links.apply(current, change, sessionId, consumeConfirmation);
	}
}
