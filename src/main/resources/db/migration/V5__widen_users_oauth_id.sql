-- Google OIDC sub는 최대 255자. 공급자와 원본 식별자의 복합 유일 제약은 유지한다.
ALTER TABLE users ALTER COLUMN oauth_id TYPE VARCHAR(255);
