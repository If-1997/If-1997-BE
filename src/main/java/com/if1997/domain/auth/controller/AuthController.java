package com.if1997.domain.auth.controller;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.if1997.domain.auth.dto.request.GuestLoginRequest;
import com.if1997.domain.auth.dto.response.MeResponse;
import com.if1997.domain.auth.service.AuthService;

@RestController
@RequestMapping("/api")
public class AuthController {
	private final AuthService service;

	public AuthController(AuthService service) {
		this.service = service;
	}

	@PostMapping("/auth/guest")
	public ResponseEntity<MeResponse> startAsGuest(@RequestBody(required = false) GuestLoginRequest request,
			HttpServletRequest http) {
		return service.startAsGuest(request, http);
	}

	@PostMapping("/auth/logout")
	public ResponseEntity<Void> logout(Authentication authentication,
			@CookieValue(name = AuthService.FLOW_COOKIE, required = false) String flow) {
		return service.logout(authentication, flow);
	}

	@GetMapping("/me")
	public MeResponse me() {
		return service.me();
	}
}
