import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'

const schemas = JSON.parse(
  readFileSync(new URL('../../src/test/resources/read-schemas.json', import.meta.url), 'utf8'),
)

const samples = {
  threads_get_profile: {},
  threads_get_threads: { limit: 1 },
  threads_get_thread: { threadId: '123' },
  threads_get_replies: { threadId: '123' },
  threads_get_conversation: { threadId: '123' },
  threads_get_insights: { target: 'ACCOUNT', metrics: ['views'] },
  threads_search_posts: { query: 'Spring AI' },
  threads_get_mentions: { limit: 1 },
}

export function checkCatalog({ tools, nextCursor }) {
  assert.ok(nextCursor == null, 'Expected one complete catalog')
  assert.deepEqual(tools.map((tool) => tool.name).sort(), Object.keys(samples).sort())
  for (const { name, inputSchema, annotations } of tools) {
    assert.deepEqual(inputSchema, schemas[name], name)
    assert.equal(annotations.readOnlyHint, true, name)
    assert.equal(annotations.destructiveHint, false, name)
    assert.equal(annotations.idempotentHint, true, name)
    assert.equal(annotations.openWorldHint, true, name)
  }
}

// Only run against the temporary Compose project with no Threads credentials.
export async function checkMissingCredentials(rpc) {
  let id = 3
  for (const [name, args] of Object.entries(samples)) {
    const result = await rpc({
      id: id++,
      method: 'tools/call',
      params: { name, arguments: args },
    })
    assert.equal(result.isError, true, name)
    assert.equal(result.structuredContent?.code, 'NOT_AUTHORIZED', name)
    assert.deepEqual(JSON.parse(result.content[0].text), result.structuredContent, name)
  }
}
