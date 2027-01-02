// Ephemeral issuer for this test only. No signing key is persisted.
import { generateKeyPairSync, sign } from 'node:crypto'
import { writeFileSync } from 'node:fs'

const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 })
const key = { ...publicKey.export({ format: 'jwk' }), kid: 'fixture', alg: 'RS256', use: 'sig' }
writeFileSync('jwks.json', JSON.stringify({ keys: [key] }))
const encode = value => Buffer.from(JSON.stringify(value)).toString('base64url')
const iat = Math.floor(Date.now() / 1000)
const claims = { iat, exp: iat + 1800, iss: 'https://issuer.example.org',
  sub: 'example-owner', aud: 'https://mcp.example.org/mcp', scope: 'threads.read' }
for (const [name, override] of Object.entries({
  valid: {}, owner: { sub: 'other' }, scope: { scope: 'other' }, audience: { aud: 'other' }
})) {
  const data = encode({ kid: key.kid, alg: key.alg }) + '.' + encode({ ...claims, ...override })
  writeFileSync(name, data + '.' + sign('sha256', Buffer.from(data), privateKey).toString('base64url'))
}
