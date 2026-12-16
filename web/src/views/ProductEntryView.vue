<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted, watch } from 'vue'
import axios from 'axios'
import { useRouter } from 'vue-router'
import {
  NCard,
  NButton,
  NSpace,
  NAlert,
  NProgress,
  NUpload,
  NSpin,
  NTag,
  NImage,
  NDescriptions,
  NDescriptionsItem,
  NSelect,
  NModal,
  NCheckbox,
  NInput,
  useDialog,
  useMessage,
  type UploadFileInfo
} from 'naive-ui'
import { uploadProductImages, patchProductSixDimTag, detectProductRegions, entryByRegions } from '@/api/product'
import StatusPill from '@/components/StatusPill.vue'
import type { RegionProduct, RegionSelection } from '@/api/product'
import { listDicts } from '@/api/dict'
import { useTaskPolling, TASK_TERMINAL_STATUSES } from '@/composables/useTaskPolling'
import { useUserStore } from '@/stores/user'
import type { TaskItem } from '@/types/task'
import type { DictItem } from '@/types/dict'
import type { OcrResult } from '@/types/product'
import SixDimFields from '@/components/product/SixDimFields.vue'
import { getSixDimSchema } from '@/utils/sixDimLabels'
import ProductSubjectPicker from '@/components/product/ProductSubjectPicker.vue'

const router = useRouter()
const message = useMessage()
const dialog = useDialog()
const userStore = useUserStore()

/** localStorage 键按用户名隔离（换账号互不可见，避免他账号任务被误标失败） */
function tasksStorageKey() {
  return `rsdp:product-entry:tasks:${userStore.userInfo?.username ?? 'anonymous'}`
}
/** 持久化容量封顶：最多保留最近 50 条，且丢弃 7 天前的任务 */
const MAX_STORED_TASKS = 50
const STORE_TTL_MS = 7 * 24 * 60 * 60 * 1000

const fileList = ref<UploadFileInfo[]>([])
const taskList = ref<TaskItem[]>([])
const uploading = ref(false)
const errorMessage = ref('')
const categoryCode = ref<string | null>(null)
const description = ref('')
const dimensions = ref('')
watch(() => fileList.value.length, count => {
  if (!count) {
    description.value = ''
    dimensions.value = ''
  }
})
const categoryOptions = ref<DictItem[]>([])

const sixDimSaving = ref<Record<string, boolean>>({})

function taskCategory(task: TaskItem): string | null {
  return typeof task.result.categoryCode === 'string' ? task.result.categoryCode : (task.categoryCode ?? categoryCode.value)
}

function taskTags(task: TaskItem): Record<string, string | string[]> {
  return (task.result.sixDimTags as Record<string, string | string[]> | undefined) ?? {}
}

async function handleSixDimChange(task: TaskItem, dimKey: string, values: string[]) {
  if (sixDimSaving.value[task.taskId]) return
  sixDimSaving.value[task.taskId] = true
  try {
    await patchProductSixDimTag(task.rspuId, dimKey, values)
    task.result.sixDimTags = { ...taskTags(task), [dimKey]: values }
    saveTasks()
    const label = getSixDimSchema(taskCategory(task) ?? undefined).dims[dimKey]?.label ?? dimKey
    message.success('已修正「' + label + '」')
  } catch (e) {
    message.error(e instanceof Error ? e.message : '六维标签修正失败')
  } finally {
    sixDimSaving.value[task.taskId] = false
  }
}

const selectedFiles = computed(() =>
  fileList.value.map(item => item.file).filter((f): f is File => f !== null)
)
const subjectImage = ref<File | null>(null)
watch(() => selectedFiles.value[0], () => {
  subjectImage.value = null
  errorMessage.value = ''
})

