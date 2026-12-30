import { computed, watch, type Ref } from 'vue'
import type { EntrySpec } from '@/types/entryTask'
import type { useExcelImportStore } from './excelImport'

/** 共价只对核价时的尺寸、单位和报价有效。各编辑入口共用此规则，不改已入库行。 */
export function useSharedPrices(
  excel: ReturnType<typeof useExcelImportStore>, specs: Ref<Record<number, EntrySpec>>, locked: Ref<Set<number>>,
) {
  const rows = computed(() => new Map(excel.previewData.map(r => [r.rowIndex, r])))
  const sizes = computed(() => Object.keys(excel.confirmedMapping)
    .filter(h => excel.confirmedMapping[h]?.split(',').some(f => f.trim() === 'dimensions')))
  const prices = computed(() => Object.keys(excel.priceColumnRoles).filter(h => excel.priceColumnRoles[h] === 'factory').sort())

  // 只订阅已确认共价的行，实时撤回，防止修改后紧接着保存仍提交旧确认。
  watch(() => Object.keys(specs.value).map(Number).filter(n => specs.value[n]?.sharedPrice && !locked.value.has(n)),
    (confirmed, _, cleanup) => {
      const current = specs.value
      const stops = confirmed.map(n => watch(() => {
        const row = rows.value.get(n)
        if (!row) return
        const value = (h: string) => excel.getPreviewCellValue(row, h)?.trim()
        return JSON.stringify([current[n]?.unit || '', !!current[n]?.omitQuote,
          sizes.value.map(h => [h, value(h)]), prices.value.filter(value).map(h => [h, value(h)])])
      }, (next, previous) => {
        if (current === specs.value && current[n]?.sharedPrice && !locked.value.has(n) && next && previous)
          current[n].sharedPrice = false
      }, { flush: 'sync' }))
      cleanup(() => stops.forEach(stop => stop()))
    }, { immediate: true })
}
