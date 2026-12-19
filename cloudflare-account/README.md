# JARVIS Cloud Account Worker

This is a separate Worker so the existing \`jarvis-ai-brain\` AI endpoint and its current production bindings are not changed.

## Services

- **Google sign-in:** \`POST /api/auth/google\` with JSON \`{"idToken":"..."}\`.
- **Profile:** \`GET /api/me\`, \`PATCH /api/me\`.
- **Chat sync:** \`GET /api/chats\`, \`POST /api/chats\`, and \`GET/POST /api/chats/:id/messages\`.
- **File storage:** \`POST /api/files\`, \`GET /api/files/:id\`, and \`DELETE /api/files/:id\`.
- **Health:** \`GET /api/health\`.

Authenticated calls use \`Authorization: Bearer <Google ID token>\`. The Worker checks the token with Google's token-info endpoint and requires the configured Android/Web OAuth client ID as the audience. Do not send an access token in place of an ID token.

Uploads use the raw file bytes as the request body, the file MIME type in \`Content-Type\`, and the original name in \`X-File-Name\`. The current limit is 8 MB per file.

## Cloudflare setup

1. Deploy from this directory with Wrangler. The configuration declares a new D1 database and R2 bucket and keeps them separate from the existing AI Worker.
2. Apply the D1 migration with \`npx wrangler d1 migrations apply jarvis-cloud-account --remote\`.
3. Add the OAuth client ID as a Worker secret: \`npx wrangler secret put GOOGLE_CLIENT_ID\`.
4. Deploy with \`npx wrangler deploy\`.
5. Verify \`GET /api/health\`, then test Google sign-in using a real ID token from the app's configured OAuth client.

The Worker cannot complete Google sign-in until the matching OAuth client ID is configured in Cloudflare. No credentials or API keys belong in this repository.

## Important integration note

This backend is prepared independently. The Android app must call this Worker's deployed URL and implement Google Sign-In, bearer-token storage, chat synchronization, and authenticated file upload/download before those features appear in the app. The existing AI Worker remains unchanged.
