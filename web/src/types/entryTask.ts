import type { ExcelAiMappingRequest, PriceColumnInfo } from './product'

export interface EntryPicture {
  role: string
  targets: number[]
  primary: boolean
}

export interface EntrySpec {
  rowAction?: 'restore' | 'join' | 'independent'
  missingModel?: boolean
  name?: string
  finish?: string
  sharedPrice?: boolean
  pendingModel?: boolean
  priceTier?: string
  omitQuote?: boolean
  kind?: 'single' | 'module' | 'bundle'
  components?: EntryComponent[]
  pictures?: Record<string, EntryPicture>
  direction?: string
  structure?: string
  unit?: string
  imageRole: string
  primary: boolean
  shareWith: number[]
}

export interface EntryComponent {
  row: number
  quantity: number
  supply?: string
  version?: string
}

export interface EntryAdvice {
  row: number
  name: string
  kind: 'reference' | 'bundle'
  issue?: string
  parts: Array<{
    task: string
    file: string
    row: number
    quantity: number
    model?: string
    label?: string
    supply?: string
    version?: string
    issue?: string
  }>
}

export type ReviewMode = 'smart' | 'manual'
export interface EntryMediaJob {
  category?: string
  revision?: number
  running?: boolean
  missingFields?: string[]
  unknownDimensions?: string[]
  automaticDimensions?: string[]
  pendingDimensions?: string[]
  ambiguousDimensions?: string[]
  alternatives?: Record<string, string[]>
  canComplete?: boolean
  fieldSaves?: Record<string, { value: string | string[]; mode: 'manual' | 'automatic'; at: string }>
  fieldEdits?: Record<string, { value?: string | string[]; kind: 'edited' | 'cleared'; at: string }>
  mode?: ReviewMode
  saved?: boolean
  automatic?: boolean
  autoNote?: string
  autoPending?: boolean
  historical?: boolean
  suggestionTaskId?: string
  failed?: boolean
  retryable?: boolean
  current?: boolean
  model?: string
  confidence?: string
  color?: string
  fabric?: string[]
  scene?: string[]
  draft: string
  name: string
  taskId: string
  rspuId: string
  imageId: string
  status: import('./task').TaskStatus['status']
  progress: number
  recognize: boolean
  vectorize: boolean
  code: string
  typeName?: string
  typeCode?: string
  style?: string
  styleCode?: string
  tags?: Record<string, string[]>
  inferredDimensions?: string[]
  canAdopt?: boolean
  fillStyle?: boolean
  reviewBlocked?: boolean
  reviewReason?: string
  alreadyRecognized?: boolean
  visionReady?: boolean
  vectorReady?: boolean
  errorMessage?: string
}

export interface BookMatch {
  photosOnly?: boolean
  depthPage?: number
  depthMm?: number
  originalQuoteVerified?: boolean
  candidate: string
  sourceRow: number
  checked: boolean
  pictures: Record<string, EntryPicture>
}

export interface EntryBook {
  task: string
  revision: number
  rows: Record<number, BookMatch>
}

export interface EntryForm {
  reviewMode?: ReviewMode
  book?: EntryBook
  recognize?: boolean
  vectorize?: boolean
  references?: Record<number, EntryComponent>
  revision: number
  settings: ExcelAiMappingRequest
  specifications: Record<number, EntrySpec>
}

export interface EntryDraft {
  id: string
  rows: number[]
  state: 'ready' | 'blocked' | 'failed' | 'done' | 'excluded'
  target?: string
  note?: string
  attempts: number
}

/** 仅使用已入库商品的当前型号、主图和图片指纹。 */
export interface SupplementTarget {
  draft: string
  target: string
  name: string
  code: string
  models: string[]
  imageId: string | null
  hashes: string[]
}

export type SupplementSource = File | { pdfTask: string; page: number; asset: string }
export type SupplementRole = 'style' | 'scene' | 'detail' | 'dimension' | 'factory'

export interface SupplementPhoto {
  key: number
  title: string
  src: string
  original: string
  source: SupplementSource
  hash?: string
  reason: string
  target?: string
  role: SupplementRole
  checked: boolean
  result?: 'saved' | 'duplicate'
  suggestions?: string[]
  wholePage?: boolean
  unidentified?: boolean
  manual?: boolean
  error?: string
}

export interface EntryConflict {
  draft: string
  row: number
  kind: 'source' | 'model'
  state: 'active' | 'recycled' | 'unavailable'
  target?: string
  name?: string
  code?: string
  restore: boolean
}

export interface EntryTask {
  conflicts?: EntryConflict[]
  id: string
  fileName: string
  revision: number
  form: EntryForm
  drafts: EntryDraft[]
  prices: PriceColumnInfo[]
  active?: { token: string; requestId: string }
}

export interface EntryReviewLine {
  variants?: number
  row: number
  model?: string
  dimensions: string[]
  parameters: string[]
  amounts: Record<string, string>
  revisions: Record<string, string>
  imageSources: number[]
}

export interface EntrySummary {
  details?: EntryReviewLine[]
  token: string
  products: number
  references?: number
  rows: number
  factory: string
}

export interface EntryRecord {
  revision: number
  active: boolean
  collection?: string
  unmapped?: boolean
  sheet: number
  first_row: number
  id: string
  name: string
  factory: string
  total: number
  done: number
  remaining: number
}

export interface EntrySupply {
  supply: string
  variant: string
  version: string
  label: string
}

export interface BookTextAdvice {
  status: 'review' | 'none' | 'fallback'
  model: string
  cached: boolean
  reason: string
  matches: { candidate: string; confidence: number; conflicts: string[]; reason: string }[]
}
