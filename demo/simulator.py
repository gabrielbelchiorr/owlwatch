"""Alvo HTTP isolado. Não recebe URLs, credenciais ou destinos externos."""
import json, threading, time, concurrent.futures, http.client
from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler

lock = threading.Lock()
state = {"mode": "healthy", "started": time.monotonic(), "calls": 0}
capacity = threading.BoundedSemaphore(32)

class Handler(BaseHTTPRequestHandler):
    def log_message(self, *_): pass
    def reply(self, code, payload):
        data = json.dumps(payload).encode()
        try:
            self.send_response(code); self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data))); self.end_headers(); self.wfile.write(data)
        except (BrokenPipeError, ConnectionResetError): pass
    def do_GET(self):
        if self.path == "/health": return self.reply(200, {"status": "ok"})
        if self.path != "/probe": return self.reply(404, {})
        if not capacity.acquire(False): return self.reply(503, {"status": "overloaded"})
        try:
            with lock:
                state["calls"] += 1
                mode, elapsed, count = state["mode"], time.monotonic()-state["started"], state["calls"]
            if mode == "scenario": mode = "healthy" if elapsed < 20 or elapsed >= 80 else "degraded" if elapsed < 45 else "down"
            if mode == "degraded": time.sleep(0.9)
            elif mode == "timeout": time.sleep(4)
            elif mode == "healthy": time.sleep(0.04)
            if mode == "down" or mode == "intermittent" and count % 2 == 0: return self.reply(500, {"status": "error"})
            self.reply(200, {"status": "ok", "scenario": mode})
        finally: capacity.release()
    def do_POST(self):
        mode = self.path.removeprefix("/control/")
        if not self.path.startswith("/control/") or mode not in {"healthy","degraded","down","timeout","intermittent","scenario","burst"}: return self.reply(400, {})
        with lock: state.update(mode="healthy" if mode == "burst" else mode, started=time.monotonic(), calls=0)
        if mode == "burst":
            # Carga HTTP finita somente contra este próprio servidor de laboratório.
            port = self.server.server_port
            def local_request(_):
                connection = http.client.HTTPConnection("127.0.0.1", port, timeout=1)
                try:
                    connection.request("GET", "/probe")
                    response = connection.getresponse()
                    response.read(4096)
                    return response.status
                except OSError:
                    return 0
                finally:
                    connection.close()
            with concurrent.futures.ThreadPoolExecutor(max_workers=8) as executor:
                results = list(executor.map(local_request, range(32)))
            return self.reply(200, {"mode": mode, "requests": len(results), "successful": results.count(200)})
        self.reply(200, {"mode": mode})

if __name__ == "__main__":
    import os
    ThreadingHTTPServer(("0.0.0.0", int(os.getenv("PORT", "9090"))), Handler).serve_forever()
