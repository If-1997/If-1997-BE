package com.if1997.domain.game.dto.event;

import com.if1997.contract.model.Phase;

/** PHASE_CHANGED의 payload. endsAt은 epoch 밀리초이고, 혼자 하기의 사고팔기는 시간 제한이 없어 null이다. */
public record PhaseChangedPayload(int turn, Phase phase, Long endsAt) {
}
