import { SIX_DIM_KEYS } from '@/composables/useSixDimCatalog'
import type { EntryMediaJob } from '@/types/entryTask'
import type { ProductDetail } from '@/types/product'
import type { ProductAiRow } from '@/types/productAi'
import { reviewChanges, reviewDraft } from './entryReview'
import { sameSixDimValues } from './sixDimLabels'
import { needsArmCheck } from './seatEvidence'

type Options = (key: string) => { label: string; value: string }[]
export interface MediaDraft {
  edits: Record<string, string[]>
  style: boolean
  type?: string
}

export function emptyMediaDraft(): MediaDraft {
  return { edits: {}, style: true }
}

/** 图片、任务、分类任一失效时，只允许重新核对。历史任务和有冲突的建议保留完整编辑入口。 */
export function quickReviewIssue(job: EntryMediaJob, detail: ProductDetail) {
  const cover = detail.images?.find(image => image.primary)
  if (!job.current || !job.visionReady || job.running || job.autoPending || job.reviewBlocked ||
      !job.suggestionTaskId || job.revision == null || !cover || cover.imageId !== job.imageId ||
      cover.contentRevision !== job.revision || detail.rspu.rspuId !== job.rspuId ||
      !detail.rspu.updatedAt || !job.category || job.category !== detail.rspu.categoryCode) {
    return '主图、品类或任务已变化，请刷新后重新核对。'
  }
  if (job.historical) return '这是同一主图的历史建议，请打开完整复核逐项核对。'
  if (job.saved || !job.missingFields || !['有部分建议待复核', '六维部分已填，请人工补齐', '缺少有效建议'].includes(job.reviewReason ?? '')) {
    return (job.reviewReason || '建议有变化') + '，请打开完整复核。'
  }
  return ''
}

export function reviewType(job: EntryMediaJob, detail: ProductDetail) {
  if (detail.rspu.productTypeCode) return detail.rspu.productTypeCode
  if (job.category === 'FS' && job.typeCode === 'ARMCHAIR' &&
    (needsArmCheck(job.tags?.C) || job.inferredDimensions?.includes('C') || job.unknownDimensions?.includes('C'))) return ''
  return job.missingFields?.includes('type') ? job.typeCode || '' : ''
}

/** 仅补服务端允许的空项。不能用类型猜测部件，也不能用兜底词填满缺项。 */
export function mediaPlan(job: EntryMediaJob, detail: ProductDetail, options: Options, input = emptyMediaDraft()) {
  const { edits, style: useStyle, type: chosenType = '' } = input
  const master = detail.rspu
  const draft = reviewDraft(master)
  const type = reviewType(job, detail)
  draft.productTypeCode = type || chosenType
  const fields: string[] = []
  if (!master.productTypeCode && type) fields.push('type')
  const style = job.fillStyle && job.missingFields?.includes('style') && !detail.styleCodes?.length
    && ['', 'TBD', '待识别'].includes(master.positioningLabel || '') ? job.styleCode : undefined
  if (style && useStyle) fields.push('style')
  const axes = SIX_DIM_KEYS.map(key => {
    const saved = draft.tags[key]
    const choices = options(key)
    const item = { key, choices, values: saved, missing: false }
    const automatic = saved.length && job.automaticDimensions?.includes(key)
    if (saved.length && !automatic) return { ...item, source: 'saved' }
    if (!saved.length && job.pendingDimensions && !job.pendingDimensions.includes(key)) {
      return { ...item, source: 'protected' }
    }
    const valid = (code: string) => choices.some(option => option.value === code)
    if (edits[key]) {
      const values = edits[key]
      draft.tags[key] = values
      return { ...item, source: 'edited', values, missing: !values.length || !values.every(valid) }
    }
    if (automatic) return { ...item, source: 'automatic' }
    const suggested = job.tags?.[key] ?? []
    const uncertainSide = key === 'C' && job.category === 'FS' && (suggested.includes('FS-异形/其他')
      || (suggested.length === 1 && suggested[0] === 'FS-扶手')
      || (type === 'ARMCHAIR' && job.inferredDimensions?.includes(key)))
    const allowed = !uncertainSide && !job.unknownDimensions?.includes(key)
      && job.missingFields?.includes(key) && suggested.length > 0 && suggested.every(valid)
    if (!allowed) return { ...item, source: 'empty', missing: true }
    const source = job.ambiguousDimensions?.includes(key) ? 'ambiguous'
      : job.inferredDimensions?.includes(key) ? 'inferred' : 'suggested'
    fields.push(key)
    draft.tags[key] = suggested
    return { ...item, source, values: suggested }
  })
  const changes = reviewChanges(master, draft)
  const patch = style && useStyle ? { ...changes, expectedUpdatedAt: master.updatedAt, styleCodes: [style] } : changes
  const manual = (!type && !!chosenType) || axes.some(axis => axis.source === 'edited')
  return { axes, fields, style, manual, patch, ready: !!draft.productTypeCode && !!patch && !axes.some(a => a.missing) }
}

const adviceLists = ['missingFields', 'pendingDimensions', 'automaticDimensions', 'ambiguousDimensions',
  'unknownDimensions', 'inferredDimensions'] as const

/** 混合人工补选和建议时，提交差异前再比对服务端当前的建议及可补范围。 */
export function sameMediaAdvice(job: EntryMediaJob, current: ProductAiRow | undefined) {
  return !!current && current.current && !current.running && !current.autoPending && !current.reviewBlocked
    && !current.historical && current.rspuId === job.rspuId && current.category === job.category
    && current.imageId === job.imageId && current.revision === job.revision && current.taskId === job.taskId
    && current.suggestionTaskId === job.suggestionTaskId && current.reviewReason === job.reviewReason
    && current.typeCode === job.typeCode && current.styleCode === job.styleCode
    && adviceLists.every(key => sameSixDimValues(current[key] ?? [], job[key] ?? []))
    && !SIX_DIM_KEYS.some(key => current.fieldEdits?.[key]?.at !== job.fieldEdits?.[key]?.at)
    && SIX_DIM_KEYS.every(key => sameSixDimValues(current.tags?.[key] ?? [], job.tags?.[key] ?? []))
}

export function factoryNumberKey(value?: string | null) {
  return (value || '').normalize('NFKC').trim().toUpperCase().replace(/\s+/g, ' ').replace(/ *- */g, '-')
}
