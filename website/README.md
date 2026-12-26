# Threads MCP documentation site

Local bilingual VitePress prototype. [Design](DESIGN.md) · [Plan and review](development/implementation-plan.md)

Run from this directory with Node.js and npm. The prototype was tested on Node.js 26.

```sh
npm ci
npm run build
npm run preview -- --host 127.0.0.1 --port 4173
```

Open the [Russian](http://127.0.0.1:4173/threads-mcp-spring-ai/ru/) or
[English](http://127.0.0.1:4173/threads-mcp-spring-ai/en/) home page.
Run `npm test` in a second terminal here with the preview running. Install
the matching Chromium with `npx playwright install chromium` if needed.
The browser test stubs clipboard writes. It does not need a Threads account.

Stop the preview before rebuilding. For theme changes use `npm run dev`.
Restart after changing source documentation to regenerate `.generated/`.
Edit guides in the repository's `docs/en` and `docs/ru`. Update the navigation
in `scripts/content.mjs` when adding a guide. Shared pages keep their source language.
This prototype has no deployment workflow.
