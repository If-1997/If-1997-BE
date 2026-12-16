package com.if1997.domain.auth.controller;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.if1997.domain.auth.dto.request.NicknameChangeRequest;
import com.if1997.domain.auth.dto.response.MemberResponse;
import com.if1997.domain.auth.dto.response.NicknameAvailabilityResponse;
import com.if1997.domain.auth.service.AuthService;

@RestController
@RequestMapping("/api")
public class AccountController {
	private final AuthService service;

	public AccountController(AuthService service) {
		this.service = service;
	}

	@GetMapping("/auth/nickname")
	NicknameAvailabilityResponse available(HttpServletRequest http,
			@RequestParam(name = "nickname", required = false) String nickname) {
		return service.available(http, nickname);
	}

	@GetMapping("/me/account")
	MemberResponse account(Authentication auth) {
		return service.account(auth);
	}

	@PatchMapping("/me/nickname")
	public ResponseEntity<MemberResponse> rename(Authentication auth, @RequestBody NicknameChangeRequest request) {
		return service.rename(auth, request);
	}
}
