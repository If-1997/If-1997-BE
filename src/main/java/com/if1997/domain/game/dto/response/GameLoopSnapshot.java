package com.if1997.domain.game.dto.response;

import java.util.List;

import com.if1997.contract.model.Phase;

/** GET /games/{gameId}/state의 loop 키. phaseEndsAt은 epoch 밀리초이고, 혼자 하기의 사고팔기는 시간 제한이 없어 null이다. */
public record GameLoopSnapshot(int turn, Phase phase, Long phaseEndsAt, List<Integer> readySeats, int speed) {
}
