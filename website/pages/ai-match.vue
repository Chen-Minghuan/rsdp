<script setup lang="ts">
import {
  nextTick, computed, onBeforeUnmount, onMounted, ref, watch
} from 'vue'
import type { DesignerFloorPlanAnalysis, DesignerFloorPlanRoom } from '~/types/floorPlan'
import { FLOOR_PLAN_STATUS_TEXT } from '~/types/floorPlan'
import {
  type AnalyzeRoom, type SchemeItem, type SchemeResult, type AnalyzeResponse, ACCEPT_TYPES,
  MAX_FILE_SIZE, MAX_CAD_FILE_SIZE, ROOM_TYPE_OPTIONS, isPdfFile, isCadFile, mapDesignerRoom,
  furnitureCategoryText, furnitureDimsText, visionBadgeClass, furnitureThumbViewBox,
  furnitureThumbPoints
} from '~/utils/matchDisplay'
import { useFurnitureReview } from '~/composables/useFurnitureReview'

const { post, imageUrl, requestBase } = usePublicApi()
const { isLoggedIn: designerLoggedIn, refreshMe } = useDesignerAuth()
const designerFloorPlanApi = useDesignerFloorPlanApi()
const publicCadFloorPlanApi = usePublicCadFloorPlanApi()
const agentApi = useAgentApi()
const route = useRoute()
const router = useRouter()

const step = ref<'upload' | 'processing' | 'confirm' | 'result'>('upload')
const errorMessage = ref('')
const noticeMessage = ref('')

// ---------- 步骤 1：上传与识别 ----------

const analyzing = ref(false)
const previewUrl = ref('')
const previewIsObjectUrl = ref(false)
/** PDF 无法用 <img> 预览：仅记录标记与文件名，走占位卡，不创建 ObjectURL */
const isPdf = ref(false)
const fileName = ref('')
const rooms = ref<AnalyzeRoom[]>([])
const uploadMode = ref<'image' | 'cad'>('image')
const cadFile = ref<File | null>(null)
const cadReferenceFile = ref<File | null>(null)
const cadSourceName = ref('')
const designerAnalysisId = ref('')
const visitorCadAccessToken = ref('')
const designerAnalysis = ref<DesignerFloorPlanAnalysis | null>(null)
const selectedRoomId = ref<string | null>(null)
const roomsConfirmed = ref(false)
const confirmingRooms = ref(false)
/** 正在创建绑定户型的选品会话（W3 直通按钮 loading） */
const enteringAgent = ref(false)
const cadViewMode = ref<'canonical' | 'reference'>('canonical')
let pollTimer: ReturnType<typeof setTimeout> | null = null

function clearPreview() {
  if (previewUrl.value && previewIsObjectUrl.value) URL.revokeObjectURL(previewUrl.value)
  previewUrl.value = ''
  previewIsObjectUrl.value = false
}

function setLocalPreview(file: File | null) {
  clearPreview()
  if (file && !isPdfFile(file)) {
    previewUrl.value = URL.createObjectURL(file)
    previewIsObjectUrl.value = true
  }
}

function handleFileChange(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = '' // 重置，允许重选同一文件再次触发 change
  if (!file) return
  if (!ACCEPT_TYPES.includes(file.type)) {
    errorMessage.value = '仅支持 JPG / PNG / PDF 格式的户型图'
    return
  }
  if (file.size > MAX_FILE_SIZE) {
    errorMessage.value = '文件大小不能超过 10MB，请压缩后再上传'
    return
  }
  isPdf.value = isPdfFile(file)
  fileName.value = file.name
  setLocalPreview(file)
  if (designerLoggedIn.value) {
    void analyzeDesigner(file, null)
  } else {
    void analyzePublic(file)
  }
}

function handleCadFileChange(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  if (!isCadFile(file)) {
    errorMessage.value = 'CAD 文件仅支持 DWG / DXF 格式'
    return
  }
  if (file.size > MAX_CAD_FILE_SIZE) {
    errorMessage.value = 'CAD 文件大小不能超过 20MB'
    return
  }
  errorMessage.value = ''
  cadFile.value = file
}

function handleCadReferenceChange(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  if (!['image/jpeg', 'image/png'].includes(file.type)) {
    errorMessage.value = '参考图仅支持 JPG / PNG 格式'
    return
  }
  if (file.size > MAX_FILE_SIZE) {
    errorMessage.value = '参考图大小不能超过 10MB'
    return
  }
  errorMessage.value = ''
  cadReferenceFile.value = file
  setLocalPreview(file)
}

async function submitCad() {
  if (!cadFile.value) {
    errorMessage.value = '请先选择 DWG 或 DXF 文件'
    return
  }
  if (designerLoggedIn.value) {
    await analyzeDesigner(cadReferenceFile.value, cadFile.value)
  } else {
    await analyzeVisitorCad(cadReferenceFile.value, cadFile.value)
  }
}

