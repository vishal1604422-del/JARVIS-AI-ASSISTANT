const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, PATCH, DELETE, OPTIONS",
  "Access-Control-Allow-Headers": "Authorization, Content-Type, X-File-Name",
  "Access-Control-Expose-Headers": "Content-Disposition",
  "Cache-Control": "no-store"
};

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { ...CORS, "Content-Type": "application/json; charset=utf-8" }
  });
}

function clean(value, max = 500) {
  return typeof value === "string" ? value.trim().slice(0, max) : "";
}

function safeName(value) {
  return clean(value, 160).replace(/[\\/\r\n"]/g, "_") || "upload";
}

async function readJson(request, maxBytes = 64 * 1024) {
  const raw = await request.text();
  if (new TextEncoder().encode(raw).length > maxBytes) throw new Error("BODY_TOO_LARGE");
  try { return JSON.parse(raw); } catch { throw new Error("INVALID_JSON"); }
}

async function verifyGoogleToken(idToken, clientId) {
  if (!idToken || !clientId) return null;
  const url = new URL("https://oauth2.googleapis.com/tokeninfo");
  url.searchParams.set("id_token", idToken);
  const response = await fetch(url);
  if (!response.ok) return null;
  const claims = await response.json().catch(() => null);
  const now = Math.floor(Date.now() / 1000);
  if (!claims || claims.aud !== clientId || !claims.sub ||
      !["accounts.google.com", "https://accounts.google.com"].includes(claims.iss) ||
      Number(claims.exp) <= now || claims.email_verified !== "true") return null;
  return {
    id: String(claims.sub),
    email: clean(claims.email, 320).toLowerCase(),
    name: clean(claims.name, 120),
    picture: clean(claims.picture, 1000)
  };
}

async function authenticate(request, env) {
  const auth = request.headers.get("Authorization") || "";
  const match = auth.match(/^Bearer\s+(.+)$/i);
  if (!match) return null;
  return verifyGoogleToken(match[1], env.GOOGLE_CLIENT_ID);
}

async function requireUser(request, env) {
  const identity = await authenticate(request, env);
  if (!identity) return { error: json({ success: false, error: "Google sign-in required" }, 401) };
  if (!env.DB) return { error: json({ success: false, error: "D1 database binding DB is not configured" }, 503) };
  const user = await env.DB.prepare(
    "SELECT id, email, name, picture, created_at, updated_at FROM users WHERE id = ?"
  ).bind(identity.id).first();
  if (!user) return { error: json({ success: false, error: "Account not found. Sign in again." }, 401) };
  return { identity, user };
}

async function handleApi(request, env, url) {
  const path = url.pathname.replace(/\/+$/, "") || "/";
  if (path === "/api/health" && request.method === "GET") {
    return json({ success: true, service: "JARVIS Cloud Account API", d1: !!env.DB, r2: !!env.FILES });
  }

  if (path === "/api/auth/google" && request.method === "POST") {
    if (!env.DB) return json({ success: false, error: "D1 database binding DB is not configured" }, 503);
    let body;
    try { body = await readJson(request); }
    catch (e) { return json({ success: false, error: e.message === "BODY_TOO_LARGE" ? "Request too large" : "Invalid JSON" }, e.message === "BODY_TOO_LARGE" ? 413 : 400); }
    const identity = await verifyGoogleToken(clean(body.idToken, 10000), env.GOOGLE_CLIENT_ID);
    if (!identity) return json({ success: false, error: "Google token is invalid or GOOGLE_CLIENT_ID is not configured" }, 401);
    await env.DB.prepare(
      "INSERT INTO users (id,email,name,picture,created_at,updated_at) VALUES (?,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP) " +
      "ON CONFLICT(id) DO UPDATE SET email=excluded.email,name=excluded.name,picture=excluded.picture,updated_at=CURRENT_TIMESTAMP"
    ).bind(identity.id, identity.email, identity.name, identity.picture).run();
    const user = await env.DB.prepare(
      "SELECT id,email,name,picture,created_at,updated_at FROM users WHERE id=?"
    ).bind(identity.id).first();
    return json({ success: true, user });
  }

  const auth = await requireUser(request, env);
  if (auth.error) return auth.error;
  const { user } = auth;

  if (path === "/api/me" && request.method === "GET") return json({ success: true, user });

  if (path === "/api/me" && request.method === "PATCH") {
    let body;
    try { body = await readJson(request); }
    catch (e) { return json({ success: false, error: e.message === "BODY_TOO_LARGE" ? "Request too large" : "Invalid JSON" }, e.message === "BODY_TOO_LARGE" ? 413 : 400); }
    const name = clean(body.name, 120);
    const picture = clean(body.picture, 1000);
    await env.DB.prepare(
      "UPDATE users SET name=?,picture=?,updated_at=CURRENT_TIMESTAMP WHERE id=?"
    ).bind(name || user.name, picture || user.picture, user.id).run();
    const updated = await env.DB.prepare(
      "SELECT id,email,name,picture,created_at,updated_at FROM users WHERE id=?"
    ).bind(user.id).first();
    return json({ success: true, user: updated });
  }

  if (path === "/api/chats" && request.method === "GET") {
    const result = await env.DB.prepare(
      "SELECT id,title,created_at,updated_at FROM chats WHERE user_id=? ORDER BY updated_at DESC LIMIT 100"
    ).bind(user.id).all();
    return json({ success: true, chats: result.results || [] });
  }

  if (path === "/api/chats" && request.method === "POST") {
    let body;
    try { body = await readJson(request); }
    catch (e) { return json({ success: false, error: e.message === "BODY_TOO_LARGE" ? "Request too large" : "Invalid JSON" }, e.message === "BODY_TOO_LARGE" ? 413 : 400); }
    const id = crypto.randomUUID();
    const title = clean(body.title, 160) || "New chat";
    await env.DB.prepare(
      "INSERT INTO chats (id,user_id,title,created_at,updated_at) VALUES (?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)"
    ).bind(id, user.id, title).run();
    return json({ success: true, chat: { id, title } }, 201);
  }

  const chatMessages = path.match(/^\/api\/chats\/([a-f0-9-]+)\/messages$/i);
  if (chatMessages) {
    const chatId = chatMessages[1];
    const chat = await env.DB.prepare("SELECT id FROM chats WHERE id=? AND user_id=?")
      .bind(chatId, user.id).first();
    if (!chat) return json({ success: false, error: "Chat not found" }, 404);
    if (request.method === "GET") {
      const result = await env.DB.prepare(
        "SELECT id,role,content,created_at FROM messages WHERE chat_id=? AND user_id=? ORDER BY created_at ASC LIMIT 500"
      ).bind(chatId, user.id).all();
      return json({ success: true, messages: result.results || [] });
    }
    if (request.method === "POST") {
      let body;
      try { body = await readJson(request, 40 * 1024); }
      catch (e) { return json({ success: false, error: e.message === "BODY_TOO_LARGE" ? "Message too large" : "Invalid JSON" }, e.message === "BODY_TOO_LARGE" ? 413 : 400); }
      const role = body.role === "assistant" ? "assistant" : body.role === "user" ? "user" : "";
      const content = clean(body.content, 30000);
      if (!role || !content) return json({ success: false, error: "Valid role and content are required" }, 400);
      const id = crypto.randomUUID();
      await env.DB.prepare(
        "INSERT INTO messages (id,chat_id,user_id,role,content,created_at) VALUES (?,?,?,?,?,CURRENT_TIMESTAMP)"
      ).bind(id, chatId, user.id, role, content).run();
      await env.DB.prepare("UPDATE chats SET updated_at=CURRENT_TIMESTAMP WHERE id=? AND user_id=?")
        .bind(chatId, user.id).run();
      return json({ success: true, message: { id, role, content } }, 201);
    }
  }

  if (path === "/api/files" && request.method === "POST") {
    if (!env.FILES) return json({ success: false, error: "R2 bucket binding FILES is not configured" }, 503);
    const contentType = clean(request.headers.get("Content-Type"), 120).toLowerCase();
    const allowed = ["image/jpeg", "image/png", "image/webp", "application/pdf", "text/plain", "audio/mpeg", "audio/mp4", "audio/wav"];
    if (!allowed.includes(contentType)) return json({ success: false, error: "File type not allowed" }, 415);
    const data = await request.arrayBuffer();
    if (!data.byteLength || data.byteLength > 8 * 1024 * 1024) return json({ success: false, error: "File must be between 1 byte and 8 MB" }, 413);
    const id = crypto.randomUUID();
    const fileName = safeName(request.headers.get("X-File-Name"));
    const key = user.id + "/" + id;
    await env.FILES.put(key, data, { httpMetadata: { contentType } });
    try {
      await env.DB.prepare(
        "INSERT INTO files (id,user_id,r2_key,file_name,content_type,size,created_at) VALUES (?,?,?,?,?,?,CURRENT_TIMESTAMP)"
      ).bind(id, user.id, key, fileName, contentType, data.byteLength).run();
    } catch (e) {
      await env.FILES.delete(key);
      throw e;
    }
    return json({ success: true, file: { id, fileName, contentType, size: data.byteLength } }, 201);
  }

  const fileMatch = path.match(/^\/api\/files\/([a-f0-9-]+)$/i);
  if (fileMatch) {
    if (!env.FILES) return json({ success: false, error: "R2 bucket binding FILES is not configured" }, 503);
    const file = await env.DB.prepare(
      "SELECT id,r2_key,file_name,content_type,size FROM files WHERE id=? AND user_id=?"
    ).bind(fileMatch[1], user.id).first();
    if (!file) return json({ success: false, error: "File not found" }, 404);
    if (request.method === "GET") {
      const object = await env.FILES.get(file.r2_key);
      if (!object) return json({ success: false, error: "Stored file is missing" }, 404);
      return new Response(object.body, {
        headers: {
          ...CORS,
          "Content-Type": file.content_type,
          "Content-Length": String(file.size),
          "Content-Disposition": "inline; filename=\"" + safeName(file.file_name) + "\""
        }
      });
    }
    if (request.method === "DELETE") {
      await env.FILES.delete(file.r2_key);
      await env.DB.prepare("DELETE FROM files WHERE id=? AND user_id=?").bind(file.id, user.id).run();
      return json({ success: true });
    }
  }

  return json({ success: false, error: "API route not found" }, 404);
}

export default {
  async fetch(request, env) {
    if (request.method === "OPTIONS") return new Response(null, { status: 204, headers: CORS });
    const url = new URL(request.url);
    if (url.pathname === "/" && request.method === "GET") {
      return json({ success: true, service: "JARVIS Cloud Account API", endpoints: ["/api/auth/google", "/api/me", "/api/chats", "/api/files"] });
    }
    if (url.pathname.startsWith("/api/")) {
      try { return await handleApi(request, env, url); }
      catch (error) {
        console.error("JARVIS account API error:", error?.message || "unknown");
        return json({ success: false, error: "Cloud request failed" }, 500);
      }
    }
    return json({ success: false, error: "Not found" }, 404);
  }
};
