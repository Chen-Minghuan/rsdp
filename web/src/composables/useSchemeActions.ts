import type { Ref } from 'vue'
import { useDialog, useMessage } from 'naive-ui'
import { ref, computed } from 'vue'
import { useRouter } from 'vue-router'
import { setSchemeTemplate, copyFromTemplate, updateSchemeShare } from '@/api/scheme'
import { createOrder } from '@/api/order'
import { listProjects } from '@/api/project'
import type { Scheme } from '@/types/scheme'

interface Options {
  scheme: Ref<Scheme | null>
  schemeId: Ref<string>
  errorMessage: Ref<string>
  signal: AbortSignal
  loadDetail: () => Promise<void>
}

export function useSchemeActions({
  scheme, schemeId, errorMessage, signal, loadDetail
}: Options) {
  const message = useMessage()
  const router = useRouter()
  const dialog = useDialog()

  /** 转订单弹窗。 */
  const showOrderModal = ref(false)
  const orderCreating = ref(false)
  const orderForm = ref({
    receiverName: '',
    receiverPhone: '',
    receiverArea: '',
    receiverAddress: '',
    remark: ''
  })

  function openOrderModal() {
    orderForm.value = { receiverName: '', receiverPhone: '', receiverArea: '', receiverAddress: '', remark: '' }
    showOrderModal.value = true
  }

  async function handleCreateOrder() {
    orderCreating.value = true
    errorMessage.value = ''
    try {
      const result = await createOrder({
        schemeId: schemeId.value,
        receiverName: orderForm.value.receiverName || undefined,
        receiverPhone: orderForm.value.receiverPhone || undefined,
        receiverArea: orderForm.value.receiverArea || undefined,
        receiverAddress: orderForm.value.receiverAddress || undefined,
        remark: orderForm.value.remark || undefined
      })
      showOrderModal.value = false
      message.success(`订单 ${result.orderNo} 已生成`)
      router.push(`/orders/${result.orderId}`)
    } catch (e) {
      message.error(e instanceof Error ? e.message : '生成订单失败')
    } finally {
      orderCreating.value = false
    }
  }

  /** 设为模板弹窗。 */
  const showTemplateModal = ref(false)
  const templateTagsInput = ref<string[]>([])
  const templateSaving = ref(false)

  // ---------- 方案分享弹窗（仿项目分享弹窗：开关即时保存 + 有效期 + 链接复制） ----------
  const showShareModal = ref(false)
  const shareEnabled = ref(false)
  /** 有效期天数（0=永久） */
  const shareExpireDays = ref<number | null>(null)
  const shareSaving = ref(false)

  const shareExpireOptions = [
    { label: '7 天', value: 7 },
    { label: '30 天', value: 30 },
    { label: '90 天', value: 90 },
    { label: '365 天', value: 365 },
    { label: '永久有效', value: 0 }
  ]

  const shareLink = computed(() => `${window.location.origin}/s/schemes/${schemeId.value}`)

  function openShareModal() {
    if (!scheme.value) return
    shareEnabled.value = scheme.value.shareEnabled === true
    shareExpireDays.value = null
    showShareModal.value = true
  }

  async function handleSaveShare() {
    shareSaving.value = true
    try {
      const updated = await updateSchemeShare(schemeId.value, {
        shareEnabled: shareEnabled.value,
        expireDays: shareEnabled.value && shareExpireDays.value ? shareExpireDays.value : null
      })
      if (scheme.value) {
        scheme.value.shareEnabled = updated.shareEnabled
        scheme.value.shareExpireAt = updated.shareExpireAt
      }
      message.success(shareEnabled.value ? '分享已开启' : '分享已关闭')
    } catch (e) {
      message.error(e instanceof Error ? e.message : '保存失败')
    } finally {
      shareSaving.value = false
    }
  }

  async function copyShareLink() {
    try {
      await navigator.clipboard.writeText(shareLink.value)
      message.success('分享链接已复制')
    } catch {
      message.warning('复制失败，请手动复制链接')
    }
  }

  function formatShareExpire(value?: string | null): string {
    if (!value) return '永久有效'
    return `有效期至 ${value.replace('T', ' ').slice(0, 16)}`
  }

  /** 套用模板弹窗。 */
  const showApplyModal = ref(false)
  const projectOptions = ref<{ label: string; value: string }[]>([])
  const projectsLoading = ref(false)
  const applyProjectId = ref<string | null>(null)
  const applySchemeName = ref('')
  const applying = ref(false)

  async function openTemplateModal() {
    templateTagsInput.value = [...(scheme.value?.templateTags ?? [])]
    showTemplateModal.value = true
  }

  async function handleSetTemplate() {
    templateSaving.value = true
    errorMessage.value = ''
    try {
      await setSchemeTemplate(schemeId.value, true, templateTagsInput.value, { signal })
      showTemplateModal.value = false
      message.success('已设为模板')
      loadDetail()
    } catch (e) {
      errorMessage.value = e instanceof Error ? e.message : '设置模板失败'
    } finally {
      templateSaving.value = false
    }
  }

  async function handleUnsetTemplate() {
    errorMessage.value = ''
    try {
      await setSchemeTemplate(schemeId.value, false, undefined, { signal })
      message.success('已取消模板')
      loadDetail()
    } catch (e) {
      errorMessage.value = e instanceof Error ? e.message : '取消模板失败'
    }
  }

  async function openApplyModal() {
    showApplyModal.value = true
    applyProjectId.value = null
    applySchemeName.value = ''
    projectsLoading.value = true
    try {
      const result = await listProjects({ page: 1, size: 100 })
      projectOptions.value = result.rows.map(p => ({ label: p.projectName, value: p.projectId }))
    } catch (e) {
      message.error(e instanceof Error ? e.message : '加载项目列表失败')
    } finally {
      projectsLoading.value = false
    }
  }

  async function handleApplyTemplate() {
    if (!applyProjectId.value) {
      message.warning('请选择目标项目')
      return
    }
    applying.value = true
    errorMessage.value = ''
    try {
      const result = await copyFromTemplate(schemeId.value, {
        projectId: applyProjectId.value,
        schemeName: applySchemeName.value.trim() || undefined
      }, { signal })
      showApplyModal.value = false
      if (result.priceChanges.length > 0 || result.skippedRskuIds.length > 0) {
        const changeLines = result.priceChanges
          .map(c => `· ${c.rspuName || c.rspuId}：¥${c.oldPrice} → ¥${c.newPrice}`)
          .join('\n')
        const skippedLine = result.skippedRskuIds.length > 0
          ? `\n\n以下 ${result.skippedRskuIds.length} 个 SKU 已失效被跳过：\n${result.skippedRskuIds.join('、')}`
          : ''
        dialog.info({
          title: '套用成功，价格有变动',
          content: `以下商品价格已更新为最新价：\n${changeLines}${skippedLine}`,
          positiveText: '查看新方案',
          onPositiveClick: () => router.push(`/schemes/${result.scheme.schemeId}`)
        })
      } else {
        message.success('方案创建成功')
        router.push(`/schemes/${result.scheme.schemeId}`)
      }
    } catch (e) {
      errorMessage.value = e instanceof Error ? e.message : '套用模板失败'
    } finally {
      applying.value = false
    }
  }

  return {
    showOrderModal, orderCreating, orderForm, openOrderModal, handleCreateOrder, showTemplateModal,
    templateTagsInput, templateSaving, showShareModal, shareEnabled, shareExpireDays, shareSaving,
    shareExpireOptions, shareLink, openShareModal, handleSaveShare, copyShareLink, formatShareExpire,
    showApplyModal, projectOptions, projectsLoading, applyProjectId, applySchemeName, applying,
    openTemplateModal, handleSetTemplate, handleUnsetTemplate, openApplyModal, handleApplyTemplate
  }
}
