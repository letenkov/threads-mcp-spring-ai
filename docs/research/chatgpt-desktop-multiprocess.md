# M7.0.3 · Concurrent STDIO sessions and one token store

24 December 2026 · [Desktop retry](chatgpt-desktop-managed-token.md) · [Token lifecycle decision](../development/adr/002-threads-token-lifecycle.md) · [Testing](../development/testing.md)

**Finding.** On macOS, one managed process using the v0.3.0 store prevents a second managed process from completing MCP initialization against the same file. Disabling renewal on the second process does not help. This reproduces the observed startup failure. The Desktop logs do not establish which process handled the owner's failed profile request.

**Variant B selected on 24 December 2026.** Keep one exclusive writer and let an already running reader automatically take over when the writer exits. Allow additional read-only STDIO processes to consume verified snapshots of an existing store through an explicit opt-in. Preserve the current default. The owner selected the takeover behavior. Implementation remains subject to review. No server, plugin, token or release configuration was changed in this study.

## Reproduction on the current implementation

The baseline was `dc0315b` with Java 21 and test classes from the isolated M7.0.2 build. A temporary harness started separate JVMs using [ManagedFixture](../../src/test/java/ru/letenkov/threadsmcp/client/ManagedFixture.java) and the protocol sequence in [StdioTest](../../src/test/java/ru/letenkov/threadsmcp/mcp/StdioTest.java). Each process had an empty environment, classpath configuration and writes disabled. The fixture retained the actual file store, scheduler, adapter and MCP tools. Spring's mock HTTP transport handled all upstream calls. No live token, account, tunnel or Desktop session was involved.

To repeat, seed a separate private directory per case with the fixture's synthetic long-lived token for owner 42, issued 54 days ago and expiring in six days. Start the first client, negotiate MCP and list six reads. Keep stdin open. Start a second client against the same path before requesting the first profile. The mock releases its refresh response on the first profile read. Check the process exit status, STDIO replies, safe startup reason and fixture event sequence independently.

| Case | What happened |
|---|---|
| Overlap | B exited before replying to initialize while A held the lock. A returned the old fixture profile, rotated once and returned the new profile. A second attempt with B's renewal disabled also failed. A kept serving. |
| Simultaneous start | Of two competing JVMs, one initialized and one exited before its first reply. Only the winner reached owner verification and renewal. |
| Abrupt exit | A started with renewal off. B with renewal off still failed. After forcibly terminating only the test A, a fresh JVM acquired the same lock, verified the old token and renewed it once. This did not simulate a crash during an upstream refresh. |
| Restart and wrong owner | After each case a client configured for owner 43 was rejected. A fresh client for owner 42 read the new profile. Each case recorded one mock refresh in total. No fixture secret appeared in checked process logs or protocol responses. |

The three cases used 14 JVM launches including retries and controls. The additional reader experiment below used nine more. A managed client that exits on startup does not automatically rejoin when the lock becomes free.

## What an independent reader saw

During three further fixture rotations, a separate Python observer repeatedly opened the token path with no symlink following, checked file type, UID and 0600 permissions, then parsed a complete record from that descriptor. It checked the owner, format version and consistency of the fixture token with the last-refresh timestamp.

| Run | Old record | New record | Invalid reads |
|---|---:|---:|---:|
| 1 | 1,093 | 1,893 | 0 |
| 2 | 1,313 | 1,665 | 0 |
| 3 | 1,112 | 1,580 | 0 |
| Total | 3,518 | 5,138 | 0 |

All 8,656 observations were consistent on this local filesystem. This tests visibility across atomic replacement. The observer was not a second functioning MCP client and did not verify remote owner identity. It provides no guarantee about other filesystems, a compromised directory or crash durability.

## Why the current server stops

1. [ThreadsMcpApplication](../../src/main/java/ru/letenkov/threadsmcp/ThreadsMcpApplication.java) constructs the store before the managed token provider starts. Every managed instance requests it, even with renewal off.
2. [FileTokenStore](../../src/main/java/ru/letenkov/threadsmcp/token/FileTokenStore.java) acquires an exclusive lock on a stable sibling file at construction. A second JVM fails before MCP can reply. Both loading and saving require the lock. Closing the store releases it. Deleting the lock file can break coordination.
3. [ManagedTokenProvider](../../src/main/java/ru/letenkov/threadsmcp/token/ManagedTokenProvider.java) verifies the owner on startup. Ordinary requests use its in-memory snapshot. Removing the startup check alone would leave other processes using stale credentials.
4. [TokenLifecycleService](../../src/main/java/ru/letenkov/threadsmcp/token/TokenLifecycleService.java) verifies the replacement, saves it atomically, then updates its own memory. Retry state and pending refresh results are local to the JVM.
5. [ThreadsApiClient](../../src/main/java/ru/letenkov/threadsmcp/client/ThreadsApiClient.java) uses the selected snapshot for the fixed Meta endpoint. The model cannot select a file, token, process role or account through tool arguments. Keep that boundary.

Java [FileLock](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/channels/FileLock.html) depends on the operating system. All participants must follow the same locking protocol. The existing lock protects the writer. It does not publish an in-memory update to other JVMs.

## Options

