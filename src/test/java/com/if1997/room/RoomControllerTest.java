package com.if1997.room;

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
import com.if1997.common.error.GlobalExceptionHandler;

class RoomControllerTest {

	private static final Principal GUEST = new Principal(PrincipalType.GUEST, "guest-1", "손님");

	private RoomRegistry registry;
	private MockMvc mockMvc;
	/** 지금 요청을 보낸 사람. 테스트마다 바꿔서 여러 사람이 요청하는 것처럼 쓴다. */
	private Principal current = GUEST;

	@BeforeEach
	void setUp() {
		registry = new RoomRegistry();
		RoomService roomService = new RoomService(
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
		String body = postRooms("{\"mode\":\"MULTI\"}")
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
	void 같이_하기_방을_만들면_roomId와_6자리_초대_코드를_돌려준다() throws Exception {
		postRooms("{\"mode\":\"MULTI\"}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.roomId").isNotEmpty())
				.andExpect(jsonPath("$.inviteCode").value(matchesPattern("[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}")));
	}

	@Test
	void 혼자_하기_방을_만들면_초대_코드는_null이다() throws Exception {
		postRooms("{\"mode\":\"SINGLE\"}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.roomId").isNotEmpty())
				.andExpect(jsonPath("$.inviteCode").value(nullValue()));
	}

	@Test
	void 만든_방은_저장소에_있고_만든_사람이_0번_자리의_방장이다() throws Exception {
		String body = postRooms("{\"mode\":\"MULTI\"}")
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		String roomId = JsonPath.read(body, "$.roomId");
		String inviteCode = JsonPath.read(body, "$.inviteCode");

		assertThat(registry.findByInviteCode(inviteCode)).hasValueSatisfying(room -> {
			assertThat(room.roomId()).isEqualTo(roomId);
			assertThat(room.hostSeat()).isZero();
			assertThat(room.seats()).singleElement()
					.satisfies(seat -> assertThat(seat.principal()).isEqualTo(GUEST));
		});
	}

	@Test
	void 이미_방에_있는_사람이_또_만들면_409_ALREADY_IN_ROOM() throws Exception {
		postRooms("{\"mode\":\"MULTI\"}").andExpect(status().isOk());

		postRooms("{\"mode\":\"SINGLE\"}")
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ALREADY_IN_ROOM"))
				.andExpect(jsonPath("$.message").isNotEmpty());
	}

	@Test
	void mode가_없으면_INVALID_REQUEST() throws Exception {
		postRooms("{}")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
	}

	@Test
	void mode가_null이면_INVALID_REQUEST() throws Exception {
		postRooms("{\"mode\":null}")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
	}

	@Test
	void mode가_정해진_값이_아니면_INVALID_REQUEST() throws Exception {
		postRooms("{\"mode\":\"DUO\"}")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
	}

	@Test
	void 본문이_비어_있으면_INVALID_REQUEST() throws Exception {
		postRooms("")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
	}

	@Test
	void JSON이_깨져_있으면_INVALID_REQUEST() throws Exception {
		postRooms("{\"mode\":")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
	}

	// ---- 입장과 퇴장 (F3-2) ----

	@Test
	void 초대_코드로_들어오면_roomId와_자리_번호를_돌려준다() throws Exception {
		String inviteCode = createMultiRoom();
		String roomId = registry.findByInviteCode(inviteCode).orElseThrow().roomId();
		current = guest("b");

		join(inviteCode)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.roomId").value(roomId))
				.andExpect(jsonPath("$.seat").value(1));
	}

	@Test
	void 같은_사람이_다시_들어오면_같은_자리를_200으로_돌려준다() throws Exception {
		String inviteCode = createMultiRoom();
		current = guest("b");
		join(inviteCode).andExpect(status().isOk());

		join(inviteCode)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.seat").value(1));
	}

	@Test
	void 없는_초대_코드로_들어오면_404_ROOM_NOT_FOUND() throws Exception {
		join("ZZZ999")
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("ROOM_NOT_FOUND"));
	}

	@Test
	void 방이_가득_찼으면_409_ROOM_FULL() throws Exception {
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
	void 다른_방에_있으면_409_ALREADY_IN_ROOM() throws Exception {
		String inviteCode = createMultiRoom();
		current = guest("b");
		createMultiRoom();

		join(inviteCode)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ALREADY_IN_ROOM"));
	}

	@Test
	void 나가면_204이고_본문이_없다() throws Exception {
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
	void 참가자가_아닌데_나가면_409_NOT_IN_ROOM() throws Exception {
		String inviteCode = createMultiRoom();
		String roomId = registry.findByInviteCode(inviteCode).orElseThrow().roomId();
		current = guest("stranger");

		leave(roomId)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("NOT_IN_ROOM"));
	}

	@Test
	void 없는_방에서_나가면_404_ROOM_NOT_FOUND() throws Exception {
		leave("no-such-room")
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("ROOM_NOT_FOUND"));
	}

	// ---- 초대 링크 미리보기 ----

	@Test
	void 초대_링크_미리보기는_방장_닉네임과_인원과_상태를_돌려준다() throws Exception {
		String inviteCode = createMultiRoom();

		mockMvc.perform(get("/api/rooms/by-code/{inviteCode}", inviteCode))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.hostNickname").value(GUEST.nickname()))
				.andExpect(jsonPath("$.playerCount").value(1))
				.andExpect(jsonPath("$.maxPlayers").value(4))
				.andExpect(jsonPath("$.status").value("LOBBY"));
	}

	@Test
	void 없는_초대_코드의_미리보기는_404_ROOM_NOT_FOUND() throws Exception {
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
				.andExpect(jsonPath("$.participants[0].nickname").value(GUEST.nickname()));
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
	void 게임_중인_혼자_하기를_포기하면_204이고_바로_새_방을_만들_수_있다() throws Exception {
		String roomId = createSingleRoom();
		Room room = registry.findById(roomId).orElseThrow();
		room.withLock(() -> {
			room.markPlaying();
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
	void 같이_하기_방을_포기하면_400_INVALID_REQUEST() throws Exception {
		String inviteCode = createMultiRoom();
		String roomId = registry.findByInviteCode(inviteCode).orElseThrow().roomId();

		abandon(roomId)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		assertThat(registry.findById(roomId)).isPresent();
	}

	@Test
	void 참가자가_아닌데_포기하면_409_NOT_IN_ROOM() throws Exception {
		String roomId = createSingleRoom();
		current = guest("stranger");

		abandon(roomId)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("NOT_IN_ROOM"));
		assertThat(registry.findById(roomId)).isPresent();
	}

	@Test
	void 없는_방을_포기하면_404_ROOM_NOT_FOUND() throws Exception {
		abandon("no-such-room")
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("ROOM_NOT_FOUND"));
	}
}