async function analyzePublic(file: File) {
  analyzing.value = true
  errorMessage.value = ''
  noticeMessage.value = ''
  try {
    const form = new FormData()
    form.append('file', file)
    const result = await $fetch<{ code: number, message: string, data: AnalyzeResponse }>(
      `${requestBase}/api/v1/public/ai-match/analyze`,
      { method: 'POST', body: form }
    )
    if (result.code !== 200) throw new Error(result.message || '识别失败')
    rooms.value = result.data.rooms ?? []
    if (!rooms.value.length) {
      errorMessage.value = '未能识别出空间，请换一张更清晰的户型图，或手工输入客厅尺寸'
      // 仍允许手工录入一条客厅
      rooms.value = [{ roomType: 'LIVING', roomName: '客厅', confidence: 'low' }]
    }
    step.value = 'confirm'
  } catch (e) {
    errorMessage.value = (e as { data?: { message?: string } })?.data?.message
      || (e instanceof Error ? e.message : '识别失败，请稍后重试')
  } finally {
    analyzing.value = false
  }
}

async function analyzeDesigner(image: File | null, cad: File | null) {
  analyzing.value = true
  errorMessage.value = ''
  noticeMessage.value = ''
  step.value = 'processing'
  try {
    const created = await designerFloorPlanApi.analyze(image, cad, cadSourceName.value)
    designerAnalysisId.value = created.analysisId
    await pollDesignerAnalysis(created.analysisId, true)
  } catch (e) {
    analyzing.value = false
    step.value = 'upload'
    errorMessage.value = e instanceof Error ? e.message : '提交识别任务失败，请稍后重试'
  }
}

async function analyzeVisitorCad(image: File | null, cad: File) {
  analyzing.value = true
  errorMessage.value = ''
  noticeMessage.value = ''
  step.value = 'processing'
  try {
    const created = await publicCadFloorPlanApi.analyze(image, cad, cadSourceName.value)
    designerAnalysisId.value = created.analysisId
    visitorCadAccessToken.value = created.accessToken
    await pollVisitorCadAnalysis(created.analysisId, created.accessToken, true)
  } catch (error) {
    analyzing.value = false
    step.value = 'upload'
    errorMessage.value = error instanceof Error ? error.message : '提交 CAD 识别任务失败'
  }
}

function applyDesignerAnalysis(detail: DesignerFloorPlanAnalysis) {
  designerAnalysis.value = detail
  designerAnalysisId.value = detail.analysisId
  rooms.value = detail.rooms.map(mapDesignerRoom)
  selectedRoomId.value = rooms.value[0]?.roomId ?? null
  roomsConfirmed.value = detail.status === 'confirmed'
  analyzing.value = false
  clearPreview()
  previewUrl.value = detail.previewUrl || detail.imageUrl || ''
  isPdf.value = false
  fileName.value = detail.sourceName || fileName.value
  cadViewMode.value = 'canonical'
  step.value = 'confirm'
}

async function pollDesignerAnalysis(analysisId: string, scheduleNext: boolean) {
  if (pollTimer) clearTimeout(pollTimer)
  try {
    const detail = await designerFloorPlanApi.getAnalysis(analysisId)
    designerAnalysis.value = detail
    if (detail.status === 'pending' || detail.status === 'analyzing') {
      analyzing.value = true
      step.value = 'processing'
      if (scheduleNext) {
        pollTimer = setTimeout(() => void pollDesignerAnalysis(analysisId, true), 2000)
      }
      return
    }
    if (detail.status === 'failed') {
      analyzing.value = false
      step.value = 'processing'
      errorMessage.value = detail.errorMessage || 'CAD 识别失败，请重试'
      return
    }
    applyDesignerAnalysis(detail)
  } catch (e) {
    analyzing.value = false
    errorMessage.value = e instanceof Error ? e.message : '读取识别状态失败'
    if (scheduleNext && designerLoggedIn.value) {
      analyzing.value = true
      noticeMessage.value = '状态读取暂时失败，正在自动重连…'
      pollTimer = setTimeout(() => void pollDesignerAnalysis(analysisId, true), 3000)
    }
  }
}

async function pollVisitorCadAnalysis(
  analysisId: string,
  accessToken: string,
  scheduleNext: boolean
) {
  if (pollTimer) clearTimeout(pollTimer)
  try {
    const detail = await publicCadFloorPlanApi.getAnalysis(analysisId, accessToken)
    designerAnalysis.value = detail
    if (detail.status === 'pending' || detail.status === 'analyzing') {
      analyzing.value = true
      step.value = 'processing'
      if (scheduleNext) {
        pollTimer = setTimeout(
          () => void pollVisitorCadAnalysis(analysisId, accessToken, true),
          2000
        )
      }
      return
    }
    if (detail.status === 'failed') {
      analyzing.value = false
      step.value = 'processing'
      errorMessage.value = detail.errorMessage || 'CAD 识别失败，请重新提交'
      return
    }
    applyDesignerAnalysis(detail)
  } catch (error) {
    analyzing.value = false
    errorMessage.value = error instanceof Error ? error.message : '读取识别状态失败'
    if (scheduleNext && visitorCadAccessToken.value) {
      analyzing.value = true
      noticeMessage.value = '状态读取暂时失败，正在自动重连…'
      pollTimer = setTimeout(
        () => void pollVisitorCadAnalysis(analysisId, accessToken, true),
        3000
      )
    }
  }
}

