<script setup lang="ts">
import {
  NAlert, NButton, NCard, NEmpty, NInput, NInputNumber, NModal, NSelect, NSpace, NStep, NSteps, NTag,
  type UploadFileInfo, useDialog, useMessage
} from 'naive-ui'
import {
  computed, onMounted, onUnmounted, ref, toRaw, watch
} from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  analyzeFloorPlan, confirmManualFloorPlanLayout, confirmFloorPlanRooms, createManualFloorPlan,
  getFloorPlanAnalysis, saveManualFloorPlanFurniture, saveManualFloorPlanLayout
} from '@/api/floorPlan'
import { listDicts } from '@/api/dict'
import { listProjects } from '@/api/project'
import { useRequestAbort } from '@/composables/useRequestAbort'
import { useFloorPlanScene } from '@/composables/useFloorPlanScene'
import { meanMmPerPx } from '@/types/floorPlan'
import type {
  CalibSegment, DimensionConfidence, EditableRoom, FloorPlanAnalysisResponse, FloorPlanAnalysisStatus,
  FloorPlanDrawingBounds, FloorPlanQualityIssue, FloorPlanRoom, FloorPlanInputMode,
  FloorPlanScaleCandidate, FloorPlanScaleSuggestion, ManualFloorPlanLayout, RoomBBox,
  SofaWallDirection
} from '@/types/floorPlan'
import { SCENE_CAPABILITY_STATUS_TEXT } from '@/types/floorPlanScene'
import { furnitureAnchorMm, furnitureKey, isFurnitureOutOfScene, mmPointToNormalized, sceneCandidateReasonText } from '@/utils/floorPlanScene'
import type { DictItem } from '@/types/dict'
import { useFloorPlanPlacement } from '@/composables/useFloorPlanPlacement'
import { useFloorPlanScheme } from '@/composables/useFloorPlanScheme'
import FloorPlanResultStep from '@/components/floorplan/FloorPlanResultStep.vue'
import FloorPlanSchemeStep from '@/components/floorplan/FloorPlanSchemeStep.vue'
import FloorPlanSourceStep from '@/components/floorplan/FloorPlanSourceStep.vue'
import axios from 'axios'
import PageContainer from '@/components/PageContainer.vue'
import StatusPill from '@/components/StatusPill.vue'
import FloorPlanEditor from '@/components/floorplan/FloorPlanEditor.vue'
import SceneRevisionBar from '@/components/floorplan/SceneRevisionBar.vue'
import FurniturePanel from '@/components/floorplan/FurniturePanel.vue'
import ManualLayoutEditor from '@/components/floorplan/ManualLayoutEditor.vue'

const router = useRouter()
const route = useRoute()
const signal = useRequestAbort()
const message = useMessage()
const dialog = useDialog()

const MAX_FILE_SIZE_BYTES = 10 * 1024 * 1024
/** CAD 文件（DWG/DXF）大小上限：图纸矢量数据较大，放宽到 20MB。 */
const MAX_CAD_FILE_SIZE_BYTES = 20 * 1024 * 1024
const ALLOWED_FILE_TYPES = ['image/jpeg', 'image/png', 'application/pdf']
const POLL_INTERVAL_MS = 2000

const CONFIDENCE_LABELS: Record<DimensionConfidence, string> = { high: '高', mid: '中', low: '低' }
const DIMENSION_SOURCE_LABELS: Record<string, string> = {
  ocr_text: '图上标注',
  scale_calc: '比例尺换算',
  ai_estimate: 'AI 估算',
  manual: '人工校正',
  user_calib: '人工标定',
  cad_geometry: 'CAD 几何'
}

const currentStep = ref(1)
const errorMessage = ref('')
const entryMode = ref<'upload' | 'manual'>('upload')

/** 只读查看模式（?readonly=1，历史页「查看图纸」进入）：步骤 2 全部编辑交互隐藏，仅保留查看。 */
const readonlyMode = computed(() => route.query.readonly === '1' || route.query.readonly === 'true')

// ---------- 归属项目 / 户型名称 ----------
/** 项目下拉数据源（当前用户可见项目，取前 100 条）。 */
const projectOptions = ref<Array<{ label: string; value: string }>>([])
/** 步骤 1 上传表单选中的归属项目（可选；支持 ?projectId=PRJ-xxx 预填）。 */
const uploadProjectId = ref<string | null>(null)
/** 步骤 1 上传表单填写的户型名称（sourceName，可选）。 */
const sourceName = ref('')
const DEFAULT_MANUAL_VIEW_WIDTH_MM = 18000
const DEFAULT_MANUAL_VIEW_HEIGHT_MM = 12000
const manualGridMm = ref(50)
/** 当前分析批次已归属的项目（详情接口返回；空表示未归属，确认时可补挂）。 */
const analysisProjectId = ref<string | null>(null)
const analysisProjectName = ref<string | null>(null)
/** 步骤 2 确认时一并提交的项目（未归属记录补挂用；默认沿用已归属项目）。 */
const confirmProjectId = ref<string | null>(null)

// ---------- 步骤 1：上传 ----------
const fileList = ref<UploadFileInfo[]>([])
/** CAD 文件上传位（可选；image+cad 同传 = CAD 出精确数据、图片做底图）。 */
const cadFileList = ref<UploadFileInfo[]>([])
const hint = ref('')
const uploading = ref(false)
const analyzing = ref(false)
const analysisId = ref('')
/** 上传图片的本地预览地址（Object URL，用于步骤 2 叠加 bbox，不依赖后端回显）。 */
const imagePreviewUrl = ref('')
/** CAD 解析器生成的规范底图；与 polygon 共用同一 previewBounds。 */
const cadPreviewUrl = ref('')
/** 本次上传是否为 PDF（PDF 无本地图像预览，步骤 2 左侧走占位降级，表格校正不受影响）。 */
const pdfSource = ref(false)
/** 几何来源（详情接口返回）：cad_geometry=CAD 精确解析 / ai_vision=AI 视觉（默认）。 */
const geometrySource = ref<'cad_geometry' | 'ai_vision' | 'manual_geometry'>('ai_vision')
const inputMode = ref<FloorPlanInputMode>('image')
/** CAD 解析质量提示（详情接口返回，可空）。 */
const qualityIssues = ref<FloorPlanQualityIssue[]>([])
/** CAD 图纸范围（毫米坐标系；polygon 叠加的归一化基准，Vision 通道 null）。 */
const drawingBounds = ref<FloorPlanDrawingBounds | null>(null)
/** CAD 查看模式：规范图可叠加交互；原始阅览图仅供肉眼参考。 */
const cadViewMode = ref<'canonical' | 'reference'>('canonical')

/** 是否 CAD 精确解析通道（尺寸来自图纸坐标：编辑器标定入口隐藏；有底图时走多边形叠加模式）。 */
const isCadGeometry = computed(() => geometrySource.value === 'cad_geometry')
const isManualGeometry = computed(() => inputMode.value === 'manual' || geometrySource.value === 'manual_geometry')
/** 无图纸模式使用独立标题与流程语义，不复用“上传/识别”步骤。 */
const isManualFlow = computed(() =>
  entryMode.value === 'manual' || inputMode.value === 'manual' || geometrySource.value === 'manual_geometry'
)
const pageTitle = computed(() => isManualFlow.value ? '手绘空间布局' : '户型图搭配')
const pageSubtitle = computed(() => isManualFlow.value
  ? '从空白画布建立空间轮廓，确认实际布置范围后生成家具搭配方案'
  : '上传户型图 → 确认识别空间 → 按尺寸生成客厅搭配方案')
const manualFlowSteps = [
  { number: '01', title: '画布设置', description: '尺寸与项目' },
  { number: '02', title: '绘制布局', description: '空间与布置区' },
  { number: '03', title: '搭配设置', description: '风格与预算' },
  { number: '04', title: '方案完成', description: '查看搭配结果' }
]
const editorImageUrl = computed(() => isCadGeometry.value ? cadPreviewUrl.value : imagePreviewUrl.value)
let pollTimer: ReturnType<typeof setTimeout> | null = null
let localIdCounter = 0

// ---------- 步骤 2：空间识别（人工校正） ----------
const rooms = ref<EditableRoom[]>([])
const selectedLocalId = ref<string | null>(null)
const confirming = ref(false)

// ---------- 步骤 2：无图纸手画布局 ----------
const manualLayout = ref<ManualFloorPlanLayout | null>(null)
const manualLayoutRevision = ref(0)
const manualSaving = ref(false)
const manualDirty = ref(false)
let manualSaveTimer: ReturnType<typeof setTimeout> | null = null
let manualSaveInFlight: Promise<void> | null = null

// ---------- 步骤 2：手绘新空间（误识别修正 / 纯手工补框，绘制交互在 FloorPlanEditor 内） ----------
const drawMode = ref(false)
/** 标定比例（mm / 图片天然像素），宿主持有：内嵌与全屏两个编辑器实例共享同一比例。 */
const mmPerPx = ref<number | null>(null)
/** 手工标定段列表（宿主持有供两个编辑器实例共享）；有效比例 = 各段均值。 */
const calibSegments = ref<CalibSegment[]>([])
/** 步骤 2 全屏精细编辑弹窗（内嵌同一编辑器组件，rooms/选中/标定比例均为宿主状态，关闭不丢状态）。 */
const editorMaximized = ref(false)
/** 后端返回的图上标注反推比例建议（无建议为 null，走手动画线标定）。 */
const scaleSuggestion = ref<FloorPlanScaleSuggestion | null>(null)
/** "选择标定基准"弹窗（status=candidates 时进入步骤 2 自动弹出，工具栏「自动标定」可复开）。 */
const autoCalibModalVisible = ref(false)

