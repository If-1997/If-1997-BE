package com.if1997.contract.member;

import com.if1997.contract.model.Principal;

public record AccountChangePlan(VerifiedAccountChange verified, Principal source, Operation operation) {
	public enum Operation { LINK, UNLINK, MERGE }
}
