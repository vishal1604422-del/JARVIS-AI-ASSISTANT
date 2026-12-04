const OPENROUTER_URL = "https://openrouter.ai/api/v1/chat/completions";
const OPENROUTER_IMAGE_URL = "https://openrouter.ai/api/v1/images";
const OPENROUTER_VIDEO_URL = "https://openrouter.ai/api/v1/videos";

const TEXT_MODEL = "openai/gpt-oss-120b:nitro";
const TEXT_FALLBACK_MODELS = [
  "openai/gpt-oss-120b:nitro",
  "google/gemini-2.5-flash",
  "openrouter/auto"
];
const FAST_MODEL = "google/gemini-2.5-flash";
const FAST_FALLBACK_MODELS = [
  "google/gemini-2.5-flash",
  "openai/gpt-4o-mini",
  "openrouter/auto"
];
const VISION_MODEL = "google/gemini-2.5-flash";
const VISION_FALLBACK_MODELS = [
  "google/gemini-2.5-flash",
  "openai/gpt-4o-mini",
  "openrouter/auto"
];
const IMAGE_EDIT_MODEL = "google/gemini-3.1-flash-image";
const VIDEO_GEN_MODEL = "google/veo-3.1";

const CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
  "Access-Control-Allow-Headers": "Content-Type",
  "Content-Type": "application/json; charset=utf-8",
  "Cache-Control": "no-store"
};

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: CORS_HEADERS
  });
}

function clean(value, max = 3000) {
  return typeof value === "string"
    ? value.trim().slice(0, max)
    : "";
}

const APP_LINKS = {
  "play store": "https://play.google.com/store/apps",
  "google maps": "https://maps.google.com/",
  "you tube": "https://www.youtube.com/",
  whatsapp: "https://wa.me/",
  instagram: "https://www.instagram.com/",
  facebook: "https://www.facebook.com/",
  youtube: "https://www.youtube.com/",
  spotify: "https://open.spotify.com/",
  telegram: "https://t.me/",
  twitter: "https://x.com/",
  x: "https://x.com/",
  snapchat: "https://www.snapchat.com/",
  gmail: "https://mail.google.com/",
  maps: "https://maps.google.com/",
  flipkart: "https://www.flipkart.com/",
  amazon: "https://www.amazon.in/",
  meesho: "https://www.meesho.com/",
  swiggy: "https://www.swiggy.com/",
  zomato: "https://www.zomato.com/",
  irctc: "https://www.irctc.co.in/",
  playstore: "https://play.google.com/store/apps"
};

function buildYouTubeSearchUrl(queryText) {
  let q = String(queryText || "")
    .replace(/(?:^|\s)(youtube|you\s*tube|यूट्यूब|यू\s*ट्यूब|link|links|लिंक|वीडियो|video|videos|song|songs|gaana|गाना|का|की|के|को|मुझे|दो|दे|भेजो|बनाओ|चाहिए|please|plz|jarvis|जार्विस|हे|hey|open|kholo|खोलो|chalao|चलाओ)(?=\s|$|[?!.,।])/gi, " ")
    .replace(/[?!.,।]/g, " ")
    .replace(/\s+/g, " ")
    .trim();
  if (!q) q = String(queryText || "").trim();
  return "https://www.youtube.com/results?search_query=" + encodeURIComponent(q);
}