// ---------- CAD Scene Revision 链路（冻结契约 v1.0；视觉通道 isSceneChannel=false，全部走 legacy） ----------
const {
  isSceneChannel, analysisRevision, revisionStatus, activeAnalysisRevision, workingAnalysisRevision,
  latestAnalysisRevision, roomRevision, parseStatus, capabilities, unitResolution, targetScene,
  targetSceneCandidates, activationReadiness, unitPending, sceneEditable, sceneProcessing,
  furniture, selectedFurnitureKey, furnitureDirty, unconfirmedFurnitureCount,
  switchingScene, savingRooms: savingSceneRooms, savingFurniture, activating, deriving, conflictMessage,
  applySceneResult, resetScene, disposeScene, clearConflict, saveRoomsRevision, touchFurniture,
  addFurniture, removeFurniture, splitFurniture, mergeFurniture, confirmFurnitureItem,
  unconfirmFurnitureItem, confirmAllFurniture, saveFurniture, activateRevision, deriveWorkingRevision,
  switchTargetScene
} = useFloorPlanScene({
  analysisId,
  signal,
  reload: reloadAnalysis,
  onActivated: advanceAfterActivation
})

/** 当前分析批次状态（applyAnalysisResult 记录；CAD Scene 通道激活后为 confirmed）。 */
const analysisStatus = ref<FloorPlanAnalysisStatus | ''>('')
/** 画布点选新增家具模式（宿主持有：内嵌与全屏两个编辑器实例共享）。 */
const addFurnitureMode = ref(false)
/** 画布居中请求（列表选中家具时下发，seq 递增触发编辑器平移居中）。 */
const furnitureFocus = ref<{ x: number; y: number; seq: number } | null>(null)
let furnitureFocusSeq = 0
/** 目标场景候选选择弹窗。 */
const sceneModalVisible = ref(false)
const sceneModalTargetId = ref<string | null>(null)

/** 能力名称机器码 → 中文（capabilities 异常横幅用）。 */
const CAPABILITY_NAME_TEXT: Record<string, string> = {
  rooms: '空间',
  walls: '墙体',
  doors: '门',
  windows: '窗',
  furniture: '家具',
  dimensions: '尺寸标注'
}

/** 编辑器只读：只读查看模式，或 CAD Scene 通道当前 Revision 不可编辑（ACTIVE/历史/解析中）。 */
const editorReadonly = computed(() => readonlyMode.value || (isSceneChannel.value && !sceneEditable.value))

/** 家具归属房间下拉（当前 Revision 的空间列表，roomId 为 CAD 通道稳定 ID）。 */
const furnitureRoomOptions = computed(() =>
  rooms.value
    .filter(r => r.roomId)
    .map(r => ({ roomId: r.roomId as string, label: r.label.trim() || roomTypeName(r.roomType) }))
)

/** 画布点选新增家具可用（需可编辑 + 规范底图 + 坐标范围）。 */
const canAddFurnitureOnCanvas = computed(() => sceneEditable.value && !!editorImageUrl.value && !!drawingBounds.value)

/** 原始阅览图模式（cadViewMode=reference，仅供参考）：禁用家具点选/编辑。 */
const referenceViewActive = computed(
  () => isCadGeometry.value && cadViewMode.value === 'reference' && !!imagePreviewUrl.value
)

/** 家具面板只读：版本不可编辑，或原始阅览图模式（仅供参考）。 */
const furniturePanelReadonly = computed(() => editorReadonly.value || referenceViewActive.value)

/** 目标场景候选叠加框仅在候选选择弹窗打开时渲染（避免常态遮挡图纸）。 */
const editorSceneCandidates = computed(() => (sceneModalVisible.value ? targetSceneCandidates.value : []))

/** 场景通道可进入搭配生成：已激活（analysis.status=confirmed）。 */
const canEnterScheme = computed(() => isSceneChannel.value && analysisStatus.value === 'confirmed')

/** capabilities 中"已实现但有解析问题"的能力项（PARTIAL/NEEDS_REVIEW 横幅；NOT_IMPLEMENTED=未实现能力，按 §8.5.1 不算阻塞不进横幅）。 */
const capabilityIssuesText = computed(() => {
  const caps = capabilities.value
  if (!caps) return ''
  return Object.entries(caps)
    .filter(([, v]) => v && v !== 'SUCCESS' && v !== 'NOT_IMPLEMENTED')
    .map(([k, v]) => `${CAPABILITY_NAME_TEXT[k] ?? k}（${SCENE_CAPABILITY_STATUS_TEXT[v] ?? v}）`)
    .join('、')
})

/** 全量刷新分析详情（Scene 动作后刷新工作版；可指定查看历史 Revision）。 */
async function reloadAnalysis(rev?: number): Promise<FloorPlanAnalysisResponse> {
  const result = await getFloorPlanAnalysis(
    analysisId.value,
    rev != null ? { signal, analysisRevision: rev } : { signal }
  )
  applyAnalysisResult(result)
  return result
}

/** 激活成功：默认选中第一个客厅（否则第一个空间）并进入搭配生成。 */
function advanceAfterActivation() {
  const living = rooms.value.find(r => r.roomType === 'LIVING' && r.roomId) ?? rooms.value.find(r => r.roomId)
  targetRoomIds.value = living?.roomId ? [living.roomId] : []
  currentStep.value = 3
}

/** 保存空间：视觉通道走 legacy 确认流（整体替换 + 分析置 confirmed）；CAD Scene 通道走 Revision 化保存。 */
async function handleSaveRooms() {
  if (!isSceneChannel.value) {
    await handleConfirmRooms()
    return
  }
  if (rooms.value.length === 0) {
    errorMessage.value = '至少保留一个空间；若识别全部不准，请点击「添加空间」手工录入'
    return
  }
  if (rooms.value.some(r => !r.roomType)) {
    errorMessage.value = '存在未选择空间类型的行，请补全后再保存'
    return
  }
  if (analysisRevision.value == null || roomRevision.value == null) {
    errorMessage.value = '版本信息不完整，请刷新后重试'
    return
  }
  errorMessage.value = ''
  const res = await saveRoomsRevision({
    analysisRevision: analysisRevision.value,
    baseRoomRevision: roomRevision.value,
    rooms: rooms.value.map(r => ({
      roomId: r.roomId,
      roomType: r.roomType,
      // 联调点：后端确认接口若暂未接收 label 字段，前端照常传（CAD 通道必须，AI 通道无害）
      label: r.label,
      widthMm: r.widthMm,
      depthMm: r.depthMm,
      bbox: r.bbox
    })),
    // 归属项目：未归属记录保存时补挂；已归属记录沿用原项目
    projectId: confirmProjectId.value || undefined
  })
  if (res?.rooms && res.rooms.length === rooms.value.length) {
    // 按提交顺序回填服务端稳定 roomId（新空间获得 ID，供家具归属与再次保存使用）
    res.rooms.forEach((serverRoom, i) => {
      const local = rooms.value[i]
      if (local && serverRoom.roomId) {
        local.roomId = serverRoom.roomId
      }
    })
  }
}

/** 激活当前版本：确认框说明影响后提交（重要但可逆：可重新激活旧版本回退）。 */
function handleActivate() {
  dialog.warning({
    title: '激活当前版本',
    content:
      `激活后版本 ${analysisRevision.value ?? '?'} 将成为当前业务事实` +
      (activeAnalysisRevision.value != null ? `，原生效版 ${activeAnalysisRevision.value} 转为历史版本（仍可追溯）` : '') +
      '；激活后再次修改会创建新工作版本。该操作重要但可逆：之后可通过重新激活旧版本回退。',
    positiveText: '确认激活',
    negativeText: '取消',
    onPositiveClick: () => {
      void activateRevision()
    }
  })
}

/** 409 冲突「刷新」：重新拉取当前工作版本。 */
async function handleConflictRefresh() {
  clearConflict()
  try {
    await reloadAnalysis()
  } catch (e) {
    if (axios.isCancel(e)) return
    errorMessage.value = e instanceof Error ? e.message : '刷新失败，请重试'
  }
}

/** 查看指定 Revision（历史版本只读追溯）。 */
async function handleViewRevision(rev: number | null) {
  try {
    await reloadAnalysis(rev ?? undefined)
  } catch (e) {
    if (axios.isCancel(e)) return
    errorMessage.value = e instanceof Error ? e.message : '加载版本失败'
  }
}

