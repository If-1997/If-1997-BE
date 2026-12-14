CREATE TABLE game_players (
    id BIGSERIAL PRIMARY KEY,
    game_id UUID NOT NULL REFERENCES games (id),
    seat SMALLINT NOT NULL,
    user_id BIGINT REFERENCES users (id),
    guest_id UUID,
    nickname VARCHAR(12) NOT NULL,
    mode VARCHAR(10) NOT NULL,
    final_cash BIGINT NOT NULL,
    final_asset BIGINT NOT NULL,
    rank SMALLINT NOT NULL,
    outcome VARCHAR(10) NOT NULL,
    finished_connected BOOLEAN NOT NULL,
    CONSTRAINT uq_game_players_game_seat UNIQUE (game_id, seat)
);

CREATE INDEX idx_game_players_user_mode ON game_players (user_id, mode);
CREATE INDEX idx_game_players_mode_asset ON game_players (mode, final_asset DESC);
