/**
 * ريلاي المكالمة الحية — طبقة النقل بس، JavaScript، Durable Object واحد.
 *
 * المشروع كله بايثون؛ الملف ده حاجة واحدة: سوكيت. مفيش هنا أي منطق صوت، ولا
 * حالة مكالمة، ولا ترميز، ولا سياسة. بيقبل سوكيت، بيوصّل فريمات، وبيحتفظ بآخر
 * ثانيتين عشان اللي يتقطع يكمّل من غير ما يضيع كلام.
 *
 * العقد مطابق للمرجع في live/server.py حرف بحرف:
 *   فريم = 1 بايت نوع + 4 بايت رقم متسلسل (little endian) + الصوت
 *     1 = صوت من الموبايل للكمبيوتر
 *     2 = صوت من الكمبيوتر للموبايل
 *     3 = تحكم (JSON)
 *   أول رسالة من العميل: {"role":"pc"|"phone","room":"default","resume_from":<seq>}
 *   رد السيرفر: {"t":"hello","role":...,"peer":<bool>,"replayed":<n>}
 *
 * السوكيتات بتتسجّل بالـhibernation API (state.acceptWebSocket) عشان الـDO
 * يفضل شايف الاتنين حتى لو الـinstance اتوقف بينهم؛ وبنعرف دور كل سوكيت من
 * الـattachment بتاعه مش من متغير في الذاكرة.
 */

const BACKLOG = 100;          // ٢ ثانية عند فريم ٢٠ مللي
const ROOM_NAME = "toma";     // غرفة واحدة — كمبيوتر واحد وموبايل واحد

export class Room {
  constructor(state, env) {
    this.state = state;
    this.backlog = { 1: [], 2: [] };   // آخر الفريمات لكل اتجاه
  }

  async fetch(request) {
    const upgrade = (request.headers.get("Upgrade") || "").toLowerCase();
    if (upgrade !== "websocket") {
      return new Response(JSON.stringify({ ok: false, error: "websocket only" }), {
        status: 426, headers: { "content-type": "application/json" },
      });
    }
    const pair = new WebSocketPair();
    const client = pair[0];
    const server = pair[1];
    // بتسجّل السوكيت عند الـDO بدل ما يفضل معلّق في الذاكرة
    this.state.acceptWebSocket(server);
    return new Response(null, { status: 101, webSocket: client });
  }

  /** السوكيت التاني — بنلاقيه من السوكيتات المسجّلة نفسها. */
  peerOf(ws) {
    const me = ws.deserializeAttachment() || {};
    for (const other of this.state.getWebSockets()) {
      if (other === ws) continue;
      const info = other.deserializeAttachment() || {};
      if (info.role && me.role && info.role !== me.role) return other;
      if (!info.role && me.role) return other;   // لسه مابعتش hello
    }
    return null;
  }

  async webSocketMessage(ws, message) {
    const info = ws.deserializeAttachment() || {};

    // ---------- المصافحة ----------
    if (!info.role) {
      let hello = null;
      try { hello = JSON.parse(typeof message === "string" ? message : ""); } catch (e) { hello = null; }
      if (!hello || !hello.role) {
        try { ws.send(JSON.stringify({ t: "error", error: "hello required" })); } catch (e) {}
        return;
      }
      const role = hello.role === "pc" ? "pc" : "phone";
      ws.serializeAttachment({ role: role });
      const resume = Number(hello.resume_from || 0);
      // اتصال جديد (resume_from=0) = مكالمة جديدة: الباك لوج القديم بيتشال،
      // وإلا أول ما يتوصّل هيكمّل صوت مكالمة قديمة من نصها.
      if (resume === 0) {
        this.backlog = { 1: [], 2: [] };
      }
      // اللي فاته وقت القطع: الموبايل بيستقبل نوع ٢، والكمبيوتر بيستقبل نوع ١.
      const kind = role === "phone" ? 2 : 1;
      let replayed = 0;
      for (const frame of this.backlog[kind]) {
        if (readSeq(frame) > resume) {
          try { ws.send(frame); replayed += 1; } catch (e) { break; }
        }
      }
      const peer = this.peerOf(ws);
      try {
        ws.send(JSON.stringify({
          t: "hello", role: role, peer: !!peer, replayed: replayed,
        }));
      } catch (e) {}
      // الطرف التاني لازم يعرف إن الحد التاني بقى موجود: من غير كده
      // اللي دخل الأول بيفضل فاكر إنه لوحده لحد ما يبعت هو حاجة.
      if (peer) {
        try {
          peer.send(JSON.stringify({ t: "hello", role: role, peer: true, joined: role, replayed: 0 }));
        } catch (e) {}
      }
      return;
    }

    // ---------- فريم صوت أو تحكم ----------
    if (typeof message === "string") return;   // مفيش نص بعد المصافحة
    const view = new Uint8Array(message);
    if (view.length < 5) return;
    const kind = view[0];
    if (kind === 1 || kind === 2) {
      const list = this.backlog[kind];
      list.push(message);
      if (list.length > BACKLOG) list.shift();
    }
    const peer = this.peerOf(ws);
    if (peer) {
      try { peer.send(message); } catch (e) {}
    }
  }

