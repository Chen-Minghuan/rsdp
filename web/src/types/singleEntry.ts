export interface Quote {
  id: string
  factory: string | null
  configuration: string | null
  material: string | null
  leadDays: number | null
  moq: number | null
  price: number | null
  locked: boolean
}
export interface Variant {
  id: string
  name: string
  material: string | null
  color: string | null
  size: string | null
  sizeCode: string | null
  unit: string
  source: string | null
  kind: string
  structure: string | null
  direction: string | null
  parameters: string | null
  quotes: Quote[]
  assemblyFactory: string | null
  status?: string
  bundles?: { id: string; factory: string; supply: string | null; parts: { quote: string; quantity: number }[] }[]
  parts: { quote: string; quantity: number }[]
}
export interface Picture {
  id: string
  role: string
  targets: string[]
  primary: boolean
}
export interface Form {
  productName: string | null
  /** 统一编辑只读回显材质原文。复制新品时仅保留材质说明。 */
  description?: string | null
  categoryCode: string | null
  positioningLabel: string | null
  productLevel: string | null
  colorPrimaryName: string | null
  productTypeCode: string | null
  sixDimTags: Record<string, string[]>
  materialTags: string[]
  fabricTags: string[]
  sceneTags: string[]
  warrantyYears: number | null
  variants: Variant[]
  pictures: Picture[]
  protectedFields: string[]
  vectorize: boolean
}
export interface Original {
  target: string | null
  version: string | null
  form: Form | null
  status: string | null
  derived: boolean
}
export interface Task {
  task: string
  revision: number
  original: Original
  factory: string | null
  form: Form
  result?: string
}
export interface Summary {
  token: string
  warnings: string[]
  sizes: string[]
  salePrices: Record<string, number>
}
export interface Advice {
  categoryCode: string
  suggestedStyle?: string
  suggestedType?: string
  colorPrimaryName?: string
  sixDimSuggestions?: Record<string, string[]>
  sixDimCertainty?: Record<string, 'clear' | 'inferred' | 'unknown'>
  sixDimWarning?: string
}
export type Option = { label: string; value: string }
