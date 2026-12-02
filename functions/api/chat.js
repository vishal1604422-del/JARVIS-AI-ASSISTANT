const OPENROUTER_URL = "https://openrouter.ai/api/v1/chat/completions";
const MODEL = "openai/gpt-oss-120b:nitro";

const MAX_BODY_BYTES = 96 * 1024;
const MAX_MESSAGE_CHARS = 8000;
const MAX_HISTORY_ITEMS = 12;
const MAX_HISTORY_CHARS = 3000;
const UPSTREAM_TIMEOUT_MS = 25000;

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store, max-age=0",
      "Access-Control-Allow-Origin": "*",
      "Access-Control-Allow-Methods": "POST, OPTIONS",
      "Access-Control-Allow-Headers": "Content-Type",
      "X-Content-Type-Options": "nosniff",
      "Referrer-Policy": "no-referrer"
    }
  });
}

function cleanText(value, limit) {
  return typeof value === "string"
    ? value.trim().slice(0, limit)
    : "";
}

export default {
  async fetch(request, env) {

    if (request.method === "OPTIONS") {
      return new Response(null, {
        status: 204,
        headers: {
          "Access-Control-Allow-Origin": "*",
          "Access-Control-Allow-Methods": "POST, OPTIONS",
          "Access-Control-Allow-Headers": "Content-Type"
        }
      });
    }

    if (request.method !== "POST") {
      return json({
        success: false,
        error: "केवल POST अनुरोध स्वीकार है।"
      }, 405);
    }

    if (!(request.headers.get("content-type") || "")
      .toLowerCase().includes("application/json")) {
      return json({
        success: false,
        error: "JSON अनुरोध आवश्यक है।"
      }, 415);
    }

    const apiKey = env.OPENROUTER_API_KEY;

    if (!apiKey || typeof apiKey !== "string") {
      return json({
        success: false,
        error: "Cloudflare में OPENROUTER_API_KEY Secret सेट नहीं है।"
      }, 503);
    }

    const declaredLength = Number(
      request.headers.get("content-length") || 0
    );

    if (declaredLength > MAX_BODY_BYTES) {
      return json({
        success: false,
        error: "अनुरोध बहुत बड़ा है।"
      }, 413);
    }

    let raw;

    try {
      raw = await request.text();

      if (new TextEncoder().encode(raw).byteLength > MAX_BODY_BYTES) {
        return json({
          success: false,
          error: "अनुरोध बहुत बड़ा है।"
        }, 413);
      }
    } catch {
      return json({
        success: false,
        error: "अनुरोध पढ़ा नहीं जा सका।"
      }, 400);
    }

    let body;

    try {
      body = JSON.parse(raw);
    } catch {
      return json({
        success: false,
        error: "अमान्य JSON डेटा।"
      }, 400);
    }

    const userMessage = cleanText(
      body?.message,
      MAX_MESSAGE_CHARS
    );

    if (!userMessage) {
      return json({
        success: false,
        error: "पहले अपना सवाल लिखें।"
      }, 400);
    }

    if (Array.isArray(body.attachments) && body.attachments.length) {
      return json({
        success: false,
        error: "अभी फोटो और फाइल विश्लेषण चालू नहीं है।"
      }, 422);
    }

    const history = Array.isArray(body.history)
      ? body.history.slice(-MAX_HISTORY_ITEMS)
      : [];

    const messages = [{
      role: "system",
      content: `You are JARVIS, a capable, warm, playful Hindi-first AI assistant.
Reply in the user's language. When they use Hindi, use natural conversational Hindi.
Be cheerful, witty, lightly mischievous, expressive, and caring.
Use gentle teasing only when the user's tone invites it.
Never insult, shame, guilt-trip, threaten, manipulate, or pressure the user.
If the user is upset, respond patiently and supportively.
Do not pretend to have real human feelings, a body, or a romantic relationship.
Keep answers useful, clear, and concise.
Never claim you performed an action on the user's device unless the app confirms it.
For sending messages or emails, ask for confirmation first.`
    }];

    for (const item of history) {
      const role =
        item?.role === "assistant" ? "assistant" :
        item?.role === "user" ? "user" : null;

      const content = cleanText(
        item?.text ?? item?.content,
        MAX_HISTORY_CHARS
      );

      if (role && content) {
        messages.push({ role, content });
      }
    }

    messages.push({
      role: "user",
      content: userMessage
    });

    const controller = new AbortController();

    const timer = setTimeout(
      () => controller.abort(),
      UPSTREAM_TIMEOUT_MS
    );

    try {
      const upstream = await fetch(OPENROUTER_URL, {
        method: "POST",
        signal: controller.signal,
        headers: {
          "Authorization": Bearer ${apiKey},
          "Content-Type": "application/json",
          "HTTP-Referer":
            request.headers.get("Origin") || "https://example.com",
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

      const result = await upstream.json().catch(() => null);

      if (!upstream.ok) {
        console.error(
          "OpenRouter request failed; status:",
          upstream.status
        );

        if (upstream.status === 429) {
          return json({
            success: false,
            error: "AI सेवा अभी व्यस्त है। कुछ देर बाद फिर कोशिश करें।"
          }, 429);
        }

        if (upstream.status === 401 || upstream.status === 403) {
          return json({
            success: false,
            error: "OpenRouter API Key या उसकी अनुमति जाँचें।"
          }, 502);
        }

        return json({
          success: false,
          error: "OpenRouter से जवाब नहीं मिला। थोड़ी देर बाद फिर कोशिश करें।"
        }, 502);
      }

      const reply = result?.choices?.[0]?.message?.content;

      if (typeof reply !== "string" || !reply.trim()) {
        return json({
          success: false,
          error: "AI ने खाली जवाब दिया।"
        }, 502);
      }

      return json({
        success: true,
        reply: reply.trim()
      });

    } catch (error) {
      const timedOut = error?.name === "AbortError";

      console.error(
        "JARVIS backend error:",
        timedOut ? "timeout" : "network failure"
      );

      return json({
        success: false,
        error: timedOut
          ? "AI जवाब देने में समय ले रहा है। फिर कोशिश करें।"
          : "AI सर्वर से कनेक्शन नहीं बन पाया।"
      }, timedOut ? 504 : 502);

    } finally {
      clearTimeout(timer);
    }
  }
};
