package com.if1997.global.web;

import jakarta.servlet.http.HttpServletRequest;

public final class GameActivityRequest {
	private static final String UNCHANGED = GameActivityRequest.class.getName() + ".unchanged";

	private GameActivityRequest() {}

	public static void markUnchanged(HttpServletRequest request) {
		request.setAttribute(UNCHANGED, true);
	}

	public static boolean isUnchanged(HttpServletRequest request) {
		return Boolean.TRUE.equals(request.getAttribute(UNCHANGED));
	}
}