| Option | Benefit | Cost or limitation |
|---|---|---|
| One existing HTTP server | One scheduler and one store owner. Already tested via a private tunnel. | Requires a separately running server and connection. Does not meet the local STDIO objective. |
| Exclusive writer plus opt-in readers | Keeps the current writer and atomic replacement. No new transport or external service. | Requires verified reloads, loss-of-writer handling and tests for concurrent startup. Recommended for a prototype. |
| Short lock around each renewal | Any active JVM could take over. | Requires a fresh read under lock, coordinated retry delays and recovery from uncertain outcomes across processes. Greater change to the lifecycle. |
| Separate token copies or no writer lock | Independent startup. | Divergent token state and competing renewals. Reject. |

## Proposed prototype and acceptance gates

| Risk | Proposed behavior | Required evidence before enabling |
|---|---|---|
| A second writer or unsafe fallback | Restrict the new mode to managed, read-only local STDIO with an existing store. Only a confirmed lock conflict permits reader mode. Preserve exclusive behavior for HTTP, write-enabled sessions and old configurations. | Two simultaneous initializations succeed with six reads each. Exactly one process may renew. Bad permissions, invalid paths and corrupt records fail closed. |
| Cross-account access or stale data | Reuse owner, path, size, permissions, link and record checks. Validate a consistent snapshot from a single open file. Recheck for replacement before each request. Verify the configured owner via the adapter before using any new generation. | Both sessions observe a rotation. Wrong owner, replacement during validation, expiry and missing files cannot expose another account. Reject an invalid generation without silently falling back. |
| Renewal failure | Only the writer may bootstrap, save or schedule refresh. Readers never exchange credentials. A rejected old request must not invalidate a newer verified generation. | Exercise delayed rejection, rate limiting, storage failure and unknown refresh outcome. No blind retries or secret-bearing diagnostics. |
| Writer exit | Running readers periodically try the same exclusive lock. Only the winner reloads and validates the store and takes over scheduling. | After normal exit or a crash, one surviving client takes over without a restart. A paused writer retains its lock. An uncertain refresh must not be repeated automatically. |
| Client ambiguity | Keep server selection explicit. Log only safe role and startup categories to stderr. | Repeat the Codex Desktop test with the managed plugin alone. Record tool discovery and the profile outcome separately. Live access requires approval. |

## Variant B · automatic takeover

The owner selected B over A, which would require a new process to restore renewal. Election and renewal are separate decisions. Acquiring the lock grants exclusive responsibility for checking state. It does not show that the previous process finished its network operation.

### Isolated election experiment

A temporary Java 21 model ran three JVMs per case on macOS. A held a stable file lock. B and C were already running and polled with `FileChannel.tryLock()` every 25 ms for this experiment. After the first handoff the new writer exited and the last process took over. The model used a synthetic state file, atomic replacement and a local event counter. It did not load the Spring server, call Meta or touch a real token. The polling interval is not a production setting.

| Event | Observed outcome |
|---|---|
| A closed normally before renewal | One survivor acquired the lock and recorded one simulated renewal. |
| A was killed before renewal | One survivor acquired the lock and recorded one simulated renewal. |
| A was killed after recording a request but before saving its result | Both successive owners saw pending state. No duplicate event was recorded. Renewal remained unresolved. |
| A was killed after committing the new state | Both successive owners observed the committed state. No duplicate event was recorded. |
| A was suspended while holding the lock | Neither reader took over during suspension. After resume and clean exit the normal handoff succeeded. |

All five cases passed in 15 JVM launches with ten handoffs. This is evidence for the coordination mechanism only. No claim is made about power loss, real upstream recovery or concurrent MCP profile calls.

### Implementation proposal for review

1. Limit participation to explicitly enabled, read-only STDIO processes with the same owner, existing store and renewal policy. Keep the current mode as the default. Distinguish a busy lock from a broken lock, unsafe directory or permissions failure. Never delete or replace the lock to force takeover.
2. Readers reload committed snapshots on demand. Only the lock holder may initiate renewal. Use bounded polling with jitter for takeover, independently of the six-hour renewal check. A slow or suspended owner keeps authority until the OS releases its lock.
3. On acquisition, re-read the latest committed record, validate ownership and expiry and recover any pending operation or retry deadline before scheduling. Reject expired credentials. Prevent stale callbacks from committing after shutdown. Stop scheduling before releasing the lock.
4. Before contacting Meta, persist non-secret pending state associated with the current token generation. If that write fails, do not send a request. Validate the candidate owner and store the new token atomically before declaring success. A successor must distinguish a committed new generation from an unresolved attempt. Test both sides of each persistence boundary.
5. For an unresolved outcome, retain exclusive responsibility but suspend automatic retries. Report a safe recovery status. A successful read with the old token alone does not establish whether the provider renewed it. Preserve retry deadlines for known transient errors across handoff. Require explicit recovery when the upstream outcome cannot be established.
6. Agree on a durable state format and rollback procedure before coding. The prototype's single state file does not solve consistency between an existing token file and separate coordination metadata. Do not mix old and new writers on one store. Stop all participants and resolve pending work before returning to exclusive mode.

**Next acceptance gate.** Exercise the real provider, scheduler and three simultaneous STDIO clients with synthetic credentials. Verify six tools per client, reads across rotation, single-writer handoff, safe handling of stale authorization errors, owner mismatch, rate limits and crash recovery. Keep the real Desktop test separate and subject to approval.
