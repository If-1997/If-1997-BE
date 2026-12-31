package com.if1997.domain.room.service;

import static com.if1997.global.notification.RoomNotifications.notifyRoom;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.event.RoomBroadcaster;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.contract.model.Seat;
import com.if1997.contract.room.RoomCloseListener;
import com.if1997.contract.room.RoomContext;
import com.if1997.contract.room.RoomLifecycle;
import com.if1997.domain.room.dto.event.HostChangedPayload;
import com.if1997.domain.room.dto.event.PlayerEventPayload;
import com.if1997.domain.room.dto.event.RoomClosedPayload;
import com.if1997.domain.room.dto.response.CreateRoomResponse;
import com.if1997.domain.room.dto.response.RoomPreviewResponse;
import com.if1997.domain.room.invite.InviteCodeGenerator;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

@Service
public class RoomService implements RoomLifecycle {

	private static final Logger log = LoggerFactory.getLogger(RoomService.class);

	/** 31^6 ≈ 8.9억 가지라 겹칠 일은 드물다. 이만큼 연달아 겹치면 생성기 쪽 문제로 본다. */
	static final int MAX_INVITE_CODE_ATTEMPTS = 10;
	/**
	 * 혼자 하기에서 마지막 입력 뒤 이만큼 지나면 방을 정리한다 (F3-4). 게임 규칙이라 설정값으로 빼지 않는다.
	 * 나갔다가 돌아와 이어서 할 수 있게 길게 둔다. 인증 쿠키도 같은 기준(마지막 게임 활동 뒤 24시간)으로 남는다.
	 */
	public static final Duration SINGLE_IDLE_TIMEOUT = Duration.ofHours(24);
	public static final Duration FINISHED_RETENTION = Duration.ofHours(24);
	static final String ABANDON_SINGLE_ONLY_MESSAGE = "혼자 하기 방만 포기할 수 있습니다.";

	private final RoomRegistry roomRegistry;
	private final InviteCodeGenerator inviteCodeGenerator;
	private final RoomBroadcaster roomBroadcaster;
	private final Clock clock;
	/** 방을 정리할 때 부를 대상. 게임 루프가 RoomService에 기대므로, 빈을 만들 때가 아니라 부를 때 찾는다. */
	private final Supplier<List<RoomCloseListener>> closeListeners;
	private final MeterRegistry registry;

	/** 방 정리를 받을 대상이 없는 구성. 방 모듈만 따로 테스트할 때 쓴다. 지표도 없이 쓴다. */
	public RoomService(RoomRegistry roomRegistry, InviteCodeGenerator inviteCodeGenerator,
			RoomBroadcaster roomBroadcaster, Clock clock) {
		this(roomRegistry, inviteCodeGenerator, roomBroadcaster, clock, List::of, new SimpleMeterRegistry());
	}

	@Autowired
	public RoomService(RoomRegistry roomRegistry, InviteCodeGenerator inviteCodeGenerator,
			RoomBroadcaster roomBroadcaster, Clock clock, ObjectProvider<RoomCloseListener> closeListeners,
			MeterRegistry registry) {
		this(roomRegistry, inviteCodeGenerator, roomBroadcaster, clock,
				() -> closeListeners.orderedStream().toList(), registry);
	}

	/** 테스트에서 지표 없이 바로 쓸 때. */
	public RoomService(RoomRegistry roomRegistry, InviteCodeGenerator inviteCodeGenerator,
			RoomBroadcaster roomBroadcaster, Clock clock, Supplier<List<RoomCloseListener>> closeListeners) {
		this(roomRegistry, inviteCodeGenerator, roomBroadcaster, clock, closeListeners, new SimpleMeterRegistry());
	}

	RoomService(RoomRegistry roomRegistry, InviteCodeGenerator inviteCodeGenerator,
			RoomBroadcaster roomBroadcaster, Clock clock, Supplier<List<RoomCloseListener>> closeListeners,
			MeterRegistry registry) {
		this.roomRegistry = roomRegistry;
		this.inviteCodeGenerator = inviteCodeGenerator;
		this.roomBroadcaster = roomBroadcaster;
		this.clock = clock;
		this.closeListeners = closeListeners;
		this.registry = registry;
		// 0으로 미리 등록해 둔다 — 안 그러면 첫 발생이 Prometheus increase()에 안 잡힌다(AI 리뷰 지적).
		registry.counter("room.cleanup.failed");
		registry.counter("notification.send.failed", "source", "room_close_listener");
		registry.counter("notification.send.failed", "source", "room_notification");
	}

