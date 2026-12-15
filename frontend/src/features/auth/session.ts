import { defineStore } from "pinia";
import { ref } from "vue";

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
    const timeout = setTimeout(
      () => request.abort(new Error("회원 정보 요청 시간 초과")),
      8000,
    );
    try {
      const response = await fetch("/api/v1/members/me", {
        credentials: "include",
        cache: "no-store",
        signal: request.signal,
      });
      const data: unknown =
        response.status === 401 ? null : await response.json();
      request.signal.throwIfAborted();
      if (response.status === 401) {
        member.value = null;
        return null;
      }
      if (response.status !== 200 || !isMember(data))
        throw new Error("회원 정보를 확인할 수 없습니다.");
      member.value = data;
      return data;
    } catch (e) {
      if (current === request) member.value = null;
      throw e;
    } finally {
      clearTimeout(timeout);
      if (current === request) current = undefined;
    }
  }

  return { member, refresh, clear };
});
