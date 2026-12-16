package com.if1997.domain.room.invite;

/** 초대 코드 후보를 하나 만든다. 다른 방과 겹치는지는 RoomRegistry가 판단한다. */
public interface InviteCodeGenerator {

	String generate();
}
