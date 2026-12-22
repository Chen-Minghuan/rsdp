import { STANDARD_FIELDS } from '@/utils/excelFields'
import { displayField } from '@/utils/entryDisplay'
import { computed, h, type Ref } from 'vue'
import { storeToRefs } from 'pinia'
import { NSelect, NTag, NSpace, type DataTableColumns } from 'naive-ui'
import { useExcelImportStore } from '@/stores/excelImport'
import type { DictItem } from '@/types/dict'
import type { CategoryMappingItem } from '@/types/product'

interface Options {
  categoryOptions: Ref<DictItem[]>
}

export function useExcelMappingColumns({ categoryOptions }: Options) {
  const {
    mappingResponse,
    confirmedMapping,
    confirmedCategoryMapping,
    defaultFactoryCode,
    categoryMode,
    categoryHint,
    candidateCategoryCodes
  } = storeToRefs(useExcelImportStore())

  const standardFieldOptions = computed(() =>
    mappingResponse.value?.standardFields?.length ? mappingResponse.value.standardFields : STANDARD_FIELDS
  )
  /** 内嵌图片列按表头显示后端预览时统计的图片数。 */
  const imageColumnHintMap = computed(() =>
    new Map((mappingResponse.value?.imageColumnHints ?? []).map(h => [h.header, h.imageCount]))
  )

  /** 原始表头列渲染：含内嵌图片的列带"自动提取"提示标 */
  function renderHeaderWithImageHint(header: string) {
    const count = imageColumnHintMap.value.get(header)
    if (!count) return header
    return h(NSpace, { align: 'center', size: 4, wrap: false }, {
      default: () => [
        h('span', null, header),
        h(NTag, { size: 'tiny', type: 'success', bordered: false, title: '该列内嵌图片在导入时自动按行提取为主图/详情图，无需映射为 URL 字段' },
          { default: () => `已提取 ${count} 张` })
      ]
    })
  }

  const mappingColumns = computed<DataTableColumns<{ header: string; value: string }>>(() => [
    {
      title: 'Excel 原始表头',
      key: 'header',
      render: (row) => renderHeaderWithImageHint(row.header)
    },
    {
      title: '映射到系统字段',
      key: 'value',
      render: (row) => {
        return h(NSelect, {
          value: confirmedMapping.value[row.header] ?? '',
          options: fieldChoices(row.header),
          filterable: true,
          style: 'max-width: 340px;',
          onUpdateValue: (value: string) => {
            confirmedMapping.value[row.header] = value
          }
        })
      }
    },
    {
      title: '样例值',
      key: 'sample',
      render: (row) => {
        const samples = mappingResponse.value?.previewRows
          .map(r => r[row.header])
          .filter(v => !!v)
          .slice(0, 2)
          .join(' / ') ?? ''
        return h('div', { class: 'sample', title: samples }, samples || (imageColumnHintMap.value.has(row.header) ? '内嵌图片无需映射' : '—'))
      }
    }
  ])

  /** 品类归一来源标签文案与颜色 */
  function sourceTagText(source: CategoryMappingItem['source']) {
    switch (source) {
      case 'dict':
        return '字典匹配'
      case 'alias':
        return '别名库'
      case 'ai':
        return 'AI 建议'
      default:
        return '未归一'
    }
  }

  function sourceTagType(source: CategoryMappingItem['source']) {
    switch (source) {
      case 'dict':
        return 'success'
      case 'alias':
        return 'info'
      case 'ai':
        return 'info'
      default:
        return 'warning'
    }
  }

  const categoryMappingColumns = computed<DataTableColumns<CategoryMappingItem>>(() => [
    {
      title: 'Excel 原始品类值',
      key: 'rawValue'
    },
    {
      title: '建议来源',
      key: 'source',
      render: (row) => {
        return h(NTag, { size: 'small', type: sourceTagType(row.source) }, () => sourceTagText(row.source))
      }
    },
    {
      title: '归一到品类码',
      key: 'code',
      render: (row) => {
        return h(NSelect, {
          value: confirmedCategoryMapping.value[row.rawValue] ?? '',
          options: [
            { label: '（不映射）', value: '' },
            ...categoryOptions.value.map(d => ({ label: d.dictName, value: d.dictCode }))
          ],
          style: 'width: 260px;',
          onUpdateValue: (value: string) => {
            confirmedCategoryMapping.value[row.rawValue] = value
          }
        })
      }
    }
  ])

  const mappingRows = computed(() => {
    const source = mappingResponse.value
    if (!source) return []
    const headers = new Set([...source.headers, ...(source.unmappedColumns ?? []).map(c => c.header)])
    return [...headers].filter(h => !source.priceColumns.some(p => p.header === h))
      .map(header => ({ header, value: confirmedMapping.value[header] ?? '' }))
  })
  function fieldChoices(header: string) {
    const choices = standardFieldOptions.value.map(o => ({
      value: o.value, label: o.value ? displayField(o.value, o.label) : imageColumnHintMap.value.has(header) ? '自动提取图片 · 忽略文字' : '忽略此列'
    }))
    const field = confirmedMapping.value[header]
    if (field && !choices.some(o => o.value === field)) choices.push({ value: field, label: displayField(field) })
    return choices
  }
  const mappingHint = computed(() => {
    if (!defaultFactoryCode.value) return '请先选择文件所属工厂'
    if (!categoryMode.value) return '请选择导入方式'
    if (categoryMode.value === 'SINGLE' && !categoryHint.value) return '请选择默认商品品类'
    if (categoryMode.value === 'MIXED' && candidateCategoryCodes.value.length < 2) return '请选择至少两个候选品类'
    return ''
  })

  return { standardFieldOptions, mappingColumns, categoryMappingColumns, mappingRows, mappingHint }
}
