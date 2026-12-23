import { api, ApiError } from "@/shared/api/client";
import { defineStore } from "pinia";
import { ref } from "vue";
import { verifyPasskey } from "./passkeys";

// Only a change signal crosses tabs. Never store member or session data.
const channel =
  typeof window !== "undefined" && "BroadcastChannel" in window
    ? new BroadcastChannel("sunnytech-session")
    : null;

function notifyTabs() {
  if (channel) channel.postMessage("changed");
  else if (typeof window !== "undefined") {
    try {
      localStorage.setItem("sunnytech-session", String(Date.now()));
    } catch {
      // Storage may be unavailable in private browsing.
    }
  }
}

export function onSessionChange(sync: () => void) {
  if (channel) channel.addEventListener("message", sync);
  else
    window.addEventListener("storage", (event) => {
      if (event.key === "sunnytech-session") sync();
    });
  window.addEventListener("pageshow", (event) => {
    if (event.persisted) sync();
  });
}

interface Member {
  memberId: number;
  email: string;
  role: "USER" | "ADMIN";
}

function isMember(value: unknown): value is Member {
  return (
    typeof value === "object" &&
    value !== null &&
    "memberId" in value &&
    typeof value.memberId === "number" &&
    Number.isSafeInteger(value.memberId) &&
    value.memberId > 0 &&
    "email" in value &&
    typeof value.email === "string" &&
    "role" in value &&
    (value.role === "USER" || value.role === "ADMIN")
  );
}

export const useSessionStore = defineStore("session", () => {
  const member = ref<Member | null>(null);
  let current: AbortController | undefined;

  function clear() {
    current?.abort();
    current = undefined;
    member.value = null;
  }

  async function refresh(): Promise<Member | null> {
    current?.abort();
    const request = new AbortController();
    current = request;
    try {
      const data = await api("/members/me", { signal: request.signal });
      request.signal.throwIfAborted();
      if (!isMember(data)) throw new ApiError("invalid");
      member.value = data;
      return data;
    } catch (error) {
      request.signal.throwIfAborted();
      member.value = null;
      if (error instanceof ApiError && error.kind === "unauthorized")
        return null;
      throw error;
    } finally {
      if (current === request) current = undefined;
    }
  }

  async function login(email: string, password: string, signal: AbortSignal) {
    const data = await api("/sessions", {
      method: "POST",
      body: { email, password },
      signal,
    });
    return completeLogin(data, signal);
  }

  async function loginWithPasskey(signal: AbortSignal) {
    return completeLogin(await verifyPasskey(signal), signal);
  }

  function completeLogin(data: unknown, signal: AbortSignal) {
    signal.throwIfAborted();
    if (!isMember(data)) throw new ApiError("invalid");
    clear();
    member.value = data;
    notifyTabs();
    return data;
  }

  async function logout() {
    try {
      const result = await api("/sessions/current", { method: "DELETE" });
      if (result !== undefined) throw new ApiError("invalid");
    } catch (error) {
      if (!(error instanceof ApiError && error.kind === "unauthorized"))
        throw error;
    }
    clear();
    notifyTabs();
  }

  return { member, refresh, clear, login, loginWithPasskey, logout };
});