async function retryDesignerAnalysis() {
  if (!designerAnalysisId.value) return
  errorMessage.value = ''
  noticeMessage.value = ''
  analyzing.value = true
  try {
    await designerFloorPlanApi.retry(designerAnalysisId.value)
    await pollDesignerAnalysis(designerAnalysisId.value, true)
  } catch (e) {
    analyzing.value = false
    errorMessage.value = e instanceof Error ? e.message : '重新识别失败'
  }
}

async function retryCurrentAnalysis() {
  if (isVisitorCadAnalysis.value) {
    if (!cadFile.value) {
      restart()
      errorMessage.value = '原 CAD 文件已失效，请重新选择文件后识别'
      return
    }
    await analyzeVisitorCad(cadReferenceFile.value, cadFile.value)
    return
  }
  await retryDesignerAnalysis()
}

// ---------- 步骤 2：人工确认尺寸 ----------

/** 目标空间（前期仅客厅：取第一个客厅，无客厅取第一条）。 */
const livingRoom = computed(() =>
  rooms.value.find(r => ['LIVING', 'LIVING_ROOM', 'living_room'].includes(r.roomType)) ?? rooms.value[0]
)

const isVisitorCadAnalysis = computed(() =>
  !!designerAnalysisId.value && !!visitorCadAccessToken.value
)
const isDesignerAnalysis = computed(() =>
  !!designerAnalysisId.value && designerLoggedIn.value && !visitorCadAccessToken.value
)
const spaceReviewOpen = ref(true)
const furnitureReviewOpen = ref(true)
async function selectRoomFromDrawing(id: string) {
  spaceReviewOpen.value = true
  selectedRoomId.value = id
  await nextTick()
  document.getElementById(`room-review-${id}`)?.scrollIntoView({ behavior: 'smooth', block: 'nearest' })
}
const requiresRoomConfirmation = computed(() =>
  isDesignerAnalysis.value || isVisitorCadAnalysis.value
)
const isCadResult = computed(() => designerAnalysis.value?.geometrySource === 'cad_geometry')
const viewerImageUrl = computed(() => {
  const detail = designerAnalysis.value
  if (!detail) return previewUrl.value
  if (cadViewMode.value === 'reference' && detail.referenceImageUrl) return detail.referenceImageUrl
  return detail.previewUrl || detail.imageUrl || ''
})
const viewerBounds = computed(() =>
  designerAnalysis.value?.previewBounds || designerAnalysis.value?.drawingBounds || null
)
const viewerRooms = computed<DesignerFloorPlanRoom[]>(() => rooms.value
  .filter(room => !!room.roomId)
  .map(room => ({
    roomId: room.roomId as string,
    roomType: room.roomType,
    label: room.roomName,
    widthMm: room.widthMm,
    depthMm: room.depthMm,
    areaM2: room.areaM2,
    dimensionText: room.dimensionText,
    dimensionConfidence: room.confidence as 'high' | 'mid' | 'low',
    bbox: room.bbox,
    polygon: room.polygon,
    labelPoint: room.labelPoint
  })))

const confirmWidth = ref<number | null>(null)
const confirmDepth = ref<number | null>(null)

// 识别结果回来后，用识别值初始化编辑框（仅首次）
watch(rooms, (val) => {
  if (!val.length) return
  const living = val.find(r => ['LIVING', 'LIVING_ROOM', 'living_room'].includes(r.roomType)) ?? val[0]
  if (confirmWidth.value == null) confirmWidth.value = living?.widthMm ?? null
  if (confirmDepth.value == null) confirmDepth.value = living?.depthMm ?? null
})

const confirmArea = computed(() =>
  confirmWidth.value && confirmDepth.value
    ? ((confirmWidth.value * confirmDepth.value) / 1e6).toFixed(1)
    : null
)

function removeDesignerRoom(index: number) {
  if (rooms.value.length <= 1) {
    errorMessage.value = '至少保留一个空间'
    return
  }
  const [removed] = rooms.value.splice(index, 1)
  if (removed?.roomId === selectedRoomId.value) {
    selectedRoomId.value = rooms.value[0]?.roomId ?? null
  }
  roomsConfirmed.value = false
}

function markRoomsDirty() {
  if (requiresRoomConfirmation.value) roomsConfirmed.value = false
}

function confirmVisitorRooms() {
  if (!rooms.value.length) {
    errorMessage.value = '至少保留一个空间'
    return
  }
  roomsConfirmed.value = true
  errorMessage.value = ''
  noticeMessage.value = '空间数据已确认，可继续生成搭配方案'
}

/**
 * 进入智能选品（W3 ai-match → Agent 直通）：为已确认户型创建绑定会话并跳转 /agent。
 * 仅设计师链路（isDesignerAnalysis）显示入口；游客 CAD 为匿名凭证，游客模式待 W4。
 */
