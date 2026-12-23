// Temporary, foreground, read-only transport check. Use --live-read only for an authorized read test.
import { parseEnv } from "node:util";

import { spawn, execFileSync } from "node:child_process";
import { once } from "node:events";
import { generateKeyPairSync, sign } from "node:crypto";
import { setTimeout as delay } from "node:timers/promises";
import { fileURLToPath } from "node:url";
import https from "node:https";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import assert from "node:assert/strict";
const jar = fileURLToPath(new URL("../target/threads-mcp-spring-ai.jar", import.meta.url));
const [mode, ...extra] = process.argv.slice(2);
if (extra.length || !["--check", "--tunnel", "--live-read"].includes(mode)) {
  console.error("Choose --check, --tunnel or --live-read. See docs/en/openai-tunnel.md.");
  process.exit(2);
}
const local = mode === "--check",
  live = mode === "--live-read";
const alias = "threads-mcp-http";
const env = { PATH: process.env.PATH, HOME: os.homedir() };
const run = (bin, args, vars = env) =>
  execFileSync(bin, args, {
    env: vars,
    encoding: "utf8",
    stdio: ["ignore", "pipe", "pipe"],
    timeout: 30000,
  });
process.umask(0o077);
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "threads-http-")),
  p12 = path.join(tmp, "local.p12");
let java,
  daemon,
  keys,
  ended = false,
  stage = "preflight";
