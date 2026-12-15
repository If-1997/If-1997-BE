package com.if1997.room;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.if1997.contract.CurrentPrincipalProvider;
import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.room.dto.CreateRoomRequest;
import com.if1997.room.dto.CreateRoomResponse;
import com.if1997.room.dto.JoinRoomResponse;
import com.if1997.room.dto.RoomPreviewResponse;
import com.if1997.room.dto.RoomSnapshot;

@RestController
@RequestMapping("/api/rooms")
public class RoomController {

	private final RoomService roomService;
	private final RoomSnapshotPart roomSnapshotPart;
	private final CurrentPrincipalProvider currentPrincipalProvider;

	public RoomController(RoomService roomService, RoomSnapshotPart roomSnapshotPart,
			CurrentPrincipalProvider currentPrincipalProvider) {
		this.roomService = roomService;
		this.roomSnapshotPart = roomSnapshotPart;
		this.currentPrincipalProvider = currentPrincipalProvider;
	}

	@PostMapping
	public CreateRoomResponse createRoom(@RequestBody CreateRoomRequest request) {
		if (request.mode() == null) {
			throw new ApiException(ErrorCode.INVALID_REQUEST, "mode는 SINGLE 또는 MULTI여야 합니다.");
		}
		Principal creator = currentPrincipalProvider.current();
		if (request.mode() == GameMode.MULTI && creator.type() != PrincipalType.USER) {
			throw new ApiException(ErrorCode.LOGIN_REQUIRED);
		}
		Room room = roomService.createRoom(creator, request.mode());
		return CreateRoomResponse.from(room);
	}

	@GetMapping("/by-code/{inviteCode}")
	public RoomPreviewResponse previewRoom(@PathVariable("inviteCode") String inviteCode) {
		return roomService.preview(inviteCode);
	}

	/** 로비 새로고침 복구 (#67). 초대 코드 없이 roomId만으로 조회한다. 참가자가 아니면 NOT_IN_ROOM. */
	@GetMapping("/{roomId}")
	public RoomSnapshot room(@PathVariable("roomId") String roomId) {
		Principal principal = currentPrincipalProvider.current();
		return roomService.withMemberLock(principal, roomId,
				seat -> (RoomSnapshot) roomSnapshotPart.snapshotFor(roomId, seat));
	}

	@PostMapping("/by-code/{inviteCode}/join")
	public JoinRoomResponse joinRoom(@PathVariable("inviteCode") String inviteCode) {
		JoinResult result = roomService.joinByInviteCode(currentPrincipalProvider.current(), inviteCode);
		return JoinRoomResponse.from(result);
	}

	@PostMapping("/{roomId}/leave")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void leaveRoom(@PathVariable("roomId") String roomId) {
		roomService.leave(currentPrincipalProvider.current(), roomId);
	}

	/** 혼자 하기 방을 포기하고 정리한다. 진행 중인 판을 버리고 새 게임을 시작할 때 부른다. */
	@PostMapping("/{roomId}/abandon")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void abandonRoom(@PathVariable("roomId") String roomId) {
		roomService.abandon(currentPrincipalProvider.current(), roomId);
	}
}
