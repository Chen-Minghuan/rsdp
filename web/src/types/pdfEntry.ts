import type { Form, Summary } from './singleEntry'
export interface Asset {
  id: string
  matrix?: number[]
  hash: string
  width: number
  height: number
}
export interface Hint {
  model: string | null
  name: string | null
  raw: string
  material: string | null
  color: string | null
  size: string | null
  unit: string | null
  image: number | null
}
export interface Page {
  number: number
  bounds?: number[]
  rotation: number
  correction: number
  text: string
  preview: Asset
  thumbnail: Asset
  images: Asset[]
  hints: Hint[]
  sampled: number[][]
  failure: string | null
}
export interface Rect {
  x: number
  y: number
  width: number
  height: number
}
export interface Subject {
  box: Rect
  label: string
  category?: string
  reason?: string
  occlusion?: string
  confidence?: number
}
export interface Frame extends Subject {
  id: string
  source: string
  page: number
  version: number
  picture?: string
  hash?: string
  owner?: number
  detectedBox?: Rect
  changed?: boolean
}
export interface Workspace {
  /** 工作表批次内明确取消默认补图的行与候选。 */
  declinedPhotos?: Record<string, Record<number, string>>
  variantHints?: Record<string, { page: number; index: number; raw: string }>
  references?: Record<number, { page: number; image: number }[]>
  page: number
  skipped: number[]
  handled: number[]
  frames: Frame[]
  active?: number
}
export interface Candidate {
  key: number
  model: string | null
  pages: number[]
  verified: boolean
  excluded: string | null
  form: Form
}
export interface Draft {
  id: string
  joined?: boolean
  item: Candidate
  state: string
  target: string | null
  note: string | null
}
export interface Receipt {
  token: string
  requestId: string
}
export interface Task {
  task: string
  revision: number
  book: { name: string; count: number; pages: Page[]; workspace: Workspace | null }
  drafts: Draft[]
  running: Receipt | null
}
export interface Plan {
  token: string
  lines: (Omit<Summary, 'token'> & { id: string })[]
}
export interface RecordRow {
  task: string
  name: string
  pages: number
  done: number
  total: number
  saved: string
}
