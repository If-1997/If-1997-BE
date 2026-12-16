CREATE TABLE user_oauth_accounts (
    user_id BIGINT NOT NULL REFERENCES users(id),
    oauth_provider VARCHAR(20) NOT NULL,
    oauth_id VARCHAR(255) NOT NULL,
    PRIMARY KEY (oauth_provider, oauth_id),
    UNIQUE (user_id, oauth_provider)
);

INSERT INTO user_oauth_accounts (user_id, oauth_provider, oauth_id)
SELECT id, oauth_provider, oauth_id FROM users;

ALTER TABLE users ADD COLUMN nickname_key VARCHAR(64);
ALTER TABLE users ADD COLUMN nickname_changed_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE users ADD COLUMN merged_into BIGINT REFERENCES users(id);
CREATE INDEX idx_users_merged_into ON users(merged_into);

CREATE TABLE nickname_history (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id),
    old_name VARCHAR(12) NOT NULL,
    new_name VARCHAR(12) NOT NULL,
    changed_at TIMESTAMP WITH TIME ZONE NOT NULL
);

-- 기존 닉네임 표기는 유지한다. NFC와 대소문자를 통일한 키로 중복을 판정한다.
UPDATE users SET nickname_key = lower(normalize(trim(nickname)));

-- 가입순으로 첫 회원을 남긴다. 이미 쓰는 '회원N'을 먼저 제외하고 빈 번호를 배정한다.
-- 기존 이름 수와 중복으로 바꿀 이름 수의 합은 전체 회원 수를 넘지 않는다.
INSERT INTO nickname_history (user_id, old_name, new_name, changed_at)
WITH ranked AS (
    SELECT id, nickname, created_at,
           row_number() OVER (PARTITION BY nickname_key ORDER BY created_at, id) AS occurrence
    FROM users
), duplicates AS (
    SELECT id, nickname, row_number() OVER (ORDER BY created_at, id) AS seq
    FROM ranked WHERE occurrence > 1
), candidates AS (
    SELECT row_number() OVER (ORDER BY id) AS num FROM users
), available_names AS (
    SELECT '회원' || num AS replacement, row_number() OVER (ORDER BY num) AS seq
    FROM candidates c
    WHERE NOT EXISTS (SELECT 1 FROM users u WHERE u.nickname_key = '회원' || c.num)
)
SELECT d.id, d.nickname, a.replacement, CURRENT_TIMESTAMP
FROM duplicates d JOIN available_names a ON a.seq = d.seq;

UPDATE users SET nickname = (SELECT new_name FROM nickname_history WHERE user_id = users.id)
WHERE id IN (SELECT user_id FROM nickname_history);
UPDATE users SET nickname_key = nickname WHERE id IN (SELECT user_id FROM nickname_history);

ALTER TABLE users ADD CONSTRAINT uq_member_nickname UNIQUE(nickname_key);
ALTER TABLE users ADD CONSTRAINT chk_member_identity CHECK (
    (merged_into IS NULL AND nickname_key IS NOT NULL)
    OR (merged_into IS NOT NULL AND merged_into <> id AND nickname_key IS NULL)
);

ALTER TABLE users ALTER COLUMN oauth_provider DROP NOT NULL;
ALTER TABLE users ALTER COLUMN oauth_id DROP NOT NULL;
ALTER TABLE users ADD CONSTRAINT chk_oauth_pair CHECK (
    (oauth_provider IS NULL AND oauth_id IS NULL)
    OR (oauth_provider IS NOT NULL AND oauth_id IS NOT NULL AND merged_into IS NULL)
);