	/**
	 * 방을 만들고 만든 사람을 0번 자리의 방장으로 앉힌다.
	 * MULTI 생성 권한을 먼저 확인해 손님은 기존 방 유무와 관계없이 LOGIN_REQUIRED로 거절한다.
	 * 한 사람은 모드마다 방 하나에만 있을 수 있으므로, 이미 방에 있으면 ALREADY_IN_ROOM.
	 */
	public Room createRoom(Principal creator, GameMode mode) {
		return createRoom(creator, mode, null);
	}

	public Room createRoom(Principal creator, GameMode mode, Integer maxPlayers) {
		if (mode == GameMode.MULTI && creator.type() != PrincipalType.USER) {
			throw new ApiException(ErrorCode.LOGIN_REQUIRED);
		}
		int capacity = mode == GameMode.MULTI ? Room.checkedCapacity(maxPlayers) : 1;
		String roomId = UUID.randomUUID().toString();
		String memberKey = creator.identityKey();
		if (!roomRegistry.assignMember(memberKey, mode, roomId)) {
			throw new ApiException(ErrorCode.ALREADY_IN_ROOM);
		}
		try {
			String inviteCode = mode == GameMode.MULTI ? reserveInviteCode(roomId) : null;
			Room room = Room.create(roomId, inviteCode, mode, creator, clock.instant(), capacity);
			roomRegistry.save(room);
			return room;
		} catch (RuntimeException e) {
			roomRegistry.releaseMember(memberKey, mode, roomId);
			throw e;
		}
	}

	/**
	 * 초대 코드로 방에 들어가 자리를 받는다 (F3-2). 코드는 대소문자를 바꾸지 않고 그대로 비교한다.
	 * 이미 이 방에 있으면 그 자리를 그대로 돌려주고 PLAYER_JOINED는 다시 보내지 않는다.
	 *
	 * 정원 제한과 "한 사람은 모드마다 방 하나" 확인을 모두 방 락 안에서 한다. 그래서 같은 사람이 같은 방에
	 * 동시에 들어와도 먼저 락을 잡은 요청이 자리를 만든 뒤에 나머지가 그 자리를 찾는다.
	 * PLAYER_JOINED도 락 안에서 보내, 이벤트 순서가 자리가 바뀐 순서와 같게 한다.
	 */
	public JoinResult joinByInviteCode(Principal principal, String inviteCode) {
		Room room = roomRegistry.findByInviteCode(inviteCode)
				.orElseThrow(() -> new ApiException(ErrorCode.ROOM_NOT_FOUND));
		return room.withLock(() -> {
			requireActiveInvite(room);
			Optional<Seat> existing = room.seatOf(principal);
			if (existing.isPresent()) {
				return new JoinResult(room.roomId(), existing.get().seat());
			}
			Seat seat = takeSeat(room, principal);
			notifyRoom(roomBroadcaster, room.roomId(), RoomEvents.PLAYER_JOINED, PlayerEventPayload.from(seat), registry);
			return new JoinResult(room.roomId(), seat.seat());
		});
	}

	public void changeCapacity(Principal principal, String roomId, int capacity) {
		updateLobby(principal, roomId, (room, seat) -> {
			if (room.hostSeat() != seat.seat()) {
				throw new ApiException(ErrorCode.NOT_HOST);
			}
			return room.resize(capacity);
		});
	}

	public void setReady(Principal principal, String roomId, String requestId, boolean ready) {
		updateLobby(principal, roomId, (room, seat) -> {
			if (!seat.connected()) {
				throw new ApiException(ErrorCode.PLAYERS_NOT_READY);
			}
			return seat.setLobbyReady(requestId, ready);
		});
	}

	private void updateLobby(Principal principal, String roomId, BiPredicate<Room, Seat> change) {
		Room room = roomRegistry.findById(roomId)
				.orElseThrow(() -> new ApiException(ErrorCode.ROOM_NOT_FOUND));
		room.withLock(() -> {
			requireOpen(room);
			Seat seat = room.seatOf(principal).orElseThrow(() -> new ApiException(ErrorCode.NOT_IN_ROOM));
			if (room.mode() != GameMode.MULTI) {
				throw new ApiException(ErrorCode.INVALID_REQUEST);
			}
			if (!room.isLobby()) {
				throw new ApiException(ErrorCode.GAME_ALREADY_STARTED);
			}
			if (change.test(room, seat)) {
				notifyRoom(roomBroadcaster, roomId, RoomEvents.LOBBY_CHANGED, Map.of(), registry);
			}
			return null;
		});
	}

