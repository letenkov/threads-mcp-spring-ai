# CODEX TASK — Threads MCP Spring AI v0.1.0

> Historical v0.1.0 task. See the [current contributor guide](../../../CONTRIBUTING.md).

Implement the agreed local Threads MCP starter in this repository. Do not build
a separate platform. The current archive contains only an M0 bootstrap scaffold;
do not mistake the temporary ping for actual API integration.

## Step 1 — explore and validate M0
1. Read AGENTS.md, README.md, docs/ and review existing repository state.
2. Verify Java 21, Maven, the Spring Boot 4.2.1 / Spring AI 2.1.1 dependency
   pair, Spring AI STDIO properties and @McpTool imports against published docs.
3. Resolve Maven dependencies and run:
   ```bash
   mvn -B --no-transfer-progress clean verify
   python3 scripts/smoke_stdio.py target/threads-mcp-spring-ai.jar
   ```
4. Resolve failures (do not skip tests or weaken security). Report actual
   evidence; update docs if versions need changes. The ping is an opt-in
   transport diagnostic only.

## Step 2 — implement M1 (profile and posts)
- T04: validated configuration and env token, no credential in toString/logs.
- T05: ThreadsApiClient using RestClient, fixed host, encoded URI, timeouts,
  safe auth transport, no credential forwarding on redirects, typed DTOs.
- T06: safe error mapping, including Graph error payloads + HTTP status;
  no raw body or tokens in tool results.
- T07: implement threads_get_profile, threads_get_threads, threads_get_thread
  and cursor pagination. Use fixture-driven mocked API tests.

## Step 3 — implement M2 (read-only complete)
- T08: threads_get_insights (ACCOUNT / POST, target-specific validated metrics).
- T09: threads_get_replies and threads_get_conversation.
- T10: finish read tests, pagination, missing metrics and limit handling;
  integration tests verify exact six public read-only tools and no write tools.
- Keep M0 diagnostic tool disabled by default, update smoke tests for real
  contract without calling Meta in CI.
- Build, run tests and show tools/list plus examples with mock responses.
- Document remaining steps for checking a real account using minimal scopes.
  Do not ask for a real token in chat or store it in Git.
- STOP for read-only review. Do not start M3 without further user approval.

## Later milestones (not part of current execution)
M3: optional text create/reply, explicit operator write mode, confirm exact text
at trusted MCP client, no auto retry on writes, tests, real write only by
individual approval. M4: release readiness and documentation. No GitHub release
without separate approval.

## Required boundaries
No web server, database, Kafka, Redis, UI, scheduling, external LLM, agents,
automatic OAuth, images/video, remote MCP, multi-account platform.
Use only Spring AI MCP functionality. Keep architecture simple.
If Meta API behavior, scopes or parameters differ from docs, verify official
sources and update requirements with evidence rather than inventing fields.

## Deliver after M2
- Actual build and test outputs, changed files, tools/list output, sample mock
  calls, limitations and next steps, no claim of live correctness without
  real-user verification.
