package com.if1997.contract.auth;

import com.if1997.contract.model.Principal;

/** 지금 요청을 보낸 사람을 알려 준다. 구현은 모듈 1 인증이 맡는다. */
public interface CurrentPrincipalProvider {

	Principal current();
}
