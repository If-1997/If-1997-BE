# IF: 1997 백엔드 아키텍처 명세서 v2

> 2026-12-16 · 백엔드 #85 · 변경 전 기준은 develop `3d2fb3c` (#84)이다.
> 2절과 6~8절의 이동 계획은 개편 당시의 기록이다. 현재 파일 위치는 부록에서 확인한다.

**개편 목표는 한 기능의 내부 구현을 바꿀 때 다른 기능까지 고쳐야 하는 경우를 줄이는 것이다.** 로그인 방식이 바뀌어도 회원 통합 조건은 그대로 검증할 수 있어야 한다. 방 저장 방식을 바꿔도 웹소켓 코드는 구독 허용 여부와 수신자만 알면 된다.

이 문서는 **기능을 어디에 구현하고, 다른 기능과 어떤 경로로 통신하며, 변경할 때 무엇을 검증할지** 정한다. 하나의 Spring Boot 애플리케이션과 PostgreSQL 구성을 유지한다. 이번 개편으로 API, 웹소켓 메시지, 게임 규칙을 유지한다. V6는 SQL 한 파일로 통일한다. 기존 DB의 적용 이력은 8.2절에 따라 먼저 확인한다.

게임 원칙은 [기획 의도](https://github.com/If-1997/If-1997-BE/blob/develop/docs/PROJECT_INTENT.md), 동작과 데이터 명세는 [PRD](https://github.com/If-1997/If-1997-BE/blob/develop/docs/PRD.md), 협업 절차는 [협업 규칙](https://github.com/If-1997/If-1997-BE/blob/develop/docs/CONVENTIONS.md)을 따른다. 문서 간 차이는 해당 규칙을 관리하는 문서에서 먼저 조율한다.

**바로 찾기** · [주요 변경](#changes) · [패키지 규칙](#rules) · [계약 13개](#contracts) · [실행 흐름](#flows) · [접근 제한 및 테스트](#visibility) · [구조 검사](#archunit) · [도입 순서](#rollout) · [전체 트리](#tree)

<a id="changes"></a>

## 1. 기능을 추가할 때의 기준

| 변경하려는 일 | 먼저 볼 곳 | 그곳에서 결정하는 일 |
| --- | --- | --- |
| 닉네임 변경 주기 조정 | `domain.member` | 변경 가능 시각, 이름 중복, 이력 저장 |
| 구글 토큰 교환 방식 변경 | `infrastructure.oauth.google` | 외부 요청과 응답 변환 |
| 로그인·로그아웃 동작 변경 | `domain.auth` | 인증 흐름, JWT, 세션, 쿠키 |
| 매매 요청이 중복으로 도착 | `domain.ledger` | 기존 체결 응답 재사용, 원장 중복 반영 방지 |
| 준비 완료와 타이머가 동시에 도착 | `domain.game` | 같은 방의 잠금 안에서 한 번만 단계 전환 |
| 특정 플레이어만 받을 알림 추가 | 발행 기능과 `contract.event`, `gateway` | 발행 기능은 대상과 내용을 정하고 게이트웨이는 전달 |
| 재접속 응답에 공개 정보 추가 | 해당 기능의 `SnapshotPart` 구현과 `domain.snapshot` | 공개 범위는 정보 소유자가 결정하고 전체 응답은 snapshot이 조립 |

## 2. 변경 전후 비교

| 변경 전 | 변경 후 | 변경 이유 |
| --- | --- | --- |
| 최상위에 `room`, `game`, `ledger` 등이 나란히 있음 | 기능별 구분을 유지하며 `domain` 아래로 모음 | 업무 규칙과 통신·설정 코드의 위치를 구분 |
| `auth.AccountController`와 `SocialMembers`에 인증, 회원 규칙, 잠금, SQL이 섞여 있음 | `auth`는 소유 확인, `member`는 변경 판단과 저장 담당 | 로그인 방식이 바뀌어도 회원 통합 규칙을 독립적으로 검증 |
| `OrderController`와 `GameController`가 `AuthCookieRenewalFilter.skipRenewal` 호출 | `global.web.GameActivityRequest`에 상태 변경 여부만 표시하고 인증 필터가 갱신 결정 | 주문·게임 코드에서 인증 필터 구현 의존을 제거 |
| 여러 기능에서 `GameLoopService`의 상수와 `PhaseListenerOrder` 참조 | 공유 상수는 `contract.model.GameRules`와 `contract.game.PhaseListenerOrder`, Spring 정렬은 `domain.game.service.PhaseListenerSorter`에 배치 | 게임 진행 클래스와 프레임워크에 대한 의존을 줄임 |
| `game`이 `RoomRegistry`, `RoomService`를 직접 사용하고 `RoomCloseListener`가 구체 타입 `Room`을 받음 | `RoomAccess`로 조회하고 `RoomLifecycle`로 변경한다. 종료 통지는 `RoomContext`로 전달한다. | 방 내부 상태와 잠금 구현을 노출하지 않고 종료 처리 유지 |
| 공통 알림 처리와 STOMP 전송이 여러 패키지에 흩어짐 | `global.notification`은 공통 발행 처리, `gateway.transport.StompRoomBroadcaster`는 전송 담당 | 전송 방식과 실패 처리의 책임 구분 |
| `SocialLoginClient`가 공급자별 통신을 담당 | `SocialIdentityClient`라는 호출 규격과 구글·네이버 구현으로 분리 | 공급자별 오류와 응답 형식을 각자 테스트 |
| 운영용 JSON 3개가 설정 파일과 같은 경로에 있음 | `src/main/resources/data`로 이동 | 로딩 코드와 경로 검증 테스트를 한 PR에서 함께 변경 |
| 인증 필터·콜백·계정 API가 `MemberLocks`를 직접 호출 | 단일 `MemberOperationGuard` 구현을 공유 | 방 배정, 로그인 완료, 이름 변경과 통합이 같은 회원을 서로 다른 잠금으로 처리하는 문제 방지 |
| 게이트웨이가 `RoomRegistry`, `Room`, `JwtService`, `LoginSession`, `AuthCookie`를 참조 | `RoomAccess`와 `SessionAccess`로 구독·수신자 조회 및 연결 수명 관리 | 방 내부 상태와 인증 구현을 게이트웨이에서 분리 |
| `AuthController.meOf`가 두 레지스트리를 조립 | `PlayerActivityQuery`가 `PlayerActivityView` 구현 | 방 상태와 게임 ID를 같은 잠금 안에서 읽는 규칙을 보존 |
| `MarketPhaseListener`가 `ScenarioConfig`를 만들고 콘텐츠 구현과 템플릿 클래스를 직접 사용 | `ScenarioProvider`와 `MarketContent`로 필요한 값만 조회 | 시나리오 계산과 문구 데이터의 소유자 분리 |
| 기존 설계안에서 한 기능의 내부 타입을 여러 패키지에 분산 | 함께 호출하는 클래스와 단위 테스트를 가까이 배치 | 불필요한 공개 멤버를 줄이고 Java 접근 오류 예방 |

### 2.1 이번 개정에서 정한 사항

- **패키지 수를 기능별로 다르게 둔다.** 엔진과 콘텐츠는 각각 한 패키지에 둔다. 채팅은 서비스와 방별 버퍼를 `chat.service`에 두고 이벤트 상수와 전송 데이터는 각각 `chat.event`, `chat.dto.event`로 구분한다. 인증은 HTTP 처리, 흐름 제어, 보안 구현을 구분한다. 상태와 그 상태를 직접 바꾸는 코드는 함께 둔다.
- **계약의 역할을 좁힌다.** 이전 12개 후보는 인터페이스 10개와 데이터 타입 2개다. 세션 검증과 연결 관리를 함께 맡는 `SessionValidator`의 이름을 `SessionAccess`로 바꾸고, 방 변경 권한을 조회와 분리하기 위해 `RoomLifecycle` 인터페이스 하나를 추가한다.
- **게이트웨이의 직접 호출 예외는 채팅 전송 한 곳이다.** 주문 컨트롤러와 같은 기능의 리스너 사이에서도 허용 메서드를 명시한다.
- **아직 분리하지 않는 코드가 있다.** 배속·준비는 `GameLoopService`에 유지한다. 주문·장부에 단순 전달만 하는 서비스는 만들지 않는다. 이 두 판단은 별도 요구가 생길 때 다시 검토한다.

<a id="rules"></a>

## 3. 패키지별 책임과 의존 방향

기준 패키지는 `com.if1997`이다. **의존**은 코드에서 다른 타입을 import하거나 메서드 인자, 반환값, 필드 등으로 참조하는 관계다. 런타임에 호출이 돌아오는 것과 코드가 서로의 구현을 참조하는 것은 구분한다.

| 패키지 | 담당 | 허용하는 내부 참조 | 제한 |
| --- | --- | --- | --- |
| `contract` | 기능 간 호출 인터페이스, 공유 값, 이벤트 규격 | 다른 계약과 공통 값 타입 | 도메인 구현, 웹 요청 객체, Spring 설정, JPA 엔티티 참조 금지 |
| `global` | 공통 설정, 예외 응답, 요청 표시, 공통 알림 처리 | `contract` | 특정 기능의 서비스, 저장소, JWT 구현, STOMP 구현 참조 금지 |
| `domain.<기능>` | 기능 규칙과 해당 기능의 입출력 | 자기 기능 내부, `contract`, 필요한 `global` 코드 | 다른 기능의 구현, `gateway`, `infrastructure` 직접 참조 금지 |
| `gateway` | 웹소켓 연결, 구독 권한, 채팅 수신, 개인·방 전송 | `contract`, `global`, 승인된 기능 진입점 | 다른 기능의 저장소·변경 가능한 방 상태 직접 접근 금지 |
| `infrastructure.oauth` | 구글·네이버 API 통신 | `contract.auth`, 필요한 공유 값과 공통 설정·오류 처리 | 회원 통합이나 로그인 허용 여부를 결정하지 않음 |

`contract`는 서로 다른 기능이 합의한 호출 방법과 데이터 형식을 모은 곳이다. 예를 들어 장부는 `GameRoomLookup`으로 방을 찾고 `RoomContext`로 같은 방 잠금을 사용한다. 실제 방을 찾는 일은 게임 기능이 맡는다. 공유 인터페이스의 인자·반환값에도 특정 기능의 내부 클래스가 들어가지 않아야 한다.

```text
HTTP 요청 → 담당 기능의 controller → 해당 기능의 업무 처리 → 필요한 저장소
웹소켓 채팅 → gateway.handler.ChatGatewayController → domain.chat.service.ChatService.send
도메인 알림 → contract.event.RoomBroadcaster → gateway의 STOMP 구현
소셜 인증 → contract.auth.SocialIdentityClient → infrastructure.oauth의 공급자 구현
```

위 화살표는 실행 순서다. 도메인 코드는 계약 타입만 참조하고 애플리케이션 시작 시 해당 구현을 연결한다. 인터페이스만 추가해도 실제 객체가 서로를 생성자에서 요구하면 앱이 시작되지 않을 수 있다. 구조 검사와 별도로 전체 애플리케이션 시작 테스트를 유지한다.

### 3.1 도메인별 소유 범위

| 기능 | 소유하는 상태와 판단 |
| --- | --- |
| `auth` | 손님·회원 인증, 소셜 인증 진행 상태, 요청 제한, JWT와 세션, 소유 확인 및 일회용 확인값 |
| `member` | 회원 정보, 닉네임 정책·이력, 로그인 수단 연결·해제, 통합 가능 여부, 회원 작업 잠금 |
| `room` | 초대 코드, 방·자리 배정, 대기실 권한, 퇴장·정리, 방 잠금 |
| `game` | 게임 등록, 단계와 턴, 준비·배속, 타이머, 리스너 호출 순서와 재시도 |
| `engine` | 시드에 따른 시나리오와 가격 생성, 계산과 입력 검증 |
| `content` | 뉴스·소문 템플릿 로딩, 조합 검증과 후보 조회 |
| `market` | 기업 정보, 공개 시세, 주봉 공개 범위와 시점, 후보 중 뉴스·소문 문구 선택 |
| `ledger` | 매매·긴급 매도, 보유 수량, 현금, 거래 원장과 주차별 평가 |
| `ranking` | 턴별 순위, 공동 순위, 최종 게임 결과 계산 |
| `result` | 종료 결과 저장, 저장 대기 상태와 실패 처리 |
| `stats` | 통합 회원 기준 전적·통계·순위표 조회 |
| `chat` | 채팅 입력 검증, 방별 메시지 처리 |
| `snapshot` | 재접속·이벤트 누락 복구용 게임 상태 응답 조립 |

`domain.room.service.RoomSnapshotPart`는 방 정보만 제공한다. `domain.snapshot`은 방·시장·장부 등에서 제공한 조각을 요청자 기준으로 조립한다.

### 3.2 한 기능 안에서의 규칙

- `controller`는 요청 형식 검증, 사용자 식별, 업무 호출, HTTP 응답 변환을 맡는다. 저장소를 직접 호출하지 않는다.
- `service`는 처리 순서, 업무 조건, 트랜잭션 경계를 정한다. 독립적인 판단은 필요에 따라 `policy`나 `model`에 둔다.
- `repository`는 SQL, 저장·조회와 DB 행 잠금을 담당한다. 변경 주기나 통합 허용 여부를 결정하지 않는다.
- `event`는 게임 진행과 같은 알림을 받아 해당 기능의 처리를 실행한다. `state`는 해당 기능의 상태를 관리한다.
- `dto`는 요청·응답·이벤트의 데이터 형태다. 다른 도메인의 호출 규격으로 공유할 때는 필요한 값만 계약으로 분리한다.
- 필요한 계층만 만든다. 같은 패키지 안에서만 쓰는 타입은 가능한 한 package-private으로 유지한다. 공개된 클래스라도 다른 기능에서 직접 쓸 수 있는 것은 아니다.


### 3.3 직접 호출 허용 목록

| 호출자 | 허용하는 진입점 | 한계 |
| --- | --- | --- |
| `gateway.handler.ChatGatewayController` | `domain.chat.service.ChatService.send(Principal, String, String)` | 생성자 주입과 필드 보관, 해당 호출만 허용한다. 인증된 사용자·방 ID·본문을 전달하며 반환값을 가공하지 않는다. |
| `domain.ledger.controller.OrderController` | `domain.ledger.service.LedgerPhaseListener`의 `placeOrder`, `emergencySell`, `viewPortfolio` | 같은 기능의 기존 호출을 유지한다. 응답 변환을 위한 `OrderExecution`의 조회는 허용한다. 주차 처리 메서드와 장부 내부 상태 호출은 금지한다. |

게이트웨이의 나머지 클래스는 도메인 구현을 참조할 수 없다. `WebSocketConfig`도 이 규칙에 포함된다. 공통 타입을 주입받고 등록하는 것은 허용한다. 구성·전송·세션 관련 클래스는 `gateway.transport`에, 외부 메시지를 받아 업무를 시작하는 컨트롤러는 `gateway.handler`에 둔다. `gateway` 패키지 전체나 모든 `*Service`에 예외를 주지 않는다.

<a id="contracts"></a>

## 4. 계약 목록과 실제 호출자

`contract`는 여러 기능이 공유하는 **호출 규격**이다. 아래 표는 추가한 타입 전부를 다룬다. 패키지 앞의 `com.if1997.contract.`는 생략했다. 구현 주체 열은 리팩토링 후의 담당 클래스다.

### 4.1 기존 후보 12개

| 계약 | 종류 | 구현 또는 생성 주체 | 호출 또는 소비 주체 | 없애는 의존과 제공 범위 |
| --- | --- | --- | --- | --- |
| `auth.MemberSessionManager` | 인터페이스 | auth의 `JwtService` | member의 `NicknameService`, `AccountLinkService` | 회원 서비스가 JWT 구현을 직접 알지 않고 이름 반영 및 보존할 세션을 제외한 폐기를 요청한다. |
| `auth.SessionAccess` | 인터페이스 | auth의 `JwtService` | 게이트웨이 핸드셰이크·소켓 처리기 | 인증 쿠키 식별, 검증, 연결 등록·해제, 유효성 재확인을 제공한다. `LoginSession`을 외부에 전달하지 않는다. |
| `auth.SocialIdentityClient` | 인터페이스 | `infrastructure.oauth.SocialLoginClient` | auth의 `SocialLoginService`, `AccountVerificationService` | 공급자 인가 URL 생성과 신원 확인을 요청한다. 구글·네이버 HTTP 응답 객체는 구현 안에서 변환한다. |
| `member.MemberAccountReader` | 인터페이스 | `MemberService` | auth의 로그인·계정 서비스 | `SocialMembers` 직접 조회를 교체한다. 계정 소유자, 회원 정보, 이름 사용 가능 여부를 조회한다. |
| `member.MemberAccountWriter` | 인터페이스 | `MemberService` | auth의 로그인·계정 서비스 | 가입, 변경안 작성, 닉네임 변경, 연동·해제·통합 적용을 회원 기능에 요청한다. 세부 판단은 회원 서비스에서 수행한다. |
| `member.MemberOperationGuard` | 인터페이스 | `member.lock.MemberLocks` | 인증 필터, 로그인 완료, 회원 변경·통합 처리 | `MemberLocks.of/index/at` 직접 접근을 없앤다. 한 명 또는 두 명을 잠근 상태로 지정한 작업을 실행한다. |
| `member.VerifiedAccountChange` | 불변 데이터 | auth의 `AccountVerificationService` | member의 `MemberService`, `AccountLinkService` | 소유 확인이 끝난 주체·대상·의도를 전달한다. `AccountChange.Proof`나 인증 세션을 넘기지 않는다. |
| `member.AccountChangePlan` | 불변 데이터 | member의 `AccountLinkService` | auth의 `AccountVerificationService`, `LoginFlows` | 업무상 확정된 변경 종류와 대상을 보관한다. 내부 `AccountChange`와 브라우저 확인값을 분리한다. |
| `game.PlayerActivityView` | 인터페이스 | `game.service.PlayerActivityQuery` | auth의 내 정보 조회, member의 이름·계정 변경 검사 | `RoomRegistry`와 `GameRegistry` 직접 조합을 대체한다. 사용자 기준 방 배정 여부와 현재 방·모드·게임 ID를 구분해서 제공한다. |
| `room.RoomAccess` | 인터페이스 | `room.service.RoomRegistry` | game, chat, gateway, `PlayerActivityQuery` | 방 조회, 구독 허용 여부, 좌석 수신자와 잠금이 필요한 방 접근을 제공한다. 방 변경 API는 포함하지 않는다. |
| `engine.ScenarioProvider` | 인터페이스 | `engine.ScenarioConfig` | `market.service.MarketPhaseListener` | 시장 뉴스 대체 시 해당 연도의 거시 성장률을 조회한다. market에서 `new ScenarioConfig()`를 제거한다. |
| `market.MarketContent` | 인터페이스 | `content.ContentService` | `market.service.MarketPhaseListener` | 뉴스·소문 후보를 원래 순서로 제공한다. `NewsTemplate`, `RumorTemplate`의 직접 참조를 제거한다. |

### 4.2 추가 계약 한 개

| 계약 | 구현 | 호출 | 담당하는 변경 |
| --- | --- | --- | --- |
| `room.RoomLifecycle` | `room.service.RoomService` | `game.service.GameLoopService` | 게임 시작 확정, 정상 종료와 배정 해제, 재생 실패 중단을 각각 `markPlaying`, `finishGame`, `abortPlayback`으로 요청한다. |

이 계약을 추가한 이유는 **조회와 변경의 의존 방향이 다르기 때문**이다. 현재 `RoomService`는 방송기를 사용하고 방송기는 좌석 수신자를 조회한다. 방송기에 `RoomService` 자체를 주입하면 두 객체가 서로를 생성자에서 요구할 수 있다. 방송기에는 조회 전용 `RoomAccess` 구현인 레지스트리만 주입하고, 상태 변경은 게임 루프에서만 요청한다. 닫힘 리스너는 기존처럼 호출 시점에 조회한다.

### 4.3 방 조회와 변경의 경계

| 질문 | 진입점 | 반환·실행 기준 |
| --- | --- | --- |
| 누구의 방 배정이 남아 있는가? | `PlayerActivityView` | 회원 변경 제한에는 배정 여부 자체를 사용한다. 게임 ID 유무로 대기실을 판정하지 않는다. |
| 내 정보에 어떤 방과 게임을 보여 줄까? | `PlayerActivityView` | 배정된 방을 찾고 같은 방 잠금 안에서 닫힘·좌석·진행 여부를 확인한다. 진행 중일 때만 게임 ID를 붙인다. |
| 이 방 구독을 허용할까? 이 좌석에 누구의 이벤트를 보낼까? | `RoomAccess` | 권한 판단 결과 또는 좌석의 수신자 식별값만 게이트웨이에 제공한다. 게이트웨이는 방 잠금이나 변경 API를 호출하지 않는다. |
| 게임 ID로 주문할 방을 어떻게 찾을까? | 기존 `GameRoomLookup` | `RoomContext`로 같은 방 잠금을 획득한다. 조회 성공만으로 게임 진행 중이라고 판단하지 않는다. |
| 시작·완료·중단 시 누가 방을 바꿀까? | `RoomLifecycle` | 방 기능이 현재 방과 요청 대상의 일치 여부를 확인하고 기존 잠금 안에서 갱신한다. |

`RoomContext`에는 기존 좌석·모드·잠금·활동 기록 기능을 유지한다. 게임·채팅에 필요한 닫힘 여부, 방장 좌석, 참여 좌석, 대기·진행·종료 판정은 읽기 메서드로 제공한다. `RoomStatus`와 `Room`은 방 내부에 둔다. 구현과 테스트용 `RoomContext` 대역을 같은 PR에서 수정한다. 변경 명령은 잠금 안에서 같은 방을 대상으로 실행하며 해제 후 새로 조회한 방에 적용하지 않는다.

### 4.4 공통 타입으로 옮길 때 지킬 사항

- `LoginProvider`에는 공급자 식별값만 남긴다. URL과 통신 설정은 각 OAuth 구현으로 옮기고, 경로 문자열 해석과 잘못된 요청의 예외 변환은 auth가 맡는다. 현재의 `fromPath`를 통째로 옮기면 계약에서 공통 웹 예외를 참조하게 된다.
- `MarketContent`는 선택에 필요한 식별자와 문구 등만 불변 값으로 반환한다. 후보 순서, 중복 제외, 결정론적 선택은 기존 결과와 비교한다. 콘텐츠 파일의 내부 타입을 반환하지 않는다.
- `ScenarioProvider`는 기존 `GameScriptGenerator.generate`가 직접 제공하지 않는 값만 담당한다. 기존 스크립트 형식과 난수 소비 순서를 유지하기 위해 이번에는 별도 계약을 둔다. 엔진 계산은 순수 Java로 유지한다. 루트의 `If1997BeApplication`에서 `ScenarioProvider` 구현을 빈으로 연결하되 주가 생성 엔진과 동일한 계산 규칙을 사용한다.
- `GameRules`의 시작 자금에 공용 턴 수와 턴당 주 수를 모은다. `PhaseListenerOrder`는 상수만 공유하고 Spring 정렬 코드는 `PhaseListenerSorter`에서 실행한다.
- `contract`의 값에는 도메인 구현체, JPA 엔티티, 쿠키, HTTP 요청과 웹소켓 객체를 넣지 않는다. 필요한 응답 값은 계약 내부의 불변 타입으로 정의할 수 있다. 계약 데이터가 자동으로 외부 응답에 직렬화되지 않게 한다.

<a id="flows"></a>

## 5. 흐름별 실행 순서와 검증 기준

### 5.1 회원 잠금과 인증

**회원 잠금은 `contract.member.MemberOperationGuard`를 통해 사용한다. 인증 필터와 로그인 콜백은 `MemberLocks`를 직접 참조하지 않는다.** 잠금 객체와 인덱스 계산은 회원 패키지 안에만 둔다. 같은 서버에서 모든 호출자가 하나의 잠금 집합을 사용해야 한다.

| 실행 경로 | 반드시 같은 잠금 안에 두는 작업 | 확인할 실패 사례 |
| --- | --- | --- |
| 인증된 `POST /api/rooms`와 `POST /api/rooms/by-code/{code}/join` | 기존 필터와 같이 해당 요청의 후속 필터·컨트롤러 실행을 감싼다. 잠금 취득 후 세션 활성 여부와 현재 사용자를 다시 읽는다. | 이름 변경 또는 통합 직후 예전 세션이나 닉네임으로 배정되는 경우 |
| 소셜 로그인 완료 | 공급자 소유자를 다시 조회해 동일 회원인지 확인한 뒤 회원별 잠금 안에서 새 세션을 발급하고 다른 세션을 종료한다. | 인증 중 통합되어 주인이 바뀐 소셜 계정으로 옛 회원 세션이 생성되는 경우 |
| 닉네임 변경 | 현재 세션과 미배정 여부 재확인, 변경·이력 저장, 성공 후 세션 표시명 반영 | 방 입장과 닉네임 변경이 동시에 성공해 서로 다른 이름이 노출되는 경우 |
| 연결·해제·통합 최종 확인 | 대상이 둘이면 두 회원을 함께 잠근다. 세션·배정·결과 대기 재검사, 확인값 검증 및 소모, DB 처리, 성공 후 세션 정리까지 보호한다. | 확인 후 상태가 바뀌었거나 결과 저장 중인 계정이 통합되는 경우 |

1. 기존과 동일한 회원 ID 문자열을 잠금 키로 쓴다. 방 배정용 `Principal.identityKey()`와 섞지 않는다. 두 회원은 기존 256개 잠금 중 인덱스가 작은 쪽부터 얻고, 같은 인덱스는 한 번만 얻는다.
2. 인증 필터에는 `SecurityConfig`에서 같은 가드를 주입한다. 기존처럼 수동 등록한 필터를 다시 빈으로 중복 등록하지 않는다. 작업이 예외를 던져도 잠금이 풀리고 필터의 검사 예외가 호출자에게 전파되어야 한다.
3. 처리 경로마다 가장 바깥의 한 곳이 잠금 범위를 소유한다. 방 배정은 필터, 로그인 완료·계정 확인은 auth 서비스, 회원 서비스 단독 변경은 회원 측 진입점에서 보호한다. 이미 두 회원을 잠근 경로 안에서 별도의 역순 잠금을 얻지 않는다.
4. 외부 OAuth 통신은 회원 잠금 밖에서 끝낸다. 방 배정과 상태 확인 경로는 회원 잠금 후 방 잠금 순서를 유지한다. 방 잠금을 쥔 채 회원 잠금을 새로 얻지 않는다. JVM 내부 잠금은 단일 서버 기준이며 DB 유일성 제약과 행 잠금을 유지한다.

### 5.2 인증과 회원의 경계

`auth.controller.AccountController`가 닉네임 사용 가능 조회·내 계정 조회·닉네임 변경 요청을 받는다. 요청 제한, 세션 확인과 응답 쿠키 처리를 한 기능에서 유지하기 위한 배치다. `AccountVerificationController`는 연결·해제 시작과 대기·확정 요청을, `SocialLoginController`는 OAuth 콜백을 받는다. 세 컨트롤러의 외부 경로와 응답은 유지한다. 회원 정책과 DB 작업은 `member`가 담당한다.

```text
닉네임 변경
  AccountController → AuthService → MemberAccountWriter
  → MemberService → NicknameService → NicknamePolicy 및 저장소
  → DB 커밋 → MemberSessionManager → auth에서 현재 응답 쿠키 갱신

연동·통합
  AccountVerificationService → SocialIdentityClient → 공급자별 소유 확인
  → VerifiedAccountChange → 회원 기능에서 변경안 판단 → AccountChangePlan
  → LoginFlows가 확인 대기 상태 보관 → 사용자 최종 확인
  → MemberOperationGuard → 상태 재검사 → MemberAccountWriter
  → AccountLinkService → 필요 시 AccountMergeService → DB 커밋 → 세션 정리
```

- **닉네임** — 회원은 앞뒤 공백 제거와 NFC 정규화 후 2~12자를 검사하고, `Locale.ROOT` 소문자 키와 유일성 제약으로 중복을 막는다. 기존 이름과 정규화 결과가 같으면 이전 규칙의 이름도 그대로 유지한다. 실질적 변경에만 이력과 7일 대기 기간을 적용한다. 손님은 별도 정책을 유지한다.
- **인증 증빙** — `AccountProof`는 인증 패키지 내부에 두고 `LoginFlows`에는 확인 중인 증빙 또는 변경안을 저장한다. 두 계정의 소유 확인, 현재 세션과의 연결, 5분 유효기간과 일회용 확인값을 유지한다. 회원의 내부 모델 `AccountChange`는 변경 조건만 판단한다. 브라우저에는 기존 미리보기 응답만 보낸다.
- **최종 검증** — 두 사용자의 방 참여와 `PendingGameResults`를 확인한다. 결과 저장 중이면 확인값을 소모하기 전에 보류한다. DB 트랜잭션에서는 회원 행을 일관된 순서로 잠그고 소셜 소유 관계·마지막 로그인 수단·같은 판 참여 이력을 다시 확인한다. 닉네임·이메일 일치만으로 통합하지 않는다.
- **저장과 세션** — 기존 `SocialMembers`에서 회원 조회·행 잠금은 `MemberRepository`, 소셜 연결 SQL은 `OAuthAccountRepository`, 이름 이력은 `NicknameHistoryRepository`로 옮긴다. 하나의 변경을 저장소별로 따로 커밋하지 않는다. 통합하면 현재 회원 이름과 게임 원본을 유지하고, 원본 계정의 세션 전부와 대표 계정의 현재 세션 외 나머지를 폐기한다. 연결 해제로 과거 통합 기록을 나누지 않는다.
- **생성자 순환 예방** — 회원 서비스는 세션 관리 계약을 호출하되 그 구현인 `JwtService`는 다시 회원 조회 서비스를 주입받지 않는다. 회원 ID와 보존할 세션 식별값으로 수행한다. 세션 유효성 재확인과 쿠키 발급은 auth의 책임이다.

### 5.3 웹소켓 연결과 구독

| 경로 | 변경 후 동작 | 실패 시 확인 |
| --- | --- | --- |
| `CookieJwtHandshakeInterceptor` | `SessionAccess`에서 인증 쿠키 이름을 얻고 해당 값만 검증한다. 연결 속성에 공용 사용자 정보와 불투명한 세션 참조만 남긴다. | 미인증 핸드셰이크 거절, 원본 토큰과 `LoginSession` 비노출 |
| `AuthenticatedSocketHandler` | 세션 참조로 연결을 등록하고 종료 콜백을 전달한다. 메시지 처리 전에 활성 상태를 확인한다. | 등록 실패 시 종료, 연결 초기화 실패·정상 종료 시 등록 해제, 로그아웃한 세션의 소켓만 종료 |
| `SubscriptionAuthorizationInterceptor` | `RoomAccess`로 현재 참가자와 닫힌 방 여부를 확인한다. | 다른 방 구독과 폐쇄된 방 구독 거절 |
| `StompRoomBroadcaster` | `RoomAccess`에서 좌석 수신자를 조회하고 방별 이벤트 번호와 기존 개인 전송 경로를 유지한다. | 다른 좌석에 소문·자산이 전송되지 않음 |
| `ChatGatewayController` | 사용자 신원은 서버 연결에서 가져오고 `ChatService.send`에 전달한다. | 방·좌석·메시지 검증과 기록·방송의 순서를 유지하며 오류는 발신자에게만 전송 |

연결 등록·해제는 단순 유효성 검증과 별도 작업이다. `SessionAccess`는 웹소켓 구현체를 인자로 받지 않고 세션 참조, 소켓 식별값, 종료 콜백으로 처리한다. 재접속 알림은 방의 좌석 상태 변경 후 게임 준비 여부를 평가하는 순서를 유지한다.

### 5.4 방, 매매, 시간 진행

- 새로운 명령은 REST로 받고 결과 알림은 웹소켓으로 전송한다. 채팅 입력은 기존 웹소켓 경로를 유지한다.
- 방별 상태 확인과 변경은 같은 방 잠금 안에서 수행한다. 새 서비스가 별도 잠금을 만들거나 기존 확인과 변경 사이에 잠금을 풀지 않는다.
- 방 종료 시 `RoomCloseListener`가 받는 `Room`은 `RoomContext`로 좁힌다. 채팅은 방 ID를 사용하고 방송은 모드와 정상 종료 여부로 순번 해제 시점을 정한다. 게임 루프는 중단된 판을 정리할 때 `onGameEnd`에 방 정보를 전달한다. 방 ID만 남기면 이 처리가 빠질 수 있다.
- 주문, 긴급 매도, 준비, 배속의 중복 요청 처리와 활동 시간 갱신 조건을 유지한다. 금액·수량은 정수로 계산하고 원장은 추가 전용으로 유지한다.
- 혼자 하기는 뉴스 공개 후 즉시 거래 가능해야 한다. 배속 변경은 이미 공개한 주차와 진행 비율을 유지하며 남은 일정을 조정한다. 함께 하기의 시간과 준비 조건은 그대로 둔다.

### 5.5 주봉 공개, 결과 저장, 복구

| 처리 순서 | 담당 | 검증 기준 |
| --- | --- | --- |
| 600 | 시장 | 현재 주차까지만 공개하며 다른 플레이어의 비밀 정보는 노출하지 않음 |
| 800 | 장부 | 공개 가격으로 보유 자산을 평가하고 해당 플레이어에게 전달 |
| 900 | 순위 | 해당 시점의 평가 이후 순위와 종료 결과 계산 |
| 1000 | 결과 저장 | 최종 결과를 받아 저장하고 통합 검증에 필요한 대기 상태 관리 |

위 숫자는 리스너 호출 우선순위다. 모든 단계에서 네 기능이 매번 DB를 변경한다는 의미는 없다.

주차 처리 실패 시 성공한 리스너는 재실행하지 않는다. 실패한 리스너별로 100·200·400ms 후 재시도하고 소진 시 두 모드에서 모두 `ROOM_CLOSED(PLAYBACK_FAILED)`로 중단한다. 함께 하기는 `games`에만 중단 기록을 남기고 혼자 하기는 저장하지 않는다. 개인 알림 전송 실패로 주차 처리를 다시 실행하지 않는다. 누락된 알림은 요청자에게 공개된 상태 스냅샷으로 복구한다. 정상 종료 직후 결과 저장이 완료될 때까지 계정 통합 검증에서 저장 대기 상태를 확인한다.


<a id="visibility"></a>

### 종료·저장·보관

- `PhaseSchedule`은 단계 시간과 주봉 예약 시각을 계산한다. `GameLoopService`에서 단계 버전을 확인하고 `PhaseSchedule.Pending`이 각 판의 이전 타이머를 취소한다.
- `MarketNews`의 문구 선택과 부도 종목 대체 규칙은 실시간 공개와 재접속 응답이 함께 쓴다. `TradeSettlement`는 거래 수수료와 체결 후 보유량·현금을 계산한다.
- `ResultPersistenceListener`는 방 잠금 안에서 최종 결과·시드·거래를 확보한다. `ResultSaveRetry`는 확보한 데이터로만 저장을 재시도한다.
- 정상 종료 알림을 보내기 전에 초대 코드와 참가자 배정을 해제한다. 멀티는 결산을 확정하고 알림을 보낸 뒤 DB 저장용 값을 확보하고 즉시 방·게임 인덱스·채팅·이벤트 순번을 해제한다. `GameResultStore`가 방과 독립적으로 참가자 결산을 30분간 제공한다. 만료 시각부터 조회를 거절하며 조회하지 않은 항목도 매분 정리한다. 싱글은 종료 24시간 후 `RoomCleaner`가 방과 결산을 함께 정리한다. 진행 중인 방과 DB 기록은 유지한다.

## 6. 패키지 이동과 접근 제한

Java의 **package-private**은 접근 제어자를 생략했을 때 같은 패키지 안에서만 접근할 수 있는 범위다. `domain.auth`에서 `domain.auth.service`의 내부 타입을 바로 쓸 수 없다. 같은 기능이어도 클래스, 생성자, 메서드, 중첩 타입의 공개 여부를 각각 확인한다.

### 6.1 운영 코드의 배치 결정

| 문제가 되는 참조 | 목표 위치와 해결 방법 |
| --- | --- |
| 컨트롤러 → `LoginFlows`, `LoginRateLimiter` | `domain.auth.service`에서 두 클래스를 내부 타입으로 유지한다. 컨트롤러는 해당 업무 서비스의 공개 메서드만 호출한다. |
| `LoginFlows` → `AuthCookie.builder` | 보안 옵션을 정하는 빌더는 `auth.security` 내부에 둔다. 대기 쿠키 발급·삭제 전용 공개 메서드를 제공하고 외부에서 빌더 옵션을 직접 바꾸지 않는다. |
| `JwtService` → `AuthCookie.issue/session`, 필터 → `LoginSession` | JWT·쿠키·인증 필터와 세션 구현을 `domain.auth.security`에 함께 둔다. 인증 서비스에 필요한 발급·갱신·로그아웃 작업만 노출한다. |
| `AccountChange.Proof`, `LoginFlows.Pending` | 증빙과 대기 타입은 `auth.service`에 남기고 `member.service.AccountChange`와의 직접 참조를 제거한다. |
| `MemberLocks`, 공급자별 클라이언트 | 구현은 각각 `member.lock`, `infrastructure.oauth`에서 숨긴다. 다른 패키지는 공개 계약을 주입받는다. 공급자 선택은 `SocialLoginClient` 한 곳이 맡는다. |
| `StockPriceEngine` → `ScenarioValidator`, `ScenarioConfig`, `Company` | 네 클래스를 `domain.engine`에 함께 둔다. 주가 생성과 검증을 분리된 패키지로 강제하지 않는다. |
| `Room` 변경 메서드, `GameRegistry.ActiveGame`, `GameLoopState` | 각각 `room.service`, `game.service` 안에서 상태 변경을 제한한다. `ActiveGame`에 `RoomContext`를 보관한다. |
| `MarketState`, `LedgerState`, 순위 계산기·중간 결과 | 같은 기능의 `service`에 관련 리스너·계산기와 함께 둔다. 내부 상태를 컨트롤러에 반환하지 않는다. |
| `GameRecordWriter`, JPA 저장소, 결과 저장 리스너 | `domain.result.persistence`에 묶는다. 저장소 내부 메서드를 공개할 필요가 줄어든다. 엔티티는 `result.entity`에 둔다. |
| `StatsService` → `StatsQueryRepository`와 중첩 조회 결과 | 두 패키지를 분리하므로 저장소 타입과 실제 호출하는 조회 메서드·결과 타입만 공개한다. 다른 도메인의 참조는 구조 검사로 막는다. |
| `WebSocketConfig` → `AuthenticatedSocketHandler`, 전송기 → `GatewayDestinations` | `gateway.transport`로 함께 이동한다. 채팅 핸들러에 필요한 사용자 정보와 오류 전송 메서드만 공개한다. |

객체 생성과 접근 제한은 함께 검토한다. 예를 들어 `MemberLocks`의 기존 정적 잠금 접근을 가드의 인스턴스 작업으로 감싸고, 인증 필터와 회원 코드가 같은 구현을 주입받게 한다. `LoginProvider`는 패키지 밖에서 쓸 수 있는 공용 열거형으로 만든다. 외부 패키지에서 쓰는 `Room`과 `JoinResult` 변환은 같은 기능의 응답 생성 경로로 제한하고, 요청 DTO가 방 상태를 변경하지 못하게 한다.

### 6.2 테스트 이동과 검증을 분리하는 기준

| 기존 의존 또는 시나리오 | 목표 테스트와 조치 |
| --- | --- |
| `AccountManagementTest`가 `@MockitoBean SocialLoginClient` 사용 | `domain.member.AccountManagementTest`에서 `@MockitoBean SocialIdentityClient`로 교체한다. 실제 계정 API를 사용해 연결·해제·통합과 세션 폐기를 검증한다. |
| 같은 테스트가 `LoginFlows.Options`, 대기 쿠키와 `AccountChange.Proof`를 직접 생성 | 가입 대기는 인증 요청으로 만들고 쿠키는 응답을 따라 전달한다. 만료·재사용은 `LoginFlowsTest`, 변경 판단은 `AccountChangeTest`에서 별도로 검증한다. |
| `SocialLoginTest`가 실제 클라이언트·흐름·제한기를 직접 생성 | `auth.service.SocialLoginTest`에는 로그인 흐름과 실패·재시도 검증을 남긴다. 외부 통신은 계약으로 대체하고 컨트롤러 내부 생성자에 의존하는 검증은 실제 HTTP 경로로 전환한다. |
| 구글 키 조회, 서명·nonce·대상 검증과 네이버 응답 파싱 | `infrastructure.oauth.GoogleOAuthClientTest`와 `NaverOAuthClientTest`에서 실제 HTTP 변환 코드를 테스트한다. 공급자 구현을 통째로 모의 처리하지 않는다. |
| `LoginRateLimiter`의 내부 상수와 시계 | `auth.service.LoginRateLimiterTest`가 한도·회복·분리를 검증한다. API의 HTTP 429 검증은 통합 테스트에 남긴다. |
| `JwtServiceTest`, `AuthCookieRenewalFilterTest` | `auth.security`에서 보안 옵션과 세션 만료, 성공·실패·중복별 쿠키 처리를 검증한다. |
| `StockPriceEngineTest`와 `FakeScenarioValidators` | 두 파일과 검증기·설정 테스트를 `domain.engine`에 둔다. 기존 생성자 주입과 실패 횟수 검증을 유지한다. |
| 회원·방 잠금과 통합 조건 | `MemberLocksTest`에서 같은 인덱스·반대 순서·예외 해제를, `MemberOperationGuardIntegrationTest`에서 동시 입장·이름 변경·통합을 검증한다. |
| 회원 정책과 활동 상태 | `NicknamePolicyTest`에서 한글 정규화와 길이 경계를, `PlayerActivityQueryTest`에서 방 정리·게임 시작과 겹친 조회를 검증한다. |
| 게이트웨이와 방·게임 테스트 대역 | 핸드셰이크·구독·방송 단위 테스트는 세션·방 계약을 사용한다. 실제 연결 테스트와 Spring 전체 조립 테스트를 유지한다. `TestRoom`, `FixedRoomContext`, 타이머·시계 대역도 새 호출자와 함께 옮긴다. |

테스트 편의를 위해 운영 타입 전체를 공개하지 않는다. 단위 테스트는 대상과 같은 패키지에 둔다. 통합 테스트는 공개 API와 계약으로 실행한다. 불가피한 보조 코드는 `src/test` 안에만 두며, 파일 개수와 별도로 기존 테스트 시나리오가 어느 테스트 메서드로 옮겨졌는지 PR에서 대조한다.

<a id="archunit"></a>

## 7. ArchUnit 검사 명세

ArchUnit은 컴파일한 Java 클래스의 의존 관계를 읽어 규칙 위반을 테스트 실패로 알려 주는 라이브러리다. 이 설계에서는 기존 JUnit 테스트의 `@Test` 메서드에서 규칙을 호출한다. 전용 테스트 엔진을 추가하지 않아도 된다. 다음은 `build.gradle`의 테스트 의존성이다.

```groovy
testImplementation 'com.tngtech.archunit:archunit:1.5.1'
```

버전과 사용 방식은 [Maven Central](https://central.sonatype.com/artifact/com.tngtech.archunit/archunit), [공식 README](https://github.com/TNG/ArchUnit#readme), [공식 사용 안내서](https://www.archunit.org/userguide/html/000_Index.html)를 기준으로 확인했다. 저장소의 Java 21 도구 체인과 함께 의존성 해석 및 테스트 실행을 확인한다.

### 7.1 검사 범위

| 테스트 | 검사 기준 | 반드시 잡아야 할 예 |
| --- | --- | --- |
| `DomainDependencyTest` | 운영 클래스만 읽고 `com.if1997.domain.(*)..`의 첫 기능명으로 그룹을 나눠 순환을 검사한다. 순환이 없는 단방향 직접 참조도 별도 규칙으로 금지한다. | `auth → member.lock.MemberLocks`, `market → engine.ScenarioConfig` |
| `DomainDependencyTest` | 3절의 패키지 허용표를 적용한다. 루트 설정은 조립만 담당한다. `contract`는 Spring·JPA·웹 API와 애플리케이션 구현을 참조하지 않는다. | `contract → global.exception`, `global → domain.auth`, `domain → gateway`, `domain → infrastructure` |
| `DomainDependencyTest` | 게이트웨이 예외는 3.3절의 정확한 호출자와 클래스 쌍으로 제한한다. 타입 참조와 메서드 호출을 따로 검사한다. | 웹소켓 설정이 `JwtService`를 주입받거나 채팅 컨트롤러가 다른 서비스 메서드를 호출하는 경우 |
| `LayerDependencyTest` | 컨트롤러의 저장소·내부 상태 접근, 저장소의 서비스·컨트롤러 역참조, 서비스의 컨트롤러 참조, DTO의 업무 처리 호출을 금지한다. | `StatsController → StatsQueryRepository`, 요청 DTO가 DB를 조회하는 경우 |
| `LayerDependencyTest` | 서비스는 `service` 패키지와 그 하위 패키지 또는 `@Service`로 판별한다. 저장소는 패키지명과 저장소 애너테이션·JPA 저장소 상속을 함께 확인한다. 주문 리스너는 3.3절의 세 업무 진입점만 허용한다. | `result.persistence`에 둔 저장소가 검사에서 빠지거나 `OrderController`가 주차 처리를 직접 호출하는 경우 |

### 7.2 도입 시 실패를 놓치지 않는 방법

1. `src/main`의 기준 패키지 전체를 읽고 테스트 클래스를 제외한다. 13개 도메인의 호출자와 의존 대상을 모두 검사한다.
2. 대상 클래스가 하나도 없어서 통과하는 상황을 막는다. 현재 단계의 주요 클래스가 실제로 검사 목록에 들어 있는지 확인한다. 기존 경로와 새 경로를 오가는 참조를 따로 점검한다. 단위 테스트가 내부 타입을 참조하는 문제는 `compileTestJava`와 해당 테스트 실행으로 잡는다.
3. 예외를 승인할 때 호출자·대상·허용 작업·이유·제거 조건을 기록한다. 전환 중에는 해당 PR의 임시 예외와 3.3절의 의도된 진입점을 구분한다. 마지막 단계에 임시 예외를 제거한다.
4. 도메인 인터페이스의 구현을 연결한 뒤 `DefaultWiringTest`와 `If1997BeApplicationTests`로 빈 중복·누락·생성자 순환을 검증한다. 패키지 검사만으로 잠금, 세션 종료, DB 트랜잭션, 시드 재현 여부를 판단할 수 없다.

<a id="rollout"></a>

## 8. 단계별 적용과 완료 조건

이 변경은 한 브랜치와 한 PR로 진행한다. 아래 순서는 검토 단위다. 파일 위치 변경, 호출자 수정, 해당 테스트 이동은 같은 PR에서 끝낸다. 코드 이동과 게임 정책 변경을 한 PR에 섞지 않는다.

| 순서 | 적용 범위 | 다음 단계로 넘어갈 기준 |
| --- | --- | --- |
| 1 | 현재 시나리오 목록과 기준 빌드를 기록하고 팀에서 호출 예외·검사 범위·작업 중인 브랜치를 확인한다. | 관련 PR 간 경로 충돌을 조정하고 기존 실패와 신규 실패를 구별할 수 있다. |
| 2 | 기존 계약 재배치, `global`, 공용 상수와 호출자, 구조 테스트의 첫 규칙을 도입한다. | 계약에 구현 타입이 남지 않고 주문·준비·배속 중복 요청의 쿠키 정책이 유지된다. |
| 3 | 방과 게임 경계를 분리한다. `RoomAccess`, `RoomLifecycle`, `PlayerActivityView`와 종료 통지 계약을 구현하고 모든 호출자·테스트 대역을 갱신한다. | 방 생성·참여, 시작 실패 복구, 동시 준비, 시간 재예약, 중단 후 배정 해제, 종료 직후 내 정보 조회를 검증한다. |
| 4 | 6절의 접근 범위와 테스트 위치를 먼저 확정한다. 회원 잠금과 계정 계약을 도입한 뒤 auth·member 및 공급자별 통신을 분리한다. | 가드 공유, 두 계정 잠금 순서, 중복 가입, 닉네임 갱신, 결과 저장 중 통합 보류, 세션 폐기, 소셜 응답 파싱을 검증한다. |
| 5 | 게이트웨이와 채팅을 이동한다. `SessionAccess`와 방 조회 계약을 적용하고 설정 클래스까지 검사한다. | 직접 호출 예외가 채팅 전송에 한정되며 구독 권한, 수신자, 연결 종료, 접속 상태 순서가 유지된다. |
| 6 | 엔진·시장·콘텐츠, 장부·순위·결과, 기록·상태 조회를 기능별로 옮긴다. | 같은 입력의 시드 재현, 52주 순서, 실시간 자산, 원장 합계, 정상·중단 결과, 통합 전적·순위 조회를 검증한다. |
| 7 | 리소스와 전체 경로를 점검하고 구조 검사 범위를 모든 기능으로 확대한다. | 운영·테스트 리소스 로딩, 전체 앱 시작, 전체 테스트와 빌드가 통과하고 전환용 예외가 없다. |

### 8.1 빌드와 테스트 명령

BE 루트에서 실행한다. 첫 두 작업으로 운영 코드와 테스트 코드의 접근 제한 오류를 분리해 확인할 수 있다.

```bash
./gradlew compileJava
./gradlew compileTestJava
./gradlew test --tests 'com.if1997.architecture.*'
./gradlew build
```

- 변경 기능의 단위·통합 테스트도 별도로 실행한다. 테스트 메서드는 영어 이름과 동작을 설명하는 한글 `@DisplayName`을 사용한다.
- 운영 데이터는 `data/companies.json`, `data/news-templates.json`, `data/rumor-templates.json`으로 옮긴다. `CompanyService.DEFAULT_RESOURCE_PATH`, `ContentService.NEWS_RESOURCE_PATH`, `ContentService.RUMOR_RESOURCE_PATH`와 실제 경로를 이용하는 테스트를 함께 고친다.
- `src/test/resources`의 설정 1개와 오류 검증용 JSON 15개는 기존 경로를 유지한다. 테스트용 파일이 운영 로딩 실패를 가리지 않도록 기본 리소스 경로도 검증한다.
- 금액과 수량은 `long`, 수익률·비율은 기존 정밀도와 반올림 정책을 유지한다. 주문 후 현금과 원장 증감액 합계, 같은 요청 ID의 중복 반영 방지, 시드와 미래 정보 비노출을 확인한다.
- 신규 테스트는 기존 사례를 분리하는 작업도 포함한다. 파일 수를 테스트 통과 건수로 사용하지 않는다.

### 8.2 Flyway V6·V7과 배포 전 확인

`src/main/resources/db/migration`에서 `V6__member_accounts.sql`로 회원을 이관하고 `V7__align_nickname_keys.sql`로 기존 회원의 닉네임 키를 보정한다. 이미 배포된 SQL V6의 체크섬은 그대로 유지한다. Java 마이그레이션이나 별도 Gradle 소스 경로는 사용하지 않는다.

- 신규 DB 또는 V5까지 적용한 PostgreSQL 16 UTF-8 환경에서는 두 파일을 순서대로 적용한다. SQL V6까지 실행한 환경은 V7만 적용한다. 원본 회원 번호와 소셜 식별자를 유지하고 닉네임의 NFC 정규화 키가 같은 경우 가입 시각과 회원 번호 순으로 기존 이름을 보존한다. 나머지 회원에게는 이미 사용 중인 이름을 피해서 임시 이름을 주고 이력에 기록한다.
- V7은 Java `String.strip()`과 동일한 문자 집합으로 양 끝을 정리하고 NFC로 조합한다. 앱의 `Locale.ROOT`에 대응하는 PostgreSQL ICU 중립 로케일을 사용한다. Flyway의 `nicknamecollation` 값은 `COLLATE "und-x-icu"`다. 배포 전 해당 정렬 규칙의 존재 여부와 복제본에서의 키 일치를 확인한다. JDK와 ICU 버전에 따라 일부 유니코드 문자의 처리 결과가 다를 수 있다.
- 통합된 회원은 건너뛴다. 새로 발견한 충돌은 가입 순서로 처리하고 임시 이름을 받은 사람만 변경 이력을 추가하며 즉시 재변경할 수 있다. V6에서 이미 변경된 이름은 자동으로 되돌리지 않는다. 이관 중에는 이전 버전의 회원 쓰기를 중지한다.
- H2 테스트에서는 ICU 정렬 구문을 비우고 `normalize(text)`를 테스트 함수로 등록한다. 테스트 DB도 운영과 같은 V1~V7 SQL을 실행한다.
- 배포 전 대상 DB에서 아래 읽기 전용 조회로 기존 V6 적용 여부를 확인한다. 기존 Java V6가 적용된 DB에서는 Flyway의 마이그레이션 유형이 다르므로 그대로 재배포하지 않는다. 백업과 별도 복제본에서 이력 및 스키마를 검증한 후 전환 절차를 정한다. 자동 초기화, 이력 수정, 자동 repair는 수행하지 않는다.

```sql
SELECT collname FROM pg_collation WHERE collname = 'und-x-icu';
SELECT version, type, script, checksum, success
FROM flyway_schema_history
WHERE version IN ('6', '7');
```

API와 웹소켓 필드 변경, 게임 밸런스 조정, 다중 서버 전환, 저장소 분리와 배포 인프라 변경은 별도 안건으로 둔다.

### 8.3 팀 검토 체크리스트

- [ ] 계약 13개의 구현·호출자가 실제 기능과 맞고, 방 상태 변경은 게임 루프만 요청하도록 했는가?
- [ ] 채팅 전송과 장부 리스너의 직접 호출 범위를 3.3절로 한정할 수 있는가?
- [ ] 인증·회원 분리 전에 6절의 패키지와 테스트 대체 방법을 확인했는가?
- [ ] ArchUnit 도입과 검사 순서, 기능별 담당자 및 진행 중인 브랜치의 이동 일정을 합의했는가?
- [ ] 배포할 DB의 기존 V6 이력과 새 SQL의 호환 여부를 확인했는가?

<a id="tree"></a>

## 부록. 현재 패키지 트리

`src`의 메인·테스트 소스와 리소스 374개를 표시한다. 루트의 배포 설정과 Gradle 빌드 결과는 제외한다.

```text
If-1997-BE/
└── src/
    ├── main/
    │   ├── java/
    │   │   ├── com/
    │   │   │   └── if1997/
    │   │   │       ├── contract/
    │   │   │       │   ├── auth/
    │   │   │       │   │   ├── CurrentPrincipalProvider.java
    │   │   │       │   │   ├── LoginProvider.java
    │   │   │       │   │   ├── MemberSessionManager.java
    │   │   │       │   │   ├── SessionAccess.java
    │   │   │       │   │   └── SocialIdentityClient.java
    │   │   │       │   ├── engine/
    │   │   │       │   │   └── ScenarioProvider.java
    │   │   │       │   ├── event/
    │   │   │       │   │   ├── RoomBroadcaster.java
    │   │   │       │   │   ├── RoomSequence.java
    │   │   │       │   │   ├── SessionPresenceListener.java
    │   │   │       │   │   └── SessionPresenceOrder.java
    │   │   │       │   ├── game/
    │   │   │       │   │   ├── GameRoomLookup.java
    │   │   │       │   │   ├── GameScriptGenerator.java
    │   │   │       │   │   ├── PhaseListener.java
    │   │   │       │   │   ├── PhaseListenerOrder.java
    │   │   │       │   │   ├── PlayerActivityView.java
    │   │   │       │   │   └── SnapshotPart.java
    │   │   │       │   ├── ledger/
    │   │   │       │   │   └── LedgerView.java
    │   │   │       │   ├── market/
    │   │   │       │   │   ├── CompanyCatalog.java
    │   │   │       │   │   ├── MarketContent.java
    │   │   │       │   │   └── MarketView.java
    │   │   │       │   ├── member/
    │   │   │       │   │   ├── AccountChangePlan.java
    │   │   │       │   │   ├── MemberAccountReader.java
    │   │   │       │   │   ├── MemberAccountWriter.java
    │   │   │       │   │   ├── MemberOperationGuard.java
    │   │   │       │   │   └── VerifiedAccountChange.java
    │   │   │       │   ├── model/
    │   │   │       │   │   ├── BoomSector.java
    │   │   │       │   │   ├── Candle.java
    │   │   │       │   │   ├── CrisisSeverity.java
    │   │   │       │   │   ├── Direction.java
    │   │   │       │   │   ├── GameMode.java
    │   │   │       │   │   ├── GameResult.java
    │   │   │       │   │   ├── GameRules.java
    │   │   │       │   │   ├── GameScript.java
    │   │   │       │   │   ├── NewsEvent.java
    │   │   │       │   │   ├── NewsTarget.java
    │   │   │       │   │   ├── Outcome.java
    │   │   │       │   │   ├── Phase.java
    │   │   │       │   │   ├── PlayerResult.java
    │   │   │       │   │   ├── Portfolio.java
    │   │   │       │   │   ├── Principal.java
    │   │   │       │   │   ├── PrincipalType.java
    │   │   │       │   │   ├── RecoverySpeed.java
    │   │   │       │   │   ├── Reveal.java
    │   │   │       │   │   ├── RevealedRumor.java
    │   │   │       │   │   ├── RumorEvent.java
    │   │   │       │   │   ├── Scenario.java
    │   │   │       │   │   ├── Seat.java
    │   │   │       │   │   ├── Side.java
    │   │   │       │   │   └── Trade.java
    │   │   │       │   ├── result/
    │   │   │       │   │   ├── GameResultView.java
    │   │   │       │   │   └── PendingGameResults.java
    │   │   │       │   └── room/
    │   │   │       │       ├── RoomAccess.java
    │   │   │       │       ├── RoomCloseListener.java
    │   │   │       │       ├── RoomContext.java
    │   │   │       │       └── RoomLifecycle.java
    │   │   │       ├── domain/
    │   │   │       │   ├── auth/
    │   │   │       │   │   ├── config/
    │   │   │       │   │   │   └── AuthProperties.java
    │   │   │       │   │   ├── controller/
    │   │   │       │   │   │   ├── AccountController.java
    │   │   │       │   │   │   ├── AccountVerificationController.java
    │   │   │       │   │   │   ├── AuthController.java
    │   │   │       │   │   │   └── SocialLoginController.java
    │   │   │       │   │   ├── dto/
    │   │   │       │   │   │   ├── request/
    │   │   │       │   │   │   │   ├── AccountConfirmRequest.java
    │   │   │       │   │   │   │   ├── GuestLoginRequest.java
    │   │   │       │   │   │   │   └── NicknameChangeRequest.java
    │   │   │       │   │   │   └── response/
    │   │   │       │   │   │       ├── AccountAuthorizationResponse.java
    │   │   │       │   │   │       ├── MemberResponse.java
    │   │   │       │   │   │       ├── MeResponse.java
    │   │   │       │   │   │       └── NicknameAvailabilityResponse.java
    │   │   │       │   │   ├── security/
    │   │   │       │   │   │   ├── AuthCookie.java
    │   │   │       │   │   │   ├── AuthCookieRenewalFilter.java
    │   │   │       │   │   │   ├── JwtAuthenticationFilter.java
    │   │   │       │   │   │   ├── JwtConfig.java
    │   │   │       │   │   │   ├── JwtService.java
    │   │   │       │   │   │   ├── LoginSession.java
    │   │   │       │   │   │   ├── SecurityConfig.java
    │   │   │       │   │   │   └── SecurityContextPrincipalProvider.java
    │   │   │       │   │   └── service/
    │   │   │       │   │       ├── AccountProof.java
    │   │   │       │   │       ├── AccountVerificationService.java
    │   │   │       │   │       ├── AuthService.java
    │   │   │       │   │       ├── LoginFlows.java
    │   │   │       │   │       ├── LoginRateLimiter.java
    │   │   │       │   │       └── SocialLoginService.java
    │   │   │       │   ├── chat/
    │   │   │       │   │   ├── dto/
    │   │   │       │   │   │   └── event/
    │   │   │       │   │   │       └── ChatPayload.java
    │   │   │       │   │   ├── event/
    │   │   │       │   │   │   └── ChatEvents.java
    │   │   │       │   │   └── service/
    │   │   │       │   │       ├── ChatBuffer.java
    │   │   │       │   │       └── ChatService.java
    │   │   │       │   ├── content/
    │   │   │       │   │   ├── ContentService.java
    │   │   │       │   │   ├── NewsTemplate.java
    │   │   │       │   │   └── RumorTemplate.java
    │   │   │       │   ├── engine/
    │   │   │       │   │   ├── Company.java
    │   │   │       │   │   ├── ScenarioConfig.java
    │   │   │       │   │   ├── ScenarioValidator.java
    │   │   │       │   │   └── StockPriceEngine.java
    │   │   │       │   ├── game/
    │   │   │       │   │   ├── config/
    │   │   │       │   │   │   ├── GameLoopConfig.java
    │   │   │       │   │   │   └── GameLoopProperties.java
    │   │   │       │   │   ├── controller/
    │   │   │       │   │   │   └── GameController.java
    │   │   │       │   │   ├── dto/
    │   │   │       │   │   │   ├── event/
    │   │   │       │   │   │   │   ├── GameStartedPayload.java
    │   │   │       │   │   │   │   ├── PhaseChangedPayload.java
    │   │   │       │   │   │   │   ├── ReadyUpdatedPayload.java
    │   │   │       │   │   │   │   └── SpeedChangedPayload.java
    │   │   │       │   │   │   ├── request/
    │   │   │       │   │   │   │   ├── ReadyRequest.java
    │   │   │       │   │   │   │   └── SpeedRequest.java
    │   │   │       │   │   │   └── response/
    │   │   │       │   │   │       ├── GameLoopSnapshot.java
    │   │   │       │   │   │       └── StartGameResponse.java
    │   │   │       │   │   ├── service/
    │   │   │       │   │   │   ├── GameEvents.java
    │   │   │       │   │   │   ├── GameLoopPresenceListener.java
    │   │   │       │   │   │   ├── GameLoopService.java
    │   │   │       │   │   │   ├── GameLoopState.java
    │   │   │       │   │   │   ├── GameRegistry.java
    │   │   │       │   │   │   ├── PhaseListenerSorter.java
    │   │   │       │   │   │   ├── PhaseSchedule.java
    │   │   │       │   │   │   └── PlayerActivityQuery.java
    │   │   │       │   │   └── timer/
    │   │   │       │   │       ├── ExecutorGameTimer.java
    │   │   │       │   │       └── GameTimer.java
    │   │   │       │   ├── ledger/
    │   │   │       │   │   ├── controller/
    │   │   │       │   │   │   └── OrderController.java
    │   │   │       │   │   ├── dto/
    │   │   │       │   │   │   ├── event/
    │   │   │       │   │   │   │   └── WeeklyPortfolioPayload.java
    │   │   │       │   │   │   ├── request/
    │   │   │       │   │   │   │   ├── EmergencySellRequest.java
    │   │   │       │   │   │   │   └── PlaceOrderRequest.java
    │   │   │       │   │   │   └── response/
    │   │   │       │   │   │       ├── OrderResponse.java
    │   │   │       │   │   │       └── PortfolioResponse.java
    │   │   │       │   │   └── service/
    │   │   │       │   │       ├── LedgerPhaseListener.java
    │   │   │       │   │       ├── LedgerState.java
    │   │   │       │   │       └── TradeSettlement.java
    │   │   │       │   ├── market/
    │   │   │       │   │   ├── controller/
    │   │   │       │   │   │   └── CompanyController.java
    │   │   │       │   │   ├── dto/
    │   │   │       │   │   │   ├── event/
    │   │   │       │   │   │   │   ├── CandlePayload.java
    │   │   │       │   │   │   │   ├── CompanyDefaultedPayload.java
    │   │   │       │   │   │   │   ├── NewsPublishedPayload.java
    │   │   │       │   │   │   │   └── RumorReceivedPayload.java
    │   │   │       │   │   │   └── response/
    │   │   │       │   │   │       ├── CompanyResponse.java
    │   │   │       │   │   │       └── MarketSnapshot.java
    │   │   │       │   │   ├── model/
    │   │   │       │   │   │   ├── Company.java
    │   │   │       │   │   │   ├── DebtLevel.java
    │   │   │       │   │   │   ├── ExportLevel.java
    │   │   │       │   │   │   └── Sector.java
    │   │   │       │   │   └── service/
    │   │   │       │   │       ├── CompanyService.java
    │   │   │       │   │       ├── MarketEvents.java
    │   │   │       │   │       ├── MarketNews.java
    │   │   │       │   │       ├── MarketPhaseListener.java
    │   │   │       │   │       └── MarketState.java
    │   │   │       │   ├── member/
    │   │   │       │   │   ├── lock/
    │   │   │       │   │   │   └── MemberLocks.java
    │   │   │       │   │   ├── policy/
    │   │   │       │   │   │   └── NicknamePolicy.java
    │   │   │       │   │   ├── repository/
    │   │   │       │   │   │   ├── MemberRepository.java
    │   │   │       │   │   │   ├── NicknameHistoryRepository.java
    │   │   │       │   │   │   └── OAuthAccountRepository.java
    │   │   │       │   │   └── service/
    │   │   │       │   │       ├── AccountChange.java
    │   │   │       │   │       ├── AccountLinkService.java
    │   │   │       │   │       ├── AccountMergeService.java
    │   │   │       │   │       ├── MemberService.java
    │   │   │       │   │       └── NicknameService.java
    │   │   │       │   ├── ranking/
    │   │   │       │   │   ├── controller/
    │   │   │       │   │   │   └── ResultController.java
    │   │   │       │   │   ├── dto/
    │   │   │       │   │   │   ├── event/
    │   │   │       │   │   │   │   ├── GameFinishedPayload.java
    │   │   │       │   │   │   │   └── RankingUpdatedPayload.java
    │   │   │       │   │   │   └── response/
    │   │   │       │   │   │       ├── GameResultResponse.java
    │   │   │       │   │   │       └── RankingEntry.java
    │   │   │       │   │   └── service/
    │   │   │       │   │       ├── AssetCalculator.java
    │   │   │       │   │       ├── GameResultStore.java
    │   │   │       │   │       ├── RankedSeat.java
    │   │   │       │   │       ├── Ranking.java
    │   │   │       │   │       ├── RankingCalculator.java
    │   │   │       │   │       ├── RankingEvents.java
    │   │   │       │   │       ├── RankingService.java
    │   │   │       │   │       └── SeatAsset.java
    │   │   │       │   ├── result/
    │   │   │       │   │   ├── entity/
    │   │   │       │   │   │   ├── GameEntity.java
    │   │   │       │   │   │   ├── GamePlayerEntity.java
    │   │   │       │   │   │   ├── GameStatus.java
    │   │   │       │   │   │   └── TradeEntity.java
    │   │   │       │   │   └── persistence/
    │   │   │       │   │       ├── GamePlayerRepository.java
    │   │   │       │   │       ├── GameRecordWriter.java
    │   │   │       │   │       ├── GameRepository.java
    │   │   │       │   │       ├── JpaGameRecordWriter.java
    │   │   │       │   │       ├── ResultPersistenceExecutorConfig.java
    │   │   │       │   │       ├── ResultPersistenceListener.java
    │   │   │       │   │       ├── ResultSaveRetry.java
    │   │   │       │   │       └── TradeRepository.java
    │   │   │       │   ├── room/
    │   │   │       │   │   ├── controller/
    │   │   │       │   │   │   └── RoomController.java
    │   │   │       │   │   ├── dto/
    │   │   │       │   │   │   ├── event/
    │   │   │       │   │   │   │   ├── HostChangedPayload.java
    │   │   │       │   │   │   │   ├── PlayerConnectionPayload.java
    │   │   │       │   │   │   │   ├── PlayerEventPayload.java
    │   │   │       │   │   │   │   └── RoomClosedPayload.java
    │   │   │       │   │   │   ├── request/
    │   │   │       │   │   │   │   └── CreateRoomRequest.java
    │   │   │       │   │   │   └── response/
    │   │   │       │   │   │       ├── CreateRoomResponse.java
    │   │   │       │   │   │       ├── JoinRoomResponse.java
    │   │   │       │   │   │       ├── RoomPreviewResponse.java
    │   │   │       │   │   │       └── RoomSnapshot.java
    │   │   │       │   │   ├── invite/
    │   │   │       │   │   │   ├── InviteCodeGenerator.java
    │   │   │       │   │   │   └── RandomInviteCodeGenerator.java
    │   │   │       │   │   └── service/
    │   │   │       │   │       ├── JoinResult.java
    │   │   │       │   │       ├── Room.java
    │   │   │       │   │       ├── RoomCleaner.java
    │   │   │       │   │       ├── RoomEvents.java
    │   │   │       │   │       ├── RoomPresenceListener.java
    │   │   │       │   │       ├── RoomRegistry.java
    │   │   │       │   │       ├── RoomService.java
    │   │   │       │   │       ├── RoomSnapshotPart.java
    │   │   │       │   │       └── RoomStatus.java
    │   │   │       │   ├── snapshot/
    │   │   │       │   │   ├── controller/
    │   │   │       │   │   │   └── GameStateController.java
    │   │   │       │   │   ├── dto/
    │   │   │       │   │   │   └── response/
    │   │   │       │   │   │       └── GameStateResponse.java
    │   │   │       │   │   └── service/
    │   │   │       │   │       └── GameStateService.java
    │   │   │       │   └── stats/
    │   │   │       │       ├── controller/
    │   │   │       │       │   └── StatsController.java
    │   │   │       │       ├── dto/
    │   │   │       │       │   └── response/
    │   │   │       │       │       ├── HallResponse.java
    │   │   │       │       │       ├── LeaderboardEntry.java
    │   │   │       │       │       ├── MyStatsResponse.java
    │   │   │       │       │       ├── RecentGameEntry.java
    │   │   │       │       │       └── SoloRanks.java
    │   │   │       │       ├── repository/
    │   │   │       │       │   └── StatsQueryRepository.java
    │   │   │       │       └── service/
    │   │   │       │           ├── SoloRankingService.java
    │   │   │       │           └── StatsService.java
    │   │   │       ├── gateway/
    │   │   │       │   ├── dto/
    │   │   │       │   │   ├── event/
    │   │   │       │   │   │   └── EventEnvelope.java
    │   │   │       │   │   └── request/
    │   │   │       │   │       └── ChatMessageRequest.java
    │   │   │       │   ├── handler/
    │   │   │       │   │   └── ChatGatewayController.java
    │   │   │       │   └── transport/
    │   │   │       │       ├── AuthenticatedSocketHandler.java
    │   │   │       │       ├── CookieJwtHandshakeInterceptor.java
    │   │   │       │       ├── ErrorEventSender.java
    │   │   │       │       ├── GatewayDestinations.java
    │   │   │       │       ├── GatewayUser.java
    │   │   │       │       ├── PrincipalHandshakeHandler.java
    │   │   │       │       ├── SessionPresenceTracker.java
    │   │   │       │       ├── StompRoomBroadcaster.java
    │   │   │       │       ├── SubscriptionAuthorizationInterceptor.java
    │   │   │       │       └── WebSocketConfig.java
    │   │   │       ├── global/
    │   │   │       │   ├── config/
    │   │   │       │   │   ├── ClockConfig.java
    │   │   │       │   │   └── SchedulingConfig.java
    │   │   │       │   ├── exception/
    │   │   │       │   │   ├── ApiException.java
    │   │   │       │   │   ├── ErrorCode.java
    │   │   │       │   │   ├── ErrorResponse.java
    │   │   │       │   │   └── GlobalExceptionHandler.java
    │   │   │       │   ├── logging/
    │   │   │       │   │   ├── LoggingFilterConfig.java
    │   │   │       │   │   └── RequestMdcFilter.java
    │   │   │       │   ├── notification/
    │   │   │       │   │   └── RoomNotifications.java
    │   │   │       │   └── web/
    │   │   │       │       └── GameActivityRequest.java
    │   │   │       ├── infrastructure/
    │   │   │       │   └── oauth/
    │   │   │       │       ├── GoogleOAuthClient.java
    │   │   │       │       ├── NaverOAuthClient.java
    │   │   │       │       └── SocialLoginClient.java
    │   │   │       └── If1997BeApplication.java
    │   │   └── db/
    │   │       └── migration/
    │   │           └── V8__current_balance_games.java
    │   └── resources/
    │       ├── data/
    │       │   ├── companies.json
    │       │   ├── news-templates.json
    │       │   └── rumor-templates.json
    │       ├── db/
    │       │   └── migration/
    │       │       ├── V1__create_users.sql
    │       │       ├── V2__create_games.sql
    │       │       ├── V3__create_game_players.sql
    │       │       ├── V4__create_trades.sql
    │       │       ├── V5__widen_users_oauth_id.sql
    │       │       ├── V6__member_accounts.sql
    │       │       ├── V7__align_nickname_keys.sql
    │       │       └── V9__widen_game_player_nickname.sql
    │       ├── application-local.properties
    │       ├── application-proxy.properties
    │       ├── application.properties
    │       └── logback-spring.xml
    └── test/
        ├── java/
        │   └── com/
        │       └── if1997/
        │           ├── architecture/
        │           │   ├── DomainDependencyTest.java
        │           │   └── LayerDependencyTest.java
        │           ├── contract/
        │           │   ├── fake/
        │           │   │   ├── EmptyLedgerView.java
        │           │   │   ├── FixedGameScriptGenerator.java
        │           │   │   ├── FixedGuestPrincipalProvider.java
        │           │   │   ├── FixedMarketView.java
        │           │   │   ├── FixedRoomContext.java
        │           │   │   ├── FixedRoomContextTest.java
        │           │   │   ├── RecordingRoomBroadcaster.java
        │           │   │   ├── SampleGameResults.java
        │           │   │   └── ZeroRoomSequence.java
        │           │   └── model/
        │           │       ├── GameScriptTest.java
        │           │       └── SeatTest.java
        │           ├── domain/
        │           │   ├── auth/
        │           │   │   ├── security/
        │           │   │   │   ├── AuthCookieRenewalFilterTest.java
        │           │   │   │   ├── JwtServiceTest.java
        │           │   │   │   └── MemberOperationGuardIntegrationTest.java
        │           │   │   ├── service/
        │           │   │   │   ├── LoginFlowsTest.java
        │           │   │   │   ├── LoginRateLimiterTest.java
        │           │   │   │   └── SocialLoginTest.java
        │           │   │   ├── AuthSecurityTest.java
        │           │   │   └── ProxyLoginRateLimitTest.java
        │           │   ├── chat/
        │           │   │   └── service/
        │           │   │       └── ChatServiceTest.java
        │           │   ├── content/
        │           │   │   └── ContentServiceTest.java
        │           │   ├── engine/
        │           │   │   ├── FakeScenarioValidators.java
        │           │   │   ├── ScenarioConfigTest.java
        │           │   │   ├── ScenarioValidatorTest.java
        │           │   │   └── StockPriceEngineTest.java
        │           │   ├── game/
        │           │   │   ├── config/
        │           │   │   │   └── GameLoopPropertiesTest.java
        │           │   │   ├── controller/
        │           │   │   │   └── GameControllerTest.java
        │           │   │   ├── service/
        │           │   │   │   ├── GameLoopConcurrencyTest.java
        │           │   │   │   ├── GameLoopFixture.java
        │           │   │   │   ├── GameLoopPresenceListenerTest.java
        │           │   │   │   ├── GameLoopResultPersistenceTest.java
        │           │   │   │   ├── GameLoopServiceOrderTest.java
        │           │   │   │   ├── GameLoopServicePresenceTest.java
        │           │   │   │   ├── GameLoopServiceSnapshotTest.java
        │           │   │   │   ├── GameLoopServiceTest.java
        │           │   │   │   ├── ManualGameTimer.java
        │           │   │   │   ├── MutableClock.java
        │           │   │   │   ├── PlayerActivityQueryTest.java
        │           │   │   │   ├── QueuedResultGame.java
        │           │   │   │   ├── RecordingPhaseListener.java
        │           │   │   │   ├── SnapshotStateIntegrationTest.java
        │           │   │   │   └── SoloSpeedTest.java
        │           │   │   └── timer/
        │           │   │       └── ExecutorGameTimerTest.java
        │           │   ├── ledger/
        │           │   │   ├── controller/
        │           │   │   │   └── OrderControllerTest.java
        │           │   │   └── service/
        │           │   │       ├── LedgerPhaseListenerTest.java
        │           │   │       ├── StubMarketView.java
        │           │   │       └── TestRoom.java
        │           │   ├── market/
        │           │   │   ├── controller/
        │           │   │   │   └── CompanyControllerTest.java
        │           │   │   └── service/
        │           │   │       ├── CompanyServiceTest.java
        │           │   │       ├── MarketPhaseListenerSnapshotTest.java
        │           │   │       └── MarketPhaseListenerTest.java
        │           │   ├── member/
        │           │   │   ├── lock/
        │           │   │   │   └── MemberLocksTest.java
        │           │   │   ├── policy/
        │           │   │   │   └── NicknamePolicyTest.java
        │           │   │   ├── service/
        │           │   │   │   └── AccountChangeTest.java
        │           │   │   ├── AccountManagementTest.java
        │           │   │   └── MemberMigrationTest.java
        │           │   ├── ranking/
        │           │   │   ├── controller/
        │           │   │   │   └── ResultControllerTest.java
        │           │   │   └── service/
        │           │   │       ├── AssetCalculatorTest.java
        │           │   │       ├── RankingCalculatorTest.java
        │           │   │       ├── RankingServiceTest.java
        │           │   │       └── TestRoom.java
        │           │   ├── result/
        │           │   │   └── persistence/
        │           │   │       ├── JpaGameRecordWriterTest.java
        │           │   │       ├── MutableClock.java
        │           │   │       ├── PendingGameResultsTest.java
        │           │   │       ├── RecordingGameRecordWriter.java
        │           │   │       ├── ResultPersistenceExecutorConfigTest.java
        │           │   │       ├── ResultPersistenceListenerTest.java
        │           │   │       ├── StubGameResultView.java
        │           │   │       ├── StubLedgerView.java
        │           │   │       ├── StubMarketView.java
        │           │   │       └── TestRoom.java
        │           │   ├── room/
        │           │   │   ├── controller/
        │           │   │   │   └── RoomControllerTest.java
        │           │   │   ├── invite/
        │           │   │   │   └── RandomInviteCodeGeneratorTest.java
        │           │   │   └── service/
        │           │   │       ├── ClosedRoomSubscriptionTest.java
        │           │   │       ├── RoomCleanupTest.java
        │           │   │       ├── RoomLockTest.java
        │           │   │       ├── RoomPresenceListenerTest.java
        │           │   │       ├── RoomRegistryTest.java
        │           │   │       ├── RoomServiceTest.java
        │           │   │       ├── RoomSnapshotPartTest.java
        │           │   │       └── RoomTest.java
        │           │   ├── snapshot/
        │           │   │   ├── controller/
        │           │   │   │   └── GameStateControllerTest.java
        │           │   │   └── service/
        │           │   │       └── GameStateServiceTest.java
        │           │   └── stats/
        │           │       └── service/
        │           │           ├── SavedGames.java
        │           │           ├── StatsApiTest.java
        │           │           ├── StatsMigrationTest.java
        │           │           └── StatsServiceTest.java
        │           ├── gateway/
        │           │   ├── handler/
        │           │   │   └── ChatGatewayControllerTest.java
        │           │   ├── transport/
        │           │   │   ├── RecordingBroadcasterConfig.java
        │           │   │   ├── SendDestinationRestrictionTest.java
        │           │   │   ├── SessionPresenceTrackerTest.java
        │           │   │   ├── StompRoomBroadcasterDeliveryTest.java
        │           │   │   ├── StompRoomBroadcasterTest.java
        │           │   │   └── SubscriptionAuthorizationInterceptorTest.java
        │           │   ├── EventEnvelopeJsonTest.java
        │           │   ├── WebSocketChatTest.java
        │           │   ├── WebSocketForgeryTest.java
        │           │   ├── WebSocketHandshakeTest.java
        │           │   ├── WebSocketHeartbeatTest.java
        │           │   ├── WebSocketPlayerConnectionTest.java
        │           │   ├── WebSocketPresenceTest.java
        │           │   └── WebSocketSubscribeTest.java
        │           ├── global/
        │           │   └── notification/
        │           │       └── RoomNotificationsTest.java
        │           ├── infrastructure/
        │           │   └── oauth/
        │           │       ├── GoogleOAuthClientTest.java
        │           │       └── NaverOAuthClientTest.java
        │           ├── DefaultWiringTest.java
        │           └── If1997BeApplicationTests.java
        └── resources/
            ├── application-test.properties
            ├── companies-blank-code.json
            ├── companies-blank-name.json
            ├── companies-duplicate-code.json
            ├── companies-duplicate-sector.json
            ├── companies-malformed.json
            ├── companies-wrong-count.json
            ├── news-templates-duplicate-id.json
            ├── news-templates-malformed.json
            ├── news-templates-missing-combo.json
            ├── news-templates-unknown-company.json
            ├── news-templates-unknown-sector.json
            ├── rumor-templates-duplicate-id.json
            ├── rumor-templates-malformed.json
            ├── rumor-templates-missing-combo.json
            └── rumor-templates-unknown-company.json
```
