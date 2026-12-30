# Install Threads MCP on Windows, macOS and Linux

[Desktop images](images.md) require separate settings. Image simulation leaves text publishing live. In v0.13.0, use the [CLI connection check](images.md#connection-check).

[Русский](../ru/plugin-installation.md) · [Documentation](../README.md) · [30 example prompts for ChatGPT Desktop](examples.md)

**Java 21 LTS is required.** Install [JRE 21 for your OS](installation.md#install-java).
An existing JDK 21 also works. The ZIP does not include Java.
Run `java -version` to check.

| Choose a setup | Availability | Credentials |
|---|---|---|
| [Standalone JAR](#1-first-run-with-a-threads-token) | v0.13.0. Manual setup on macOS, Linux and Windows. Windows remains untested. | Token in the process environment |
| [Local ZIP](#2-first-launch-of-the-private-zip) | v0.13.0. Offline startup checked with fixtures on macOS. Desktop UI and Linux installation unverified. Native Windows unsupported. | Numeric ID and long-lived token in a private file on first use |

For the v0.13.0 ZIP, see [Desktop permissions](#desktop-publishing-permissions) and [publishing](publishing.md).

By default, the v0.13.0 ZIP exposes eight read tools in local Codex sessions without a tunnel.
If you already use managed storage, [check the format](shared-stdio.md)
before changing anything. Use a separate OS account and token only if
testing a fresh install alongside an existing store.

## Where to supply credentials

The ZIP has no secret entry form. In the [Mac test](../research/chatgpt-desktop-plugin-credentials.md#передача-переменных-окружения-в-java)
the plugin did not inherit the variables from Codex. The new ZIP imports from
a private local file. Only the ID is needed there on later starts.
Neither setup requires an app secret with an existing long-lived token.

In [ChatGPT Desktop](https://learn.chatgpt.com/docs/extend/mcp), open
**Settings → MCP servers → Add server**. You can register the JAR separately
using **STDIO**, supply the command and arguments, then select **Save → Restart**.
This does not initialize the plugin store. The instructions below use the shared
Codex configuration file. Register the server only once.

Codex CLI 0.180.0 saved a test value passed via `codex mcp add --env`
in plain text in TOML. Never pass a token this way.
[Plugin configuration checks in Russian](../research/chatgpt-desktop-plugin-credentials.md)

## 1. First run with a Threads token

1. [Install Java 21, download the JAR and verify SHA-256](installation.md).
   Run `java -version` where the client launches the server.
2. [Get a Threads user token](meta-setup.md). Use a local secret manager to
   supply `THREADS_ACCESS_TOKEN` to the client process. Optionally supply the
   numeric Threads ID as `THREADS_USER_ID` to check the owner. Fully restart
   the client in that environment. Apps launched from an icon may miss shell variables.
3. Open or create the file below. Add the block once, keeping existing settings.
   Replace the example JAR path with your absolute path.

| OS | Default Codex file | Example JAR path |
|---|---|---|
| Windows | `%USERPROFILE%/.codex/config.toml` | `C:/Tools/Threads/threads-mcp-spring-ai.jar` |
| macOS | `~/.codex/config.toml` | `/Users/alex/Threads/threads-mcp-spring-ai.jar` |
| Linux | `~/.codex/config.toml` | `/home/alex/Threads/threads-mcp-spring-ai.jar` |

```toml
[mcp_servers.threads]
command = "java"
args = ["-jar", "C:/Tools/Threads/threads-mcp-spring-ai.jar", "--spring.config.location=classpath:/application.yml"]
env_vars = ["THREADS_ACCESS_TOKEN", "THREADS_USER_ID"]
```

Only variable names belong in `env_vars`. Keep secrets out of chat, TOML,
command arguments, archives and Git. For WSL, use Linux Java, paths and
environment inside WSL. Start a new local session and go to section 3.

### One session with Codex CLI

Without a secret manager, open a fresh terminal after saving the TOML and
run the command for your OS. Enter the token at the masked terminal prompt.
Codex and its child processes can access the value. Use a trusted directory.
These commands do not supply a token to a running Desktop app. Use the
session that opens for the check in section 3.

**Windows · PowerShell 7**

```powershell
$env:THREADS_ACCESS_TOKEN = Read-Host "Threads access token" -MaskInput
try {
    if ($env:THREADS_ACCESS_TOKEN) { codex }
} finally {
    Remove-Item Env:THREADS_ACCESS_TOKEN -ErrorAction SilentlyContinue
}
```

**macOS / Linux · Bash**

```bash
bash -c 'IFS= read -rs -p "Threads access token: " THREADS_ACCESS_TOKEN && printf "\n" && test -n "$THREADS_ACCESS_TOKEN" && export THREADS_ACCESS_TOKEN && exec codex'
```

## 2. First launch of the private ZIP

Use Java 21, the Codex CLI, `unzip` and local POSIX storage.
Download both files from the same release into `~/Downloads`.

- [threads-mcp-0.13.0.zip](https://github.com/letenkov/threads-mcp-spring-ai/releases/download/v0.13.0/threads-mcp-0.13.0.zip)
- [threads-mcp-0.13.0.zip.sha256](https://github.com/letenkov/threads-mcp-spring-ai/releases/download/v0.13.0/threads-mcp-0.13.0.zip.sha256)

For an installed `threads-mcp` plugin, [follow the update steps](#update-or-roll-back-the-plugin).

**Upgrading an earlier build.** If you already have a compatible v2 store,
stop the previous plugin. Beside `token.json`, create a private `config.properties`
(mode 0600) containing only `threads.user-id=123456789` with your own ID.
Do not reimport the token. Older settings are not migrated automatically.
Then continue with [connecting the plugin](#connect-the-plugin).

### Prepare one file

Stop if `~/.threads-mcp` already exists. Never remove state or lock files to
repeat setup. For a fresh install create a local directory (0700) and file
(0600) outside Git and cloud storage.

```bash
(
  set -eu
  umask 077
  mkdir "$HOME/.threads-mcp"
  touch "$HOME/.threads-mcp/config.properties"
)
```

Open `~/.threads-mcp/config.properties` in a plain text editor
without sync or backup copies. On Mac use Finder → ⌘⇧G → `~/.threads-mcp`.
Substitute your numeric Threads ID and [valid long-lived token](meta-setup.md).
Save only these two lines without quotes, comments or spaces. Close the editor
to avoid restoring the original secret from an open buffer.

```properties
threads.user-id=123456789
threads.access-token=YOUR_LONG_LIVED_ACCESS_TOKEN
```

### Connect the plugin

Enabling the plugin authorizes the server to check ownership with Meta
during startup. Tokens are stored unencrypted. Copy both the ZIP and checksum
file to `~/Downloads`. Run the entire block and stop on error.

```bash
bash <<'SETUP'
set -eu
archive="$HOME/Downloads/threads-mcp-0.13.0.zip"
root="$HOME/.local/share/threads-mcp-local"
read -r expected _ < "$archive.sha256"
case "$(uname -s)" in
  Darwin) digest=$(shasum -a 256 "$archive") ;;
  Linux) digest=$(sha256sum "$archive") ;;
  *) exit 1 ;;
esac
[ "${digest%% *}" = "$expected" ] || { echo "SHA-256 mismatch" >&2; exit 1; }
mkdir -p "$HOME/.local/share"
mkdir "$root"
mkdir -p "$root/.agents/plugins" "$root/plugins/threads-mcp"
unzip -q "$archive" -d "$root/plugins/threads-mcp"
cat > "$root/.agents/plugins/marketplace.json" <<'JSON'
{
  "name": "threads-mcp-local",
  "plugins": [
    {
      "name": "threads-mcp",
      "source": {
        "source": "local",
        "path": "./plugins/threads-mcp"
      },
      "policy": {
        "installation": "AVAILABLE",
        "authentication": "ON_USE"
      },
      "category": "Developer Tools"
    }
  ]
}
JSON
SETUP
```

**Register the marketplace** if you have not already added it to Codex.

```bash
codex plugin marketplace add "$HOME/.local/share/threads-mcp-local"
```

**Install the plugin.** Check that `threads-mcp` shows `enabled`.

```bash
codex plugin add threads-mcp@threads-mcp-local
codex mcp list
```

The `enabled` status confirms registration only. Open a new local
**This computer** session and ask it to list the tools of `threads-mcp`
without calling them. Discovery starts Java and triggers the Meta owner check.
If two sessions start together, restart the second after successful import.

### Confirm the import

After Java starts, check file names and key presence without printing
values. Expect the same result on a second start.

```bash
(
  set -eu
  cd "$HOME/.threads-mcp"
  test -s token.json && test -f token.json.lock && test -f token.json.maintenance.lock &&
    awk '
      /^threads[.]user-id=[0-9]+$/ { owners++; next }
      /^threads[.]publish-enabled=(true|false)$/ { posts++; next }
      /^threads[.]reply-enabled=(true|false)$/ { replies++; next }
      { unexpected = 1 }
      END { exit (unexpected || owners != 1 || posts > 1 || replies > 1) }
    ' config.properties && echo "Import OK"
)
```

Expect `Import OK`. This checks the imported files, not write permissions. Correct a wrong ID or rejected token only when the
store and both locks are absent. If the properties file still contains a token
alongside store files, stop the plugin and inspect the state locally. Existing
files are never automatically reinitialized.

The imported token has no known expiry. Choose one with time to spare.
The first refresh becomes eligible 24 hours after verification or on a later
start. Earlier expiry requires reauthorization. After refresh, the server uses
the expiry from Meta, a seven-day window and six-hour checks. Older builds
cannot read the initial record containing `importedAt` until the first refresh.

## 3. Verify access

For the Desktop ZIP, open **Settings → MCP servers** before calling a tool.
Check that `threads-mcp` appears under **From plugins**. A manual entry with
the same name under **Servers** can hide the plugin server. If you find a
conflict, rename the manual entry or remove it if no longer needed. Restart
Desktop and check the source again.

Open a [new local session](https://learn.chatgpt.com/docs/plugins) using
**This computer** or run `codex` in a terminal. If you authorize one Meta
request, send the prompt below. For the ZIP replace `threads` with
`threads-mcp`.

> Use only the threads server. Call threads_get_profile once with {}.
> Report only success or the error code without profile data.
> Stop if the server is unavailable.

The `enabled` status confirms activation. A successful profile read confirms
Threads access. For `NOT_AUTHORIZED`, check token expiry and the client environment
for the JAR or [store and owner ID](shared-stdio.md) for the ZIP.
[Other errors](troubleshooting.md).

## Update or roll back the plugin

Choose the procedure that matches your installation.

- For your private ZIP imported through **New Plugin**, use [Plugin Creator](#update-through-plugin-creator).
- For `threads-mcp@threads-mcp-local`, use the [local marketplace](#update-the-local-marketplace).

### Update through Plugin Creator

Importing the ZIP again through **New Plugin** can return
`A plugin named threads-mcp already exists`. Keep the name and update the
existing entry. This procedure was [tested on macOS](../development/v0.5.0-review.md#plugin-creator-update).

1. Copy your private plugin link. The ID follows `/plugins/`. If you lack
   the link, ask Plugin Creator to list your plugin IDs and files without
   changing anything. Look for `mcp.json` and `server/threads-mcp-spring-ai.jar`.
   Stop if you only find an App-backed connection with `.app.json`.
2. Download the ZIP from a trusted release and verify its SHA-256 checksum.
   Attach only the ZIP in a chat with Plugin Creator. Keep everything in
   `~/.threads-mcp/` private. Substitute your ID and the new package version.

```text
Use Plugin Creator to update my private threads-mcp plugin with ID <ID>
to version <version> from the attached ZIP. First check the ID, name,
private visibility and local JAR. Stop if anything differs.
Preserve the ID and privacy. Do not create a plugin or call Threads tools.
After saving, verify the version, JAR, MCP settings and skill list.
```

3. Quit and reopen Desktop. Check the version and skills in **Settings →
   Plugins → threads-mcp**. If the old version remains, compare the account
   and Desktop IDs and versions before attempting another upload.
4. [Verify access](#3-verify-access) in a new local chat. For builds with the
   author field, read an existing post with `threads_get_thread` and check
   `username`. No new publication is needed.

Rollback through Plugin Creator remains untested. The commands below affect only the local marketplace.

### Update the local marketplace

If switching from **New Plugin**, disable that copy in Desktop
and [connect the local marketplace](#connect-the-plugin) once. Check that
the source is `threads-mcp@threads-mcp-local`. Keep only one copy enabled.

1. Keep the current ZIP and checksum. Verify the replacement in its own
   directory with `shasum -a 256 -c threads-mcp-0.13.0.zip.sha256` on macOS
   or `sha256sum -c threads-mcp-0.13.0.zip.sha256` on Linux. Use the actual
   filename for your build. Stop on any error.
2. Close all sessions using the account and stop their Java processes.
   Leave `~/.threads-mcp/` intact. A compatible v2 store needs only
   `threads.user-id` in `config.properties`.
3. Check that `codex plugin marketplace list` shows `threads-mcp-local`
   at `~/.local/share/threads-mcp-local`. Open a terminal in the folder
   containing the verified ZIP. Adjust the archive filename below.
   The command saves the previous plugin directory and prints its location.
   It leaves marketplace metadata and other plugins in place.

   ```bash
   bash <<'UPDATE'
   set -eu
   archive="threads-mcp-0.13.0.zip"
   root="$HOME/.local/share/threads-mcp-local"
   dest="$root/plugins/threads-mcp"
   test -f "$dest/plugin.json"
   stage=$(mktemp -d "$root/update.XXXXXXXX")
   unzip -q "$archive" -d "$stage/new"
   test -f "$stage/new/server/threads-mcp-spring-ai.jar"
   grep -Eq '"name"[[:space:]]*:[[:space:]]*"threads-mcp"' "$stage/new/plugin.json"
   echo "Backup: $stage/previous"
   mv "$dest" "$stage/previous"
   mv "$stage/new" "$dest" || { mv "$stage/previous" "$dest"; exit 1; }
   codex plugin add threads-mcp@threads-mcp-local
   UPDATE
   ```

4. [Verify access](#3-verify-access) in a new local session. Repeating `add`
   also replaced a same-version build in Codex CLI 0.180.0. If installation
   fails, stop sessions and repeat steps 1–3 with the previous verified ZIP.
   Before returning to v0.4.0 remove both `threads.publish-enabled` and
   `threads.reply-enabled` lines from `config.properties`, even when set
   to `false`. Preserve the ID and journal. Never restore an old token.
   Check [store compatibility](shared-stdio.md#transition-and-rollback).

To confirm renewal, compare the non-secret fields `generation`, `phase` and
`expiresAt` locally before and after the refresh. Expect a higher generation,
`READY` and a confirmed expiry, then check access after restart. Never print
the whole file or edit timestamps to force renewal.

## Desktop publishing permissions

The v0.13.0 ZIP uses the same
`threads-mcp` name and private files as the local installation. Disable
conflicting registrations first. **Permissions from a preview carry over.**
Keep your user ID and edit each flag at most once in `~/.threads-mcp/config.properties`.
Restart the local server after changes.

| Tools | `threads.publish-enabled` | `threads.reply-enabled` |
|---|---|---|
| 8 reads (default) | false | false |
| 9 including posts | true | false |
| 10 including posts and replies | true | true |

For read-only use, remove both flags or set both to `false`. Replies require
posts. Verify the [token permissions](meta-setup.md) before publishing.
Try “Use `$threads-mcp:publish-to-threads` to draft a short greeting. No tools
or publication.” For a live request, review the account, target and exact
text in chat. After approval, **Yes + Accept** in the MCP form can send it
immediately. Choose **Deny** to stop. Without form support the server blocks
the write. If delivery is uncertain, check the account and conversation
before considering another attempt. Never retry automatically. HTTP stays read-only.
