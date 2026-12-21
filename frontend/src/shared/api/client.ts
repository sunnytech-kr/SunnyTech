type Failure =
  | "network"
  | "server"
  | "forbidden"
  | "csrf"
  | "unauthorized"
  | "invalid"
  | "request";
export class ApiError extends Error {
  constructor(
    readonly kind: Failure,
    readonly status?: number,
    readonly code?: string,
  ) {
    super(code ?? kind);
  }
}
type Options = {
  method?: "GET" | "POST" | "PATCH" | "PUT" | "DELETE";
  body?: unknown;
  signal?: AbortSignal;
  headers?: Record<string, string>;
};
export const apiBase = (import.meta.env.VITE_API_BASE_URL || "/api/v1").replace(
  /\/+$/,
  "",
);

function failure(status: number, data: unknown) {
  const code =
    data &&
    typeof data === "object" &&
    "code" in data &&
    typeof data.code === "string"
      ? data.code
      : undefined;
  if (status === 401) return new ApiError("unauthorized", status, code);
  if (status === 403)
    return new ApiError(
      code === "INVALID_CSRF_TOKEN" ? "csrf" : "forbidden",
      status,
      code,
    );
  return new ApiError(status >= 500 ? "server" : "request", status, code);
}

async function send(path: string, init: RequestInit): Promise<unknown> {
  try {
    const response = await fetch(apiBase + path, {
      ...init,
      credentials: "include",
      cache: "no-store",
      redirect: "error",
    });
    if (response.status === 204) return;
    const data: unknown = await response.json().catch((error) => {
      if (response.ok) throw error;
      return null;
    });
    if (!response.ok) throw failure(response.status, data);
    return data;
  } catch (error) {
    init.signal?.throwIfAborted();
    if (error instanceof ApiError) throw error;
    throw new ApiError(error instanceof SyntaxError ? "invalid" : "network");
  }
}

export async function api(
  path: `/${string}`,
  options: Options = {},
): Promise<unknown> {
  const { method = "GET", body, signal } = options;
  // Risk and explanation can each wait 10s before the numeric fallback.
  const analysis =
    method === "GET" && /^\/plants\/\d+\/analysis(?:\?|$)/.test(path);
  const binary = body instanceof Blob;
  const timeout = AbortSignal.timeout(
    binary ? 60_000 : analysis ? 25_000 : 8_000,
  );
  const combined = signal ? AbortSignal.any([signal, timeout]) : timeout;
  const headers = new Headers(options.headers);
  if (body !== undefined && !binary)
    headers.set("Content-Type", "application/json");
  try {
    // Do not reuse a token across session changes or replay a failed write.
    if (method !== "GET") {
      const csrf = await send("/csrf", { method: "GET", signal: combined });
      if (
        !csrf ||
        typeof csrf !== "object" ||
        !("headerName" in csrf) ||
        csrf.headerName !== "X-CSRF-TOKEN" ||
        !("token" in csrf) ||
        typeof csrf.token !== "string" ||
        !csrf.token.trim()
      )
        throw new ApiError("invalid");
      headers.set(csrf.headerName, csrf.token);
    }
    combined.throwIfAborted();
    return await send(path, {
      method,
      headers,
      body: binary ? body : JSON.stringify(body),
      signal: combined,
    });
  } catch (error) {
    signal?.throwIfAborted();
    if (timeout.aborted) throw new ApiError("network");
    throw error;
  }
}
