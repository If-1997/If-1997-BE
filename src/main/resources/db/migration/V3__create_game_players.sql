-- user_id는 논리적으로 users(id)를 가리키지만 REFERENCES 제약은 걸지 않는다 — 아직 이 저장소 어디에도
-- users에 INSERT하는 코드가 없어서(카카오 로그인 미구현), 10a가 FK로 걸어 두면 실제 회원이 한 명이라도
-- 섞인 판을 저장할 때 그 판 전체(다른 손님들의 기록까지)가 트랜잭션 통째로 롤백되고 조용히 사라진다
-- (onGameEnd 호출자는 리스너 예외를 로그만 남기고 삼킨다). 회원 존재 검증은 users를 실제로 쓰는 쪽(모듈 1)의 몫이다.
CREATE TABLE game_players (
    id BIGSERIAL PRIMARY KEY,
    game_id UUID NOT NULL REFERENCES games (id),
    seat SMALLINT NOT NULL,
    user_id BIGINT,
    guest_id UUID,
    -- 원래 닉네임은 2~12자지만, 방 안에서 겹치면 Room.uniqueNickname()이 "#2"~"#4"(방 정원 4명)를
    -- 붙인다(PRD "닉네임은 2~12자... 12자 제한은 원래 닉네임에만 적용") — 여기 저장하는 건 그 표시용
    -- 이름이라 최대 14자다. 12로 두면 겹친 판 저장이 제약 위반으로 실패해 그 판 전체가 롤백된다
    -- (리뷰에서 지적됨).
    nickname VARCHAR(14) NOT NULL,
    mode VARCHAR(10) NOT NULL,
    final_cash BIGINT NOT NULL,
    final_asset BIGINT NOT NULL,
    rank SMALLINT NOT NULL,
    outcome VARCHAR(10) NOT NULL,
    finished_connected BOOLEAN NOT NULL,
    CONSTRAINT uq_game_players_game_seat UNIQUE (game_id, seat),
    CONSTRAINT chk_game_players_user_xor_guest CHECK ((user_id IS NULL) <> (guest_id IS NULL))
);

CREATE INDEX idx_game_players_user_mode ON game_players (user_id, mode);
CREATE INDEX idx_game_players_mode_asset ON game_players (mode, final_asset DESC);