	/** 초대 링크 미리보기: 방장 닉네임, 인원, 최대 인원, 상태. 코드는 대소문자를 바꾸지 않고 비교한다. */
	public RoomPreviewResponse preview(String inviteCode) {
		Room room = roomRegistry.findByInviteCode(inviteCode)
				.orElseThrow(() -> new ApiException(ErrorCode.ROOM_NOT_FOUND));
		return room.withLock(() -> {
			requireActiveInvite(room);
			String hostNickname = room.seats().stream()
					.filter(seat -> seat.seat() == room.hostSeat())
					.map(Seat::nickname)
					.findFirst()
					.orElse(null);
			return new RoomPreviewResponse(hostNickname, room.seats().size(), room.maxPlayers(), room.status());
		});
	}

	/**
	 * roomId의 참가자인지 확인한 뒤, 그 자리 번호로 action을 방 락 안에서 실행해 결과를 돌려준다
	 * (로비 새로고침, #67). 확인과 실행을 하나의 방 락으로 묶어서, 그 사이 방이 정리돼도(closeRoom)
	 * action이 어긋난 상태(이미 지워진 방)를 보고 돌지 않게 한다 — closeRoom도 항상 같은 방 락
	 * 안에서만 불리므로(leave의 마지막 퇴장, 혼자 하기 방치 정리), 이 블록이 끝날 때까지는 방이
	 * 사라질 수 없다 (리뷰에서 지적된 경합 수정).
	 * 모르는 방이거나 그 사이 정리됐으면 ROOM_NOT_FOUND, 참가자가 아니면 NOT_IN_ROOM.
	 */
	public <T> T withMemberLock(Principal principal, String roomId, IntFunction<T> action) {
		Room room = roomRegistry.findById(roomId)
				.orElseThrow(() -> new ApiException(ErrorCode.ROOM_NOT_FOUND));
		return room.withLock(() -> {
			requireOpen(room);
			int seat = room.seatOf(principal)
					.orElseThrow(() -> new ApiException(ErrorCode.NOT_IN_ROOM))
					.seat();
			return action.apply(seat);
		});
	}

	/**
	 * 방에서 나간다 (F3-2). 참가자가 아니면 NOT_IN_ROOM.
	 * 방장이 나가면 남은 사람 중 가장 먼저 들어온 사람이 이어받는다 (F3-3).
	 * 마지막 사람이 나가면 방을 정리해 roomId와 초대 코드로 더 찾을 수 없게 한다 (F3-4).
	 * 자리 비우기, 방 배정 풀기, 방장 이어받기를 모두 끝낸 뒤에 PLAYER_LEFT와 HOST_CHANGED를 보낸다.
	 * 알림 전송이 실패해도 나가기는 성공으로 끝난다 (RoomNotifications 참고).
	 * 대기실에서만 자리를 비운다. 게임 중에는 자리를 지우면 자리 번호로 묶인 장부와 순위가 깨지므로
	 * 지금은 자리를 그대로 둔다. 게임 중 나가기를 어떻게 보여줄지는 F4·F12 담당과 정한다.
	 */
	public void leave(Principal principal, String roomId) {
		Room room = roomRegistry.findById(roomId)
				.orElseThrow(() -> new ApiException(ErrorCode.ROOM_NOT_FOUND));
		room.withLock(() -> {
			requireOpen(room);
			Seat seat = room.seatOf(principal)
					.orElseThrow(() -> new ApiException(ErrorCode.NOT_IN_ROOM));
			if (room.status() != RoomStatus.LOBBY) {
				return null;
			}
			// 상태를 모두 바꾼 뒤에 알린다. 알림이 실패해도 방장 없는 방이 남지 않게 하려는 것이다.
			boolean wasHost = seat.seat() == room.hostSeat();
			room.removeSeat(seat, clock.instant());
			roomRegistry.releaseMember(principal.identityKey(), room.mode(), room.roomId());
			OptionalInt newHostSeat = wasHost ? room.passHostToEarliest() : OptionalInt.empty();
			if (room.seats().isEmpty()) {
				closeRoom(room);
			}

			notifyRoom(roomBroadcaster, room.roomId(), RoomEvents.PLAYER_LEFT, PlayerEventPayload.from(seat), registry);
			newHostSeat.ifPresent(hostSeat -> notifyRoom(roomBroadcaster,
					room.roomId(), RoomEvents.HOST_CHANGED, new HostChangedPayload(hostSeat), registry));
			return null;
		});
	}

