package com.sunnytech.api.member.service;

import com.sunnytech.api.member.dto.MemberLoginResult;
import com.sunnytech.api.member.repository.MemberLoginRepository;
import java.util.Locale;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class MemberLoginService {
  private final MemberLoginRepository members;
  private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
  private final String dummyHash = encoder.encode("unused dummy login value");

  MemberLoginService(MemberLoginRepository members) {
    this.members = members;
  }

  public String normalizeEmail(String email) {
    return email.strip().toLowerCase(Locale.ROOT);
  }

  public MemberLoginResult authenticate(String email, String password) {
    if (email.isEmpty()
        || email.length() > 255
        || password.isEmpty()
        || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
      return null;
    }

    var member = members.find(email);
    // Use comparable BCrypt work on unknown or unprovisioned accounts.
    String hash = member == null || member.hash() == null ? dummyHash : member.hash();
    boolean matches = encoder.matches(password, hash);
    if (!matches
        || member == null
        || member.hash() == null
        || !"ACTIVE".equals(member.status())
        || !("USER".equals(member.role()) || "ADMIN".equals(member.role()))) {
      return null;
    }
    return new MemberLoginResult(member.id(), member.email(), member.role());
  }
}
