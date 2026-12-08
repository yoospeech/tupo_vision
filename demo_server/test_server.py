import json
import unittest

from aiohttp import WSMsgType, WSServerHandshakeError
from aiohttp.test_utils import TestClient, TestServer

from server import create_app


class DemoServerTest(unittest.IsolatedAsyncioTestCase):
    CODE = "ABCD234567"

    async def asyncSetUp(self):
        self.client = TestClient(TestServer(create_app()))
        await self.client.start_server()
        self.addAsyncCleanup(self.client.close)
        self.origin = str(self.client.make_url("/")).rstrip("/")
        self.publisher_auth = {"Authorization": f"Bearer {self.CODE}"}

    async def test_page_and_pairing_rejection(self):
        async with self.client.get("/") as response:
            self.assertEqual(response.status, 200)
            self.assertIn("<title>ixi-Hearing agent</title>", await response.text())
        with self.assertRaises(WSServerHandshakeError) as caught:
            await self.client.ws_connect("/ws/publisher")
        self.assertEqual(caught.exception.status, 401)
        with self.assertRaises(WSServerHandshakeError) as caught:
            await self.client.ws_connect("/ws/viewer", origin="http://elsewhere")
        self.assertEqual(caught.exception.status, 403)
        async with self.client.ws_connect("/ws/viewer", origin=self.origin) as viewer:
            await viewer.send_str(self.CODE)
            self.assertEqual((await viewer.receive(timeout=2)).data, 4004)

    async def test_signaling_audio_captions_and_disconnect(self):
        async with self.client.ws_connect("/ws/publisher", headers=self.publisher_auth) as phone:
            async with self.client.ws_connect("/ws/viewer", origin=self.origin) as wrong:
                await wrong.send_str("ZZZZ234567")
                self.assertEqual((await wrong.receive(timeout=2)).data, 4003)
            async with self.client.ws_connect("/ws/viewer", origin=self.origin) as viewer:
                await viewer.send_str(self.CODE.lower())
                for ws in (phone, viewer):
                    self.assertEqual(await ws.receive_json(timeout=2), {"type": "paired"})
                async with self.client.ws_connect("/ws/viewer", origin=self.origin) as duplicate:
                    await duplicate.send_str(self.CODE)
                    self.assertEqual((await duplicate.receive(timeout=2)).data, 4009)
                offer = {"type": "offer", "sdp": "offer with bundled ICE candidates"}
                answer = {"type": "answer", "sdp": "answer with bundled ICE candidates"}
                await phone.send_json(offer)
                self.assertEqual(await viewer.receive_json(timeout=2), offer)
                await viewer.send_json(answer)
                self.assertEqual(await phone.receive_json(timeout=2), answer)
                await viewer.send_bytes(b"\x00\x01\x02")
                await phone.send_bytes(b"\x01\x04\x05")
                self.assertEqual((await viewer.receive(timeout=2)).data, b"\x01\x04\x05")
                for event in ("user", "assistant", "interrupted"):
                    caption = {"type": event, "value": "test"}
                    await phone.send_json(caption)
                    message = await viewer.receive(timeout=2)
                    self.assertEqual(message.type, WSMsgType.TEXT)
                    self.assertEqual(json.loads(message.data), caption)
                await phone.close()
                self.assertEqual((await viewer.receive(timeout=2)).data, 4001)
        async with self.client.ws_connect("/ws/viewer", origin=self.origin) as stale:
            await stale.send_str(self.CODE)
            self.assertEqual((await stale.receive(timeout=2)).data, 4004)


if __name__ == "__main__":
    unittest.main()
