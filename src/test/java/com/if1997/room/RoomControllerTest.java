package com.if1997.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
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

	@BeforeEach
	void setUp() {
		registry = new RoomRegistry();
		RoomService roomService = new RoomService(
				registry, new RandomInviteCodeGenerator(), new RecordingRoomBroadcaster(), Clock.systemUTC());
		RoomController controller = new RoomController(roomService, () -> GUEST);
		mockMvc = MockMvcBuilders.standaloneSetup(controller)
				.setControllerAdvice(new GlobalExceptionHandler())
				.build();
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
}
