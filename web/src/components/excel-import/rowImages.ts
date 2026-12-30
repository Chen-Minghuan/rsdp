import { shallowRef, type ShallowRef } from 'vue'
import { getExcelAiPreviewRowImages } from '@/api/product'
import { useExcelImportStore } from '@/stores/excelImport'
import type { PreviewDataRow, PreviewRowImage } from '@/types/product'

// 清洗、画册列表和图片比对共用工作表内嵌图。重载工作表后原数据和缓存可一起释放。
type RowImages = {
  version: string
  loaded: ShallowRef<PreviewRowImage[] | undefined>
  request?: Promise<PreviewRowImage[]>
}
const cache = new WeakMap<PreviewDataRow[], Map<string, RowImages>>()

function rowCache(batch: string, row: number) {
  const excel = useExcelImportStore()
  const data = excel.previewData
  const entries = cache.get(data) ?? new Map<string, RowImages>()
  cache.set(data, entries)
  const key = batch + ':' + row
  const version = JSON.stringify(excel.rowImageOverrides[row] ?? [])
  const existing = entries.get(key)
  if (existing?.version === version) return existing
  const state: RowImages = { version, loaded: shallowRef() }
  entries.set(key, state)
  return state
}

export function cachedRowImages(batch: string, row: number) {
  return rowCache(batch, row).loaded.value
}

export function getBookRowImages(batch: string, row: number): Promise<PreviewRowImage[]> {
  const state = rowCache(batch, row)
  state.request ??= getExcelAiPreviewRowImages(batch, row).then(images => {
    state.loaded.value = images
    return images
  }, e => {
    state.request = undefined
    state.loaded.value ??= []
    throw e
  })
  return state.request
}