// ---------- 一图多产品拆分导入 ----------
/** 拆分确认弹窗可见性。 */
const splitVisible = ref(false)
/** 区域检测中。 */
const splitDetecting = ref(false)
/** 拆分提交中。 */
const splitSubmitting = ref(false)
/** 原图本地预览 URL。 */
const splitImageUrl = ref('')
/** 检测到的产品区域（含勾选/可编辑品名与品类）。 */
const splitRegions = ref<Array<RegionProduct & { checked: boolean; productName: string; categoryCode: string | null }>>([])
/** 拆分检测/提交请求的中断控制器（弹窗关闭或组件卸载时 abort，避免回调写已卸载状态）。 */
let splitAbortController: AbortController | null = null

/** 检测图内多个产品区域并打开确认弹窗。 */
async function handleDetectRegions() {
  const file = selectedFiles.value[0]
  if (!file) return
  splitDetecting.value = true
  splitAbortController = new AbortController()
  try {
    const regions = await detectProductRegions(file, splitAbortController.signal)
    if (!regions || regions.length === 0) {
      message.warning('未检测到可拆分的产品区域，可直接整图录入')
      return
    }
    if (regions.length === 1) {
      message.info('图中只检测到 1 个产品，建议直接整图录入')
    }
    splitImageUrl.value = URL.createObjectURL(file)
    splitRegions.value = regions.map(r => ({
      ...r,
      checked: true,
      productName: r.nearbyText?.productName ?? '',
      categoryCode: r.estimatedCategory ?? null
    }))
    splitVisible.value = true
  } catch (e) {
    if (!axios.isCancel(e)) {
      message.error(e instanceof Error ? e.message : '区域检测失败')
    }
  } finally {
    splitDetecting.value = false
    splitAbortController = null
  }
}

/** 确认拆分：每个勾选区域独立裁剪建档。 */
async function handleSplitSubmit() {
  const file = selectedFiles.value[0]
  if (!file) return
  const chosen = splitRegions.value.filter(r => r.checked)
  if (chosen.length === 0) {
    message.warning('请至少勾选一个产品区域')
    return
  }
  splitSubmitting.value = true
  splitAbortController = new AbortController()
  try {
    const selections: RegionSelection[] = chosen.map(r => ({
      bbox: r.bbox,
      categoryCode: r.categoryCode ?? undefined,
      productName: r.productName || undefined,
      dimensionText: r.nearbyText?.dimensionText ?? undefined
    }))
    const results = await entryByRegions(file, selections, splitAbortController.signal)
    // 收集式返回（5.1）：与输入区域同序，逐项成败——部分失败不再整单 500
    const succeeded = results.filter(r => r.success !== false)
    const failed = results.filter(r => r.success === false)
    succeeded.forEach((result, i) => {
      taskList.value.unshift({
        taskId: result.taskId,
        rspuId: result.rspuId,
        categoryCode: chosen[(result.region ?? i + 1) - 1]?.categoryCode ?? undefined,
        fileName: `拆分区域 ${result.region ?? i + 1}：${chosen[(result.region ?? i + 1) - 1]?.productName || '未命名'}`,
        imageIds: result.imageIds,
        status: 'pending',
        progress: 0,
        result: {},
        errorMessage: ''
      })
    })
    saveTasks()
    closeSplit()
    fileList.value = []
    if (failed.length > 0) {
      message.warning(
        `已按 ${succeeded.length} 个区域创建录入任务，${failed.length} 个失败：`
        + failed.map(f => `区域${f.region}（${f.reason || '未知原因'}）`).join('；'),
        { duration: 8000 }
      )
    } else {
      message.success(`已按 ${succeeded.length} 个区域创建录入任务`)
    }
    await pollAllTasks()
    saveTasks()
    ensurePolling()
  } catch (e) {
    if (!axios.isCancel(e)) {
      message.error(e instanceof Error ? e.message : '拆分导入失败')
    }
  } finally {
    splitSubmitting.value = false
    splitAbortController = null
  }
}

/** 关闭拆分弹窗并释放预览 URL。 */
function closeSplit() {
  splitAbortController?.abort()
  splitAbortController = null
  splitVisible.value = false
  if (splitImageUrl.value) {
    URL.revokeObjectURL(splitImageUrl.value)
    splitImageUrl.value = ''
  }
  splitRegions.value = []
}

