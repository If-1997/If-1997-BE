package com.if1997.domain.member.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.if1997.contract.auth.MemberSessionManager;
import com.if1997.contract.game.PlayerActivityView;
import com.if1997.contract.member.MemberAccountReader.Account;
import com.if1997.contract.member.MemberAccountWriter.RenameResult;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.member.policy.NicknamePolicy;
import com.if1997.domain.member.repository.MemberRepository;
import com.if1997.domain.member.repository.NicknameHistoryRepository;
import com.if1997.domain.member.repository.OAuthAccountRepository;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

@Service
class NicknameService {
	private final MemberRepository users;
	private final OAuthAccountRepository accounts;
	private final NicknameHistoryRepository history;
	private final Clock clock;
	private final TransactionTemplate transaction;
	private final MemberSessionManager sessions;
	private final PlayerActivityView activity;

	NicknameService(MemberRepository users,
			OAuthAccountRepository accounts,
			NicknameHistoryRepository history,
			Clock clock,
			TransactionTemplate transaction,
			MemberSessionManager sessions,
			PlayerActivityView activity) {
		this.users = users;
		this.accounts = accounts;
		this.history = history;
		this.clock = clock;
		this.transaction = transaction;
		this.sessions = sessions;
		this.activity = activity;
	}

	private static final Duration COOLDOWN = Duration.ofDays(7);

	Account account(long user) {
		var profile = users.profile(user).orElseThrow(() -> new ApiException(ErrorCode.ACCOUNT_CONFLICT));
		Instant next = profile.changedAt() == null ? null : profile.changedAt().plus(COOLDOWN);
		return new Account(profile.nickname(), next, accounts.providers(user));
	}

	RenameResult rename(long user, String nickname) {
		String name = NicknamePolicy.normalizeNickname(nickname);
		String id = Long.toString(user);
		try {
			var result = transaction.execute(status -> {
				if (!users.lock(user)) throw new ApiException(ErrorCode.ACCOUNT_CONFLICT);
				Account current = account(user);
				if (activity.hasAssignment(new Principal(PrincipalType.USER, id, current.nickname()))) {
					throw new ApiException(ErrorCode.ACCOUNT_IN_ROOM);
				}
				// 과거에 허용된 분해형 한 글자도 같은 이름을 유지하면 변경으로 세지 않는다.
				if (NicknamePolicy.normalizeNickname(current.nickname()).equals(name)) {
					return new RenameResult(current, false);
				}
				NicknamePolicy.validateNormalizedNickname(name);
				Instant now = clock.instant();
				if (current.nicknameChangeAllowedAt() != null && now.isBefore(current.nicknameChangeAllowedAt())) {
					throw new ApiException(ErrorCode.NICKNAME_COOLDOWN);
				}
				users.rename(user, name, NicknamePolicy.nameKey(name), now);
				history.append(user, current.nickname(), name, now);
				return new RenameResult(account(user), true);
			});
			if (result.changed()) sessions.renameMember(id, result.account().nickname());
			return result;
		} catch (DuplicateKeyException duplicate) {
			throw new ApiException(ErrorCode.NICKNAME_TAKEN);
		}
	}
}
