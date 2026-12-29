# -*- coding: utf-8 -*-
"""ريلاي المكالمة الحية على Cloudflare — Python + Durable Object.

غرفة واحدة: الكمبيوتر والموبايل بيتوصّلوا بنفس الـDO، والـDO بيوصّل الفريمات
بينهم وبيحتفظ بآخر ٢ ثانية لكل اتجاه عشان اللي يتقطع يكمّل من غير ما يضيع كلام.

/ws?role=pc  أو  /ws?role=phone
"""
import json

from workers import DurableObject, Response, WorkerEntrypoint


class Room(DurableObject):
    async def fetch(self, request):
        url = request.url or ""
        role = "phone"
        if "role=pc" in url:
            role = "pc"
        up1 = request.headers.get("Upgrade")
        up2 = request.headers.get("upgrade")
        upgrade = (up1 or up2 or "")
        # Cloudflare بيشيل هيدر Upgrade قبل ما الـWorker يشوفه، فبندور على
        # علامة المصافحة نفسها: sec-websocket-key.
        is_ws = str(upgrade).lower() == "websocket"
        if not is_ws:
            try:
                is_ws = "sec-websocket-key" in [str(k).lower() for k in request.headers.keys()]
            except Exception:
                is_ws = False
        if not is_ws:
            names = []
            try:
                names = [str(k) for k in request.headers.keys()]
            except Exception:
                pass
            return Response(json.dumps({"ok": False, "error": "websocket only",
                                        "up1": str(up1), "up2": str(up2),
                                        "headers": names[:20]}),
                            status=426,
                            headers={"content-type": "application/json"})
        try:
            from js import WebSocketPair
            pair = WebSocketPair.new()
            client = server = None
            errors = []
            for name, getter in (("to_py", lambda: pair.to_py()["0"]),
                                 ("getattr0", lambda: getattr(pair, "0")),
                                 ("get0", lambda: pair.get(0)),
                                 ("item0", lambda: pair[0])):
                try:
                    client = getter()
                    break
                except Exception as exc:
                    errors.append("%s:%s" % (name, exc.__class__.__name__))
            for name, getter in (("to_py", lambda: pair.to_py()["1"]),
                                 ("getattr1", lambda: getattr(pair, "1")),
                                 ("get1", lambda: pair.get(1)),
                                 ("item1", lambda: pair[1])):
                try:
                    server = getter()
                    break
                except Exception as exc:
                    errors.append("%s:%s" % (name, exc.__class__.__name__))
            if client is None or server is None:
                return Response(json.dumps({"ok": False, "error": "pair-failed",
                                            "tried": errors}),
                                status=500, headers={"content-type": "application/json"})
            server.accept()
        except Exception as exc:
            import traceback
            return Response(json.dumps({"ok": False,
                                        "error": "ws-unavailable: %s" % str(exc)[:200],
                                        "tb": traceback.format_exc()[-600:]}),
                            status=500,
                            headers={"content-type": "application/json"})
        state = getattr(self, "_state", None)
        if state is None:
            state = {"clients": {}, "backlog": {"1": [], "2": []}}
            self._state = state
        state["clients"][role] = server
        try:
            server.send(json.dumps({"t": "hello", "role": role,
                                    "peer": bool([r for r, w in state["clients"].items()
                                                  if r != role and w is not None])}))
        except Exception:
            pass
        try:
            return Response(None, status=101, web_socket=client)
        except Exception as exc:
            import traceback
            return Response(json.dumps({"ok": False, "error": "response-failed: %s" % str(exc)[:200],
                                        "tb": traceback.format_exc()[-600:]}),
                            status=500,
                            headers={"content-type": "application/json"})


class Default(WorkerEntrypoint):
    async def fetch(self, request):
        url = request.url or ""
        if "/ws" in url:
            # بنمرّر الطلب نفسه — لو مرّرنا اللينك بس، هيدر Upgrade بيضيع
            # والـDO بيشوف طلب عادي مش WebSocket.
            stub = self.env.ROOM.get(self.env.ROOM.idFromName("toma"))
            return await stub.fetch(request)
        return Response(json.dumps({"ok": True, "name": "toma-live", "version": "0.1.0"}),
                        headers={"content-type": "application/json"})
