import { ref, reactive, computed, watch, type Ref } from 'vue'
import { useMessage, type FormInst, type FormRules } from 'naive-ui'
import { createDict, updateDict, updateDictStatus } from '@/api/dict'
import { invalidateSixDimCatalog } from '@/composables/useSixDimCatalog'
import type { DictItem } from '@/types/dict'

interface Options {
  isSixDim: Ref<boolean>
  sixDimCategory: Ref<string | null>
  loadSummary: () => Promise<void>
  loadItems: (type: string) => Promise<void>
  selectedType: Ref<string>
  message: ReturnType<typeof useMessage>
  isDisabled: (item: DictItem) => boolean
}

export function useDictForm({ isSixDim, sixDimCategory, loadSummary, loadItems, selectedType, message, isDisabled }: Options) {
  // ---------- 新增 / 编辑弹窗 ----------

  const formRef = ref<FormInst | null>(null)
  const showEditModal = ref(false)
  const editingItem = ref<DictItem | null>(null)
  const saving = ref(false)

  const form = reactive({
    dictCode: '',
    dictName: '',
    dictNameEn: '',
    aliases: [] as string[],
    remark: '',
    sortOrder: null as number | null,
    parentCode: null as string | null
  })

  /** 六维新增时自动带出的建议编码（{品类码}-{中文名}），用户手动改过则不覆盖 */
  const autoCode = ref('')

  watch([() => form.dictName, () => form.parentCode], ([name, parent]) => {
    if (editingItem.value || !isSixDim.value) return
    const suggested = parent && name.trim() ? `${parent}-${name.trim()}` : ''
    if (!form.dictCode || form.dictCode === autoCode.value) {
      form.dictCode = suggested
    }
    autoCode.value = suggested
  })

  /** 六维编码遵循 V24 规则 {品类码}-{中文名}；其余类型仅字母数字 */
  const formRules = computed<FormRules>(() => ({
    dictCode: [
      { required: true, message: '请输入字典编码', trigger: ['input', 'blur'] },
      isSixDim.value
        ? { pattern: /^[A-Za-z0-9]{2,8}-\S.{0,55}$/, message: '格式：{品类码}-{中文名}，如 SF-宽厚扶手', trigger: ['input', 'blur'] }
        : { pattern: /^[A-Za-z0-9]+$/, message: '仅支持字母与数字', trigger: ['input', 'blur'] }
    ],
    dictName: [
      { required: true, message: '请输入中文名', trigger: ['input', 'blur'] },
      { max: 64, message: '中文名不超过 64 个字符', trigger: ['input', 'blur'] }
    ],
    ...(isSixDim.value
      ? { parentCode: [{ required: true, message: '请选择所属品类', trigger: ['change', 'blur'] }] }
      : {})
  }))

  function resetForm() {
    form.dictCode = ''
    form.dictName = ''
    form.dictNameEn = ''
    form.aliases = []
    form.remark = ''
    form.sortOrder = null
    form.parentCode = null
    autoCode.value = ''
  }

  function openCreate() {
    editingItem.value = null
    resetForm()
    if (isSixDim.value && sixDimCategory.value) form.parentCode = sixDimCategory.value
    showEditModal.value = true
  }

  function openEdit(row: DictItem) {
    editingItem.value = row
    form.parentCode = row.parentCode ?? null
    form.dictCode = row.dictCode
    form.dictName = row.dictName
    form.dictNameEn = row.dictNameEn ?? ''
    form.aliases = [...(row.aliases ?? [])]
    form.remark = row.remark ?? ''
    form.sortOrder = row.sortOrder ?? null
    showEditModal.value = true
  }

  /** 提交成功后刷新条目表格与左栏条目数 */
  async function refreshAfterSave() {
    invalidateSixDimCatalog()
    await Promise.all([loadSummary(), loadItems(selectedType.value)])
  }

  async function handleSave() {
    try {
      await formRef.value?.validate()
    } catch {
      return
    }
    saving.value = true
    try {
      if (editingItem.value) {
        await updateDict(selectedType.value, editingItem.value.dictCode, {
          dictName: form.dictName.trim(),
          dictNameEn: form.dictNameEn.trim() === (editingItem.value.dictNameEn ?? '') ? undefined : form.dictNameEn.trim(),
          aliases: form.aliases,
          sortOrder: form.sortOrder ?? undefined,
          remark: form.remark !== (editingItem.value.remark ?? '') ? form.remark.trim() : undefined
        })
        message.success('字典项已更新')
      } else {
        await createDict({
          dictType: selectedType.value,
          aliases: form.aliases,
          dictCode: form.dictCode.trim(),
          dictName: form.dictName.trim(),
          dictNameEn: form.dictNameEn.trim() || undefined,
          parentCode: isSixDim.value && form.parentCode ? form.parentCode : undefined,
          remark: form.remark.trim() || undefined
        })
        message.success('字典项已创建')
      }
      showEditModal.value = false
      await refreshAfterSave()
    } catch (e) {
      // 业务错误（如 code=400「字典项已存在」）直接展示后端 message
      message.error(e instanceof Error ? e.message : '保存失败')
    } finally {
      saving.value = false
    }
  }

  // ---------- 启用 / 停用 ----------

  async function handleToggleStatus(row: DictItem) {
    const target = isDisabled(row) ? 'active' : 'disabled'
    try {
      await updateDictStatus(selectedType.value, row.dictCode, target)
      invalidateSixDimCatalog()
      message.success(target === 'active' ? `「${row.dictName}」已启用` : `「${row.dictName}」已停用`)
      await loadItems(selectedType.value)
    } catch (e) {
      message.error(e instanceof Error ? e.message : '操作失败')
    }
  }

  return {
    formRef,
    showEditModal,
    editingItem,
    saving,
    form,
    formRules,
    openCreate,
    openEdit,
    handleSave,
    handleToggleStatus
  }
}
