package com.sunnytech.api.member.repository;

import com.sunnytech.api.member.repository.MemberLoginRepository.LoginCredentials;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
interface MemberLoginMapper {
  @Select("SELECT id, email, password_hash, role, status FROM `member` WHERE email = #{email}")
  @ConstructorArgs({
    @Arg(name = "id", column = "id", javaType = long.class, id = true),
    @Arg(name = "email", column = "email", javaType = String.class),
    @Arg(name = "hash", column = "password_hash", javaType = String.class),
    @Arg(name = "role", column = "role", javaType = String.class),
    @Arg(name = "status", column = "status", javaType = String.class)
  })
  LoginCredentials findByEmail(@Param("email") String email);
}
