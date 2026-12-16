package com.sunnytech.api.member.repository;

import org.springframework.stereotype.Repository;

@Repository
public class MemberLoginRepository {
  private final MemberLoginMapper mapper;

  MemberLoginRepository(MemberLoginMapper mapper) {
    this.mapper = mapper;
  }

  public LoginCredentials find(String email) {
    return mapper.findByEmail(email);
  }

  public record LoginCredentials(long id, String email, String hash, String role, String status) {
    @Override
    public String toString() {
      return "LoginCredentials";
    }
  }
}
