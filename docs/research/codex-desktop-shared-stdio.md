# T9 · Shared STDIO package verification

24 December 2026 · [Plan](../development/adr/003-token-writer-handoff-plan.md) · [English](../en/shared-stdio.md) · [Русский](../ru/shared-stdio.md)

**Local package checks and two-session Codex acceptance passed on macOS.**
The synthetic checks used an isolated store. The owner separately authorized
the migration and the live reads through the locally installed plugin.

## Identify the local artifacts

The ignored directory `target/t9-desktop-test/` contains the ZIP and its
adjacent `.sha256` file. Maven Clean removes both. Keep them out of Git and
releases. The server and private plugin both display 0.3.0. The published
v0.3.0 server predates shared mode.

| Artifact | SHA-256 |
|---|---|
| Development JAR verified in [T8](../development/adr/003-token-writer-handoff-plan.md#журнал-t8--24-декабря-2026-года) | `7356ce900565aed19fca2e9f965eb2acd00302c5183bbfc35cfd23a21ed4c503` |
| `threads-stdio-shared-0.3.0.zip` (35,609,058 bytes) | `233b0fe00cb5006f91dfc72e52ad33bb7f8182460c35e158df433922a0c296c6` |

From the repository root on macOS, check the two digests before use.

```bash
cd target/t9-desktop-test
shasum -a 256 -c threads-stdio-shared-0.3.0.zip.sha256
unzip -p threads-stdio-shared-0.3.0.zip server/threads-mcp-spring-ai.jar | shasum -a 256
```

## Local evidence

- A separate clean build on macOS produced the exact JAR bundled in the ZIP.
  All [five project checks](../development/testing.md) passed with 265 Java,
  11 Python and 5 Node.js tests, zero skips, three STDIO catalogs and the
  expected local HTTP response without credentials.
- The ZIP contains exactly `plugin.json`, `mcp.json`, `server/threads-mcp-spring-ai.jar`
  and `skills/check-shared-stdio/SKILL.md`. Both manifests passed the
  [plugin schema](https://agent-plugins.org/schemas/1.0.0/plugin.schema.json)
  and [MCP schema](https://agent-plugins.org/schemas/1.0.0/mcp.schema.json),
  respectively. The skill validator, ZIP CRC and byte-for-byte repeat build passed.
  The checked JAR matched T8. The archive contained no account settings,
  token store, private keys, test fixtures or tunnel registration.
- Codex CLI 0.180.0 installed the extracted plugin from a temporary local
  marketplace with isolated home directories. The cached files matched.
  The MCP listing resolved the bundled JAR and retained Spring's placeholders.
  This check did not exercise the Desktop ZIP importer.
- A separate macOS arm64 harness used Java 21.0.13.1 and the extracted command
  with a temporary Java home directory for the user. It also tested an extraction
  path with spaces. The synthetic owner was 42. The v2 record was issued two
  hours earlier with 59 days remaining, outside the renewal window.
- An initial manifest required a properties file during Spring configuration
  loading. When absent, Spring wrote a diagnostic to stdout. The final package
  loads the file optionally and requires the owner during provider validation.
  Missing owner, missing record, v1, wrong owner, wrong threshold and wrong
  interval each stopped startup with empty stdout.
- Two JVMs initialized with six read-only tools each. A read-only macOS
  `F_GETLK` query on `token.json.lock` identified the first process as writer.
  After EOF the same second process acquired the lock and listed the six tools
  again. Store bytes were unchanged. After deliberate corruption of the
  disposable fixture, one `threads_get_profile({})` returned `NOT_AUTHORIZED`.
  Both JVMs exited cleanly and both locks were free. No successful live profile
  read or real renewal is claimed.

## Desktop acceptance

1. Obtain owner approval for the storage transition and its account check.
   Confirm that all existing clients have stopped and the v1 store can be
   rolled back from v2 under the [maintenance rules](../en/shared-stdio.md#transition-and-rollback).
   Keep live reads and plugin activation subject to separate approval.
2. Before enabling the plugin, confirm the approved v2 store and private owner
   setting. Discovery can trigger renewal. Isolate other Threads registrations.
   Do not start Java manually or use a tunnel. If the selected connection is
   ambiguous, stop the test.
3. In two separate local Codex sessions on **This computer**, select only
   `threads-stdio-shared`. In each session request one `threads_get_profile({})`
   call through `check-shared-stdio`. Record only success or the observed error
   code. Do not retry or display profile data.
4. Correlate each session with its JVM and query the writer lock without
   acquiring it. If both chats share a JVM, record that limitation. Close the
   writer's chat and check whether its JVM actually exits. An open file alone
   cannot establish lock ownership.
5. If the JVM exits, confirm the surviving JVM now owns the exclusive lock.
   Request one approved read in that same session. Report continuity and
   transfer separately. If the first JVM remains alive or ownership cannot be
   established, leave handoff unverified. Record no raw logs, PIDs or identifiers.

### Observed Desktop results

The approved migration checked the owner with Meta and preserved the token
and its metadata. The store entered v2 at generation 1 in `READY`. The
previous managed process was stopped. A separate owner setting was created
with mode 0600. The installed files matched the extracted ZIP.

The test used the local Codex marketplace and Codex session controls.
It did not exercise the graphical ZIP importer. The tool records identified
`threads-stdio-shared` and empty arguments for all three profile calls.
The host started both JVMs. No other Threads connection handled a call.

| Desktop evidence | Status |
|---|---|
| Initial reads | Both sessions reported six tools and a successful profile call. |
| Writer exit | Two distinct JVMs used the installed JAR. Archiving session A terminated its JVM. |
| Handoff | A read-only `F_GETLK` query identified A as writer before archival and B as writer at the check seven seconds later. |
| Continuity | Session B read the profile again with its original JVM and retained the lock. |
| Cleanup | Both locks were free after archiving B. The store stayed in `READY` at generation 1. |
| Regular ChatGPT access and actual token renewal | Outside this test |
