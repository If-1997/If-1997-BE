package com.if1997.room;

import java.time.Clock;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
import com.if1997.contract.RoomBroadcaster;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.Seat;
import com.if1997.room.dto.HostChangedPayload;
import com.if1997.room.dto.PlayerEventPayload;
import com.if1997.room.dto.RoomPreviewResponse;

@Service
public class RoomService {

	/** 31^6 ≈ 8.9억 가지라 겹칠 일은 드물다. 이만큼 연달아 겹치면 생성기 쪽 문제로 본다. */
	static final int MAX_INVITE_CODE_ATTEMPTS = 10;

	private final RoomRegistry roomRegistry;
	private final InviteCodeGenerator inviteCodeGenerator;
	private final RoomBroadcaster roomBroadcaster;
	private final Clock clock;

	public RoomService(RoomRegistry roomRegistry, InviteCodeGenerator inviteCodeGenerator,
			RoomBroadcaster roomBroadcaster, Clock clock) {
		this.roomRegistry = roomRegistry;
		this.inviteCodeGenerator = inviteCodeGenerator;
		this.roomBroadcaster = roomBroadcaster;
		this.clock = clock;
	}

	/**
	 * 방을 만들고 만든 사람을 0번 자리의 방장으로 앉힌다.
	 * 한 사람은 동시에 방 하나에만 있을 수 있으므로, 이미 방에 있으면 ALREADY_IN_ROOM.
	 */
	public Room createRoom(Principal creator, GameMode mode) {
		String roomId = UUID.randomUUID().toString();
		String memberKey = creator.identityKey();
		if (!roomRegistry.assignMember(memberKey, roomId)) {
			throw new ApiException(ErrorCode.ALREADY_IN_ROOM);
		}
		try {
			String inviteCode = mode == GameMode.MULTI ? reserveInviteCode(roomId) : null;
			Room room = Room.create(roomId, inviteCode, mode, creator, clock.instant());
			roomRegistry.save(room);
			return room;
		} catch (RuntimeException e) {
			roomRegistry.releaseMember(memberKey, roomId);
			throw e;
		}
	}

	/**
	 * 초대 코드로 방에 들어가 자리를 받는다 (F3-2). 코드는 대소문자를 바꾸지 않고 그대로 비교한다.
	 * 이미 이 방에 있으면 그 자리를 그대로 돌려주고 PLAYER_JOINED는 다시 보내지 않는다.
	 *
	 * 4명 제한과 "한 사람은 방 하나" 확인을 모두 방 락 안에서 한다. 그래서 같은 사람이 같은 방에
	 * 동시에 들어와도 먼저 락을 잡은 요청이 자리를 만든 뒤에 나머지가 그 자리를 찾는다.
	 * PLAYER_JOINED도 락 안에서 보내, 이벤트 순서가 자리가 바뀐 순서와 같게 한다.
	 */
	public JoinResult joinByInviteCode(Principal principal, String inviteCode) {
		Room room = roomRegistry.findByInviteCode(inviteCode)
				.orElseThrow(() -> new ApiException(ErrorCode.ROOM_NOT_FOUND));
		return room.withLock(() -> {
			Optional<Seat> existing = room.seatOf(principal);
			if (existing.isPresent()) {
				return new JoinResult(room.roomId(), existing.get().seat());
			}
			Seat seat = takeSeat(room, principal);
			roomBroadcaster.toRoom(room.roomId(), RoomEvents.PLAYER_JOINED, PlayerEventPayload.from(seat));
			return new JoinResult(room.roomId(), seat.seat());
		});
	}

	/** 초대 링크 미리보기: 방장 닉네임, 인원, 최대 인원, 상태. 코드는 대소문자를 바꾸지 않고 비교한다. */
	public RoomPreviewResponse preview(String inviteCode) {
		Room room = roomRegistry.findByInviteCode(inviteCode)
				.orElseThrow(() -> new ApiException(ErrorCode.ROOM_NOT_FOUND));
		return room.withLock(() -> {
			String hostNickname = room.seats().stream()
					.filter(seat -> seat.seat() == room.hostSeat())
					.map(Seat::nickname)
					.findFirst()
					.orElse(null);
			return new RoomPreviewResponse(hostNickname, room.seats().size(), Room.MAX_SEATS, room.status());
		});
	}

	/**
	 * 방에서 나간다 (F3-2). 참가자가 아니면 NOT_IN_ROOM.
	 * 방장이 나가면 남은 사람 중 가장 먼저 들어온 사람이 이어받는다 (F3-3).
	 * 자리 비우기, 방 배정 풀기, 방장 이어받기를 모두 끝낸 뒤에 PLAYER_LEFT와 HOST_CHANGED를 보낸다.
	 * 알림 전송이 실패하면 예외는 그대로 올라가지만, 방 상태는 이미 나간 뒤의 모습이다.
	 * 대기실에서만 자리를 비운다. 게임 중에는 자리를 지우면 자리 번호로 묶인 장부와 순위가 깨지므로
	 * 지금은 자리를 그대로 둔다. 게임 중 나가기를 어떻게 보여줄지는 F4·F12 담당과 정한다.
	 */
	public void leave(Principal principal, String roomId) {
		Room room = roomRegistry.findById(roomId)
				.orElseThrow(() -> new ApiException(ErrorCode.ROOM_NOT_FOUND));
		room.withLock(() -> {
			Seat seat = room.seatOf(principal)
					.orElseThrow(() -> new ApiException(ErrorCode.NOT_IN_ROOM));
			if (room.status() != RoomStatus.LOBBY) {
				return null;
			}
			// 상태를 모두 바꾼 뒤에 알린다. 알림이 실패해도 방장 없는 방이 남지 않게 하려는 것이다.
			boolean wasHost = seat.seat() == room.hostSeat();
			room.removeSeat(seat, clock.instant());
			roomRegistry.releaseMember(principal.identityKey(), room.roomId());
			OptionalInt newHostSeat = wasHost ? room.passHostToEarliest() : OptionalInt.empty();
			// TODO F3-4: 아무도 남지 않으면 방을 지우고 초대 코드를 반납한다.

			roomBroadcaster.toRoom(room.roomId(), RoomEvents.PLAYER_LEFT, PlayerEventPayload.from(seat));
			newHostSeat.ifPresent(hostSeat -> roomBroadcaster.toRoom(
					room.roomId(), RoomEvents.HOST_CHANGED, new HostChangedPayload(hostSeat)));
			return null;
		});
	}

	/** 이 사람을 방에 배정하고 자리에 앉힌다. 앉지 못하면 배정을 풀어 다른 방에 들어갈 수 있게 한다. */
	private Seat takeSeat(Room room, Principal principal) {
		String memberKey = principal.identityKey();
		if (!roomRegistry.assignMember(memberKey, room.roomId())) {
			throw new ApiException(ErrorCode.ALREADY_IN_ROOM);
		}
		try {
			return room.addSeat(principal, clock.instant());
		} catch (RuntimeException e) {
			roomRegistry.releaseMember(memberKey, room.roomId());
			throw e;
		}
	}

	private String reserveInviteCode(String roomId) {
		for (int attempt = 0; attempt < MAX_INVITE_CODE_ATTEMPTS; attempt++) {
			String candidate = inviteCodeGenerator.generate();
			if (roomRegistry.reserveInviteCode(candidate, roomId)) {
				return candidate;
			}
		}
		throw new IllegalStateException(
				"초대 코드를 " + MAX_INVITE_CODE_ATTEMPTS + "번 연속으로 겹치지 않게 만들지 못했습니다.");
	}
}
