# Configure the server

[Documentation](../README.md) · [Русский](../ru/configuration.md) · v0.15.0

Images · [Configure images.properties and select a mode](images.md)

## Choose one source

| How you start the server | Where settings come from |
|---|---|
| Desktop ZIP | [Private configuration file](plugin-installation.md). The [Desktop plugin](plugin-installation.md#desktop-publishing-permissions) uses separate post and reply flags. Environment settings below apply to the standalone JAR |
| v0.16.0 · Local JAR or Python without arguments | [Default profile](#named-local-profiles) |
| v0.15.0 · Direct JAR | Environment of the Java process. A terminal export may be absent from a desktop client. No automatic .env loading |
| v0.15.0 · Python launcher without arguments | Private .env for Threads settings. Only a short-token exchange also takes THREADS_APP_SECRET from the environment |
| Python launcher with `--profile work` | [Private profile](#named-local-profiles) under `~/.threads-mcp/profiles/work/` |
| Quick start or smoke script | Credentials deliberately disabled. Use a normal [client configuration](clients.md) for live reads |

For direct startup, use your client's secure environment mechanism. Never include a token in CLI arguments, tool input, client configuration files, screenshots or logs. Use the raw token without a Bearer prefix.

## Server settings

| Variable | Meaning |
|---|---|
| `THREADS_ACCESS_TOKEN` | User token for live calls. Required by the launcher in manual mode and on first import |
| `THREADS_USER_ID` | Expected profile ID, required in managed mode, 1–32 digits |
| `THREADS_API_VERSION` | Only `v1.0` |
| `THREADS_WRITE_ENABLED` | Defaults to `false`. Read [the safeguards](publishing.md) before enabling writes |
| `THREADS_CONNECT_TIMEOUT` | Connect timeout per request, default `5s` |
| `THREADS_READ_TIMEOUT` | Total time for one MCP read, including the owner check and retry, default `30s` |

Use a positive integer followed by `ms`, `s` or `m` for launcher timeouts, from 1 ms to 5 minutes. Restart the server after changes.

Servers pause only the affected read tool. Configure these Spring
properties under `threads.resilience.circuit` and restart the server.

| Property | Default | Meaning |
|---|---|---|
| `window-size` | 20 | Most recent eligible results per tool |
| `minimum-calls` | 10 | Minimum results before evaluation, from 1 to window size |
| `failure-rate-percent` | 50 | Pause at or above this percentage, from 1 to 100 |
| `open-duration` | 30s | Positive pause before one recovery probe |

In v0.15.0, `THREADS_MAX_RETRIES_PER_MINUTE` limits automatic retries of the main GET across all sessions in a process. The default is five per rolling 60 seconds. Set zero to disable retries. Negative values prevent startup.

Servers allow four concurrent outbound MCP reads per process by default. Set `THREADS_MAX_CONCURRENT_READS` to a positive integer to change the limit. Owner checks and retries share the same slots.

For MCP reads, `THREADS_READ_TIMEOUT` also limits the
combined wait for owner verification, the main GET and a possible retry.
With a 10-second budget, a 7-second owner check leaves 3 seconds for both
attempts together. At expiry the server returns `UPSTREAM_TIMEOUT`.
The timeout settings for publishing and token operations are unchanged.

### Sharing concurrent reads

To enable sharing, start the JAR with
`--threads.resilience.single-flight.enabled=true` and configure `THREADS_USER_ID`.
The default is off. Each caller still verifies the owner. Overlapping calls
with the same normalized inputs and credentials can share one main GET and
its retry. Profile reads and recovery probes always run separately.

The Spring properties `threads.resilience.single-flight.max-keys` (32)
and `threads.resilience.single-flight.max-waiters-per-key` (8 additional
callers) must be positive. Completed results are never cached.

### Repeated reads

Use the v0.15.0 JAR and matching launcher. Set these options in the process environment or the
launcher's private `.env` and restart the server.

| Variable | Default | Allowed values |
|---|---|---|
| `THREADS_LOOP_THRESHOLD` | `2` | 2–100 consecutive failures with the same eligible error |
| `THREADS_LOOP_WINDOW` | `30s` | Observation window from 1 ms to 24 h |
| `THREADS_LOOP_BLOCK` | `60s` | Block duration from 1 ms to 24 h |

Use a positive integer followed by `ms`, `s`, `m` or `h` for durations.
For example, with a threshold of `3` the third eligible failure still returns
the original error. The fourth identical call during the block returns
[`AGENT_LOOP_DETECTED`](troubleshooting.md#repeated-reads).

## Use a private .env file

This optional macOS/Linux setup needs the [v0.15.0 source files](https://github.com/letenkov/threads-mcp-spring-ai/archive/refs/tags/v0.15.0.zip).
Extract them, create `target/` at the project root and place the verified JAR there.
In that root create a private `.env` from [.env.example](../../.env.example) only if it does not exist.

```bash
if [ ! -e .env ] && [ ! -L .env ]; then
  (umask 077 && cp -n .env.example .env)
fi
[ -f .env ] && [ ! -L .env ] && chmod 600 .env
```

Use a regular file owned by you, never a symlink. Enter a Threads user token in a
local editor and leave writing disabled. The [launcher](../../scripts/run_local.py)
requires a nonempty token in manual mode. Select the [POSIX client settings](../../examples/codex-posix.example.toml)
and restart. For a credential-free test, use the direct JAR instead.

Use one `KEY=VALUE` per line with no spaces around the equals sign. Simple matching quotes and whole-line comments are allowed. Never add `export`, duplicate keys, inline comments, app secrets or variable substitutions. Start from the template with writing off.

## Named local profiles

In the development build for v0.16.0, running the JAR or Python launcher
without arguments selects `default`. The first run creates a private template
at `~/.threads-mcp/profiles/default/config.json` and exits. Run
`java -jar target/threads-mcp-spring-ai.jar profile update default` and enter
`{"userId":"42"}` with your own Threads ID. Supply `THREADS_PROFILE_DEFAULT_ACCESS_TOKEN`
through the process environment and start again. Keep tokens out of JSON.

Use `--profile work` to select another account. A missing credential never
selects another profile. Use Python `--env-file` to read the project file
explicitly. With the released v0.15.0 launcher, omit this flag to read `.env`.
Desktop ZIP and HTTP use separate settings.

### Create in Java and launch through Python

For the v0.16.0 source build, stop older processes and update the JAR and
launcher together. From the project root, run this once for a **new** profile.

~~~bash
java -jar target/threads-mcp-spring-ai.jar profile create work
~~~

At the prompt, enter `{"userId":"123456789","tokenMode":"manual"}` with
your own Threads ID. Supply `THREADS_PROFILE_WORK_ACCESS_TOKEN` through the
client's secure environment. Set the client command to
`python3 -I /absolute/path/to/scripts/run_local.py --profile work`.
To run without Python, use `java -jar target/threads-mcp-spring-ai.jar --profile work`.

Existing profiles keep their private `config.json` and managed `token.json`.
Skip creation for those accounts. If the launcher rejects an old or damaged
JAR, rebuild from the same checkout. Deleting `default` causes the next
no-argument launch to create a blank template, even if `work` exists.

To keep your private project file, use `python3 -I scripts/run_local.py --env-file`.
Omit that flag with the v0.15.0 launcher.

### Manage an existing profile in the v0.16.0 build

Run these commands from the project root. Stop the selected profile before
changing or deleting it. Other profiles can stay connected.

| Command | What to expect |
|---|---|
| `java -jar target/threads-mcp-spring-ai.jar profile list` | Prints sorted profile names to stderr without tokens or account IDs. |
| `java -jar target/threads-mcp-spring-ai.jar profile update work` | Enter one JSON line such as `{"writeEnabled":false}`. Other settings stay unchanged. Once set, the owner ID cannot change. |
| `java -jar target/threads-mcp-spring-ai.jar profile delete work` | Review the local files, including any stored token. Press Enter to cancel. Type exactly `work` to delete them. This does not revoke access in Threads. |

A stored `token.json` blocks a change of token mode. If deletion stops because
of an unknown file or link, inspect the directory before proceeding.

### Manual directory setup for v0.15.0

Create the following layout outside the checkout. Use a private physical path
without symlinks. Each profile or application name starts with a lowercase ASCII
letter and contains up to 32 lowercase ASCII letters, digits or underscores.
Run this example once for a new profile. If the directories already exist,
check their ownership and permissions before continuing.

~~~bash
(umask 077
 mkdir -p "$HOME/.threads-mcp/profiles/work" &&
 set -C &&
 printf '%s\n' '{"userId":"123456789","writeEnabled":false,"autoRefresh":false}' > "$HOME/.threads-mcp/profiles/work/config.json")
~~~

Replace the example ID with your numeric Threads ID, keeping the quotes.
Use 0700 for all three directories and 0600 for files, owned by your user.
Keep credentials out of `config.json`. Both flags default to false.
An optional `application` name alone cannot enable [trends](#trending-topics).

- **Managed (default).** For the first run only, supply your existing long-lived
  user token via `THREADS_PROFILE_WORK_LONG_TOKEN` in the launcher environment.
  Java verifies the account with Meta before saving the private `token.json`
  next to the configuration. Remove the bootstrap variable after import.
  For automatic renewal supply verified UTC timestamps in
  `THREADS_PROFILE_WORK_TOKEN_ISSUED_AT` and `THREADS_PROFILE_WORK_TOKEN_EXPIRES_AT`
  at import and set `autoRefresh` to true. Existing stores use their saved dates.
- **Manual.** Add `"tokenMode":"manual"`, leave renewal off and supply
  `THREADS_PROFILE_WORK_ACCESS_TOKEN` for every launch. This mode ignores the store.

Use a secret manager for environment values. Use the same setup for `personal`
with its own ID and the prefix `THREADS_PROFILE_PERSONAL_`. Run these commands
in separate MCP client entries with absolute script paths.

~~~bash
python3 -I /path/to/scripts/run_local.py --profile work
python3 -I /path/to/scripts/run_local.py --profile personal
~~~

## Rotate or revoke

Check the token expiry in Meta. Manual mode leaves renewal to you. If a token leaks, revoke access in Threads, replace the token privately and stop old clients. For a routine replacement update the same source, restart and [verify the profile](mcp-inspector.md) before reading posts. If an ID check fails, keep the ID check enabled and verify the account.

## Managed tokens

The steps below cover the single-process v1 store. For multiple local sessions, see [Shared STDIO](shared-stdio.md).

Use the [v0.15.0 JAR](installation.md) and matching launcher, or build the JAR
from the same checkout with `./mvnw -B --no-transfer-progress clean verify`.
The earlier v0.2.0 JAR supports manual mode only.

1. With writes off, [verify your profile](meta-setup.md) and record its numeric ID.
   Stop the server. Create a directory outside Git with
   `mkdir -m 700 "$HOME/.threads-mcp"`. Use its absolute physical path without
   symlinks. The example below uses a Linux home directory. On macOS use your
   actual path under `/Users`. The store is unencrypted and allows one process.
2. Edit the existing entries in your private `.env` (0600). Keep the user token
   in `THREADS_ACCESS_TOKEN` for the first launch. Replace the ID and path below.
   Choose `long` only for a confirmed long-lived token.

```dotenv
THREADS_USER_ID=42
THREADS_WRITE_ENABLED=false
THREADS_TOKEN_MANAGEMENT_ENABLED=true
THREADS_TOKEN_STORAGE_TYPE=file
THREADS_TOKEN_STORAGE_PATH=/home/owner/.threads-mcp/token.json
THREADS_TOKEN_KIND=long
THREADS_TOKEN_AUTO_REFRESH_ENABLED=false
```

3. For automatic renewal of an imported long-lived token supply both
   `THREADS_TOKEN_ISSUED_AT` and `THREADS_TOKEN_EXPIRES_AT` as confirmed UTC
   timestamps such as `YYYY-MM-DDTHH:MM:SSZ`. Missing dates prevent automatic
   renewal. Never guess them. For a short-lived token use `THREADS_TOKEN_KIND=short`,
   omit dates and inject `THREADS_APP_SECRET` into the launcher's process
   environment for this exchange only. Never put the secret in the file.
4. For v0.15.0 run `python3 -I scripts/run_local.py` (add `--env-file` for the v0.16.0 build) from your STDIO client. Call
   `threads_get_profile` with `{}` and verify the account. Stop the process.
   Remove the initial token, kind and dates from the file and unset the app
   secret. Keep the ID and storage settings. Restart and verify the profile again.
   A saved token takes precedence over a new environment token.
5. To opt in, set `THREADS_TOKEN_AUTO_REFRESH_ENABLED=true` and restart.
   Checks run while the process is alive. Defaults are a seven-day renewal window
   (`THREADS_TOKEN_REFRESH_THRESHOLD_DAYS=7`), a six-hour check interval
   (`THREADS_TOKEN_REFRESH_CHECK_INTERVAL=PT6H`) and expiry warnings at
   `THREADS_TOKEN_WARNING_INTERVALS=P7D,P3D,PT24H`. Keep the interval shorter
   than the window. The server waits at least 24 hours after issue or renewal.

### Recovery and rollback

After error 190 or `NOT_AUTHORIZED`, stop all processes using the file.
Reauthorize the same account, choose a **new file path** and repeat setup with
writes disabled. Never overwrite the old file during recovery. If access leaked,
revoke it first. To return to manual mode, stop the server, remove all
`THREADS_TOKEN_*` entries, supply a valid `THREADS_ACCESS_TOKEN` and restart.
Verify the profile before retiring the previous private store. The server never
edits `.env`. Check [troubleshooting](troubleshooting.md) if startup fails.

## Trending Topics

> **Warning for experimental builds.** Use Trending Topics at your own risk. [Meta permits](https://developers.facebook.com/documentation/development/features-reference/threads-trending-topics) displaying trends and related posts only in business apps. Using this feature in consumer apps or transferring or modifying trend data violates [Meta’s rules](https://developers.facebook.com/documentation/threads/trending-topics). App owners must restrict users from transferring or modifying the data. Before use, check where your MCP client sends results, including whether it forwards them to an external model.

The [tool](tools.md#threads_get_trending_topics) is off by default in v0.15.0.
The same JAR supports three local launch modes. HTTP ignores this flag.

1. Obtain a Threads App Access Token for your app. Keep it separate from the user
   store `token.json`. On macOS or Linux use `~/.threads-mcp/apps/default/app.token`.
   Own the application directory (mode `0700`) and regular file (`0600` or `0400`).
   Use no links and one printable ASCII line without spaces, at most 8 KiB.
   Never paste secrets into chat, command arguments, JSON or the repository.
2. Choose one setting below. If you configure an owner ID, keep user authentication
   available for profile verification. Only the app token authenticates the list request.
3. Restart and check `tools/list`. A missing or unsafe file leaves the tool hidden.
   Remove the flag and restart to disable. Restart after rotating the token too.
   Remove the new Desktop key before reverting to v0.12.0.

| Launch mode | Enable |
|---|---|
| Standalone STDIO | Set `THREADS_TRENDING_ENABLED=true`. In v0.16.0 use `--env-file` for `.env`, or set `trendingEnabled` in the profile JSON. Set `THREADS_TRENDING_APPLICATION` to select another application directory. |
| Desktop | Add `threads.trending-enabled=true` to `~/.threads-mcp/config.properties`. Desktop always uses `default`. |
| Named Python profile | Add `"trendingEnabled": true` to `~/.threads-mcp/profiles/<profile>/config.json`. Replace `default` with the profile name or the optional `"application"` value. |

Application names must match `[a-z][a-z0-9_]{0,31}`. A missing file never triggers fallback to another token.
