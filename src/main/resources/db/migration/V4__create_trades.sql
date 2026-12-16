CREATE TABLE trades (
    id BIGSERIAL PRIMARY KEY,
    game_id UUID NOT NULL REFERENCES games (id),
    seat SMALLINT NOT NULL,
    turn SMALLINT NOT NULL,
    week SMALLINT,
    company_code VARCHAR(20) NOT NULL,
    side VARCHAR(10) NOT NULL,
    quantity INT NOT NULL,
    price BIGINT NOT NULL,
    fee BIGINT NOT NULL,
    emergency BOOLEAN NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
