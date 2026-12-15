"""Read-only integration checks against the local web entry point."""
import http.cookiejar
import json
import sys
import urllib.error
import urllib.request

base = sys.argv[1]
client = urllib.request.build_opener(
    urllib.request.ProxyHandler({}),
    urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()),
)


def request(path, body=None, headers=None, expected=200):
    req = urllib.request.Request(base + path, data=body, headers=headers or {})
    try:
        response = client.open(req, timeout=15)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        if response.status != expected:
            raise RuntimeError(f"{path} returned {response.status}, expected {expected}")
        print(response.status, path)
        return response.read()


home = request("/")
if b'id="app"' not in home or request("/plants/2/generation") != home:
    raise RuntimeError("SPA routing failed")
catalog = json.loads(request("/api/v1/plants"))
if not isinstance(catalog.get("items"), list):
    raise RuntimeError("Invalid catalog response")
request("/api/v1/admin/plants", expected=401)
csrf = json.loads(request("/api/v1/csrf"))
if not csrf["token"] or not csrf["headerName"]:
    raise RuntimeError("Missing CSRF token or header")
denied = json.loads(request(
    "/api/v1/sessions",
    b"{}",
    {"Content-Type": "application/json", "Origin": base},
    expected=403,
))
if "INVALID_CSRF_TOKEN" not in denied.values():
    raise RuntimeError("Missing CSRF rejection")
search = json.loads(request(
    "/api/v1/ai/search",
    json.dumps({"query": "제주 발전소", "page": 0, "size": 20}).encode(),
    {"Content-Type": "application/json", "Origin": base, csrf["headerName"]: csrf["token"]},
))
if search["conditions"]["region"] != "JEJU":
    raise RuntimeError("Unexpected AI search result")
print(f"OK {base} · published plants: {catalog['totalElements']}")
