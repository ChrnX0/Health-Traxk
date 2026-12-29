"""The releases of this trial: files by HTTP, with Range, as slow as asked for, and a connection that breaks when told to."""
import http.server
import re
import threading
import time
from pathlib import Path


class Server(http.server.ThreadingHTTPServer):
    daemon_threads = True

    def __init__(self, folder, port=8000):
        super().__init__(("127.0.0.1", port), Handler)
        self.folder, self.newest, self.speed, self.cuts, self.asked = Path(folder), None, 3_000_000, [], []
        threading.Thread(target=self.serve_forever, daemon=True).start()


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_GET(self):
        server, range_ = self.server, self.headers.get("Range")
        server.asked.append(f"{self.path} {range_ or ''} {self.headers.get('User-Agent')}".strip())
        if self.path == "/latest-debug/update.json":
            content = server.newest.read_bytes() if server.newest else b""
        else:
            file = server.folder / self.path.lstrip("/")
            content = file.read_bytes() if ".." not in self.path and file.is_file() else b""
        if not content:
            self.send_response(404)
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        begin = int(re.fullmatch(r"bytes=(\d+)-", range_)[1]) if range_ else 0
        if begin >= len(content):
            self.send_response(416)
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        self.send_response(206 if range_ else 200)
        self.send_header("Content-Length", str(len(content) - begin))
        if range_:
            self.send_header("Content-Range", f"bytes {begin}-{len(content) - 1}/{len(content)}")
        self.end_headers()
        cut = server.cuts.pop(0) if server.cuts and len(content) > 1_000_000 else None
        step = 65536
        try:
            for at in range(begin, len(content), step):
                if cut is not None and at - begin >= cut:
                    server.asked.append(f"  cut after {at - begin} bytes")
                    self.connection.shutdown(2)
                    self.close_connection = True
                    return
                self.wfile.write(content[at:at + step])
                if len(content) > 1_000_000:
                    time.sleep(step / server.speed)
        except (BrokenPipeError, ConnectionResetError) as gone:
            server.asked.append(f"  the other side left: {gone}")
            self.close_connection = True

    def log_message(self, *_):
        pass
