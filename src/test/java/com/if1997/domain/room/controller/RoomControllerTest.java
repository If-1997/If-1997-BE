package com.if1997.domain.room.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.if1997.contract.fake.RecordingRoomBroadcaster;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.room.invite.RandomInviteCodeGenerator;
import com.if1997.domain.room.service.Room;
import com.if1997.domain.room.service.RoomRegistry;
import com.if1997.domain.room.service.RoomService;
import com.if1997.domain.room.service.RoomSnapshotPart;
import com.if1997.global.exception.GlobalExceptionHandler;

class RoomControllerTest {

	private static final Principal HOST = new Principal(PrincipalType.USER, "1", "방장");

	private RoomRegistry registry;
	private MockMvc mockMvc;
	private RoomService roomService;
	/** 지금 요청을 보낸 사람. 테스트마다 바꿔서 여러 사람이 요청하는 것처럼 쓴다. */
	private Principal current = HOST;

	@BeforeEach
	void setUp() {
		registry = new RoomRegistry();
		roomService = new RoomService(
				registry, new RandomInviteCodeGenerator(), new RecordingRoomBroadcaster(), Clock.systemUTC());
		RoomController controller = new RoomController(roomService, new RoomSnapshotPart(registry), () -> current);
		mockMvc = MockMvcBuilders.standaloneSetup(controller)
				.setControllerAdvice(new GlobalExceptionHandler())
				.build();
	}

	private static Principal guest(String id) {
		return new Principal(PrincipalType.GUEST, id, "손님" + id);
	}

	/** current로 같이 하기 방을 만들고 초대 코드를 돌려준다. */
	private String createMultiRoom() throws Exception {
		String body = postRooms("{\"mode\":\"MULTI\",\"maxPlayers\":4}")
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return JsonPath.read(body, "$.inviteCode");
	}

	private ResultActions join(String inviteCode) throws Exception {
		return mockMvc.perform(post("/api/rooms/by-code/{inviteCode}/join", inviteCode));
	}

	private ResultActions leave(String roomId) throws Exception {
		return mockMvc.perform(post("/api/rooms/{roomId}/leave", roomId));
	}

	private ResultActions postRooms(String body) throws Exception {
		return mockMvc.perform(post("/api/rooms")
				.contentType(MediaType.APPLICATION_JSON)
				.content(body));
	}

