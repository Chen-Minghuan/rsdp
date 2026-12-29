import { ref } from 'vue'
import { defineStore } from 'pinia'
import type { ProductSort, SpuStatusTab } from '@/types/product'
import { emptyProductFilters } from '@/utils/productFilters'

/** 仅保留已提交的查询条件，进详情返回时不丢失筛选、页签和分页。 */
export const useProductListQueryStore = defineStore('productListQuery', () => {
  const page = ref(1)
  const size = ref(10)
  const keyword = ref('')
  const imageSearchId = ref<string>()
  const entryBatch = ref<string>()
  const filters = ref(emptyProductFilters())
  const sort = ref<ProductSort>('newest')
  const statusTab = ref<SpuStatusTab>('onSale')

  function clearFilters() {
    filters.value = emptyProductFilters()
    entryBatch.value = undefined
    imageSearchId.value = undefined
  }

  function reset() {
    page.value = 1
    keyword.value = ''
    sort.value = 'newest'
    clearFilters()
  }

  return { page, size, keyword, imageSearchId, entryBatch, filters, sort, statusTab, clearFilters, reset }
})
