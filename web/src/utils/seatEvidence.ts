import type { ProductDetail, ProductUpdateRequest } from '@/types/product'
import { sixDimValues } from './sixDimLabels'

/** “扶手椅”不能自行证明扶手存在。泛称、后背侧翼和兜底词需要对照实物。 */
export function needsArmCheck(side?: string[] | string) {
  const values = sixDimValues(side)
  return values.includes('FS-无扶手') || !values.some(v => v.startsWith('FS-') && v.endsWith('扶手') && v !== 'FS-扶手')
}

/** 只供用户看图后明确确认。其他侧部附件保留，具体扶手形态不在此处批量覆盖。 */
export function armlessDiningCorrection(master: ProductDetail['rspu']): ProductUpdateRequest | undefined {
  if (master.categoryCode !== 'FS' || master.productTypeCode !== 'ARMCHAIR' ||
      !master.updatedAt || !master.productName?.includes('餐椅')) return
  const sides = sixDimValues(master.sixDimTags?.C)
  if (!needsArmCheck(sides) || sides.some(v => v.endsWith('扶手') && !['FS-扶手', 'FS-无扶手'].includes(v))) return
  const keep = sides.filter(v => !['FS-扶手', 'FS-异形/其他', 'FS-无扶手'].includes(v))
  return {
    productTypeCode: 'DINING_CHAIR', sixDimTagChanges: { C: ['FS-无扶手', ...keep] }, expectedUpdatedAt: master.updatedAt
  }
}