  async webSocketClose(ws) {
    try { ws.close(); } catch (e) {}
  }

  async webSocketError(ws) {
    try { ws.close(); } catch (e) {}
  }
}

function readSeq(buffer) {
  try {
    const view = new Uint8Array(buffer);
    if (view.length < 5) return 0;
    return view[1] | (view[2] << 8) | (view[3] << 16) | (view[4] << 24);
  } catch (e) {
    return 0;
  }
}


// ---------------------------------------------------------------- مفاتيح جيميني
// بولّ المفاتيح عايش هنا مش في التطبيق: المفتاح ماينزلش الموبايل أبدًا،
// والدوران بيحصل في مكان واحد. الاختيار «لزقة»: بنفضل آخر مفتاح نجح لحد
// ما جوجل ترفضه، مش بنلف على المفاتيح مع كل طلب.
async function poolOf(env) {
  if (env.GEMINI_KV) {
    const raw = await env.GEMINI_KV.get("gemini_keys");
    if (raw) {
      try {
        const a = JSON.parse(raw);
        if (Array.isArray(a) && a.length) return a;
      } catch (e) {}
    }
  }
  const single = env.GEMINI_KEY || (env.GEMINI_KV ? await env.GEMINI_KV.get("gemini_key") : null);
  return single ? [{ label: "key-1", key: single, dropped: false }] : [];
}

async function savePool(env, pool) {
  if (env.GEMINI_KV) await env.GEMINI_KV.put("gemini_keys", JSON.stringify(pool));
}

/** ثلاث حالات مختلفة: مفتاح خلص، مفتاح غلط، ومشكلة تانية. */
function classify(status, text) {
  const t = String(text || "").toLowerCase();
  if (status === 429 || t.includes("resource_exhausted") || t.includes("quota") ||
      t.includes("rate limit") || t.includes("too many requests")) return "spent";
  if (status === 403 || status === 400 || t.includes("api_key_invalid") ||
      t.includes("api key not valid") || t.includes("invalid api key") ||
      t.includes("permission_denied")) return "invalid";
  return "other";
}

function parseKeys(body) {
  const out = [];
  const push = (label, key) => {
    const k = String(key || "").trim();
    if (k.length < 20) return;
    out.push({ label: String(label || "").trim() || ("key-" + (out.length + 1)), key: k, dropped: false });
  };
  if (Array.isArray(body.keys)) {
    for (const it of body.keys) {
      if (typeof it === "string") push("", it);
      else if (it && it.key) push(it.label, it.key);
    }
  } else if (typeof body.keys === "string") {
    for (const line of body.keys.split(/\r?\n/)) {
      const l = line.trim();
      if (!l || l.startsWith("#")) continue;
      const eq = l.indexOf("=");
      if (eq > 0) push(l.slice(0, eq), l.slice(eq + 1));
      else push("", l);
    }
  } else if (body.key) {
    push(body.label, body.key);
  }
  return out;
}

