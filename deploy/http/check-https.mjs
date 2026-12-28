// Local TLS, local signing keys, no Meta credentials. Run with Node 22+.
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { generateKeyPairSync, sign, X509Certificate } from 'node:crypto'
import { once } from 'node:events'
import {
  chmodSync,
  copyFileSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from 'node:fs'
import { request } from 'node:https'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { setTimeout as sleep } from 'node:timers/promises'
import { checkCatalog, checkMissingCredentials } from './check-catalog.mjs'
import { checkLimits } from './check-limits.mjs'
import { checkRollback } from './check-rollback.mjs'

const [mode, jar, ...extra] = process.argv.slice(2)
if (mode !== undefined && (mode !== '--rollback' || !jar || extra.length)) {
  throw new Error('Usage: node check-https.mjs [--rollback /path/to/previous.jar]')
}
const cwd = import.meta.dirname
const work = mkdtempSync(join(tmpdir(), 'threads-https-'))
const tls = join(work, 'tls')
const host = 'mcp.example.org'
const resource = 'https://' + host + '/mcp'
const metadata = '/.well-known/oauth-protected-resource/mcp'
const version = '2025-11-25'
const sessionIdleTimeoutMs = 4000
// WebMVC sweeps once per idle timeout. Allow two intervals plus scheduling slack.
const idleExpiryWaitMs = 2 * sessionIdleTimeoutMs + 1000
// Docker assigns an ephemeral loopback port for this test.
const env = {
  PATH: process.env.PATH,
  HOME: process.env.HOME,
  HTTPS_PORT: '0',
  HTTP_SETTINGS_FILE: join(work, 'http.properties'),
  TLS_DIR: tls,
  NGINX_CONFIG: join(work, 'nginx.conf'),
}
const project = 'threads-tls-' + work.slice(-6).toLowerCase()
const compose = (...args) => stack(project, ...args)
const candidate = (...args) =>
  stack(project + '-candidate', '-f', join(work, 'candidate.yaml'), ...args)
function stack(name, ...args) {
  return execFileSync(
    'docker',
    [
      'compose',
      '--env-file',
      '/dev/null',
      '-p',
      name,
      '-f',
      'compose.yaml',
      '-f',
      'compose.https.yaml',
      '-f',
      join(work, 'test.yaml'),
      ...args,
    ],
    { cwd, env, encoding: 'utf8', timeout: 180000 },
  ).trim()
}
const pem = join(tls, 'fullchain.pem')
function certificate(label) {
  writeFileSync(
    join(work, 'openssl.cnf'),
    [
      '[req]',
      'distinguished_name=dn',
      'prompt=no',
      'x509_extensions=ext',
      '[dn]',
      'CN=' + label,
      '[ext]',
      'subjectAltName=DNS:' + host + ',IP:127.0.0.1',
    ].join('\n') + '\n',
  )
  const key = join(tls, 'privkey.pem')
  execFileSync(
    'openssl',
    [
      'req',
      '-new',
      '-x509',
      '-nodes',
      '-newkey',
      'rsa:2048',
      '-days',
      '1',
      '-config',
      join(work, 'openssl.cnf'),
      '-keyout',
      key,
      '-out',
      pem,
    ],
    { stdio: 'pipe' },
  )
  // Only short-lived test material under a mode 0700 parent directory.
  chmodSync(key, 0o644)
  return readFileSync(pem)
}

const encode = (value) => Buffer.from(JSON.stringify(value)).toString('base64url')
function fixtures() {
  mkdirSync(tls)
  const ca = certificate('initial')
  for (const name of ['fullchain.pem', 'privkey.pem']) {
    copyFileSync(join(tls, name), join(tls, 'issuer-' + name))
  }
  execFileSync('keytool', [
    '-importcert',
    '-noprompt',
    '-alias',
    'test',
    '-file',
    pem,
    '-storepass',
    'changeit',
    '-keystore',
    join(work, 'test.p12'),
    '-storetype',
    'PKCS12',
  ])
  chmodSync(join(work, 'test.p12'), 0o644)
  writeFileSync(
    join(work, 'test.yaml'),
    `services:
  mcp:
    environment:
      JAVA_TOOL_OPTIONS: "-Djavax.net.ssl.trustStore=/run/test.p12 -Djavax.net.ssl.trustStorePassword=changeit"
    volumes:
      - "${work}/test.p12:/run/test.p12:ro"
`,
  )
  writeFileSync(
    env.HTTP_SETTINGS_FILE,
    readFileSync(join(cwd, 'http.example.properties'), 'utf8').replace(
      'https://issuer.example.org/keys',
      'https://127.0.0.1:9443/keys',
    ) +
      'threads.http.origin=https://allowed.example.org\n' +
      (mode === '--rollback'
        ? ''
        : `spring.ai.mcp.server.streamable-http.session-idle-timeout=${sessionIdleTimeoutMs}ms\n`) +
      'spring.ai.mcp.server.streamable-http.max-sessions=2\n' +
      'spring.ai.mcp.server.streamable-http.keep-alive-interval=1s\n',
  )
  publishKeys(initial)
  // Add a loopback-only JWKS fixture to a temporary copy. Keep the TLS routes unchanged.
  const config = readFileSync(join(cwd, 'nginx.conf'), 'utf8')
  writeFileSync(
    env.NGINX_CONFIG,
    config.replace(
      'http {',
      `http {
    server {
        listen 127.0.0.1:9443 ssl;
        ssl_certificate /run/tls/issuer-fullchain.pem;
        ssl_certificate_key /run/tls/issuer-privkey.pem;
        location = /keys { default_type application/json; alias /run/tls/keys.json; }
    }`,
    ),
  )
  for (const file of [env.NGINX_CONFIG, env.HTTP_SETTINGS_FILE]) chmodSync(file, 0o644)
  return ca
}

function signingKey(kid) {
  const { publicKey, privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 })
  const jwk = { ...publicKey.export({ format: 'jwk' }), kid, alg: 'RS256', use: 'sig' }
  return { jwk, privateKey }
}

