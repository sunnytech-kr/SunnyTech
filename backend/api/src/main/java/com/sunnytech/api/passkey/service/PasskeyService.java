package com.sunnytech.api.passkey.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sunnytech.api.member.dto.MemberLoginResult;
import com.sunnytech.api.passkey.ChallengeStore;
import com.sunnytech.api.passkey.dto.PasskeyItem;
import com.sunnytech.api.passkey.repository.CredentialDirectory;
import com.sunnytech.api.passkey.repository.PasskeyMapper;
import com.yubico.webauthn.*;
import com.yubico.webauthn.data.*;
import com.yubico.webauthn.exception.*;
import java.io.IOException;
import java.net.URI;
import java.security.SecureRandom;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

@Service
public class PasskeyService {
  private final PasskeyMapper mapper;
  private final ChallengeStore store;
  private final RelyingParty rp;
  private final ObjectMapper json;
  private final SecureRandom random = new SecureRandom();

  public PasskeyService(
      PasskeyMapper mapper,
      ChallengeStore store,
      CredentialDirectory directory,
      ObjectMapper json,
      @Value("${sunnytech.passkeys.rp-id:}") String domain,
      @Value("${sunnytech.passkeys.origin:}") String origin) {
    this.mapper = mapper;
    this.store = store;
    this.json = json;
    if (domain.isBlank() || origin.isBlank()) {
      rp = null;
      return;
    }
    URI uri = URI.create(origin);
    if (!domain.equals(uri.getHost())
        || !(origin.equals("https://" + uri.getRawAuthority())
            || (domain.equals("localhost") && origin.equals("http://" + uri.getRawAuthority())))
        || uri.getUserInfo() != null)
      throw new IllegalArgumentException(
          "Passkeys require an exact HTTPS origin matching the RP ID");
    rp =
        RelyingParty.builder()
            .identity(RelyingPartyIdentity.builder().id(domain).name("SunnyTech").build())
            .credentialRepository(directory)
            .origins(Set.of(origin))
            .allowOriginPort(false)
            .allowOriginSubdomain(false)
            .validateSignatureCounter(true)
            .build();
  }

  public void requireEnabled() {
    if (rp == null) throw new PasskeyException("PASSKEY_UNAVAILABLE");
  }

  public List<PasskeyItem> list(long member) {
    requireEnabled();
    return mapper.list(member);
  }

  public void revoke(long member, long id) {
    requireEnabled();
    if (mapper.revoke(member, id) != 1) throw invalid();
  }

  public JsonNode startRegistration(MemberLoginResult member, String session) throws IOException {
    requireEnabled();
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    mapper.ensureUser(member.memberId(), bytes);
    var user =
        UserIdentity.builder()
            .name(member.email())
            .displayName(member.email())
            .id(new ByteArray(mapper.handle(member.memberId()).value()))
            .build();
    var selection =
        AuthenticatorSelectionCriteria.builder()
            .residentKey(ResidentKeyRequirement.REQUIRED)
            .userVerification(UserVerificationRequirement.REQUIRED)
            .build();
    var options =
        rp.startRegistration(
            StartRegistrationOptions.builder()
                .user(user)
                .authenticatorSelection(selection)
                .timeout(120000L)
                .build());
    store.put(
        session,
        "register:" + member.memberId(),
        options.getChallenge().getBase64Url(),
        options.toJson());
    return json.readTree(options.toCredentialsCreateJson()).get("publicKey");
  }

  public void finishRegistration(
      MemberLoginResult member, String session, String challenge, JsonNode credential, String name)
      throws IOException, RegistrationFailedException {
    requireEnabled();
    if (name == null
        || name.isBlank()
        || name.strip().length() > 50
        || name.codePoints().anyMatch(Character::isISOControl)) throw invalid();
    var options =
        PublicKeyCredentialCreationOptions.fromJson(
            consume(session, "register:" + member.memberId(), challenge, credential));
    long id = member.memberId();
    if (!options.getUser().getId().equals(new ByteArray(mapper.handle(id).value()))
        || mapper.active(id) == null) throw invalid();
    var response = PublicKeyCredential.parseRegistrationResponseJson(credential.toString());
    var result =
        rp.finishRegistration(
            FinishRegistrationOptions.builder().request(options).response(response).build());
    if (!result.isUserVerified() || !result.isDiscoverable().orElse(true)) throw invalid();
    var key = result.getKeyId().getId().getBytes();
    if (key.length == 0 || key.length > 1023) throw invalid();
    try {
      mapper.register(
          id,
          key,
          new PasskeyMapper.Key(
              options.getUser().getId().getBytes(),
              result.getPublicKeyCose().getBytes(),
              result.getSignatureCount(),
              result.isBackupEligible(),
              result.isBackedUp()),
          name.strip());
    } catch (DuplicateKeyException duplicate) {
      throw new PasskeyException("PASSKEY_EXISTS");
    }
  }

  public JsonNode startLogin(String session) throws IOException {
    requireEnabled();
    var options =
        rp.startAssertion(
            StartAssertionOptions.builder()
                .userVerification(UserVerificationRequirement.REQUIRED)
                .timeout(120000L)
                .build());
    store.put(
        session,
        "login",
        options.getPublicKeyCredentialRequestOptions().getChallenge().getBase64Url(),
        options.toJson());
    return json.readTree(options.toCredentialsGetJson()).get("publicKey");
  }

  public MemberLoginResult finishLogin(String session, String challenge, JsonNode credential)
      throws IOException, AssertionFailedException {
    requireEnabled();
    var options = AssertionRequest.fromJson(consume(session, "login", challenge, credential));
    var response = PublicKeyCredential.parseAssertionResponseJson(credential.toString());
    if (response.getResponse().getUserHandle().isEmpty()) throw invalid();
    var result =
        rp.finishAssertion(
            FinishAssertionOptions.builder().request(options).response(response).build());
    if (!result.isSuccess() || !result.isUserVerified()) throw invalid();
    var registered = result.getCredential();
    Long id = mapper.owner(registered.getUserHandle().getBytes());
    if (id == null) throw invalid();
    var member = mapper.active(id);
    if (member == null
        || mapper.used(
                id,
                registered.getCredentialId().getBytes(),
                registered.getSignatureCount(),
                result.getSignatureCount(),
                result.isBackedUp())
            != 1) throw invalid();
    return member;
  }

  private String consume(String session, String purpose, String challenge, JsonNode credential) {
    if (challenge == null
        || !challenge.matches("[A-Za-z0-9_-]{43}")
        || credential == null
        || !credential.isObject()) throw invalid();
    return store
        .take(session, purpose, challenge)
        .orElseThrow(() -> new PasskeyException("PASSKEY_EXPIRED"));
  }

  private PasskeyException invalid() {
    return new PasskeyException("PASSKEY_INVALID");
  }
}
