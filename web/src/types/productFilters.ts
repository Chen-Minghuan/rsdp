import type { SIX_DIM_KEYS } from '@/composables/useSixDimCatalog'

export type DimensionKey = typeof SIX_DIM_KEYS[number]
export type FilterOption = { label: string; value: string; aliases?: string[] }
export type FilterChoices = Record<'category' | 'level' | 'style' | 'scene' | 'material', FilterOption[]>

export interface ProductFilters {
  categoryCode: string | null
  productLevel: string | null
  styleCode: string | null
  sceneCode: string | null
  materialTag: string | null
  supplierCode: string
  rspuCode: string
  priceMin: number | null
  priceMax: number | null
  hasPrimaryImage: string | null
  aiStatus: string | null
  pendingClassification: boolean
  sourceChannel: string | null
  createdRange: [number, number] | null
  productTypeCode: string | null
  dims: Record<DimensionKey, string[]>
  sixDimMatch: 'all' | 'any'
}
