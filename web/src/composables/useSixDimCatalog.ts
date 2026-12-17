import { computed, ref, watch, type Ref } from 'vue'
import { listAllDicts, listDicts, listProductTypes, listProductTypeProfiles } from '@/api/dict'
import type { DictItem, ProductTypeOption, SixDimTypeProfile } from '@/types/dict'
import { sixDimChoices } from '@/utils/sixDimDictionary'

export const SIX_DIM_KEYS = ['A', 'B', 'C', 'D', 'E', 'F'] as const
const STRUCTURE_KEYS = SIX_DIM_KEYS.filter(key => key !== 'E')
let dictionaries: Promise<Record<string, DictItem[]>> | undefined
const revision = ref(0)

export function invalidateSixDimCatalog() {
  dictionaries = undefined
  revision.value++
}

export function useSixDimDictionaries() {
  const dicts = ref<Record<string, DictItem[]>>({})
  const error = ref('')
  const loading = ref(true)
  watch(revision, async (_value, _old, onCleanup) => {
    let current = true
    onCleanup(() => { current = false })
    error.value = ''
    loading.value = true
    try {
      const result = await loadDictionaries()
      if (current) dicts.value = result
    } catch {
      if (current) error.value = '六维字典加载失败，请重新打开表单'
    } finally {
      if (current) loading.value = false
    }
  }, { immediate: true })
  return { dicts, error, loading }
}

function loadDictionaries() {
  dictionaries ??= Promise.all([
    ...STRUCTURE_KEYS.map(key => listAllDicts(`six_dim_${key}`)),
    listDicts('material'),
    listDicts('fabric')
  ]).then(rows => Object.fromEntries([...STRUCTURE_KEYS, 'material', 'fabric'].map((key, index) =>
    [key, rows[index]]
  ))).catch(error => {
    dictionaries = undefined
    throw error
  })
  return dictionaries
}

export function useSixDimCatalog(category: Ref<string | null | undefined>, type?: Ref<string | null | undefined>) {
  const { dicts, error: dictionaryError, loading: dictionaryLoading } = useSixDimDictionaries()
  const types = ref<ProductTypeOption[]>([])
  const profiles = ref<SixDimTypeProfile[]>([])
  const typesLoading = ref(false)
  const profilesLoading = ref(false)
  const loading = computed(() => dictionaryLoading.value || profilesLoading.value)
  const typeError = ref('')
  const profileError = ref('')
  const error = computed(() => dictionaryError.value || typeError.value || profileError.value)
  watch(category, async (code, _old, onCleanup) => {
    let current = true
    onCleanup(() => { current = false })
    typesLoading.value = !!code
    types.value = []
    typeError.value = ''
    if (!code) return
    try {
      const options = await listProductTypes(code)
      if (current) types.value = options
    } catch {
      if (current) typeError.value = '二级品类加载失败，请重新选择品类'
    } finally {
      if (current) typesLoading.value = false
    }
  }, { immediate: true })

  if (type) watch([category, type], async ([code, selection], _old, onCleanup) => {
    let current = true
    onCleanup(() => { current = false })
    profilesLoading.value = !!code && !!selection
    profiles.value = []
    profileError.value = ''
    if (!code || !selection) return
    try {
      const result = await listProductTypeProfiles(code, selection)
      if (current) profiles.value = result
    } catch {
      if (current) profileError.value = '专属六维词表加载失败，请重新选择二级类型'
    } finally {
      if (current) profilesLoading.value = false
    }
  }, { immediate: true })

  function options(key: string): { label: string; value: string; aliases?: string[] }[] {
    if (!category.value || loading.value || error.value) return []
    if (key === 'E') {
      const materials = dicts.value.material ?? []
      const fabrics = dicts.value.fabric ?? []
      const names = new Set(fabrics.map(item => item.dictName))
      const unresolved = type ? [] : materials.filter(item => names.has(item.dictName))
      return [
        ...materials.map(item => ({ label: `${item.dictName} · 材质`, value: `material:${item.dictCode}`, aliases: item.aliases })),
        ...fabrics.map(item => ({ label: `${item.dictName} · 面料`, value: `fabric:${item.dictCode}`, aliases: item.aliases })),
        ...unresolved.map(item => ({ label: `${item.dictName} · 历史来源待核`, value: item.dictName }))
      ]
    }
    return sixDimChoices(dicts.value[key] ?? [], category.value, key, !!type)
  }

  function scopedOptions(key: string) {
    const choices = options(key)
    if (key === 'E' || !profiles.value.length) return choices
    const scope = new Set(profiles.value.flatMap(profile => profile.dims[key]?.optionCodes ?? []))
    return choices.filter(option => scope.has(option.value))
  }

  return { types, profiles, options, scopedOptions, error, loading, typesLoading, dicts }
}
