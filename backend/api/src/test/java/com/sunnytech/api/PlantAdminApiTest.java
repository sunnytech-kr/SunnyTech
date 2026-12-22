package com.sunnytech.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sunnytech.api.plantadmin.storage.PlantPhotoStorage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:plantadmin;MODE=MySQL",
      "spring.sql.init.mode=always",
      "spring.sql.init.schema-locations=classpath:db/issuance-h2.sql,classpath:db/migration/V9__plant_photo.sql"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class PlantAdminApiTest {
  private static final String URL = "/api/v1/admin/plants";
  private static final String ITEM = URL + "/{id}";
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  @Autowired ObjectMapper json;
  @MockitoBean PlantPhotoStorage storage;

  private ObjectNode input() {
    return json.createObjectNode()
        .put("name", "Sunny")
        .put("region", "JEONNAM")
        .put("description", "old")
        .put("sourceCode", "KOEN")
        .put("externalId", "01:02")
        .put("capacityKw", 100.375)
        .put("recWeight", 1.25)
        .put("marketRegion", "MAINLAND")
        .put("operationStartDate", "2026-11-01")
        .put("operationEndDate", "2046-11-01")
        .put("monthlyOperatingCostKrw", 300000);
  }

  private MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder req, ObjectNode body) {
    return authenticate(req, "ADMIN")
        .contentType(MediaType.APPLICATION_JSON)
        .content(body.toString());
  }

  private long register() throws Exception {
    var r =
        mvc.perform(admin(post(URL), input()))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("DRAFT"))
            .andExpect(jsonPath("$.createdAt").exists())
            .andReturn();
    return json.readTree(r.getResponse().getContentAsString()).get("plantId").longValue();
  }

  @Test
  void displayRegionDoesNotChangeMarket() throws Exception {
    var response =
        mvc.perform(admin(post(URL), input().put("region", "서울")))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse();
    long id = json.readTree(response.getContentAsString()).get("plantId").longValue();
    String query = "SELECT region FROM plant WHERE id=?";
    assertThat(db.queryForObject(query, String.class, id)).isEqualTo("SEOUL");
    mvc.perform(admin(patch(ITEM, id), json.createObjectNode().put("region", "경기")))
        .andExpect(status().isOk());
    assertThat(db.queryForObject(query, String.class, id)).isEqualTo("GYEONGGI");
    assertThat(db.queryForObject("SELECT market_region FROM plant WHERE id=?", String.class, id))
        .isEqualTo("MAINLAND");
  }

  @Test
  void photoValidation() throws Exception {
    long id = register();
    String upload = ITEM + "/photo";
    String read = "/api/v1/plants/{id}/photo";
    mvc.perform(post(upload, id)).andExpect(status().isUnauthorized());
    mvc.perform(authenticate(post(upload, id), "USER")).andExpect(status().isForbidden());
    mvc.perform(authenticate(get(read, id), "ADMIN")).andExpect(status().isNoContent());
    mvc.perform(authenticate(post(upload, id), "ADMIN").contentType("text/plain"))
        .andExpect(status().isUnsupportedMediaType());
    mvc.perform(authenticate(post(upload, id), "ADMIN").contentType("image/png").content("invalid"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            authenticate(post(upload, id), "ADMIN")
                .contentType("image/png")
                .content(new byte[5242881]))
        .andExpect(status().isPayloadTooLarge());
  }

  @Test
  void photoUploadAndVisibility() throws Exception {
    long id = register();
    var objects = new java.util.HashMap<String, byte[]>();
    when(storage.upload(eq(id), any()))
        .thenAnswer(
            call -> {
              String url = "https://images.example.org/" + objects.size() + ".jpg";
              objects.put(url, call.getArgument(1));
              return url;
            });
    when(storage.read(anyString())).thenAnswer(call -> objects.get(call.getArgument(0)));
    String upload = ITEM + "/photo";
    String read = "/api/v1/plants/{id}/photo";
    for (String format : java.util.List.of("png", "jpeg")) {
      var bytes = new java.io.ByteArrayOutputStream();
      var image =
          new java.awt.image.BufferedImage(
              format.length(), 2, java.awt.image.BufferedImage.TYPE_INT_RGB);
      javax.imageio.ImageIO.write(image, format, bytes);
      mvc.perform(
              authenticate(post(upload, id), "ADMIN")
                  .contentType("image/" + format)
                  .content(bytes.toByteArray()))
          .andExpect(status().isNoContent());
      mvc.perform(get(read, id)).andExpect(status().isNotFound());
      var photo =
          mvc.perform(authenticate(get(read, id), "ADMIN"))
              .andExpect(status().isOk())
              .andExpect(content().contentType("image/jpeg"))
              .andReturn()
              .getResponse()
              .getContentAsByteArray();
      assertThat(javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(photo)).getWidth())
          .isEqualTo(format.length());
      assertThat(
              db.queryForObject(
                  "SELECT photo_url FROM plant_photo WHERE plant_id=?", String.class, id))
          .isEqualTo("https://images.example.org/" + (objects.size() - 1) + ".jpg");
    }
    verify(storage, never()).delete(anyString());
    TestTransaction.flagForCommit();
    TestTransaction.end();
    verify(storage).delete("https://images.example.org/0.jpg");
    verify(storage, never()).delete("https://images.example.org/1.jpg");
    db.update("UPDATE plant SET issued_at=CURRENT_TIMESTAMP WHERE id=?", id);
    mvc.perform(get(read, id)).andExpect(status().isOk());
    when(storage.read("https://images.example.org/1.jpg")).thenThrow(new IllegalStateException());
    mvc.perform(get(read, id))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("PHOTO_STORAGE_UNAVAILABLE"));
    doThrow(new IllegalStateException()).when(storage).upload(eq(id), any());
    mvc.perform(
            authenticate(post(upload, id), "ADMIN")
                .contentType("image/jpeg")
                .content(objects.get("https://images.example.org/1.jpg")))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("PHOTO_STORAGE_UNAVAILABLE"));
    assertThat(
            db.queryForObject(
                "SELECT photo_url FROM plant_photo WHERE plant_id=?", String.class, id))
        .isEqualTo("https://images.example.org/1.jpg");
    db.update("UPDATE plant SET issued_at=NULL WHERE id=?", id);
    mvc.perform(authenticate(delete(ITEM, id), "ADMIN")).andExpect(status().isNoContent());
    verify(storage).delete("https://images.example.org/1.jpg");
    assertThat(
            db.queryForObject("SELECT COUNT(*) FROM plant_photo WHERE plant_id=?", Long.class, id))
        .isZero();
  }

  @Test
  void rollbackDiscardsUploadedObject() throws Exception {
    long id = register();
    var bytes = new java.io.ByteArrayOutputStream();
    javax.imageio.ImageIO.write(
        new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_RGB),
        "png",
        bytes);
    String url = "https://images.example.org/new.jpg";
    when(storage.upload(eq(id), any())).thenReturn(url);
    mvc.perform(
            authenticate(post(ITEM + "/photo", id), "ADMIN")
                .contentType("image/png")
                .content(bytes.toByteArray()))
        .andExpect(status().isNoContent());
    TestTransaction.flagForRollback();
    TestTransaction.end();
    verify(storage).delete(url);
  }

  @Test
  void preservesDecimalPrecisionAndCustomTerms() throws Exception {
    var capacity = new java.math.BigDecimal("12345678901234.123456");
    var body =
        input()
            .put("capacityKw", capacity)
            .put("targetInitialPriceKrw", 15000)
            .put("discountRatePct", 7.25);
    mvc.perform(admin(post(URL), body)).andExpect(status().isCreated());
    assertThat(
            db.queryForObject(
                "SELECT capacity_kw FROM plant WHERE target_initial_price_krw=15000 AND"
                    + " discount_rate_pct=7.25",
                java.math.BigDecimal.class))
        .isEqualByComparingTo(capacity);
    mvc.perform(
            admin(
                post(URL),
                body.put("capacityKw", new java.math.BigDecimal("12345678901234.1234567"))))
        .andExpect(status().isBadRequest());
  }

  @Test
  void draftDefaultsAndDuplicate() throws Exception {
    long id = register();
    assertThat(
            db.queryForObject(
                """
SELECT COUNT(*) FROM plant WHERE id=? AND issued_at IS NULL AND total_issued_units IS NULL
AND current_version IS NULL AND last_trade_seq=0 AND target_initial_price_krw=10000
AND discount_rate_pct=8 AND rec_weight=1.25 AND capacity_kw=100.375
""",
                Integer.class,
                id))
        .isEqualTo(1);
    mvc.perform(admin(post(URL), input()))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("DUPLICATE_PLANT"));
  }

  @Test
  void invalidInputsAreNotSaved() throws Exception {
    for (var body :
        java.util.List.of(
            input().put("targetInitialPriceKrw", 0),
            input().put("capacityKw", 0),
            input().put("discountRatePct", -1),
            input().put("recWeight", 1.0000001),
            input().put("marketRegion", "UNKNOWN"),
            input().put("operationEndDate", "2026-11-01"),
            input().put("monthlyOperatingCostKrw", 1.5),
            input().put("externalId", "unknown"),
            input().put("currentVersion", "v1"))) {
      mvc.perform(admin(post(URL), body))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }
    assertThat(db.queryForObject("SELECT COUNT(*) FROM plant", Integer.class)).isZero();
  }

  private void insertImportedDraft() {
    db.update(
        "INSERT INTO plant (id,source_code,external_id,name) VALUES (901,'KOEN','A:1','테스트 발전소')");
  }

  @Test
  void patchImportedDraftWithNullOptionalFields() throws Exception {
    insertImportedDraft();
    mvc.perform(admin(patch(ITEM, 901), json.createObjectNode().put("description", "updated")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.plantId").value(901))
        .andExpect(jsonPath("$.description").value("updated"));
    assertThat(db.queryForObject("SELECT description FROM plant WHERE id=901", String.class))
        .isEqualTo("updated");
  }

  @Test
  void deleteImportedDraftWithNullOptionalFields() throws Exception {
    insertImportedDraft();
    mvc.perform(authenticate(delete(ITEM, 901), "ADMIN")).andExpect(status().isNoContent());
    assertThat(db.queryForObject("SELECT COUNT(*) FROM plant WHERE id=901", Integer.class))
        .isZero();
  }

  @Test
  void partialUpdateAndClearDescription() throws Exception {
    long id = register();
    mvc.perform(
            admin(patch(ITEM, id), json.createObjectNode().put("monthlyOperatingCostKrw", 350000)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.description").value("old"))
        .andExpect(jsonPath("$.monthlyOperatingCostKrw").value(350000));
    mvc.perform(admin(patch(ITEM, id), json.createObjectNode().putNull("description")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.monthlyOperatingCostKrw").value(350000));
    assertThat(db.queryForObject("SELECT description FROM plant WHERE id=?", String.class, id))
        .isNull();
  }

  @Test
  void issuedTermsRejectEntirePatchAndDelete() throws Exception {
    long id = register();
    db.update("UPDATE plant SET issued_at=CURRENT_TIMESTAMP WHERE id=?", id);
    for (String field :
        java.util.List.of(
            "capacityKw",
            "recWeight",
            "discountRatePct",
            "operationStartDate",
            "operationEndDate",
            "targetInitialPriceKrw",
            "monthlyOperatingCostKrw",
            "totalIssuedUnits",
            "marketRegion",
            "externalId")) {
      mvc.perform(
              admin(
                  patch(ITEM, id),
                  json.createObjectNode().put("description", "wrong").put(field, 10)))
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("ALREADY_ISSUED"));
    }
    assertThat(db.queryForObject("SELECT description FROM plant WHERE id=?", String.class, id))
        .isEqualTo("old");
    mvc.perform(admin(patch(ITEM, id), json.createObjectNode().put("description", "new")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.description").value("new"));
    mvc.perform(authenticate(delete(ITEM, id), "ADMIN"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("ALREADY_ISSUED"));
  }

  @Test
  void validatesDraftTermsAgainstLockedDates() throws Exception {
    long id = register();
    for (var body :
        java.util.List.of(
            json.createObjectNode().put("operationStartDate", "2046-11-01"),
            json.createObjectNode().put("operationEndDate", "2026-10-31"),
            json.createObjectNode().put("capacityKw", 0),
            json.createObjectNode().put("recWeight", 0.0000001),
            json.createObjectNode().putNull("discountRatePct"),
            json.createObjectNode().put("targetInitialPriceKrw", 0))) {
      mvc.perform(admin(patch(ITEM, id), body)).andExpect(status().isBadRequest());
    }
    var terms =
        json.createObjectNode()
            .put("operationStartDate", "2047-01-01")
            .put("operationEndDate", "2050-02-01")
            .put("capacityKw", 123.45)
            .put("recWeight", 0)
            .put("discountRatePct", 0)
            .put("targetInitialPriceKrw", 20000);
    mvc.perform(admin(patch(ITEM, id), terms))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.monthlyOperatingCostKrw").value(300000));
    assertThat(
            db.queryForObject(
                "SELECT COUNT(*) FROM plant WHERE id=? AND operation_start_date='2047-01-01' AND"
                    + " operation_end_date='2050-02-01' AND capacity_kw=123.45 AND rec_weight=0 AND"
                    + " discount_rate_pct=0 AND target_initial_price_krw=20000",
                Integer.class,
                id))
        .isOne();
  }

  @Test
  void invalidAndUnknown() throws Exception {
    long id = register();
    for (var body :
        java.util.List.of(
            json.createObjectNode(),
            json.createObjectNode().put("marketRegion", "JEJU"),
            json.createObjectNode().put("monthlyOperatingCostKrw", -1))) {
      mvc.perform(admin(patch(ITEM, id), body)).andExpect(status().isBadRequest());
    }
    mvc.perform(admin(patch(ITEM, id + 100), json.createObjectNode().put("description", "x")))
        .andExpect(status().isNotFound());
    mvc.perform(authenticate(delete(ITEM, "abc"), "ADMIN")).andExpect(status().isBadRequest());
  }

  @Test
  void deleteOnce() throws Exception {
    long id = register();
    mvc.perform(authenticate(delete(ITEM, id), "ADMIN"))
        .andExpect(status().isNoContent())
        .andExpect(content().string(""));
    mvc.perform(authenticate(delete(ITEM, id), "ADMIN"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("PLANT_NOT_FOUND"));
  }

  @Test
  void foreignKeyPreventsDelete() throws Exception {
    long id = register();
    db.update(
        "INSERT INTO account(plant_id,kind,initial_cash_krw,balance_krw) VALUES (?,'TRADING',0,0)",
        id);
    mvc.perform(authenticate(delete(ITEM, id), "ADMIN"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PLANT_HAS_DEPENDENCIES"));
    assertThat(db.queryForObject("SELECT COUNT(*) FROM plant WHERE id=?", Integer.class, id))
        .isOne();
  }

  @Test
  void protectedMutations() throws Exception {
    for (var req : java.util.List.of(post(URL), patch(ITEM, 1), delete(ITEM, 1))) {
      mvc.perform(req).andExpect(status().isUnauthorized());
      mvc.perform(authenticate(req, "USER"))
          .andExpect(status().isForbidden())
          .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }
    mvc.perform(
            authenticate(delete(ITEM, 1), "ADMIN")
                .with(
                    r -> {
                      r.removeHeader("X-CSRF-TOKEN");
                      return r;
                    }))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INVALID_CSRF_TOKEN"));
  }

  private static MockHttpServletRequestBuilder authenticate(
      MockHttpServletRequestBuilder builder, String role) {
    var session = new MockHttpSession();
    var auth =
        UsernamePasswordAuthenticationToken.authenticated(
            "admin", null, AuthorityUtils.createAuthorityList("ROLE_" + role));
    session.setAttribute(
        HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
        new SecurityContextImpl(auth));
    var request = new MockHttpServletRequest();
    request.setSession(session);
    var tokens = new HttpSessionCsrfTokenRepository();
    var token = tokens.generateToken(request);
    tokens.saveToken(token, request, new MockHttpServletResponse());
    new XorCsrfTokenRequestAttributeHandler()
        .handle(request, new MockHttpServletResponse(), () -> token);
    var masked = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
    return builder.session(session).header(masked.getHeaderName(), masked.getToken());
  }
}