/** 列表选中家具：同步选中键并请求画布高亮居中（超界误检项不上画布，禁用定位并提示原因）。 */
function handleSelectFurnitureFromList(key: string | null) {
  selectedFurnitureKey.value = key
  if (!key || !drawingBounds.value) return
  const item = furniture.value.find(f => furnitureKey(f) === key)
  if (!item) return
  if (isFurnitureOutOfScene(item, drawingBounds.value)) {
    message.warning('该家具超出目标场景范围，无法在图上定位；请在列表中核对后指定归属或删除')
    return
  }
  const anchor = furnitureAnchorMm(item)
  if (!anchor) return
  furnitureFocusSeq += 1
  furnitureFocus.value = { ...mmPointToNormalized(anchor, drawingBounds.value), seq: furnitureFocusSeq }
}

/** 画布点选新增家具：保持新增模式，可连续落点（ESC / 再点按钮退出）。 */
function handleAddFurnitureAt(position: { x: number; y: number }) {
  addFurniture(position)
}

function toggleAddFurnitureMode() {
  addFurnitureMode.value = !addFurnitureMode.value
  if (addFurnitureMode.value && drawMode.value) {
    drawMode.value = false
  }
}

/** 打开候选选择窗（候选框点击时预选对应项）。 */
function openSceneModal(preselect?: string) {
  sceneModalTargetId.value = preselect ?? targetScene.value?.targetId ?? null
  sceneModalVisible.value = true
}

/** 确认切换：PUT target-scene（202）→ 刷新到新 Revision，PROCESSING 轮询由 scene 状态自动接管。 */
async function confirmSwitchScene() {
  const targetId = sceneModalTargetId.value
  if (!targetId || targetId === targetScene.value?.targetId) {
    sceneModalVisible.value = false
    return
  }
  const ok = await switchTargetScene(targetId)
  if (ok) {
    sceneModalVisible.value = false
  }
}

/** 比例建议候选列表（status=candidates 时非空）。 */
const scaleCandidates = computed<FloorPlanScaleCandidate[]>(() =>
  scaleSuggestion.value?.status === 'candidates' ? (scaleSuggestion.value.candidates ?? []) : []
)

/** 工具栏「自动标定」入口可见性：有候选基准可选。 */
const hasScaleCandidates = computed(() => scaleCandidates.value.length > 0)

/**
 * 进入步骤 2 时应用比例建议：
 * auto → 直接采用 mmPerPx（并清空手工标定段，比例来源切换避免混搭）；candidates → 弹基准选择窗；
 * 无建议 → 保持手动标定现状。auto 且后端返回 outliers 时追加离群忽略提示。
 */
function applyScaleSuggestion() {
  // 只读查看模式不做标定交互（避免弹基准选择窗打扰）
  if (readonlyMode.value) return
  const s = scaleSuggestion.value
  if (!s) return
  if (s.status === 'auto' && s.mmPerPx) {
    calibSegments.value = []
    mmPerPx.value = s.mmPerPx
    const outlierCount = s.outliers?.length ?? 0
    message.success(
      `已按图上标注自动标定（基准：${s.basisLabel ?? '图上标注'}）` +
      (outlierCount > 0 ? `；另有 ${outlierCount} 个标注与其他不一致，已自动忽略` : '')
    )
  } else if (hasScaleCandidates.value) {
    autoCalibModalVisible.value = true
  }
}

/** 用户点选候选基准：用其 mmPerPx 完成标定（比例来源切换，清空手工标定段；后续行为与手动标定一致）。 */
function pickScaleCandidate(c: FloorPlanScaleCandidate) {
  calibSegments.value = []
  mmPerPx.value = c.mmPerPx
  autoCalibModalVisible.value = false
  message.success(`已按图上标注自动标定（基准：${c.label}）`)
}

/** 编辑器标定段变更（新增/删除/清空）：有效比例 = 各段均值，空数组回到未标定态。 */
function handleUpdateCalibSegments(segments: CalibSegment[]) {
  calibSegments.value = segments
  mmPerPx.value = meanMmPerPx(segments)
}

function toggleDrawMode() {
  drawMode.value = !drawMode.value
}

/** 编辑器拖框/标定改了行数据：以编辑器携带的快照替换该行，保证校对卡片同步刷新。 */
function handleRoomMutated(localId: string, snapshot: EditableRoom) {
  rooms.value = rooms.value.map(r => (r.localId === localId ? snapshot : r))
}

/** 编辑器手绘完成回调：新增一行人工空间并选中（已标定比例时编辑器会为该行补算宽深）。 */
function handleAddBox(bbox: RoomBBox) {
  const row: EditableRoom = {
    localId: nextLocalId(),
    roomId: null,
    roomType: 'LIVING',
    label: '',
    widthMm: null,
    depthMm: null,
    areaM2: null,
    bbox: { ...bbox },
    dimensionSource: 'manual',
    dimensionConfidence: 'high',
    dimensionText: null
  }
  rooms.value.push(row)
  selectedLocalId.value = row.localId
}

// ---------- 步骤 3：搭配生成 ----------
const targetRoomIds = ref<string[]>([])
const stylePreference = ref<string | null>(null)
const budgetLimit = ref<number | null>(null)
const sofaWall = ref<SofaWallDirection>('width')

// ---------- 步骤 4：完成 ----------
const schemeId = ref('')

// ---------- 字典 ----------
const roomTypeDicts = ref<DictItem[]>([])
const styleDicts = ref<DictItem[]>([])

const selectedFile = computed<File | null>(() => fileList.value[0]?.file ?? null)
const selectedCadFile = computed<File | null>(() => cadFileList.value[0]?.file ?? null)

/** 仅传 CAD 的上传（解析等待文案分通道：CAD 走图纸解析，图片走 AI 视觉）。 */
const cadOnlyUpload = computed(() => !!selectedCadFile.value && !selectedFile.value)

const roomTypeOptions = computed(() =>
  roomTypeDicts.value.map(d => ({ label: d.dictName, value: d.dictCode }))
)

const styleOptions = computed(() => [
  { label: '不限风格', value: '' },
  ...styleDicts.value.map(d => ({ label: d.dictName, value: d.dictCode }))
])

const targetRoomOptions = computed(() =>
  rooms.value
    .filter(r => r.roomId)
    .map(r => ({
      label: `${roomTypeName(r.roomType)}（${r.widthMm ?? '?'}×${r.depthMm ?? '?'}mm）`,
      value: r.roomId as string
    }))
)

const canGenerate = computed(() => targetRoomIds.value.length > 0 && !generating.value)

/** 步骤 3 选中的目标空间列表（步骤 4 摆放示意按空间分组展示）。 */
const targetRooms = computed(() =>
  rooms.value.filter(r => r.roomId !== null && targetRoomIds.value.includes(r.roomId))
)

const { placementGroups, placementLoading, canShowPlacement, loadPlacement } = useFloorPlanPlacement({ targetRooms, editorImageUrl, signal, schemeId, roomTypeName, sofaWall })
const {
  generating, handleGenerateScheme, goSchemeDetail, addingToBasket, handleAddSchemeToBasket
} = useFloorPlanScheme({
  analysisId, currentStep, errorMessage, schemeId, targetRoomIds, stylePreference, budgetLimit,
  sofaWall, loadPlacement, signal
})

function roomTypeName(code: string): string {
  return roomTypeDicts.value.find(d => d.dictCode === code)?.dictName ?? code
}

function calcAreaM2(row: EditableRoom): string {
  // CAD 通道优先后端精确面积（多边形非矩形时宽×深会失真）
  if (row.areaM2 && row.areaM2 > 0) return row.areaM2.toFixed(2)
  if (!row.widthMm || !row.depthMm || row.widthMm <= 0 || row.depthMm <= 0) return '-'
  return ((row.widthMm * row.depthMm) / 1_000_000).toFixed(2)
}

function revokePreviewUrl() {
  if (imagePreviewUrl.value.startsWith('blob:')) {
    URL.revokeObjectURL(imagePreviewUrl.value)
  }
  imagePreviewUrl.value = ''
}

function nextLocalId(): string {
  localIdCounter += 1
  return `room-${localIdCounter}`
}

function toEditableRoom(room: FloorPlanRoom): EditableRoom {
  return {
    localId: nextLocalId(),
    roomId: room.roomId ?? null,
    roomType: room.roomType,
    label: room.label ?? '',
    widthMm: room.widthMm ?? null,
    depthMm: room.depthMm ?? null,
    areaM2: room.areaM2 ?? null,
    polygon: room.polygon ?? null,
    labelPoint: room.labelPoint ?? null,
    bbox: room.bbox ?? null,
    dimensionSource: room.dimensionSource ?? null,
    dimensionConfidence: room.dimensionConfidence ?? null,
    dimensionText: room.dimensionText ?? null,
    confirmationStatus: room.confirmationStatus ?? null
  }
}

/** 判断是否为 PDF 文件（部分环境 file.type 为空，用扩展名兜底）。 */
function isPdfFile(file: File): boolean {
  return file.type === 'application/pdf' || /\.pdf$/i.test(file.name)
}

/** 判断是否为 CAD 文件（DWG/DXF 无标准 MIME，用扩展名判定）。 */
function isCadFile(file: File): boolean {
  return /\.(dwg|dxf)$/i.test(file.name)
}

