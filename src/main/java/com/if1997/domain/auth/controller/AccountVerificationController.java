package com.if1997.domain.auth.controller;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.if1997.domain.auth.dto.request.AccountConfirmRequest;
import com.if1997.domain.auth.dto.response.AccountAuthorizationResponse;
import com.if1997.domain.auth.dto.response.AccountAuthorizationResponse.Preview;
import com.if1997.domain.auth.dto.response.MemberResponse;
import com.if1997.domain.auth.service.AccountVerificationService;
import com.if1997.domain.auth.service.AuthService;

@RestController
@RequestMapping("/api")
public class AccountVerificationController {
	private final AccountVerificationService service;

	public AccountVerificationController(AccountVerificationService service) {
		this.service = service;
	}

	@PostMapping(path = "/auth/{provider:google|naver}/{action:link|unlink}", consumes = MediaType.APPLICATION_JSON_VALUE)
	ResponseEntity<AccountAuthorizationResponse> start(Authentication auth, HttpServletRequest http,
			@PathVariable("provider") String path, @PathVariable("action") String action,
			@CookieValue(name = AuthService.FLOW_COOKIE, required = false) String previous) {
		return service.start(auth, http, path, action, previous);
	}

	@GetMapping("/auth/account/pending")
	Preview pending(Authentication auth,
			@CookieValue(name = AuthService.FLOW_COOKIE, required = false) String browser) {
		return service.pending(auth, browser);
	}

	@PostMapping(path = "/auth/account/confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
	ResponseEntity<MemberResponse> confirm(Authentication auth, @RequestBody AccountConfirmRequest request,
			@CookieValue(name = AuthService.FLOW_COOKIE, required = false) String browser) {
		return service.confirm(auth, request, browser);
	}
}
