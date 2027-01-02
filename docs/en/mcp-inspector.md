# Use MCP Inspector without an AI client

[Documentation](../README.md) · [Русский](../ru/mcp-inspector.md) · v0.18.0

Use [Inspector](https://github.com/modelcontextprotocol/inspector) to start the local Java server and call a tool yourself. Use a trusted machine with Java 21, Node.js and npx. Commands below use a macOS/Linux shell. The CLI was tested on macOS. Browser steps are guidance and have not been independently verified.

## Explore without an account

For the CLI follow [first call](getting-started.md). To open the browser UI, run this in the folder with the [verified JAR](installation.md) in a shell without secrets.

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 java -jar "$PWD/threads-mcp-spring-ai.jar" \
  --spring.config.location=classpath:/application.yml --threads.api.access-token= \
  --threads.write-enabled=false
```

1. Open the local link printed by Inspector. Keep the link and session token private. Do not expose the proxy to the network.
2. Select **STDIO** and check the command and arguments. Click **Connect → Tools → List Tools**. Expect the [nine read tools](tools.md).
3. Select `threads_get_profile`, leave arguments empty and click **Run Tool**. Expect `NOT_AUTHORIZED`. This launch always disables credentials.
4. Disconnect, then press Ctrl+C in the terminal. The browser belongs to Inspector. STDIO opens no HTTP port.

## Connect a test account

Use a [Threads user token](meta-setup.md) and the [private launcher setup](configuration.md#use-a-private-env-file). Open the project root containing `scripts/`, `target/` and `.env`. Keep `THREADS_WRITE_ENABLED=false`. Do not export the token into the shell running npx.

**CLI checks without API access.** Each command starts a new process. Listing works even with an expired token. The second command should return `INVALID_ARGUMENT` and exit 5 because the page limit exceeds 50.

For the v0.18.0 build, put `--env-file` immediately after `run_local.py` to use the project `.env`. Omit this flag with the v0.15.0 launcher.

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 --cli python3 -I "$PWD/scripts/run_local.py" --env-file --method tools/list
```

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 --cli python3 -I "$PWD/scripts/run_local.py" --env-file --method tools/call --tool-name threads_get_threads --tool-arg limit=51
```

**Live reads.** Run only if you intend to access this account. First verify `id` and `username`. Stop on mismatch.

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 --cli python3 -I "$PWD/scripts/run_local.py" --env-file --method tools/call --tool-name threads_get_profile
```

Then read up to five posts. Use the string ID of one item to explore [metrics and replies](tools.md).

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 --cli python3 -I "$PWD/scripts/run_local.py" --env-file --method tools/call --tool-name threads_get_threads --tool-arg limit=5
```

**Browser alternative.** Start Inspector with the launcher from the same directory.

```bash
npx -y @modelcontextprotocol/inspector@2.20.0 python3 -I "$PWD/scripts/run_local.py" --env-file
```

Repeat the connection steps. Select the tool by name and fill in only the fields from its `arguments`. For an array such as `metrics`, enter one value per element. Stop Inspector when finished.

> [!WARNING]
> The Run Tool button can trigger a real publication when writing is enabled. Keep discovery and diagnostics read-only. Review [publishing safeguards](publishing.md) before any write.

[Connection problems](troubleshooting.md) · [Other clients](clients.md)
