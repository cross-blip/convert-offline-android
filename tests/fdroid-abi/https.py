import functools
import http.server
from pathlib import Path
import ssl
import sys

root = Path(sys.argv[1])
(root / "served").mkdir()
(root / "served" / "repo").symlink_to(root / "repo", target_is_directory=True)
handler = functools.partial(http.server.SimpleHTTPRequestHandler, directory=str(root / "served"))
with http.server.ThreadingHTTPServer(("127.0.0.1", 8443), handler) as server:
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.load_cert_chain(root / "tls.pem", root / "tls.key")
    server.socket = tls.wrap_socket(server.socket, server_side=True)
    server.serve_forever()
