import assert from 'node:assert/strict'
import { execFileSync, spawnSync } from 'node:child_process'
import { request } from 'node:https'
import { setTimeout as sleep } from 'node:timers/promises'

// The caller supplies the isolated Compose project and its ephemeral HTTPS endpoint.
export async function checkLimits({ options, host, metadata, send, expect, compose, ids, token }) {
  await expect(413, 'POST', '/mcp', {}, { id: 5, method: 'x'.repeat(65536) })
  await expect(401, 'GET', '/mcp?test=QUERY_MARKER', { Authorization: 'Bearer HEADER_MARKER' })
  await sleep(2200)

  // Keep eight requests active while waiting for the last byte of their bodies.
  const start = Date.now()
  const pending = Array.from(
    { length: 8 },
    () =>
      new Promise((resolve, reject) => {
        const req = request(
          {
            ...options,
            method: 'POST',
            path: '/mcp',
            headers: { Host: host, 'Content-Length': 2 },
          },
          (res) => {
            res.resume()
            resolve(res.statusCode)
          },
        )
        req.on('error', (error) =>
          error.code === 'ECONNRESET' ? resolve('closed') : reject(error),
        )
        req.setTimeout(8000, () => req.destroy(new Error('body timeout missing')))
        req.write('{')
      }),
  )
  const completed = Promise.all(pending)
  await sleep(500)
  await expect(429, 'GET', metadata)
  for (const result of await completed) assert.ok(result === 408 || result === 'closed')
  assert.ok(Date.now() - start >= 4900 && Date.now() - start < 8000)
  await expect(200, 'GET', metadata)
  console.log('PASS oversized body, active request limit, body timeout and recovery')

  // Sequential requests isolate rate limiting from the concurrent request limit.
  let rejected = 0
  for (let i = 0; i < 80 && rejected < 3; i++) {
    const res = await send('GET', metadata)
    for await (const chunk of res) {
      /* drain */
    }
    if (res.statusCode === 429) rejected++
    else assert.equal(res.statusCode, 200)
  }
  assert.equal(rejected, 3)
  await sleep(2200)
  await expect(200, 'GET', metadata)
  console.log('PASS burst limit and recovery')

  const logs = (service) => compose('logs', '--no-log-prefix', '--no-color', service)
  const proxy = logs('proxy')
  const app = logs('mcp')
  assert.ok(app.length > 0, 'missing application logs')
  for (const marker of ['QUERY_MARKER', 'HEADER_MARKER', 'BODY_MARKER', token.slice(7), ...ids]) {
    assert.ok(!proxy.includes(marker), 'proxy leaked a test marker')
    assert.ok(!app.includes(marker), 'application leaked a test marker')
  }
  const lines = proxy.split('\n').filter((line) => line.startsWith('mcp '))
  assert.ok(lines.some((line) => line.includes('status=503 upstream=503 ')))
  assert.ok(lines.some((line) => line.includes('status=413 upstream=- ')))
  assert.ok(lines.filter((line) => line.includes('status=408 upstream=- ')).length >= 8)
  assert.ok(lines.some((line) => line.includes('conn=REJECTED')))
  assert.ok(lines.filter((line) => line.includes('rate=REJECTED')).length >= 3)
  assert.ok(
    lines.every((line) =>
      /^mcp status=\d{3} upstream=(-|\d{3}) rate=(-|PASSED|REJECTED) conn=(-|PASSED|REJECTED) seconds=\d+\.\d+$/.test(
        line,
      ),
    ),
  )
  checkAlerts(lines)
  console.log('PASS log markers, status counters and single upstream attempt')
}

function checkAlerts(lines) {
  function alerts(input) {
    return execFileSync('awk', ['-f', 'alerts.awk'], {
      cwd: import.meta.dirname,
      input: input.join('\n') + '\n',
      encoding: 'utf8',
    }).trim()
  }
  const empty = spawnSync('awk', ['-f', 'alerts.awk'], {
    cwd: import.meta.dirname,
    input: 'ignored line',
    encoding: 'utf8',
  })
  assert.equal(empty.status, 2)
  assert.equal(empty.stdout.trim(), 'NO_DATA')
  const signals = alerts(lines)
  for (const signal of ['AUTH', 'BODY_SIZE', 'TIMEOUT', 'RATE', 'CONCURRENCY', 'UPSTREAM']) {
    assert.ok(signals.includes(signal + ' '), 'missing alert: ' + signal)
  }
  for (const [pattern, threshold, signal] of [
    ['status=401 ', 5, 'AUTH'],
    ['status=408 ', 3, 'TIMEOUT'],
    ['rate=REJECTED', 3, 'RATE'],
  ]) {
    const line = lines.find((item) => item.includes(pattern))
    assert.ok(line)
    assert.equal(alerts(Array(threshold - 1).fill(line)), '')
    assert.equal(alerts(Array(threshold).fill(line)), signal + ' ' + threshold)
  }
  assert.equal(
    alerts(['mcp status=502 upstream=502 rate=PASSED conn=PASSED seconds=0.010']),
    'GATEWAY 1',
  )
}
