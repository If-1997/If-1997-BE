package com.if1997.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.contract.model.Seat;

class RoomTest {

	private static final Instant CREATED_AT = Instant.parse("2026-12-11T06:00:00Z");
	private static final Instant LATER = CREATED_AT.plusSeconds(5);

	private final Room room = Room.create("room-1", "ABC234", GameMode.MULTI, guest("host", "방장"), CREATED_AT);

	private static Principal guest(String id, String nickname) {
		return new Principal(PrincipalType.GUEST, id, nickname);
	}

	private Seat add(Principal principal) {
		return room.withLock(() -> room.addSeat(principal, LATER));
	}

	private void remove(Seat seat) {
		room.withLock(() -> {
			room.removeSeat(seat, LATER);
			return null;
		});
	}

	private static ErrorCode errorCodeOf(Throwable e) {
		return ((ApiException) e).errorCode();
	}

	@Test
	void 들어온_사람은_비어_있는_가장_작은_자리에_앉고_들어온_시각이_남는다() {
		Principal joiner = guest("b", "손님");

		Seat seat = add(joiner);

		assertThat(seat.seat()).isEqualTo(1);
		assertThat(seat.principal()).isEqualTo(joiner);
		assertThat(seat.nickname()).isEqualTo("손님");
		assertThat(seat.joinedAt()).isEqualTo(LATER);
		assertThat(seat.connected()).isTrue();
		assertThat(room.lastActivityAt()).isEqualTo(LATER);
		assertThat(room.seats()).extracting(Seat::seat).containsExactly(0, 1);
	}

	@Test
	void 방장을_포함해_4명이면_더_들어올_수_없다() {
		add(guest("b", "손님b"));
		add(guest("c", "손님c"));
		add(guest("d", "손님d"));

		assertThatThrownBy(() -> add(guest("e", "손님e")))
				.isInstanceOf(ApiException.class)
				.extracting(RoomTest::errorCodeOf)
				.isEqualTo(ErrorCode.ROOM_FULL);
		assertThat(room.seats()).hasSize(Room.MAX_SEATS);
	}

	@Test
	void 시작한_방에는_들어올_수_없다() {
		room.withLock(() -> {
			room.markPlaying();
			return null;
		});

		assertThatThrownBy(() -> add(guest("b", "손님")))
				.isInstanceOf(ApiException.class)
				.extracting(RoomTest::errorCodeOf)
				.isEqualTo(ErrorCode.GAME_ALREADY_STARTED);
		assertThat(room.seats()).hasSize(1);
	}

	@Test
	void 나간_자리_번호는_다음_사람이_다시_쓴다() {
		Seat first = add(guest("b", "손님b"));
		add(guest("c", "손님c"));

		remove(first);
		Seat next = add(guest("d", "손님d"));

		assertThat(next.seat()).isEqualTo(1);
		assertThat(room.seats()).extracting(Seat::seat).containsExactly(0, 1, 2);
	}

	@Test
	void 닉네임이_겹치면_두_번째_사람부터_번호를_붙인다() {
		Seat second = add(guest("b", "방장"));
		Seat third = add(guest("c", "방장"));

		assertThat(room.seats().get(0).nickname()).isEqualTo("방장");
		assertThat(second.nickname()).isEqualTo("방장#2");
		assertThat(third.nickname()).isEqualTo("방장#3");
	}

	@Test
	void 번호가_붙은_사람이_나가면_그_번호를_다음_사람이_쓴다() {
		Seat second = add(guest("b", "방장"));
		add(guest("c", "방장"));

		remove(second);
		Seat next = add(guest("d", "방장"));

		assertThat(next.nickname()).isEqualTo("방장#2");
	}

	@Test
	void 원래_이름을_쓰던_사람이_나가면_다음_사람은_번호_없이_쓴다() {
		Seat original = add(guest("b", "손님"));
		add(guest("c", "손님"));

		remove(original);
		Seat next = add(guest("d", "손님"));

		assertThat(next.nickname()).isEqualTo("손님");
	}

	@Test
	void 회원과_손님은_id가_같아도_다른_자리로_찾는다() {
		Principal member = new Principal(PrincipalType.USER, "1", "회원");
		Principal guestWithSameId = new Principal(PrincipalType.GUEST, "1", "손님");
		add(member);

		assertThat(room.withLock(() -> room.seatOf(member))).isPresent();
		assertThat(room.withLock(() -> room.seatOf(guestWithSameId))).isEmpty();
	}

	@Test
	void 닉네임이_바뀌어도_같은_사람의_자리를_찾는다() {
		add(guest("b", "처음이름"));

		assertThat(room.withLock(() -> room.seatOf(guest("b", "바뀐이름"))))
				.hasValueSatisfying(seat -> assertThat(seat.nickname()).isEqualTo("처음이름"));
	}

	@Test
	void 락_밖에서_자리를_바꾸면_막는다() {
		assertThatThrownBy(() -> room.addSeat(guest("b", "손님"), LATER))
				.isInstanceOf(IllegalStateException.class);
		assertThat(room.seats()).hasSize(1);
	}
}
