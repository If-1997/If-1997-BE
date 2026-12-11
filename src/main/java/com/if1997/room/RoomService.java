package com.if1997.room;

import java.time.Clock;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;

@Service
public class RoomService {

	/** 31^6 ≈ 8.9억 가지라 겹칠 일은 드물다. 이만큼 연달아 겹치면 생성기 쪽 문제로 본다. */
	static final int MAX_INVITE_CODE_ATTEMPTS = 10;

	private final RoomRegistry roomRegistry;
	private final InviteCodeGenerator inviteCodeGenerator;
	private final Clock clock;

	public RoomService(RoomRegistry roomRegistry, InviteCodeGenerator inviteCodeGenerator, Clock clock) {
		this.roomRegistry = roomRegistry;
		this.inviteCodeGenerator = inviteCodeGenerator;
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
