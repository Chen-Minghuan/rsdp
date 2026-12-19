import type { ExcelAiMappingRequest, PriceColumnInfo } from './product'

export interface EntryPicture {
  role: string
  targets: number[]
  primary: boolean
}

export interface EntrySpec {
  kind?: 'single' | 'module' | 'bundle'
  components?: { row: number; quantity: number }[]
  pictures?: Record<string, EntryPicture>
  direction?: string
  structure?: string
  unit?: string
  imageRole: string
  primary: boolean
  shareWith: number[]
}

export interface EntryForm {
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

export interface EntryTask {
  id: string
  fileName: string
  revision: number
  form: EntryForm
  drafts: EntryDraft[]
  prices: PriceColumnInfo[]
  active?: { token: string; requestId: string }
}

export interface EntrySummary {
  token: string
  products: number
  rows: number
  factory: string
}

export interface EntryRecord {
  sheet: number
  first_row: number
  id: string
  name: string
  factory: string
  total: number
  done: number
  remaining: number
}
