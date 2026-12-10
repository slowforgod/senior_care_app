#!/usr/bin/env python3
"""QA-only fake relay (loopback http) for the check-in UI flows. Not shipped. Logs every request body to stdout.

POST /v1/checkin/reply -> one everyday line ("general") + end, or route:ask when the reply contains '?', or fails when
                          the reply contains '오류'.
POST /v1/ask           -> a short general answer (so the route:ask path shows a response bubble).
Anything else          -> 404.
"""
import json, sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8787


def sse(lines):
    out = ""
    for ln in lines:
        out += "data: " + json.dumps({"delta": ln + "\n"}, ensure_ascii=False) + "\n\n"
    out += "data: " + json.dumps({"done": True, "usage": {"credits": None}}) + "\n\n"
    return out.encode()


class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def do_POST(self):
        n = int(self.headers.get("Content-Length", "0"))
        body = self.rfile.read(n).decode("utf-8", "replace")
        print("REQ", self.path, body, flush=True)
        try:
            req = json.loads(body)
        except Exception:
            req = {}
        if self.path == "/v1/checkin/reply":
            reply = req.get("reply", "")
            if "오류" in reply:
                self.send_response(503)
                self.end_headers()
                return
            if "?" in reply or "？" in reply:
                data = sse([json.dumps({"t": "route", "to": "ask"})])
            else:
                data = sse([json.dumps({"t": "general", "text": "말씀해 주셔서 고마워요. 오늘도 편안한 하루 보내세요."}, ensure_ascii=False), json.dumps({"t": "end"})])
        elif self.path == "/v1/ask":
            data = sse([json.dumps({"t": "general", "text": "일반적인 정보로는, 가짜 릴레이의 답변입니다."}, ensure_ascii=False), json.dumps({"t": "end"})])
        else:
            self.send_response(404)
            self.end_headers()
            return
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


ThreadingHTTPServer(("127.0.0.1", PORT), H).serve_forever()
