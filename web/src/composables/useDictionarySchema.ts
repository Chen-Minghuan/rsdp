import type { Ref } from 'vue'
import { NButton, type DataTableColumns, useMessage } from 'naive-ui'
import { ref, reactive, computed, h } from 'vue'
import { listSixDimSchemas, updateSixDimSchemaDim } from '@/api/dict'
import { refreshSixDimSchema } from '@/utils/sixDimLabels'
import type { SixDimSchemaData } from '@/types/dict'

interface Options {
  allSchemas: Ref<SixDimSchemaData[]>
  loadSeq: Ref<number>
  canEditDict: Ref<boolean>
  itemsLoading: Ref<boolean>
  keyword: Ref<string>
}

export function useDictionarySchema({
  allSchemas, loadSeq, canEditDict, itemsLoading, keyword
}: Options) {
  const message = useMessage()

  interface SixDimSchemaRow {
    categoryCode: string
    categoryName: string
    dimKey: string
    label: string
    description: string
  }

  const schemaRows = ref<SixDimSchemaRow[]>([])

  const filteredSchemaRows = computed(() => {
    const kw = keyword.value.trim().toLowerCase()
    if (!kw) return schemaRows.value
    return schemaRows.value.filter(
      (r) =>
        r.categoryCode.toLowerCase().includes(kw) ||
        r.categoryName.toLowerCase().includes(kw) ||
        r.dimKey.toLowerCase().includes(kw) ||
        r.label.toLowerCase().includes(kw) ||
        r.description.toLowerCase().includes(kw)
    )
  })

  async function loadSchemas() {
    const seq = ++loadSeq.value
    itemsLoading.value = true
    try {
      const list = await listSixDimSchemas()
      if (seq === loadSeq.value) {
        allSchemas.value = list
        schemaRows.value = list.flatMap((s) =>
          Object.entries(s.dims).map(([dimKey, def]) => ({
            categoryCode: s.categoryCode,
            categoryName: s.categoryName,
            dimKey,
            label: def.label,
            description: def.description
          }))
        )
      }
    } catch (e) {
      if (seq === loadSeq.value) {
        schemaRows.value = []
        message.error(e instanceof Error ? e.message : '加载六维维度定义失败')
      }
    } finally {
      if (seq === loadSeq.value) itemsLoading.value = false
    }
  }

  // ---------- 维度定义编辑弹窗 ----------

  const showSchemaModal = ref(false)
  const editingSchemaRow = ref<SixDimSchemaRow | null>(null)
  const schemaSaving = ref(false)
  const schemaForm = reactive({ label: '', description: '' })

  function openSchemaEdit(row: SixDimSchemaRow) {
    editingSchemaRow.value = row
    schemaForm.label = row.label
    schemaForm.description = row.description
    showSchemaModal.value = true
  }

  async function handleSchemaSave() {
    if (!editingSchemaRow.value) return
    if (!schemaForm.label.trim()) {
      message.warning('请输入维度标签')
      return
    }
    schemaSaving.value = true
    const { categoryCode, dimKey } = editingSchemaRow.value
    try {
      const updated = await updateSixDimSchemaDim(categoryCode, dimKey, {
        label: schemaForm.label.trim(),
        description: schemaForm.description.trim()
      })
      // 同步前端六维缓存，详情/筛选/录入页展示即时生效
      refreshSixDimSchema(updated)
      message.success(`「${categoryCode} · ${dimKey}」维度定义已更新`)
      showSchemaModal.value = false
      await loadSchemas()
    } catch (e) {
      message.error(e instanceof Error ? e.message : '保存失败')
    } finally {
      schemaSaving.value = false
    }
  }

  const schemaColumns = computed<DataTableColumns<SixDimSchemaRow>>(() => {
    const cols: DataTableColumns<SixDimSchemaRow> = [
      { title: '品类', key: 'categoryName', width: 130, render: (row) => `${row.categoryName}（${row.categoryCode}）` },
      { title: '维度', key: 'dimKey', width: 70 },
      { title: '维度标签', key: 'label', width: 160 },
      { title: '维度说明（AI prompt 与前端展示）', key: 'description', minWidth: 260 }
    ]
    if (canEditDict.value) {
      cols.push({
        title: '操作',
        key: 'actions',
        width: 90,
        render: (row) => h(NButton, { size: 'small', quaternary: true, onClick: () => openSchemaEdit(row) }, () => '编辑')
      })
    }
    return cols
  })

  return {
    filteredSchemaRows, loadSchemas, showSchemaModal, editingSchemaRow, schemaSaving, schemaForm,
    handleSchemaSave, schemaColumns
  }
}
