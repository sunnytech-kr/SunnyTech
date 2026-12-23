package com.sunnytech.api.passkey.repository;

import com.yubico.webauthn.CredentialRepository;
import com.yubico.webauthn.RegisteredCredential;
import com.yubico.webauthn.data.ByteArray;
import com.yubico.webauthn.data.PublicKeyCredentialDescriptor;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Repository;

@Repository
public class CredentialDirectory implements CredentialRepository {
  private final PasskeyMapper mapper;

  public CredentialDirectory(PasskeyMapper mapper) {
    this.mapper = mapper;
  }

  @Override
  public Set<PublicKeyCredentialDescriptor> getCredentialIdsForUsername(String username) {
    return mapper.ids(username).stream()
        .map(id -> PublicKeyCredentialDescriptor.builder().id(new ByteArray(id.value())).build())
        .collect(Collectors.toSet());
  }

  @Override
  public Optional<ByteArray> getUserHandleForUsername(String username) {
    return Optional.ofNullable(mapper.handleForEmail(username))
        .map(field -> new ByteArray(field.value()));
  }

  @Override
  public Optional<String> getUsernameForUserHandle(ByteArray handle) {
    return Optional.ofNullable(mapper.email(handle.getBytes()));
  }

  @Override
  public Optional<RegisteredCredential> lookup(ByteArray id, ByteArray handle) {
    return find(id).filter(k -> k.getUserHandle().equals(handle));
  }

  @Override
  public Set<RegisteredCredential> lookupAll(ByteArray id) {
    return find(id).map(Set::of).orElseGet(Set::of);
  }

  private Optional<RegisteredCredential> find(ByteArray id) {
    return Optional.ofNullable(mapper.key(id.getBytes()))
        .map(
            k ->
                RegisteredCredential.builder()
                    .credentialId(id)
                    .userHandle(new ByteArray(k.handle()))
                    .publicKeyCose(new ByteArray(k.publicKey()))
                    .signatureCount(k.count())
                    .backupEligible(k.backupEligible())
                    .backupState(k.backedUp())
                    .build());
  }
}
