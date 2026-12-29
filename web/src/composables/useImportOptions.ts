import type { Ref } from 'vue'
import { ref, computed, watch } from 'vue'
import type { SelectFilter } from 'naive-ui'
import { listDicts } from '@/api/dict'
import { listFactories } from '@/api/factory'
import { useUserStore } from '@/stores/user'
import type { DictItem } from '@/types/dict'
import type { Factory } from '@/types/factory'
import { FACTORY_LEVEL_ORDER, FACTORY_LEVEL_NAMES } from '@/utils/excelFields'

interface Options {
  defaultFactoryCode: Ref<string>
  defaultShippingFrom: Ref<string>
}

export function useImportOptions({
  defaultFactoryCode, defaultShippingFrom
}: Options) {
  const categoryOptions = ref<DictItem[]>([])
  const productLevelOptions = ref<DictItem[]>([])
  const materialOptions = ref<DictItem[]>([])
  const factoryOptions = ref<Factory[]>([])
  const userStore = useUserStore()
  const factoryOnly = computed(() => userStore.hasRole('FACTORY_ADMIN') && !userStore.isPlatformStaff)
  const boundFactories = computed(() => userStore.userInfo?.factoryCodes ?? [])

  watch([factoryOnly, boundFactories, defaultFactoryCode], ([scoped, codes, selected]) => {
    if (!scoped) return
    if (codes.length === 1) defaultFactoryCode.value = codes[0]
    else if (selected && !codes.includes(selected)) defaultFactoryCode.value = ''
  }, { immediate: true })

  const visibleFactories = computed(() => factoryOnly.value
    ? factoryOptions.value.filter(f => boundFactories.value.includes(f.factoryCode))
    : factoryOptions.value)
  const factoryNames = computed(() => new Map(visibleFactories.value.map(f => [f.factoryCode, f.factoryName])))

  /**
   * 工厂选择器选项：按等级分组 + 组内按编码排序；
   * label 含名称/编码，地区作为辅助描述，搜索对三者全文匹配（NSelect filter 默认按 label）。
   */
  const factorySelectOptions = computed(() => {
    const groups = new Map<string, Factory[]>()
    for (const f of visibleFactories.value) {
      const key = f.factoryLevel && FACTORY_LEVEL_ORDER[f.factoryLevel] != null ? f.factoryLevel : 'Z'
      if (!groups.has(key)) groups.set(key, [])
      groups.get(key)!.push(f)
    }
    return [...groups.entries()]
      .sort((a, b) => (FACTORY_LEVEL_ORDER[a[0]] ?? 9) - (FACTORY_LEVEL_ORDER[b[0]] ?? 9))
      .map(([level, factories]) => ({
        type: 'group' as const,
        label: `${FACTORY_LEVEL_NAMES[level] ?? '其他'}（${factories.length}）`,
        key: `group-${level}`,
        children: factories
          .sort((a, b) => a.factoryCode.localeCompare(b.factoryCode))
          .map(f => ({
            label: `${f.factoryName}（${f.factoryCode}）${f.region ? ` · ${f.region}` : ''}`,
            value: f.factoryCode
          }))
      }))
  })

  /** 工厂搜索：对名称/编码/地区全文忽略大小写匹配（分组选项的 label 已含三段信息） */
  const factorySelectFilter: SelectFilter = (pattern, option) => {
    if (!pattern.trim()) return true
    const label = typeof option.label === 'string' ? option.label : ''
    return label.toLowerCase().includes(pattern.trim().toLowerCase())
  }

  // 选定报价归属工厂后，用工厂档案预填发货地等工厂字段（第 4 步仍可修改）
  watch(defaultFactoryCode, (code) => {
    const factory = factoryOptions.value.find(f => f.factoryCode === code)
    if (factory) {
      defaultShippingFrom.value = factory.shippingFrom || factory.region || ''
    }
  })

  /** 商品品类下拉选项（全量有效字典：AI 可选范围受限，人工修改可选全部品类） */
  const categorySelectOptions = computed(() =>
    categoryOptions.value.map(d => ({ label: d.dictName, value: d.dictCode }))
  )
  async function loadCategoryDicts() {
    try {
      categoryOptions.value = await listDicts('category')
    } catch (e) {
      console.error('加载品类字典失败', e)
    }
  }

  async function loadProductLevelDicts() {
    try {
      productLevelOptions.value = await listDicts('factory_level')
    } catch (e) {
      console.error('加载产品等级字典失败', e)
    }
  }

  async function loadMaterialDicts() {
    try {
      materialOptions.value = await listDicts('material')
    } catch (e) {
      console.error('加载材质字典失败', e)
    }
  }

  async function loadFactories() {
    try {
      factoryOptions.value = await listFactories()
    } catch (e) {
      console.error('加载工厂列表失败', e)
    }
  }

  return {
    categoryOptions, productLevelOptions, materialOptions, factoryOnly, factorySelectOptions, factoryNames,
    factorySelectFilter, categorySelectOptions, loadCategoryDicts, loadProductLevelDicts,
    loadMaterialDicts, loadFactories
  }
}
