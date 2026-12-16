package com.if1997.domain.member.service;

import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.if1997.contract.auth.MemberSessionManager;
import com.if1997.contract.game.PlayerActivityView;
import com.if1997.contract.member.AccountChangePlan;
import com.if1997.contract.member.AccountChangePlan.Operation;
import com.if1997.contract.member.VerifiedAccountChange;
import com.if1997.contract.model.Principal;
import com.if1997.contract.result.PendingGameResults;
import com.if1997.domain.member.repository.MemberRepository;
import com.if1997.domain.member.repository.OAuthAccountRepository;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

@Service
class AccountLinkService {
	private final MemberRepository users;
	private final OAuthAccountRepository accounts;
	private final AccountMergeService merges;
	private final TransactionTemplate transaction;
	private final MemberSessionManager sessions;
	private final PlayerActivityView activity;
	private final PendingGameResults results;

	AccountLinkService(MemberRepository users,
			OAuthAccountRepository accounts,
			AccountMergeService merges,
			TransactionTemplate transaction,
			MemberSessionManager sessions,
			PlayerActivityView activity,
			PendingGameResults results) {
		this.users = users;
		this.accounts = accounts;
		this.merges = merges;
		this.transaction = transaction;
		this.sessions = sessions;
		this.activity = activity;
		this.results = results;
	}

	AccountChangePlan prepare(VerifiedAccountChange verified, Principal owner, Principal current) {
		return AccountChange.prepare(verified, owner, current);
	}

	void apply(Principal current, AccountChangePlan plan, String sessionId, Runnable consumeConfirmation) {
		String id = current.id();
		boolean merge = plan.operation() == Operation.MERGE;
		String other = merge ? plan.source().id() : id;
		try {
			if (activity.hasAssignment(current) || (merge && activity.hasAssignment(plan.source()))) {
				throw new ApiException(ErrorCode.ACCOUNT_IN_ROOM);
			}
			if (merge && (results.hasPending(id) || results.hasPending(other))) {
				throw new ApiException(ErrorCode.ACCOUNT_RESULT_PENDING);
			}
			consumeConfirmation.run();
			transaction.executeWithoutResult(status -> persist(Long.parseLong(id), Long.parseLong(other), plan));
			if (merge) sessions.revokeOtherSessions(other, null);
			sessions.revokeOtherSessions(id, sessionId);
		} catch (DuplicateKeyException duplicate) {
			throw new ApiException(ErrorCode.ACCOUNT_CONFLICT);
		}
	}

	private void persist(long user, long other, AccountChangePlan plan) {
		if (!users.lock(Math.min(user, other)) || (other != user && !users.lock(Math.max(user, other)))) {
			throw new ApiException(ErrorCode.ACCOUNT_CONFLICT);
		}
		var verified = plan.verified();
		var proof = accounts.find(verified.proofProvider(), verified.proofKey());
		if (proof.isEmpty() || !proof.get().id().equals(Long.toString(user))) {
			throw new ApiException(ErrorCode.ACCOUNT_VERIFICATION_FAILED);
		}
		var owner = accounts.find(verified.target(), verified.targetKey());
		if (!owner.equals(Optional.ofNullable(plan.source()))) throw new ApiException(ErrorCode.ACCOUNT_CONFLICT);
		switch (plan.operation()) {
			case LINK -> accounts.attach(user, verified.target(), verified.targetKey());
			case UNLINK -> {
				if (accounts.providers(user).size() < 2) throw new ApiException(ErrorCode.LAST_PROVIDER);
				if (accounts.detach(user, verified.target(), verified.targetKey()) != 1) {
					throw new ApiException(ErrorCode.ACCOUNT_CONFLICT);
				}
				users.replaceLogin(user, verified.proofProvider(), verified.proofKey());
			}
			case MERGE -> merges.merge(user, other);
		}
	}
}
