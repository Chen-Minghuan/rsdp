import { computed, onScopeDispose, ref, shallowRef } from 'vue'
import { addSupplementPhoto, listSupplementTargets } from '@/api/entryTask'
import { createSupplementSearch } from '@/api/supplementSearch'
import type { SupplementPhoto, SupplementTarget } from '@/types/entryTask'
import { readVisual, type VisualFeature } from '@/utils/bookVisual'
import { scanImages } from '@/utils/bookVisualMatch'
import { mergeSupplementMatch, relatedSuggestions } from '@/utils/supplementMatch'
import {
  failureText, localPhoto, prepareMatcher, readBook, releasePhoto, uploadBook, type BookQueue, type IncomingPhoto,
} from './supplementSources'

type Matcher = Awaited<ReturnType<typeof prepareMatcher>>
type Input = { photo: IncomingPhoto; feature?: VisualFeature }

export function useSupplementPhotos(batch: string) {
  const photos = ref<SupplementPhoto[]>([])
  const targets = shallowRef(new Map<string, SupplementTarget>())
  const cache = new Map<string, VisualFeature>()
  const features = new Map<number, VisualFeature>()
  const controller = new AbortController()
  const { signal } = controller
  const progress = ref('')
  const warnings = ref<string[]>([])
  const notice = ref('')
  const paused = ref(false)
  const parsing = ref(false)
  const searching = ref(false)
  let search: ReturnType<typeof createSupplementSearch> | undefined
  const books = shallowRef<BookQueue[]>([])
  const busy = computed(() => !!progress.value)
  const editable = computed(() => photos.value.filter(p => !p.result))
  const selected = computed(() => editable.value.filter(p => p.checked && p.target && targets.value.has(p.target)))
  const related = computed(() => busy.value ? new Map<number, string>() : relatedSuggestions(photos.value, features))
  const pendingSearch = computed(() => editable.value.filter(p => !p.target && !p.suggestions && !p.wholePage))
  let serial = 0

  function clear() {
    photos.value.forEach(releasePhoto)
    photos.value = []
    warnings.value = []
    books.value = []
    notice.value = ''
    cache.clear()
    features.clear()
  }
  onScopeDispose(() => { controller.abort(); clear() })

  function remove(photo: SupplementPhoto) {
    if (busy.value || photo.result) return
    releasePhoto(photo)
    features.delete(photo.key)
    photos.value = photos.value.filter(p => p.key !== photo.key)
  }

  function assign(photo: SupplementPhoto, id: string | null) {
    if (busy.value || photo.result === 'saved') return
    photo.manual = true
    photo.result = undefined
    photo.target = id || undefined
    photo.checked = !!id
    photo.reason = id ? '手动配对' : '请指定商品'
    photo.error = undefined
  }

  function update(text: string) {
    if (!signal.aborted) progress.value = text
  }

  function append(input: Input[], matcher: Matcher, seen: Map<string, SupplementPhoto>) {
    let added = 0
    for (const { photo, feature } of input) {
      if (signal.aborted) {
        releasePhoto(photo)
        continue
      }
      const match = matcher({
        feature, hash: photo.hash, model: photo.model,
        filename: 'pdfTask' in photo.source ? undefined : photo.source.name,
      })
      const previous = photo.hash && seen.get(photo.hash)
      if (previous) {
        mergeSupplementMatch(previous, match, photo.wholePage)
        releasePhoto(photo)
        continue
      }
      const manual = photo.wholePage && !match.duplicate
      photos.value.push({
        key: ++serial, src: photo.src, original: photo.original, title: photo.title, source: photo.source,
        hash: photo.hash, wholePage: photo.wholePage, role: 'style', target: manual ? undefined : match.target,
        unidentified: match.unidentified,
        reason: manual ? '整页预览，请手动配对' : match.reason,
        result: match.duplicate ? 'duplicate' : undefined,
        checked: !manual && !match.duplicate && !!match.target && !!match.confident,
      })
      if (feature) features.set(serial, feature)
      if (photo.hash) seen.set(photo.hash, photos.value[photos.value.length - 1])
      added++
    }
    return input.length - added
  }

  async function scan(files: File[], allowPdf: boolean, resume?: BookQueue) {
    if (busy.value || signal.aborted || (!files.length && !resume)) return
    warnings.value = []
    notice.value = ''
    paused.value = false
    update('正在读取本批商品…')
    let repeated = 0
    try {
      const products = await listSupplementTargets(batch, signal)
      if (signal.aborted) return
      targets.value = new Map(products.map(t => [t.target, t]))
      for (const row of editable.value) {
        if (row.target && !targets.value.has(row.target)) {
          row.target = undefined
          row.checked = false
          row.reason = '商品已变化，请重新配对'
        }
      }
      if (!products.length) throw new Error('当前批次没有可补图的商品，请检查商品状态和权限')
      const matcher = await prepareMatcher([...targets.value.values()], cache, signal, update)
      const seen = new Map(photos.value.flatMap(p => p.hash ? [[p.hash, p] as const] : []))
      const isPdf = (file: File) => /\.pdf$/i.test(file.name)
      const images = files.filter(file => !isPdf(file))
      const loaded: Input[] = []
      let done = 0
      await scanImages(images.map((file, index) => ({ file, index })), signal, async ({ file, index }) => {
        try {
          loaded[index] = await localPhoto(file, signal)
        } catch (e) {
          warnings.value.push(file.name + ' · ' + failureText(e))
        }
        update('正在识别图片 ' + ++done + ' / ' + images.length)
      })
      repeated += append(loaded.filter(Boolean), matcher, seen)

      // 画册与图片共用结果清单，重试一页不重算或覆盖已改好的配对。
      for (const file of resume ? [undefined] : files.filter(isPdf)) {
        if (signal.aborted) return
        if (!allowPdf) {
          warnings.value.push('当前账号无画册权限，请联系管理员')
          break
        }
        let queue = resume
        try {
          if (file) queue = await uploadBook(file, update, signal)
          if (!queue) continue
          parsing.value = true
          const failed = await readBook(queue, !!resume, signal, () => paused.value, update, async entries => {
            const input: Input[] = entries.map(photo => ({ photo }))
            await scanImages(input, signal, async item => {
              if (!item.photo.wholePage && !seen.has(item.photo.hash || ''))
                item.feature = await readVisual(item.photo.src, signal)
            })
            repeated += append(input, matcher, seen)
          })
          if (failed.length) warnings.value.push(queue.task.book.name + ' · 第 ' + failed.join('、') + ' 页解析失败')
        } catch (e) {
          warnings.value.push((file?.name || queue?.task.book.name) + ' · ' + failureText(e))
        } finally {
          parsing.value = false
          if (queue && !signal.aborted) {
            const rest = books.value.filter(b => b !== queue)
            books.value = queue.pages.length ? [...rest, queue] : rest
          }
        }
      }
      if (repeated) notice.value = '已合并 ' + repeated + ' 张重复图片'
    } catch (e) {
      if (!signal.aborted) warnings.value.push(failureText(e))
    } finally {
      progress.value = ''
    }
  }

  async function suggest() {
    const rows = pendingSearch.value
    if (busy.value || !rows.length || signal.aborted) return
    notice.value = ''
    searching.value = true
    paused.value = false
    try {
      search ??= createSupplementSearch()
      const ids = [...targets.value.keys()]
      for (const [index, photo] of rows.entries()) {
        if (signal.aborted || paused.value) break
        update('AI 正在查找相似款 ' + (index + 1) + ' / ' + rows.length)
        photo.suggestions = await search(photo, ids, signal)
        photo.reason = photo.suggestions.length ? '点击相似款配对，或手动选择' : '未找到相似款，请手动选择'
      }
    } catch (e) {
      if (!signal.aborted) warnings.value.push('AI 查找中断，已保留前面的结果。' + failureText(e))
    } finally {
      searching.value = false
      progress.value = ''
    }
  }

  async function save() {
    const chosen = selected.value
    if (busy.value || !chosen.length || signal.aborted) return
    notice.value = ''
    let saved = 0, duplicates = 0, failed = 0
    const applied = new Set<string>()
    try {
      // 每张独立确认。局部失败和响应丢失时，重试只发送尚未成功的项。
      for (const [index, row] of chosen.entries()) {
        if (signal.aborted) return
        update('正在保存 ' + (index + 1) + ' / ' + chosen.length)
        const product = targets.value.get(row.target!)!
        row.error = undefined
        try {
          const result = await addSupplementPhoto(batch, product, row.role, row.source, signal)
          row.result = result.duplicate ? 'duplicate' : 'saved'
          row.checked = false
          if (result.duplicate) duplicates++
          else {
            saved++
            applied.add(product.target)
          }
        } catch (e) {
          if (signal.aborted) return
          failed++
          row.error = failureText(e)
          if (e instanceof Error && ('code' in e && e.code === 403 || 'status' in e && [401, 403].includes(Number(e.status)))) break
        }
      }
      notice.value = [
        saved && '已为 ' + applied.size + ' 款商品添加 ' + saved + ' 张图片',
        duplicates && '跳过 ' + duplicates + ' 张已有图片',
        failed && failed + ' 张保存失败，请检查后重试',
      ].filter(Boolean).join('，')
    } finally {
      progress.value = ''
    }
  }
  return {
    photos, targets, related, busy, progress, warnings, notice, books, parsing, paused,
    editable, selected, scan, save, assign, remove, clear, searching, pendingSearch, suggest,
  }
}
