import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { readFileSync, writeFileSync } from 'node:fs'
import { join, resolve } from 'node:path'

const wait = ['--wait', '--wait-timeout', '90']

function imageId(stack) {
  const id = stack('images', '-q', 'mcp')
  assert.ok(id)
  return id
}

function elapsed(label, start) {
  const ms = Math.round(performance.now() - start)
  assert.ok(ms <= 30 * 60 * 1000, 'Recovery took longer than 30 minutes')
  console.log('PASS', label, ms, 'ms')
}

function runJar(jar) {
  const script = join(import.meta.dirname, '../../scripts/smoke_stdio.py')
  execFileSync('python3', ['-B', script, resolve(jar), '--read-only-version', '0.8.2'], {
    env: { PATH: process.env.PATH },
    timeout: 60000,
  })
}

export async function checkRollback({ compose, candidate, work, env, jar, rejectOwner, recover }) {
  const saved = imageId(compose)
  const settings = readFileSync(env.HTTP_SETTINGS_FILE)
  // Two local image IDs, same application binary. Only the candidate overrides the owner.
  writeFileSync(
    join(work, 'candidate.yaml'),
    `services:
  mcp:
    build:
      labels:
        test.rollout: candidate
    command: ["--threads.http.subject=wrong-owner"]
`,
  )
  async function failUpdate() {
    // No two Java processes may use the owner's settings at the same time.
    compose('down')
    candidate('up', '-d', '--no-build', '--pull', 'never', ...wait)
    assert.notEqual(imageId(candidate), saved)
    await rejectOwner()
    return performance.now()
  }
  try {
    candidate('build', 'mcp')
    const start = await failUpdate()
    candidate('down')
    compose('up', '-d', '--no-build', '--pull', 'never', ...wait)
    assert.equal(imageId(compose), saved)
    assert.ok(readFileSync(env.HTTP_SETTINGS_FILE).equals(settings), 'settings changed')
    await recover()
    elapsed('image and configuration rollback', start)

    const fallback = await failUpdate()
    candidate('down')
    assert.ok(readFileSync(env.HTTP_SETTINGS_FILE).equals(settings), 'settings changed')
    runJar(jar)
    elapsed('v0.8.2 read-only STDIO fallback', fallback)
  } finally {
    candidate('down', '--rmi', 'local')
  }
}
