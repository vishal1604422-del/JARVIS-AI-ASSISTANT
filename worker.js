const TEXT_MODEL = "openai/gpt-oss-120b:nitro";
const VISION_MODEL = "google/gemini-2.0-flash-001";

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

function makeHistory(raw, userContent) {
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
  if (last?.role === "user" && typeof userContent === "string" && last.content === userContent) {
    items.pop();
  }

  while (items.length && items[0].role !== "user") {
    items.shift();
  }

  const merged = [];
  for (const item of items) {
    const previous = merged[merged.length - 1];
    if (previous && previous.role === item.role && typeof previous.content === "string") {
      previous.content += "\n" + item.content;
    } else {
      merged.push({ ...item });
    }
  }

  merged.push({ role: "user", content: userContent });
  return merged.slice(-12);
}

export default {
  async fetch(request, env) {
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: CORS_HEADERS });
    }

    if (request.method === "GET") {
      return json({
        success: true,
        message: "JARVIS OpenRouter Worker is running (Text + Vision + Files + APK)",
        provider: "OpenRouter",
        textModel: TEXT_MODEL,
        visionModel: VISION_MODEL
      });
    }

    if (request.method !== "POST") {
      return json({ success: false, error: "Method not allowed" }, 405);
    }

    if (!env.OPENROUTER_API_KEY) {
      return json({ success: false, error: "OPENROUTER_API_KEY is not configured" }, 500);
    }

    try {
      let body;
      try {
        body = await request.json();
      } catch {
        return json({ success: false, error: "Invalid JSON" }, 400);
      }

      const message = String(body.message || "").trim();
      const attachments = Array.isArray(body.attachments) ? body.attachments.slice(0, 4) : [];

      if (!message && !attachments.length) {
        return json({ success: false, error: "Message or attachment required" }, 400);
      }

      let hasMedia = false;
      let combinedText = message || "इस फ़ाइल या फ़ोटो को ध्यान से देखकर विस्तार से समझाओ।";
      const contentParts = [];

      for (const att of attachments) {
        if (!att || typeof att !== "object") continue;
        const name = String(att.name || "file").slice(0, 120);

        if (typeof att.textContent === "string" && att.textContent.trim()) {
          combinedText += `\n\n--- फ़ाइल: ${name} ---\n${att.textContent.slice(0, 25000)}`;
        } else if (typeof att.dataUrl === "string" && att.dataUrl.startsWith("data:")) {
          hasMedia = true;
          contentParts.push({
            type: "image_url",
            image_url: { url: att.dataUrl }
          });
        }
      }

      let finalUserContent;
      if (hasMedia) {
        finalUserContent = [
          { type: "text", text: combinedText.slice(0, 30000) },
          ...contentParts
        ];
      } else {
        finalUserContent = combinedText.slice(0, 30000);
      }

      const selectedModel = hasMedia ? VISION_MODEL : TEXT_MODEL;
      const history = makeHistory(body.history, finalUserContent);

      const controller = new AbortController();
      const timeout = setTimeout(() => controller.abort(), 35000);

      let response;
      try {
        response = await fetch("https://openrouter.ai/api/v1/chat/completions", {
          method: "POST",
          signal: controller.signal,
          headers: {
            "Authorization": `Bearer ${env.OPENROUTER_API_KEY}`,
            "Content-Type": "application/json",
            "HTTP-Referer": "https://jarvis-ai-assistant",
            "X-Title": "JARVIS AI Assistant"
          },
          body: JSON.stringify({
            model: selectedModel,
            messages: [
              {
                role: "system",
                content:
                  "You are JARVIS, an intelligent and helpful personal AI assistant. " +
                  "Understand the user's intent carefully. " +
                  "Reply naturally in the user's language, especially Hinglish, Hindi and English. " +
                  "When images, PDFs, APKs or files are attached, analyze them accurately and clearly. " +
                  "Give accurate, direct and useful answers."
              },
              ...history
            ],
            temperature: 0.4,
            max_tokens: 1000,
            stream: false
          })
        });
      } finally {
        clearTimeout(timeout);
      }

      const data = await response.json();

      if (!response.ok) {
        return json({
          success: false,
          error: "OpenRouter request failed",
          status: response.status,
          details: data.error?.message || "AI service unavailable"
        }, 502);
      }

      const reply = data.choices?.[0]?.message?.content;
      if (!reply || !String(reply).trim()) {
        return json({ success: false, error: "AI returned an empty response" }, 502);
      }

      return json({
        success: true,
        reply: String(reply).trim(),
        provider: "OpenRouter",
        model: data.model || selectedModel
      });

    } catch (error) {
      return json({
        success: false,
        error: error.name === "AbortError" ? "AI response timed out" : "AI connection failed",
        details: error.message
      }, 500);
    }
  }
};
