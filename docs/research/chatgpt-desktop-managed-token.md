# M7.0.2 · Authenticated local STDIO

24 December 2026 · [M7.0.1 desktop test](chatgpt-desktop-stdio.md) · [Token management](../en/configuration.md#managed-tokens) · [Server testing](../development/testing.md)

**Result.** One local profile read passed on macOS with the existing managed token store and no tunnel. Automatic renewal was enabled. The real token was outside the renewal window, so no live renewal was performed. The first Codex desktop test discovered all six tools, but the owner reported that the profile call failed.

## Private experiment

The separate test plugin `threads-stdio-managed` v0.2.0 bundles the unmodified v0.3.0 JAR. The earlier `threads-stdio-test` v0.1.0 remains credential-free. Neither plugin version is a server release.

- The ZIP contains the two portable manifests, one skill and the JAR. It contains no per-user configuration. The archive and checksum under `target/m7-desktop-test/` are temporary and will be removed by Maven Clean.
- Java 21 resolves the user's home directory at launch. A private `~/.threads-mcp/desktop.properties` file (0600) pins the expected owner using `threads.api.expected-user-id`. The existing `~/.threads-mcp/token.json` stays in the private directory (0700). No token was copied to the properties file or archive.
- Startup checks the owner with Meta before exposing tools. An MCP host may start the process during discovery. Only install for an authorized account. The process holds the store lock until shutdown. Stop other processes using the same store before starting this one.
- Writes, bootstrap ping and environment token bootstrap are disabled. The plugin can read private account data. Renewal can replace the token file even though all six MCP tools are read-only.

## Evidence

| Check | Result |
|---|---|
| Clean build of server baseline `dc0315b` in a separate directory | 147 Java tests passed with no skips, errors or failures. The JAR matched the v0.3.0 release checksum. |
| Regression tests | 10 Python tests, 4 Node.js tests, three STDIO catalogs and the local HTTP proxy check passed without real credentials. |
| Archive | JSON Schema checks, skill validation, repeat build comparison, CRC and SHA-256 passed. |
| Synthetic startup failures | Missing owner settings, missing store and wrong owner each stopped startup. No protocol output or fixture token appeared on stdout. |
| Codex CLI | An isolated temporary marketplace installation resolved the JAR and retained the Java home-directory placeholders. No permanent CLI installation. |
| Real STDIO test | A local harness extracted the ZIP and ran the manifest command. Initialization returned server v0.3.0 and six read tools. One `threads_get_profile({})` call succeeded. The owner matched and the username was present. No profile fields were printed. The process exited with status 0 after EOF. |
| Renewal | The store modification time was unchanged. Tests with a controlled clock exercised the refresh threshold, minimum age, owner verification and persisted replacement. They do not prove a live Meta refresh. |

The [scheduler](../../src/main/java/ru/letenkov/threadsmcp/config/TokenLifecycleConfiguration.java) checks on startup and while the process runs. This test package uses six-hour checks and a seven-day renewal window with the server's one-day minimum age. Closing all local sessions stops scheduling. A later launch can renew an eligible, unexpired token. Do not edit token timestamps to simulate eligibility.

## Desktop attempt · discovery passed, profile read failed

The owner reported six read tools and a failed profile call without an MCP error code. The cached manifest, MCP configuration, skill and JAR matched the test ZIP byte for byte. The local owner setting matched the store. No profile call was repeated during diagnosis.

Desktop logs showed a ready server followed by another startup attempt that closed before the initialize response. One managed Java process had the lock file open. The earlier credential-free plugin did not have it open. These observations suggest contention between managed instances. They do not establish which process handled the failed call.

An isolated test used the cached JAR and manifest with a temporary home, synthetic owner and no credentials. With a competing process holding the file lock, startup exited with an exclusive-access error and no STDIO response. Without that lock, startup proceeded to the missing-token check both before and after contention. This reproduces the failure mode. The cause of the specific desktop failure remains unconfirmed. The [store](../../src/main/java/ru/letenkov/threadsmcp/token/FileTokenStore.java) intentionally retains the lock file. Never delete it to resolve contention.

## Desktop retry after restart · still blocked

The owner again saw the six read tools and reported a failed profile call. Desktop logged a ready managed server followed by repeated startup failures before an initialize response. A read-only macOS lock query (F_GETLK) confirmed a whole-file exclusive lock held by the managed Java process with Codex as its parent. The earlier credential-free plugin was not the lock holder.

The current design prevents a second managed process from starting against that store while the first is running. This explains how discovery can succeed while a later connection fails. The available logs do not tie the specific profile request to a failing process or provide a Threads API error code. Restarting Desktop did not resolve the symptom. No new Meta calls were made during diagnosis.

## Remaining checks

1. [M7.0.3](chatgpt-desktop-multiprocess.md) reproduced the startup conflict with two JVMs and synthetic credentials. The exact cause of the Desktop profile failure remains open.
2. Test the proposed reader behavior with actual concurrent MCP clients before enabling it. Require a fresh desktop profile check after a fix. Regular ChatGPT execution is a separate open question.
3. When renewal is due, compare the stored last-refresh and expiry timestamps before and after a scheduled check. Verify a subsequent authorized read. Keep credentials and profile data out of reports.
4. To revert, stop the managed plugin and disable its private installation. Leave the existing token store intact. The original CLI launcher and the HTTP setup do not need the desktop properties file.
