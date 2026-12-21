// Only document navigations get a network failure page. Never persist or replay requests.
self.addEventListener("fetch", (event) => {
  const { request } = event;
  if (request.method !== "GET" || request.mode !== "navigate") return;
  const url = new URL(request.url);
  if (
    url.origin !== self.location.origin ||
    /^\/(api|admin)(\/|$)/.test(url.pathname)
  )
    return;
  event.respondWith(
    fetch(request).catch(
      () =>
        new Response(
          `<!doctype html><html lang="ko"><head><meta charset="utf-8">
      <meta name="viewport" content="width=device-width,initial-scale=1">
      <title>연결 확인 · SunnyTech</title>
      <style>
        body{margin:0;background:#f2f4f6;color:#191f28;min-height:100dvh;display:grid;place-items:center;font:16px/1.6 system-ui,sans-serif;word-break:keep-all}
        main{max-width:360px;background:white;margin:20px;padding:28px;border-radius:22px}
        strong{color:#125c50}h1{font-size:23px}p{color:#596574}
        a{display:block;background:#125c50;color:white;text-align:center;line-height:52px;border-radius:12px;text-decoration:none;font-weight:700}
      </style></head><body><main><strong>SunnyTech</strong><h1>서버에 연결할 수 없어요</h1>
      <p>인터넷 연결을 확인하고 다시 시도해 주세요. 주문 중이었다면 거래 내역에서 체결 여부를 먼저 확인해 주세요.</p>
      <a href="">다시 시도</a></main></body></html>`,
          {
            status: 503,
            headers: {
              "Content-Type": "text/html; charset=utf-8",
              "Cache-Control": "no-store",
            },
          },
        ),
    ),
  );
});