/** 图片上传位校验（JPG/PNG/PDF ≤10MB；CAD 走独立上传位）。 */
function handleFileChange({ fileList: files }: { fileList: UploadFileInfo[] }) {
  errorMessage.value = ''
  const file = files[0]?.file
  if (file) {
    if (!ALLOWED_FILE_TYPES.includes(file.type) && !isPdfFile(file)) {
      errorMessage.value = '户型图片仅支持 JPG / PNG / PDF 格式（≤10MB）'
      fileList.value = []
      pdfSource.value = false
      return
    }
    if (file.size > MAX_FILE_SIZE_BYTES) {
      errorMessage.value = '户型图片大小不能超过 10MB'
      fileList.value = []
      pdfSource.value = false
      return
    }
  }
  pdfSource.value = file ? isPdfFile(file) : false
  fileList.value = files
}

/** CAD 上传位校验（DWG/DXF ≤20MB）。 */
function handleCadFileChange({ fileList: files }: { fileList: UploadFileInfo[] }) {
  errorMessage.value = ''
  const file = files[0]?.file
  if (file) {
    if (!isCadFile(file)) {
      errorMessage.value = 'CAD 文件仅支持 DWG / DXF 格式（≤20MB）'
      cadFileList.value = []
      return
    }
    if (file.size > MAX_CAD_FILE_SIZE_BYTES) {
      errorMessage.value = 'CAD 文件大小不能超过 20MB'
      cadFileList.value = []
      return
    }
  }
  cadFileList.value = files
}

async function handleAnalyze() {
  const file = selectedFile.value
  const cad = selectedCadFile.value
  if (!file && !cad) {
    errorMessage.value = '请先选择户型图片或 CAD 文件（至少一项）'
    return
  }
  uploading.value = true
  errorMessage.value = ''
  try {
    revokePreviewUrl()
    // 本地预览只来自图片位（PDF / 仅 CAD 无预览：步骤 2 左侧走占位提示）
    if (file && !pdfSource.value) {
      imagePreviewUrl.value = URL.createObjectURL(file)
    }
    const result = await analyzeFloorPlan(file, cad, hint.value.trim() || undefined, {
      projectId: uploadProjectId.value,
      sourceName: sourceName.value.trim() || undefined,
      signal
    })
    analysisId.value = result.analysisId
    uploading.value = false
    analyzing.value = true
    pollAnalysis(result.analysisId)
  } catch (e) {
    if (axios.isCancel(e)) return
    uploading.value = false
    errorMessage.value = e instanceof Error ? e.message : '上传失败，请重试'
  }
}

/** 创建无图纸布局草稿：不上传文件、不触发 AI，直接进入毫米画布。 */
async function handleCreateManualLayout() {
  uploading.value = true
  errorMessage.value = ''
  try {
    const result = await createManualFloorPlan({
      canvasWidthMm: DEFAULT_MANUAL_VIEW_WIDTH_MM,
      canvasHeightMm: DEFAULT_MANUAL_VIEW_HEIGHT_MM,
      gridMm: manualGridMm.value,
      projectId: uploadProjectId.value,
      sourceName: sourceName.value.trim() || undefined
    }, { signal })
    analysisId.value = result.analysisId
    inputMode.value = 'manual'
    analysisStatus.value = 'draft'
    geometrySource.value = 'manual_geometry'
    manualLayoutRevision.value = result.layoutRevision
    manualLayout.value = {
      version: 3,
      canvas: {
        widthMm: DEFAULT_MANUAL_VIEW_WIDTH_MM,
        heightMm: DEFAULT_MANUAL_VIEW_HEIGHT_MM,
        gridMm: manualGridMm.value,
        mode: 'unbounded'
      },
      rooms: []
    }
    manualDirty.value = false
    analysisProjectId.value = uploadProjectId.value
    analysisProjectName.value = projectOptions.value.find(option => option.value === uploadProjectId.value)?.label ?? null
    confirmProjectId.value = uploadProjectId.value
    currentStep.value = 2
  } catch (e) {
    if (axios.isCancel(e)) return
    errorMessage.value = e instanceof Error ? e.message : '创建手画布局失败，请重试'
  } finally {
    uploading.value = false
  }
}

/** 接收编辑器完整快照并延迟自动保存，连续拖动只提交最后一次状态。 */
function handleManualLayoutUpdate(layout: ManualFloorPlanLayout) {
  manualLayout.value = layout
  manualDirty.value = true
  if (manualSaveTimer) clearTimeout(manualSaveTimer)
  manualSaveTimer = setTimeout(() => {
    manualSaveTimer = null
    void persistManualLayout(false).catch(() => undefined)
  }, 1000)
}

async function handleSaveManualDraft() {
  try {
    await persistManualLayout(true)
  } catch {
    // persistManualLayout 已写入页面错误提示，按钮事件无需继续抛出。
  }
}

/** 串行保存手画布局，避免拖动期间的旧请求覆盖新 revision。 */
async function persistManualLayout(showSuccess = true): Promise<void> {
  if (manualSaveTimer) {
    clearTimeout(manualSaveTimer)
    manualSaveTimer = null
  }
  if (manualSaveInFlight) {
    await manualSaveInFlight
    if (manualDirty.value) await persistManualLayout(showSuccess)
    return
  }
  if (!analysisId.value || !manualLayout.value || !manualDirty.value) {
    if (showSuccess && analysisId.value) message.success(analysisStatus.value === 'confirmed' ? '家具布局已保存' : '草稿已保存')
    return
  }

  const snapshot = structuredClone(toRaw(manualLayout.value))
  const expectedRevision = manualLayoutRevision.value
  manualDirty.value = false
  manualSaving.value = true
  manualSaveInFlight = (async () => {
    const result = analysisStatus.value === 'confirmed'
      ? await saveManualFloorPlanFurniture(analysisId.value, expectedRevision, snapshot.furniture ?? [], { signal })
      : await saveManualFloorPlanLayout(analysisId.value, expectedRevision, snapshot, { signal })
    manualLayoutRevision.value = result.layoutRevision
  })()
  try {
    await manualSaveInFlight
    errorMessage.value = ''
    if (showSuccess) message.success(analysisStatus.value === 'confirmed' ? '家具布局已保存' : '草稿已保存')
  } catch (e) {
    manualDirty.value = true
    if (!axios.isCancel(e)) {
      errorMessage.value = e instanceof Error ? e.message : '保存手画布局失败，请重试'
    }
    throw e
  } finally {
    manualSaveInFlight = null
    manualSaving.value = false
  }
}

/** 强制保存最新草稿后确认，后端重算几何并转入现有搭配流程。 */
async function handleConfirmManualLayout() {
  confirming.value = true
  errorMessage.value = ''
  try {
    await persistManualLayout(false)
    const result = await confirmManualFloorPlanLayout(analysisId.value, { signal })
    applyAnalysisResult(result)
    const living = rooms.value.find(room => room.roomType === 'LIVING_ROOM' && room.roomId)
      ?? rooms.value.find(room => room.roomId)
    targetRoomIds.value = living?.roomId ? [living.roomId] : []
    currentStep.value = 3
  } catch (e) {
    if (axios.isCancel(e)) return
    errorMessage.value = e instanceof Error ? e.message : '确认手画布局失败，请检查红色提示后重试'
  } finally {
    confirming.value = false
  }
}

/** 轮询分析状态，直到 awaiting_confirm / confirmed / failed。 */
async function pollAnalysis(id: string) {
  if (signal.aborted) return
  try {
    const result = await getFloorPlanAnalysis(id, { signal })
    applyAnalysisResult(result)
    if (result.status === 'awaiting_confirm' || result.status === 'confirmed') {
      analyzing.value = false
      currentStep.value = 2
      applyScaleSuggestion()
      return
    }
    if (result.status === 'failed') {
      analyzing.value = false
      errorMessage.value = result.errorMessage || '户型图识别失败，请更换图片后重试'
      return
    }
  } catch (e) {
    if (axios.isCancel(e) || signal.aborted) return
    // 网络抖动不致命，继续轮询
    console.warn('户型图分析轮询异常', e)
  }
  pollTimer = setTimeout(() => pollAnalysis(id), POLL_INTERVAL_MS)
}

function applyAnalysisResult(result: FloorPlanAnalysisResponse) {
  analysisStatus.value = result.status
  // 联调点（后端并行开发中）：详情接口返回 scaleSuggestion 后此处自动生效；
  // 自测三种 status 分支可临时在此注入假数据（如 { status:'auto', mmPerPx:3.42, basisLabel:'客厅' }）
  scaleSuggestion.value = result.scaleSuggestion ?? null
  // CAD 通道：geometrySource/qualityIssues/drawingBounds（字段缺失按 ai_vision / 无提示 / 无叠加处理）
  inputMode.value = result.inputMode ?? 'image'
  geometrySource.value = result.geometrySource ?? (inputMode.value === 'manual' ? 'manual_geometry' : 'ai_vision')
  if (inputMode.value === 'manual') {
    manualLayout.value = result.layout ?? null
    manualLayoutRevision.value = result.layoutRevision ?? 0
    manualDirty.value = false
  }
  qualityIssues.value = result.qualityIssues ?? []
  // 叠加换算锚定 previewBounds ?? drawingBounds（多候选场景 preview 范围会大于 drawingBounds）
  drawingBounds.value = result.previewBounds ?? result.drawingBounds ?? null
  cadPreviewUrl.value = result.previewUrl ?? ''
  if (!imagePreviewUrl.value && result.referenceImageUrl) {
    imagePreviewUrl.value = result.referenceImageUrl
  }
  if (geometrySource.value === 'cad_geometry' && cadPreviewUrl.value) {
    cadViewMode.value = 'canonical'
  }
  rooms.value = (result.rooms ?? [])
    .slice()
    .sort((a, b) => (a.sortOrder ?? 0) - (b.sortOrder ?? 0))
    .map(toEditableRoom)
  // 未命名空间预填"未命名空间 N"，引导人工命名（可编辑，提交时随 rooms 一并 PUT）
  rooms.value.forEach((r, i) => {
    if (!r.label) r.label = `未命名空间 ${i + 1}`
  })
  // 归属项目（详情接口返回；确认时默认沿用，未归属可在确认时补挂）
  analysisProjectId.value = result.projectId ?? null
  analysisProjectName.value = result.projectName ?? null
  confirmProjectId.value = result.projectId ?? null
  // CAD Scene Revision 字段（视觉通道各字段缺失，scene 内部按 legacy 处理）
  applySceneResult(result)
}

