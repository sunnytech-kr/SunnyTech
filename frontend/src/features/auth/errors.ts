import { ApiError } from "@/shared/api/client";
export function describeError(error: unknown) {
  if (error instanceof ApiError) {
    switch (error.kind) {
      case "network":
        return "네트워크 연결을 확인해 주세요.";
      case "server":
        return "서버 오류가 발생했어요. 잠시 후 다시 시도해 주세요.";
      case "forbidden":
        return "접근 권한이 없어요.";
      case "csrf":
        return "보안 확인이 만료됐어요. 다시 시도해 주세요.";
    }
  }
  return "잠시 후 다시 시도해 주세요.";
}
