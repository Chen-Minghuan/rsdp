import type { EntryMediaJob } from './entryTask'

export type AiAction = 'adopt' | 'missing' | 'retry' | 'recognize' | 'vector' | 'fill'
export interface ProductAiRow extends Omit<EntryMediaJob, 'draft' | 'imageId' | 'taskId' | 'status'> {
  revision?: number
  taskId?: string
  imageId?: string
  status?: string
  legacy?: boolean
  running?: boolean
  fillType?: boolean
  material?: string[]
  missingFields?: string[]
  adopted?: boolean
  visionTaskId?: string
  fieldSuggestions?: Record<string, string[]>
  fieldSaves?: Record<string, { value: string | string[]; mode: 'manual' | 'automatic'; at: string }>
  fieldEdits?: Record<string, { value?: string | string[]; kind: 'edited' | 'cleared'; at: string }>
  verdicts?: Record<string, AiVerdict>
  retryVision?: boolean
  retryVector?: boolean
  chatEstimate?: number | null
  vectorEstimate?: number | null
}
export interface AiOutcome {
  processed: number
  skipped: { rspuId: string; reason: string }[]
}

export interface AiReportQuery {
  factory?: string
  category?: string
  keyword?: string
  batch?: string
  state: string
  page: number
  size: number
  from?: string
  to?: string
  model?: string
}

export interface AiCounts {
  category?: string
  total: number
  recognized: number
  unrecognized: number
  no_image: number
  running: number
  failed: number
  pending: number
  complete: number
  suggested: number
  adopted: number
  encoded: number
  type: number
  style: number
  material: number
  color: number
  fabric: number
  scene: number
}

export interface AiUsage {
  day: string
  model: string
  operation: string
  source: string
  calls: number
  retries: number
  failed: number
  running: number
  blocked: number
  millis: number | null
  inputs: number | null
  outputs: number | null
  images: number | null
  tokens: number | null
  estimate: number | null
  actual: number | null
  unknown: number
}
export interface AiReport {
  summary: AiCounts
  categories: AiCounts[]
  products: { total: number; rows: string[]; page: number; size: number }
  usage: AiUsage[]
  quality: { category: string; model: string; field: string; suggested: number; adopted: number; automatic: number; edited: number; cleared: number; reviewed: number; correct: number; corrected: number }[]
  dailyBudget: number | null
  today: number | null
}
export type AiVerdict = 'correct' | 'incorrect' | 'corrected'