function stop(code) {
  if (ended) return;
  ended = true;
  daemon?.kill();
  java?.kill();
  keys?.close();
  fs.rmSync(tmp, { recursive: true, force: true });
  setTimeout(() => process.exit(code), 450);
}
process.on("SIGINT", () => stop(0));
process.on("SIGTERM", () => stop(0));
try {
  const runtime = process.env.CONTROL_PLANE_API_KEY;
  const id = process.env.THREADS_HTTP_TUNNEL_ID;
  if (!local) {
    stage = "CONTROL_PLANE_API_KEY and THREADS_HTTP_TUNNEL_ID";
    assert(runtime && /^tunnel_[a-zA-Z0-9_-]+$/.test(id || ""));
  }
  stage = "JAVA_HOME and JAR";
  const javaHome = process.env.JAVA_HOME;
  assert(javaHome && fs.existsSync(jar));
  const keytool = path.join(javaHome, "bin/keytool");
  const javaBin = path.join(javaHome, "bin/java");
  stage = "temporary signing keys";
  run(keytool, [
    "-genkeypair",
    "-alias",
    "local",
    "-keyalg",
    "RSA",
    "-keysize",
    "2048",
    "-validity",
    "1",
    "-dname",
    "CN=localhost",
    "-ext",
    "SAN=ip:127.0.0.1",
    "-keystore",
    p12,
    "-storetype",
    "PKCS12",
    "-storepass",
    "changeit",
  ]);
  const { publicKey, privateKey } = generateKeyPairSync("rsa", { modulusLength: 2048 });
  keys = https.createServer({ pfx: fs.readFileSync(p12), passphrase: "changeit" }, (req, res) => {
    if (req.url !== "/keys") {
      res.writeHead(404);
      res.end();
      return;
    }
    res.setHeader("content-type", "application/json");
    res.end(
      JSON.stringify({
        keys: [{ ...publicKey.export({ format: "jwk" }), kid: "local", alg: "RS256", use: "sig" }],
      }),
    );
  });
  keys.listen(0, "127.0.0.1");
  await once(keys, "listening");
  const issuer = "https://127.0.0.1:" + keys.address().port,
    resource = issuer + "/mcp";
  const enc = (o) => Buffer.from(JSON.stringify(o)).toString("base64url");
  const msg =
    enc({ alg: "RS256", typ: "JWT", kid: "local" }) +
    "." +
    enc({
      iss: issuer,
      aud: resource,
      scope: "threads.read",
      sub: "local",
      exp: Math.floor(Date.now() / 1000) + 960,
    });
  // Only the tunnel client receives the temporary bearer token.
  const auth =
    "Bearer " + msg + "." + sign("RSA-SHA256", Buffer.from(msg), privateKey).toString("base64url");
  // Trust the local JWKS certificate without changing the JDK trust store.
  let trust = p12;
  const meta = {};
  if (live) {
    stage = "read-only Meta setup";

    const config = parseEnv(fs.readFileSync(new URL("../.env", import.meta.url), "utf8"));
    assert(/^[!-~]+$/.test(config.THREADS_ACCESS_TOKEN || ""));
    assert(/^\d{0,32}$/.test(config.THREADS_USER_ID || ""));
    meta.THREADS_ACCESS_TOKEN = config.THREADS_ACCESS_TOKEN;
    meta.THREADS_USER_ID = config.THREADS_USER_ID || "";
    stage = "temporary trust store";

    trust = path.join(tmp, "trust");
    const cert = path.join(tmp, "local.crt");
    run(keytool, [
      "-exportcert",
      "-keystore",
      p12,
      "-storepass",
      "changeit",
      "-alias",
      "local",
      "-file",
      cert,
    ]);
    run(keytool, [
      "-importkeystore",
      "-srckeystore",
      path.join(javaHome, "lib/security/cacerts"),
      "-srcstorepass",
      "changeit",
      "-destkeystore",
      trust,
      "-deststorepass",
      "changeit",
      "-noprompt",
    ]);
    run(keytool, [
      "-importcert",
      "-alias",
      "test-local",
      "-file",
      cert,
      "-keystore",
      trust,
      "-storepass",
      "changeit",
      "-noprompt",
    ]);
  }
  stage = "JAR startup";
  java = spawn(
    javaBin,
    [
      "-Djavax.net.ssl.trustStore=" + trust,
      "-Djavax.net.ssl.trustStorePassword=changeit",
      "-jar",
      jar,
      "--spring.config.location=classpath:/application.yml",
      "--spring.profiles.active=streamable-http",
      "--server.port=0",
      ...(live ? [] : ["--threads.api.access-token="]),
      "--threads.write-enabled=false",
    ],
    {
      cwd: tmp,
      env: {
        ...env,
        ...meta,
        THREADS_HTTP_ISSUER: issuer,
        THREADS_HTTP_JWKS: issuer + "/keys",
        THREADS_HTTP_RESOURCE: resource,
        THREADS_HTTP_SUBJECT: "local",
      },
    },
  );
  let port,
    log = "";
  java.stderr.on("data", (d) => {
    if (!port) {
      log = (log + d).slice(-8192);
      port = log.match(/Tomcat started on port (\d+)/)?.[1];
    }
  });
  java.stdout.resume();
  java.on("error", () => stop(1));
  java.on("exit", () => stop(1));
  for (let n = 0; n < 150 && !port; n++) await delay(100);
  if (!port) throw Error();
  const url = "http://127.0.0.1:" + port + "/mcp";
  const vars = {
    ...env,
    TEST_HEADER: auth,
    MCP_EXTRA_HEADERS: "Authorization: env:TEST_HEADER",
    MCP_OAUTH_DISCOVERY: "disabled",
  };
  const profile = ["--profile", alias, "--profile-dir", tmp];
  stage = "HTTP profile";
  run("tunnel-client", [
    "init",
    ...profile,
    "--sample",
    "sample_mcp_remote_no_auth",
    "--mcp-server-url",
    url,
    "--health-listen-addr",
    "127.0.0.1:0",
    "--tunnel-id",
    local ? "tunnel_22222222222222222222222222222222" : id,
  ]);
  if (!local) vars.CONTROL_PLANE_API_KEY = runtime;
  const health = path.join(tmp, "health.url");
  const args = local
    ? ["dev", "proxy", ...profile, "--print-json", "--duration", "45s"]
    : ["run", ...profile, "--health.url-file", health];
  stage = "tunnel startup";
  daemon = spawn("tunnel-client", args, { env: vars, cwd: tmp });
  daemon.stderr.resume();
  daemon.on("error", () => stop(1));
  daemon.on("exit", (code) => {
    if (!ended) {
      console.error("Tunnel ended during " + stage, code);
      stop(1);
    }
  });
  if (local) {
    let output = "", endpoint;
    for await (const chunk of daemon.stdout.iterator({ destroyOnReturn: false })) {
      output += chunk;
      assert(output.length < 65536);
      try {
        endpoint = JSON.parse(output).mcp_url;
        break;
      } catch {
        // The proxy can split its JSON across several chunks.
      }
    }
    daemon.stdout.resume();
    assert.equal(new URL(endpoint).hostname, "127.0.0.1");
    let session,
      seq = 0;
    async function rpc(method, params, notify = false) {
      stage = method;
      const r = await fetch(endpoint, {
        method: "POST",
        redirect: "error",
        headers: {
          accept: "application/json, text/event-stream",
          "content-type": "application/json",
          ...(session ? { "Mcp-Session-Id": session, "MCP-Protocol-Version": "2025-11-25" } : {}),
        },
        body: JSON.stringify({ jsonrpc: "2.0", ...(notify ? {} : { id: ++seq }), method, params }),
        signal: AbortSignal.timeout(10000),
      });
      console.log(method, r.status);
      assert(r.ok);
      session = r.headers.get("mcp-session-id") || session;
      if (notify) return;
      const raw = await r.text();
      return JSON.parse(
        raw
          .split("\n")
          .find((x) => x.startsWith("data:"))
          ?.slice(5) || raw,
      ).result;
    }
    const init = await rpc("initialize", {
      protocolVersion: "2025-11-25",
      capabilities: {},
      clientInfo: { name: "check", version: "1" },
    });
    console.log("version", init.serverInfo.version);
    await rpc("notifications/initialized", {}, true);
    const { tools } = await rpc("tools/list", {});
    assert.equal(tools.length, 6);
    assert(tools.every((t) => t.name.startsWith("threads_get_")));
    const result = await rpc("tools/call", { name: "threads_get_profile", arguments: {} });
    assert.equal(result.structuredContent.code, "NOT_AUTHORIZED");
    console.log("PASS local /mcp, 6 reads, expected NOT_AUTHORIZED without Threads credentials");
    stop(0);
  } else {
    daemon.stdout.resume();
    stage = "control plane polling";
    let ok = false;
    for (let i = 0; i < 45 && !ended; i++) {
      await delay(1000);
      if (!fs.existsSync(health)) continue;
      try {
        run("tunnel-client", ["health", "--url-file", health, "--require-control-plane-poll", "--json"]);
        ok = true;
        break;
      } catch {}
    }
    if (!ok) throw Error();
    console.log(
      "Threads MCP HTTP ready. healthz OK, readyz OK, control-plane poll OK.",
      live ? "Meta read-only." : "No Meta token.",
      "Ctrl+C to stop.",
    );
    setTimeout(() => stop(0), 12 * 60 * 1000);
  }
} catch (e) {
  console.error("Failed at " + stage + " (" + e.name + ")");
  stop(1);
}
