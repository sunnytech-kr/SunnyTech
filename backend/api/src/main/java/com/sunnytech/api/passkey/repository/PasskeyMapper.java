package com.sunnytech.api.passkey.repository;

import com.sunnytech.api.member.dto.MemberLoginResult;
import com.sunnytech.api.passkey.dto.PasskeyItem;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface PasskeyMapper {
  record BinaryField(byte[] value) {}

  record Key(
      byte[] handle, byte[] publicKey, long count, boolean backupEligible, boolean backedUp) {}

  @Insert(
      "INSERT INTO passkey_user (member_id,user_handle) VALUES(#{member},#{handle}) ON DUPLICATE"
          + " KEY UPDATE member_id=member_id")
  void ensureUser(@Param("member") long member, @Param("handle") byte[] handle);

  @Select("SELECT user_handle FROM passkey_user WHERE member_id=#{member}")
  BinaryField handle(long member);

  @Select("SELECT member_id FROM passkey_user WHERE user_handle=#{handle}")
  Long owner(byte[] handle);

  @Select("SELECT user_handle FROM passkey_user JOIN `member` ON member_id=id WHERE email=#{email}")
  BinaryField handleForEmail(String email);

  @Select(
      "SELECT email FROM passkey_user JOIN `member` ON member_id=id WHERE user_handle=#{handle}")
  String email(byte[] handle);

  @Select(
      "SELECT credential_id FROM member_passkey k JOIN `member` m ON k.member_id=m.id WHERE"
          + " m.email=#{email} AND k.revoked_at IS NULL")
  List<BinaryField> ids(String email);

  @Select(
      """
      SELECT u.user_handle, k.public_key, k.sign_count, k.backup_eligible, k.backed_up
      FROM member_passkey k JOIN passkey_user u ON u.member_id=k.member_id
      WHERE k.credential_id=#{id} AND k.revoked_at IS NULL
      """)
  Key key(byte[] id);

  @Insert(
      """
INSERT INTO member_passkey (member_id,credential_id,public_key,sign_count,backup_eligible,backed_up,device_name,created_at)
VALUES(#{member},#{id},#{key.publicKey},#{key.count},#{key.backupEligible},#{key.backedUp},#{name},CURRENT_TIMESTAMP(6))
""")
  void register(
      @Param("member") long member,
      @Param("id") byte[] id,
      @Param("key") Key key,
      @Param("name") String name);

  @Select(
      """
      SELECT id, device_name,created_at,last_used_at FROM member_passkey
      WHERE member_id=#{member} AND revoked_at IS NULL ORDER BY id DESC
      """)
  List<PasskeyItem> list(long member);

  @Update(
      """
      UPDATE member_passkey SET revoked_at=CURRENT_TIMESTAMP(6)
      WHERE id=#{id} AND member_id=#{member} AND revoked_at IS NULL
      """)
  int revoke(@Param("member") long member, @Param("id") long id);

  @Update(
      """
UPDATE member_passkey SET sign_count=#{next}, backed_up=#{backup},last_used_at=CURRENT_TIMESTAMP(6)
WHERE credential_id=#{id} AND member_id=#{member} AND revoked_at IS NULL
AND sign_count=#{previous}
""")
  int used(
      @Param("member") long member,
      @Param("id") byte[] id,
      @Param("previous") long previous,
      @Param("next") long next,
      @Param("backup") boolean backup);

  @Select(
      "SELECT id,email,role FROM `member` WHERE id=#{member} AND status='ACTIVE' AND role IN"
          + " ('USER','ADMIN')")
  MemberLoginResult active(long member);
}
