import { computed, nextTick, ref, watch } from 'vue'
import { useExcelImportStore } from '@/stores/excelImport'
import type ExcelCleanReviewView from './ExcelCleanReviewView.vue'

/** 从待复核项返回清洗页时，先解除隐藏目标行的旧筛选，再定位到该款。 */
export function useEntryNavigation() {
  const excel = useExcelImportStore()
  const showOnlyUndetermined = ref(false)
  const showOnlyFailed = ref(false)
  const cleaner = ref<InstanceType<typeof ExcelCleanReviewView>>()
  const settingsPanel = ref<HTMLDetailsElement>()
  const priceSummary = computed(() => {
    const headers = Object.keys(excel.priceColumnRoles).filter(h => excel.priceColumnRoles[h] === 'factory')
    if (headers.length > 1) return '含税出厂价 ' + headers.length + ' 列'
    if (!headers.length) return '未指定含税出厂价'
    return headers[0] === '含税出厂价' ? headers[0] : '含税出厂价（' + headers[0] + '）'
  })
  watch(() => excel.currentStep, step => { if (step === 1) showOnlyFailed.value = false })

  async function editSource(row: number) {
    showOnlyUndetermined.value = false
    showOnlyFailed.value = false
    excel.currentStep = 3
    await nextTick()
    cleaner.value?.locate(row)
  }
  function openSettings() {
    if (!settingsPanel.value) return
    settingsPanel.value.open = true
    settingsPanel.value.scrollIntoView({ block: 'start' })
  }
  return { showOnlyUndetermined, showOnlyFailed, cleaner, settingsPanel, priceSummary, editSource, openSettings }
}
