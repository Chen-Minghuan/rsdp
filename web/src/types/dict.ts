/**
 * 字典项。
 */
export interface DictItem {
  dictCode: string
  dictName: string
  dictNameEn?: string
  parentCode?: string
  sortOrder?: number
  /** 状态（active/disabled），普通查询仅返回启用项 */
  status?: string
  /** 别名列表，用于常见叫法搜索和识别归一 */
  aliases?: string[]
  /** 备注说明；六维字典为视觉判别要点（AI prompt 锚点） */
  remark?: string
}

/**
 * 字典类型条目数汇总。
 */
export interface DictTypeSummary {
  dictType: string
  count: number
}

/**
 * 六维标签单维度定义。
 */
export interface SixDimDimDef {
  /** 维度标签（如 轮廓形态） */
  label: string
  /** 维度说明（取值范围提示） */
  description: string
}

/**
 * 六维标签维度定义（品类 × A-F 维度键，V25 配置化）。
 */
export interface SixDimSchemaData {
  categoryCode: string
  categoryName: string
  dims: Record<string, SixDimDimDef>
}

export interface ProductTypeOption {
  aliases?: string[]
  code: string
  name: string
}

export interface SixDimTypeProfile {
  code: string
  name: string
  dims: Record<string, { description: string; maxSelections?: number; optionCodes: string[] }>
  layoutNote: string
}