const hasSelectedFiles = computed(() => selectedFiles.value.length > 0)
const hasTasks = computed(() => taskList.value.length > 0)
const terminalStatuses = TASK_TERMINAL_STATUSES
const pendingTaskCount = computed(
  () => taskList.value.filter(t => !terminalStatuses.includes(t.status)).length
)

let uploadAbortController: AbortController | null = null
let viewUnmounted = false

// 任务轮询统一走 useTaskPolling（批量接口一轮一请求 + 代际令牌 + pollError 独立字段，轮询错误不再误置 failed）
const { ensurePolling, stopPolling, pollAllTasks } = useTaskPolling({
  tasks: taskList,
  onAfterPoll: saveTasks
})

function saveTasks() {
  try {
    const cutoff = Date.now() - STORE_TTL_MS
    // 容量封顶：丢弃 7 天前的任务（createdAt 缺失的保留），最多保留最近 50 条（列表新任务在前）
    const pruned = taskList.value
      .filter(t => !t.createdAt || new Date(t.createdAt).getTime() >= cutoff)
      .slice(0, MAX_STORED_TASKS)
    localStorage.setItem(tasksStorageKey(), JSON.stringify(pruned))
  } catch (e) {
    console.error('保存任务列表失败', e)
  }
}

function loadTasks() {
  try {
    const raw = localStorage.getItem(tasksStorageKey())
    if (raw) {
      taskList.value = JSON.parse(raw)
      if (pendingTaskCount.value > 0) {
        ensurePolling()
      }
    }
  } catch (e) {
    console.error('恢复任务列表失败', e)
  }
}

function clearStoredTasks() {
  try {
    localStorage.removeItem(tasksStorageKey())
  } catch (e) {
    console.error('清除任务列表失败', e)
  }
}

async function loadCategoryDicts() {
  try {
    categoryOptions.value = await listDicts('category')
  } catch (e) {
    console.error('加载品类字典失败', e)
  }
}

const MAX_FILE_SIZE_BYTES = 10 * 1024 * 1024
const MAX_FILE_COUNT = 8
const ALLOWED_IMAGE_TYPES = ['image/jpeg', 'image/png', 'image/gif', 'image/webp', 'image/bmp', 'image/svg+xml']

function isImageFile(file: File): boolean {
  // 浏览器通过文件头或扩展名推断的 MIME 类型必须以 image/ 开头
  // 额外白名单兜底部分特殊图片类型（如 svg 在某些浏览器中可能识别为 image/svg+xml）
  return file.type.startsWith('image/') || ALLOWED_IMAGE_TYPES.includes(file.type)
}

async function handleStartUpload() {
  const files = selectedFiles.value
  if (files.length === 0) {
    errorMessage.value = '请先选择图片文件'
    return
  }

  if (files.length > MAX_FILE_COUNT) {
    errorMessage.value = `单次最多上传 ${MAX_FILE_COUNT} 张图片，当前已选择 ${files.length} 张`
    return
  }

  const oversizedFiles = files.filter(f => f.size > MAX_FILE_SIZE_BYTES)
  if (oversizedFiles.length > 0) {
    errorMessage.value = `以下文件超过 10MB：${oversizedFiles.map(f => f.name).join('、')}`
    return
  }

  const invalidTypeFiles = files.filter(f => !isImageFile(f))
  if (invalidTypeFiles.length > 0) {
    errorMessage.value = `以下文件不是图片：${invalidTypeFiles.map(f => f.name).join('、')}`
    return
  }

  errorMessage.value = ''
  uploading.value = true
  uploadAbortController = new AbortController()

  try {
    await doUpload(false)
  } catch (e) {
    if (axios.isCancel(e)) {
      errorMessage.value = '上传已取消'
    } else {
      const msg = e instanceof Error ? e.message : '上传失败'
      // 图片内容查重命中：提示已录入产品，用户可选择"仍然导入"强制继续
      if (msg.includes('已录入过')) {
        dialog.warning({
          title: '发现重复图片',
          content: msg,
          positiveText: '仍然导入',
          negativeText: '取消',
          onPositiveClick: async () => {
            // 弹窗回调执行时 handleStartUpload 的 finally 已把 controller 置 null，
            // 必须重建，否则重试请求无法取消；页面已卸载则不再重试（避免轮询链无人停止）
            if (viewUnmounted) return
            uploading.value = true
            uploadAbortController = new AbortController()
            try {
              await doUpload(true)
            } catch (retryError) {
              errorMessage.value = retryError instanceof Error ? retryError.message : '上传失败'
            } finally {
              uploading.value = false
              uploadAbortController = null
            }
          }
        })
      } else {
        errorMessage.value = msg
      }
    }
  } finally {
    uploading.value = false
    uploadAbortController = null
  }
}

