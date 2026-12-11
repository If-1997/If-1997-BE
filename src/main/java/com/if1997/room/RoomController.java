package com.if1997.room;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.if1997.contract.CurrentPrincipalProvider;
import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
import com.if1997.room.dto.CreateRoomRequest;
import com.if1997.room.dto.CreateRoomResponse;

@RestController
@RequestMapping("/api/rooms")
public class RoomController {

	private final RoomService roomService;
	private final CurrentPrincipalProvider currentPrincipalProvider;

	public RoomController(RoomService roomService, CurrentPrincipalProvider currentPrincipalProvider) {
		this.roomService = roomService;
		this.currentPrincipalProvider = currentPrincipalProvider;
	}

	@PostMapping
	public CreateRoomResponse createRoom(@RequestBody CreateRoomRequest request) {
		if (request.mode() == null) {
			throw new ApiException(ErrorCode.INVALID_REQUEST, "mode는 SINGLE 또는 MULTI여야 합니다.");
		}
		Room room = roomService.createRoom(currentPrincipalProvider.current(), request.mode());
		return CreateRoomResponse.from(room);
	}
}
