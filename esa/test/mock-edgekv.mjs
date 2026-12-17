/**
 * 本地 mock 边缘存储（阿里云 ESA EdgeKV）—— 按官方 API 语义实现。
 *
 * 关键语义必须一致，否则本地过了线上炸：
 * - get 不存在的 key 返回 **undefined**（不是 null）
 * - get 支持 { type: 'text' | 'json' }
 * - put 只接受 string / ArrayBuffer / Response，**单值上限 1.8MB**
 * - delete 成功返回 true，不存在返回 false
 * - **没有 list** —— 线上没有，这里也不提供，
 *   免得代码里偷偷用了遍历、部署才发现
 */
export function installMockEdgeKV() {
  const stores = new Map() // namespace -> Map
  const stats = { get: 0, put: 0, delete: 0 }

  class EdgeKV {
    constructor({ namespace }) {
      if (!namespace) throw new Error('namespace 必填')
      this.namespace = namespace
      if (!stores.has(namespace)) stores.set(namespace, new Map())
      this.map = stores.get(namespace)
    }

    async get(key, options) {
      stats.get++
      assertKey(key)
      if (!this.map.has(key)) return undefined
      const raw = this.map.get(key)
      const type = options?.type || 'stream'
      if (type === 'json') return JSON.parse(raw)
      if (type === 'arrayBuffer') return new TextEncoder().encode(raw).buffer
      // text 与 stream 在本 mock 里都按文本返回（后端只用 text）
      return raw
    }

    async put(key, value) {
      stats.put++
      assertKey(key)
      let text
      if (typeof value === 'string') text = value
      else if (value instanceof ArrayBuffer) text = new TextDecoder().decode(value)
      else if (typeof Response !== 'undefined' && value instanceof Response) text = await value.text()
      else throw new Error(`不支持的 value 类型：${typeof value}`)
      if (text.length > 1.8 * 1024 * 1024) throw new Error('单值超过 1.8MB')
      this.map.set(key, text)
      return undefined
    }

    async delete(key) {
      stats.delete++
      assertKey(key)
      return this.map.delete(key)
    }
  }

  globalThis.EdgeKV = EdgeKV
  return {
    EdgeKV,
    stats,
    dump(namespace = 'campuslink') {
      return [...(stores.get(namespace) || new Map()).entries()]
    },
  }
}

function assertKey(key) {
  if (typeof key !== 'string' || !key) throw new Error(`key 非法：${key}`)
  if (key.length > 512) throw new Error(`key 超过 512 字节：${key.slice(0, 40)}…`)
}