/** 执行实际上传（force=true 跳过后端图片内容查重）。 */
async function doUpload(force: boolean) {
  const files = selectedFiles.value
  const result = await uploadProductImages(
    files,
    categoryCode.value ?? undefined,
    uploadAbortController?.signal,
    force,
    { description: description.value, dimensions: dimensions.value, subjectImage: subjectImage.value }
  )

  const newTask: TaskItem = {
    taskId: result.taskId,
    rspuId: result.rspuId,
    categoryCode: categoryCode.value ?? undefined,
    fileName: files.length === 1 ? files[0].name : `${files[0].name} 等 ${files.length} 张`,
    imageIds: result.imageIds,
    status: 'pending',
    progress: 0,
    result: {},
    errorMessage: ''
  }

  // 新任务放到列表前面，方便看最新追加的
  taskList.value.unshift(newTask)
  saveTasks()

  // 清空已选文件，允许继续选择下一批
  fileList.value = []

  // 立即轮询一次，然后开启定时轮询
  await pollAllTasks()
  saveTasks()
  ensurePolling()
}

function clearAll() {
  // 有进行中任务时二次确认：后台任务仍将继续，清空后本页无法再查看进度
  if (pendingTaskCount.value > 0) {
    dialog.warning({
      title: '确认清空记录',
      content: `还有 ${pendingTaskCount.value} 个产品正在识别中，后台任务仍将继续，清空后将无法在本页查看进度。`,
      positiveText: '仍然清空',
      negativeText: '取消',
      onPositiveClick: doClearAll
    })
    return
  }
  doClearAll()
}

function doClearAll() {
  fileList.value = []
  taskList.value = []
  errorMessage.value = ''
  stopPolling()
  clearStoredTasks()
}

function handleBeforeUnload(e: BeforeUnloadEvent) {
  if (uploading.value || pendingTaskCount.value > 0) {
    e.preventDefault()
    e.returnValue = ''
  }
}

onMounted(() => {
  loadCategoryDicts()
  loadTasks()
  window.addEventListener('beforeunload', handleBeforeUnload)
})

onUnmounted(() => {
  viewUnmounted = true
  stopPolling()
  uploadAbortController?.abort()
  splitAbortController?.abort()
  window.removeEventListener('beforeunload', handleBeforeUnload)
})

function statusText(status: TaskItem['status']) {
  switch (status) {
    case 'pending':
      return '等待中'
    case 'processing':
      return '识别中'
    case 'done':
      return '已完成'
    case 'partial_success':
      return '部分成功'
    case 'failed':
      return '失败'
    default:
      return '未知'
  }
}

function goToProduct(rspuId: string) {
  router.push(`/products/${rspuId}`)
}

function getOcr(task: TaskItem): OcrResult | undefined {
  const ocr = task.result?.ocr
  return ocr && typeof ocr === 'object' ? (ocr as OcrResult) : undefined
}

function formatDimensions(ocr?: OcrResult): string {
  const d = ocr?.dimensions
  if (!d || (d.w == null && d.d == null && d.h == null)) return '-'
  const parts = [d.w, d.d, d.h].filter(v => v != null)
  return parts.length > 0 ? `${parts.join(' × ')} ${d.unit || 'mm'}` : '-'
}

function formatPrice(ocr?: OcrResult): string {
  if (ocr?.price != null && ocr.price > 0) {
    return `¥${ocr.price}`
  }
  if (ocr?.priceText) {
    return ocr.priceText
  }
  return '-'
}
</script>

