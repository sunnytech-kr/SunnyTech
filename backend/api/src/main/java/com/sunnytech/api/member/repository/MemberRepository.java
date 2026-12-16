package com.sunnytech.api.member.repository;

import com.sunnytech.api.global.GeneratedId;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

@Repository
public class MemberRepository {
  private static final Pattern MYSQL_EMAIL_KEY =
      Pattern.compile("(?i)\\bfor key '(?:[^'.]+\\.)?uk_member_email'$");
  private static final Pattern H2_EMAIL_KEY =
      Pattern.compile(
          "(?i)^Unique index or primary key violation: \"PUBLIC\\.UK_MEMBER_EMAIL(?:_INDEX_[0-9A-F]+)? ON ");

  private final MemberMapper mapper;

  MemberRepository(MemberMapper mapper) {
    this.mapper = mapper;
  }

  public long insert(String email, String passwordHash, LocalDateTime now) {
    GeneratedId key = new GeneratedId();
    try {
      mapper.insert(key, email, passwordHash, now);
    } catch (DuplicateKeyException exception) {
      if (isDuplicateEmail(exception)) {
        throw new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS);
      }
      throw exception;
    }
    return key.getId();
  }

  private static boolean isDuplicateEmail(DuplicateKeyException exception) {
    if (!(exception.getMostSpecificCause() instanceof SQLException sqlException)) {
      return false;
    }
    String message = sqlException.getMessage();
    if (message == null) {
      return false;
    }
    return switch (sqlException.getErrorCode()) {
      case 1062 -> MYSQL_EMAIL_KEY.matcher(message).find();
      case 23505 -> H2_EMAIL_KEY.matcher(message).find();
      default -> false;
    };
  }
}
