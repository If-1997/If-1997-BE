package com.if1997.domain.room.controller;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.JsonNode;

import com.if1997.contract.auth.CurrentPrincipalProvider;
import com.if1997.contract.model.Principal;
import com.if1997.domain.room.dto.request.CreateRoomRequest;
import com.if1997.domain.room.dto.response.CreateRoomResponse;
import com.if1997.domain.room.dto.response.JoinRoomResponse;
import com.if1997.domain.room.dto.response.RoomPreviewResponse;
import com.if1997.domain.room.dto.response.RoomSnapshot;
import com.if1997.domain.room.service.JoinResult;
import com.if1997.domain.room.service.RoomService;
import com.if1997.domain.room.service.RoomSnapshotPart;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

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
		return roomService.create(creator, request.mode(),
				request.maxPlayers() == null ? null : capacity(request.maxPlayers()));
	}

	public record CapacityRequest(JsonNode maxPlayers) {}
	public record LobbyReadyRequest(String requestId, JsonNode ready) {}

	private static int capacity(JsonNode value) {
		if (value == null || !value.isIntegralNumber() || !value.canConvertToInt()) {
			throw new ApiException(ErrorCode.INVALID_REQUEST);
		}
		return value.intValue();
	}

	@PostMapping("/{roomId}/capacity")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void changeCapacity(@PathVariable("roomId") String roomId, @RequestBody CapacityRequest request) {
		roomService.changeCapacity(currentPrincipalProvider.current(), roomId, capacity(request.maxPlayers()));
	}

	@PostMapping("/{roomId}/ready")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void ready(@PathVariable("roomId") String roomId, @RequestBody LobbyReadyRequest request) {
		if (request.requestId() == null || request.requestId().isBlank() || request.requestId().length() > 64
				|| request.ready() == null || !request.ready().isBoolean()) {
			throw new ApiException(ErrorCode.INVALID_REQUEST);
		}
		roomService.setReady(currentPrincipalProvider.current(), roomId, request.requestId(), request.ready().booleanValue());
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
