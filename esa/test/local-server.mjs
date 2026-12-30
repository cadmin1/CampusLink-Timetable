/**
 * 本地 HTTP 服务器：把 esa/functions/api.js 的 handler 包成真实 HTTP 服务，用于浏览器端到端检查。
 * 仅用于本地测试（node esa/test/local-server.mjs 8791）。
 */
import http from 'node:http'
import { webcrypto } from 'node:crypto'
if (!globalThis.crypto) globalThis.crypto = webcrypto

const PORT = Number(process.argv[2] || 8791)
const AUTH_SECRET = 'local-test-secret-0123456789abcdef0123456789abcdef'
const ANON_KEY = 'local-anon-key'

const OSS_ENV = {
  AUTH_SECRET,
  ANON_KEY,
  OSS_BUCKET: 'test-bucket',
  OSS_ACCESS_KEY_ID: 'test-ak',
  OSS_ACCESS_KEY_SECRET: 'test-sk',
  OSS_REGION: 'cn-hangzhou',
  OSS_ENDPOINT: 'oss-cn-hangzhou.aliyuncs.com',
}

// 内存 OSS 桩
const objects = new Map()
let etagSeq = 0
const realFetch = globalThis.fetch
globalThis.fetch = async (url, init = {}) => {
  const u = new URL(url)
  const key = decodeURIComponent(u.pathname.replace(/^\//, ''))
  const method = (init.method || 'GET').toUpperCase()
  if (method === 'GET') {
    const obj = objects.get(key)
    if (!obj) return new Response('NoSuchKey', { status: 404 })
    return new Response(obj.body, { status: 200, headers: { etag: obj.etag } })
  }
  if (method === 'PUT') {
    const etag = `"v${++etagSeq}"`
    objects.set(key, { body: new TextDecoder().decode(init.body), etag })
    return new Response(null, { status: 200, headers: { etag } })
  }
  if (method === 'DELETE') { objects.delete(key); return new Response(null, { status: 204 }) }
  return new Response('unsupported', { status: 400 })
}

const mod = await import(new URL('../functions/api.js', import.meta.url).href)
const handler = mod.default
const CTX = { waitUntil: () => {} }

const server = http.createServer(async (req, res) => {
  try {
    const chunks = []
    for await (const c of req) chunks.push(c)
    const body = chunks.length ? Buffer.concat(chunks) : undefined
    const headers = new Headers()
    for (const [k, v] of Object.entries(req.headers)) {
      if (v != null) headers.set(k, Array.isArray(v) ? v.join(', ') : v)
    }
    // 模拟浏览器：没有 apikey 头（/quiz 路径放行），其余请求带上 anon key
    if (!headers.has('apikey') && !req.url.startsWith('/quiz')) headers.set('apikey', ANON_KEY)
    const request = new Request(`http://127.0.0.1:${PORT}${req.url}`, { method: req.method, headers, body })
    const resp = await handler.fetch(request, OSS_ENV, CTX)
    res.statusCode = resp.status
    const setCookies = resp.headers.getSetCookie ? resp.headers.getSetCookie() : []
    resp.headers.forEach((v, k) => { if (k !== 'set-cookie') res.setHeader(k, v) })
    if (setCookies.length) res.setHeader('set-cookie', setCookies)
    const buf = Buffer.from(await resp.arrayBuffer())
    res.end(buf)
  } catch (e) {
    res.statusCode = 500
    res.end('local-server error: ' + (e && e.message))
  }
})
server.listen(PORT, '127.0.0.1', () => console.log('local quiz server on', PORT))