	@Test
	@DisplayName("함께 하기 방을 만들면 roomId와 6자리 초대 코드를 반환한다")
	void returnsRoomIdAndInviteCodeForMultiplayer() throws Exception {
		postRooms("{\"mode\":\"MULTI\",\"maxPlayers\":4}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.roomId").isNotEmpty())
				.andExpect(jsonPath("$.inviteCode").value(matchesPattern("[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}")));
	}

	@Test
	@DisplayName("혼자 하기 방은 초대 코드가 null이다")
	void omitsInviteCodeForSolo() throws Exception {
		postRooms("{\"mode\":\"SINGLE\"}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.roomId").isNotEmpty())
				.andExpect(jsonPath("$.inviteCode").value(nullValue()));
	}

	@Test
	@DisplayName("만든 방은 저장소에 등록되고 생성자가 0번 자리의 방장이 된다")
	void storesRoomWithCreatorAsHost() throws Exception {
		String body = postRooms("{\"mode\":\"MULTI\",\"maxPlayers\":4}")
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		String roomId = JsonPath.read(body, "$.roomId");
		String inviteCode = JsonPath.read(body, "$.inviteCode");

		assertThat(registry.findByInviteCode(inviteCode)).hasValueSatisfying(room -> {
			assertThat(room.roomId()).isEqualTo(roomId);
			assertThat(room.hostSeat()).isZero();
			assertThat(room.seats()).singleElement()
					.satisfies(seat -> assertThat(seat.principal()).isEqualTo(HOST));
		});
	}

	@Test
	@DisplayName("같은 모드의 방을 다시 만들면 409 ALREADY_IN_ROOM을 반환한다")
	void rejectsCreationWhenAlreadyInRoom() throws Exception {
		postRooms("{\"mode\":\"MULTI\",\"maxPlayers\":4}").andExpect(status().isOk());

		postRooms("{\"mode\":\"MULTI\",\"maxPlayers\":4}")
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ALREADY_IN_ROOM"))
				.andExpect(jsonPath("$.message").isNotEmpty());
	}

	@Test
	@DisplayName("mode가 없으면 INVALID_REQUEST를 반환한다")
	void rejectsMissingMode() throws Exception {
		postRooms("{}")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
	}

	@Test
	@DisplayName("mode가 null이면 INVALID_REQUEST를 반환한다")
	void rejectsNullMode() throws Exception {
		postRooms("{\"mode\":null}")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
	}

	@Test
	@DisplayName("정의되지 않은 mode는 INVALID_REQUEST를 반환한다")
	void rejectsUnknownMode() throws Exception {
		postRooms("{\"mode\":\"DUO\"}")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
	}

	@Test
	@DisplayName("요청 본문이 비어 있으면 INVALID_REQUEST를 반환한다")
	void rejectsEmptyBody() throws Exception {
		postRooms("")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
	}

	@Test
	@DisplayName("잘못된 JSON은 INVALID_REQUEST를 반환한다")
	void rejectsMalformedJson() throws Exception {
		postRooms("{\"mode\":")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
	}

	// ---- 입장과 퇴장 (F3-2) ----

	@Test
	@DisplayName("초대 코드로 입장하면 roomId와 자리 번호를 반환한다")
	void returnsRoomAndSeatOnJoin() throws Exception {
		String inviteCode = createMultiRoom();
		String roomId = registry.findByInviteCode(inviteCode).orElseThrow().roomId();
		current = guest("b");

		join(inviteCode)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.roomId").value(roomId))
				.andExpect(jsonPath("$.seat").value(1));
	}

	@Test
	@DisplayName("같은 사람이 다시 입장하면 기존 자리와 200을 반환한다")
	void returnsSameSeatOnRejoin() throws Exception {
		String inviteCode = createMultiRoom();
		current = guest("b");
		join(inviteCode).andExpect(status().isOk());

		join(inviteCode)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.seat").value(1));
	}

	@Test
	@DisplayName("존재하지 않는 초대 코드로 입장하면 404 ROOM_NOT_FOUND를 반환한다")
	void rejectsUnknownInviteCode() throws Exception {
		join("ZZZ999")
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("ROOM_NOT_FOUND"));
	}

	@Test
	@DisplayName("가득 찬 방에 입장하면 409 ROOM_FULL을 반환한다")
	void rejectsJoinWhenFull() throws Exception {
		String inviteCode = createMultiRoom();
		for (String id : new String[] {"b", "c", "d"}) {
			current = guest(id);
			join(inviteCode).andExpect(status().isOk());
		}
		current = guest("e");

		join(inviteCode)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ROOM_FULL"));
	}

	@Test
	@DisplayName("다른 방에 참여 중이면 409 ALREADY_IN_ROOM을 반환한다")
	void rejectsJoinFromAnotherRoom() throws Exception {
		String inviteCode = createMultiRoom();
		current = new Principal(PrincipalType.USER, "2", "두번째방장");
		createMultiRoom();

		join(inviteCode)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ALREADY_IN_ROOM"));
	}

	@Test
	@DisplayName("방에서 나가면 본문 없이 204를 반환한다")
	void returnsNoContentOnLeave() throws Exception {
		String inviteCode = createMultiRoom();
		Room room = registry.findByInviteCode(inviteCode).orElseThrow();
		current = guest("b");
		join(inviteCode).andExpect(status().isOk());

		leave(room.roomId())
				.andExpect(status().isNoContent())
				.andExpect(result -> assertThat(result.getResponse().getContentAsString()).isEmpty());
		assertThat(room.seats()).hasSize(1);
	}

	@Test
	@DisplayName("참가자가 아닌 사람이 나가면 409 NOT_IN_ROOM을 반환한다")
	void rejectsLeaveByNonParticipant() throws Exception {
		String inviteCode = createMultiRoom();
		String roomId = registry.findByInviteCode(inviteCode).orElseThrow().roomId();
		current = guest("stranger");

		leave(roomId)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("NOT_IN_ROOM"));
	}

	@Test
	@DisplayName("없는 방에서 나가면 404 ROOM_NOT_FOUND를 반환한다")
	void rejectsLeaveFromUnknownRoom() throws Exception {
		leave("no-such-room")
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("ROOM_NOT_FOUND"));
	}

	// ---- 초대 링크 미리보기 ----

	@Test
	@DisplayName("초대 링크 미리보기에서 방장 닉네임과 인원, 상태를 반환한다")
	void previewsHostPlayerCountAndStatus() throws Exception {
		String inviteCode = createMultiRoom();

		mockMvc.perform(get("/api/rooms/by-code/{inviteCode}", inviteCode))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.hostNickname").value(HOST.nickname()))
				.andExpect(jsonPath("$.playerCount").value(1))
				.andExpect(jsonPath("$.maxPlayers").value(4))
				.andExpect(jsonPath("$.status").value("LOBBY"));
	}

	@Test
	@DisplayName("없는 초대 코드로 미리보기를 요청하면 404 ROOM_NOT_FOUND를 반환한다")
	void rejectsPreviewForUnknownCode() throws Exception {
		mockMvc.perform(get("/api/rooms/by-code/{inviteCode}", "ZZZ999"))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("ROOM_NOT_FOUND"));
	}

	// ---- 로비 새로고침 복구 (#67) ----

	@Test
	@DisplayName("참가자는 roomId만으로 참가자·방장·상태·모드·초대 코드를 받는다")
	void roomByIdReturnsSnapshotForAParticipant() throws Exception {
		String inviteCode = createMultiRoom();
		String roomId = registry.findByInviteCode(inviteCode).orElseThrow().roomId();

		mockMvc.perform(get("/api/rooms/{roomId}", roomId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.hostSeat").value(0))
				.andExpect(jsonPath("$.status").value("LOBBY"))
				.andExpect(jsonPath("$.mode").value("MULTI"))
				.andExpect(jsonPath("$.inviteCode").value(inviteCode))
				.andExpect(jsonPath("$.participants[0].nickname").value(HOST.nickname()));
	}

	@Test
	@DisplayName("참가자가 아니면 409 NOT_IN_ROOM")
	void roomByIdRejectsANonParticipant() throws Exception {
		String inviteCode = createMultiRoom();
		String roomId = registry.findByInviteCode(inviteCode).orElseThrow().roomId();
		current = guest("stranger");

		mockMvc.perform(get("/api/rooms/{roomId}", roomId))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("NOT_IN_ROOM"));
	}

	@Test
	@DisplayName("모르는 방이면 404 ROOM_NOT_FOUND")
	void roomByIdFailsForAnUnknownRoom() throws Exception {
		mockMvc.perform(get("/api/rooms/{roomId}", "no-such-room"))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("ROOM_NOT_FOUND"));
	}

	// ---- 혼자 하기 포기 ----

	private ResultActions abandon(String roomId) throws Exception {
		return mockMvc.perform(post("/api/rooms/{roomId}/abandon", roomId));
	}

	private String createSingleRoom() throws Exception {
		String body = postRooms("{\"mode\":\"SINGLE\"}")
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return JsonPath.read(body, "$.roomId");
	}

	@Test
	@DisplayName("혼자 하기를 포기하면 204를 반환하고 바로 새 방을 만들 수 있다")
	void allowsNewRoomAfterAbandoningSolo() throws Exception {
		String roomId = createSingleRoom();
		Room room = registry.findById(roomId).orElseThrow();
		room.withLock(() -> {
			roomService.markPlaying(room);
			return null;
		});
		postRooms("{\"mode\":\"SINGLE\"}")
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ALREADY_IN_ROOM"));

		abandon(roomId)
				.andExpect(status().isNoContent())
				.andExpect(result -> assertThat(result.getResponse().getContentAsString()).isEmpty());

		assertThat(registry.findById(roomId)).isEmpty();
		postRooms("{\"mode\":\"SINGLE\"}").andExpect(status().isOk());
	}

	@Test
	@DisplayName("함께 하기 방을 포기하면 400 INVALID_REQUEST를 반환한다")
	void rejectsMultiplayerAbandonment() throws Exception {
		String inviteCode = createMultiRoom();
		String roomId = registry.findByInviteCode(inviteCode).orElseThrow().roomId();

		abandon(roomId)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		assertThat(registry.findById(roomId)).isPresent();
	}

	@Test
	@DisplayName("참가자가 아닌 사람이 방을 포기하면 409 NOT_IN_ROOM을 반환한다")
	void rejectsAbandonmentByNonParticipant() throws Exception {
		String roomId = createSingleRoom();
		current = guest("stranger");

		abandon(roomId)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("NOT_IN_ROOM"));
		assertThat(registry.findById(roomId)).isPresent();
	}

	@Test
	@DisplayName("없는 방을 포기하면 404 ROOM_NOT_FOUND를 반환한다")
	void rejectsAbandonmentOfUnknownRoom() throws Exception {
		abandon("no-such-room")
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("ROOM_NOT_FOUND"));
	}

	@Test
	@DisplayName("혼자 하기 방에 있는 손님은 함께 하기 생성 시 403, 회원은 한 번만 생성할 수 있다")
	void checksMultiPermissionBeforeRoomMembership() throws Exception {
		current = guest("playing");
		postRooms("{\"mode\":\"SINGLE\"}").andExpect(status().isOk());
		postRooms("{\"mode\":\"MULTI\",\"maxPlayers\":4}").andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("LOGIN_REQUIRED"));

		current = HOST;
		postRooms("{\"mode\":\"SINGLE\"}").andExpect(status().isOk());
		postRooms("{\"mode\":\"MULTI\",\"maxPlayers\":4}").andExpect(status().isOk());
		postRooms("{\"mode\":\"MULTI\",\"maxPlayers\":4}").andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ALREADY_IN_ROOM"));
	}

	@Test
	@DisplayName("손님은 혼자 하기 방만 만들 수 있다")
	void restrictsGuestsToSoloRoomCreation() throws Exception {
		current = guest("solo");
		postRooms("{\"mode\":\"MULTI\",\"maxPlayers\":4}").andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("LOGIN_REQUIRED"));
		postRooms("{\"mode\":\"SINGLE\"}").andExpect(status().isOk());
	}

	@Test
	void requiresExplicitIntegerCapacityAndReturnsLiveLobbyState() throws Exception {
		postRooms("{\"mode\":\"MULTI\"}").andExpect(status().isBadRequest());
		for (String invalid : new String[]{"1", "11", "null", "2.5", "\"4\"", "2147483650"}) {
			postRooms("{\"mode\":\"MULTI\",\"maxPlayers\":" + invalid + "}").andExpect(status().isBadRequest());
		}
		String body = postRooms("{\"mode\":\"MULTI\",\"maxPlayers\":5}").andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		String id = JsonPath.read(body, "$.roomId");
		String path = "/api/rooms/" + id;
		mockMvc.perform(post(path + "/capacity").contentType(MediaType.APPLICATION_JSON)
				.content("{\"maxPlayers\":10}")).andExpect(status().isNoContent());
		mockMvc.perform(post(path + "/ready").contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"1\",\"ready\":\"true\"}")).andExpect(status().isBadRequest());
		Room room = registry.findById(id).orElseThrow();
		room.withLock(() -> {
			room.seats().getFirst().markConnected(true);
			return null;
		});
		String requestId = JsonPath.read(mockMvc.perform(get(path)).andReturn().getResponse().getContentAsString(),
				"$.participants[0].readyRequestId");
		mockMvc.perform(post(path + "/ready").contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"" + requestId + "\",\"ready\":true}")).andExpect(status().isNoContent());
		mockMvc.perform(get(path)).andExpect(status().isOk()).andExpect(jsonPath("$.maxPlayers").value(10))
				.andExpect(jsonPath("$.participants[0].ready").value(true));
	}
}
