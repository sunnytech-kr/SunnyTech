import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { createPinia, setActivePinia } from "pinia";
import { useSessionStore } from "./session";
import { listPasskeys, passkeyError, verifyPasskey } from "./passkeys";

const request = vi.fn();
const member = { memberId: 1, email: "demo@example.com", role: "USER" };
const csrf = { headerName: "X-CSRF-TOKEN", token: "csrf" };
const challenge = "ZXhhbXBsZQ";
const options = { challenge };
const credential = { id: "Y3JlZA", response: { clientDataJSON: "ZXhhbXBsZQ" } };
class TestCredential {
  static parseRequestOptionsFromJSON = vi.fn((data) => data);
  static parseCreationOptionsFromJSON = vi.fn((data) => data);
  toJSON() {
    return credential;
  }
}
const get = vi.fn();
const create = vi.fn();
beforeEach(() => {
  setActivePinia(createPinia());
  vi.stubGlobal("fetch", request.mockReset());
  vi.stubGlobal("PublicKeyCredential", TestCredential);
  vi.stubGlobal("navigator", {
    credentials: { get: get.mockReset(), create: create.mockReset() },
  });
});
afterEach(() => {
  vi.unstubAllGlobals();
});
function issueOptions() {
  request
    .mockResolvedValueOnce(Response.json(csrf))
    .mockResolvedValueOnce(Response.json(options));
}
it("패스키 로그인은 새로운 CSRF 토큰으로 서명을 확인한 후 세션을 갱신한다", async () => {
  issueOptions();
  get.mockResolvedValue(new TestCredential());
  request
    .mockResolvedValueOnce(Response.json({ ...csrf, token: "fresh" }))
    .mockResolvedValueOnce(Response.json(member));
  const session = useSessionStore();
  const { signal } = new AbortController();
  await session.loginWithPasskey(signal);
  expect(get).toHaveBeenCalledWith({ publicKey: options, signal });
  expect(request.mock.calls.map(([url]) => url)).toEqual([
    "/api/v1/csrf",
    "/api/v1/passkeys/login/options",
    "/api/v1/csrf",
    "/api/v1/passkeys/login/verify",
  ]);
  expect(request.mock.calls[3][1].headers.get(csrf.headerName)).toBe("fresh");
  expect(JSON.parse(request.mock.calls[3][1].body)).toEqual({
    challenge,
    credential,
  });
  expect(session.member).toEqual(member);
});
it("패스키 등록 시 비밀번호는 등록 옵션 요청에만 보낸다", async () => {
  issueOptions();
  create.mockResolvedValue(new TestCredential());
  request
    .mockResolvedValueOnce(Response.json(csrf))
    .mockResolvedValueOnce(new Response(null, { status: 204 }));
  const { signal } = new AbortController();
  await verifyPasskey(signal, { name: "내 휴대폰", password: "current" });
  expect(create).toHaveBeenCalledWith({ publicKey: options, signal });
  expect(JSON.parse(request.mock.calls[1][1].body)).toEqual({
    password: "current",
  });
  expect(JSON.parse(request.mock.calls[3][1].body)).toEqual({
    name: "내 휴대폰",
    challenge,
    credential,
  });
});
it("사용자가 인증을 취소하면 서명 전송과 로그인을 건너뛴다", async () => {
  issueOptions();
  const cancel = new DOMException("cancelled", "NotAllowedError");
  get.mockRejectedValue(cancel);
  const session = useSessionStore();
  await expect(
    session.loginWithPasskey(new AbortController().signal),
  ).rejects.toBe(cancel);
  expect(passkeyError(cancel)).toContain("취소");
  expect(request).toHaveBeenCalledTimes(2);
  expect(session.member).toBeNull();
});
it("화면을 벗어난 뒤에 도착한 인증 결과를 무시한다", async () => {
  issueOptions();
  const controller = new AbortController();
  get.mockImplementation(() => {
    controller.abort();
    return new TestCredential();
  });
  await expect(verifyPasskey(controller.signal)).rejects.toMatchObject({
    name: "AbortError",
  });
  expect(request).toHaveBeenCalledTimes(2);
});
it("잘못된 패스키 목록으로는 삭제 버튼을 표시하지 않는다", async () => {
  request.mockResolvedValueOnce(
    Response.json({ items: [{ id: -1, name: "bad" }] }),
  );
  await expect(
    listPasskeys(new AbortController().signal),
  ).rejects.toMatchObject({ kind: "invalid" });
});