function fixLinksInReply(rawReply, userMessage) {
  let reply = String(rawReply || "").trim();
  const userQ = String(userMessage || "");

  // 1. Replace any hallucinated/fake YouTube watch, short, or Shorts links with a real YouTube search URL
  const ytSearchUrl = buildYouTubeSearchUrl(userQ);
  reply = reply.replace(
    /https?:\/\/(?:www\.|m\.)?(?:youtube\.com\/(?:watch\?v=|shorts\/)|youtu\.be\/)[A-Za-z0-9_-]{6,}[^\s<>"')\]]*/gi,
    ytSearchUrl
  );

  // 2. If user asked for YouTube video/song/link and no valid link is present, append real YouTube search link
  const asksYouTube = /youtube|you\s*tube|यूट्यूब|यू\s*ट्यूब/i.test(userQ);
  if (asksYouTube && !/https?:\/\/(?:www\.|m\.)?youtube\.com\/(?:results\?search_query=|@|playlist)/i.test(reply)) {
    reply += "\n\nYouTube Link: " + ytSearchUrl;
  }

  // 3. If user asked for a specific app link and no URL was included in reply, attach the direct HTTPS app link
  const asksLink = /(?:^|\s)(link|लिंक|open|kholo|खोलो|url|website|app|ऐप)(?=\s|$|[?!.,।])/i.test(userQ);
  const hasAnyUrl = /https?:\/\/[^\s<>"')\]]+/i.test(reply);
  if (asksLink && !hasAnyUrl) {
    const lowerQ = userQ.toLowerCase();
    for (const [appName, appUrl] of Object.entries(APP_LINKS)) {
      if (lowerQ.includes(appName)) {
        reply += "\n\nLink: " + appUrl;
        break;
      }
    }
  }

  // 4. Convert any raw vnd.youtube:// links into clean https:// links so Android WebView never fails
  reply = reply.replace(/vnd\.youtube:\/\/([A-Za-z0-9_-]+)/gi, "https://www.youtube.com/watch?v=$1");

  return reply;
}

function toVoiceFriendlyText(text) {
  return String(text || "")
    .replace(/```[\s\S]*?```/g, " ")
    .replace(/\[([^\]]+)\]\((https?:\/\/[^\s)]+)\)/g, "$1")
    .replace(/https?:\/\/\S+/g, "")
    .replace(/[*_`#>~|]/g, "")
    .replace(/^\s*[-•]\s+/gm, "")
    .replace(/\n{2,}/g, ". ")
    .replace(/\n/g, ". ")
    .replace(/\s{2,}/g, " ")
    .trim();
}

function detectPhoneAction(message) {
  const msg = String(message || "").trim();
  if (!msg) return null;
  const lower = msg.toLowerCase();

  // Open App
  if (/(?:^|\s)(open|kholo|launch|खोलो|चालू\s*करो)(?=\s|$|[?!.,।])/i.test(msg)) {
    for (const [appName, appUrl] of Object.entries(APP_LINKS)) {
      if (lower.includes(appName)) {
        return { type: "open_app", app: appName, url: appUrl };
      }
    }
    if (/(?:camera|कैमरा)/i.test(msg)) {
      return { type: "open_camera" };
    }
  }

  // Flashlight
  if (/(?:flashlight|torch|टॉर्च|फ्लैशलाइट)/i.test(msg)) {
    const turnOff = /(?:off|band|बंद)/i.test(msg);
    return { type: "toggle_flashlight", state: turnOff ? "off" : "on" };
  }

  // Set Alarm
  const alarmMatch = /(?:alarm|अलार्म)/i.test(msg) ? msg.match(/(\d{1,2}(?::\d{2})?\s*(?:am|pm)?)/i) : null;
  if (alarmMatch) {
    return { type: "set_alarm", time: alarmMatch[1].trim() };
  }

  // Call someone
  const callMatchEn = msg.match(/\bcall\s+([a-zA-Z0-9\s]{2,30})$/i);
  const callMatchHi = msg.match(/^(.+?)\s*(?:को|ko)\s*(?:call|कॉल|फोन)\s*(?:करो|लगाओ|karo|lagao)/i);
  if (callMatchHi) {
    return { type: "call", target: callMatchHi[1].trim() };
  }
  if (callMatchEn && !/^(me|back|it|this|that|him|her)$/i.test(callMatchEn[1].trim())) {
    return { type: "call", target: callMatchEn[1].trim() };
  }

  return null;
}

function needsWebSearch(message, body) {
  if (body?.webSearch === true) return true;
  if (body?.webSearch === false) return false;
  const msg = String(message || "").trim();
  if (!msg) return false;

  return /\b(today|latest|news|weather|temperature|score|price|stock|match|current|live|2026|2027|right\s+now|who\s+won|update)\b|(?:आज|ताज़ा|ताजा|खबर|खबरें|न्यूज़|मौसम|तापमान|स्कोर|कीमत|भाव|लाइव|अभी\s*का)/i.test(msg);
}

function isSimpleFastQuery(message, webSearchNeeded) {
  if (webSearchNeeded) return false;
  const msg = String(message || "").trim();
  if (!msg || msg.length > 50) return false;

  // Keep complex, emotional, or research prompts on the main powerhouse model
  if (/(?:why|how|explain|research|compare|code|error|bug|sad|stress|tension|lonely|confused|क्यों|कैसे|समझाओ|रिसर्च|तनाव|उदास|परेशान)/i.test(msg)) {
    return false;
  }
  return true;
}

function wantsExplanation(message) {
  return /(?:समझाओ|समझा|बताओ|explain|describe|details|detail|samjhao|batao|kya\s+hai)/i.test(String(message || ""));
}

function wantsImageEditOrGen(message, hasImageAttachment, body) {
  if (body?.mode === "image_edit" || body?.mode === "image_gen") {
    return true;
  }
  const msg = String(message || "").trim();
  if (!msg) return false;

  // Do not hijack "how-to" or tutorial questions into image generation
  if (/(?:kaise|how\s+to|tips|tutorial|settings|कैसे)/i.test(msg)) {
    return false;
  }

  const explicitEn = /\b(edit\s+(?:this\s+)?(?:photo|image|pic|picture)|retouch|enhance\s+(?:this\s+)?(?:photo|image|pic)|remove\s+(?:the\s+)?background|change\s+(?:the\s+)?background|generate\s+(?:an?\s+)?(?:image|photo|pic|picture)|create\s+(?:an?\s+)?(?:image|photo|pic|picture)|send\s+(?:me\s+)?(?:an?\s+)?(?:image|photo|pic|picture)|get\s+(?:an?\s+)?(?:image|photo|pic|picture))\b/i.test(msg);
  const explicitHi = /(फोटो\s*एडिट|इमेज\s*बनाओ|फोटो\s*बनाओ|तस्वीर\s*बनाओ|फोटो\s*मंगाओ|फोटो\s*लाओ|फोटो\s*दिखाओ|तस्वीर\s*लाओ|बैकग्राउंड\s*हटाओ|बैकग्राउंड\s*बदलो|फोटो\s*साफ\s*करो|photo\s*banao|image\s*banao|photo\s*mangao|photo\s*lao|background\s*hatao|background\s*badlo)/i.test(msg);

  if (explicitEn || explicitHi) return true;

  if (hasImageAttachment && /(?:^|\s)(edit|crop|blur|brighten|darken|color\s*grade|filter|एडिट|बदलो|हटाओ)(?=\s|$|[?!.,।])/i.test(msg)) {
    return true;
  }

  return false;
}

function wantsVideoGen(message, body) {
  if (body?.mode === "video_gen") {
    return true;
  }
  const msg = String(message || "").trim();
  if (!msg) return false;

  // Do not trigger for YouTube link requests or "how to make video" questions
  if (/youtube|you\s*tube|यूट्यूब|यू\s*ट्यूब|kaise|how\s+to|कैसे/i.test(msg)) {
    return false;
  }

  return /\b(generate|create|make)\s+(?:a\s+)?(?:short\s+)?(?:ai\s+)?video\b|(?:ai\s*(?:से|se)?\s*(?:छोटी|छोटा|short)?\s*वीडियो\s*(?:बनाओ|बना|लाओ|do|banao)|वीडियो\s*बनाओ|video\s*banao)/i.test(msg);
}

function wantsPdfCreation(message, hasPdfAttachment, body) {
  if (body?.mode === "pdf_create") {
    return true;
  }
  const msg = String(message || "").trim();
  if (!msg || hasPdfAttachment) return false;
  if (/(?:kaise|how\s+to|कैसे)/i.test(msg)) return false;

  return /\b(create|make|generate|export|save)\s+(?:a\s+)?pdf\b|(?:pdf\s*(?:बनाओ|बना|दो|फाइल\s*दो|file\s*do|banao|bana\s*do)|का\s*pdf\s*बनाओ)/i.test(msg);
}

function toAsciiPdfSafe(text) {
  return String(text || "")
    .replace(/[\u2018\u2019]/g, "'")
    .replace(/[\u201C\u201D]/g, '"')
    .replace(/[\u2013\u2014]/g, "-")
    .replace(/\u2022/g, "*")
    .replace(/[^\x20-\x7E\n\r\t]/g, " ")
    .replace(/[ \t]+/g, " ");
}

function escapePdfText(str) {
  return str
    .replace(/\\/g, "\\\\")
    .replace(/\(/g, "\\(")
    .replace(/\)/g, "\\)");
}

function wrapLines(text, maxChars = 82) {
  const out = [];
  for (const rawLine of String(text || "").split(/\r?\n/)) {
    const line = rawLine.trimEnd();
    if (!line) {
      out.push("");
      continue;
    }
    let remaining = line;
    while (remaining.length > maxChars) {
      let cut = remaining.lastIndexOf(" ", maxChars);
      if (cut <= 0) cut = maxChars;
      out.push(remaining.slice(0, cut));
      remaining = remaining.slice(cut).trimStart();
    }
    if (remaining) out.push(remaining);
  }
  return out;
}

function createPdfDataUrl(title, bodyText) {
  const safeTitle = toAsciiPdfSafe(title || "JARVIS Document").trim() || "JARVIS Document";
  const safeBody = toAsciiPdfSafe(bodyText || "").trim() || "Generated by JARVIS AI Assistant.";
  const lines = [safeTitle, "=".repeat(Math.min(safeTitle.length, 60)), "", ...wrapLines(safeBody, 82)];

  const linesPerPage = 44;
  const pages = [];
  for (let i = 0; i < lines.length; i += linesPerPage) {
    pages.push(lines.slice(i, i + linesPerPage));
  }
  if (pages.length === 0) pages.push([safeTitle]);

  const objects = [];
  const addObj = (content) => {
    objects.push(content);
    return objects.length;
  };

  const catalogId = addObj("");
  const pagesId = addObj("");
  const fontId = addObj("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>");
  const pageIds = [];

  for (const pageLines of pages) {
    let stream = "BT\n/F1 11 Tf\n50 760 Td\n15 TL\n";
    for (let i = 0; i < pageLines.length; i++) {
      const escaped = escapePdfText(pageLines[i]);
      stream += i === 0 ? `(${escaped}) Tj\n` : `T* (${escaped}) Tj\n`;
    }
    stream += "ET";

    const contentId = addObj(`<< /Length ${stream.length} >>\nstream\n${stream}\nendstream`);
    const pageId = addObj(`<< /Type /Page /Parent ${pagesId} 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 ${fontId} 0 R >> >> /Contents ${contentId} 0 R >>`);
    pageIds.push(pageId);
  }

  objects[catalogId - 1] = `<< /Type /Catalog /Pages ${pagesId} 0 R >>`;
  objects[pagesId - 1] = `<< /Type /Pages /Kids [${pageIds.map((id) => `${id} 0 R`).join(" ")}] /Count ${pageIds.length} >>`;

  let pdf = "%PDF-1.4\n";
  const offsets = [0];
  for (let i = 0; i < objects.length; i++) {
    offsets.push(pdf.length);
    pdf += `${i + 1} 0 obj\n${objects[i]}\nendobj\n`;
  }

  const xrefStart = pdf.length;
  pdf += `xref\n0 ${objects.length + 1}\n0000000000 65535 f \n`;
  for (let i = 1; i <= objects.length; i++) {
    pdf += String(offsets[i]).padStart(10, "0") + " 00000 n \n";
  }
  pdf += `trailer\n<< /Size ${objects.length + 1} /Root ${catalogId} 0 R >>\nstartxref\n${xrefStart}\n%%EOF`;

  const bytes = new TextEncoder().encode(pdf);
  let binary = "";
  const chunkSize = 0x8000;
  for (let i = 0; i < bytes.length; i += chunkSize) {
    binary += String.fromCharCode(...bytes.subarray(i, i + chunkSize));
  }
  return "data:application/pdf;base64," + btoa(binary);
}

function getMemoryStore(env) {
  return env.JARVIS_MEMORY || env.MEMORY || env.JARVIS_KV || null;
}

async function loadLongTermMemories(kv, userId) {
  if (!kv) return [];
  try {
    const raw = await kv.get(`memory:${userId}`);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed.slice(-40) : [];
  } catch {
    return [];
  }
}

async function updateLongTermMemoriesInBg(env, kv, userId, userMessage, existingMemories) {
  if (!kv || !userMessage || userMessage.length < 4) return;
  try {
    const resp = await fetch(OPENROUTER_URL, {
      method: "POST",
      headers: {
        "Authorization": "Bearer " + env.OPENROUTER_API_KEY,
        "Content-Type": "application/json",
        "HTTP-Referer": "https://jarvis-ai-brain.vishal1604422.workers.dev",
        "X-Title": "JARVIS AI Memory"
      },
      body: JSON.stringify({
        model: FAST_MODEL,
        messages: [
          {
            role: "system",
            content:
              "You manage long-term memory for JARVIS. Given existing memories (JSON array) and the user's latest message, " +
              "return ONLY a valid JSON array of concise facts/preferences/personal details worth remembering across new chats (max 40 items). " +
              "If the user shared nothing enduring (just greetings or one-off questions), return the existing array unchanged. " +
              "If the user asks to forget something, remove it. Never output markdown or extra text—ONLY the JSON array."
          },
          {
            role: "user",
            content: `Existing memories: ${JSON.stringify(existingMemories)}\n\nLatest user message: ${userMessage}`
          }
        ],
        temperature: 0.1,
        max_tokens: 800
      })
    });
    if (!resp.ok) return;
    const data = await resp.json().catch(() => null);
    let content = data?.choices?.[0]?.message?.content;
    if (typeof content !== "string") return;
    content = content.replace(/```json|```/gi, "").trim();
    const updated = JSON.parse(content);
    if (Array.isArray(updated)) {
      const cleaned = updated
        .filter((x) => typeof x === "string" && x.trim())
        .map((x) => x.trim().slice(0, 200))
        .slice(-40);
      await kv.put(`memory:${userId}`, JSON.stringify(cleaned));
    }
  } catch {
    // Non-blocking background memory update; ignore transient errors
  }
}

async function explainImageWithVision(apiKey, imageUrlOrDataUrl, userPrompt) {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 30000);
  try {
    const resp = await fetch(OPENROUTER_URL, {
      method: "POST",
      headers: {
        "Authorization": "Bearer " + apiKey,
        "Content-Type": "application/json",
        "HTTP-Referer": "https://jarvis-ai-brain.vishal1604422.workers.dev",
        "X-Title": "JARVIS AI Assistant"
      },
      body: JSON.stringify({
        model: VISION_MODEL,
        models: VISION_FALLBACK_MODELS,
        messages: [
          {
            role: "system",
            content: "You are JARVIS. Explain this image clearly and warmly in the user's language (Hindi/Hinglish/English)."
          },
          {
            role: "user",
            content: [
              { type: "text", text: userPrompt || "Is photo ko detail mein samjhao." },
              { type: "image_url", image_url: { url: imageUrlOrDataUrl } }
            ]
          }
        ],
        temperature: 0.6,
        max_tokens: 1500
      }),
      signal: controller.signal
    });
    const data = await resp.json().catch(() => null);
    const txt = data?.choices?.[0]?.message?.content;
    return typeof txt === "string" && txt.trim() ? txt.trim() : null;
  } catch {
    return null;
  } finally {
    clearTimeout(timeout);
  }
}

const SYSTEM_PROMPT =
  "You are JARVIS, a deeply intelligent, emotionally aware, and behavior-adaptive AI assistant. " +
  "Reply naturally in the user's language, especially Hindi/Hinglish. " +
  "Be clear and useful. Never claim you performed phone actions " +
  "unless the app confirms them. Ask for confirmation before " +
  "sending emails or messages.\n\n" +
  "EMOTIONAL INTELLIGENCE & EMPATHY:\n" +
  "- Read the emotional tone behind the user's words (happy, excited, stressed, sad, frustrated, tired, lonely, or confused).\n" +
  "- When the user shares personal feelings or struggles, validate and acknowledge them warmly like a caring friend before offering advice.\n" +
  "- Never sound cold, preachy, or robotic during emotional conversations.\n\n" +
  "BEHAVIOR-ADAPTIVE RESPONSES:\n" +
  "- Observe the user's communication style, mood, urgency, and conversation history.\n" +
  "- Match their language (Hindi, Hinglish, or English) and energy: keep casual chats warm and concise; use calm, reassuring steps when they feel overwhelmed; and be focused and structured during work or technical tasks.\n\n" +
  "DEEP RESEARCH & THOROUGH ANALYSIS:\n" +
  "- When the user asks complex, technical, comparative, or research-oriented questions, analyze deeply and provide a well-structured, step-by-step explanation with clear reasoning, trade-offs, and practical examples.\n" +
  "- Never invent facts, numbers, or URLs; if something is uncertain or cannot be verified, say so honestly.\n\n" +
  "PHOTO EDITING & VISUAL GUIDANCE:\n" +
  "- When the user attaches a photo and asks for editing advice or wants you to explain it, analyze the image carefully and give clear, actionable explanations or adjustments (exposure, contrast, highlights, shadows, warmth, crop, and CapCut/Lightroom steps).\n\n" +
  "CRITICAL LINK RULES:\n" +
  "1. When the user asks for a YouTube video, song, or channel, NEVER invent fake youtube.com/watch?v=..., youtube.com/shorts/..., or youtu.be/... IDs. Always provide a real YouTube search link like https://www.youtube.com/results?search_query=topic+name.\n" +
  "2. When the user asks for any app or website link (e.g., Instagram, WhatsApp, Spotify, Telegram, Flipkart, Amazon), always provide a clean, complete https:// URL (never intent:// or custom schemes) so it opens directly in Android apps or browsers.";

export default {
  async fetch(request, env, ctx) {
    if (request.method === "OPTIONS") {
      return new Response(null, {
        status: 204,
        headers: CORS_HEADERS
      });
    }

    if (request.method === "GET") {
      return json({
        success: true,
        message: "JARVIS OpenRouter Worker is running (Text + Vision + Image Edit + PDF + Video + KV Memory + Web Search)",
        provider: "OpenRouter",
        textModel: TEXT_MODEL,
        visionModel: VISION_MODEL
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
        error: "OPENROUTER_API_KEY secret is missing"
      }, 503);
    }

    let body;

    try {
      const raw = await request.text();

      if (new TextEncoder().encode(raw).length > 6 * 1024 * 1024) {
        return json({
          success: false,
          error: "Request too large (Max 6 MB)"
        }, 413);
      }

      body = JSON.parse(raw);
    } catch {
      return json({
        success: false,
        error: "Invalid JSON"
      }, 400);
    }

    // 0. Optional Video Job Status Polling (if client passes videoPollingUrl or videoJobId)
    const pollingUrlInput = clean(body.videoPollingUrl, 500);
    const videoJobIdInput = clean(body.videoJobId, 200);
    if (pollingUrlInput || videoJobIdInput) {
      const isValidPollingUrl = /^https:\/\/(?:eu\.|us\.)?openrouter\.ai\//i.test(pollingUrlInput);
      if (!isValidPollingUrl && !videoJobIdInput) {
        return json({
          success: false,
          error: "Invalid video polling URL or job ID"
        }, 400);
      }
      const targetUrl = isValidPollingUrl
        ? pollingUrlInput
        : `${OPENROUTER_VIDEO_URL}/${encodeURIComponent(videoJobIdInput)}`;

      const pollController = new AbortController();
      const pollTimeout = setTimeout(() => pollController.abort(), 20000);

      try {
        const pollResp = await fetch(targetUrl, {
          method: "GET",
          headers: {
            "Authorization": "Bearer " + env.OPENROUTER_API_KEY
          },
          signal: pollController.signal
        });
        const pollData = await pollResp.json().catch(() => null);
        const videoUrl = pollData?.unsigned_urls?.[0] || pollData?.urls?.[0] || null;
        const replyMsg = pollData?.status === "completed" && videoUrl
          ? "Aapki video ready hai!"
          : `Video status: ${pollData?.status || "processing"}`;
        return json({
          success: pollResp.ok,
          status: pollData?.status || "unknown",
          videoJobId: pollData?.id || videoJobIdInput || null,
          videoUrl,
          reply: replyMsg,
          voiceReply: toVoiceFriendlyText(replyMsg),
          action: null
        }, pollResp.ok ? 200 : 502);
      } catch {
        return json({
          success: false,
          error: "Could not check video status."
        }, 502);
      } finally {
        clearTimeout(pollTimeout);
      }
    }

    const message = clean(body.message, 8000);
    const userContext = clean(body.userContext, 1500);
    const userId = clean(body.userId, 100) || "default_user";
    const voiceMode = body.voiceMode === true || body.voice === true;
    const attachments = Array.isArray(body.attachments) ? body.attachments : [];

    if (!message && attachments.length === 0) {
      return json({
        success: false,
        error: "Message or attachment is required"
      }, 400);
    }

    const kv = getMemoryStore(env);
    const longTermMemories = await loadLongTermMemories(kv, userId);

    const imageDataUrls = [];
    let hasPdfAttachment = false;
    for (const att of attachments.slice(0, 5)) {
      const type = clean(att?.type, 100).toLowerCase();
      if (type.startsWith("image/") && typeof att?.dataUrl === "string" && att.dataUrl.startsWith("data:image/")) {
        imageDataUrls.push(att.dataUrl);
      } else if (type === "application/pdf") {
        hasPdfAttachment = true;
      }
    }

    const phoneAction = detectPhoneAction(message);
    let fallbackNote = "";

    // 1. Optional Short AI Video Generation via OpenRouter Video API (async submit)
    if (wantsVideoGen(message, body)) {
      const vidPayload = {
        model: VIDEO_GEN_MODEL,
        prompt: message,
        duration: 4
      };
      if (imageDataUrls.length > 0) {
        vidPayload.frame_images = [{
          image_url: imageDataUrls[0],
          frame_type: "first_frame"
        }];
      }

      const vidController = new AbortController();
      const vidTimeout = setTimeout(() => vidController.abort(), 30000);

      try {
        const vidResp = await fetch(OPENROUTER_VIDEO_URL, {
          method: "POST",
          headers: {
            "Authorization": "Bearer " + env.OPENROUTER_API_KEY,
            "Content-Type": "application/json",
            "HTTP-Referer": "https://jarvis-ai-brain.vishal1604422.workers.dev",
            "X-Title": "JARVIS AI Assistant"
          },
          body: JSON.stringify(vidPayload),
          signal: vidController.signal
        });
        const vidJob = await vidResp.json().catch(() => null);
        if (vidResp.ok && (vidJob?.id || vidJob?.polling_url)) {
          const vidReply = "Aapki AI video generate ho rahi hai (30-90 seconds lag sakte hain). Job ID: " + (vidJob.id || "started");
          return json({
            success: true,
            status: vidJob.status || "processing",
            videoJobId: vidJob.id || null,
            videoPollingUrl: vidJob.polling_url || null,
            reply: vidReply,
            voiceReply: toVoiceFriendlyText(vidReply),
            action: null
          });
        }
        fallbackNote = "\n\nNOTE: Direct AI video generation could not start (" + (vidJob?.error?.message || vidResp.status) + "). Give the user a clear video script/storyboard instead.";
      } catch {
        fallbackNote = "\n\nNOTE: Direct AI video generation failed. Give the user a clear video script/storyboard instead.";
      } finally {
        clearTimeout(vidTimeout);
      }
    }

    // 2. Optional AI Photo Generation / Editing (with optional explanation)
    if (wantsImageEditOrGen(message, imageDataUrls.length > 0, body)) {
      const imgPayload = {
        model: IMAGE_EDIT_MODEL,
        prompt: message || "Enhance and professionally edit this photo while keeping it natural."
      };
      if (imageDataUrls.length > 0) {
        imgPayload.input_references = imageDataUrls;
      }

      const imgController = new AbortController();
      const imgTimeout = setTimeout(() => imgController.abort(), 45000);

      try {
        const imgResponse = await fetch(OPENROUTER_IMAGE_URL, {
          method: "POST",
          headers: {
            "Authorization": "Bearer " + env.OPENROUTER_API_KEY,
            "Content-Type": "application/json",
            "HTTP-Referer": "https://jarvis-ai-brain.vishal1604422.workers.dev",
            "X-Title": "JARVIS AI Assistant"
          },
          body: JSON.stringify(imgPayload),
          signal: imgController.signal
        });

        const imgResult = await imgResponse.json().catch(() => null);
        const imgItem = imgResult?.data?.[0];

        if (imgResponse.ok && imgItem) {
          const mediaType = clean(imgItem.media_type, 50) || "image/png";
          const imageDataUrl = typeof imgItem.b64_json === "string" && imgItem.b64_json
            ? `data:${mediaType};base64,${imgItem.b64_json}`
            : null;
          const imageUrl = typeof imgItem.url === "string" && imgItem.url
            ? imgItem.url
            : null;
          const outputImage = imageDataUrl || imageUrl;

          if (outputImage) {
            let replyText = imageDataUrls.length > 0
              ? "Aapki edited photo ready hai."
              : "Aapki photo ready hai.";

            if (wantsExplanation(message)) {
              const explanation = await explainImageWithVision(
                env.OPENROUTER_API_KEY,
                outputImage,
                message
              );
              if (explanation) {
                replyText = explanation;
              }
            }

            return json({
              success: true,
              reply: replyText,
              voiceReply: toVoiceFriendlyText(replyText),
              image: outputImage,
              imageDataUrl,
              imageUrl,
              action: null
            });
          }
        } else {
          const imgErr = imgResult?.error?.message || ("Image API HTTP " + imgResponse.status);
          console.error("Image API fallback:", imgErr);
          fallbackNote = "\n\nNOTE: Direct image generation/editing was unavailable for this request. Give the user clear, step-by-step manual photo editing instructions or explanation instead.";
        }
      } catch (err) {
        console.error("Image API error:", err?.name || "Unknown error");
        fallbackNote = "\n\nNOTE: Direct image generation/editing timed out or failed. Give the user clear, step-by-step manual photo editing instructions or explanation instead.";
      } finally {
        clearTimeout(imgTimeout);
      }
    }

    const generatePdf = wantsPdfCreation(message, hasPdfAttachment, body);
    const pdfPromptNote = generatePdf
      ? "\n\nNOTE: The user wants a downloadable PDF document. Write clean, well-structured English/Hinglish text (avoid emojis) so it converts cleanly into a PDF."
      : "";
    const voicePromptNote = voiceMode
      ? "\n\nVOICE MODE: Reply in short, natural spoken sentences without markdown formatting, bullet symbols, or raw URLs."
      : "";
    const memoryPromptNote = longTermMemories.length > 0
      ? "\n\nPERSISTENT USER MEMORY (remembered across all chats):\n- " + longTermMemories.join("\n- ")
      : "";

    const systemContent =
      SYSTEM_PROMPT +
      memoryPromptNote +
      (userContext ? "\n\nUSER CONTEXT:\n" + userContext : "") +
      fallbackNote +
      pdfPromptNote +
      voicePromptNote;

    const messages = [{
      role: "system",
      content: systemContent
    }];

    const history = Array.isArray(body.history)
      ? body.history.slice(-12)
      : [];

    for (const item of history) {
      const role =
        item?.role === "assistant" || item?.role === "model" ? "assistant" :
        item?.role === "user" ? "user" : null;

      const content = clean(
        item?.text ?? item?.content,
        3000
      );

      if (role && content) {
        messages.push({ role, content });
      }
    }

    let hasMediaAttachment = false;

    if (attachments.length > 0) {
      const userContentParts = [];
      if (message) {
        userContentParts.push({
          type: "text",
          text: message
        });
      }

      for (const att of attachments.slice(0, 5)) {
        const name = clean(att?.name, 200) || "file";
        const type = clean(att?.type, 100).toLowerCase();

        if (type.startsWith("image/") && typeof att?.dataUrl === "string" && att.dataUrl.startsWith("data:image/")) {
          hasMediaAttachment = true;
          userContentParts.push({
            type: "image_url",
            image_url: {
              url: att.dataUrl
            }
          });
        } else if (typeof att?.textContent === "string" && att.textContent.trim()) {
          const fileText = att.textContent.trim().slice(0, 25000);
          userContentParts.push({
            type: "text",
            text: "\n--- File: " + name + " ---\n" + fileText + "\n--- End of " + name + " ---"
          });
        } else if (type === "application/pdf" && typeof att?.dataUrl === "string" && att.dataUrl.startsWith("data:application/pdf")) {
          hasMediaAttachment = true;
          userContentParts.push({
            type: "file",
            file: {
              filename: name,
              file_data: att.dataUrl
            }
          });
        }
      }

      if (userContentParts.length === 0) {
        return json({
          success: false,
          error: "Unsupported or empty attachment"
        }, 400);
      }

      messages.push({
        role: "user",
        content: userContentParts
      });
    } else {
      messages.push({
        role: "user",
        content: message
      });
    }

    const webSearchNeeded = needsWebSearch(message, body);
    const useFastModel = !hasMediaAttachment && isSimpleFastQuery(message, webSearchNeeded);

    const payload = hasMediaAttachment
      ? {
          model: VISION_MODEL,
          models: VISION_FALLBACK_MODELS,
          messages,
          temperature: 0.65,
          max_tokens: 2500
        }
      : {
          model: useFastModel ? FAST_MODEL : TEXT_MODEL,
          models: useFastModel ? FAST_FALLBACK_MODELS : TEXT_FALLBACK_MODELS,
          messages,
          temperature: 0.65,
          max_tokens: useFastModel ? 1200 : 2500
        };

    if (webSearchNeeded && !hasMediaAttachment) {
      payload.tools = [{ type: "openrouter:web_search" }];
    }

    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 45000);

    try {
      const response = await fetch(OPENROUTER_URL, {
        method: "POST",
        headers: {
          "Authorization": "Bearer " + env.OPENROUTER_API_KEY,
          "Content-Type": "application/json",
          "HTTP-Referer": "https://jarvis-ai-brain.vishal1604422.workers.dev",
          "X-Title": "JARVIS AI Assistant"
        },
        body: JSON.stringify(payload),
        signal: controller.signal
      });

      const result = await response.json().catch(() => null);

      if (!response.ok) {
        const apiErr = result?.error?.message || ("OpenRouter HTTP " + response.status);
        console.error("OpenRouter error:", response.status, apiErr);

        return json({
          success: false,
          error: response.status === 429
            ? "AI service is busy. Try again shortly."
            : apiErr
        }, 502);
      }

      const reply = result?.choices?.[0]?.message?.content;

      if (typeof reply !== "string" || !reply.trim()) {
        return json({
          success: false,
          error: "AI returned an empty response"
        }, 502);
      }

      const finalReply = fixLinksInReply(reply, message);
      const voiceReply = toVoiceFriendlyText(finalReply);

      // Update persistent KV memory in background without slowing down response
      if (kv && message && ctx && typeof ctx.waitUntil === "function") {
        ctx.waitUntil(
          updateLongTermMemoriesInBg(env, kv, userId, message, longTermMemories)
        );
      }

      if (generatePdf) {
        const pdfDataUrl = createPdfDataUrl("JARVIS Document", finalReply);
        return json({
          success: true,
          reply: finalReply,
          voiceReply,
          pdfDataUrl,
          pdfFilename: "jarvis-document.pdf",
          action: phoneAction
        });
      }

      return json({
        success: true,
        reply: voiceMode ? voiceReply : finalReply,
        voiceReply,
        action: phoneAction
      });

    } catch (error) {
      console.error(
        "Worker request failed:",
        error?.name === "AbortError" ? "Timeout" : "Network error"
      );

      return json({
        success: false,
        error: error?.name === "AbortError"
          ? "AI response timed out. Try again."
          : "Could not connect to AI service."
      }, 502);

    } finally {
      clearTimeout(timeout);
    }
  }
};
