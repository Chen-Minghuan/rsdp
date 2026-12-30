import type { PreviewDataRow } from '@/types/product'

/** 优先取本行有值的原列。清空后保留编辑位置，避免输入焦点移到另一个同名字段。 */
export function mappedRowHeader(
  mapping: Record<string, string | null | undefined>, row: PreviewDataRow, field: string,
) {
  const headers = Object.keys(mapping).filter(h => mapping[h]?.split(',').some(k => k.trim() === field))
  return headers.find(h => row.rawValues[h]?.trim()) ?? headers[0]
}

// 兜底可映射字段清单：优先使用 preview 响应下发的 standardFields（后端 ExcelAiStandardFields）。
// 同步义务：字段真实出处是后端 ExcelAiImportService 的 AI 映射提示词标准字段列表，
// 新增/删除字段需同步 后端提示词 + ExcelAiStandardFields + 本清单 三处。
export const STANDARD_FIELDS = [
  { label: '（不映射）', value: '' },
  { label: '品类码 (categoryCode)', value: 'categoryCode' },
  { label: '外部编码 (externalCode)', value: 'externalCode' },
  { label: '产品名称 (productName)', value: 'productName' },
  { label: '描述/配置说明 (description)', value: 'description' },
  { label: '风格 (positioningLabel)', value: 'positioningLabel' },
  { label: '主色 (colorPrimaryName)', value: 'colorPrimaryName' },
  { label: '材质说明（保留原文，匹配标准标签）', value: 'materialTags' },
  { label: '场景标签 (sceneTags)', value: 'sceneTags' },
  { label: '产品等级 (productLevel)', value: 'productLevel' },
  { label: '保修年限 (warrantyYears)', value: 'warrantyYears' },
  { label: '参考价格带 (referencePriceBand)', value: 'referencePriceBand' },
  { label: '二级品类 (productTypeCode)', value: 'productTypeCode' },
  { label: '六维标签 (sixDimTags)', value: 'sixDimTags' },
  { label: '关键规格 (keySpecs)', value: 'keySpecs' },
  { label: '主图URL (primaryImageUrl)', value: 'primaryImageUrl' },
  { label: '详情图URLs (detailImageUrls)', value: 'detailImageUrls' },
  { label: '变体显示名称 (variantDisplayName)', value: 'variantDisplayName' },
  { label: '尺寸码 (sizeCode)（仅字典码 S/M/L/SINGLE，尺寸数值请选尺寸文字）', value: 'sizeCode' },
  { label: '颜色码 (colorCode)（仅字典码，颜色名请选主色）', value: 'colorCode' },
  { label: '材质码 (materialCode)（仅字典码 WO/PE/FA，材质名请选材质说明）', value: 'materialCode' },
  { label: '尺寸文字 (dimensions)（W*D*H 数值尺寸选这个）', value: 'dimensions' },
  { label: '数量/件数 (quantity)', value: 'quantity' },
  { label: '交期天数 (leadTimeDays)', value: 'leadTimeDays' }
]

/** 工厂等级展示顺序与名称（S→A→B→C→其他） */
export const FACTORY_LEVEL_ORDER: Record<string, number> = { S: 0, A: 1, B: 2, C: 3 }
export const FACTORY_LEVEL_NAMES: Record<string, string> = { S: 'S级战略厂', A: 'A级核心厂', B: 'B级合作厂', C: 'C级备选厂' }
