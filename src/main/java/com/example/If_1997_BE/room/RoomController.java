package com.example.If_1997_BE.room;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.If_1997_BE.auth.CurrentPrincipalProvider;
import com.example.If_1997_BE.common.error.ApiException;
import com.example.If_1997_BE.common.error.ErrorCode;
import com.example.If_1997_BE.room.dto.CreateRoomRequest;
import com.example.If_1997_BE.room.dto.CreateRoomResponse;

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
