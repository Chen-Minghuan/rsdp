import type { EntryMediaJob } from './entryTask'

export type AiAction = 'adopt' | 'missing' | 'retry' | 'recognize'
export interface ProductAiRow extends Omit<EntryMediaJob, 'draft' | 'imageId' | 'taskId' | 'status'> {
  revision?: number
  taskId?: string
  imageId?: string
  status?: string
  legacy?: boolean
  running?: boolean
  failed?: boolean
  fillType?: boolean
}
export interface AiOutcome {
  processed: number
  skipped: { rspuId: string; reason: string }[]
}