	/**
	 * 혼자 하기 방을 포기하고 정리한다. 대기실이든 게임 중이든 방을 닫고 방 배정을 풀어, 바로 새 방을 만들 수 있게 한다.
	 * 게임 중에는 나가기(leave)가 자리를 비우지 않으므로, 진행 중인 판을 버리고 새 게임을 하려면 이것을 부른다.
	 * 참가자가 아니면 NOT_IN_ROOM, 같이 하기 방이면 INVALID_REQUEST (다른 사람의 게임을 한 명이 끝낼 수 없다).
	 * 끝난 방은 방 배정이 이미 풀려 있고 결과 화면이 쓰고 있을 수 있으므로 아무것도 바꾸지 않는다.
	 * 방치 정리와 같은 길(closeRoom)을 타므로 게임 루프가 타이머를 멈추고 onGameEnd(aborted=true)를 부르며,
	 * 그 판은 기록을 남기지 않는다. 다른 탭에 열어 둔 화면이 알 수 있도록 ROOM_CLOSED(reason=ABANDONED)를 보낸다.
	 * 같은 요청이 다시 오면 방이 이미 없으므로 ROOM_NOT_FOUND다.
	 */
	public void abandon(Principal principal, String roomId) {
		Room room = roomRegistry.findById(roomId)
				.orElseThrow(() -> new ApiException(ErrorCode.ROOM_NOT_FOUND));
		room.withLock(() -> {
			requireOpen(room);
			if (room.seatOf(principal).isEmpty()) {
				throw new ApiException(ErrorCode.NOT_IN_ROOM);
			}
			if (room.mode() != GameMode.SINGLE) {
				throw new ApiException(ErrorCode.INVALID_REQUEST, ABANDON_SINGLE_ONLY_MESSAGE);
			}
			if (room.status() == RoomStatus.FINISHED) {
				return null;
			}
			closeRoom(room);
			notifyRoom(roomBroadcaster, room.roomId(), RoomEvents.ROOM_CLOSED, RoomClosedPayload.abandoned(), registry);
			return null;
		});
	}

	/** 게임을 시작한 방으로 표시한다 (F4-1). 시작 조건 확인은 게임 루프가 하고, withLock 안에서 부른다. */
	@Override
	public void markPlaying(RoomContext context) {
		Room room = registeredRoom(context);
		room.markPlaying();
	}

	/**
	 * 게임이 끝난 방으로 표시하고 참가자 모두의 방 배정을 푼다 (F4-2). withLock 안에서 부른다.
	 * 게임 중에는 나가기가 자리를 비우지 않으므로, 여기서 풀지 않으면 끝난 뒤에도 새 방을 만들거나 들어갈 수 없다.
	 * 멀티는 결산에 참가자 정보가 있으므로 방을 바로 닫는다. 싱글은 기존 보관 기한을 유지한다.
	 */
	@Override
	public void finishGame(RoomContext context, Runnable settle) {
		Room room = registeredRoom(context);
		room.markFinished(clock.instant());
		roomRegistry.deactivate(room);
		releaseSeats(room);
		try {
			settle.run();
		} finally {
			if (room.mode() == GameMode.MULTI) {
				closeRoom(room);
			}
		}
	}

	private void releaseSeats(Room room) {
		for (Seat seat : room.seats()) {
			roomRegistry.releaseMember(seat.principal().identityKey(), room.mode(), room.roomId());
		}
	}

