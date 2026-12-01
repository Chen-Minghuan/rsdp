export interface OfficeReviewBatch {
  id: string
  batchId: string
  workspaceId: string
  actorName: string
  createdAt: string
  total: number
  pending: number
  accepted: number
  declined: number
  superseded: number
}

export type OfficeReviewState = 'PENDING' | 'ACCEPTED' | 'DECLINED' | 'SUPERSEDED'

export interface OfficeReviewItem {
  id: string
  product: {
    id: string
    revision: number
    name: string
    categoryCode: string
    factoryCode: string
    factoryModel: string
    variants: {
      id: string
      name: string
      dimensions: { w: number, d: number, h: number | null, unit: 'mm' }
      sizeText: string | null
      color: string | null
      material: string | null
    }[]
    images: { id: string, mediaType: string }[]
  }
  state: OfficeReviewState
  reviewerId: string | null
  reviewedAt: string | null
  reason: string | null
  rspuId: string | null
  linkedRspuId: string | null
  managed: boolean
}

export interface OfficeReviewMatch {
  rspuId: string
  code: string | null
  name: string | null
  categoryCode: string
  deleted: boolean
}

export interface OfficeReviewDecision {
  action: 'CREATE' | 'UPDATE' | 'LINK' | 'DECLINE'
  productLevel?: string
  retailPrice?: number
  existingRspuId?: string
  reason?: string
}
