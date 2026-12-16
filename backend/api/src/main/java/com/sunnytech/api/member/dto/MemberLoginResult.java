package com.sunnytech.api.member.dto;

import java.io.Serializable;

public record MemberLoginResult(long memberId, String email, String role) implements Serializable {}