<template>
  <n-space vertical style="padding: 24px;">
    <n-card title="新品录入">
      <n-space vertical>
        <n-upload
          :default-upload="false"
          v-model:file-list="fileList"
          :disabled="uploading || splitDetecting"
          accept="image/*"
          :max="8"
          multiple
        >
          <n-button>选择产品图片</n-button>
        </n-upload>

        <n-space v-if="hasSelectedFiles" vertical>
          <ProductSubjectPicker
            v-model="subjectImage" :source="selectedFiles[0]" :disabled="uploading || splitDetecting"
          />
          <label for="entry-description">商品说明（选填）</label>
          <n-input
            v-model:value="description" type="textarea" :input-props="{ id: 'entry-description' }"
            :autosize="{ minRows: 2, maxRows: 5 }" :maxlength="2000" show-count :disabled="uploading"
            placeholder="例如：会议椅，张拉网背、固定扶手、弓形钢架。请勿填写联系方式或报价。"
          />
          <label for="entry-dimensions">单一成品尺寸（毫米，选填）</label>
          <n-input
            v-model:value="dimensions" :input-props="{ id: 'entry-dimensions' }" :maxlength="64"
            :disabled="uploading" placeholder="宽×深×高，例如 600×675×895-965，圆形可填 Φ800×740"
          />
          <span style="color: var(--n-text-color-3); font-size: 13px">
            “开始识别”会保存说明和尺寸，并将提取的属性词和尺寸用于 AI 识别。填写尺寸后按该规格建一个变体。拆分多产品时不使用这些资料。
          </span>
        </n-space>
        <n-space v-if="hasSelectedFiles" align="center">
          <span>已选择 {{ selectedFiles.length }} 张图片</span>
          <n-select
            v-model:value="categoryCode"
            :options="categoryOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="选择品类（留空由 AI 自动识别）"
            clearable
            style="width: 180px;"
          />
          <n-button
            type="primary"
            :loading="uploading"
            :disabled="uploading || splitDetecting"
            @click="handleStartUpload"
          >
            开始识别
          </n-button>
          <n-button
            v-if="selectedFiles.length === 1 && !subjectImage"
            :loading="splitDetecting"
            :disabled="uploading"
            @click="handleDetectRegions"
          >
            拆分图内多产品
          </n-button>
        </n-space>

        <n-alert v-if="errorMessage" type="error" :show-icon="true">
          {{ errorMessage }}
        </n-alert>

        <n-alert
          v-if="pendingTaskCount > 0"
          type="info"
          :show-icon="true"
          style="margin-top: 8px;"
        >
          还有 {{ pendingTaskCount }} 个产品正在识别中，您可以继续选择图片追加录入。
        </n-alert>

        <n-space v-if="hasTasks" justify="end">
          <n-button size="small" :disabled="uploading || splitDetecting" @click="clearAll">清空记录</n-button>
        </n-space>

        <n-card
          v-for="task in taskList"
          :key="task.taskId"
          :title="task.fileName"
          style="margin-top: 12px;"
          size="small"
        >
          <n-space vertical>
            <n-space align="center" justify="space-between">
              <n-space align="center">
                <n-spin v-if="task.status === 'pending' || task.status === 'processing'" size="small" />
                <span>
                  任务：{{ task.taskId }} / RSPU：
                  <n-button
                    text
                    tag="a"
                    type="primary"
                    @click="goToProduct(task.rspuId)"
                  >
                    {{ task.rspuId }}
                  </n-button>
                </span>
              </n-space>
              <StatusPill :value="task.status" :label="statusText(task.status)" />
            </n-space>

            <n-progress
              type="line"
              :percentage="task.progress"
              :status="task.status === 'failed' ? 'error' : task.status === 'done' ? 'success' : 'default'"
            />

            <n-alert v-if="task.status === 'failed'" type="error" :show-icon="true">
              {{ task.errorMessage }}
            </n-alert>

            <n-alert v-if="task.pollError" type="warning" :show-icon="false">
              进度查询异常：{{ task.pollError }}（不影响后台识别，稍后自动恢复）
            </n-alert>

            <n-alert v-if="task.status === 'partial_success'" type="warning" :show-icon="true">
              {{ task.errorMessage || 'AI 识别完成，但向量未成功写入，以图搜图可能不可用' }}
            </n-alert>

            <n-space
              v-if="task.imageIds && task.imageIds.length > 0"
              align="center"
              style="margin-top: 8px;"
            >
              <n-image
                v-for="imageId in task.imageIds"
                :key="imageId"
                :src="`/api/v1/images/${imageId}`"
                width="80"
                height="80"
                object-fit="cover"
                style="border-radius: 4px;"
              />
            </n-space>

            <n-card
              v-if="(task.status === 'done' || task.status === 'partial_success') && task.result"
              title="AI 识别结果"
              size="small"
            >
              <n-descriptions bordered :column="2" size="small">
                <n-descriptions-item label="风格">
                  {{ task.result.style || '-' }}
                </n-descriptions-item>
                <n-descriptions-item label="置信度">
                  <n-tag
                    :type="task.result.confidence === 'high'
                      ? 'success'
                      : task.result.confidence === 'mid'
                        ? 'warning'
                        : 'default'"
                    size="small"
                  >
                    {{ task.result.confidence || '-' }}
                  </n-tag>
                </n-descriptions-item>
                <n-descriptions-item label="主色">
                  {{ task.result.colorPrimaryName || '-' }}
                </n-descriptions-item>
                <n-descriptions-item label="材质">
                  {{ Array.isArray(task.result.materialTags) ? task.result.materialTags.join('、') : '-' }}
                </n-descriptions-item>
                <n-descriptions-item label="场景">
                  {{ Array.isArray(task.result.sceneTags) ? task.result.sceneTags.join('、') : '-' }}
                </n-descriptions-item>
                <n-descriptions-item label="六维标签">
                  <SixDimFields
                    :category-code="taskCategory(task)"
                    :product-type-code="typeof task.result.productTypeCode === 'string' ? task.result.productTypeCode : undefined"
                    :model-value="taskTags(task)"
                    :disabled="!!sixDimSaving[task.taskId]"
                    @change="(key, values) => handleSixDimChange(task, key, values)"
                  />
                </n-descriptions-item>
              </n-descriptions>
            </n-card>

            <n-card
              v-if="task.status === 'done' && getOcr(task)"
              title="OCR 识别结果"
              size="small"
            >
              <n-descriptions bordered :column="2" size="small">
                <n-descriptions-item label="产品名称">
                  <template v-if="getOcr(task)?.productName">
                    {{ getOcr(task)?.productName }}
                  </template>
                  <template v-else-if="task.result?.productName">
                    {{ task.result.productName }}
                    <n-tag size="tiny" type="info" style="margin-left: 4px;">按品类</n-tag>
                  </template>
                  <template v-else>-</template>
                </n-descriptions-item>
                <n-descriptions-item label="型号">
                  {{ getOcr(task)?.modelNumber || '-' }}
                </n-descriptions-item>
                <n-descriptions-item label="品牌">
                  {{ getOcr(task)?.brand || '-' }}
                </n-descriptions-item>
                <n-descriptions-item label="工厂">
                  {{ getOcr(task)?.factoryName || '-' }}
                </n-descriptions-item>
                <n-descriptions-item label="尺寸">
                  {{ formatDimensions(getOcr(task)) }}
                </n-descriptions-item>
                <n-descriptions-item label="价格">
                  {{ formatPrice(getOcr(task)) }}
                </n-descriptions-item>
                <n-descriptions-item label="材质说明">
                  {{ getOcr(task)?.materialDescription || '-' }}
                </n-descriptions-item>
                <n-descriptions-item label="颜色文字">
                  {{ getOcr(task)?.colorText || '-' }}
                </n-descriptions-item>
                <n-descriptions-item label="交期">
                  {{ getOcr(task)?.otherInfo?.leadTimeDays != null ? `${getOcr(task)?.otherInfo?.leadTimeDays} 天` : '-' }}
                </n-descriptions-item>
                <n-descriptions-item label="MOQ">
                  {{ getOcr(task)?.otherInfo?.moq || '-' }}
                </n-descriptions-item>
                <n-descriptions-item label="质保">
                  {{ getOcr(task)?.otherInfo?.warranty || '-' }}
                </n-descriptions-item>
                <n-descriptions-item label="净重">
                  {{ getOcr(task)?.otherInfo?.netWeightKg != null ? `${getOcr(task)?.otherInfo?.netWeightKg} kg` : '-' }}
                </n-descriptions-item>
              </n-descriptions>
            </n-card>
          </n-space>
        </n-card>
      </n-space>
    </n-card>

    <!-- 一图多产品拆分确认弹窗 -->
    <n-modal v-model:show="splitVisible" preset="card" title="拆分图内多产品" style="width: 900px;" @after-leave="closeSplit">
      <div class="split-layout">
        <div class="split-image-wrap">
          <img :src="splitImageUrl" class="split-image" alt="原图">
          <div
            v-for="(r, i) in splitRegions"
            :key="i"
            class="split-box"
            :class="{ unchecked: !r.checked }"
            :style="{
              left: r.bbox.x * 100 + '%',
              top: r.bbox.y * 100 + '%',
              width: r.bbox.width * 100 + '%',
              height: r.bbox.height * 100 + '%'
            }"
          >
            <span class="split-box-label">{{ i + 1 }}</span>
          </div>
        </div>
        <div class="split-list">
          <div v-for="(r, i) in splitRegions" :key="i" class="split-item">
            <n-checkbox v-model:checked="r.checked" style="flex-shrink: 0;">
              产品 {{ i + 1 }}
            </n-checkbox>
            <n-input v-model:value="r.productName" size="small" placeholder="产品名（可选）" style="flex: 1;" />
            <n-select
              v-model:value="r.categoryCode"
              :options="categoryOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
              placeholder="品类"
              clearable
              size="small"
              style="width: 130px; flex-shrink: 0;"
            />
          </div>
          <n-alert type="info" :show-icon="true" style="margin-top: 8px;">
            每个勾选的区域将独立裁剪并创建自己的产品（各自识别、各自编码）。
          </n-alert>
        </div>
      </div>
      <template #footer>
        <n-space justify="end">
          <n-button @click="closeSplit">取消</n-button>
          <n-button type="primary" :loading="splitSubmitting" @click="handleSplitSubmit">
            确认拆分导入（{{ splitRegions.filter(r => r.checked).length }} 个产品）
          </n-button>
        </n-space>
      </template>
    </n-modal>
  </n-space>
