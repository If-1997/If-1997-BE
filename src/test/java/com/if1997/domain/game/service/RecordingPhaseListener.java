package com.if1997.domain.game.service;

import java.util.List;

import org.springframework.core.annotation.Order;

import com.if1997.contract.game.PhaseListener;
import com.if1997.contract.game.PhaseListenerOrder;
import com.if1997.contract.model.Phase;
import com.if1997.contract.room.RoomContext;

/**
 * 불린 순서를 공유 목록에 "이름:사건" 모양으로 남기는 가짜 리스너.
 * 순서 확인을 위해 6·8·9·10a 역할마다 @Order가 붙은 하위 클래스를 둔다.
 */
abstract class RecordingPhaseListener implements PhaseListener {

	private final String name;
	private final List<String> calls;

	RecordingPhaseListener(String name, List<String> calls) {
		this.name = name;
		this.calls = calls;
	}

	@Override
	public void onGameStart(RoomContext room, String gameId) {
		calls.add(name + ":start");
	}

	@Override
	public void onPhaseStart(RoomContext room, int turn, Phase phase) {
		calls.add(name + ":phase:" + turn + ":" + phase);
	}

	@Override
	public void onPlaybackTick(RoomContext room, int turn, int week) {
		calls.add(name + ":tick:" + turn + ":" + week);
	}

	@Override
	public void onGameEnd(RoomContext room, boolean aborted) {
		calls.add(name + ":end:" + aborted);
	}

	@Order(PhaseListenerOrder.MARKET)
	static class Market extends RecordingPhaseListener {
		Market(List<String> calls) {
			super("6", calls);
		}
	}

	@Order(PhaseListenerOrder.LEDGER)
	static class Ledger extends RecordingPhaseListener {
		Ledger(List<String> calls) {
			super("8", calls);
		}
	}

	@Order(PhaseListenerOrder.RANKING)
	static class Ranking extends RecordingPhaseListener {
		Ranking(List<String> calls) {
			super("9", calls);
		}
	}

	@Order(PhaseListenerOrder.RESULT_STORE)
	static class ResultStore extends RecordingPhaseListener {
		ResultStore(List<String> calls) {
			super("10a", calls);
		}
	}
}
