package com.if1997.contract.game;

import java.util.Optional;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;

public interface PlayerActivityView {
	record Activity(String roomId, String gameId, GameMode mode) {}

	boolean hasAssignment(Principal principal);
	Optional<Activity> current(Principal principal, GameMode mode);
}