	/** 싱글 방치는 마지막 입력, 종료된 싱글은 종료 시각부터 센다. 만료 판정과 정리는 같은 락에서 한다. */
	public int closeExpiredRooms() {
		Instant now = clock.instant();
		int closed = 0;
		for (Room room : roomRegistry.findAll()) {
			try {
				boolean closedNow = room.withLock(() -> {
					if (room.isClosed()) {
						return false;
					}
					if (room.isFinished()) {
						if (!room.hasExpiredResult(now, FINISHED_RETENTION)) {
							return false;
						}
						closeRoom(room);
						return true;
					}
					if (!room.isIdleSingle(now, SINGLE_IDLE_TIMEOUT)) {
						return false;
					}
					closeRoom(room);
					notifyRoom(roomBroadcaster, room.roomId(), RoomEvents.ROOM_CLOSED, RoomClosedPayload.idle(), registry);
					return true;
				});
				if (closedNow) {
					closed++;
				}
			} catch (RuntimeException e) {
				registry.counter("room.cleanup.failed").increment();
				log.warn("만료된 방 정리 실패: roomId={}", room.roomId(), e);
			}
		}
		return closed;
	}

	/** 방 락을 보유한 게임 루프가 주차 처리를 복구하지 못했을 때만 호출한다. */
	@Override
	public void abortPlayback(RoomContext context) {
		Room room = registeredRoom(context);
		closeRoom(room);
		notifyRoom(roomBroadcaster, room.roomId(), RoomEvents.ROOM_CLOSED,
				new RoomClosedPayload(RoomClosedPayload.Reason.PLAYBACK_FAILED), registry);
	}

	/**
	 * 방을 닫고, 아직 앉아 있는 사람의 방 배정을 풀고, 레지스트리에서 지운다.
	 * 닫기를 먼저 해서, 락을 기다리던 요청이 지워진 방을 바꾸지 못하게 한다.
	 * 정상 종료된 멀티는 즉시, 싱글은 보관 기한이 지난 뒤 닫는다. 저장된 경기 기록은 유지한다.
	 * 마지막으로 RoomCloseListener(게임 루프)에 알려, 게임 중인 방이면 타이머를 멈추고 게임을 끝내게 한다.
	 * 받는 쪽이 실패해도 방은 이미 정리됐으므로 로그만 남긴다.
	 */
	private void closeRoom(Room room) {
		room.close();
		if (!room.isFinished()) {
			releaseSeats(room);
		}
		roomRegistry.remove(room);
		for (RoomCloseListener listener : closeListeners.get()) {
			try {
				listener.onRoomClosed(room);
			} catch (RuntimeException e) {
				registry.counter("notification.send.failed", "source", "room_close_listener").increment();
				log.warn("방 정리 알림 처리 실패: roomId={}, listener={}", room.roomId(), listener.getClass().getName(), e);
			}
		}
	}

	/** 코드를 찾은 뒤 락을 기다리는 사이 게임이 끝났다면 결과 조회용 자리를 돌려주지 않는다. */
	private static void requireActiveInvite(Room room) {
		requireOpen(room);
		if (room.isFinished()) {
			throw new ApiException(ErrorCode.ROOM_NOT_FOUND);
		}
	}

	/** 정리된 방이면 ROOM_NOT_FOUND. 방을 찾은 뒤 락을 기다리는 사이에 정리됐을 수 있어서 락 안에서 확인한다. */
	private static void requireOpen(Room room) {
		if (room.isClosed()) {
			throw new ApiException(ErrorCode.ROOM_NOT_FOUND);
		}
	}

	/** 이 사람을 방에 배정하고 자리에 앉힌다. 앉지 못하면 배정을 풀어 다른 방에 들어갈 수 있게 한다. */
	private Seat takeSeat(Room room, Principal principal) {
		String memberKey = principal.identityKey();
		if (!roomRegistry.assignMember(memberKey, room.mode(), room.roomId())) {
			throw new ApiException(ErrorCode.ALREADY_IN_ROOM);
		}
		try {
			return room.addSeat(principal, clock.instant());
		} catch (RuntimeException e) {
			roomRegistry.releaseMember(memberKey, room.mode(), room.roomId());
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

	public CreateRoomResponse create(Principal creator, GameMode mode, Integer maxPlayers) {
		var room = createRoom(creator, mode, maxPlayers);
		return new CreateRoomResponse(room.roomId(), room.inviteCode());
	}

	private Room registeredRoom(RoomContext context) {
		return roomRegistry.findById(context.roomId())
				.filter(room -> room == context)
				.orElseThrow(() -> new ApiException(ErrorCode.ROOM_NOT_FOUND));
	}
}
