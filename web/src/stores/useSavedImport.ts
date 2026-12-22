import { getCurrentScope, onScopeDispose, watch } from 'vue'
import { ApiError, HttpError } from '@/api/client'
import { useUserStore } from './user'

const ttl = 7 * 24 * 60 * 60 * 1000
const delays = [1000, 3000, 8000]

function responseStatus(error: unknown) {
  return error instanceof HttpError ? error.status : error instanceof ApiError ? error.code : 0
}

export function temporarilyUnavailable(error: unknown) {
  const status = responseStatus(error)
  return !status || status === 408 || status === 429 || status >= 500
}

/** Excel 和 PDF 共用续办记录。只重试状态查询，绝不重发导入请求。 */
export function useSavedImport(kind: 'excel' | 'document', reset?: () => void) {
  const user = useUserStore()
  const key = () => `rsdp:${kind}-import:batch:${user.userInfo?.username ?? 'anonymous'}`
  let generation = 0
  let timer: ReturnType<typeof setTimeout> | undefined
  let owner: { key: string; id: string } | undefined

  function cancelRestore() {
    generation++
    clearTimeout(timer)
    timer = undefined
  }

  if (getCurrentScope()) onScopeDispose(cancelRestore)
  if (reset) {
    watch(key, () => reset(), { flush: 'sync' })
  }

  function persistBatch(id: string) {
    cancelRestore()
    owner = { key: key(), id }
    try {
      localStorage.setItem(owner.key, JSON.stringify({ batchId: id, savedAt: Date.now() }))
    } catch {
      // 浏览器禁用存储时仍可在当前页面查看进度。
    }
  }

  function clearPersistedBatch() {
    cancelRestore()
    const current = owner
    owner = undefined
    if (!current || current.key !== key()) return
    try {
      const raw = localStorage.getItem(current.key)
      // 另一标签页可能已开始新批次。
      if (raw && JSON.parse(raw)?.batchId === current.id) localStorage.removeItem(current.key)
    } catch {
      // 存储不可用时不影响正在进行的导入。
    }
  }

  function savedId(storageKey: string) {
    let raw: string | null
    try {
      raw = localStorage.getItem(storageKey)
      if (!raw) return
      const saved = JSON.parse(raw)
      if (typeof saved?.batchId === 'string' && saved.batchId.trim()
          && Number.isFinite(saved.savedAt) && Date.now() - saved.savedAt <= ttl) {
        return saved.batchId as string
      }
    } catch {
      // 无法解析的旧记录不参与恢复。
    }
    try {
      localStorage.removeItem(storageKey)
    } catch {
      // 在受限的浏览器环境中忽略存储异常。
    }
  }

  async function restore<T>(options: {
    idle: () => boolean
    query: (id: string) => Promise<T>
    apply: (result: T, id: string) => void
    warn: (message: string) => void
  }) {
    if (!options.idle()) return
    cancelRestore()
    const version = generation
    const storageKey = key()
    const id = savedId(storageKey)
    if (!id) return
    owner = { key: storageKey, id }
    const active = () => version === generation && storageKey === key()
      && options.idle() && savedId(storageKey) === id

    async function attempt(index: number, batch: string) {
      if (!active()) return
      let result: T
      try {
        result = await options.query(batch)
      } catch (error) {
        if (!active()) return
        const status = responseStatus(error)
        if (status === 404 || status === 410 ||
            (error instanceof ApiError && status === 400 && error.message.startsWith('导入批次不存在'))) {
          clearPersistedBatch()
          return
        }
        if (index < delays.length && temporarilyUnavailable(error)) {
          timer = setTimeout(() => void attempt(index + 1, batch), delays[index])
          return
        }
        options.warn('暂时无法恢复上次导入，已保留批次记录。请稍后刷新查看，请勿重复提交。')
        return
      }
      if (active()) options.apply(result, batch)
    }
    await attempt(0, id)
  }

  return { persistBatch, clearPersistedBatch, cancelRestore, restore }
}
