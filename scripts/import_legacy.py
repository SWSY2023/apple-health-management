#!/usr/bin/env python3
"""Import history through the authenticated API; passwords are prompted, never CLI arguments."""
import argparse
import getpass
import http.cookiejar
import json
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://localhost:8080")
    parser.add_argument("--username", default="admin")
    parser.add_argument("--file", type=Path, default=Path("import/private/legacy-measurements.json"),
                        help="Measurements JSON file (default: %(default)s)")
    args = parser.parse_args()
    base_url = args.base_url.rstrip("/")
    parsed = urllib.parse.urlparse(base_url)
    if parsed.scheme not in ("http", "https") or not parsed.netloc or parsed.query or parsed.fragment:
        parser.error("--base-url must be an HTTP(S) API origin without a query or fragment")
    if parsed.scheme == "http" and parsed.hostname not in ("localhost", "127.0.0.1", "::1"):
        parser.error("Use HTTPS when sending credentials outside localhost")
    if not args.file.is_file():
        parser.error(f"File not found: {args.file}. Run export_legacy.py first or specify --file.")
    payload = json.loads(args.file.read_text(encoding="utf-8"))
    if not isinstance(payload, dict) or not isinstance(payload.get("measurements"), list):
        parser.error("Expected a JSON object containing measurements")
    opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))

    def request(path, data=None, headers=None):
        req = urllib.request.Request(base_url + path, data=data, headers=headers or {})
        with opener.open(req, timeout=30) as response:
            return json.load(response)

    password = getpass.getpass("Website administrator password: ")
    try:
        csrf = request("/api/auth/csrf")
        request("/api/auth/login", urllib.parse.urlencode({"username": args.username, "password": password}).encode(),
                {"Content-Type": "application/x-www-form-urlencoded", csrf["headerName"]: csrf["token"]})
        csrf = request("/api/auth/csrf")
        result = request("/api/health/import", json.dumps(payload).encode(),
                         {"Content-Type": "application/json", csrf["headerName"]: csrf["token"]})
        print(json.dumps(result, ensure_ascii=False, indent=2))
        request("/api/auth/logout", b"", {csrf["headerName"]: csrf["token"]})
    except urllib.error.HTTPError as error:
        raise SystemExit(f"Import failed: HTTP {error.code}. Check the API configuration and administrator credentials.") from None
    except urllib.error.URLError:
        raise SystemExit("Cannot reach the backend. Check --base-url and whether the Java service is running.") from None


if __name__ == "__main__":
    main()