const initial = signingKey('initial')
const keyFile = join(tls, 'keys.json')
function publishKeys(...signers) {
  writeFileSync(keyFile, JSON.stringify({ keys: signers.map((signer) => signer.jwk) }))
  chmodSync(keyFile, 0o644)
}

function bearer(signer, overrides = {}) {
  const claims = {
    iss: 'https://issuer.example.org',
    aud: resource,
    sub: 'example-owner',
    scope: 'threads.read',
    exp: Math.floor(Date.now() / 1000) + 600,
    ...overrides,
  }
  const input = encode({ alg: 'RS256', kid: signer.jwk.kid }) + '.' + encode(claims)
  return (
    'Bearer ' +
    input +
    '.' +
    sign('sha256', Buffer.from(input), signer.privateKey).toString('base64url')
  )
}

async function verify(ca) {
  function port(stack) {
    const binding = stack('port', 'mcp', '8443')
    assert.match(binding, /^127\.0\.0\.1:\d+$/)
    return Number(binding.split(':')[1])
  }
  const options = {
    hostname: '127.0.0.1',
    port: port(compose),
    servername: host,
    agent: false,
    ca,
  }
  const auth = { Authorization: bearer(initial), Origin: 'https://allowed.example.org' }
  const accept = 'application/json, text/event-stream'
  function send(method, path, headers = {}, body) {
    return new Promise((resolve, reject) => {
      const req = request(
        {
          ...options,
          method,
          path,
          headers: { Host: host, Accept: accept, 'Content-Type': 'application/json', ...headers },
        },
        resolve,
      )
      req.setTimeout(10000, () => req.destroy(new Error('HTTPS timeout')))
      req.on('error', reject)
      req.end(body && JSON.stringify({ jsonrpc: '2.0', ...body }))
    })
  }
  async function expect(status, ...args) {
    const response = await send(...args)
    assert.equal(
      response.statusCode,
      status,
      args[0] + ' ' + args[1] + ' returned ' + response.statusCode,
    )
    let text = ''
    for await (const chunk of response) text += chunk
    return { headers: response.headers, text }
  }
  async function retry(check) {
    for (let i = 0; ; i++) {
      try {
        return await check()
      } catch (error) {
        if (i >= 30) throw error
        await sleep(250)
      }
    }
  }
  const meta = await retry(() => expect(200, 'GET', metadata))
  assert.equal(JSON.parse(meta.text).resource, resource)
  const challenge = await expect(401, 'GET', '/mcp')
  assert.ok(challenge.headers['www-authenticate'].includes('https://' + host + metadata))
  await expect(404, 'GET', '/other')
  await expect(404, 'GET', '/mcp', { Host: 'other.example.org' })
  await expect(405, 'PUT', '/mcp')
  await expect(405, 'POST', metadata)
  await expect(403, 'GET', '/mcp', { ...auth, Origin: 'https://other.example.org' })
  console.log('PASS trusted TLS, metadata, challenge, host, routes, methods and Origin')

  let session
  const openSession = (status) =>
    expect(status, 'POST', '/mcp', auth, {
      id: 1,
      method: 'initialize',
      params: {
        protocolVersion: version,
        capabilities: {},
        clientInfo: { name: 'BODY_MARKER', version: '1' },
      },
    })
  const ids = new Set()
  async function initialize() {
    const init = await openSession(200)
    const id = init.headers['mcp-session-id']
    assert.ok(id && id !== session?.['Mcp-Session-Id'])
    ids.add(id)
    session = { ...auth, 'Mcp-Session-Id': id, 'MCP-Protocol-Version': version }
    await expect(202, 'POST', '/mcp', session, { method: 'notifications/initialized' })
  }
  const list = { id: 2, method: 'tools/list', params: {} }
  async function rpc(body) {
    const result = await expect(200, 'POST', '/mcp', session, body)
    const data = result.text.split('\n').find((line) => line.startsWith('data:'))
    assert.ok(data)
    return JSON.parse(data.slice(5)).result
  }
  async function catalog() {
    checkCatalog(await rpc(list))
  }
  await initialize()
  await catalog()
  if (mode === '--rollback') {
    const current = signingKey('current')
    return checkRollback({
      compose,
      candidate,
      work,
      env,
      jar,
      async rejectOwner() {
        options.port = port(candidate)
        await retry(() => expect(200, 'GET', metadata))
        await openSession(403)
        // The issuer rotates independently of the application being rolled back.
        publishKeys(current)
      },
      async recover() {
        options.port = port(compose)
        const restored = await retry(() => expect(200, 'GET', metadata))
        assert.equal(JSON.parse(restored.text).resource, resource)
        await expect(401, 'GET', '/mcp')
        await openSession(401)
        auth.Authorization = bearer(current)
        await expect(404, 'POST', '/mcp', { ...session, ...auth }, list)
        await initialize()
        await catalog()
        await checkMissingCredentials(rpc)
      },
    })
  }
  await expect(400, 'POST', '/mcp', { ...session, 'MCP-Protocol-Version': 'invalid' }, list)
  await expect(
    400,
    'POST',
    '/mcp',
    { ...session, 'MCP-Protocol-Version': [version, version] },
    list,
  )
  await expect(200, 'DELETE', '/mcp', session)
  await expect(404, 'POST', '/mcp', session, list)
  await initialize()
  const start = Date.now()
  const stream = await send('GET', '/mcp', { ...session, Accept: 'text/event-stream' })
  assert.equal(stream.statusCode, 200)
  assert.match(stream.headers['content-type'], /^text\/event-stream/)
  const [chunk] = await once(stream, 'data', { signal: AbortSignal.timeout(3500) })
  assert.ok(chunk.length && !stream.complete && Date.now() - start < 4000)
  console.log('PASS first SSE chunk on open stream in', Date.now() - start, 'ms')
  stream.destroy()
  await initialize()
  await sleep(idleExpiryWaitMs)
  await expect(404, 'POST', '/mcp', session, list)
  await initialize()
  await catalog()
  await expect(200, 'DELETE', '/mcp', session)
  console.log('PASS POST, version filtering, GET SSE disconnect, DELETE, idle expiry and reconnect')

  await initialize()
  for (const [claims, status] of [
    [{ iss: 'https://other.example.org' }, 401],
    [{ aud: resource + '/other' }, 401],
    [{ exp: Math.floor(Date.now() / 1000) - 300 }, 401],
    [{ exp: undefined }, 401],
    [{ sub: 'another-owner' }, 403],
    [{ scope: 'other.read' }, 403],
  ]) {
    await expect(
      status,
      'POST',
      '/mcp',
      { ...session, Authorization: bearer(initial, claims) },
      list,
    )
  }
  await checkMissingCredentials(rpc)
  console.log('PASS issuer, audience, expiry, owner and scope')
  console.log('PASS eight read schemas, annotations and safe errors without Meta credentials')

  async function updateKeys(...signers) {
    if (signers.length) publishKeys(...signers)
    else rmSync(keyFile)
    await retry(() => {
      if (!signers.length)
        return compose('exec', '-T', 'proxy', 'test', '!', '-f', '/run/tls/keys.json')
      const mounted = compose('exec', '-T', 'proxy', 'cat', '/run/tls/keys.json')
      assert.equal(mounted, readFileSync(keyFile, 'utf8'))
    })
  }
  const rotated = signingKey('rotated')
  await updateKeys(initial, rotated)
  session.Authorization = bearer(rotated)
  await catalog()
  await updateKeys()
  const next = signingKey('next')
  await expect(401, 'POST', '/mcp', { ...session, Authorization: bearer(next) }, list)
  await updateKeys(next)
  session.Authorization = bearer(next)
  await catalog()
  await expect(401, 'POST', '/mcp', { ...session, Authorization: bearer(initial) }, list)
  await expect(200, 'DELETE', '/mcp', session)
  console.log('PASS signing key rotation, unavailable JWKS, recovery and retired key rejection')

  const renewed = certificate('renewed')
  // Wait for Docker Desktop to propagate both files before signaling the master.
  await retry(() => {
    const mounted = compose('exec', '-T', 'proxy', 'cat', '/run/tls/fullchain.pem')
    assert.equal(
      new X509Certificate(mounted).fingerprint256,
      new X509Certificate(renewed).fingerprint256,
    )
    compose('exec', '-T', 'proxy', 'nginx', '-t')
  })
  // NGINX runs as PID 1 with one worker. Wait until the old worker has exited.
  const workers = () =>
    compose('exec', '-T', 'proxy', 'cat', '/proc/1/task/1/children').split(/\s+/)
  const previous = workers()
  assert.equal(previous.length, 1)
  assert.match(previous[0], /^\d+$/)
  options.ca = renewed
  compose('exec', '-T', 'proxy', 'nginx', '-s', 'reload')
  await retry(() => assert.ok(!workers().includes(previous[0])))
  await retry(async () => {
    const res = await send('GET', metadata)
    const peer = res.socket.getPeerCertificate()
    res.resume()
    assert.equal(res.statusCode, 200)
    assert.equal(peer.fingerprint256, new X509Certificate(renewed).fingerprint256)
  })
  auth.Authorization = bearer(next)
  await initialize()
  await catalog()
  await expect(200, 'DELETE', '/mcp', session)
  console.log('PASS certificate reload on a new TLS connection')
  await sleep(2200)
  await initialize()
  const first = session
  await initialize()
  const second = session
  await openSession(503)
  await expect(200, 'DELETE', '/mcp', first)
  await initialize()
  await catalog()
  await expect(200, 'DELETE', '/mcp', second)
  await expect(200, 'DELETE', '/mcp', session)
  console.log('PASS session exhaustion and recovery')
  await checkLimits({
    options,
    host,
    metadata,
    send,
    expect,
    compose,
    ids,
    token: auth.Authorization,
  })
}

try {
  const ca = fixtures()
  try {
    compose('up', '-d', '--build', '--wait', '--wait-timeout', '90')
    await verify(ca)
  } finally {
    compose('down', '--rmi', 'local')
  }
} finally {
  rmSync(work, { recursive: true, force: true })
}
