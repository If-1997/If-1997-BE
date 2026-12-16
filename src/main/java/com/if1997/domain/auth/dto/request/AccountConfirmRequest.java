package com.if1997.domain.auth.dto.request;

import com.if1997.contract.member.AccountChangePlan.Operation;

public record AccountConfirmRequest(String confirmation, Operation operation) {}
