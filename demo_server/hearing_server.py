"""Host the hearing dashboard alongside the existing demo and its signaling."""
import argparse
from pathlib import Path
import ssl

from aiohttp import web

from server import create_app as create_demo_app


def create_app():
    app = create_demo_app()

    async def hearing(request):
        return web.FileResponse(Path(__file__).with_name("hearing.html"), headers={
            "Cache-Control": "no-store",
            "Referrer-Policy": "no-referrer",
            "Permissions-Policy": "camera=(), microphone=()",
            "X-Frame-Options": "DENY",
        })

    app.router.add_get("/hearing", hearing)
    return app


def main():
    parser = argparse.ArgumentParser(description="ixi Hearing dashboard and existing demo")
    parser.add_argument("--host", default="0.0.0.0")
    parser.add_argument("--port", default=8765, type=int)
    parser.add_argument("--cert")
    parser.add_argument("--key")
    args = parser.parse_args()
    if bool(args.cert) != bool(args.key):
        parser.error("--cert and --key must be provided together")
    tls = None
    if args.cert:
        tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        tls.load_cert_chain(args.cert, args.key)
    host = "localhost" if args.host in ("0.0.0.0", "::") else args.host
    if ":" in host:
        host = f"[{host}]"
    origin = f"https://<certificate hostname>:{args.port}" if tls else f"http://{host}:{args.port}"
    print(f"Dashboard: {origin}/hearing\nPreview: {origin}/hearing?preview=1\nOriginal demo: {origin}/", flush=True)
    web.run_app(create_app(), host=args.host, port=args.port, ssl_context=tls, access_log=None, print=None)


if __name__ == "__main__":
    main()
