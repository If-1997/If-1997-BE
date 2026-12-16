package com.if1997.domain.auth.controller;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.if1997.domain.auth.service.AuthService;
import com.if1997.domain.auth.service.SocialLoginService;
import com.if1997.global.exception.ApiException;

@RestController
@RequestMapping("/api/auth/{provider:naver|google}")
public class SocialLoginController {
	private final SocialLoginService service;

	public SocialLoginController(SocialLoginService service) {
		this.service = service;
	}

	@GetMapping("/login")
	public ResponseEntity<Void> login(@PathVariable("provider") String path,
			HttpServletRequest http,
			@RequestParam(name = "remember", defaultValue = "false") boolean remember,
			@RequestParam(name = "returnTo", defaultValue = "/enter") String returnTo,
			@CookieValue(name = AuthService.FLOW_COOKIE, required = false) String previousFlow) {
		return service.login(path, http, remember, returnTo, previousFlow);
	}

	@GetMapping("/callback")
	public ResponseEntity<Void> callback(@PathVariable("provider") String path,
			@RequestParam(name = "code", required = false) String code,
			@RequestParam(name = "state", required = false) String state,
			@CookieValue(name = AuthService.FLOW_COOKIE, required = false) String browser, Authentication previous) {
		return service.callback(path, code, state, browser, previous);
	}

	@PostMapping("/signup")
	public ResponseEntity<Void> signup(@PathVariable("provider") String path,
			@RequestParam(name = "nickname", required = false) String nickname,
			@CookieValue(name = AuthService.FLOW_COOKIE, required = false) String browser, Authentication previous) {
		return service.signup(path, nickname, browser, previous);
	}

	@ExceptionHandler(ApiException.class)
	ResponseEntity<Void> apiError(ApiException exception) {
		return service.apiError(exception);
	}

	@ExceptionHandler(DataAccessException.class)
	ResponseEntity<Void> databaseError() {
		return service.databaseError();
	}
}
