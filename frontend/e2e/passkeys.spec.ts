import { test, expect } from "@playwright/test";
import { fullScreen } from "./screen";
import { example } from "./contract";

// WebAuthn requires a domain RP ID. This server opts into passkeys in playwright.config.ts.
test.use({ baseURL: "http://localhost:4174" });
for (const width of [360, 390]) {
  test("패스키 등록, 재로그인, 삭제 " + width, async ({ page, context }) => {
    await page.setViewportSize({ width, height: 812 });
    const cdp = await context.newCDPSession(page);
    await cdp.send("WebAuthn.enable");
    await cdp.send("WebAuthn.addVirtualAuthenticator", {
      options: {
        protocol: "ctap2",
        transport: "internal",
        hasResidentKey: true,
        hasUserVerification: true,
        isUserVerified: true,
        automaticPresenceSimulation: true,
      },
    });
    const createChallenge = Buffer.alloc(32, 1).toString("base64url");
    const loginChallenge = Buffer.alloc(32, 2).toString("base64url");
    let authenticated = true;
    let id = "";
    let used = false;
    const password = "Example123!";
    await page.route("**/api/v1/**", async (r) => {
      const req = r.request();
      const path = new URL(req.url()).pathname.slice("/api/v1".length);
      const body = req.postDataJSON();
      if (req.method() !== "GET")
        expect(req.headers()["x-csrf-token"]).toBe(example("/csrf").token);
      switch (path) {
        case "/csrf":
        case "/accounts/me":
        case "/accounts/me/transactions":
          return r.fulfill({ json: example(path) });
        case "/members/me":
          return authenticated
            ? r.fulfill({ json: example(path) })
            : r.fulfill({ status: 401 });
        case "/sessions/current":
          authenticated = false;
          return r.fulfill({ status: 204 });
        case "/passkeys":
          return r.fulfill({
            json: {
              items: id
                ? [
                    {
                      id: 1,
                      name: "내 휴대폰",
                      createdAt: "2026-12-22T04:00:00Z",
                      lastUsedAt: used ? "2026-12-23T04:00:00Z" : null,
                    },
                  ]
                : [],
            },
          });
        case "/passkeys/registration/options":
          if (body.password !== password)
            return r.fulfill({
              status: 401,
              json: { code: "INVALID_CREDENTIALS" },
            });
          return r.fulfill({
            json: {
              challenge: createChallenge,
              rp: { id: "localhost", name: "SunnyTech" },
              user: {
                id: "AQID",
                name: "demo@example.com",
                displayName: "Demo",
              },
              pubKeyCredParams: [{ type: "public-key", alg: -7 }],
              authenticatorSelection: {
                residentKey: "required",
                userVerification: "required",
              },
            },
          });
        case "/passkeys/registration/verify":
          expect(body.challenge).toBe(createChallenge);
          expect(body.name).toBe("내 휴대폰");
          expect(body.password).toBeUndefined();
          expect(body.credential.response.attestationObject).toBeTruthy();
          id = body.credential.id;
          return r.fulfill({ status: 204 });
        case "/passkeys/login/options":
          return r.fulfill({
            json: {
              challenge: loginChallenge,
              rpId: "localhost",
              userVerification: "required",
            },
          });
        case "/passkeys/login/verify":
          expect(body.challenge).toBe(loginChallenge);
          expect(body.credential.id).toBe(id);
          expect(body.credential.response.signature).toBeTruthy();
          authenticated = used = true;
          return r.fulfill({ json: example("/members/me") });
        case "/passkeys/1":
          expect(req.method()).toBe("DELETE");
          expect(body).toEqual({ password });
          id = "";
          return r.fulfill({ status: 204 });
        default:
          return r.fulfill({ status: 404 });
      }
    });
    const button = (name: string) =>
      page.getByRole("button", { name, exact: true });
    const secret = page.getByLabel("현재 비밀번호", { exact: true });
    const capture = (name: string) =>
      fullScreen(page, `test-results/screens/passkeys-${name}-${width}.png`);
    await page.goto("/account");
    await button("패스키 등록").click();
    await capture("register");
    await page.getByLabel("패스키 이름").fill("내 휴대폰");
    await secret.fill("wrong");
    await button("등록하기").click();
    await expect(page.getByRole("alert")).toContainText("현재 비밀번호");
    await secret.fill(password);
    await button("등록하기").click();
    await expect(button("내 휴대폰 삭제")).toBeVisible();
    await button("로그아웃").click();
    await button("로그인").click();
    await expect(button("패스키로 로그인")).toBeVisible();
    await capture("login");
    await button("패스키로 로그인").click();
    await expect(page).toHaveURL(/\/account$/);
    await expect(
      page.getByText("최근 사용 2026-12-23 13:00 KST"),
    ).toBeVisible();
    await capture("account");
    await button("내 휴대폰 삭제").click();
    await capture("remove");
    await secret.fill(password);
    await button("삭제하기").click();
    await expect(page.getByText("패스키를 삭제했어요.")).toBeVisible();
    await expect(button("내 휴대폰 삭제")).toHaveCount(0);
    expect(id).toBe("");
  });
}
test("지원하지 않는 브라우저에서 비밀번호 로그인 유지", async ({ page }) => {
  await page.addInitScript(() =>
    Object.defineProperty(window, "PublicKeyCredential", { value: undefined }),
  );
  await page.goto("/login");
  await expect(page.getByText(/이 브라우저에서는 패스키를/)).toBeVisible();
  await expect(
    page.getByRole("button", { name: "로그인", exact: true }),
  ).toBeEnabled();
});
