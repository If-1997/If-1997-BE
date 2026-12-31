## 개요

혼자 또는 2~10명이 10턴을 진행합니다. 서버가 가격·잔고·시간을 계산하고 진행 중인 방은 서버 메모리에 둡니다. PostgreSQL에는 회원, 종료한 게임, 참가자 기록과 거래를 저장합니다.

아래 우선순위는 초기 개발 순서를 나타냅니다. [게임 규칙](./PROJECT_INTENT.md)과 [FE 화면 명세](https://github.com/If-1997/If-1997-FE/blob/develop/docs/PRD.md)를 함께 확인합니다.

| 우선순위 | 범위 | 기획서 근거 |
| --- | --- | --- |
| P0 | 방 만들기·초대·입장, 턴 진행과 준비 완료, 매매, 주가 엔진과 주봉 차트, 올해의 뉴스, 비밀 소문, 채팅, 순위와 결과 | 꼭 만들 기능 1 |
| P1 | 네이버·구글 로그인과 손님, 내 기록, 순위표 | 꼭 만들 기능 2 |
| P2 | 돌발 사건과 긴급 매도, 재접속 | 초기 선택 범위. 현재 구현 범위는 아래 전제 참고 |
| 제외 | 자동 매칭, 대출·부동산·경영, 모바일 화면 | 이번에는 만들지 않을 기능 |

전제

- 서버는 1대만 띄웁니다. 방 상태가 메모리에 있으므로, 서버를 재시작하면 진행 중인 게임은 사라집니다.
- 긴급 매도와 재접속을 지원합니다. 남은 매도 횟수는 장부에서 관리하고, 다시 접속한 참가자는 자기 자리로 돌아와 이미 공개된 주봉과 본인의 장부를 복구합니다. 돌발 급등·급락은 주가에 반영되며 별도 알림과 뉴스 힌트는 제공하지 않습니다.
- 기본 단계 시간은 `application.properties`, 초기 자산과 턴·주차는 `GameRules`, 수수료는 `TradeSettlement`, 결과 기준은 `RankingCalculator`에서 관리합니다.
- 함께 하기 방은 회원이 만들고 회원·손님이 초대 코드로 입장합니다. 혼자 하기는 손님도 시작할 수 있습니다.

## 모듈과 기능 명세

초기 개발 때 정한 16개 모듈과 담당 번호를 기능 추적용으로 유지합니다. 상대 모듈의 인터페이스를 대체하면 독립적으로 개발하고 테스트할 수 있도록 나눈 단위입니다. 기능 ID는 `F<모듈 번호>-<순번>`이며 P0~P2는 개발 순서입니다. 현재 패키지 구성은 [아키텍처](./ARCHITECTURE.md)를 따릅니다. 아래 게임 REST 경로의 공통 접두사는 `/api`입니다.

| # | 모듈 | 맡는 것 | 필요한 다른 모듈 (가짜로 대체) | 포트폴리오 키워드 | 우선순위 | 담당 |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | 인증 | 손님 토큰, 소셜 OAuth, JWT 발급·검증, Spring Security 설정, users 테이블 | 없음 | OAuth 2.0, JWT, Spring Security | P0 (손님), P1 (소셜 로그인) | 1 |
| 2 | WebSocket 게이트웨이 | STOMP 설정, 핸드셰이크 인증, 구독 권한 검사, `RoomBroadcaster`, seq 부여, 하트비트 | 인증의 Principal 형식 | WebSocket, STOMP, 메시지 순서 보장 | P0 | 1 |
| 3 | 방·대기실 | 방 생성, 초대 코드, 입장(방별 정원 제한 경쟁), 퇴장, 방장 이어받기, 방 정리, 방 락 | 게이트웨이 (`RoomBroadcaster`) | 동시성 제어, 인메모리 상태 관리 | P0 | 2 |
| 4 | 게임 루프 | 턴 상태 머신, 서버 타이머, 준비 완료, phaseVersion, `PhaseListener` 호출 | 방 (`RoomContext`), 리스너 | 상태 머신, 스케줄러, 경쟁 조건 해결 | P0 | 2 |
| 5 | 주가 엔진 | seed로 GameScript 생성, 시나리오 추첨, 검증과 다시 뽑기, 부도 판정 | 없음 (순수 Java) | 결정적 시뮬레이션, 도메인 모델링 | P0 | 3 |
| 6 | 시장 공개 | 회사 정보, 뉴스·소문 배포, 주봉 스트리밍, 부도 알림, `MarketView`, 결과 공개 | 엔진 출력, 게임 루프 (`PhaseListener`) | 이벤트 기반 설계, 정보 노출 제어 | P0 | 3 |
| 7 | 콘텐츠 데이터 | 뉴스·소문 템플릿 형식 정의, AI로 만든 문구를 JSON으로 저장, 시작 시 로딩과 누락 검사 | 없음 | 정적 데이터 관리, 시작 시점 검증 | P0 | 3 |
| 8 | 주문·포트폴리오 | 매수·매도 체결, 수수료, 멱등 주문, 최대 수량, 긴급 매도 | 시장 (`MarketView`), 방 락 (`withLock`) | 정합성, 멱등성, 원자적 처리 | P0, 긴급 매도 P2 | 1 |
| 9 | 순위·결과 | 자산 평가, 턴별 순위, 생존 판정, 결과 API | 포트폴리오 (`LedgerView`), 가격 | 도메인 로직, 테스트 설계 | P0 | 2 |
| 10a | 결과 저장 | 게임이 끝날 때 games·game\_players·trades를 한 트랜잭션으로 저장, 중단된 게임 처리 | 결과 데이터 (`GameResult`) | 트랜잭션, JPA | P1 | 3 |
| 10b | 기록 조회·순위표 | 내 기록, 모드별 순위표, 인덱스와 실행 계획 | 테이블 스키마 (단계 0에서 고정) | 쿼리 최적화, 인덱스 설계 | P1 | 2 |
| 11 | 채팅 | 메시지 길이 검사, 전송 속도 제한, 최근 50개 버퍼 | 게이트웨이 | Rate Limiting | P0 | 2 |
| 12 | 스냅샷·재접속 | `/state` 조립, 끊김·복귀 처리, 놓친 이벤트 복구 | 각 모듈의 snapshot 인터페이스 | 장애 복구, 상태 동기화 | P0 (새로고침), P2 (재접속) | 3 |
| 14 | 배포·CI/CD | Dockerfile, Docker Compose, GitHub Actions, EC2, Nginx WebSocket 프록시, HTTPS | 없음 | Docker, CI/CD, AWS, Nginx | P0 | 2 |
| 15 | 모니터링·로깅 | Actuator, Prometheus, Grafana 대시보드, 구조화 로그, 게임 지표 | 없음 | 관측 가능성, Prometheus, Grafana | P1 | 3 |
| 16 | 부하 테스트 | k6 시나리오, 가짜 플레이어 봇, 결과 리포트, 병목 분석과 개선 | API 명세 | 성능 테스트, 병목 분석 | P1 | 1 |

### 연결과 진행 (1, 2, 3, 4, 11, 12)

사람이 들어와 방에 모이고, 같은 순간에 같은 단계를 보게 만드는 모듈들입니다. 방 락은 3이, 단계 전환은 4가 가지고, 다른 모듈은 인터페이스로만 다가갑니다.

| ID | 모듈 | 기능 | 우선순위 | 완료 기준 |
| --- | --- | --- | --- | --- |
| F1-1 | 1 인증 | 손님으로 시작 | P0 | 닉네임만 넣으면 쿠키가 발급되고, 새로고침해도 같은 손님으로 남음 |
| F1-2 | 1 인증 | 네이버·구글 로그인 | P1 | 처음 로그인하면 회원이 생기고, 다시 로그인하면 같은 회원으로 들어옴 |
| F1-3 | 1 인증 | 권한 검사 | P1 | 손님은 같이 하기 방 만들기와 회원 기록 API를 쓸 수 없음 (LOGIN\_REQUIRED) |
| F2-1 | 2 게이트웨이 | 연결과 인증 | P0 | 쿠키의 JWT로 핸드셰이크하고, 다른 방의 토픽은 구독할 수 없음 |
| F2-2 | 2 게이트웨이 | 이벤트 전송과 seq | P0 | 방 공개 순번과 자리별 소문·자산 순번을 따로 셈. 채팅 오류는 항상 seq=0 |
| F2-3 | 2 게이트웨이 | 하트비트와 끊김 감지 | P0 | 10초 하트비트. 세션이 끊기면 12에 알림 |
| F3-1 | 3 방·대기실 | 방 만들기와 초대 링크 | P0 | 방을 만들면 6자리 초대 코드가 나옴. 코드는 영문 대문자와 숫자로, 헷갈리는 문자(0, O, 1, I, L)를 빼고 만듦. 링크는 FE가 초대 코드로 만듦 |
| F3-2 | 3 방·대기실 | 입장과 퇴장 | P0 | 방장 포함 2~10명으로 정원을 선택. 동시 입장도 정원을 넘지 않고, 2초 안에 모두의 화면에 보임 |
| F3-3 | 3 방·대기실 | 방장 이어받기 | P0 | 대기실에서 방장이 나가면 가장 먼저 들어온 사람이 방장이 됨 |
| F3-4 | 3 방·대기실 | 방 정리 | P0 | 대기실에서 모두 퇴장하면 닫고, 혼자 하기는 24시간 동안 입력이 없거나 플레이어가 포기하면 정리됨 |
| F3-5 | 3 방·대기실 | 방 락 제공 | P0 | `withLock` 안의 작업은 같은 방에서 한 번에 하나만 실행됨 |
| F4-1 | 4 게임 루프 | 게임 시작 | P0 | 방장만 누를 수 있고, 같이 하기는 2명 이상 전원 준비 후, 혼자 하기는 바로 시작 |
| F4-2 | 4 게임 루프 | 턴 진행 | P0 | 함께 하기는 10턴 × (읽기 15초, 사고팔기 최대 50초, 지켜보기 25초)가 모든 화면에서 1초 이내 차이로 진행됨. 혼자 하기는 뉴스 공개 직후 매매를 시작하고 지켜보기는 배속에 따라 25초 또는 12.5초 |
| F4-3 | 4 게임 루프 | 준비 완료 | P0 | 접속 중인 사람이 모두 누르면 사고팔기가 바로 끝남. 타이머와 동시에 와도 턴이 한 번만 넘어감 |
| F4-4 | 4 게임 루프 | 단계 알림 | P0 | 단계가 바뀔 때 `PhaseListener`를 정해진 순서(6 → 8 → 9 → 10a)로 부름 |
| F11-1 | 11 채팅 | 채팅 | P0 | 같이 하기에서 200자까지, 초당 2개까지 보냄. 혼자 하기에는 없음 |
| F12-1 | 12 스냅샷·재접속 | 새로고침 복구 | P0 | 게임 도중 새로고침해도 같은 화면으로 돌아옴 |
| F12-2 | 12 스냅샷·재접속 | 끊김 표시와 재접속 | P2 | 끊겨도 게임은 계속되고, 다시 들어오면 자기 자리에서 이어서 함 |

| 종류 | 요청 | 권한 | 하는 일 | 모듈 |
| --- | --- | --- | --- | --- |
| REST | POST /auth/guest | 누구나 | 손님 토큰 발급. body: nickname | 1 |
| REST | GET /auth/{provider}/login | 누구나 | remember(기본 false), returnTo(기본 /enter). 해당 공급자 인가 페이지로 이동 | 1 |
| REST | GET /auth/{provider}/callback?code=&state= | 누구나 | 일회용 state 검증 후 기존 회원은 로그인, 신규 회원은 가입 화면으로 이동 | 1 |
| REST | POST /auth/{provider}/signup | 최초 가입자 | 5분 이내 발급된 가입 대기 쿠키와 폼 필드 nickname으로 가입 완료 후 로그인 | 1 |
| REST | GET /auth/nickname?nickname= | 누구나 | available 반환. 저장할 때도 유일성 확인 | 1 |
| REST | GET /me/account | 회원 | nickname, nicknameChangeAllowedAt, providers | 1 |
| REST | PATCH /me/nickname | 회원 | JSON nickname. 성공 시 새 회원 정보와 갱신 쿠키 | 1 |
| REST | POST /auth/{provider}/link 또는 /unlink | 회원 | 반대편 로그인 수단 재인증으로 시작. 요청은 JSON {}, 응답은 authorizationUrl | 1 |
| REST | GET /auth/account/pending | 회원 | 두 계정 인증 결과 확인. 작업 종류, 대상 공급자와 닉네임, 일회용 확인값 | 1 |
| REST | POST /auth/account/confirm | 회원 | JSON confirmation, operation. 검증한 작업만 확정 | 1 |
| REST | POST /auth/logout | 회원, 손님 | 이 로그인 세션의 JWT 일괄 무효화, 소켓 종료, 쿠키 삭제 | 1 |
| REST | GET /me | 회원, 손님 | 내 정보(type, id, nickname)와 모드별 single, multi. 각각 미배정이면 null, 배정되면 {roomId, gameId, mode}. 대기실이면 gameId만 null. 호환용 최상위 roomId, gameId, mode는 multi 우선, 없으면 single, 둘 다 없으면 모두 null | 1 |
| REST | POST /rooms | MULTI는 회원 | 손님의 MULTI 생성은 이미 방에 있어도 403 LOGIN_REQUIRED, 회원의 같은 모드 중복 생성은 409 ALREADY_IN_ROOM. 방 생성. body: mode, maxPlayers(MULTI 필수). 응답: roomId, inviteCode | 3 |
| REST | GET /rooms/by-code/{inviteCode} | 누구나 | 초대 링크 미리보기. 응답: hostNickname, playerCount, maxPlayers, status | 3 |
| REST | GET /rooms/{roomId} | 방 참가자 | 로비 새로고침 복구. 응답: participants\[{seat, nickname, connected, guest, ready, readyRequestId}\], hostSeat, maxPlayers, status, mode, inviteCode(혼자 하기면 null). 모르는 방이면 ROOM\_NOT\_FOUND, 참가자가 아니면 NOT\_IN\_ROOM | 3 |
| REST | POST /rooms/by-code/{inviteCode}/join | 회원, 손님 | 자리 배정. 응답: roomId, seat. 이미 이 방에 있으면 그 자리를 그대로 돌려주고 PLAYER\_JOINED는 다시 보내지 않음 | 3 |
| REST | POST /rooms/{roomId}/leave | 방 참가자 | 나가기. 응답: 204 No Content. 대기실에서만 자리를 비우고, 게임 중에는 자리를 그대로 둠 | 3 |
| REST | POST /rooms/{roomId}/abandon | 방 참가자 | 혼자 하기 방 포기. 응답: 204 No Content. 대기실이든 게임 중이든 방을 정리하고 ROOM\_CLOSED(reason=ABANDONED)를 보냄. 그 판은 기록하지 않음. 같이 하기 방이면 INVALID\_REQUEST. 끝난 방이면 아무것도 바꾸지 않고 204 | 3 |
| REST | POST /rooms/{roomId}/capacity | 방장 | 대기실 정원 변경. maxPlayers, 성공 204 | 3 |
| REST | POST /rooms/{roomId}/ready | 방 참가자 | 대기실 준비 변경. requestId, ready, 성공 204 | 3 |
| WS 받기 | LOBBY_CHANGED | 방 전체 | 정원·준비 상태 변경 시 방 재조회 | 3 |
| REST | POST /rooms/{roomId}/start | 방장 | 게임 시작. 응답: gameId | 4 |
| REST | POST /games/{gameId}/ready | 참가자 | body: requestId, turn, ready(true, false). 응답: 204 No Content. 같은 자리의 같은 requestId는 한 번만 반영하고 다시 와도 204. 사고팔기가 아니거나 turn이 지금 턴이 아니면 PHASE\_CLOSED | 4 |
| REST | POST /games/{gameId}/speed | 혼자 하기 참가자 | requestId(1~64자), speed(정수 1 또는 2). 성공 204. 동일 판의 같은 requestId는 한 번만 처리 | 4 |
| REST | GET /games/{gameId}/state | 참가자 | 각 모듈의 스냅샷. loop에 speed(기본 1), phaseEndsAt 포함 | 12 |
| WS 받기 | SPEED_CHANGED | 혼자 하기 참가자 | 실제 배속이 바뀔 때 speed와 phaseEndsAt(밀리초, 매매 중 null) 전송 | 4 |
| WS | CONNECT /ws | 회원, 손님 | STOMP 연결 | 2 |
| WS 받기 | ERROR | 나 | code, message | 2 |
| WS 받기 | PLAYER\_JOINED, PLAYER\_LEFT | 방 전체 | seat, nickname | 3 |
| WS 받기 | HOST\_CHANGED | 방 전체 | hostSeat | 3 |
| WS 받기 | ROOM\_CLOSED | 방 전체 | reason (IDLE: 혼자 하기 24시간 방치로 정리됨, ABANDONED: 혼자 하기를 플레이어가 포기해 정리됨, PLAYBACK_FAILED: 주차 처리 재시도 소진으로 중단됨) | 3 |
| WS 받기 | GAME\_STARTED | 방 전체 | gameId, seats\[{seat, nickname}\] | 4 |
| WS 받기 | PHASE\_CHANGED | 방 전체 | turn, phase, endsAt (혼자 하기의 TRADING은 시간 제한이 없어 null) | 4 |
| WS 받기 | READY\_UPDATED | 방 전체 | readySeats | 4 |
| WS 보내기 | /app/rooms/{roomId}/chat | 방 참가자 | body: text. 같이 하기의 대기실과 게임 중에만 보낼 수 있고, 혼자 하기는 INVALID\_REQUEST, 이미 정리된 멀티 방은 ROOM\_NOT\_FOUND | 11 |
| WS 받기 | CHAT | 방 전체 | seat, nickname, text, sentAt | 11 |
| WS 받기 | PLAYER\_CONNECTION | 방 전체 | seat, connected | 12 |

### 시장 (5, 6, 7)

방마다 다른 경제를 만들고, 그 경제를 뉴스·소문·주봉으로 조금씩 드러내는 모듈들입니다. 엔진(5)은 순수 Java라 서버 없이 단위 테스트로 바로 확인할 수 있습니다. 문구(7)는 실행 중에 AI를 부르지 않고, 개발할 때 AI로 만들어 JSON으로 저장해 둡니다. 주가 식과 생성 순서는 아래 "주가 엔진" 절에 있습니다.

| ID | 모듈 | 기능 | 우선순위 | 완료 기준 |
| --- | --- | --- | --- | --- |
| F5-1 | 5 주가 엔진 | 시나리오 추첨 | P0 | 위기 세기 × 회복 시기 × 뜨는 업종 18가지 중 하나가 뽑힘 |
| F5-2 | 5 주가 엔진 | 10년 주가 생성 | P0 | 회사마다 주봉 520개. 같은 엔진 버전·설정에서 시드와 참가 인원이 같으면 동일한 결과 |
| F5-3 | 5 주가 엔진 | 검증과 다시 뽑기 | P0 | 회복기 보장, 부도 최대 2개 등 규칙을 어기면 seed + 1로 다시 만듦. 최초 생성 포함 최대 100회 |
| F5-4 | 5 주가 엔진 | 부도 판정 | P0 | 종가가 기준선 이하가 된 주부터 0원으로 고정 |
| F6-1 | 6 시장 공개 | 회사 정보 | P0 | 9개 회사의 업종, 빚, 수출 비중이 화면에 보임 |
| F6-2 | 6 시장 공개 | 올해의 뉴스 | P0 | 읽기 단계가 시작하면 3개가 모두에게 감. 그 해 실제 흐름과 방향이 맞음 |
| F6-3 | 6 시장 공개 | 비밀 소문 | P0 | 자리마다 1개가 그 사람에게만 감. 진짜 여부는 보내지 않음 |
| F6-4 | 6 시장 공개 | 주봉 공개 | P0 | 지켜보기 동안 52개가 차례로 오고, 아직 안 온 주봉은 어떤 응답에도 없음 |
| F6-5 | 6 시장 공개 | 부도 알림 | P0 | 부도된 주가 공개되는 순간 모두에게 알려짐 |
| F6-6 | 6 시장 공개 | 결과 공개 | P0 | 게임이 끝난 뒤에만 시나리오와 소문 진위를 돌려줌 |
| F6-7 | 6 시장 공개 | 돌발 사건 | P2 | 주봉에 급등·급락 반영. 사건 알림과 그 해 뉴스의 힌트(가끔 빗나감)는 미구현 |
| F7-1 | 7 콘텐츠 데이터 | 템플릿 형식 | P0 | 대상(시장, 업종, 회사), 방향, 세기, 문구로 이뤄진 형식이 엔진의 사건 형식과 맞음 |
| F7-2 | 7 콘텐츠 데이터 | 문구 저장 | P0 | AI로 만든 뉴스·소문 문구가 JSON 파일로 레포에 있음 |
| F7-3 | 7 콘텐츠 데이터 | 시작 시 검사 | P0 | 조합마다 문구가 최소 N개가 없으면 서버가 시작하지 않고 빠진 조합을 알려줌 |

| 종류 | 요청 | 대상 | 하는 일 | 모듈 |
| --- | --- | --- | --- | --- |
| REST | GET /companies | 누구나 | 회사 9개의 code, name, sector, debtLevel, exportLevel | 6 |
| WS 받기 | NEWS\_PUBLISHED | 방 전체 | turn, news(기사 3건), startPrices(회사별 턴 시작 가격) | 6 |
| WS 받기 | RUMOR\_RECEIVED | 나 | turn, text | 6 |
| WS 받기 | CANDLE | 방 전체 | turn, week, 회사별 open, high, low, close | 6 |
| WS 받기 | COMPANY\_DEFAULTED | 방 전체 | companyCode, turn, week | 6 |

초기 설계의 `SUDDEN_EVENT`(방 전체에 turn, week, headline 전달)는 구현하지 않았으므로 클라이언트는 이 이벤트를 기다리지 않습니다.

### 거래와 기록 (8, 9, 10a, 10b)

돈이 움직이고 그 결과가 남는 모듈들입니다. 돈과 가격은 모두 `long`(원)이고, 수수료는 `ceil(가격 × 수량 × 0.001)`을 정수 연산으로 구합니다. 10a는 쓰기만, 10b는 읽기만 맡아서, 테이블 스키마만 먼저 정하면 둘은 서로 기다리지 않습니다.

| ID | 모듈 | 기능 | 우선순위 | 완료 기준 |
| --- | --- | --- | --- | --- |
| F8-1 | 8 주문·포트폴리오 | 사기 | P0 | 사고팔기 단계에서만, 1주 단위로, 가격 × 수량 + 수수료가 현금 이하일 때 체결됨 |
| F8-2 | 8 주문·포트폴리오 | 팔기 | P0 | 가진 주식 수 이하일 때 체결되고, 가격 × 수량 − 수수료가 현금에 더해짐 |
| F8-3 | 8 주문·포트폴리오 | 멱등 주문 | P0 | 같은 `clientOrderId`가 두 번 와도 한 번만 체결되고 같은 응답을 돌려줌 |
| F8-4 | 8 주문·포트폴리오 | 최대 수량 | P0 | "최대" 버튼이 수수료를 포함한 값을 보여주고, 그대로 주문하면 실패하지 않음 |
| F8-5 | 8 주문·포트폴리오 | 내 포트폴리오 | P0 | 현금, 회사별 보유 수량, 평가 금액, 총자산이 보임 |
| F8-6 | 8 주문·포트폴리오 | 긴급 매도 | P2 | 지켜보기 도중 한 회사 보유분을 전부 공개된 마지막 주봉 종가로 팔고, 한 판에 3번까지 |
| F9-1 | 9 순위·결과 | 자산 평가와 순위 | P0 | 지켜보기가 끝날 때마다 현금 + 보유 주식 × 그 해 종가로 순위를 매김. 같은 자산은 공동 순위 |
| F9-2 | 9 순위·결과 | 최종 결과 | P0 | 10턴 뒤 순위와 생존(3,000만 원 이상), 겨우 버팀(1,000만 원 이상 3,000만 원 미만), 파산(1,000만 원 미만)이 보이고, 6의 결과 공개를 함께 보여줌 |
| F10a-1 | 10a 결과 저장 | 결과 저장 | P1 | 게임이 끝나면 games, game\_players, trades가 한 트랜잭션으로 저장됨. 중간에 실패하면 아무것도 남지 않음 |
| F10a-2 | 10a 결과 저장 | 중단된 게임 | P1 | 멀티 주차 처리 재시도 소진 시 games에만 ABORTED 저장. 접속 종료만으로는 중단하지 않으며 혼자 하기 중단은 저장하지 않음 |
| F10b-1 | 10b 기록 조회·순위표 | 내 기록 | P1 | 모드별 현 밸런스 완료 기록을 최신순으로 조회하고 전체 통계를 함께 표시 |
| F10b-2 | 10b 기록 조회·순위표 | 순위표 | P1 | 같이 하기와 혼자 하기 각각, 회원별 최고 자산 상위 50명. 실행 계획에서 인덱스를 탐 |

| 종류 | 요청 | 권한 | 하는 일 | 모듈 |
| --- | --- | --- | --- | --- |
| REST | POST /games/{gameId}/orders | 참가자 | body: clientOrderId, companyCode, side, quantity(1~2,147,483,647주). 응답: turn, price, fee, portfolio(cash, holdings, emergencySellsLeft) | 8 |
| REST | GET /games/{gameId}/portfolio | 참가자 | 내 현금, 보유 주식, 평가 금액, 총자산, 긴급 매도 남은 횟수 | 8 |
| WS 받기 | PORTFOLIO_UPDATED | 본인 자리 | 매 주봉 공개 직후 turn, week, valuation, totalAsset. GET portfolio와 state.ledger도 마지막으로 공개된 주의 종가 기준 | 8 |
| REST | POST /games/{gameId}/emergency-sell | 참가자 | body: clientOrderId, companyCode. 응답은 일반 주문과 같은 구조 | 8 |
| REST | GET /games/{gameId}/result | 참가자 | 최종 순위, outcome, 시나리오, 소문 진위. 응답: gameId, rankings\[{seat, nickname, asset, rank, outcome}\], scenario{crisis, recovery, boomSector}, rumors\[{turn, seat, companyCode, direction, genuine}\](요청한 사람이 받은 소문만. 다른 사람의 소문은 끝난 뒤에도 공개하지 않음). 10턴을 끝까지 마친 게임만 결과가 있고, 없거나 진행 중이거나 중단됐거나 보관 기한이 만료됐으면 GAME\_NOT\_FOUND, 참가자가 아니면 NOT\_IN\_GAME | 9 |
| WS 받기 | RANKING\_UPDATED | 방 전체 | turn, rankings\[{seat, nickname, asset, rank}\]. 매 턴 지켜보기의 52번째 주에서 그 해 종가로 계산 | 9 |
| WS 받기 | GAME\_FINISHED | 방 전체 | gameId (자세한 결과는 /result로) | 9 |
| REST | GET /me/stats?mode=&page=0&size=5 | 회원 | mode, page, size, totalPages, plays, bestAsset, averageReturn, wins, winRate, records | 10b |
| REST | GET /leaderboard?mode=&limit=50 | 누구나 | 응답: \[{rank, nickname, bestAsset, achievedAt}\]. rank는 1부터 차례로 매기고 공동 순위는 없음. nickname은 회원의 현재 이름, achievedAt은 그 판이 끝난 시각(epoch 밀리초). limit은 1\~50이고 없으면 50. 기록이 없으면 빈 배열. mode가 없거나 SINGLE·MULTI가 아니거나, limit이 1\~50의 정수가 아니면 INVALID\_REQUEST | 10b |

내 기록과 순위표는 각 DB에 V8을 처음 적용한 시각 이후 시작한 완료 판만 조회합니다. `current_balance_games` 뷰에 이 시각을 UTC로 고정합니다. 이전 경기와 거래, 계정은 보존하고 재시작 시 집계 기준은 유지합니다.

순위표 쿼리는 회원마다 최고 자산 한 판만 남깁니다. 같은 금액이면 먼저 달성한 사람이 위이고, 금액과 시각이 모두 같으면 user\_id가 작은 사람이 위입니다(부를 때마다 순서가 같게 하려는 것).

```sql
WITH candidates AS (
    SELECT gp.user_id, gp.nickname, gp.final_asset, g.finished_at
    FROM game_players gp JOIN current_balance_games g ON g.id = gp.game_id
    WHERE gp.mode = :mode AND gp.user_id IS NOT NULL
      AND NOT EXISTS (
          SELECT 1 FROM game_players better JOIN current_balance_games bg ON bg.id = better.game_id
          WHERE better.user_id = gp.user_id AND better.mode = gp.mode
            AND (better.final_asset > gp.final_asset
                 OR (better.final_asset = gp.final_asset AND bg.finished_at < g.finished_at)
                 OR (better.final_asset = gp.final_asset AND bg.finished_at = g.finished_at
                     AND better.id < gp.id)))
    ORDER BY gp.final_asset DESC, g.finished_at ASC, gp.user_id ASC
    LIMIT :candidateLimit
), ranked AS (
    SELECT c.*, COALESCE(a.merged_into, c.user_id) AS member_id, ROW_NUMBER() OVER (
        PARTITION BY COALESCE(a.merged_into, c.user_id) ORDER BY c.final_asset DESC, c.finished_at, c.user_id
    ) AS position_in_account FROM candidates c LEFT JOIN users a ON a.id = c.user_id
)
SELECT COALESCE(u.nickname, r.nickname) AS nickname, r.final_asset, r.finished_at
FROM ranked r LEFT JOIN users u ON u.id = r.member_id
WHERE r.position_in_account = 1
ORDER BY r.final_asset DESC, r.finished_at, r.user_id
LIMIT :limit;
```

통합된 원래 회원 한 명당 후보가 최대 한 줄 빠진다. 같은 조회 시점에 candidateLimit을 limit + 통합된 원래 회원 수로 잡고, 원래 회원별 최고 기록을 인덱스 순서로 먼저 추린 뒤 대표 회원별로 한 줄만 남긴다. 금액과 종료 시각이 같을 때 정렬 기준은 경기 당시 회원 번호다. 회원 행이 없는 과거 기록은 그 판에서 쓴 이름을 표시한다.

### 함께 하기 정원과 대기실 준비 (F3-2, F4-1)

- `POST /api/rooms`에서 MULTI 회원은 `{mode:"MULTI", maxPlayers:5}`처럼 방장 포함 2~10명 중 정수 정원을 반드시 선택합니다. 기본값은 없습니다. SINGLE은 기존대로 mode만 보내며 정원은 1명입니다.
- `POST /api/rooms/{roomId}/capacity`에 `{maxPlayers:6}`을 보냅니다. 함께 하기 대기실의 방장만 현재 인원 이상으로 변경할 수 있습니다. 정원을 줄여도 좌석 번호(0~9)는 유지됩니다. 만석이면 신규 입장만 ROOM_FULL로 거절합니다.
- `POST /api/rooms/{roomId}/ready`에 `{requestId, ready}`를 보냅니다. 함께 하기 대기실에서 본인의 준비 완료(true) 또는 취소(false)를 지정합니다. requestId는 방 조회에서 내 좌석에 발급한 readyRequestId(1~64자)입니다. 처리와 연결 해제 시 새 ID를 발급하고, 이전 ID는 재전송해도 상태를 바꾸지 않습니다. 새 참가자는 WebSocket 연결 후에만 준비할 수 있고 연결이 끊기면 준비를 해제합니다. 게임 중 거래 종료와 별개입니다.
- 중복 닉네임 표시용 `game_players.nickname`은 원래 12자와 `#10`을 모두 저장하도록 varchar(15)로 넓힙니다. 회원 닉네임 제한은 그대로입니다.
- 두 변경은 성공 시 204입니다. 잘못된 값·혼자 하기는 INVALID_REQUEST(400), 비방장의 정원 변경은 NOT_HOST(403), 게임 시작 후 변경은 GAME_ALREADY_STARTED(409)입니다. 변경 시 방에 LOBBY_CHANGED를 보내고 참가자는 방 정보를 다시 조회합니다.
- 방 조회와 게임 상태의 room에 maxPlayers, 각 참가자에 ready와 readyRequestId를 추가합니다. 초대 미리보기에도 방별 maxPlayers를 반환합니다.
- `POST /api/rooms/{roomId}/start`는 방장 전용입니다. 함께 하기는 2명 이상이며 방장 포함 현재 참가자 전원이 연결되고 준비된 경우에만 시작합니다. 미준비 시 PLAYERS_NOT_READY(409)로 거절합니다. 빈자리는 무관하며 전원이 준비해도 자동으로 시작하지 않습니다.

### 혼자 하기 명예의 전당 (F10b-2)

기존 GET `/api/leaderboard`에 아래 두 조회 옵션을 추가합니다. view가 없으면 기존 mode·limit 목록 응답을 유지합니다.

- `?mode=SINGLE&view=hall&period=MONTH&month=2026-12` — 누구나 조회합니다. period는 MONTH(기본), YEAR, ALL입니다. month는 한국 시간 기준 YYYY-MM이며 생략하면 현재 월입니다. YEAR는 해당 연도, ALL은 현 밸런스 전체입니다. 미래 월은 거절합니다.
- 응답은 `{period, month, currentMonth, participants, entries, mine, topPercent, member}`입니다. 기간 내 회원별 최종 자산 최고 기록을 50명까지 내려주며 화면에 10명씩 표시합니다. 각 행은 `{rank, nickname, bestAsset, returnRate, achievedAt}`입니다. 동점이면 먼저 달성한 순서, 같은 시각이면 원래 회원 번호 순서입니다. 달성일은 종료 시각(epoch 밀리초)입니다. 회원 본인의 mine은 50위 밖도 포함하고 topPercent는 순위 / 참여 회원 수 × 100을 소수 한 자리로 반올림합니다. 본인 기록이 없으면 둘 다 null입니다.
- `?mode=SINGLE&view=result&gameId=...` — 회원 본인의 완료 판만 조회합니다. 응답은 `{month, monthly, yearly, allTime, monthlyRise, personalBest}`입니다. 각 순위는 종료 당시 기간별 개인 최고 기록 기준 `{rank, participants}`입니다. 이번 판을 빼고 비교했을 때 월간 순위가 오른 만큼만 표시하며 처음 진입하면 0입니다. 기존 역대 최고 금액을 초과한 경우에만 경신으로 판정합니다. 저장 대기 중이거나 조회 가능한 본인 기록이 없으면 204입니다.
- 두 조회 모두 현 밸런스에서 시작해 완료한 혼자 하기 회원 기록만 사용합니다. 통합된 계정은 하나로 합치며 손님 기록은 포함하지 않습니다. 사용자별 응답은 캐시하지 않습니다.

### 운영 (14, 15, 16)

초기에는 다른 모듈과 독립적으로 배포·모니터링을 준비하고 게이트웨이 담당자가 부하 테스트와 병목 개선을 맡도록 정했습니다. 아래 F16은 검증 목표이며 이 저장소에 k6 스크립트나 측정 보고서는 포함돼 있지 않습니다.

| ID | 모듈 | 기능 | 우선순위 | 완료 기준 |
| --- | --- | --- | --- | --- |
| F14-1 | 14 배포·CI/CD | 로컬 실행 | P0 | BE의 `docker compose up -d`는 PostgreSQL만 시작. 환경 설정 후 BE는 `SPRING_PROFILES_ACTIVE=local ./gradlew bootRun`, FE는 별도 저장소에서 `npm ci` 후 `npm run dev` |
| F14-2 | 14 배포·CI/CD | CI | P0 | PR마다 빌드와 테스트가 돌고, 실패하면 합칠 수 없음 |
| F14-3 | 14 배포·CI/CD | 서버 배포 | P0 | EC2에서 HTTPS로 열리고, Nginx가 `/ws`의 WebSocket 연결을 넘김. 외부 사람이 링크로 들어옴 |
| F14-4 | 14 배포·CI/CD | CD | P1 | main에 병합하면 자동 배포. 문서만 변경한 경우 제외. 기동 실패 시 이전 이미지와 Compose·모니터링 설정 복구 시도 |
| F15-1 | 15 모니터링·로깅 | 지표 수집 | P1 | Actuator와 Micrometer로 JVM과 HTTP 지표를 Prometheus가 수집 |
| F15-2 | 15 모니터링·로깅 | 게임 지표 | P1 | 활성 방 수, WebSocket 세션 수, 단계 전환 지연, 주문 실패 수가 집계됨 |
| F15-3 | 15 모니터링·로깅 | 대시보드 | P1 | Grafana 대시보드 하나로 위 지표를 볼 수 있음 |
| F15-4 | 15 모니터링·로깅 | 구조화 로그 | P1 | 게임 경로 요청에는 gameId, 게임 루프 처리 구간에는 roomId와 gameId를 로그 문맥에 설정. seat를 모든 로그에 기록하지는 않음 |
| F16-1 | 16 부하 테스트 | 시나리오 | P1 | k6의 가짜 플레이어로 방 N개 × 4명의 한 판을 돌림 |
| F16-2 | 16 부하 테스트 | 측정 리포트 | P1 | 방 수별 이벤트 지연(p95), 오류율, CPU·메모리가 표로 남음 |
| F16-3 | 16 부하 테스트 | 병목 개선 | P1 | 병목 하나를 찾아 고치고, 개선 전후 수치를 비교한 기록이 남음 |

이 모듈들이 내는 엔드포인트는 `/actuator/health`와 `/actuator/prometheus`뿐이고, 둘 다 외부에는 열지 않습니다.

### 모듈 사이 인터페이스

초기 단계에서 공통 인터페이스를 정하고 테스트용 대체 구현을 두었습니다. 모듈은 다른 모듈의 상태를 직접 변경하지 않습니다. 아래에는 주요 계약을 발췌했습니다. 전체 계약은 `src/main/java/com/if1997/contract`에 있습니다.

| 인터페이스 | 만드는 모듈 | 쓰는 모듈 | 가짜 구현 |
| --- | --- | --- | --- |
| JWT 형식, `Principal` | 1 | 2, 3, 10b | 고정된 손님 Principal |
| `RoomBroadcaster` | 2 | 3, 4, 6, 9, 11, 12 | 보낸 이벤트를 목록에 쌓기만 하는 구현 |
| `RoomContext` (참가자, `withLock`, 입력 기록) | 3 | 4, 6, 8, 11, 12 | 참가자 두 명이 고정된 방 |
| `PhaseListener` | 4가 부름 | 6, 8, 9, 10a가 구현 | 테스트에서 직접 호출 |
| `GameScriptGenerator` | 5 | 6 | 고정 가격과 고정 뉴스를 돌려주는 구현 |
| `MarketView` | 6 | 8, 9, 12 | 고정 가격 |
| `LedgerView` | 8 | 9, 12 | 빈 포트폴리오 |
| `GameResult` (`GameResultView`로 조회) | 9 | 10a | 샘플 결과 객체 (`SampleGameResults`) |
| `SnapshotPart` | 3, 4, 6, 8, 9, 11 | 12 | 샘플 JSON |
| DB 스키마 | 1, 10a | 10b | 마이그레이션 파일과 샘플 데이터 |

```java
// 2 게이트웨이
public interface RoomBroadcaster {
    void toRoom(String roomId, String type, Object payload);   // seq는 2가 붙임
    void toSeat(String roomId, int seat, String type, Object payload);
}

// 3 방·대기실
public interface RoomContext {
    String roomId();  GameMode mode();  List<Seat> seats();
    <T> T withLock(Supplier<T> action);   // 같은 방의 상태 변경은 모두 이 안에서
    void recordActivity(Instant now);     // 주문·준비 완료를 처리할 때 withLock 안에서 부름. 혼자 하기 24시간 방치 정리 기준
}

// 4 게임 루프가 부르고, 6·8·9·10a가 구현
public interface PhaseListener {
    void onGameStart(RoomContext room, String gameId);
    default void onGameStartFailed(RoomContext room) {}  // 시작 확정 전 초기화 실패 시 역순 정리
    void onPhaseStart(RoomContext room, int turn, Phase phase);
    void onPlaybackTick(RoomContext room, int turn, int week);   // 약 0.48초마다
    void onGameEnd(RoomContext room, boolean aborted);
}

// 6 시장 공개. 시장은 방마다 있어 모두 roomId를 받음. week는 그 해 안의 주차 1~52
public interface MarketView {
    long tradePrice(String roomId, String companyCode, int turn);              // 턴 n 매매 가격 = n-1년 마지막 종가
    long revealedClose(String roomId, String companyCode, int turn, int week); // 공개된 주까지만
    boolean isDefaulted(String roomId, String companyCode, int turn, int week);
    Reveal reveal(String roomId);                                              // 게임이 끝난 뒤에만
    long seed(String roomId);   // 서버 내부 결과 저장용. 클라이언트에 전송하지 않음
    void release(String roomId);
}
record Reveal(Scenario scenario, List<RevealedRumor> rumors) {}
record RevealedRumor(int turn, int seat, String companyCode, Direction direction, boolean genuine) {}

// 8 주문·포트폴리오. 장부는 방마다 있어 모두 roomId를 받음
public interface LedgerView {
    Portfolio portfolio(String roomId, int seat);
    List<Trade> trades(String roomId);
    void release(String roomId);
}

// 9 순위·결과가 만들고 10a가 씀. 10턴을 끝까지 마친 게임만 결과가 있음 (onGameEnd 순서가 9 → 10a)
public interface GameResultView {
    Optional<GameResult> result(String gameId);
}
record GameResult(String gameId, String roomId, GameMode mode, Reveal reveal, List<PlayerResult> players) {} // players는 순위 순서. seed는 담지 않음
record PlayerResult(int seat, Principal principal, String nickname, long finalCash, long finalAsset,
                    int rank, Outcome outcome, boolean finishedConnected) {}                             // game_players와 대응

// 3, 4, 6, 8, 9, 11이 구현하고 12가 모음
public interface SnapshotPart {
    String key();                        // "room", "loop", "market", "ledger", "ranking", "chat"
    Object snapshotFor(String roomId, int seat);
}
```

`/state`는 12가 `SnapshotPart`를 모두 모아 `{ room, loop, market, ledger, ranking, chat, seq, serverTime }`로 돌려줍니다. 모듈이 늘어도 12의 코드는 바뀌지 않습니다.

## 시스템 구조

클라이언트는 화면을 그리는 일만 하고, 가격과 잔고와 시간은 서버가 정합니다. 주가는 게임을 시작할 때 10년치를 한꺼번에 만들어 서버 메모리에 두고, 지켜보기 단계마다 그 해 분량만 차례로 공개합니다.

| 구성 요소 | 하는 일 | 기술 |
| --- | --- | --- |
| 웹 클라이언트 | 화면, 주봉 차트 애니메이션, 남은 시간 표시 | React, TypeScript, 직접 구현한 SVG 주봉 차트 |
| REST API | 로그인, 방, 주문, 준비 완료, 상태 스냅샷, 기록 | Spring Web |
| WebSocket | 서버가 보내는 이벤트, 채팅 | Spring WebSocket + STOMP |
| 게임 엔진 | 방 상태, 턴 타이머, 매매 처리 | 순수 Java, 메모리 |
| 주가 엔진 | 시드와 참가 인원으로 시나리오, 주봉, 뉴스, 소문을 미리 생성 | 순수 Java (Spring에 의존하지 않음) |
| 데이터베이스 | 회원, 게임 결과, 거래 기록 | PostgreSQL, Spring Data JPA |

### 구조에서 정하는 다섯 가지

1. **10년치 주가를 시작할 때 모두 만든다.** 엔진 버전·설정, 시드와 참가 인원이 같으면 같은 결과가 나오므로 버그를 다시 만들어 볼 수 있습니다.
2. **아직 공개되지 않은 가격은 클라이언트로 보내지 않는다.** 미래 주가가 브라우저 개발자 도구에 보이면 게임이 끝납니다.
3. **명령은 REST, 알림은 WebSocket으로 보낸다.** 주문이 실패하면 HTTP 응답으로 바로 이유를 받을 수 있어 디버깅이 쉽습니다. 채팅만 WebSocket으로 보냅니다.
4. **방 하나는 한 번에 한 작업만 바꾼다.** 방마다 락(또는 단일 스레드 실행기)을 두어, 타이머 종료와 마지막 "준비 완료"가 동시에 와도 턴이 두 번 넘어가지 않게 합니다.
5. **시간은 서버가 기준이다.** 단계가 바뀔 때 서버가 종료 시각(`endsAt`)과 현재 서버 시각을 보내고, 클라이언트는 그 차이로 카운트다운만 합니다.

### 턴 진행 상태

시작 요청은 방 잠금 안에서 시장·장부·순위·결과 저장 준비를 모두 마친 뒤 게임을 등록하고 GAME_STARTED를 보냅니다. 초기화에 실패하면 해당 모듈까지 역순으로 정리하고 503 GAME_START_FAILED를 반환합니다. 방과 참가자는 LOBBY에 남아 같은 방에서 재시도할 수 있습니다. 시작되지 않은 판에는 타이머, 중단 기록, 게임 시작·종료 알림이 없습니다.

방은 `LOBBY → PLAYING → FINISHED`로, 턴 안의 단계는 `NEWS → TRADING → PLAYBACK`으로 움직입니다. 단계마다 번호(`phaseVersion`)를 붙여, 이미 지나간 단계의 타이머가 늦게 울리면 무시합니다.

1~9턴은 지켜보기 후 다음 연도의 뉴스를 공개합니다. 10턴의 마지막 주봉까지 처리하면 결산으로 넘어갑니다.

기본 시간은 아래와 같습니다. SINGLE은 뉴스와 소문을 공개하는 즉시 시간 제한 없는 매매로 넘어갑니다. 게임 화면 우측 상단에서 배속을 바꿀 수 있습니다. 지켜보기 52주는 1배속에서 25초, 2배속에서 12.5초가 걸립니다. 진행한 비율과 마지막 공개 주차를 보존하고 남은 구간만 재예약합니다. 같은 단계의 재예약은 PHASE_CHANGED를 보내지 않습니다. FE는 서버의 남은 시간에 배속을 곱한 게임 시간을 표시하고 화면 연출도 같은 배속으로 재생합니다. BGM과 효과음은 그대로 둡니다.

배속은 JSON 정수 1 또는 2만 허용합니다. 한 판에 서로 다른 배속 요청 ID를 최대 4,096개 보관합니다. 이미 처리한 요청 또는 현재와 같은 배속은 204로 응답하되 이벤트를 보내거나 활동 시간을 늘리지 않습니다. 새 요청이 한도를 넘으면 SPEED_LIMIT입니다.

주차 처리는 모든 리스너가 성공한 뒤 다음 주로 넘어갑니다. 처리에 실패한 리스너마다 독립적으로 100, 200, 400ms 간격으로 세 번 재시도합니다. 성공한 리스너는 다시 호출하지 않습니다. 끝내 실패하면 두 모드 모두 ROOM_CLOSED(PLAYBACK_FAILED)로 중단합니다. 함께 하기는 games에만 ABORTED로 남기며 혼자 하기는 저장하지 않습니다. 장부는 같은 턴의 같은 주차를 모두 평가한 후 한 번만 알림을 시도합니다. 평가에 실패한 주차는 다시 처리할 수 있습니다. 개인 자산 알림 전송 실패는 해당 자리만 건너뛰고 다음 자리와 주차를 계속 처리합니다. 클라이언트에서 알림이 누락되면 상태 스냅샷으로 복구합니다.

다른 게임의 참가자는 NOT_IN_GAME, MULTI 또는 유효하지 않은 배속은 INVALID_REQUEST, 끝난 판은 PHASE_CLOSED, 없는 판은 GAME_NOT_FOUND입니다. 새로고침 시 market.revealedCandles에서 해당 턴에 이미 공개된 주차까지만 복원합니다.

- **NEWS (혼자 하기 즉시, 함께 하기 15초)**: 올해 뉴스 3개를 모두에게, 비밀 소문 1개를 사람마다 따로 보냅니다.
- **TRADING (최대 50초)**: 주문을 받습니다. 접속 중인 사람이 모두 준비 완료를 누르면 바로 끝납니다. 혼자 하기에서는 시간 제한이 없습니다.
- **PLAYBACK (25초)**: 주봉 52개를 약 0.48초 간격으로 하나씩 보냅니다. 끝나면 자산과 순위를 다시 계산합니다. 9 순위·결과는 `onPlaybackTick(turn, 52)`에서 그 해 순위를 계산하고, 게임 루프는 52번째 틱을 부른 뒤에 다음 단계로 넘기거나(10턴째는) `onGameEnd`를 부릅니다.
- 10턴의 마지막 주차를 처리하면 방을 FINISHED로 전환하고 참가자 배정과 초대 코드를 해제합니다. 결산 확정과 DB 저장은 별도 단계입니다. 참여자는 종료 알림을 받으면 DB 저장 완료를 기다리지 않고 새 방에 들어갈 수 있습니다.

### 종료된 판의 결산과 보관

1. 정상 종료 시 방 배정과 초대 코드를 무효화합니다. 방별·개인별 이벤트 순번은 따로 관리합니다. `GAME_FINISHED` 수신 후 해당 게임의 참가자는 `GET /api/games/{gameId}/result`를 조회할 수 있습니다.
2. 결산에는 참가자 본인에게 허용된 소문만 포함합니다. DB 저장 작업은 재시도에 필요한 데이터를 미리 확보합니다.
3. 멀티는 정상 종료 처리 중 결산을 확정하고 `GAME_FINISHED`를 보낸 뒤 DB 저장에 필요한 값을 확보하고 즉시 방과 게임 인덱스, 채팅을 해제합니다. 그 뒤 방 조회는 `ROOM_NOT_FOUND`, 게임 상태 조회와 준비 요청은 `GAME_NOT_FOUND`입니다.
4. 멀티 결산은 확정 시각부터 30분 미만에만 참가자가 조회할 수 있습니다. 재조회해도 기간은 늘어나지 않습니다. 정확히 30분부터 `GAME_NOT_FOUND`를 반환합니다. 만료된 메모리 항목은 조회 시 또는 1분 주기의 정리 작업에서 해제합니다.
5. 싱글은 정상 종료 24시간 후 다음 1분 주기 점검에서 방과 결산을 정리합니다. 두 모드 모두 기존 DB 기록과 새 방은 유지합니다. 서버를 재시작하면 메모리의 결산은 더 일찍 사라질 수 있습니다.

## 엔티티

엔티티는 세 묶음으로 나눕니다. DB에는 회원·로그인 수단·닉네임 이력·경기·참가자·거래를 저장하고, 게임이 진행되는 동안의 상태는 메모리 객체로만 둡니다. 회사·뉴스·소문 같은 고정 데이터는 JSON 파일로 코드와 함께 배포합니다. 돈은 모두 `long`(원 단위)으로 다루고 소수점은 쓰지 않습니다.

### DB에 저장 (PostgreSQL)

**users** — 로그인한 회원

| 컬럼 | 타입 | 설명 |
| --- | --- | --- |
| id | bigint PK |  |
| oauth_provider | varchar(20) | V5 대표 로그인 수단. 통합된 과거 회원은 null |
| oauth_id | varchar(255) | 대표 식별자. 공급자와 함께 비우거나 채운다 |
| nickname | varchar(12) | 현재 게임 이름 |
| nickname_key | varchar(64), unique | 앞뒤 공백을 제거하고 NFC로 조합한 뒤 Locale.ROOT 소문자로 비교. 통합된 과거 회원만 null |
| nickname_changed_at | timestamptz | 마지막 자발적 변경 시각. 최초 null |
| merged_into | bigint | 통합 시 대표 users.id 참조. 대표 회원은 null |
| created_at | timestamptz | 가입 시각 |

**user_oauth_accounts** — 소셜 로그인 수단

| 컬럼 | 타입 | 설명 |
| --- | --- | --- |
| user_id | bigint | users.id 참조 |
| oauth_provider | varchar(20) | NAVER 또는 GOOGLE |
| oauth_id | varchar(255) | 공급자의 원본 식별자 |

기본 키는 (oauth_provider, oauth_id)이며 (user_id, oauth_provider)도 유일하다. 회원마다 공급자별 한 계정까지 연결한다.

**nickname_history** — 변경 이력

id(bigserial PK), user_id(bigint, users.id 참조), old_name과 new_name(varchar(12)), changed_at(timestamptz)을 보관한다.

V5와 같은 경로의 SQL 마이그레이션 `src/main/resources/db/migration/V6__member_accounts.sql`은 회원 번호를 유지하고 소셜 로그인 정보를 새 테이블로 복사한다. 기존 로그인 컬럼과 유일성 제약은 보존한다. 로그인은 user_oauth_accounts 기준이다. 신규 회원은 두 곳에 함께 쓰고 해제 시 남은 수단으로 대표 키를 교체한다. 통합된 과거 회원은 키를 비우되 경기 기록은 유지한다. 이름이 겹치면 가입 시각, 회원 번호가 앞선 사람이 기존 이름을 유지한다. 나머지는 사용 중이지 않은 회원1, 회원2 등의 이름을 받고 변경 이력이 남는다. 임시 이름은 즉시 변경할 수 있다.

`V7__align_nickname_keys.sql`은 SQL V6가 적용된 회원의 키를 보정한다. 앞뒤 공백은 Java `String.strip()` 기준으로 제거한다. NFC 조합 후 가입·조회·변경은 기존 `Locale.ROOT`를 유지하고 이관은 PostgreSQL의 ICU 중립 로케일 `und-x-icu`로 소문자로 변환한다. 새로 발생한 중복도 위와 같은 순서로 처리한다. 통합된 과거 회원의 키는 null로 유지한다.
**V5에서 처음 배포할 때**

1. 신규 요청을 중지하고 결과 저장이 끝난 뒤 이전 서버를 내린다. V5까지 적용됐는지 확인하고 PostgreSQL 전체 DB를 pg_dump로 백업한다. 백업에는 회원 식별자가 있으므로 접근을 제한한다.
2. 별도 빈 DB에 백업을 복원해 회원 번호와 로그인 키, 경기·거래 건수, Flyway 버전을 대조한다. 복제본에 V6와 V7을 순서대로 적용해 로그인 키 누락과 중복 이름 이력, 통계, 로그인을 확인한 뒤 실제 이관을 진행한다.
3. 검증 전에는 쓰기를 재개하지 않는다. 문제가 생기면 별도 DB로 검증한 V5 백업과 이전 서버로 전환한다. 이전 서버와 새 서버를 동시에 쓰지 않는다. V5는 여러 로그인 수단과 통합 이력을 표현할 수 없으므로 쓰기 재개 후에는 변경분을 보존하고 후속 마이그레이션으로 복구한다. 이미 Java V6가 적용된 환경에서는 [아키텍처 명세 8.2절](./ARCHITECTURE.md#rollout)에 따라 이력을 확인하고, 검증 전에는 교체하지 않는다.

**games** — 한 판. 게임이 끝나거나 중단될 때 10a 결과 저장 모듈이 한 번에 저장합니다. users는 1 인증이, games·game\_players·trades는 10a가 쓰고 10b가 읽습니다.

| 컬럼 | 타입 | 설명 |
| --- | --- | --- |
| id | uuid PK |  |
| mode | SINGLE, MULTI |  |
| seed | bigint | 주가 엔진 seed. 같은 판을 다시 만들 때 씀 |
| crisis | WEAK, NORMAL, STRONG | 위기의 세기 |
| recovery | FAST, SLOW | 회복 시기 |
| boom\_sector | EXPORT, INTERNET, DOMESTIC | 크게 뜨는 업종 |
| status | FINISHED, ABORTED | 정상 종료 또는 멀티 주차 처리 실패에 따른 중단. PLAYING은 메모리에서만 관리하며 진행 중에는 행을 저장하지 않음 |
| started\_at, finished\_at | timestamptz |  |

**game\_players** — 한 판에 참가한 사람과 최종 결과. 내 기록과 순위표는 이 테이블에서 계산합니다.

| 컬럼 | 타입 | 설명 |
| --- | --- | --- |
| id | bigint PK |  |
| game\_id | uuid FK |  |
| seat | smallint | 방 안의 자리 번호 (0\~9) |
| user\_id | bigint, null 가능 | users.id를 가리키지만 DB에 FK 제약은 걸지 않음(아래 참고). 손님이면 null |
| guest\_id | uuid, null 가능 | 손님 식별자 |
| nickname | varchar(15) | 그 판에서 쓴 이름(방 안에서 겹쳐 "#2"~"#10"가 붙은 표시용 이름까지 담느라 원래 닉네임 제한(12자)보다 넓음) |
| mode | SINGLE, MULTI | 순위표 조회용으로 games에서 복사 |
| final\_cash, final\_asset | bigint | 최종 현금, 최종 자산 |
| rank | smallint | 그 판의 순위 |
| outcome | SURVIVED, BARELY, BANKRUPT | 생존, 겨우 버팀, 파산 |
| finished\_connected | boolean | 끝날 때 접속해 있었는지 |

제약과 인덱스: `unique(game_id, seat)`, `index(user_id, mode)`, `index(mode, final_asset desc)`, `check(user_id/guest_id 중 정확히 하나만)`.

게임 결과는 기존 V3 스키마를 유지합니다. 회원의 user_id는 소셜 로그인에서 조회하거나 생성한 users.id를 사용하며 손님 기록은 회원에게 이전하지 않습니다.

**trades** — 거래 기록. 화면에는 쓰지 않지만 버그를 추적하고 밸런스를 볼 때 필요합니다.

| 컬럼 | 타입 | 설명 |
| --- | --- | --- |
| id | bigint PK |  |
| game\_id, seat |  | 누가 했는지 |
| turn | smallint | 1\~10 |
| week | smallint, null 가능 | 긴급 매도일 때만 몇 번째 주인지 |
| company\_code | varchar |  |
| side | BUY, SELL |  |
| quantity | int |  |
| price, fee | bigint | 1주 가격, 수수료 |
| emergency | boolean | 긴급 매도 여부 |
| created\_at | timestamptz |  |

거래는 게임 중에는 메모리에 쌓아 두고, 게임이 끝날 때 결과와 함께 한 트랜잭션으로 저장합니다.

### 고정 데이터 (JSON과 엔진 코드)

| 엔티티 | 주요 필드 | 비고 |
| --- | --- | --- |
| Company | code, name, sector, debtLevel, exportLevel, basePrice, volatility | 기획서의 9개 회사. 빚과 수출은 화면에 보여 줌. `volatility` 필드는 참고용으로만 남아 있고, 엔진은 더 이상 이 값을 읽지 않음(아래 "주가 식"의 σ 참고) |
| NewsTemplate | id, target(MARKET, SECTOR, COMPANY), targetId, direction(UP, DOWN), strength, headline, body | 엔진이 만든 사건에 맞는 문구를 고름 |
| RumorTemplate | id, companyCode, direction, text | 삐삐 메시지 문구 |
| ScenarioConfig | crisis, recovery, boomSector별 연도 경로 값 | Java 코드에서 연도별 성장률, 환율 변화, 업종 보너스를 정의 |

### 게임 중 메모리 상태

| 객체 | 모듈 | 주요 필드 | 설명 |
| --- | --- | --- | --- |
| Room | 3 방·대기실 | roomId, inviteCode, mode, maxPlayers, hostSeat, seats, status, lastActivityAt | 방과 참가자. 방 락을 가짐 |
| Seat | 3 방·대기실 | seat, principal(userId 또는 guestId), nickname, joinedAt, connected | 사람이 아니라 자리를 기준으로 식별해야 재접속이 쉬움 |
| GameLoopState | 4 게임 루프 | gameId, turn, phase, phaseVersion, phaseEndsAt, speed, lastWeek, tickListener, tickRetries, speedRequests, readySeats, processedReadyRequestIds, scheduledTask | 턴과 단계. 준비 완료 요청 ID는 게임이 끝날 때까지 둠 |
| MarketState | 6 시장 공개 | script, revealedWeek | 방 하나의 시장 |
| GameScript | 5 주가 엔진 | scenario, candles\[회사\]\[520주\], news\[턴\]\[3\], rumors\[턴\]\[자리\], defaults | 엔진이 시작 때 만든 결과. 바꾸지 않음 |
| Candle | 5 주가 엔진 | week, open, high, low, close | 주봉 1개 |
| LedgerState | 8 주문·포트폴리오 | portfolios, tradeLog, processedOrderIds | 방 하나의 장부 |
| Portfolio | 8 주문·포트폴리오 | cash, holdings(회사 코드별 주식 수), emergencySellsLeft(=3) | 자리마다 하나 |
| Ranking | 9 순위·결과 | turn, \[seat, asset, rank\] | 턴마다 갱신 |
| ChatBuffer | 11 채팅 | 최근 50개, 사용자별 전송 시각 | 전송 속도 제한에도 씀 |

방장 이어받기는 `Seat.joinedAt`이 가장 이른 사람으로 정하고, 같으면 자리 번호가 작은 사람으로 정합니다. 새로 들어온 사람은 비어 있는 가장 작은 자리 번호(0\~9)에 앉습니다. 대기실에서 모두 퇴장하면 방을 닫습니다. 진행 중인 멀티 판은 연결이 끊겨도 유지합니다. 혼자 하기를 24시간 방치로 정리하거나 플레이어가 포기(`POST /rooms/{roomId}/abandon`)해 정리할 때는 ROOM\_CLOSED를 보내고, 그 판은 games에 기록하지 않습니다. 게임 중이었다면 방을 정리하면서 게임 루프가 타이머를 멈추고 `onGameEnd(aborted=true)`를 부릅니다. 리스너가 방별 상태를 정리하라는 뜻이고, 10a는 혼자 하기의 aborted 판을 저장하지 않습니다.

## 주가 엔진

주가 엔진은 `generate(seed, seatCount) → GameScript` 하나뿐인 순수 함수입니다. 시나리오, 10년치 주봉 520개(회사마다), 뉴스, 소문을 한 번에 만들고, 같은 입력이면 항상 같은 결과를 냅니다. Spring 없이 돌아가야 단위 테스트로 바로 확인할 수 있습니다.

### 생성 순서

소문이 진짜라면 주가에 반영되어 있어야 하므로, 사건을 먼저 정하고 주가를 나중에 만듭니다. 뉴스 문구는 맨 마지막에 사건에 맞춰 고릅니다.

1. **시나리오 뽑기**: 위기 세기(3) × 회복 시기(2) × 뜨는 업종(3) = 18가지 중 하나.
2. **연도별 거시 경로**: 시나리오에 따라 연도별 국가 경제 `m_y`, 달러 값 변화 `f_y`, 업종 보너스 `s_{k,y}`를 정합니다. 값은 `ScenarioConfig`에서 읽습니다.
3. **사건 정하기**: 해마다 뉴스 3개에 해당하는 사건(시장, 업종, 회사 대상)과 비밀 소문을 정합니다. 뉴스는 strength(1~3)별로 실제 충격 크기가 확률적으로 다르게 뽑힙니다(세기가 셀수록 큰 충격이 나올 확률이 높아짐). 소문은 적중 확률(75%)로 맞는지 정하고, 같은 해 같은 회사에 방향이 엇갈린 소문이 동시에 있으면 동전 던지기로 진짜 방향 하나만 정합니다. 둘 다 결과 충격은 연속된 4주에 걸쳐 그 회사의 주봉에 직접 나눠 반영됩니다(그 해 안에서 시작 주는 사건마다 따로 균등 랜덤).
3.5. **돌발 급등/급락 정하기**: 회사마다 해마다 일정 확률(급등은 뜨는 업종이면 더 자주, 급락은 반대로 뜨는 업종일수록 더 드묾)로 큰 폭의 상승 또는 하락이 터집니다. 매번 4~8주 중 랜덤한 기간에 나눠 반영되고, 거품이면 시간이 지나며 서서히 되돌아갑니다. 급등과 급락은 서로 독립적으로 뽑히며 같은 해에 함께 터질 수도 있습니다.
3.6. **회사별 변동성 정하기**: 회사마다 한 판에 한 번, 설정된 범위(0.25~0.45) 안에서 변동성을 독립적으로 뽑습니다. 같은 회사도 판마다 다른 변동성을 갖고, 한 판 안에서는 10턴 내내 고정입니다.
4. **주가 경로 만들기** — 회사마다 520주를 한 주씩 계산합니다. 첫 시가는 기준가, 다음 시가는 직전 주 종가입니다. 시가와 종가 중 큰 값이 고가, 작은 값이 저가입니다.
5. **부도 판정** — 주간 변동 폭을 제한한 뒤 원 단위로 반올림한 종가가 `max(1원, round(기준가 × 0.10))` 이하이면 그 주의 종가부터 0원으로 고정합니다.
6. **검증**: 아래 "검증 규칙"을 통과하지 못하면 seed + 1로 다시 만듭니다. 첫 시도부터 총 100번 모두 실패하면 생성을 중단합니다.
7. **문구 붙이기**: 사건의 대상과 방향, 세기에 맞는 NewsTemplate과 RumorTemplate을 고릅니다.

### 주가 식

기획서의 다섯 가지 영향과 돌발 급등/급락을 한 주의 로그 수익률에 더합니다. 국가 경제·업종
보너스 묶음은 그대로 52로 나눠 매주 고르게 반영하지만, 뉴스·소문 충격(e\_{c,w})과 돌발
급등/급락은 더 이상 "그 해 누적 → 52로 나누기"가 아니라, 사건이 일어난 그 주를 포함한 짧은
구간(뉴스·소문은 4주, 돌발 급등/급락은 매번 4~8주 중 랜덤한 기간)에만 직접 나눠 들어갑니다 —
그래서 e의 아래 첨자가 y(연)가 아니라 w(주)입니다. 급등과 급락은 각자 따로 뽑히지만 같은
주에 겹치면 그 주의 효과(g)와 거품 잔여분(G)에 그대로 합산됩니다.

```latex
r_{c,w} = \frac{m_y + x_c f_y + s_{k(c),y} + d_c \min(m_y, 0)}{52} + e_{c,w} + \left( g_{c,w} - G_{c,w-1} \cdot \lambda \right) + \frac{\sigma_c}{\sqrt{52}} \varepsilon_{c,w}
```

| 기호 | 기획서의 영향 | 뜻 |
| --- | --- | --- |
| m\_y | 국가 경제 | 그 해 시장 전체의 흐름. 방(시나리오)마다 다름 |
| x\_c f\_y | 산업 상황 | 수출 비중 x\_c × 달러 값 변화 f\_y. 달러가 오르면 수출 회사가 오름 |
| s\_{k(c),y} | 산업 상황 | 크게 뜨는 업종이면 받는 보너스 |
| d\_c min(m\_y, 0) | 기업 상태 | 빚 민감도 d\_c. 시장이 나쁠 때만 하락을 키움 |
| e\_{c,w} | 뉴스와 사건 | 그 회사의 그 주에 해당하는 뉴스·소문 충격(적중/실패한 소문, 충돌 해소 포함). 사건이 걸린 4주 구간에만 들어 있고 나머지 주는 0 |
| g\_{c,w} − G\_{c,w−1}·λ | 돌발 급등/급락 | 그 주의 급등·급락분을 합친 값(g, 발동된 4~8주 구간에만 0이 아님)에서, 그동안 쌓인 거품 잔여분(G, 거품일 때만 누적, 급등·급락 거품도 합산)이 λ 비율로 빠지는 걸 뺌 — 거품이면 시간이 지나며 서서히 되돌아가고, 아니면 영구히 남음. λ = 1 − e^(−1/39) |
| (σ\_c / √52) ε | 우연 | 그 회사가 이번 판에 뽑은 변동성 σ\_c(0.25~0.45, 판마다 회사별로 독립적으로 랜덤) ÷ √52 × 표준정규 난수 |

계산한 로그 수익률 r을 `ln(0.70)` 이상 `ln(1.30)` 이하로 제한합니다. 시가 P에 제한된 수익률의 지수값을 곱해 원 단위로 반올림하고 부도 여부를 판정합니다. 부도로 종가가 0원이 되는 경우는 ±30% 제한의 예외입니다. 턴 n의 매매 가격은 턴 n−1 마지막 주봉의 종가이며, 1턴은 각 회사의 basePrice로 시작합니다. 돌발 급등/급락은 가격 반영까지만 구현돼 있고, 터지는 걸 알리는 이벤트나 그 해 뉴스의 힌트(F6-7)는 아직 없습니다.

### 검증 규칙 (다시 뽑는 조건)

- 매주 9개 회사 종가의 평균을 구합니다. 전체 520주 중 최저 평균이 양수이고 마지막 주 평균이 그 최저 평균의 1.1배 이상이어야 합니다. 이 조건은 시장의 회복을 확인하며, 현금 보유 전략의 승률은 별도 플레이 테스트로 검증합니다.
- 한 판에 부도는 최대 2개. 9개 중 여러 개가 0원이 되면 고를 것이 없어집니다.
- 부도가 아닌 회사의 주가는 1원 아래로 내려가면 안 됩니다.

> "같은 해 같은 회사에 방향이 다른 진짜 소문" 규칙은 더 이상 다시 뽑는 조건이 아닙니다 —
> 소문을 만드는 단계에서 그런 충돌이 생기면 그 자리에서 동전 던지기로 한쪽 방향만 진짜로
> 정하므로, 생성된 결과에 이 위반이 구조적으로 나타날 수 없습니다.

### 뉴스, 돌발 사건, 소문

- **올해의 뉴스**: 3단계에서 정한 사건 3개를 설명합니다. 뉴스는 사실이고, 세기(1~3)만 문구로 흐리게 전합니다. 실제로 가격에 반영되는 충격 크기는 세기별 확률표에서 따로 뽑히는데(세기가 셀수록 큰 충격이 나올 확률이 높아짐), 이 실제 크기는 미래 정보라 클라이언트로 보내지 않습니다 — 보이는 건 세기뿐입니다.
- **돌발 사건 (P2, 알림·힌트는 미구현)**: 주가에는 이미 돌발 급등/급락이 반영됩니다. 급등은 회사마다 해마다 일정 확률(일반 4%, 뜨는 업종 8%)로 터져 +50%~+150% 크기를 4~8주에 나눠 반영하고, 급락은 반대로 일반 기업이 더 잘 터지는(일반 4%, 뜨는 업종 1%) -25%~-55% 크기입니다. 둘 다 거품이면 시간이 지나며 서서히 되돌아갑니다. 다만 이걸 플레이어에게 알리는 이벤트나 그 해 뉴스의 힌트(일정 확률로 빗나가는 것 포함)는 아직 만들지 않았습니다.
- **비밀 소문**: 자리마다 턴마다 1개. 소문은 대체로 맞지만, 가끔 틀립니다 — 틀리면 반대 방향으로 더 작게 움직입니다. 같은 해 같은 회사에 방향이 엇갈린 소문이 동시에 있으면, 그중 한쪽 방향만 진짜로 정해지고 효과도 그 방향으로 한 번만 반영됩니다.

## REST API

게임 안의 명령(주문, 준비 완료, 긴급 매도)도 REST로 받고, 주문 체결은 HTTP 응답으로 확인합니다. 단계 전환, 준비 상태와 지켜보기 중의 주간 자산 등은 WebSocket 이벤트로 알립니다. 모든 경로는 `/api`로 시작하고, 인증은 httpOnly 쿠키의 JWT로 합니다.

엔드포인트 목록은 위 "모듈과 기능 명세"의 모듈별 API 표에 있습니다. 이 절에는 모든 모듈에 공통인 규칙만 둡니다.

### 주문

```json
POST /api/games/{gameId}/orders
{ "clientOrderId": "uuid", "companyCode": "TAESAN", "side": "BUY", "quantity": 120 }

200 OK
{ "turn": 3, "price": 41200, "fee": 4944, "portfolio": { "cash": 5051056, "holdings": { "TAESAN": 120 }, "emergencySellsLeft": 3 } }
```

- 가격은 클라이언트가 보내지 않습니다. 서버가 그 턴의 고정 가격으로 바로 체결합니다.
- 같은 `clientOrderId`가 다시 오면 처음 결과를 그대로 돌려줍니다. 버튼을 두 번 눌러도 한 번만 체결됩니다.
- 살 때는 가격 × 수량 + 수수료가 현금 이하여야 합니다. 클라이언트가 "최대 수량"을 계산할 때도 수수료를 넣어야 합니다.

### 상태 스냅샷

`GET /games/{gameId}/state`는 화면을 처음부터 다시 그리는 데 필요한 것을 모두 줍니다. turn, phase, phaseEndsAt, serverTime, 지금까지 공개된 주봉, 지난 뉴스, 내가 받은 소문, 내 포트폴리오, 참가자와 준비 상태, 순위, 최근 채팅 50개, 마지막 방 공개 이벤트의 seq입니다. 다른 사람의 소문과 아직 공개되지 않은 주봉은 넣지 않습니다.

### 오류 코드

응답은 `{ "code": "INSUFFICIENT_CASH", "message": "..." }` 모양입니다.

| 코드 | HTTP | 상황 |
| --- | --- | --- |
| INVALID\_REQUEST | 400 | 요청 값이 없거나 형식이 잘못됨 |
| UNAUTHENTICATED | 401 | 로그인 정보가 없거나 만료됨 |
| NICKNAME_TAKEN | 409 | 이미 사용 중인 닉네임 |
| NICKNAME_COOLDOWN | 409 | 닉네임 변경 후 7일이 지나지 않음 |
| NICKNAME_RATE_LIMITED | 429 | 닉네임 조회 한도 초과 |
| ACCOUNT_CONFLICT | 409 | 계정 연결 상태가 바뀌어 다시 확인해야 함 |
| LAST_PROVIDER | 409 | 마지막 로그인 수단 해제 시도 |
| ACCOUNT_IN_ROOM | 409 | 대기실 또는 게임에 참여 중이라 계정 작업이 제한됨 |
| ACCOUNT_RESULT_PENDING | 409 | 통합 대상의 결과 저장이 끝나지 않음 |
| ACCOUNT_OVERLAP | 409 | 통합하려는 회원들이 같은 판에 참여한 기록이 있음 |
| ACCOUNT_VERIFICATION_FAILED | 403 | 연결할 계정을 다시 인증해야 함 |
| SOCIAL_LOGIN_UNAVAILABLE | 503 | 소셜 로그인 처리 불가 |
| ALREADY\_IN\_ROOM | 409 | 같은 모드의 다른 방에 이미 배정된 상태에서 방 생성 또는 참가를 요청함 |
| ROOM\_NOT\_FOUND | 404 | 초대 코드나 방이 없음 |
| ROOM\_FULL | 409 | 방장이 지정한 정원에 도달 |
| NOT\_IN\_ROOM | 409 | 방 참가자가 아닌데 나가기나 포기를 요청함 |
| GAME\_ALREADY\_STARTED | 409 | 시작한 방에 새로 들어오려 함 |
| NOT\_HOST | 403 | 방장이 아닌데 시작을 누름 |
| NOT\_ENOUGH\_PLAYERS | 409 | 같이 하기에서 1명인데 시작 |
| PLAYERS_NOT_READY | 409 | 방장을 포함한 전원의 연결·준비 조건이 충족되지 않음 |
| GAME\_NOT\_FOUND | 404 | 게임이 없거나 정리됨 |
| NOT\_IN\_GAME | 403 | 게임 참가자가 아닌데 게임 요청 |
| LOGIN\_REQUIRED | 403 | 손님이 함께 하기 방 만들기, 내 기록 요청 |
| SPEED_LIMIT | 429 | 해당 판의 배속 요청 ID 한도 초과 |
| LOGIN_RATE_LIMITED | 429 | 신규 손님 발급 요청 한도 초과 |
| GAME_START_FAILED | 503 | 게임 초기화 실패. 같은 방에서 시작 재시도 가능 |
| LOGIN_CAPACITY | 503 | 신규 손님 세션 수 상한 도달 |
| PHASE\_CLOSED | 409 | 사고팔기 시간이 아닌데 주문이나 준비 완료 |
| INSUFFICIENT\_CASH | 422 | 현금 부족 |
| INSUFFICIENT\_SHARES | 422 | 가진 주식보다 많이 팖 |
| COMPANY\_DEFAULTED | 422 | 부도난 회사 주문 |
| NO\_EMERGENCY\_SELL\_LEFT | 422 | 긴급 매도 3번 다 씀 |
| CHAT\_RATE\_LIMITED | 429 | 같은 방에서 한 사용자가 1초 안에 채팅을 3개 이상 보냄 |

## WebSocket 프로토콜

WebSocket은 서버가 같은 방 사람들에게 변화를 알리는 데 씁니다. 클라이언트가 보내는 것은 채팅뿐입니다. STOMP를 쓰고, 접속 주소는 `/ws`, 하트비트는 10초입니다.

| 목적지 | 방향 | 내용 |
| --- | --- | --- |
| /topic/rooms/{roomId} | 서버 → 방 전체 | 대기실과 게임의 공개 이벤트 |
| /user/queue/events | 서버 → 나 | 나만 보는 이벤트 (소문, 주간 자산, 오류) |
| /app/rooms/{roomId}/chat | 클라이언트 → 서버 | 채팅 보내기. text 최대 200자, 같은 방에서 사용자별 초당 최대 2개 |

메시지의 `seq`는 전송 범위에 따라 다음과 같이 처리합니다.

- 방 전체 이벤트는 방마다 순번이 하나씩 있습니다. 상태 조회 응답의 `seq`는 이 공개 순번입니다.
- 개인 알림 중 `RUMOR_RECEIVED`와 `PORTFOLIO_UPDATED`는 같은 방의 같은 자리에서 하나의 순번을 공유합니다. 두 이벤트 중 어느 쪽이든 전송할 때마다 1씩 증가합니다.
- 채팅 요청에 대한 `ERROR`는 항상 `seq=0`입니다. 공개·개인 순번을 바꾸지 않고 중복 검사 없이 즉시 처리합니다.

```json
{ "type": "PHASE_CHANGED", "roomId": "...", "seq": 42, "serverTime": 1765361460000, "payload": { "turn": 3, "phase": "TRADING", "endsAt": 1765361510000 } }
```

### 이벤트 목록

연결 시 `/ws?roomId={roomId}`로 방을 지정합니다. 서버는 참가 자격을 확인하고 같은 방의 같은 사용자 단위로 개인 큐와 접속 수를 관리합니다. 방을 생략하는 기존 클라이언트는 `GET /me`의 최상위 방을 사용합니다.

이벤트별 대상과 payload는 모듈별 API 표에 있습니다. 방 전체 이벤트는 `/topic/rooms/{roomId}`로, "나" 대상 이벤트(RUMOR\_RECEIVED, PORTFOLIO_UPDATED, ERROR)는 `/user/queue/events`로 보냅니다.

주봉을 한 개씩 보내는 이유는 긴급 매도(P2) 때문입니다. 52개를 한꺼번에 보내면 클라이언트는 애니메이션이 끝나기 전에 그 해 끝 가격을 알게 되고, 긴급 매도 시점을 고를 수 있습니다.

### 끊겼을 때

1. 서버는 WebSocket 세션이 끊기면 그 자리를 `connected = false`로 바꾸고 PLAYER\_CONNECTION을 보냅니다. 자리와 포트폴리오는 그대로 둡니다.
2. 거래 단계의 준비 완료는 접속 중인 사람만 셉니다. 함께 하기에서 모두 연결이 끊기면 타이머대로 진행합니다. 대기실에서는 연결이 끊긴 참가자의 준비가 해제되며 전원이 다시 연결되고 준비해야 시작할 수 있습니다.
3. 다시 연결되면 먼저 구독하고 `GET /api/games/{gameId}/state`를 조회해 복구 중 들어온 이벤트를 놓치지 않도록 합니다. 스냅샷의 `seq`는 방 공개 이벤트에만 적용합니다. 소문과 주간 자산은 별도 순번으로 처리합니다. 게임 화면에서 공개 또는 개인 순번이 건너뛰면 상태를 다시 조회하고, 주간 평가액은 같은 주의 주봉을 받은 뒤 표시합니다.

## 인증, 손님, 권한

회원과 손님 모두 같은 모양의 JWT를 httpOnly 쿠키로 받습니다. 서버 안에서는 둘 다 `Principal { type: USER | GUEST, id, nickname }`으로 다루므로, 게임 코드는 회원인지 손님인지 신경 쓰지 않습니다.

손님과 로그인 유지 회원은 활동 후 24시간 유효한 쿠키를 받습니다. 일반 회원은 세션 쿠키를 받으며 미활동 30분 뒤 서버 인증도 만료됩니다. 게임 시작·주문·준비 완료·배속 변경·긴급 매도·닉네임 변경이 실제로 반영됐을 때만 요청한 세션의 유효 시간을 갱신합니다. 중복 요청은 기존 성공 응답을 유지합니다. 중복 요청, 그대로인 준비 상태나 배속, 실패, 자동 조회 및 연결 유지 신호는 활동 시간과 인증을 연장하지 않습니다.

인증 이후 응답 전 로그아웃 또는 유휴 만료가 발생하면 이미 수락한 요청의 처리 결과를 유지하고 세션을 재발급하지 않습니다. 이후 인증이 필요한 요청은 401로 거절합니다. 회원은 재로그인 후 상태를 조회해 체결 여부를 확인합니다.

구글 공개키 조회와 소셜 로그인 제공자 API 요청은 연결 3초, 응답 읽기 5초로 제한합니다.

직접 접속에서는 전달 헤더를 사용하지 않습니다. 단일 Nginx 뒤에 배포할 때는 서버의 기존 활성 프로필에 `proxy`를 추가하고 `TRUSTED_PROXY_CIDR`에 BE가 실제로 연결을 받는 프록시 주소 범위만 지정합니다. 단일 IPv4 주소는 /32, IPv6 주소는 /128을 사용합니다. Nginx에서 `proxy_set_header X-Forwarded-For $remote_addr`와 `proxy_set_header X-Forwarded-Proto $scheme`으로 클라이언트가 보낸 값을 덮어쓰고 BE 포트 접근을 해당 프록시로 제한합니다. Tomcat이 접속 주소를 해석하며 손님과 소셜 로그인 모두 이 주소로 요청 한도를 구분합니다.

로그아웃하면 같은 로그인에서 발급한 모든 토큰과 WebSocket을 종료합니다. 회원이 다른 기기나 브라우저에서 새로 로그인하면 새 세션만 남고 같은 회원의 기존 세션과 연결된 WebSocket은 종료됩니다. 혼자 하기 방치 기준은 마지막 게임 활동 후 24시간입니다. 재인증한 회원은 GET /me와 /state로 복귀합니다. 손님은 쿠키를 잃으면 복귀할 수 없음을 입장 시 안내합니다. 단일 서버 기준으로 로그인 세션과 게임은 메모리에 두므로 재시작하면 모두 만료됩니다.

### 회원 기록 조회

회원 본인의 mode(SINGLE 또는 MULTI)별로 V8 적용 시점부터 시작한 FINISHED 결과만 집계합니다. page는 0부터, size는 1~100입니다. finishedAt은 epoch 밀리초입니다. records는 finishedAt 내림차순이고 동시 종료 시 game_players.id 내림차순입니다. 페이지 범위를 넘으면 빈 목록을 반환하며 통계는 그대로입니다. 손님은 LOGIN_REQUIRED, 회원의 잘못된 mode·page·size는 INVALID_REQUEST입니다. 각 행에 gameId, finishedAt, finalAsset, profit, returnRate, outcome, rank가 있습니다. 아직 결과 저장이 끝나지 않았다면 다음 조회부터 보일 수 있습니다.

원금은 5천만 원입니다. 손익은 최종 자산에서 원금을 뺀 금액이고 수익률은 손익을 원금으로 나눈 백분율입니다. 집계 대상 완료 판의 반올림 전 수익률을 산술평균합니다. MULTI는 공동 1등을 포함한 승리 수와 전체 판 대비 승률을 함께 표시합니다. 비율은 백분율 소수 둘째 자리까지 HALF_UP으로 반올림합니다. 기록이 없으면 최고 자산과 비율이 null이고 SINGLE은 wins, winRate, rank가 null입니다.

### 회원 이름과 로그인 수단 관리

- 회원과 손님 닉네임은 앞뒤 공백을 제거하고 NFC로 정규화한 뒤 유니코드 코드 포인트 기준으로 2~12자인지 검사한다. 가입, 조회, 변경에 같은 기준을 적용한다. GET /api/auth/nickname?nickname=이름에서 available을 조회하고 저장 시 DB에서 다시 검사한다. 조회는 서버가 확인한 접속 IP별로 최대 20건까지 연속 허용하고 초당 1건씩 회복한다. 로그인 한도와 독립적이며 초과하면 429 NICKNAME_RATE_LIMITED를 반환한다. 가입 중 중복이면 /enter?signup={provider}&loginError=NICKNAME_TAKEN으로 돌아간다. 남은 가입 대기 시간 안에 이름만 다시 입력한다.
- GET /api/me/account는 현재 이름, 다음 변경 가능 시각(최초 null), 연결된 공급자 목록을 반환한다. PATCH /api/me/nickname에 {"nickname":"새이름"}을 보낸다. 첫 변경은 즉시 가능하고 이후 7일 간격이다. 정규화 후 같은 이름이면 변경 기회를 소모하지 않고 기존 정보를 반환한다. 기존 이름이 정규화 후 2자 미만이어도 그대로 유지할 수 있으며 새 이름에는 길이 제한을 적용한다. 이때 변경 이력을 추가하거나 세션과 쿠키를 갱신하지 않는다. 대기실이나 게임에 있으면 변경할 수 없다. 이름이 실제로 바뀌면 모든 활성 세션의 이름을 바꾸고 요청한 브라우저 쿠키를 갱신한다. 과거 경기의 표시 이름은 유지한다.
- 손님은 회원 이름을 선점하지 않는다. 방 스냅샷 participants의 guest로 손님을 구분한다. 방에서 겹치는 표시 이름에는 번호를 붙인다.
- 회원이 방 밖에서 POST /api/auth/{provider}/link 또는 /unlink에 application/json으로 {}를 보낸다. provider는 작업 대상이며 소문자 google 또는 naver다. FE는 응답 authorizationUrl로 이동한다. 남길 계정을 먼저 인증하고 그 다음 대상 계정을 인증한다. 기존 콜백 주소를 재사용한다. 각 단계는 5분 한도이며 같은 세션에서만 유효하다. 구글은 계정 선택을 요청하며 비밀번호 재입력을 보장하지 않는다.
- 인증 후 /enter?account=confirm으로 돌아온다. GET /api/auth/account/pending에서 operation, provider, sourceNickname, confirmation을 받는다. LINK는 미가입 계정 연결, UNLINK는 연결 해제, MERGE는 기존 두 회원의 통합이다. MERGE는 현재 이름을 유지하고 상대 계정 기록까지 합치며 이후 연결을 해제해도 기록은 분리되지 않는다고 안내한다. 이름과 이메일로 자동 통합하지 않는다.
- 사용자가 확인한 뒤 POST /api/auth/account/confirm에 JSON으로 조회한 operation과 confirmation을 보낸다. 확인값은 한 번만 사용한다. 성공 시 해당 회원의 다른 세션과 통합된 회원의 기존 세션을 종료한다. 마지막 로그인 수단은 해제할 수 없다. 양쪽 중 하나라도 방에 있거나 두 회원이 같은 판에 참여한 기록이 있으면 통합하지 않는다. 연결 해제는 게임 서비스 내부 연결만 해제한다.
- 단일 서버에서 참가 회원별로 게임 시작부터 비동기 저장 및 재시도 종료까지 추적한다. 방을 나와도 양쪽 중 하나의 결과가 저장 중이면 통합을 보류하고 409 ACCOUNT_RESULT_PENDING을 반환한다. 남은 유효 시간 안에 같은 확인값으로 다시 요청할 수 있다. 저장 후 같은 판 참가가 확인되면 ACCOUNT_OVERLAP으로 거절한다. 게임 시작 취소나 저장 최종 실패 시 대기는 해제된다. DB에 남지 않은 판은 이력 비교에서 제외된다.
- 내 기록의 집계와 페이지 조회는 대표 번호와 통합한 과거 회원 번호를 UNION ALL로 모아 game_players의 회원·모드 인덱스로 조회할 수 있게 한다.
- 실패 코드는 400 INVALID_REQUEST, 401 UNAUTHENTICATED, 403 LOGIN_REQUIRED 또는 ACCOUNT_VERIFICATION_FAILED, 409 NICKNAME_TAKEN, NICKNAME_COOLDOWN, ACCOUNT_IN_ROOM, ACCOUNT_RESULT_PENDING, ACCOUNT_OVERLAP, ACCOUNT_CONFLICT, LAST_PROVIDER다. 소셜 콜백 실패 시 /enter?loginError=코드로 돌아간다.

### 소셜 로그인 흐름

1. FE는 닉네임 없이 GET /api/auth/{provider}/login으로 이동합니다. provider는 naver 또는 google입니다. 로그인 유지는 기본으로 끄고 선택한 경우에만 remember=true를 전달합니다.
2. BE는 무작위 state, 브라우저 확인용 HttpOnly 쿠키, 제공자를 5분간 연결합니다. 로그인 재시도 시 같은 브라우저의 이전 요청은 교체합니다. 시작할 때 받은 returnTo는 /enter, /solo, /join/초대코드만 허용합니다.
3. `GET /api/auth/{provider}/callback`에서 쿠키·제공자·state와 만료를 검사하고 일회용 요청을 소비합니다. 코드를 교환한 뒤 제공자별 식별자를 확인합니다. 토큰과 프로필 원문은 저장하지 않습니다.
4. (oauth_provider, oauth_id)가 일치하는 기존 회원은 바로 로그인합니다. 최초 가입자만 새 일회용 쿠키를 받고 /enter?signup=naver 또는 /enter?signup=google로 이동합니다. FE가 2~12자의 게임 닉네임을 POST /api/auth/{provider}/signup에 폼으로 보냅니다. 입력 오류는 /enter?signup={provider}&loginError=NICKNAME_REQUIRED로 돌아오며 5분 안에 재입력할 수 있습니다. 가입 전에는 게임용 회원 쿠키를 발급하지 않습니다. 성공하면 게임 인증 쿠키를 발급하고 returnTo로 이동합니다. 이메일이나 닉네임이 같아도 계정은 합치지 않습니다.
5. 실패하면 /enter?loginError=오류코드 로 돌아갑니다. FE는 NICKNAME_REQUIRED면 입력칸에 초점을 두고, INVALID_STATE·INVALID_RETURN·LOGIN_CANCELLED·UNAUTHENTICATED는 재시작을 안내합니다. LOGIN_RATE_LIMITED·LOGIN_CAPACITY·LOGIN_UNAVAILABLE·SOCIAL_LOGIN_UNAVAILABLE은 잠시 후 재시도를 안내합니다. 외부 오류 원문과 코드는 화면에 전달하지 않습니다.

| 공급자 | 식별 및 로그인 동작 | 환경 변수 |
| --- | --- | --- |
| [네이버](https://developers.naver.com/docs/login/devguide/devguide.md) | /v1/nid/me의 response.id. auth_type=reauthenticate 재인증 | NAVER_CLIENT_ID, NAVER_CLIENT_SECRET, NAVER_REDIRECT_URI |
| [구글](https://developers.google.com/identity/openid-connect/openid-connect) | ID 토큰의 서명·발급자·대상·만료·nonce 검증 후 sub 사용. openid 범위로 요청하며 prompt=select_account는 계정 선택만 요청 | GOOGLE_CLIENT_ID, GOOGLE_CLIENT_SECRET, GOOGLE_REDIRECT_URI |

각 공급자 콘솔에 해당 환경의 콜백 주소를 등록합니다. 설정이 빠진 공급자만 비활성화합니다. 게임 로그아웃 후에도 외부 서비스의 로그인 상태는 남을 수 있습니다.

신규 손님 발급과 소셜 로그인 시작은 서로 독립적으로 주소당 최대 60회까지 연속 허용한 뒤 30초에 1회씩 회복합니다. 각 종류별로 최대 10,000개 주소를 보관하며, 모두 회복된 주소는 30초마다 제거합니다. 서버가 확인한 연결 주소만 사용합니다. 프록시 환경에서는 신뢰하는 프록시가 실제 접속 주소를 전달하도록 서버를 설정하고 프록시에서도 요청을 제한해야 합니다. 주소가 같게 보이면 여러 사용자가 한도를 공유합니다.

서버 한 대의 초기 상한은 손님 10,000세션, 회원 10,000세션, 인증·가입 대기 합계 1,000건입니다. 부하 측정 후 if1997.auth.max-guest-sessions, max-member-sessions, max-pending-logins로 조정합니다. 한도에 도달하면 기존 사용자를 내보내지 않고 신규 발급을 거절합니다. 만료된 로그인은 1초, 대기 요청은 30초 주기로 정리합니다.

### 손님

- `POST /api/auth/guest`에 닉네임을 보내면 새 guestId(UUID)를 담은 JWT를 받습니다. 유효 기간은 24시간이고, 게임 활동이 있으면 위 규칙대로 늘어납니다.
- 쿠키가 남아 있는 동안에는 새로고침해도 같은 손님으로 남아 자기 자리로 돌아옵니다.
- 손님이 나중에 로그인해도 손님 시절 기록은 옮기지 않습니다.

### WebSocket 인증

프론트와 API를 같은 도메인(Nginx 뒤)에 두면 핸드셰이크 때 쿠키가 자동으로 갑니다. 핸드셰이크 인터셉터에서 JWT를 읽어 Principal을 넣고, `/user/queue`는 이 Principal 이름으로 보냅니다. `/topic/rooms/{roomId}`를 구독할 때는 그 방의 참가자인지 확인합니다.

### 권한

| 할 수 있는 일 | 회원 | 손님 | 검사 위치 |
| --- | --- | --- | --- |
| 혼자 하기 | 가능 | 가능 |  |
| 초대받은 방에 들어가기 | 가능 | 가능 |  |
| 같이 하기 방 만들기 | 가능 | 안 됨 | POST /rooms (mode=MULTI) |
| 서버에서 회원 기록 조회 | 가능 | 안 됨 | GET /me/stats |
| 순위표에 오르기 | 가능 | 안 됨 | user\_id가 null인 행은 순위표 집계에서 빠짐 |
- 닉네임은 2\~12자입니다. 한 방 안에서 같은 이름이 있으면 두 번째 사람부터 `손님#2`, `손님#3`처럼 지금 방에 없는 가장 작은 번호를 붙입니다. 처음 들어온 사람은 번호 없이 그대로 씁니다. 12자 제한은 원래 닉네임에만 적용합니다.
- 초대 코드는 대소문자를 바꾸지 않고 그대로 비교합니다.
- 한 사람은 혼자 하기와 함께 하기에 각각 한 방씩 참여할 수 있습니다. 같은 모드에서만 중복 배정을 거절합니다. 혼자 하기에서 나가도 기존 판이 유지되며, 새 게임을 고르면 해당 방만 포기합니다(`POST /rooms/{roomId}/abandon`). 클라이언트는 `GET /me`의 single 또는 multi로 선택한 모드의 방과 게임을 확인하고 `GET /games/{gameId}/state`로 복원합니다. 계정 변경 제한은 어느 쪽이든 배정이 있으면 유지합니다.

## 고민할 점

가장 위험한 것은 세 가지입니다. 같은 방 안에서 동시에 일어나는 일, 미래 가격 유출, 그리고 밸런스입니다. 앞의 둘은 구조로 막고, 밸런스는 검증 규칙과 플레이 테스트로 맞춥니다.

### 실시간과 정합성

| 고민 | 왜 문제인가 | 제안 |
| --- | --- | --- |
| 단계 전환 경쟁 | 타이머 종료와 마지막 "준비 완료"가 동시에 오면 턴이 두 번 넘어갈 수 있음 | 방 단위 락 안에서만 상태 변경. 전환 요청에 phaseVersion을 담고, 현재 값과 다르면 무시 |
| 마감 직전 주문 | 클라이언트 화면은 1초 남았는데 서버에서는 이미 마감 | 서버는 방 잠금을 얻은 뒤 이미 처리한 주문이면 기존 응답을 반환하고, 새 일반 주문은 장부가 `TRADING`일 때만 허용. 타이머와 주문이 겹치면 잠금 안에서 처리된 순서가 기준이며, 함께 하기에서 FE는 `PHASE_CLOSED`를 받으면 상태를 다시 조회 |
| 주문 중복 | 더블클릭, 네트워크 재시도 | clientOrderId로 같은 요청은 한 번만 처리 |
| 게임 중 나가기 | 자리를 지우면 자리 번호로 묶인 장부와 순위가 깨짐 | 게임 중에는 자리를 유지하고 연결 상태만 갱신. 대기실 퇴장은 자리 반납, 혼자 하기 포기는 해당 판 정리 |
| 이벤트 순서 | 주문 응답과 WebSocket 이벤트의 도착 순서가 뒤바뀜 | 포트폴리오는 REST 응답을 기준으로, 방 상태는 seq 순서대로 반영 |
| 개인 이벤트와 seq | 소문 같은 개인 이벤트가 방 seq를 쓰면 다른 사람에게는 번호가 빈 것처럼 보임 | 소문과 주간 자산만 자리별 순번을 공유하고 채팅 오류는 항상 seq=0 |
| 서버 재시작 | 메모리의 방이 모두 사라짐 | 진행 중인 판은 DB에 저장하지 않아 재시작 후 복원할 수 없음. 배포는 진행 중인 판이 없을 때 실시 |

### 치팅과 정보 노출

| 고민 | 왜 문제인가 | 제안 |
| --- | --- | --- |
| 미래 주가 | 응답에 미래 가격이 있으면 개발자 도구로 볼 수 있음 | GameScript는 서버 밖으로 나가지 않음. 공개된 주봉까지만 보냄 |
| 소문 진위 | 응답에 진짜 여부를 넣으면 비밀 소문 재미가 사라짐 | truth 필드는 결과 화면 전까지 보내지 않음 |
| 다른 사람 포트폴리오 | 보유 주식이 보이면 거짓말을 바로 들킴 | 주간 자산과 보유 내역은 본인만 조회. 매 턴 52주차에 참가자별 총자산과 순위를 방에 공개 |
| 가격 조작 | 클라이언트가 가격을 보내면 바꿀 수 있음 | 주문에 가격을 받지 않음 |

### 게임 규칙을 코드로 옮길 때

| 고민 | 왜 문제인가 | 제안 |
| --- | --- | --- |
| 수수료 반올림 | 0.1%가 원 단위로 안 떨어짐 | 서버가 정수 연산으로 원 단위 올림 후 체결. FE는 같은 올림 규칙을 적용해 주문 가능 수량, 예상 수수료와 결제·수령액을 표시 |
| 부도 종목 | 0원이 된 뒤 사고팔 수 있는지 기획서에 없음 | 부도 이후 거래 정지, 차트에는 0원으로 표시 |
| 현금만 들고 있기 | 위기 동안 현금이 가장 안전해서 이길 수 있음 | 검증 규칙으로 회복기를 보장하고, 플레이 테스트로 현금 전략이 이기는지 확인 |
| 나간 사람의 준비 상태 | 끊긴 사람을 기다리면 게임이 멈춤 | 준비 완료는 접속 중인 사람만 셈 |
| 혼자 하기의 방치 | 시간 제한이 없어 방이 영원히 남음 | 마지막 입력(게임 시작, 주문, 준비 완료, 배속 변경, 긴급 매도) 후 24시간이 지나면 방을 정리하고 ROOM\_CLOSED(reason=IDLE)를 보냄. 그 전에 새 게임을 하려면 플레이어가 포기(`POST /rooms/{roomId}/abandon`)해서 방을 정리함(reason=ABANDONED). 입력을 받는 모듈(4, 8)이 `RoomContext.recordActivity`를 부름. 방치든 포기든 정리된 판은 기록 없이 사라지며 games에 저장하지 않음(ABORTED도 남기지 않음). 게임 중이었다면 4가 `onGameEnd(aborted=true)`를 부르고, 10a는 혼자 하기의 aborted 판을 저장하지 않음 |
| 동점 | 자산이 같으면 순위가 정해지지 않음 | 공동 순위로 처리. 밀집 순위라 다음 순위를 건너뛰지 않음(1, 1, 2) |

### 콘텐츠와 일정

- **뉴스와 소문 문구 수** — 뉴스는 대상(시장 전체, 유망 업종 분류 3개, 회사 9개) × 방향 2개 × 세기 3단계로 78가지 조합입니다. 소문은 회사 9개 × 방향 2개로 18가지입니다. AI로 미리 만들어 JSON에 저장하고, 서버는 시작할 때 조합마다 문구가 3개 이상인지 검사합니다. 이 최소 개수만으로 한 판 안에서 같은 문구가 다시 나오지 않는다고 보장할 수는 없습니다.
- **회사 이름**: 기획서대로 실제 회사와 겹치는지 확인해야 합니다. 바뀌어도 코드는 그대로 두도록 company code(예: NEULBOM)는 이름과 분리합니다.
- **초기 계약 합의** — 개발 첫날 오전에 REST 응답과 WebSocket 이벤트 형식을 고정하고 화면 개발용 샘플 JSON을 함께 두는 것이 초기 계획이었습니다. 현재 계약은 모듈별 API 표와 응답·이벤트 타입을 함께 확인합니다.

### 배포

- EC2 1대에서 Docker Compose로 Nginx, Spring Boot, PostgreSQL을 함께 띄우는 것이 가장 단순합니다.
- Nginx에서 `/ws` 경로에 `Upgrade`, `Connection` 헤더를 넘기고, 유휴 시간 제한을 하트비트(10초)보다 길게 둡니다.
- 로드 밸런서를 쓰면 WebSocket 유휴 시간 제한도 늘려야 합니다. 서버를 2대 이상으로 늘리면 메모리 방 구조가 깨지므로 이번에는 1대로 고정합니다.

### 현재 적용한 규칙과 미결정 사항

- [x] 다른 참가자의 총자산과 순위는 매 턴 52주차에 공개합니다. 주간 평가액은 본인에게만 전송합니다.
- [x]  소문이 진짜일 확률 — 75%(충돌이 없을 때). 같은 해 같은 회사에 방향이 엇갈린 소문이 동시에 있으면 동전 던지기로 진짜 방향 하나가 100% 정해짐
- [ ]  돌발 사건 힌트가 맞을 확률 — 가격 반영은 구현됐지만 알림·힌트(F6-7) 자체가 아직 없어 미정
- [x]  부도 기준선과 부도 가능한 회사 — 기준선은 처음 가격의 10%를 반올림한 값(최소 1원). 종가가 기준선 이하이면 부도. 부도 가능한 회사는 제한 없음(9개 중 누구나 부도 가능, 단 검증 규칙상 한 판에 최대 2개)
- [x]  혼자 하기는 뉴스 공개 직후 무제한 매매 시작. 지켜보기는 1배속 25초, 2배속 12.5초 유지
- [ ] 현금에 이자를 줄지 결정합니다. 현재는 이자를 지급하지 않으며 현금 보유 전략의 유불리는 별도로 검증합니다.
- [x] 손님도 정상 종료한 판의 참가자와 거래를 DB에 저장합니다. 회원 통계와 순위표에서는 제외하며 로그인해도 이전하지 않습니다.
- [x] 채팅은 방마다 최근 50개만 메모리에 보관하고 DB에 저장하지 않습니다.
- [x] 주봉 차트는 FE의 `PriceChart.tsx`에서 SVG로 그립니다.

## 초기 구현 순서와 역할 분담

> 아래 일정과 체크리스트는 개발 초기의 계획입니다. 현재 실행 방법은 [README](./README.md), 구조와 적용 후 검증은 [아키텍처](./ARCHITECTURE.md)를 따릅니다.

4일 동안 다섯 단계로 구현하고, 세 명이 16개 모듈을 나눠 맡습니다. 순서는 모듈이 다른 모듈에 기대는 정도(의존성)로 정했고, 분담은 세 명이 백엔드 역량의 축마다 하나 이상씩 경험하도록 정했습니다.

### 구현 순서

| 단계 | 모듈 | 통과 기준 |
| --- | --- | --- |
| 0. 약속 정하기 (1일차 오전, 셋이 함께) | 공통 뼈대, 모듈 사이 인터페이스, DB 스키마, 메시지 모양, 템플릿 형식 | 인터페이스와 가짜 구현이 커밋됨 |
| 1. 의존 없는 모듈 (1일차) | 1 인증(손님 토큰), 2 게이트웨이, 화면 공통 틀, 3 방·대기실, 5 주가 엔진, 7 콘텐츠 데이터, 14 Compose·CI | 두 브라우저가 같은 방에 보이고, 엔진이 seed로 대본을 만듦 |
| 2. 한 판 돌리기 (2일차) | 4 게임 루프, 6 시장 공개, 8 주문·포트폴리오, 9 순위·결과 | 두 명이 10턴을 끝까지 플레이함 |
| 3. 저장과 공개 (3일차) | 10a 결과 저장, 10b 기록·순위표, 11 채팅, 12 스냅샷(새로고침), 1 소셜 로그인, 14 EC2 배포 | 외부 링크로 들어와 한 판을 하고, 기록이 남음 |
| 4. 운영과 마무리 (4일차) | 14 자동 배포, 15 모니터링·로깅, 16 부하 테스트와 개선, 밸런스 조정 | 대시보드와 부하 테스트 결과가 남음 |
| 남으면 (P2) | 8 긴급 매도, 12 재접속, 6 돌발 사건 |  |

위 표는 3명이 4일 동안 진행하기로 한 단계별 작업과 일자별 통과 기준입니다.

2일차 통과 기준(두 명이 10턴을 끝까지)이 가장 중요합니다. 일정이 밀리면 최대 수량, 방 정리 같은 편의 기능과 소셜 로그인보다 한 판이 끝까지 도는 것을 먼저 챙깁니다.

### 담당 나누기

각자 맡은 모듈의 화면까지 직접 만듭니다. 담당자 이름은 팀에서 정합니다.

| 담당 | 이름 | 맡는 모듈 | 만드는 화면 | 얻어가는 경험 |
| --- | --- | --- | --- | --- |
| 1 | 김동욱 | 1 인증, 2 WebSocket 게이트웨이, 8 주문·포트폴리오, 16 부하 테스트 | 화면 공통 틀(라우팅, WebSocket 연결, 상태 저장소), 첫 화면·로그인, 사고팔기 패널, 내 자산 | 실시간 통신, 인증·보안, 정합성과 멱등성, 성능 측정과 개선. |
| 2 | 서청원 | 3 방·대기실, 4 게임 루프, 9 순위·결과, 10b 기록 조회·순위표, 11 채팅, 14 배포·CI/CD | 메인, 대기실, 게임 화면 배치·남은 시간·준비 버튼, 채팅창, 순위·결과, 내 기록·순위표 | 동시성 제어, 상태 머신, 전송 속도 제한, 쿼리 최적화, 배포 자동화 |
| 3 | 노신영 | 5 주가 엔진, 6 시장 공개, 7 콘텐츠 데이터, 10a 결과 저장, 12 스냅샷·재접속, 15 모니터링·로깅 | 주봉 차트, 뉴스(신문), 소문(삐삐), 회사 정보 | 도메인 모델링, 이벤트 기반 설계, 트랜잭션, 상태 동기화와 장애 복구, 관측 가능성 |

축별로 고르게 나뉘었는지 확인하면 아래와 같습니다. 세 명 모두 네 축에 하나 이상씩 모듈을 갖습니다.

| 담당 | 실시간·동시성 | 데이터·보안 | 인프라·운영 | 도메인 로직 |
| --- | --- | --- | --- | --- |
| 1 | 2 게이트웨이, 8 주문 | 1 인증(users) | 16 부하 테스트 | 8 체결 규칙 |
| 2 | 3 방, 4 게임 루프, 11 채팅 | 10b 기록 조회 | 14 배포 | 9 순위·결과 |
| 3 | 12 스냅샷·재접속 | 10a 결과 저장 | 15 모니터링 | 5 엔진, 6 시장 공개 |
- **2와 16이 같은 담당인 이유**: 부하 테스트에서 찾은 병목은 대부분 게이트웨이에서 나옵니다. 같은 사람이 맡아야 "측정하고, 원인을 찾고, 고쳤다"까지 이어집니다.
- **10a와 10b를 나눈 이유**: 데이터 축을 두 사람이 나눠 갖기 위해서입니다. 10a는 쓰기(트랜잭션), 10b는 읽기(쿼리 최적화)만 맡습니다.
- **양의 차이**: 담당 2의 게임 루프가 가장 크고 어렵습니다. 대신 9와 11은 작습니다. 담당 3은 모듈 수가 많지만 7과 10a가 가볼습니다.
- **남으면 맡을 P2**: 담당 1은 긴급 매도, 담당 3은 재접속과 돌발 사건을 맡습니다. 담당 2는 게임 루프가 무거운 만큼 P2를 맡지 않습니다.

### 주인이 없던 일

모듈만 나누면 아무도 맡지 않는 일이 생기고, 그 일들이 마지막 날 터집니다. 아래처럼 주인을 정해 둡니다.

| 일 | 왜 문제인가 | 주인 |
| --- | --- | --- |
| 화면 공통 틀 | 라우팅, WebSocket 연결, 상태 저장소가 없으면 아무도 자기 화면을 붙일 수 없음 | 담당 1 (단계 1). 상태 저장소는 모듈별 slice로 나누고, 각자 자기 이벤트 처리 함수를 등록함 |
| 공통 뼈대 | Spring 프로젝트 구조, 공통 오류 응답과 예외 처리기, `application.yml`, Swagger는 모두가 씀 | 셋이 함께 (단계 0) |
| Security·CORS 설정 | 1 인증과 2 게이트웨이가 동시에 건드리기 쉬움 | 담당 1 (1 인증) |
| 방 락 | 4, 6, 8, 11, 12가 모두 `withLock`을 씀 | 담당 2 (3 방·대기실) |
| 모듈 사이 연결 | 주문 → 순위 → 결과 저장(8 → 9 → 10a)처럼 한 흐름이 세 사람에 걸쳐 있어, 각자의 단위 테스트는 통과해도 이어 붙이면 깨질 수 있음 | 부르는 쪽이 통합 테스트를 맡음. 4 게임 루프 담당(담당 2)이 6·8·9·10a를, 12 스냅샷 담당(담당 3)이 SnapshotPart를 붙인 테스트를 씀 |

### 함께 지킬 규칙

| 규칙 | 내용 |
| --- | --- |
| 매일 통합 | 하루 한 번 정해진 시각에 main에 합치고, 그날의 통과 기준을 셋이 직접 플레이해서 확인함 |
| 인터페이스 변경 | 단계 0에서 정한 파일을 바꿀 때는 PR에 셋 모두를 리뷰어로 걸음 |
| 교차 리뷰 | 각자 다른 사람의 PR을 하나 이상 리뷰함. 직접 만들지 않은 모듈도 코드로 이해하게 됨 |
| 끝에서 끝까지 시나리오 | 입장 → 10턴 → 결과 저장까지 이어지는 테스트를 하나 만들고, 매일 통합할 때 돌림. 주인은 돌아가며 맡음 |

### 1일차 오전에 셋이 함께 할 것

- [ ]  레포, Spring Boot·React 뼈대, 공통 오류 응답, `application.yml`
- [ ]  "모듈 사이 인터페이스" 표의 인터페이스를 코드로 커밋
- [ ]  DB 스키마 마이그레이션과 REST·WebSocket 메시지 샘플 JSON
- [ ]  뉴스·소문 템플릿 형식 (5 엔진의 사건 형식과 맞춤)
- [ ]  각자 맡은 인터페이스의 가짜 구현 커밋
- [ ]  브랜치 규칙과 매일 합치는 시각
