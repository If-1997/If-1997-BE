CREATE TABLE games (
    id UUID PRIMARY KEY,
    mode VARCHAR(10) NOT NULL,
    seed BIGINT,
    crisis VARCHAR(10),
    recovery VARCHAR(10),
    boom_sector VARCHAR(10),
    status VARCHAR(10) NOT NULL,
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    finished_at TIMESTAMP WITH TIME ZONE NOT NULL
);
