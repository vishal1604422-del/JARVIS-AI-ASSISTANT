
const MODEL = "@cf/google/gemma-4-26b-a4b-it";
const GEMINI_MODEL = "gemini-2.5-flash";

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
    for (const item of raw) {
      if (!item || typeof item !== "object") continue;

      let role = item.role;

      if (role === "assistant" || role === "model") {
        role = "assistant";
      } else if (role !== "user") {
        continue;
      }

      const content = String(
        item.text ?? item.content ?? ""
      ).trim();

      if (content) items.push({ role, content });
    }
  }

  const last = items[items.length - 1];

  if (
    last &&
    last.role === "user" &&
    last.content === message
  ) {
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
        message: "JARVIS Worker is running",
        model: MODEL
      });
    }

    if (request.method !== "POST") {
      return json({
        success: false,
        error: "Method not allowed"
      }, 405);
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

      const history = makeHistory(body.history, message);

      // Primary AI: Cloudflare Workers AI
      if (env.AI) {
        try {
          const messages = [
            {
              role: "system",
              content: "You are JARVIS, a helpful AI assistant. Reply clearly and naturally in the user's language."
            },
            ...history
          ];

          const result = await env.AI.run(MODEL, {
            messages,
            chat_template_kwargs: {
              enable_thinking: false
            }
          });

          const reply =
            result?.response ||
            result?.choices?.[0]?.message?.content;

          if (reply && String(reply).trim()) {
            return json({
              success: true,
              reply: String(reply).trim(),
              provider: "Cloudflare AI"
            });
          }

          throw new Error("Cloudflare AI returned no text");

        } catch (error) {
          console.log("Cloudflare AI failed:", error.message);
        }
      }

      // Backup AI: Google Gemini
      if (env.GEMINI_API_KEY) {
        try {
          const contents = history.map(item => ({
            role: item.role === "assistant" ? "model" : "user",
            parts: [{ text: item.content }]
          }));

          const response = await fetch(
            `https://generativelanguage.googleapis.com/v1beta/models/${GEMINI_MODEL}:generateContent`,
            {
              method: "POST",
              headers: {
                "Content-Type": "application/json",
                "x-goog-api-key": env.GEMINI_API_KEY
              },
              body: JSON.stringify({
                systemInstruction: {
                  parts: [{
                    text: "You are JARVIS, a helpful AI assistant. Reply clearly and naturally in the user's language."
                  }]
                },
                contents,
                generationConfig: {
                  temperature: 0.7,
                  maxOutputTokens: 1024
                }
              })
            }
          );

          const data = await response.json();

          const reply = data.candidates?.[0]?.content?.parts
            ?.map(part => part.text || "")
            .join("")
            .trim();

          if (response.ok && reply) {
            return json({
              success: true,
              reply,
              provider: "Gemini"
            });
          }

          console.log("Gemini failed:", data.error?.message);

        } catch (error) {
          console.log("Gemini request failed:", error.message);
        }
      }

      return json({
        success: false,
        error: "Both AI services are unavailable"
      }, 503);

    } catch (error) {
      console.log("Worker error:", error.message);

      return json({
        success: false,
        error: "Server error"
      }, 500);
    }
  }
};
                    
