-- 이미 적용된 V6의 이력은 보존한다. 통합된 회원의 NULL 키와 과거 경기 기록은 건드리지 않는다.
-- Java String.strip()과 같은 공백 목록이다. NBSP(U+00A0, U+2007, U+202F)는 포함하지 않는다.
-- Locale.ROOT에 맞춰 PostgreSQL은 ICU 중립 로케일(und-x-icu)을 사용한다.
-- H2는 COLLATE 구문이 없어 테스트에서만 빈 문자열을 주입한다.
CREATE TEMPORARY TABLE v7_names AS
SELECT id, nickname, created_at,
       lower(normalize(btrim(nickname,
           U&'\0009\000A\000B\000C\000D\001C\001D\001E\001F\0020\1680\2000\2001\2002\2003\2004\2005\2006\2008\2009\200A\2028\2029\205F\3000'
       )) ${nicknamecollation}) AS new_key
FROM users
WHERE merged_into IS NULL;

CREATE UNIQUE INDEX v7_names_id ON v7_names(id);
CREATE INDEX v7_names_key ON v7_names(new_key);

-- 같은 키는 먼저 가입한 회원이 유지한다. 후보 번호에서 기존 이름을 먼저 제외한다.
CREATE TEMPORARY TABLE v7_renames AS
WITH ranked AS (
    SELECT id, created_at, row_number() OVER (PARTITION BY new_key ORDER BY created_at, id) AS occurrence
    FROM v7_names
), duplicates AS (
    SELECT id, row_number() OVER (ORDER BY created_at, id) AS seq
    FROM ranked WHERE occurrence > 1
), candidates AS (
    SELECT '회원' || row_number() OVER (ORDER BY id) AS label, id FROM v7_names
), available_names AS (
    SELECT label, row_number() OVER (ORDER BY id) AS seq
    FROM candidates c WHERE NOT EXISTS (SELECT 1 FROM v7_names n WHERE n.new_key = c.label)
)
SELECT d.id, a.label FROM duplicates d JOIN available_names a ON a.seq = d.seq;

CREATE UNIQUE INDEX v7_renames_id ON v7_renames(id);

INSERT INTO nickname_history (user_id, old_name, new_name, changed_at)
SELECT n.id, n.nickname, r.label, CURRENT_TIMESTAMP
FROM v7_names n JOIN v7_renames r ON n.id = r.id;

-- 키가 서로 바뀌는 경우에도 유일성 제약을 유지한다. 임시 키는 닉네임 최대 길이를 넘긴다.
UPDATE users SET nickname_key = 'v7_temporary_key_' || id
WHERE id IN (SELECT n.id FROM v7_names n JOIN users u ON u.id = n.id WHERE u.nickname_key <> n.new_key)
   OR id IN (SELECT id FROM v7_renames);

UPDATE users SET nickname = (SELECT label FROM v7_renames r WHERE r.id = users.id),
                 nickname_changed_at = NULL
WHERE id IN (SELECT id FROM v7_renames);

UPDATE users SET nickname_key = COALESCE(
    (SELECT label FROM v7_renames r WHERE r.id = users.id),
    (SELECT new_key FROM v7_names n WHERE n.id = users.id)
)
WHERE nickname_key = 'v7_temporary_key_' || id;

DROP TABLE v7_renames;
DROP TABLE v7_names;
