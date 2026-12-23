# M7.0 · ChatGPT plugin packaging

23 December 2026 · [Roadmap](../roadmap.md) · [Server architecture](../development/architecture.md) · [Private tunnel test](../en/openai-tunnel.md)

**M7.0 result — ready for planning.** The owner successfully read a Threads profile in ChatGPT after importing a skills ZIP and manually attaching the existing Threads MCP HTTP app to the private copy. This verifies one workspace. Release automation, ZIP upgrades and use with another account still need separate evaluation.

## Evidence and limits

| Question | Finding | Source |
|---|---|---|
| Can an individual import a ZIP? | On the web, look for Plugins → Add ZIP file. An import creates an independent copy. App access and authorization are separate. Updates from the author do not propagate automatically. Managed workspaces can restrict uploads and MCP creation independently. | [Plugins in ChatGPT](https://help.openai.com/en/articles/20001256-plugins-in-chatgpt) |
| Can the server stay private? | Yes. Add a custom MCP server, select Tunnel and choose the workspace tunnel. The local server and tunnel client must be available for calls. ChatGPT web does not launch a local JAR on import. | [Connect and test](https://developers.openai.com/plugins/deploy/connect-chatgpt) · [Secure MCP Tunnel](https://developers.openai.com/api/docs/guides/secure-mcp-tunnels) |
| Which transports work? | Public HTTPS supports Streamable HTTP. A tunnel client can reach HTTP or STDIO locally. Desktop-local execution does not grant web access. For this project use the existing read-only HTTP profile. | [Custom MCP servers](https://help.openai.com/en/articles/12584461-connecting-custom-mcp-servers-in-chatgpt) · [HTTP profile](../en/streamable-http.md) |
| Can a generic archive prompt for a tunnel? | No documented portable tunnel selector or personal ZIP variable for this was found. Registered app mappings refer to existing registrations. HTTPS URL templates are restricted to eligible developers and require OAuth. They do not specify a tunnel picker. | [Package your plugin](https://developers.openai.com/plugins/build/plugins) |
| Can the package supply credentials? | Keep credentials outside the ZIP. OpenAI documents anonymous, OAuth and mixed access for public remote submissions. The private test uses a temporary JWT supplied by the tunnel client. Meta credentials stay on the server. | [Authentication fields](https://developers.openai.com/plugins/build/plugins#configure-mcp-authentication) · [Project test setup](../en/openai-tunnel.md) |

The [v0.3.0 review](../development/v0.3.0-review.md) records a profile read through a manually configured tunnel. That connection was separate from the ZIP test.

### Private import test · 23 December 2026

The test ZIP contained only `plugin.json` and `skills/check-import/SKILL.md`. Local checks passed for the manifest schema, skill metadata, repeatable packaging and checksum. The owner reported the expected test phrase and confirmed that the imported copy supports editing and adding skills. These observations came from the owner. Direct browser inspection was unavailable.

### Private binding saved · test plugin v0.2.0

The owner supplied the Plugin Creator save result. The private copy now depends on the existing Threads MCP app. Plugin Creator reported that it verified the saved manifests and byte-for-byte preservation of `check-import`. It shortened the subtitle to `Threads MCP import test` and created no new server. The version belongs to the test plugin only.

The confirmed app ID matched the local Threads MCP registration. The exported copy was inspected locally. No Threads tools were invoked. The [OpenAI packaging guide](https://developers.openai.com/plugins/build/plugins) documents `extensions["com.openai"].apps` pointing to `./.app.json` for registered MCP mappings. Keep registration IDs out of the release ZIP.

The result demonstrates a manual edit after import in one workspace. At this stage, tool routing had not been tested. Seeing tools from the original connection alone cannot prove routing.

### Export inspection · test plugin v0.2.0

The owner supplied a 1,533-byte ZIP with four entries. Both the original and exported archives passed CRC checks.

| Export entry | Verified locally |
|---|---|
| `plugin.json` | Passed the Agent Plugins 1.0.0 JSON schema. The OpenAI extension references `./.app.json`. |
| `.codex-plugin/plugin.json` | Same name, version, interface and app reference as the root manifest. Also points to `./skills`. |
| `.app.json` | The single entry at `apps["threads-mcp"].id` matches the owner's registered app. |
| `skills/check-import/SKILL.md` | Byte-identical to the original v0.1.0 skill. |

The export contains no MCP server configuration file or tunnel ID. No credential markers were found. The app ID identifies a particular registration. The export does not show a portable mechanism for choosing another registration.

**Proposed distribution for v0.4.0.** Build a clean ZIP from the portable manifest and reviewed skills. Exclude the private mapping and all references to it. Do not copy the exported compatibility manifest into the release. The initial import succeeded without it. Have each recipient register their server or choose their existing app, then use Plugin Creator to attach it to the private copy. Check that the selected app survives an update before documenting an upgrade procedure. Treat the exported ZIP as private test evidence only.

### Routing check · different app registrations

The owner reported a successful skill check followed by an HTTP 429 during an SSE probe through the imported plugin. At the first inspection the active HTTP tunnel had queued zero requests. The owner then reported a successful direct profile read through Threads MCP HTTP. The tunnel subsequently showed four dispatched requests and four accepted responses. These counters do not identify individual tool calls.

The local v0.2.0 manifests confirm that the imported copy depended on Threads MCP. Threads MCP HTTP has a different app ID. The direct read therefore does not validate the imported copy, and the origin of the 429 remains unknown.

### Corrected private binding · test plugin v0.3.0

The owner reported that Plugin Creator replaced the old dependency with Threads MCP HTTP, retained private visibility and preserved the skill. The supplied ID matched the local HTTP registration. The local plugin cache still showed v0.2.0 at the time of inspection, so the saved v0.3.0 files have not been independently verified.

**Owner-reported result — passed.** In ChatGPT, the owner confirmed the expected skill phrase and a successful profile read via `threads_get_profile({})` with the updated test plugin. No other MCP tools were called and no profile data was displayed.

| Local tunnel counter | Before | After |
|---|---:|---:|
| Requests enqueued | 4 | 8 |
| Responses accepted | 4 | 8 |
| Cumulative dispatcher failures | 1 | 2 |

The tunnel remained ready. Traffic increased during the test, but these counters do not identify individual methods. One additional dispatcher failure remains unexplained. No tool error was reported by the owner during the successful retest.

## Package constraints

Use the [portable format recommended by OpenAI](https://developers.openai.com/plugins/build/plugins). Keep one plugin root at the ZIP root. A source folder named `plugin/` need not appear in the archive.

| Path | Role in a portable package |
|---|---|
| `plugin.json` | Required. The [manifest schema](https://agent-plugins.org/schemas/1.0.0/plugin.schema.json) requires `$schema` and `name`. Use a stable name and set the version to the release version without the tag prefix. |
| `mcp.json` | Only for a supported connection. The [MCP schema](https://agent-plugins.org/schemas/1.0.0/mcp.schema.json) requires `$schema` and `mcpServers`. A `streamable-http` entry needs a URL. A `stdio` entry needs a command. Local process environment settings do not establish web-side substitution. |
| `skills/<name>/SKILL.md` | Optional in the portable layout. A useful read-only skill could guide a profile check. A skills-only import cannot establish MCP connectivity by itself. |
| `assets/icon.png` | Optional local asset. Use a relative manifest reference under `./assets/`. |

OpenAI's [submission checks](https://developers.openai.com/plugins/deploy/submission-errors) list a 100 MB compressed limit, 512 MiB extracted, 100 MiB per entry, 5,000 entries and 20 path segments. Images are limited to 5 MiB and raster dimensions to 48–4,096 pixels per side. These are public submission checks. Personal import limits and acceptance of a bare MCP manifest need separate verification. The [public submission process](https://developers.openai.com/plugins/deploy/submission) is outside this release.

## Workspace test record and next checks

1. Confirmed by the owner — personal ZIP import and skill editing.
2. Confirmed by the owner — the original skill returned the expected phrase.
3. Confirmed by the owner — Plugin Creator saved the existing app dependency privately.
4. Passed in the owner's workspace — after correcting the dependency, the skill and profile read both worked. This was an edit through Plugin Creator, not an upgrade from a second ZIP.
5. Next experiment — test a revised ZIP against a disposable private copy. Record whether it updates the same copy, creates a new one or requires rebinding. Compare the skill version and the selected app before and after the update.
6. Before claiming portability, repeat the setup with a separate registration and confirm the archive contains no private identifiers.

**Recommendation for M7.1.** Document the manual binding step and how to distinguish similarly named apps. Keep the [manual tunnel guide](../ru/openai-tunnel.md) as the fallback. Agree on the upgrade behavior before implementing release packaging.

## Build implications if approved

At `2198339`, [CI](../../.github/workflows/ci.yml) runs on pushes and pull requests with read-only repository access. It verifies the JAR twice, compares builds and runs fixture and STDIO checks. There is no GitHub release upload job in that workflow.

- Keep verification read-only. Validate JSON against pinned Agent Plugins 1.0.0 schemas and separately check OpenAI extensions, references, versions and file limits. Schema checks alone cannot verify installation.
- Build from an allowlist, reject secrets, local paths, private identifiers, links and duplicate or unsafe entries. Normalize ordering, permissions and timestamps. Compare two builds and verify the SHA-256 file.
- Only after approval, attach the versioned ZIP and checksum to an existing stable release with a narrowly scoped upload job. Preserve the JAR and its checksum. Never publish from pull requests.
- No changes to the Java server, authentication model, write permissions or released artifacts are needed for this investigation.
