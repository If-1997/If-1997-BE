-- 12자 닉네임이 10명 모두 같을 때 마지막 참가자의 표시 이름은 15자다.
ALTER TABLE game_players ALTER COLUMN nickname TYPE VARCHAR(15);
