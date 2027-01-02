# Shared STDIO for local sessions

[Install on Windows, macOS and Linux · JAR and the Threads MCP plugin](plugin-installation.md)

[Русский](../ru/shared-stdio.md) · [Configuration](configuration.md) · [T9 checks](../research/codex-desktop-shared-stdio.md)

**v0.17.0.** The standalone JAR uses an exclusive v1 store by default
when token management is enabled. Shared mode requires v2. The plugin
enables it automatically. Linux installation is unverified.

**First install.** Only the [new private ZIP](plugin-installation.md#2-first-launch-of-the-private-zip)
can create v2 from two private settings. T9 and the local launcher still require
an existing store. Use only the new build for a record with `importedAt`
until its first renewal.

## When to use it

Several local MCP processes can read one Threads account on the same machine
under the same OS user. Each exposes [nine read tools](tools.md). One process
holds the writer lock and renews the token. Others reload it before requests
and check for the lock every 2–5 seconds. A paused writer retains its lock.
Closing the last JVM stops renewal. A chat may close while its JVM stays alive.

Java 21 and a trusted local POSIX filesystem with file locking and atomic moves
are required. Use a private directory (0700) outside Git and build folders.
The unencrypted store and both lock files must be owned by the user (0600).
Avoid symlinks, network drives and synchronized folders. Keep publishing,
diagnostic ping, manual tokens, first-time exchange and HTTP disabled.
The tunnel launcher rejects shared mode.

## Choose one launch method

**Local launcher.** Only use an existing v2 store. The following example assumes
a synthetic owner and the default policy. Replace the ID and absolute physical
path. Match the stored policy. Remove bootstrap settings and keep the private
`.env` at 0600. Start [the launcher](../../scripts/run_local.py) through your MCP client.

For the v0.17.0 build, put `--env-file` immediately after `run_local.py` to use the project `.env`. Omit this flag with the v0.15.0 launcher.

```dotenv
THREADS_USER_ID=42
THREADS_WRITE_ENABLED=false
THREADS_TOKEN_MANAGEMENT_ENABLED=true
THREADS_TOKEN_SHARED_ENABLED=true
THREADS_TOKEN_AUTO_REFRESH_ENABLED=true
THREADS_TOKEN_STORAGE_TYPE=file
THREADS_TOKEN_STORAGE_PATH=/home/owner/.threads-mcp/token.json
THREADS_TOKEN_REFRESH_THRESHOLD_DAYS=7
THREADS_TOKEN_REFRESH_CHECK_INTERVAL=PT6H
```

**Threads MCP.** On first installation, fill in [config.properties](plugin-installation.md#2-first-launch-of-the-private-zip).
Import removes the token and preserves `threads.user-id` and any publishing flags. The plugin uses
`~/.threads-mcp/token.json` and may start renewal during discovery.
The earlier T9 build has a [separate procedure](../research/codex-desktop-shared-stdio.md#desktop-acceptance).

## Diagnose and recover

| Observation | Action |
|---|---|
| Startup fails before initialization | Check Java 21, the selected plugin, owner setting, file permissions, v2 format, both locks and policy. A missing owner may be reported as `THREADS_USER_ID`. |
| `NOT_AUTHORIZED` | Check the current store, owner, expiry and authorization. A local validation failure can also cause this code. Never paste the token or raw response into chat. |
| `RETRY_AT` | Let the writer respect the saved retry deadline. Restarting cannot shorten it. |
| `PENDING` | An operation may be in flight. A successor blocks another attempt if the previous outcome is unknown. |
| `BLOCKED` | Automatic renewal has stopped. A read may still succeed with an unexpired verified token. Arrange recovery. |
| `REAUTHORIZE` or expired token | Reauthorize the same account and arrange recovery. |

### Transition and rollback

The [maintenance operations](../development/testing.md#token-store-maintenance)
are internal. This build provides no public migration CLI or MCP tool. If you
have v1, keep using it until the owner arranges a supervised migration.
Changing the flag alone never converts a file.
After conversion, the previous managed plugin and any HTTP server using
that same path will reject v2 until rollback. Plan for that interruption.

1. Stop every participant, including launchers and other plugins. Confirm both
   locks are free. The files should remain in place.
2. Migration verifies the owner of the valid v1 token and preserves its dates
   in v2. Recovery from an uncertain outcome requires a different, confirmed
   long-lived token for that owner and UTC issue and expiry times. Issue must
   follow the previous issue or renewal. The owner check cannot verify dates.
3. To return to v1, require an unexpired, owner-verified `READY` record.
   Convert the latest generation under both locks, disable the shared plugin
   or remove the shared flag and start one v1 client. Verify access only with permission.
4. If a replacement is unconfirmed, stop and inspect the resulting state
   before another action. Never restore stale backups, delete locks, clear
   operation markers or change timestamps by hand.
