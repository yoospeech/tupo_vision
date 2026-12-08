import argparse
import asyncio
import json
from pathlib import Path
import re
import secrets
import ssl

from aiohttp import WSMsgType, web

INDEX = Path(__file__).with_name("index.html")
EVENTS = {"user", "assistant", "speaking", "turn", "interrupted", "ended"}


CODE_PATTERN = re.compile(r"[2-9A-HJ-NP-Z]{10}")


def create_app():
    peers = {}
    publisher_code = None

    async def index(request):
        return web.FileResponse(INDEX, headers={
            "Cache-Control": "no-store",
            "Referrer-Policy": "no-referrer",
            "Permissions-Policy": "camera=(), microphone=()",
            "X-Frame-Options": "DENY",
        })

    async def signal(request):
        nonlocal publisher_code
        role = request.match_info["role"]
        if role == "publisher":
            scheme, _, token = request.headers.get("Authorization", "").partition(" ")
            if scheme != "Bearer" or not CODE_PATTERN.fullmatch(token):
                raise web.HTTPUnauthorized()
        elif request.headers.get("Origin") != f"{request.scheme}://{request.host}":
            raise web.HTTPForbidden()

        ws = web.WebSocketResponse(heartbeat=15, max_msg_size=64 * 1024, compress=False)
        await ws.prepare(request)
        if role == "viewer":
            try:
                auth = await ws.receive(timeout=5)
                if publisher_code is None:
                    await ws.close(code=4004, message=b"Start mirroring on Android")
                    return ws
                if auth.type != WSMsgType.TEXT or not secrets.compare_digest(
                    auth.data.strip().upper().encode(), publisher_code.encode()
                ):
                    await ws.close(code=4003, message=b"Pairing rejected")
                    return ws
            except TimeoutError:
                await ws.close(code=4003)
                return ws

        other_role = "viewer" if role == "publisher" else "publisher"
        if role in peers:
            await ws.close(code=4009, message=b"Role already connected")
            return ws
        peers[role] = ws
        if role == "publisher":
            publisher_code = token
        try:
            other = peers.get(other_role)
            if other is not None:
                await asyncio.wait_for(other.send_json({"type": "paired"}), 1)
                await asyncio.wait_for(ws.send_json({"type": "paired"}), 1)
            async for message in ws:
                if peers.get(role) is not ws:
                    break
                other = peers.get(other_role)
                if other is None or other.closed:
                    continue
                if message.type == WSMsgType.BINARY and role == "publisher":
                    payload = message.data
                    if 3 <= len(payload) <= 16_385 and len(payload) % 2 == 1 and payload[0] in (0, 1):
                        await asyncio.wait_for(other.send_bytes(payload), 0.5)
                elif message.type == WSMsgType.TEXT:
                    try:
                        data = json.loads(message.data)
                    except (ValueError, RecursionError):
                        continue
                    if not isinstance(data, dict):
                        continue
                    kind = data.get("type")
                    if kind == ("offer" if role == "publisher" else "answer"):
                        if isinstance(data.get("sdp"), str):
                            await asyncio.wait_for(other.send_json({"type": kind, "sdp": data["sdp"]}), 1)
                    elif role == "publisher" and isinstance(kind, str) and kind in EVENTS:
                        value = data.get("value")
                        if isinstance(value, str):
                            await asyncio.wait_for(other.send_json({"type": kind, "value": value[:4096]}), 0.5)
        except (ConnectionError, TimeoutError):
            pass
        finally:
            if peers.get(role) is ws:
                peers.pop(role)
                publisher_code = None
                other = peers.pop(other_role, None)
                if other is not None:
                    try:
                        await asyncio.wait_for(other.close(code=4001, message=b"Peer disconnected"), 1)
                    except (ConnectionError, TimeoutError):
                        pass
        return ws

    app = web.Application()
    app.router.add_get("/", index)
    app.router.add_get(r"/ws/{role:publisher|viewer}", signal)
    return app


def main():
    parser = argparse.ArgumentParser(description="Tupo Vision demo server")
    parser.add_argument("--host", default="0.0.0.0")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--cert")
    parser.add_argument("--key")
    args = parser.parse_args()
    if bool(args.cert) != bool(args.key):
        parser.error("--cert and --key must be provided together")
    context = None
    if args.cert:
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(args.cert, args.key)
    browser_host = "localhost" if args.host in ("0.0.0.0", "::") else args.host
    if ":" in browser_host:
        browser_host = f"[{browser_host}]"
    if context is None:
        print(f"Open in Chrome: http://{browser_host}:{args.port}/", flush=True)
    else:
        print(f"Open in Chrome: https://<certificate hostname>:{args.port}/", flush=True)
    print("Start Demo Mirroring on Android, then enter the app's code in Chrome.", flush=True)
    web.run_app(create_app(), host=args.host, port=args.port, ssl_context=context, access_log=None, print=None)


if __name__ == "__main__":
    main()