</template>

<style scoped>
.split-layout {
  display: flex;
  gap: 16px;
}

.split-image-wrap {
  position: relative;
  flex: 1;
  min-width: 0;
  background: #f5f5f5;
  border-radius: 8px;
  overflow: hidden;
}

.split-image {
  display: block;
  width: 100%;
}

.split-box {
  position: absolute;
  border: 2px solid #2080f0;
  border-radius: 4px;
  background: rgba(32, 128, 240, 0.08);
}

.split-box.unchecked {
  border-color: #c0c4cc;
  background: rgba(0, 0, 0, 0.04);
}

.split-box-label {
  position: absolute;
  top: -10px;
  left: -10px;
  width: 22px;
  height: 22px;
  border-radius: 50%;
  background: #2080f0;
  color: #fff;
  font-size: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
}

.split-box.unchecked .split-box-label {
  background: #c0c4cc;
}

.split-list {
  width: 320px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.split-item {
  display: flex;
  align-items: center;
  gap: 8px;
}

.six-dim-edit-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 6px 12px;
  width: 100%;
}

.six-dim-edit-item {
  display: flex;
  align-items: center;
  gap: 8px;
}

.six-dim-edit-label {
  flex-shrink: 0;
  min-width: 88px;
  font-size: 12px;
  color: #606266;
}
</style>
