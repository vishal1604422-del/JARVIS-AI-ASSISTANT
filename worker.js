
const MODEL = "openai/gpt-oss-120b:nitro";

const CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  "Access-Control-Allow-Headers": "Content-Type"
};

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      ...CORS_HEADERS,
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store"
    }
  });
}

function makeHistory(raw, message) {
  const items = [];

  if (Array.isArray(raw)) {
    for (const item of raw.slice(-10)) {
      if (!item || typeof item !== "object") continue;

      let role = item.role;

      if (role === "assistant" || role === "model") {
        role = "assistant";
      } else if (role !== "user") {
        continue;
      }

      const content = String(
        item.text ?? item.content ?? ""
      ).trim().slice(0, 3000);

      if (content) items.push({ role, content });
    }
  }

  const last = items[items.length - 1];

  if (last?.role === "user" && last.content === message) {
    items.pop();
  }

  while (items.length && items[0].role !== "user") {
    items.shift();
  }

  const merged = [];

  for (const item of items) {
    const previous = merged[merged.length - 1];

    if (previous && previous.role === item.role) {
      previous.content += "\n" + item.content;
    } else {
      merged.push({ ...item });
    }
  }

  merged.push({ role: "user", content: message });

  return merged.slice(-12);
}

export default {
  async fetch(request, env) {

    if (request.method === "OPTIONS") {
      return new Response(null, {
        status: 204,
        headers: CORS_HEADERS
      });
    }

    if (request.method === "GET") {
      return json({
        success: true,
        message: "JARVIS OpenRouter Worker is running",
        provider: "OpenRouter",
        model: MODEL
      });
    }

    if (request.method !== "POST") {
      return json({
        success: false,
        error: "Method not allowed"
      }, 405);
    }

    if (!env.OPENROUTER_API_KEY) {
      return json({
        success: false,
        error: "OPENROUTER_API_KEY is not configured"
      }, 500);
    }

    try {
      let body;

      try {
        body = await request.json();
      } catch {
        return json({
          success: false,
          error: "Invalid JSON"
        }, 400);
      }

      const message = String(body.message || "").trim();

      if (!message) {
        return json({
          success: false,
          error: "Message required"
        }, 400);
      }

      const history = makeHistory(
        body.history,
        message.slice(0, 10000)
      );

      const controller = new AbortController();
      const timeout = setTimeout(
        () => controller.abort(),
        25000
      );

      let response;

      try {
        response = await fetch(
          "https://openrouter.ai/api/v1/chat/completions",
          {
            method: "POST",
            signal: controller.signal,
            headers: {
              "Authorization": `Bearer ${env.OPENROUTER_API_KEY}`,
              "Content-Type": "application/json",
              "HTTP-Referer": "https://jarvis-ai-assistant",
              "X-Title": "JARVIS AI Assistant"
            },
            body: JSON.stringify({
              model: MODEL,
              messages: [
                {
                  role: "system",
                  content:
                    "You are JARVIS, an intelligent and helpful personal AI assistant. " +
                    "Understand the user's intent carefully. " +
                    "Reply naturally in the user's language, especially Hindi and English. " +
                    "Give accurate, direct and useful answers. " +
                    "Avoid unnecessary introductions and repetition. " +
                    "If you are unsure about a fact, say so instead of inventing it. " +
                    "Keep simple answers short and explain complex topics clearly."
                },
                ...history
              ],
              temperature: 0.3,
              max_tokens: 700,
              stream: false,
              provider: {
                sort: "latency",
                allow_fallbacks: true
              }
            })
          }
        );
      } finally {
        clearTimeout(timeout);
      }

      const data = await response.json();

      if (!response.ok) {
        console.log("OpenRouter error:", response.status);

        return json({
          success: false,
          error: "OpenRouter request failed",
          status: response.status,
          details: data.error?.message || "AI service unavailable"
        }, 502);
      }

      const reply = data.choices?.[0]?.message?.content;

      if (!reply || !String(reply).trim()) {
        return json({
          success: false,
          error: "AI returned an empty response"
        }, 502);
      }

      return json({
        success: true,
        reply: String(reply).trim(),
        provider: "OpenRouter",
        model: data.model || MODEL
      });

    } catch (error) {
      console.log("JARVIS error:", error.message);

      return json({
        success: false,
        error: error.name === "AbortError"
          ? "AI response timed out"
          : "AI connection failed",
        details: error.message
      }, 500);
    }
  }
};
