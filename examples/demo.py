"""Loopback-only acceptance demo. The commit IDs are synthetic labels."""
import http.server
import json
from pathlib import Path
import subprocess
import tempfile
import threading
import uuid

root = Path(__file__).resolve().parents[1]
jar = root / "target/refactor-parity-kit-0.1.0.jar"
cases = root / "examples/cases.json"
mode = "baseline"

class Fixture(http.server.BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def do_GET(self):
        code = 404 if self.path.endswith("/missing") else 200
        if mode == "inconclusive" and self.path.endswith("/missing"):
            raw = b"not JSON"
        else:
            if code == 404:
                body = {"code": "NOT_FOUND"}
            elif "empty" in self.path:
                body = {"items": None if mode == "regression" else []}
            else:
                body = {"items": [{"id": "demo", "startsAt": "2030-01-01T10:00:00Z"}]}
            body["requestId"] = str(uuid.uuid4())
            raw = json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

def invoke(command, cfg, commit, output, *extra, expected=0):
    r = subprocess.run(
        ["java", "-jar", str(jar), command, "--base", origin, "--cases", str(cfg),
         "--commit", commit * 40, "--out", str(output), *extra],
        capture_output=True, text=True, timeout=20
    )
    assert r.returncode == expected, (r.args[3], r.returncode, expected, r.stdout, r.stderr)
    print(r.stdout.strip() or r.stderr.strip())

with http.server.ThreadingHTTPServer(("127.0.0.1", 0), Fixture) as server:
    threading.Thread(target=server.serve_forever, daemon=True).start()
    origin = f"http://127.0.0.1:{server.server_port}"
    try:
        with tempfile.TemporaryDirectory() as d:
            p = Path(d)
            baseline = p / "baseline.json"
            invoke("capture", cases, "a", baseline)
            snapshot = baseline.read_bytes()
            assert b"requestId" not in snapshot
            invoke("capture", cases, "a", baseline, expected=2)
            assert baseline.read_bytes() == snapshot
            arg = ("--baseline", str(baseline))
            for mode, exit_code, tally in [
                ("match", 0, "3 match · 0 diff · 0 inconclusive"),
                ("regression", 1, "2 match · 1 diff · 0 inconclusive"),
                ("inconclusive", 2, "2 match · 0 diff · 1 inconclusive"),
            ]:
                report = p / (mode + ".md")
                invoke("compare", cases, "b", report, *arg, expected=exit_code)
                assert tally in report.read_text()
                assert "startsAt" not in report.read_text()
                if mode == "regression":
                    assert "/items: type changed (ARRAY → NULL)" in report.read_text()
                    destination = root / "examples" / "sample-report.md"
                    destination.write_text(report.read_text(), encoding="utf-8")
            changed = p / "changed.json"
            changed.write_text(cases.read_text().replace("reservations-v1", "reservations-v2"))
            report = p / "mismatch.md"
            invoke("compare", changed, "b", report, *arg, expected=2)
            assert "0 match · 0 diff · 3 inconclusive" in report.read_text()
            print("All acceptance checks passed.")
    finally:
        server.shutdown()
