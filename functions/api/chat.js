
const OPENROUTER_URL = "https://openrouter.ai/api/v1/chat/completions";
const MODEL = "openai/gpt-oss-120b:nitro";
const MAX_MESSAGE_LENGTH = 8000;
const MAX_HISTORY_ITEMS = 12;
const MAX_HISTORY_TEXT = 4000;

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff"
    }
  });
}

function cleanText(value, maxLength) {
  if (typeof value !== "string") return "";
  return value.trim().slice(0, maxLength);
}

export async function onRequest({ request, env }) {
  if (request.method === "OPTIONS") {
    return new Response(null, { status: 204 });
  }

  if (request.method !== "POST") {
    return json({ success: false, error: "Method not allowed" }, 405);
  }

  const apiKey = env.OPENROUTER_API_KEY;
  if (!apiKey) {
    return json({ success: false, error: "Server API key is not configured" }, 500);
  }

  let body;
  try {
    const contentType = request.headers.get("content-type") || "";
    if (!contentType.includes("application/json")) {
      return json({ success: false, error: "JSON request required" }, 415);
    }

    const raw = await request.text();
    if (raw.length > 50000) {
      return json({ success: false, error: "Request too large" }, 413);
    }
    body = JSON.parse(raw);
  } catch {
    return json({ success: false, error: "Invalid request data" }, 400);
  }

  const userMessage = cleanText(body.message, MAX_MESSAGE_LENGTH);
  if (!userMessage) {
    return json({ success: false, error: "Message is empty" }, 400);
  }

  const history = Array.isArray(body.history) ? body.history : [];
  const safeHistory = history.slice(-MAX_HISTORY_ITEMS).map(item => {
    const role = item?.role === "assistant" ? "assistant" : "user";
    const content = cleanText(
      item?.text ?? item?.content ?? "",
      MAX_HISTORY_TEXT
    );
    return content ? { role, content } : null;
  }).filter(Boolean);

  const messages = [
    {
      role: "system",
      content: "You are JARVIS, a helpful AI assistant. Reply naturally and clearly in the user's language. Be concise when appropriate. Never claim to have performed a phone action unless the app confirms it."
    },
    ...safeHistory,
    { role: "user", content: userMessage }
  ];

  try {
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 25000);

    let upstream;
    try {
      upstream = await fetch(OPENROUTER_URL, {
        method: "POST",
        signal: controller.signal,
        headers: {
          "Authorization": `Bearer ${apiKey}`,
          "Content-Type": "application/json",
          "HTTP-Referer": "https://jarvis-ai-assistant.pages.dev",
          "X-Title": "JARVIS AI Assistant"
        },
        body: JSON.stringify({
          model: MODEL,
          messages,
          temperature: 0.6,
          max_tokens: 1200,
          stream: false
        })
      });
    } finally {
      clearTimeout(timeout);
    }

    const result = await upstream.json().catch(() => ({}));

    if (!upstream.ok) {
      console.error("OpenRouter error status:", upstream.status);
      return json({
        success: false,
        error: upstream.status === 429
          ? "AI service is busy. Please try again shortly."
          : "AI service could not complete the request."
      }, upstream.status === 429 ? 429 : 502);
    }

    const reply = result?.choices?.[0]?.message?.content;
    if (typeof reply !== "string" || !reply.trim()) {
      return json({ success: false, error: "AI returned an empty response" }, 502);
    }

    return json({
      success: true,
      reply: reply.trim()
    });
  } catch (error) {
    console.error("Chat backend error:", error?.name || "UnknownError");

    return json({
      success: false,
      error: error?.name === "AbortError"
        ? "AI response timed out. Please try again."
        : "Connection problem. Please try again."
    }, 504);
  }
        }

