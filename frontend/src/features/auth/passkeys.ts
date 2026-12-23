import { api, ApiError } from "@/shared/api/client";
import { describeError } from "./errors";

export const passkeysEnabled = import.meta.env.VITE_PASSKEYS_ENABLED === "true";
export function supportsPasskeys() {
  return (
    window.isSecureContext &&
    typeof PublicKeyCredential !== "undefined" &&
    typeof PublicKeyCredential.parseCreationOptionsFromJSON === "function" &&
    typeof PublicKeyCredential.parseRequestOptionsFromJSON === "function" &&
    typeof PublicKeyCredential.prototype.toJSON === "function" &&
    !!navigator.credentials
  );
}

export interface Passkey {
  id: number;
  name: string;
  createdAt: string;
  lastUsedAt: string | null;
}

export async function listPasskeys(signal: AbortSignal): Promise<Passkey[]> {
  const data = await api("/passkeys", { signal });
  if (
    !data ||
    typeof data !== "object" ||
    !("items" in data) ||
    !Array.isArray(data.items) ||
    !data.items.every(
      (item) =>
        item &&
        Number.isSafeInteger(item.id) &&
        item.id > 0 &&
        typeof item.name === "string" &&
        typeof item.createdAt === "string" &&
        (item.lastUsedAt === null || typeof item.lastUsedAt === "string"),
    )
  )
    throw new ApiError("invalid");
  return data.items;
}

export async function verifyPasskey(
  signal: AbortSignal,
  registration?: { name: string; password: string },
) {
  const flow = registration ? "registration" : "login";
  const options = await api(`/passkeys/${flow}/options`, {
    method: "POST",
    signal,
    body: registration ? { password: registration.password } : {},
  });
  signal.throwIfAborted();
  if (
    !options ||
    typeof options !== "object" ||
    !("challenge" in options) ||
    typeof options.challenge !== "string" ||
    !options.challenge
  )
    throw new ApiError("invalid");
  // Let the browser decode the WebAuthn JSON fields, including allow/exclude credentials.
  const credential = registration
    ? await navigator.credentials.create({
        signal,
        publicKey: PublicKeyCredential.parseCreationOptionsFromJSON(
          options as PublicKeyCredentialCreationOptionsJSON,
        ),
      })
    : await navigator.credentials.get({
        signal,
        publicKey: PublicKeyCredential.parseRequestOptionsFromJSON(
          options as PublicKeyCredentialRequestOptionsJSON,
        ),
      });
  signal.throwIfAborted();
  if (!(credential instanceof PublicKeyCredential))
    throw new ApiError("invalid");
  return api(`/passkeys/${flow}/verify`, {
    method: "POST",
    signal,
    body: {
      challenge: options.challenge,
      credential: credential.toJSON(),
      name: registration?.name,
    },
  });
}

export function passkeyError(error: unknown) {
  if (error instanceof DOMException) {
    if (error.name === "NotAllowedError" || error.name === "AbortError")
      return "인증이 취소됐거나 시간이 초과됐어요.";
    if (error.name === "InvalidStateError") return "이미 등록한 패스키예요.";
    return "이 기기에서 패스키를 사용할 수 없어요.";
  }
  if (error instanceof ApiError) {
    switch (error.code) {
      case "ALREADY_AUTHENTICATED":
        return "이미 로그인한 상태예요. 계정 탭을 확인해 주세요.";
      case "PASSKEY_EXISTS":
        return "이미 등록한 패스키예요.";
      case "PASSKEY_EXPIRED":
        return "인증 시간이 지났어요. 다시 시도해 주세요.";
      case "PASSKEY_UNAVAILABLE":
        return "지금은 패스키를 사용할 수 없어요.";
      case "PASSKEY_INVALID":
      case "INVALID_CREDENTIALS":
        return "패스키를 확인하지 못했어요. 다시 시도해 주세요.";
    }
    if (error.status === 429)
      return "시도 횟수가 많아요. 잠시 후 다시 시도해 주세요.";
  }
  return describeError(error);
}