async function mintFor(env, gkey) {
  const now = Date.now();
  const body = {
    uses: 1,
    expireTime: new Date(now + 30 * 60 * 1000).toISOString(),
    newSessionExpireTime: new Date(now + 60 * 1000).toISOString(),
    liveConnectConstraints: {
      model: "gemini-live-1",
      config: { responseModalities: ["AUDIO"], sessionResumption: {} },
    },
  };
  const r = await fetch(
    "https://generativelanguage.googleapis.com/v1beta/auth_tokens?key=" + encodeURIComponent(gkey),
    { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(body) }
  );
  const text = await r.text();
  return { ok: r.ok, status: r.status, text };
}

function json(obj, status = 200) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: { "content-type": "application/json" },
  });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    // ---------- توكن جيميني قصير العمر (بولّ مفاتيح بدوران لزق) ----------
    if (url.pathname === "/token") {
      const key = request.headers.get("X-Toma-Key") || "";
      if (!env.TOMA_KEY || key !== env.TOMA_KEY) return json({ error: "bad key" }, 401);
      let pool = await poolOf(env);
      if (!pool.length) return json({ error: "no gemini key on server" }, 503);
      const active = env.GEMINI_KV ? await env.GEMINI_KV.get("gemini_active") : null;
      let startIdx = pool.findIndex((k) => k.label === active && !k.dropped);
      if (startIdx < 0) startIdx = 0;
      const order = [];
      for (let i = 0; i < pool.length; i++) order.push(pool[(startIdx + i) % pool.length]);
      let spent = 0, invalid = 0, lastErr = "";
      for (const item of order) {
        if (item.dropped) continue;
        const res = await mintFor(env, item.key);
        if (res.ok) {
          let o = {};
          try { o = JSON.parse(res.text); } catch (e) { return json({ error: "bad gemini json" }, 502); }
          if (env.GEMINI_KV) await env.GEMINI_KV.put("gemini_active", item.label);
          return json({ token: o.name || "", expire: o.expireTime || "", key: item.label, tried: spent + invalid });
        }
        const kind = classify(res.status, res.text);
        lastErr = res.text.slice(0, 200);
        if (kind === "spent") { spent += 1; continue; }
        if (kind === "invalid") {
          invalid += 1;
          item.dropped = true;          // مفتاح غلط بيتشال بدل ما يتجرّب للأبد
          await savePool(env, pool);
          continue;
        }
        return json({ error: "gemini token failed", status: res.status, detail: lastErr }, 502);
      }
      return json({ error: "all keys spent", tried: spent + invalid, spent: spent, invalid: invalid }, 429);
    }
    // ---------- إدارة بولّ المفاتيح ----------
    if (url.pathname === "/keys") {
      const key = request.headers.get("X-Toma-Key") || "";
      if (!env.TOMA_KEY || key !== env.TOMA_KEY) return json({ error: "bad key" }, 401);
      if (!env.GEMINI_KV) return json({ error: "no kv binding" }, 503);
      if (request.method === "GET") {
        const pool = await poolOf(env);
        const active = await env.GEMINI_KV.get("gemini_active");
        return json({ count: pool.length, active: active || "", keys: pool.map((k) => ({ label: k.label, dropped: !!k.dropped })) });
      }
      if (request.method === "DELETE") {
        await env.GEMINI_KV.delete("gemini_keys");
        await env.GEMINI_KV.delete("gemini_active");
        await env.GEMINI_KV.delete("gemini_key");
        return json({ ok: true, cleared: true });
      }
      if (request.method !== "POST") return json({ error: "GET, POST or DELETE only" }, 405);
      let body = {};
      try { body = await request.json(); } catch (e) { return json({ error: "bad json" }, 400); }
      const keys = parseKeys(body);
      if (!keys.length) return json({ error: "no usable keys" }, 400);
      // لو المفتاح اتبعت قبل كده بنحافظ على علامة dropped
      const old = await poolOf(env);
      for (const k of keys) {
        const prev = old.find((o) => o.key === k.key);
        if (prev) { k.label = prev.label; k.dropped = !!prev.dropped; }
      }
      await savePool(env, keys);
      return json({ ok: true, count: keys.length, labels: keys.map((k) => k.label) });
    }
    if (url.pathname === "/ws") {
      const id = env.ROOM.idFromName(ROOM_NAME);
      return env.ROOM.get(id).fetch(request);
    }
    return new Response(
      JSON.stringify({ ok: true, name: "toma-live", version: "1.0.0" }),
      { headers: { "content-type": "application/json" } }
    );
  },
};