/**
 * 加载已有分析批次（带 analysisId 进入时）：
 * awaiting_confirm / confirmed 直接进步骤 2；pending / analyzing 继续轮询；failed 提示失败原因。
 * 可指定 analysisRevision（深链 ?analysisRevision= 恢复指定版本）。
 * 原图无本地 Object URL，步骤 2 左侧走 n-empty 兜底。
 */
async function loadExistingAnalysis(id: string, rev?: number) {
  try {
    const result = await getFloorPlanAnalysis(id, rev != null ? { signal, analysisRevision: rev } : { signal })
    analysisId.value = id
    pdfSource.value = false
    applyAnalysisResult(result)
    if (result.status === 'draft' || result.status === 'awaiting_confirm' || result.status === 'confirmed') {
      currentStep.value = 2
      if (result.status !== 'draft') applyScaleSuggestion()
      return
    }
    if (result.status === 'failed') {
      errorMessage.value = result.errorMessage || '该批次识别失败，请在分析记录页重试'
      return
    }
    analyzing.value = true
    pollAnalysis(id)
  } catch (e) {
    if (axios.isCancel(e)) return
    errorMessage.value = e instanceof Error ? e.message : '加载分析结果失败'
  }
}

function addRoom() {
  rooms.value.push({
    localId: nextLocalId(),
    roomId: null,
    roomType: 'LIVING',
    label: '',
    widthMm: null,
    depthMm: null,
    areaM2: null,
    bbox: null,
    dimensionSource: 'manual',
    dimensionConfidence: 'high',
    dimensionText: null
  })
}

function removeRoom(row: EditableRoom) {
  rooms.value = rooms.value.filter(r => r.localId !== row.localId)
  if (selectedLocalId.value === row.localId) {
    selectedLocalId.value = null
  }
}

function selectRoom(row: EditableRoom) {
  selectedLocalId.value = row.localId
}

async function handleConfirmRooms() {
  if (rooms.value.length === 0) {
    errorMessage.value = '至少保留一个空间；若识别全部不准，请点击「添加空间」手工录入'
    return
  }
  const invalid = rooms.value.some(r => !r.roomType)
  if (invalid) {
    errorMessage.value = '存在未选择空间类型的行，请补全后再确认'
    return
  }
  confirming.value = true
  errorMessage.value = ''
  try {
    await confirmFloorPlanRooms(analysisId.value, {
      rooms: rooms.value.map(r => ({
        roomId: r.roomId,
        roomType: r.roomType,
        // 联调点：后端确认接口若暂未接收 label 字段，前端照常传（CAD 通道必须，AI 通道无害）
        label: r.label,
        widthMm: r.widthMm,
        depthMm: r.depthMm,
        bbox: r.bbox
      })),
      // 归属项目：未归属记录确认时补挂；已归属记录沿用原项目
      projectId: confirmProjectId.value || undefined
    }, { signal })
    // 确认后进入搭配生成，默认选中第一个客厅（否则第一个空间）
    const living = rooms.value.find(r => r.roomType === 'LIVING_ROOM' && r.roomId) ?? rooms.value.find(r => r.roomId)
    targetRoomIds.value = living?.roomId ? [living.roomId] : []
    currentStep.value = 3
  } catch (e) {
    if (axios.isCancel(e)) return
    errorMessage.value = e instanceof Error ? e.message : '确认失败，请重试'
  } finally {
    confirming.value = false
  }
}

function resetAll() {
  if (pollTimer) {
    clearTimeout(pollTimer)
    pollTimer = null
  }
  if (manualSaveTimer) {
    clearTimeout(manualSaveTimer)
    manualSaveTimer = null
  }
  drawMode.value = false
  mmPerPx.value = null
  calibSegments.value = []
  editorMaximized.value = false
  scaleSuggestion.value = null
  autoCalibModalVisible.value = false
  revokePreviewUrl()
  currentStep.value = 1
  errorMessage.value = ''
  fileList.value = []
  hint.value = ''
  uploading.value = false
  analyzing.value = false
  analysisId.value = ''
  rooms.value = []
  selectedLocalId.value = null
  targetRoomIds.value = []
  stylePreference.value = null
  budgetLimit.value = null
  sofaWall.value = 'width'
  schemeId.value = ''
  placementGroups.value = []
  placementLoading.value = false
  pdfSource.value = false
  cadFileList.value = []
  geometrySource.value = 'ai_vision'
  inputMode.value = 'image'
  entryMode.value = 'upload'
  manualGridMm.value = 50
  manualLayout.value = null
  manualLayoutRevision.value = 0
  manualSaving.value = false
  manualDirty.value = false
  manualSaveInFlight = null
  qualityIssues.value = []
  drawingBounds.value = null
  cadPreviewUrl.value = ''
  cadViewMode.value = 'canonical'
  uploadProjectId.value = null
  sourceName.value = ''
  analysisProjectId.value = null
  analysisProjectName.value = null
  confirmProjectId.value = null
  analysisStatus.value = ''
  addFurnitureMode.value = false
  furnitureFocus.value = null
  sceneModalVisible.value = false
  sceneModalTargetId.value = null
  resetScene()
}

function updateRoomDimension(row: EditableRoom, field: 'widthMm' | 'depthMm', value: number | null) {
  row[field] = value
  // 人工手改数字为最终值，覆盖标定推算的来源标记。
  row.dimensionSource = 'manual'
}

async function loadDicts() {
  try {
    const [roomTypes, styles] = await Promise.all([
      listDicts('room_type', { signal }),
      listDicts('style', { signal })
    ])
    roomTypeDicts.value = roomTypes
    styleDicts.value = styles
  } catch (e) {
    if (axios.isCancel(e)) return
    errorMessage.value = e instanceof Error ? e.message : '加载字典失败'
  }
}

/** 加载项目下拉数据源（当前用户可见项目，取前 100 条；失败不阻断主流程）。 */
async function loadProjectOptions() {
  try {
    const result = await listProjects({ page: 1, size: 100 })
    projectOptions.value = result.rows.map(p => ({ label: p.projectName, value: p.projectId }))
  } catch (e) {
    if (axios.isCancel(e)) return
    console.warn('加载项目列表失败', e)
  }
}

onMounted(() => {
  loadDicts()
  loadProjectOptions()
  // 支持 ?projectId=PRJ-xxx 预填步骤 1 的归属项目
  const presetProjectId = route.query.projectId
  if (typeof presetProjectId === 'string' && presetProjectId) {
    uploadProjectId.value = presetProjectId
  }
  // 带 analysisId 进入（分析记录「去校正 / 查看图纸」）：跳过步骤 1 直接拉取已有分析结果
  const existingId = route.query.analysisId
  if (typeof existingId === 'string' && existingId) {
    // 深链 ?analysisRevision=n：恢复指定版本（刷新/分享链接回到同一版本）
    const revParam = route.query.analysisRevision
    const revNum = typeof revParam === 'string' && revParam ? Number(revParam) : NaN
    loadExistingAnalysis(existingId, Number.isFinite(revNum) && revNum >= 1 ? revNum : undefined)
  }
})

/** 当前查看版本变化时同步 URL（replaceState，不新增历史记录），分享链接可回到同一版本。 */
watch(analysisRevision, rev => {
  if (!analysisId.value) return
  const current = route.query.analysisRevision
  const currentStr = typeof current === 'string' && current ? current : undefined
  const nextStr = rev != null ? String(rev) : undefined
  if (currentStr === nextStr) return
  const query = { ...route.query }
  if (nextStr) {
    query.analysisRevision = nextStr
  } else {
    delete query.analysisRevision
  }
  router.replace({ query })
})

onUnmounted(() => {
  if (pollTimer) {
    clearTimeout(pollTimer)
    pollTimer = null
  }
  disposeScene()
  if (manualSaveTimer) {
    clearTimeout(manualSaveTimer)
    manualSaveTimer = null
  }
  revokePreviewUrl()
})
</script>

