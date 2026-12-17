package com.if1997.domain.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.contract.model.Seat;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

class RoomTest {

	private static final Instant CREATED_AT = Instant.parse("2026-12-11T06:00:00Z");
	private static final Instant LATER = CREATED_AT.plusSeconds(5);

	private final Room room = Room.create("room-1", "ABC234", GameMode.MULTI, guest("host", "방장"), CREATED_AT, 4);

	private static Principal guest(String id, String nickname) {
		return new Principal(PrincipalType.GUEST, id, nickname);
	}

	private Seat add(Principal principal) {
		return room.withLock(() -> room.addSeat(principal, LATER));
	}

	private Seat addAt(Principal principal, Instant joinedAt) {
		return room.withLock(() -> room.addSeat(principal, joinedAt));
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
		assertThat(seat.connected()).isFalse();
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
		assertThat(room.seats()).hasSize(room.maxPlayers());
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
	void 방장은_남은_사람_중_가장_먼저_들어온_사람에게_넘어간다() {
		Seat early = addAt(guest("b", "손님b"), CREATED_AT.plusSeconds(1));
		Seat late = addAt(guest("c", "손님c"), CREATED_AT.plusSeconds(2));
		remove(early);
		Seat reused = addAt(guest("d", "손님d"), CREATED_AT.plusSeconds(3));
		remove(room.seats().get(0));

		assertThat(room.withLock(room::passHostToEarliest)).hasValue(late.seat());
		assertThat(room.hostSeat()).isEqualTo(2);
		assertThat(reused.seat()).isEqualTo(1);
	}

	@Test
	void 들어온_시각이_같으면_자리_번호가_작은_사람이_방장이_된다() {
		addAt(guest("c", "손님c"), LATER);
		addAt(guest("b", "손님b"), LATER);
		remove(room.seats().get(0));

		assertThat(room.withLock(room::passHostToEarliest)).hasValue(1);
	}

	@Test
	void 남은_사람이_없으면_방장을_넘기지_않는다() {
		remove(room.seats().get(0));

		assertThat(room.withLock(room::passHostToEarliest)).isEmpty();
		assertThat(room.hostSeat()).isZero();
	}

	@Test
	void 락_밖에서_자리를_바꾸면_막는다() {
		assertThatThrownBy(() -> room.addSeat(guest("b", "손님"), LATER))
				.isInstanceOf(IllegalStateException.class);
		assertThat(room.seats()).hasSize(1);
	}

	@Test
	void 받은_자리_목록은_나중에_들어온_사람이_반영되지_않는_복사본이다() {
		List<Seat> before = room.seats();

		add(guest("b", "손님"));

		assertThat(before).hasSize(1);
		assertThat(room.seats()).hasSize(2);
	}

	@Test
	void 받은_자리_목록은_바꿀_수_없다() {
		List<Seat> seats = room.seats();

		assertThatThrownBy(() -> seats.add(seats.get(0)))
				.isInstanceOf(UnsupportedOperationException.class);
	}

	// ---- 방 정리 (F3-4) ----

	@Test
	void 닫힌_방에는_자리를_만들_수_없다() {
		room.withLock(() -> {
			room.close();
			return null;
		});

		assertThatThrownBy(() -> add(guest("b", "손님")))
				.isInstanceOf(ApiException.class)
				.extracting(RoomTest::errorCodeOf)
				.isEqualTo(ErrorCode.ROOM_NOT_FOUND);
		assertThat(room.isClosed()).isTrue();
		assertThat(room.seats()).hasSize(1);
	}

	@Test
	void 입력_시각을_남기면_lastActivityAt이_바뀐다() {
		room.withLock(() -> {
			room.recordActivity(LATER);
			return null;
		});

		assertThat(room.lastActivityAt()).isEqualTo(LATER);
	}

	@Test
	void 닫기와_입력_시각_남기기는_withLock_밖에서_부르면_실패한다() {
		assertThatThrownBy(room::close).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> room.recordActivity(LATER)).isInstanceOf(IllegalStateException.class);
		assertThat(room.isClosed()).isFalse();
	}
}
