package com.if1997.contract.auth;

import java.util.Optional;

import com.if1997.contract.model.Principal;

public interface SessionAccess {
	record Connection(String id, Principal principal) {}

	String cookieName();
	Optional<Connection> verify(String token);
	boolean active(Connection connection);
	boolean attach(Connection connection, String socketId, Runnable close);
	void detach(Connection connection, String socketId);
}