async function enterAgentSelection() {
  if (enteringAgent.value || !designerAnalysisId.value) return
  enteringAgent.value = true
  errorMessage.value = ''
  try {
    const session = await agentApi.createSession({ floorPlanAnalysisId: designerAnalysisId.value })
    await navigateTo(`/agent?sessionId=${encodeURIComponent(session.sessionId)}`)
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '创建选品会话失败，请稍后重试'
  } finally {
    enteringAgent.value = false
  }
}

async function saveCurrentRooms() {
  if (isVisitorCadAnalysis.value) {
    confirmVisitorRooms()
    return
  }
  await saveDesignerRooms()
}

async function saveDesignerRooms() {
  if (!designerAnalysisId.value) return
  confirmingRooms.value = true
  errorMessage.value = ''
  noticeMessage.value = ''
  try {
    const targetId = livingRoom.value?.roomId
    const detail = await designerFloorPlanApi.confirmRooms(designerAnalysisId.value, {
      rooms: rooms.value.map(room => ({
        roomId: room.roomId,
        roomType: room.roomType,
        label: room.roomName?.trim() || null,
        widthMm: room.roomId === targetId && !isCadResult.value
          ? confirmWidth.value
          : room.widthMm,
        depthMm: room.roomId === targetId && !isCadResult.value
          ? confirmDepth.value
          : room.depthMm,
        bbox: room.bbox
      }))
    })
    applyDesignerAnalysis(detail)
    roomsConfirmed.value = true
    noticeMessage.value = '空间校对结果已保存到设计师账号'
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '保存空间校对失败'
  } finally {
    confirmingRooms.value = false
  }
}

const {
  showSuppressedFurniture, furnitureEnriching, furnitureNameEdits, furnitureImageFailures,
  furnitureCropStyle, furnitureCropUrl, furnitureDisplayName, selectedFurnitureIds, toggleFurniture,
  furnitureValid, furnitureSuppressed, hasVisionResults, furnitureNamedCount, furnitureReviewCount,
  furnitureUnknownCount, furnitureRoomLabel, enrichFurnitureNow
} = useFurnitureReview({
  designerAnalysis, designerAnalysisId, rooms, viewerBounds, visitorCadAccessToken, errorMessage,
  noticeMessage, furnitureReviewOpen, publicCadFloorPlanApi
})

// ---------- 步骤 3：生成方案 ----------

const stylePreference = ref('')
const budgetLimit = ref<number | null>(null)
const generating = ref(false)
const scheme = ref<SchemeResult | null>(null)

const styleOptions = [
  { label: '不限风格', value: '' },
  { label: '现代简约', value: 'MC' },
  { label: '奶油风', value: 'CR' },
  { label: '侘寂风', value: 'WJ' },
  { label: '原木风', value: 'NC' },
  { label: '中古风', value: 'MP' }
]

async function generate() {
  if (requiresRoomConfirmation.value && !roomsConfirmed.value) {
    errorMessage.value = '请先保存空间校对结果，再生成搭配方案'
    return
  }
  generating.value = true
  errorMessage.value = ''
  try {
    const result = await post<SchemeResult>('/api/v1/public/ai-match/scheme', {
      stylePreference: stylePreference.value || undefined,
      budgetLimit: budgetLimit.value ?? undefined,
      widthMm: confirmWidth.value ?? undefined,
      depthMm: confirmDepth.value ?? undefined
    })
    scheme.value = result
    step.value = 'result'
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '生成方案失败，请稍后重试'
  } finally {
    generating.value = false
  }
}

function restart() {
  if (pollTimer) clearTimeout(pollTimer)
  pollTimer = null
  step.value = 'upload'
  scheme.value = null
  rooms.value = []
  clearPreview()
  isPdf.value = false
  fileName.value = ''
  errorMessage.value = ''
  noticeMessage.value = ''
  cadFile.value = null
  cadReferenceFile.value = null
  cadSourceName.value = ''
  designerAnalysisId.value = ''
  visitorCadAccessToken.value = ''
  designerAnalysis.value = null
  selectedRoomId.value = null
  roomsConfirmed.value = false
  // 尺寸/风格/预算一并重置，否则 watch 的「仅首次初始化」守卫会让下一轮沿用旧尺寸
  confirmWidth.value = null
  confirmDepth.value = null
  stylePreference.value = ''
  budgetLimit.value = null
  if (route.query.analysisId) void router.replace('/ai-match')
}

// ---------- 方案结果：心愿单 + 留资摘要 ----------

const { has: wishHas, toggle: wishToggle } = useWishlist()

function toggleSchemeWish(item: SchemeItem) {
  wishToggle({
    rspuId: item.rspuId,
    productName: item.productName || item.categoryPath,
    primaryImageUrl: item.primaryImageUrl,
    retailPrice: item.retailPrice,
    positioningLabel: item.positioningLabel
  })
}

/** 留资 intent：AI 搭配方案摘要（空间 + 风格 + 预算 + 件数）。 */
const schemeLeadIntent = computed(() => {
  const parts: string[] = [livingRoom.value?.roomName || '客厅']
  const styleLabel = styleOptions.find(o => o.value === stylePreference.value)?.label
  if (stylePreference.value && styleLabel) parts.push(`${styleLabel}`)
  if (budgetLimit.value) {
    parts.push(
      budgetLimit.value >= 10000
        ? `预算${Number((budgetLimit.value / 10000).toFixed(1))}万`
        : `预算${budgetLimit.value}元`
    )
  }
  const n = scheme.value?.items.length ?? 0
  if (n) parts.push(`含${n}件商品`)
  return `AI 搭配方案：${parts.join('，')}`
})