<template>
  <PageContainer wide :title="pageTitle" :subtitle="pageSubtitle">
    <n-space vertical :size="isManualFlow ? 16 : 24">
      <nav v-if="isManualFlow" class="manual-process" aria-label="手绘空间布局流程">
        <div class="manual-process-intro">
          <span>MANUAL MODE</span>
          <strong>无图纸创建</strong>
        </div>
        <ol>
          <li
            v-for="(step, index) in manualFlowSteps"
            :key="step.number"
            :class="{
              active: currentStep === index + 1,
              complete: currentStep > index + 1
            }"
          >
            <span class="manual-step-number">{{ currentStep > index + 1 ? '✓' : step.number }}</span>
            <span class="manual-step-copy">
              <strong>{{ step.title }}</strong>
              <small>{{ step.description }}</small>
            </span>
          </li>
        </ol>
      </nav>
      <n-steps v-else :current="currentStep" status="process">
        <n-step title="上传户型图" description="CAD 导出图或简易平面图" />
        <n-step title="空间识别" description="确认识别结果，可手工修正" />
        <n-step title="搭配生成" description="选择风格与预算" />
        <n-step title="完成" description="跳转方案详情" />
      </n-steps>

      <n-alert v-if="errorMessage" type="error" closable @close="errorMessage = ''">
        {{ errorMessage }}
      </n-alert>

      <!-- 步骤 1：上传 -->
      <FloorPlanSourceStep
        v-if="currentStep === 1"
        v-model:entry-mode="entryMode"
        v-model:file-list="fileList"
        v-model:cad-file-list="cadFileList"
        v-model:manual-grid-mm="manualGridMm"
        v-model:upload-project-id="uploadProjectId"
        v-model:source-name="sourceName"
        v-model:hint="hint"
        :uploading="uploading"
        :analyzing="analyzing"
        :project-options="projectOptions"
        :selected-file="selectedFile"
        :selected-cad-file="selectedCadFile"
        :cad-only-upload="cadOnlyUpload"
        :handle-analyze="handleAnalyze"
        :handle-create-manual-layout="handleCreateManualLayout"
        :handle-file-change="handleFileChange"
        :handle-cad-file-change="handleCadFileChange"
      />

      <!-- 无图纸步骤 2：独立绘图工作台（不复用上传识别流程） -->
      <section v-if="currentStep === 2 && isManualGeometry" class="manual-stage">
        <header class="manual-stage-header">
          <div class="manual-stage-copy">
            <span class="manual-stage-eyebrow">STEP 02 · DRAW</span>
            <h2>{{ analysisStatus === 'confirmed' ? '规划家具摆放' : '绘制空间轮廓与家具' }}</h2>
            <p>{{ analysisStatus === 'confirmed' ? '空间轮廓已确认并锁定；选择办公家具图例，在空间内放置并按毫米修改尺寸。' : '先画空间外形、拼接轮廓，再选择办公家具图例。主布置区用于计算可用开间和进深。' }}</p>
          </div>
          <div class="manual-stage-meta">
            <div>
              <span>空间数量</span>
              <strong>{{ manualLayout?.rooms.length ?? 0 }}</strong>
            </div>
            <div>
              <span>画布范围</span>
              <strong>无限延伸</strong>
            </div>
            <div>
              <span>保存状态</span>
              <strong :class="{ pending: manualDirty || manualSaving }">
                {{ manualSaving ? '保存中' : manualDirty ? '待保存' : `已保存 v${manualLayoutRevision}` }}
              </strong>
            </div>
          </div>
        </header>

        <div v-if="readonlyMode" class="manual-readonly-note">当前为只读查看模式，仅展示布局。</div>
        <div class="manual-contextbar">
          <div>
            <span class="context-label">归属项目</span>
            <span v-if="analysisProjectId" class="context-value">{{ analysisProjectName ?? analysisProjectId }}</span>
            <n-select
              v-else-if="!readonlyMode"
              v-model:value="confirmProjectId"
              :options="projectOptions"
              clearable
              filterable
              size="small"
              placeholder="未归属，可在确认时补挂"
              style="width: 260px;"
            />
            <span v-else class="context-value muted">未归属</span>
          </div>
          <span>{{ analysisStatus === 'confirmed' ? '空间轮廓已锁定；规划家具可继续修改' : '空间轮廓支持横平竖直、无孔洞形状' }}</span>
        </div>

        <ManualLayoutEditor
          v-if="manualLayout"
          :layout="manualLayout"
          :room-type-options="roomTypeOptions"
          :readonly="readonlyMode"
          :geometry-readonly="analysisStatus === 'confirmed'"
          @update:layout="handleManualLayoutUpdate"
        />

        <footer v-if="!readonlyMode" class="manual-stage-footer">
          <div class="manual-save-state">
            <span :class="{ dirty: manualDirty || manualSaving }" />
            <div>
              <strong>{{ manualSaving ? '正在保存布局' : manualDirty ? '布局有未保存修改' : analysisStatus === 'confirmed' ? '家具布局已保存' : '布局草稿已保存' }}</strong>
              <small>系统会在修改后自动保存，也可手动保存当前版本。</small>
            </div>
          </div>
          <div class="manual-stage-actions">
            <n-button quaternary @click="resetAll">退出并重新开始</n-button>
            <n-button :loading="manualSaving" :disabled="!manualDirty && !manualSaving" @click="handleSaveManualDraft">{{ analysisStatus === 'confirmed' ? '保存家具' : '保存草稿' }}</n-button>
            <n-button v-if="analysisStatus === 'confirmed'" type="primary" @click="currentStep = 3">返回搭配设置</n-button>
            <n-button v-else type="primary" :loading="confirming" :disabled="!manualLayout?.rooms.length" @click="handleConfirmManualLayout">
              确认布局，进入搭配设置
            </n-button>
          </div>
        </footer>
      </section>

      <!-- 图纸步骤 2：空间识别（人工校正） -->
      <n-card v-else-if="currentStep === 2" title="确认空间识别结果">
        <n-space vertical :size="16">
          <p v-if="isCadGeometry && unitPending" class="hint-text">
            CAD 解析结果（单位待确认）：尺寸和面积按假定比例换算，尚未确认为真实物理尺寸，请核对后再作为尺寸依据。默认规范图与空间轮廓共用同一坐标系；原始阅览图仅用于核对文字和制图细节。
          </p>
          <p v-else-if="isCadGeometry" class="hint-text">
            CAD 精确解析结果，尺寸和面积来自图纸几何、无需标定。默认规范图与空间轮廓共用同一坐标系；原始阅览图仅用于核对文字和制图细节。请确认空间名称与类型后提交。
          </p>
          <p v-else class="hint-text">
            左侧图纸支持放大平移与框编辑（点选高亮、拖动移动、拉角/边调整大小，可点「放大编辑」全屏精细操作），与右侧表格行联动；「画标定线」或「以框宽/深标定」输入真实长度后，拖框即可按标定比例自动推算宽深。空间名、宽、深也可在表格中直接修改。置信度低的尺寸请务必核对。
          </p>
          <!-- 只读查看模式提示（历史页「查看图纸」?readonly=1 进入） -->
          <n-alert v-if="readonlyMode" type="info" :show-icon="true">
            当前为只读查看模式，仅展示识别结果，不可编辑。
          </n-alert>
          <!-- CAD Scene Revision 状态条（仅 CAD Scene 通道渲染） -->
          <SceneRevisionBar
            v-if="isSceneChannel"
            :analysis-revision="analysisRevision"
            :revision-status="revisionStatus"
            :active-analysis-revision="activeAnalysisRevision"
            :working-analysis-revision="workingAnalysisRevision"
            :latest-analysis-revision="latestAnalysisRevision"
            :parse-status="parseStatus"
            :unit-resolution="unitResolution"
            :target-scene="targetScene"
            :candidate-count="targetSceneCandidates.length"
            :activation-readiness="activationReadiness"
            :processing="sceneProcessing"
            :activating="activating"
            :deriving="deriving"
            :readonly="readonlyMode"
            @view-revision="handleViewRevision"
            @activate="handleActivate"
            @switch-scene="openSceneModal()"
            @derive-working="deriveWorkingRevision"
          />
          <!-- 409 冲突：提供「刷新」动作重新拉取工作版 -->
          <n-alert v-if="conflictMessage" type="error" closable @close="clearConflict">
            <n-space align="center" :size="8">
              <span>{{ conflictMessage }}</span>
              <n-button size="tiny" @click="handleConflictRefresh">刷新为最新</n-button>
            </n-space>
          </n-alert>
          <!-- 场景解析中（目标场景切换后重新解析，期间禁用编辑） -->
          <n-alert v-if="isSceneChannel && sceneProcessing" type="info" :show-icon="true">
            正在重新解析目标场景，完成后自动刷新；解析期间暂不可编辑…
          </n-alert>
          <!-- 当前 Revision 解析失败 -->
          <n-alert v-else-if="isSceneChannel && revisionStatus === 'FAILED'" type="error" :show-icon="true">
            当前版本解析失败，可在状态条切换查看其他版本，或切换目标场景重新解析。
          </n-alert>
          <!-- parseStatus 异常（部分解析/待复核）：列出异常能力项 -->
          <n-alert
            v-else-if="isSceneChannel && (parseStatus === 'PARTIAL' || parseStatus === 'NEEDS_REVIEW')"
            type="warning"
            :show-icon="true"
          >
            {{ parseStatus === 'PARTIAL' ? 'CAD 部分解析成功' : '解析结果待人工复核' }}{{ capabilityIssuesText ? `：${capabilityIssuesText}` : '' }}，请仔细核对识别结果。
          </n-alert>
          <!-- 单位待确认：尺寸仅为按假定比例归一化的数值 -->
          <n-alert v-if="isSceneChannel && unitPending" type="warning" :show-icon="true">
            图纸单位待确认：页面中所有尺寸为按假定比例换算的数值，请核对后再作为真实尺寸使用。
          </n-alert>
          <!-- 工作版 vs 生效版：编辑不立即生效 -->
          <n-alert
            v-if="isSceneChannel && analysisRevision != null && analysisRevision === workingAnalysisRevision && activeAnalysisRevision != null && workingAnalysisRevision !== activeAnalysisRevision"
            type="info"
            :show-icon="true"
          >
            正在编辑工作版 Revision {{ workingAnalysisRevision }}；当前业务事实仍是生效版 Revision {{ activeAnalysisRevision }}，激活后才会切换。
          </n-alert>
          <!-- 已生效版本的编辑引导 -->
          <n-alert
            v-if="isSceneChannel && revisionStatus === 'ACTIVE' && !readonlyMode"
            type="info"
            :show-icon="true"
          >
            当前为已生效版本，编辑将创建新工作版本：点击上方「编辑（创建新工作版）」开始修改，原生效版保持可追溯。
          </n-alert>
          <!-- 已被替代的历史版本（只读，区别于 ACTIVE 的"已生效"引导） -->
          <n-alert
            v-if="isSceneChannel && revisionStatus === 'SUPERSEDED'"
            type="warning"
            :show-icon="true"
          >
            这是历史版本，已被第 {{ activeAnalysisRevision ?? latestAnalysisRevision ?? '?' }} 版替代，不可编辑；如需回退，可在状态条切回该版本后重新激活。
          </n-alert>
          <!-- 归属项目：已归属只读展示；未归属且可编辑时允许确认时一并补挂 -->
          <n-space align="center" :size="8">
            <span class="hint-text">归属项目：</span>
            <span v-if="analysisProjectId">{{ analysisProjectName ?? analysisProjectId }}</span>
            <n-select
              v-else-if="!readonlyMode"
              v-model:value="confirmProjectId"
              :options="projectOptions"
              clearable
              filterable
              placeholder="未归属（确认时可选择补挂）"
              style="width: 280px;"
            />
            <span v-else class="hint-text">未归属</span>
          </n-space>
          <!-- CAD 解析质量提示（后端 qualityIssues，可空） -->
          <n-alert v-if="qualityIssues.length > 0" type="warning" title="CAD 解析质量提示">
            <ul class="issue-list">
              <li v-for="(issue, i) in qualityIssues" :key="i">
                [{{ issue.level }}] {{ issue.message }}
              </li>
            </ul>
          </n-alert>
          <div class="room-layout">
            <div class="room-image-pane">
              <n-space v-if="isCadGeometry && cadPreviewUrl && imagePreviewUrl" :size="8" class="cad-view-switch">
                <n-button
                  size="small"
                  :type="cadViewMode === 'canonical' ? 'primary' : 'default'"
                  @click="cadViewMode = 'canonical'"
                >
                  CAD 规范图（可点选）
                </n-button>
                <n-button
                  size="small"
                  :type="cadViewMode === 'reference' ? 'primary' : 'default'"
                  @click="cadViewMode = 'reference'"
                >
                  原始阅览图（仅参考）
                </n-button>
              </n-space>
              <div v-if="isCadGeometry && cadViewMode === 'reference' && imagePreviewUrl" class="reference-image-wrap">
                <img :src="imagePreviewUrl" alt="原始户型阅览图" class="room-image">
                <span class="reference-badge">仅供参考，不叠加识别轮廓</span>
              </div>
              <FloorPlanEditor
                v-else-if="editorImageUrl"
                class="room-editor-inline"
                :image-url="editorImageUrl"
                :readonly="editorReadonly"
                v-model:selected-local-id="selectedLocalId"
                v-model:draw-mode="drawMode"
                :mm-per-px="mmPerPx"
                :calib-segments="calibSegments"
                :drawing-bounds="drawingBounds"
                :rooms="rooms"
                :auto-calib-available="hasScaleCandidates"
                :furniture="furniture"
                v-model:selected-furniture-key="selectedFurnitureKey"
                :add-furniture-mode="addFurnitureMode"
                :scene-candidates="editorSceneCandidates"
                :focus-normalized="furnitureFocus"
                @update:calib-segments="handleUpdateCalibSegments"
                @add-box="handleAddBox"
                @exit-draw="drawMode = false"
                @toggle-maximize="editorMaximized = true"
                @room-mutated="handleRoomMutated"
                @open-auto-calib="autoCalibModalVisible = true"
                @add-furniture="handleAddFurnitureAt"
                @exit-add-furniture="addFurnitureMode = false"
                @scene-candidate-click="openSceneModal"
              />
              <div v-else-if="isCadGeometry" class="pdf-placeholder">
                <p class="pdf-placeholder-title">CAD 解析结果（毫米精度）</p>
                <p class="hint-text">
                  CAD 图纸无本地预览图，空间尺寸来自图纸坐标、无需标定；请在右侧表格确认即可。
                </p>
              </div>
              <div v-else-if="pdfSource" class="pdf-placeholder">
                <p class="pdf-placeholder-title">PDF 户型图已上传（第 1 页）</p>
                <p class="hint-text">
                  PDF 来源无法在此叠加编号框，可视化编辑与手绘补框亦不可用；请直接通过右侧表格校正空间与尺寸。
                </p>
              </div>
              <n-empty v-else description="原图不可用（重新上传后可预览）" />
            </div>
            <div class="room-table-pane">
              <div class="room-list-heading">
                <div>
                  <strong>空间校对</strong>
                  <span>共 {{ rooms.length }} 个空间</span>
                </div>
                <span v-if="isSceneChannel && unitPending">所有尺寸按假定比例换算，待确认单位</span>
                <span v-else>点击卡片可联动左侧图纸</span>
              </div>
              <div class="room-card-list">
                <article
                  v-for="(room, index) in rooms"
                  :key="room.localId"
                  class="room-card"
                  :class="{ selected: room.localId === selectedLocalId }"
                  @click="selectRoom(room)"
                >
                  <div class="room-card-head">
                    <span class="room-index rsdp-mono">{{ String(index + 1).padStart(2, '0') }}</span>
                    <label class="room-card-control">
                      <span>空间名称</span>
                      <n-input
                        v-model:value="room.label"
                        size="small"
                        placeholder="请输入空间名称"
                        :disabled="editorReadonly"
                      />
                    </label>
                    <label class="room-card-control room-type-control">
                      <span>空间类型</span>
                      <n-select
                        v-model:value="room.roomType"
                        :options="roomTypeOptions"
                        size="small"
                        placeholder="请选择空间类型"
                        :disabled="editorReadonly"
                      />
                    </label>
                    <n-button
                      v-if="!editorReadonly"
                      text
                      type="error"
                      size="small"
                      class="room-delete"
                      @click.stop="removeRoom(room)"
                    >
                      删除
                    </n-button>
                  </div>
                  <div class="room-card-details">
                    <label class="room-detail-field">
                      <span>开间（mm）</span>
                      <n-input-number
                        :value="room.widthMm"
                        :min="0"
                        :max="100000"
                        :precision="0"
                        :show-button="false"
                        :disabled="editorReadonly || (isCadGeometry && !!room.roomId)"
                        size="small"
                        placeholder="开间"
                        @update:value="value => updateRoomDimension(room, 'widthMm', value)"
                      />
                    </label>
                    <label class="room-detail-field">
                      <span>进深（mm）</span>
                      <n-input-number
                        :value="room.depthMm"
                        :min="0"
                        :max="100000"
                        :precision="0"
                        :show-button="false"
                        :disabled="editorReadonly || (isCadGeometry && !!room.roomId)"
                        size="small"
                        placeholder="进深"
                        @update:value="value => updateRoomDimension(room, 'depthMm', value)"
                      />
                    </label>
                    <div class="room-detail-metric">
                      <span>面积</span>
                      <strong class="rsdp-mono">{{ calcAreaM2(room) }} ㎡</strong>
                    </div>
                    <div class="room-detail-metric">
                      <span>数据来源</span>
                      <strong>{{ DIMENSION_SOURCE_LABELS[room.dimensionSource ?? ''] ?? '未知' }}</strong>
                    </div>
                    <div class="room-detail-metric confidence">
                      <span>置信度</span>
                      <StatusPill
                        :value="room.dimensionConfidence"
                        :label="room.dimensionConfidence ? CONFIDENCE_LABELS[room.dimensionConfidence] : '未知'"
                      />
                    </div>
                  </div>
                </article>
              </div>
              <n-space v-if="!editorReadonly" align="center" :size="12">
                <n-button size="small" @click="addRoom">添加空间</n-button>
                <n-button
                  v-if="imagePreviewUrl && !isCadGeometry"
                  size="small"
                  :type="drawMode ? 'primary' : 'default'"
                  @click="toggleDrawMode"
                >
                  {{ drawMode ? '退出手绘' : '添加空间（手绘）' }}
                </n-button>
                <span v-if="drawMode" class="hint-text">
                  在左侧图上拖拽框选新空间，松手自动新增一行；按 ESC 或再次点击按钮退出手绘。
                </span>
              </n-space>
              <!-- 原始阅览图模式：家具编辑锁定提示（仅供参考） -->
              <n-alert v-if="isSceneChannel && referenceViewActive" type="info" :show-icon="true">
                当前为原始阅览图（仅供参考）：家具点选与编辑暂不可用，切回「CAD 规范图（可点选）」后恢复。
              </n-alert>
              <!-- 家具校正面板（仅 CAD Scene 通道；与画布双向联动，本地编辑后统一保存） -->
              <FurniturePanel
                v-if="isSceneChannel"
                :furniture="furniture"
                :rooms="furnitureRoomOptions"
                :drawing-bounds="drawingBounds"
                :selected-furniture-key="selectedFurnitureKey"
                :unit-pending="unitPending"
                :processing="sceneProcessing"
                :readonly="furniturePanelReadonly"
                :dirty="furnitureDirty"
                :saving="savingFurniture"
                :add-canvas-mode="addFurnitureMode"
                :can-add-on-canvas="canAddFurnitureOnCanvas"
                :unconfirmed-count="unconfirmedFurnitureCount"
                @update:selected-furniture-key="handleSelectFurnitureFromList"
                @mutated="touchFurniture"
                @remove="removeFurniture"
                @split="splitFurniture"
                @merge="mergeFurniture"
                @confirm="confirmFurnitureItem"
                @unconfirm="unconfirmFurnitureItem"
                @confirm-all="confirmAllFurniture"
                @add-manual="addFurniture(null)"
                @toggle-add-canvas="toggleAddFurnitureMode"
                @save="saveFurniture"
              />
            </div>
          </div>
          <n-space v-if="!readonlyMode" align="center">
            <!-- CAD Scene 通道：保存仅写入工作版（保存≠生效），激活是独立按钮；视觉通道：legacy 确认流 -->
            <n-button
              v-if="isSceneChannel"
              type="primary"
              :loading="savingSceneRooms"
              :disabled="!sceneEditable"
              @click="handleSaveRooms"
            >
              保存修改
            </n-button>
            <n-button v-else type="primary" :loading="confirming" @click="handleSaveRooms">
              确认识别结果
            </n-button>
            <n-button v-if="canEnterScheme" type="primary" secondary @click="advanceAfterActivation">
              进入搭配生成
            </n-button>
            <n-button quaternary @click="resetAll">重新开始</n-button>
            <span v-if="isSceneChannel && revisionStatus !== 'ACTIVE'" class="hint-text">
              保存仅写入当前工作版本；在上方状态条完成激活后成为业务事实。
            </span>
          </n-space>
        </n-space>
      </n-card>

      <!-- 步骤 3：搭配生成 -->
      <FloorPlanSchemeStep
        v-if="currentStep === 3"
        v-model:current-step="currentStep"
        v-model:target-room-ids="targetRoomIds"
        v-model:style-preference="stylePreference"
        v-model:budget-limit="budgetLimit"
        v-model:sofa-wall="sofaWall"
        :is-manual-flow="isManualFlow"
        :is-manual-geometry="isManualGeometry"
        :readonly-mode="readonlyMode"
        :generating="generating"
        :can-generate="canGenerate"
        :target-room-options="targetRoomOptions"
        :style-options="styleOptions"
        :handle-generate-scheme="handleGenerateScheme"
      />

      <!-- 步骤 4：完成 -->
      <FloorPlanResultStep
        v-if="currentStep === 4"
        :is-manual-flow="isManualFlow"
        :scheme-id="schemeId"
        :can-show-placement="canShowPlacement"
        :placement-loading="placementLoading"
        :placement-groups="placementGroups"
        :editor-image-url="editorImageUrl"
        :go-scheme-detail="goSchemeDetail"
        :adding-to-basket="addingToBasket"
        :handle-add-scheme-to-basket="handleAddSchemeToBasket"
        :reset-all="resetAll"
      />
    </n-space>

    <!-- 步骤 2 全屏精细编辑：内嵌同一编辑器组件，rooms/选中/标定比例均为宿主状态，关闭回到原布局不丢状态 -->
    <n-modal
      v-model:show="editorMaximized"
      preset="card"
      title="图纸精细编辑"
      style="width: 95vw; max-width: 95vw;"
      :bordered="false"
    >
      <FloorPlanEditor
        v-if="editorImageUrl"
        class="room-editor-modal"
        :image-url="editorImageUrl"
        :readonly="editorReadonly"
        v-model:selected-local-id="selectedLocalId"
        v-model:draw-mode="drawMode"
        :mm-per-px="mmPerPx"
        :calib-segments="calibSegments"
        :drawing-bounds="drawingBounds"
        :rooms="rooms"
        :draw-button="true"
        :maximized="true"
        :auto-calib-available="hasScaleCandidates"
        :furniture="furniture"
        v-model:selected-furniture-key="selectedFurnitureKey"
        :add-furniture-mode="addFurnitureMode"
        :scene-candidates="editorSceneCandidates"
        :focus-normalized="furnitureFocus"
        @update:calib-segments="handleUpdateCalibSegments"
        @add-box="handleAddBox"
        @exit-draw="drawMode = false"
        @toggle-maximize="editorMaximized = false"
        @room-mutated="handleRoomMutated"
        @open-auto-calib="autoCalibModalVisible = true"
        @add-furniture="handleAddFurnitureAt"
        @exit-add-furniture="addFurnitureMode = false"
        @scene-candidate-click="openSceneModal"
      />
    </n-modal>

    <!-- 选择标定基准（比例建议 status=candidates：图上多个标注互不一致，由用户选可信基准） -->
    <n-modal
      v-model:show="autoCalibModalVisible"
      preset="card"
      title="选择标定基准"
      style="width: 480px; max-width: 90vw;"
      :bordered="false"
    >
      <n-space vertical :size="12">
        <p class="hint-text">
          图上多个尺寸标注互相不一致，请选择一个可信的标注作为比例基准；也可以关闭后手动画线标定。
        </p>
        <div
          v-for="c in scaleCandidates"
          :key="c.label"
          class="scale-candidate"
          @click="pickScaleCandidate(c)"
        >
          <span class="scale-candidate-label">{{ c.label }}</span>
          <span v-if="c.agreed" class="scale-candidate-agreed">与其他标注一致</span>
          <span class="rsdp-mono hint-text">{{ c.dimensionText ?? '-' }}</span>
          <span class="hint-text">1px ≈ {{ c.mmPerPx.toFixed(2) }}mm</span>
        </div>
        <n-button size="small" style="align-self: flex-start;" @click="autoCalibModalVisible = false">
          手动画线标定
        </n-button>
      </n-space>
    </n-modal>

    <!-- 切换目标场景（多候选 CAD：列表选择 + 画布虚线框联动高亮；切换生成新版本并重新解析） -->
    <n-modal
      v-model:show="sceneModalVisible"
      preset="card"
      title="切换目标场景"
      style="width: 640px; max-width: 92vw;"
      :bordered="false"
    >
      <n-space vertical :size="12">
        <p class="hint-text">
          本 CAD 发现 {{ targetSceneCandidates.length }} 个可选场景（图纸上的虚线框即各候选范围）。切换后将以所选场景生成新版本并重新解析；旧版本与其确认结果保留可追溯，新版本需重新确认空间与家具。
        </p>
        <div
          v-for="candidate in targetSceneCandidates"
          :key="candidate.targetId"
          class="scene-candidate"
          :class="{ active: sceneModalTargetId === candidate.targetId }"
          @click="sceneModalTargetId = candidate.targetId"
        >
          <div class="scene-candidate-head">
            <span class="rsdp-mono">{{ candidate.targetId }}</span>
            <n-tag v-if="candidate.recommended" size="tiny" type="success" :bordered="false">★ 推荐</n-tag>
            <n-tag v-if="targetScene?.targetId === candidate.targetId" size="tiny" type="info" :bordered="false">
              当前
            </n-tag>
            <span class="hint-text">{{ candidate.sourceSpace }}</span>
            <span v-if="candidate.score != null" class="hint-text">评分 {{ (candidate.score * 100).toFixed(0) }}%</span>
          </div>
          <div v-if="candidate.reasons.length > 0" class="hint-text">
            依据：{{ candidate.reasons.map(sceneCandidateReasonText).join('、') }}
          </div>
          <div class="hint-text rsdp-mono">
            范围：{{ Math.round(candidate.bounds.maxX - candidate.bounds.minX) }}×{{ Math.round(candidate.bounds.maxY - candidate.bounds.minY) }}mm
          </div>
        </div>
        <n-space>
          <n-button
            type="primary"
            :loading="switchingScene"
            :disabled="!sceneModalTargetId || sceneModalTargetId === targetScene?.targetId"
            @click="confirmSwitchScene"
          >
            切换并重新解析
          </n-button>
          <n-button quaternary @click="sceneModalVisible = false">取消</n-button>
        </n-space>
      </n-space>
    </n-modal>
  </PageContainer>
</template>

<style scoped src="../styles/views/FloorPlanEntryView.css"></style>
