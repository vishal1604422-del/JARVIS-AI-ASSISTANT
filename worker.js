export default {
  async fetch(request, env) {
    if (request.method === "OPTIONS") {
      return new Response(null, {
        headers: {
          "Access-Control-Allow-Origin": "*",
          "Access-Control-Allow-Methods": "POST, OPTIONS",
          "Access-Control-Allow-Headers": "Content-Type"
        }
      });
    }

    if (request.method !== "POST") {
      return Response.json({ error: "Method not allowed" }, { status: 405 });
    }

    try {
      const { message } = await request.json();

      if (!message) {
        return Response.json({ error: "Message required" }, { status: 400 });
      }

      // Primary AI: Cloudflare Workers AI
      try {
        const result = await env.AI.run(
          "@cf/meta/llama-3.1-8b-instruct",
          {
            messages: [
              {
                role: "system",
                content: "You are JARVIS, a helpful AI assistant. Reply in the user's language."
              },
              { role: "user", content: message }
            ]
          }
        );

        if (result?.response) {
          return Response.json({
            success: true,
            reply: result.response,
            provider: "Cloudflare AI"
          });
        }
      } catch (error) {
        console.log("Cloudflare AI failed:", error.message);
      }

      // Backup AI: Google Gemini
      if (env.GEMINI_API_KEY) {
        const response = await fetch(
          "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=" +
          encodeURIComponent(env.GEMINI_API_KEY),
          {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({
              contents: [{
                parts: [{ text: message }]
              }]
            })
          }
        );

        const data = await response.json();

        if (response.ok && data.candidates?.[0]?.content?.parts?.[0]?.text) {
          return Response.json({
            success: true,
            reply: data.candidates[0].content.parts[0].text,
            provider: "Gemini"
          });
        }
      }

      return Response.json({
        success: false,
        error: "Both AI services are unavailable"
      }, { status: 503 });

    } catch (error) {
      return Response.json({
        success: false,
        error: "Server error"
      }, { status: 500 });
    }
  }
};