onMounted(async () => {
  const user = await refreshMe()
  const analysisId = typeof route.query.analysisId === 'string' ? route.query.analysisId : ''
  if (user && analysisId) {
    designerAnalysisId.value = analysisId
    analyzing.value = true
    step.value = 'processing'
    await pollDesignerAnalysis(analysisId, true)
  }
})

onBeforeUnmount(() => {
  if (pollTimer) clearTimeout(pollTimer)
  clearPreview()
})

useHead({ title: 'AI 户型搭配 — rooom.vip 家居全案' })
</script>

<template>
  <div>
    <SiteHeader />

    <div class="wrap" :class="{ 'review-wrap': step === 'confirm' }">
      <div class="crumb"><a href="/">首页</a> ／ AI 户型搭配</div>
      <div class="cat-head">
        <h1>AI 户型搭配</h1>
      </div>
      <p class="page-desc">上传图片、PDF 或 DWG / DXF 户型图，识别空间并提取 CAD 精确几何尺寸。</p>

      <div v-if="errorMessage" class="error-bar">{{ errorMessage }}</div>
      <div v-if="noticeMessage" class="notice-bar">{{ noticeMessage }}</div>

      <!-- 步骤 1：上传 -->
      <section v-if="step === 'upload'" class="panel upload-panel">
        <div class="upload-tabs" role="tablist" aria-label="户型图上传方式">
          <button type="button" :class="{ active: uploadMode === 'image' }" @click="uploadMode = 'image'">图片 / PDF</button>
          <button type="button" :class="{ active: uploadMode === 'cad' }" @click="uploadMode = 'cad'">精准 CAD</button>
        </div>

        <template v-if="uploadMode === 'image'">
          <label class="upload-box">
            <input type="file" accept="image/jpeg,image/png,application/pdf" hidden @change="handleFileChange">
            <div class="upload-kick">FLOOR PLAN</div>
            <div class="upload-title">点击上传户型图</div>
            <div class="upload-hint">支持 JPG / PNG / PDF，≤10MB（PDF 识别第 1 页）</div>
          </label>
          <img v-if="previewUrl" class="upload-preview" :src="previewUrl" alt="户型图预览">
          <div v-else-if="isPdf" class="pdf-card upload-pdf-card">PDF 户型图 · {{ fileName }}</div>
        </template>

        <template v-else>
          <div class="cad-intro">
            <div class="upload-kick">CAD FLOOR PLAN</div>
            <h2>导入原始 CAD 户型图</h2>
            <p>CAD 用于提取精确空间轮廓与长宽；可同时上传一张效果图，辅助识别空间名称和类型。</p>
            <p v-if="!designerLoggedIn" class="visitor-cad-note">游客可直接使用，任务与预览由 24 小时临时凭证保护；登录设计师后可长期保存到“我的户型”。</p>
          </div>
          <div class="cad-upload-grid">
            <label class="file-pick" :class="{ chosen: cadFile }">
              <input type="file" accept=".dwg,.dxf" hidden @change="handleCadFileChange">
              <b>01 · CAD 图纸（必选）</b>
              <span>{{ cadFile?.name || '选择 DWG / DXF，最大 20MB' }}</span>
            </label>
            <label class="file-pick" :class="{ chosen: cadReferenceFile }">
              <input type="file" accept="image/jpeg,image/png" hidden @change="handleCadReferenceChange">
              <b>02 · 参考图（可选）</b>
              <span>{{ cadReferenceFile?.name || '选择 JPG / PNG，辅助识别房间语义' }}</span>
            </label>
          </div>
          <div class="source-name-row">
            <label for="cad-source-name">户型名称</label>
            <input id="cad-source-name" v-model="cadSourceName" maxlength="128" placeholder="如：陈先生住宅 · 一层">
          </div>
          <img v-if="previewUrl" class="upload-preview" :src="previewUrl" alt="CAD 参考图预览">
          <button type="button" class="btn-a cad-submit" :disabled="!cadFile || analyzing" @click="submitCad">
            {{ analyzing ? '正在提交…' : '开始 CAD 识别' }}
          </button>
        </template>
      </section>

      <!-- 异步分析状态 -->
      <section v-if="step === 'processing'" class="panel processing-panel">
        <div class="processing-mark" :class="{ failed: designerAnalysis?.status === 'failed' }">
          {{ designerAnalysis?.status === 'failed' ? '!' : 'CAD' }}
        </div>
        <div class="upload-kick">ANALYSIS TASK</div>
        <h2>{{ designerAnalysis?.status === 'failed' ? '户型识别未完成' : '正在解析户型数据' }}</h2>
        <p v-if="designerAnalysis?.status !== 'failed'">图纸会在后台完成解析、规范预览和空间识别，通常需要 10～30 秒。</p>
        <p v-if="designerAnalysis">当前状态：{{ FLOOR_PLAN_STATUS_TEXT[designerAnalysis.status] }}</p>
        <div class="btns processing-actions">
          <button v-if="designerAnalysis?.status === 'failed'" type="button" class="btn-a" :disabled="analyzing" @click="retryCurrentAnalysis">
            {{ analyzing ? '正在重试…' : '重新识别' }}
          </button>
          <button type="button" class="btn-b" @click="restart">返回重新上传</button>
        </div>
      </section>

      <!-- 步骤 2：确认识别结果 -->
      <section v-if="step === 'confirm'" class="panel">
        <div class="confirm-head">
          <div>
            <div class="upload-kick">SPACE REVIEW</div>
            <h2 class="panel-title">确认识别结果</h2>
          </div>
          <NuxtLink v-if="isDesignerAnalysis" to="/designer/floor-plans" class="history-link">查看我的户型</NuxtLink>
        </div>
        <div v-if="isCadResult && designerAnalysis?.qualityIssues?.length" class="quality-box">
          <b>图纸质量提示</b>
          <ul>
            <li v-for="issue in designerAnalysis.qualityIssues" :key="`${issue.code}-${issue.message}`">{{ issue.message }}</li>
          </ul>
        </div>
        <div v-if="isCadResult && designerAnalysis?.referenceImageUrl" class="view-switch">
          <button type="button" :class="{ active: cadViewMode === 'canonical' }" @click="cadViewMode = 'canonical'">CAD 规范图</button>
          <button type="button" :class="{ active: cadViewMode === 'reference' }" @click="cadViewMode = 'reference'">原始参考图</button>
        </div>
        <div class="confirm-grid">
          <DesignerFloorPlanViewer
            v-if="isCadResult"
            :image-url="viewerImageUrl"
            :rooms="viewerRooms"
            :bounds="cadViewMode === 'canonical' ? viewerBounds : null"
            :selected-room-id="selectedRoomId"
            :furniture="furnitureValid"
            :selected-furniture-ids="selectedFurnitureIds"
            @select-furniture="toggleFurniture"
            @select-room="selectRoomFromDrawing"
          />
          <img v-else-if="previewUrl" class="confirm-img" :src="previewUrl" alt="户型图">
          <div v-else-if="isPdf" class="confirm-img pdf-card confirm-pdf-card">
            <span class="pdf-card-kick">PDF</span>
            <span class="pdf-card-name">PDF 户型图 · {{ fileName }}</span>
          </div>
          <div class="confirm-data">
            <div class="review-columns" :class="{ 'has-furniture': isCadResult }">
            <section class="space-review">
            <button type="button" class="review-toggle" :aria-expanded="spaceReviewOpen" aria-controls="space-review-content" @click="spaceReviewOpen = !spaceReviewOpen">
              <span>空间确认（{{ rooms.length }} 个空间）</span><span aria-hidden="true">{{ spaceReviewOpen ? '▴' : '▾' }}</span>
            </button>
            <div id="space-review-content" v-show="spaceReviewOpen">
            <div v-if="requiresRoomConfirmation" class="designer-room-list">
              <article
                v-for="(room, i) in rooms"
                :key="room.roomId || i"
                :id="`room-review-${room.roomId}`"
                class="designer-room-card"
                :class="{ selected: room.roomId === selectedRoomId }"
                @click="selectedRoomId = room.roomId || null"
              >
                <div class="room-card-head">
                  <button type="button" class="room-select" :aria-pressed="room.roomId === selectedRoomId" @click.stop="selectedRoomId = room.roomId || null">空间 {{ String(i + 1).padStart(2, '0') }}</button>
                  <button type="button" @click.stop="removeDesignerRoom(i)">删除</button>
                </div>
                <div class="room-form-grid">
                  <label>
                    <span>空间名称</span>
                    <input v-model="room.roomName" maxlength="128" @input="markRoomsDirty">
                  </label>
                  <label>
                    <span>空间类型</span>
                    <select v-model="room.roomType" @change="markRoomsDirty">
                      <option v-for="option in ROOM_TYPE_OPTIONS" :key="option.value" :value="option.value">{{ option.label }}</option>
                    </select>
                  </label>
                </div>
                <div class="room-metrics">
                  <span>{{ room.widthMm && room.depthMm ? `${room.widthMm} × ${room.depthMm} mm` : (room.dimensionText || '暂无长宽数据') }}</span>
                  <span v-if="room.areaM2">{{ Number(room.areaM2).toFixed(2) }} ㎡</span>
                  <span class="room-status" :class="{ 'room-warn': room.confidence === 'low' }">{{ room.confidence === 'low' ? '需人工确认' : (roomsConfirmed ? '已确认' : '待确认') }}</span>
                </div>
              </article>
            </div>
            <div v-else class="room-list">
              <div v-for="(room, i) in rooms" :key="i" class="room-row">
                <span class="room-name">{{ room.roomName || room.roomType }}</span>
                <span class="room-dim">
                  {{ room.widthMm && room.depthMm ? `${room.widthMm}×${room.depthMm}mm` : (room.dimensionText || '未识别到尺寸') }}
                </span>
                <span v-if="room.areaM2" class="room-area">{{ room.areaM2 }}㎡</span>
                <span v-if="room.confidence === 'low'" class="room-warn">需人工确认</span>
              </div>
            </div>
            <div v-if="!isCadResult" class="edit-row">
              <label>客厅开间（mm）</label>
              <input v-model.number="confirmWidth" type="number" min="1" placeholder="如 4200" @input="markRoomsDirty">
            </div>
            <div v-if="!isCadResult" class="edit-row">
              <label>客厅进深（mm）</label>
              <input v-model.number="confirmDepth" type="number" min="1" placeholder="如 3800" @input="markRoomsDirty">
            </div>
            <div v-if="!isCadResult && confirmArea" class="area-line">面积约 <b>{{ confirmArea }}</b> ㎡</div>

            <button v-if="requiresRoomConfirmation" type="button" class="save-rooms" :disabled="confirmingRooms || roomsConfirmed" @click="saveCurrentRooms">
              {{ confirmingRooms ? '正在保存…' : (roomsConfirmed ? (isVisitorCadAnalysis ? '空间数据已确认' : '空间校对已保存') : (isVisitorCadAnalysis ? '确认空间数据' : '保存空间校对')) }}
            </button>

            </div>
            </section>
            <!-- 家具提取（P1：尺寸事实默认可用，AI 命名按需触发） -->
            <div v-if="isCadResult" class="furniture-block">
              <button type="button" class="review-toggle" :aria-expanded="furnitureReviewOpen" aria-controls="furniture-review-content" @click="furnitureReviewOpen = !furnitureReviewOpen">
                <span>家具确认（{{ furnitureValid.length }} 件 · 已选 {{ selectedFurnitureIds.length }}）</span><span aria-hidden="true">{{ furnitureReviewOpen ? '▴' : '▾' }}</span>
              </button>
              <div id="furniture-review-content" v-show="furnitureReviewOpen">
              <div class="fb-head">
                <span class="fb-title">客厅 / 餐厅 / 厨房家具（{{ furnitureValid.length }} 件）</span>
                <button
                  v-if="isVisitorCadAnalysis"
                  type="button"
                  class="fb-enrich"
                  :disabled="furnitureEnriching"
                  @click="enrichFurnitureNow"
                >
                  {{ furnitureEnriching ? 'AI 识别中，约需 1 分钟…' : 'AI 识别 / 重试家具名称' }}
                </button>
                <span v-else-if="!hasVisionResults" class="fb-note">AI 命名在后台进行中，稍后自动刷新…</span>
              </div>
              <p class="fb-note">名称可直接修改，自动保存在当前浏览器；图片为对应位置的 CAD 线稿裁剪。</p>
              <div class="fb-stats">
                点击图中家具或复选框可同步选择 · 已选 {{ selectedFurnitureIds.length }} 件<br>
                已命名 {{ furnitureNamedCount }} · 待确认 {{ furnitureReviewCount }} · 未识别 {{ furnitureUnknownCount }}
              </div>
              <p v-if="!furnitureValid.length" class="fb-note">客厅、餐厅、厨房暂无家具候选，请先校对空间类型与归属。</p>
              <p v-if="cadViewMode === 'reference'" class="fb-note">切换到 CAD 规范图可点击家具轮廓。</p>
              <div class="fb-list">
                <div
                  v-for="item in furnitureValid"
                  :key="item.furnitureId"
                  class="fb-item"
                  :class="{ unknown: item.category === 'UNKNOWN', selected: selectedFurnitureIds.includes(item.furnitureId) }"
                >
                  <input v-model="selectedFurnitureIds" type="checkbox" :value="item.furnitureId" :aria-label="`选择${furnitureRoomLabel(item.roomId)}的${item.semanticLabel || furnitureCategoryText(item.category)}`">
                  <div v-if="furnitureCropUrl && furnitureCropStyle(item) && !furnitureImageFailures[item.furnitureId]" class="fb-crop">
                    <img :src="furnitureCropUrl" :style="furnitureCropStyle(item)!" :alt="`${furnitureDisplayName(item) || furnitureCategoryText(item.category)}的 CAD 线稿`" @error="furnitureImageFailures[item.furnitureId] = true">
                  </div>
                  <svg v-else class="fb-thumb" :viewBox="furnitureThumbViewBox(item)" role="img" aria-label="家具占地轮廓">
                    <polygon :points="furnitureThumbPoints(item)" />
                  </svg>
                  <div class="fb-info">
                    <div class="fb-line1">
                      <span class="fb-cat">{{ furnitureCategoryText(item.category) }}</span>
                      <label class="fb-name-edit">
                        <span class="fb-name-label">名称</span>
                        <input :value="furnitureNameEdits[item.furnitureId] ?? item.semanticLabel ?? ''" maxlength="128" placeholder="填写家具名称" :aria-label="`修改${furnitureRoomLabel(item.roomId)}家具名称`" @input="furnitureNameEdits[item.furnitureId] = ($event.target as HTMLInputElement).value">
                      </label>
                      <span v-if="item.visionConfidence != null" class="fb-vis" :class="visionBadgeClass(item)">
                        视觉 {{ Math.round(item.visionConfidence * 100) }}%
                      </span>
                      <span v-if="(item.duplicateCount ?? 0) > 1 && item.duplicateStatus === 'PRIMARY'" class="fb-dup">×{{ item.duplicateCount }}</span>
                    </div>
                    <div class="fb-line2">{{ furnitureDimsText(item) }} · {{ furnitureRoomLabel(item.roomId) }}</div>
                  </div>
                </div>
              </div>
              <div v-if="furnitureSuppressed.length > 0" class="fb-sup">
                <button type="button" class="fb-sup-toggle" @click="showSuppressedFurniture = !showSuppressedFurniture">
                  已抑制 {{ furnitureSuppressed.length }} 件（重复副本/碎件）{{ showSuppressedFurniture ? '▲ 收起' : '▼ 展开' }}
                </button>
                <template v-if="showSuppressedFurniture">
                  <div v-for="item in furnitureSuppressed" :key="item.furnitureId" class="fb-item dimmed">
                    <svg class="fb-thumb" :viewBox="furnitureThumbViewBox(item)" role="img" aria-label="家具占地轮廓">
                      <polygon :points="furnitureThumbPoints(item)" />
                    </svg>
                    <div class="fb-info">
                      <div class="fb-line1">
                        <span class="fb-cat">{{ item.duplicateStatus === 'DUPLICATE' ? '重复副本' : '已拒绝' }}</span>
                        <span class="fb-label">{{ furnitureCategoryText(item.category) }}</span>
                      </div>
                      <div class="fb-line2">{{ furnitureDimsText(item) }}</div>
                    </div>
                  </div>
                </template>
              </div>
            </div>
            </div>

            </div>
            <div class="edit-row">
              <label>风格偏好</label>
              <select v-model="stylePreference">
                <option v-for="opt in styleOptions" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
              </select>
            </div>
            <div class="edit-row">
              <label>预算上限（元，选填）</label>
              <input v-model.number="budgetLimit" type="number" min="0" placeholder="如 30000">
            </div>

            <div class="btns">
              <button class="btn-a" :disabled="generating || (requiresRoomConfirmation && !roomsConfirmed)" @click="generate">
                {{ generating ? '正在生成搭配方案…' : '生成客厅搭配方案' }}
              </button>
              <button
                v-if="isDesignerAnalysis && roomsConfirmed"
                class="btn-agent"
                :disabled="enteringAgent"
                @click="enterAgentSelection"
              >
                {{ enteringAgent ? '正在创建选品会话…' : '进入智能选品（按房间选）' }}
              </button>
              <button class="btn-b" @click="restart">重新上传</button>
            </div>
            <div v-if="isDesignerAnalysis && roomsConfirmed" class="agent-hint">
              智能选品将绑定本户型的全部空间，AI 按房间逐个帮你挑家具
            </div>
          </div>
        </div>
      </section>

      <!-- 步骤 3：方案结果 + 内嵌留资 -->
      <section v-if="step === 'result' && scheme" class="panel">
        <h2 class="panel-title">你的客厅搭配方案</h2>
        <p v-if="scheme.reasoning" class="reasoning">{{ scheme.reasoning }}</p>
        <div class="scheme-grid">
          <div v-for="item in scheme.items" :key="item.rspuId" class="scheme-card">
            <button
              type="button"
              class="sc-wish"
              :class="{ on: wishHas(item.rspuId) }"
              :aria-pressed="wishHas(item.rspuId)"
              :title="wishHas(item.rspuId) ? '移出心愿单' : '加入心愿单'"
              @click="toggleSchemeWish(item)"
            >
              {{ wishHas(item.rspuId) ? '♥' : '♡' }}
            </button>
            <NuxtLink :to="`/products/${item.rspuId}`" class="scheme-link">
              <img
                v-if="imageUrl(item.primaryImageUrl)"
                :src="imageUrl(item.primaryImageUrl)"
                :alt="item.productName ?? ''"
                loading="lazy"
              >
              <div class="sc-name">{{ item.productName || item.categoryPath }}</div>
              <div class="sc-meta">{{ [item.positioningLabel].filter(Boolean).join(' · ') }}</div>
              <PriceText v-if="item.retailPrice != null" :value="item.retailPrice" />
            </NuxtLink>
          </div>
        </div>
        <div v-if="scheme.totalRetailPrice != null" class="scheme-total">
          参考总价：<PriceText :value="scheme.totalRetailPrice" />
        </div>

        <!-- 方案页内嵌留资（source=ai_match，intent 带方案摘要） -->
        <CtaLead
          title="想要这套方案的完整报价？"
          desc="留下联系方式，设计师将为你复核方案并给出落地报价。"
          btn-text="免费获取方案报价"
          source="ai_match"
          :intent="schemeLeadIntent"
        />
      </section>
    </div>

    <SiteFooter />
  </div>
</template>

<style scoped src="../assets/css/ai-match.css"></style>
