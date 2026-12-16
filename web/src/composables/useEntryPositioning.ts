import { computed, ref, watch, type Ref } from 'vue'
import type { DictItem } from '@/types/dict'

/** 办公家具可选职级，切换品类时只清除不再适用的定位。 */
export function useEntryPositioning(form: Ref<{ categoryCode: string | null; positioningLabel: string | null }>) {
  const styleOptions = ref<DictItem[]>([])
  const gradeOptions = ref<DictItem[]>([])
  const positioningOptions = computed(() => form.value.categoryCode === 'OF'
    ? [...gradeOptions.value, ...styleOptions.value]
    : styleOptions.value)
  watch(() => form.value.categoryCode, () => {
    const code = form.value.positioningLabel
    if (code && !positioningOptions.value.some(item => item.dictCode === code)) {
      form.value.positioningLabel = null
    }
  })
  return { styleOptions, gradeOptions, positioningOptions }
}
