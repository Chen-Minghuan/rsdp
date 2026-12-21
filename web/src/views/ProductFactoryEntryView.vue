<script setup lang="ts">
import { ref, computed, watch, onMounted, onUnmounted } from 'vue'
import { useRouter, onBeforeRouteLeave } from 'vue-router'
import {
  NCard,
  NButton,
  NSpace,
  NForm,
  NFormItem,
  NInput,
  NInputNumber,
  NSelect,
  NUpload,
  NSteps,
  NStep,
  NAlert,
  NModal,
  useMessage
} from 'naive-ui'
import type { UploadFileInfo, FormRules } from 'naive-ui'
import { factoryEntry } from '@/api/product'
import SixDimFields from '@/components/product/SixDimFields.vue'
import { changeEntryType, entrySixDimPayload } from '@/utils/entrySixDim'
import { listDicts } from '@/api/dict'
import { useEntryPositioning } from '@/composables/useEntryPositioning'
import { useUserStore } from '@/stores/user'
import { ROLES } from '@/utils/constants'
import type { DictItem } from '@/types/dict'

const router = useRouter()
const message = useMessage()
const userStore = useUserStore()

const currentStep = ref<number>(1)
const submitting = ref(false)
const errorMessage = ref('')
const showSuccessModal = ref(false)
const createdRspuId = ref('')
const sixDimWarning = ref('')

const MAX_IMAGE_SIZE_BYTES = 10 * 1024 * 1024
const ALLOWED_IMAGE_TYPES = ['image/jpeg', 'image/png', 'image/webp']
const MAX_IMAGE_COUNT = 10

const categoryOptions = ref<DictItem[]>([])
const sceneOptions = ref<DictItem[]>([])
const materialOptions = ref<DictItem[]>([])
const fabricOptions = ref<DictItem[]>([])
const productLevelOptions = ref<DictItem[]>([])

const fileList = ref<UploadFileInfo[]>([])
let lastSubmission: { signature: string; requestId: string } | undefined

const form = ref({
  // RSPU
  categoryCode: null as string | null,
  productTypeCode: '',
  sixDimTags: {} as Record<string, string[]>,
  positioningLabel: null as string | null,
  productName: '',
  externalCode: '',
  colorPrimaryName: null as string | null,
  materialTags: [] as string[],
  fabricTags: [] as string[],
  sceneTags: [] as string[],
  productLevel: null as string | null,
  warrantyYears: null as number | null,

  // 变体
  variantDisplayName: '',
  sizeCode: null as string | null,
  dimensions: null as string | null,
  colorCode: null as string | null,
  variantMaterialCode: null as string | null,
  materialMix: [] as string[],

  // RSKU
  factoryCode: null as string | null,
  factorySku: null as string | null,
  factoryPrice: null as number | null,
  moq: null as number | null,
  leadTimeDays: null as number | null,
  shippingFrom: '',
  diffNotes: '',
  quoteConfidence: null as string | null
})

/** 报价置信度选项（字典 quote_confidence：high/mid/low） */
const quoteConfidenceOptions = [
  { label: '高', value: 'high' },
  { label: '中', value: 'mid' },
  { label: '低', value: 'low' }
]

const factoryOptions = computed(() => {
  const codes = userStore.userInfo?.factoryCodes || []
  return codes.map(code => ({ label: code, value: code }))
})

const isFactoryAdmin = computed(() => userStore.hasRole(ROLES.FACTORY_ADMIN))
watch(factoryOptions, options => {
  if (options.length === 1) form.value.factoryCode = options[0].value
}, { immediate: true })

function validateDimensions(value: string | null): boolean {
  if (!value || value.trim().length === 0) return true
  try {
    JSON.parse(value)
    return true
  } catch {
    const parts = value.split(/[,，xX*]/).map(s => s.trim()).filter(Boolean)
    if (parts.length >= 3) {
      const [w, d, h] = parts
      return !isNaN(Number(w)) && !isNaN(Number(d)) && !isNaN(Number(h))
    }
    return false
  }
}

const step1Rules: FormRules = {
  productName: { required: true, whitespace: true, message: '请输入商品名称', trigger: 'blur' },
  externalCode: { required: true, whitespace: true, message: '请输入厂内型号', trigger: 'blur' },
  categoryCode: { required: true, message: '请选择品类', trigger: 'change' },
  positioningLabel: { required: true, message: '请选择风格定位', trigger: 'change' },
  productLevel: { required: true, message: '请选择产品等级', trigger: 'change' },
  dimensions: {
    validator: (_rule, value: string | null) => {
      if (validateDimensions(value)) return true
      return new Error('尺寸格式不正确，请输入合法 JSON 或 "宽,深,高" 简写')
    },
    trigger: 'blur'
  }
}

const step2Rules: FormRules = {
  variantDisplayName: { required: true, message: '请输入变体显示名称', trigger: 'blur' },
  variantMaterialCode: { required: true, message: '请选择变体主材质码', trigger: 'change' },
  factoryCode: { required: true, message: '请选择工厂', trigger: 'change' },
  factoryPrice: {
    required: true,
    type: 'number',
    validator: (_rule, value: number | null) => {
      if (value === null || value === undefined) return new Error('请输入出厂价')
      if (value <= 0) return new Error('出厂价必须大于 0')
      return true
    },
    trigger: 'blur'
  }
}

const step1FormRef = ref<InstanceType<typeof NForm> | null>(null)
const step2FormRef = ref<InstanceType<typeof NForm> | null>(null)

const dictLoadError = ref(false)
const { styleOptions, gradeOptions, positioningOptions } = useEntryPositioning(form)

async function loadDicts() {
  dictLoadError.value = false
  try {
    const [categories, styles, grades, scenes, materials, fabrics, levels] = await Promise.all([
      listDicts('category'),
      listDicts('style'),
      listDicts('grade'),
      listDicts('scene'),
      listDicts('material'),
      listDicts('fabric'),
      listDicts('factory_level')
    ])
    categoryOptions.value = categories
    styleOptions.value = styles
    gradeOptions.value = grades
    sceneOptions.value = scenes
    materialOptions.value = materials
    fabricOptions.value = fabrics
    productLevelOptions.value = levels
  } catch (e) {
    dictLoadError.value = true
    errorMessage.value = '加载字典失败，请点击重试'
    console.error(e)
  }
}

/** 表单或图片有内容且未提交时为脏状态（提交成功后 resetForm 还原即视为干净）。 */
const initialFormJson = JSON.stringify(form.value)

const hasUnsavedChanges = computed(() =>
  JSON.stringify(form.value) !== initialFormJson || fileList.value.length > 0
)

function handleBeforeUnload(e: BeforeUnloadEvent) {
  if (hasUnsavedChanges.value) {
    e.preventDefault()
    e.returnValue = ''
  }
}

onBeforeRouteLeave(() => {
  if (!hasUnsavedChanges.value) return true
  return window.confirm('当前表单有未提交的内容，离开后将丢失，确定要离开吗？')
})

onMounted(async () => {
  window.addEventListener('beforeunload', handleBeforeUnload)
  if (!isFactoryAdmin.value) {
    errorMessage.value = '仅工厂管理员可访问该页面'
    return
  }
  await loadDicts()
})

onUnmounted(() => {
  window.removeEventListener('beforeunload', handleBeforeUnload)
})

function validateImages(): string | null {
  const files = fileList.value.map(item => item.file).filter((f): f is File => f !== null)
  if (files.length === 0) {
    return '请至少上传一张产品图片'
  }
  if (files.length > MAX_IMAGE_COUNT) {
    return `最多上传 ${MAX_IMAGE_COUNT} 张图片`
  }
  for (const file of files) {
    if (!ALLOWED_IMAGE_TYPES.includes(file.type)) {
      return `不支持 ${file.type || '未知'} 格式，请上传 JPG/PNG/WebP 图片`
    }
    if (file.size > MAX_IMAGE_SIZE_BYTES) {
      return `单张图片不能超过 ${MAX_IMAGE_SIZE_BYTES / 1024 / 1024}MB`
    }
  }
  return null
}

async function nextStep() {
  if (currentStep.value === 1) {
    const imageError = validateImages()
    if (imageError) {
      message.error(imageError)
      return
    }
    try {
      await step1FormRef.value?.validate()
      currentStep.value = 2
    } catch {
      // validation failed
    }
  }
}

function prevStep() {
  currentStep.value = 1
}

function buildDimensionsJson(): string | undefined {
  const value = form.value.dimensions
  if (!value || value.trim().length === 0) return undefined
  try {
    JSON.parse(value)
    return value
  } catch {
    // 尝试按 "w,d,h" 解析
    const parts = value.split(/[,，xX*]/).map(s => s.trim()).filter(Boolean)
    if (parts.length >= 3) {
      const [w, d, h] = parts
      return JSON.stringify({ w: Number(w), d: Number(d), h: Number(h), unit: 'mm' })
    }
  }
  return value
}

async function handleSubmit() {
  if (submitting.value) return
  try {
    await step2FormRef.value?.validate()
  } catch {
    return
  }

  const imageError = validateImages()
  if (imageError) {
    message.error(imageError)
    return
  }

  const files = fileList.value.map(item => item.file).filter((f): f is File => f !== null)

  const request = {
    categoryCode: form.value.categoryCode!,
    ...entrySixDimPayload(form.value),
    positioningLabel: form.value.positioningLabel!,
    productName: form.value.productName.trim(),
    externalCode: form.value.externalCode.trim(),
    colorPrimaryName: form.value.colorPrimaryName || undefined,
    materialTags: form.value.materialTags,
    fabricTags: form.value.fabricTags,
    sceneTags: form.value.sceneTags,
    productLevel: form.value.productLevel!,
    warrantyYears: form.value.warrantyYears || undefined,

    variantDisplayName: form.value.variantDisplayName,
    sizeCode: form.value.sizeCode || undefined,
    dimensions: buildDimensionsJson(),
    colorCode: form.value.colorCode || undefined,
    variantMaterialCode: form.value.variantMaterialCode!,
    materialMix: form.value.materialMix,

    factoryCode: form.value.factoryCode!,
    factorySku: form.value.factorySku || undefined,
    factoryPrice: form.value.factoryPrice!,
    moq: form.value.moq || undefined,
    leadTimeDays: form.value.leadTimeDays || undefined,
    shippingFrom: form.value.shippingFrom || undefined,
    diffNotes: form.value.diffNotes || undefined,
    quoteConfidence: form.value.quoteConfidence || undefined
  }

  const formData = new FormData()
  const requestJson = JSON.stringify(request)
  const signature = JSON.stringify([requestJson, files.map(file => [file.name, file.size, file.lastModified])])
  if (!lastSubmission || lastSubmission.signature !== signature) {
    const requestId = Array.from(crypto.getRandomValues(new Uint8Array(16)), byte => byte.toString(16).padStart(2, '0')).join('')
    lastSubmission = { signature, requestId }
  }
  formData.append('request', new Blob([requestJson], { type: 'application/json' }))
  files.forEach(file => formData.append('images', file))

  submitting.value = true
  errorMessage.value = ''
  try {
    const result = await factoryEntry(formData, lastSubmission.requestId)
    createdRspuId.value = result.rspuId
    showSuccessModal.value = true
    sixDimWarning.value = result.sixDimWarning ?? ''
    message.success(`录入成功：RSPU ${result.rspuId}`)
    resetForm()
  } catch (err: unknown) {
    const msg = err instanceof Error ? err.message : '录入失败'
    errorMessage.value = msg
    message.error(msg)
  } finally {
    submitting.value = false
  }
}

function resetForm() {
  form.value = {
    categoryCode: null,
    productTypeCode: '',
    sixDimTags: {},
    positioningLabel: null,
    productName: '',
    externalCode: '',
    colorPrimaryName: null,
    materialTags: [],
    fabricTags: [],
    sceneTags: [],
    productLevel: null,
    warrantyYears: null,
    variantDisplayName: '',
    sizeCode: null,
    dimensions: null,
    colorCode: null,
    variantMaterialCode: null,
    materialMix: [],
    factoryCode: factoryOptions.value.length === 1 ? factoryOptions.value[0].value : null,
    factorySku: null,
    factoryPrice: null,
    moq: null,
    leadTimeDays: null,
    shippingFrom: '',
    diffNotes: '',
    quoteConfidence: null
  }
  fileList.value = []
  lastSubmission = undefined
  currentStep.value = 1
}

function continueEntry() {
  showSuccessModal.value = false
  createdRspuId.value = ''
}

function goToProducts() {
  showSuccessModal.value = false
  router.push('/products')
}

function viewCreatedProduct() {
  showSuccessModal.value = false
  router.push(`/products/${createdRspuId.value}`)
}
</script>

<template>
  <div style="padding: 24px; max-width: 900px; margin: 0 auto;">
    <n-card title="工厂单条录入">
      <template #header-extra><n-button @click="router.push('/products/single-entry')">打开统一录入与草稿</n-button></template>
      <n-alert v-if="errorMessage" type="error" closable style="margin-bottom: 16px;" @close="errorMessage = ''">
        {{ errorMessage }}
      </n-alert>

      <n-alert v-if="dictLoadError" type="warning" style="margin-bottom: 16px;">
        <n-space align="center">
          <span>字典数据加载失败，下拉选项不可用。</span>
          <n-button size="small" @click="loadDicts">重试</n-button>
        </n-space>
      </n-alert>

      <n-steps :current="currentStep" style="margin-bottom: 24px;">
        <n-step title="产品信息" description="填写 RSPU 基础信息并上传图片" />
        <n-step title="变体与报价" description="填写默认变体及第一条 RSKU" />
      </n-steps>

      <n-form
        v-show="currentStep === 1"
        ref="step1FormRef"
        :model="form"
        :rules="step1Rules"
        label-placement="left"
        label-width="120"
      >
        <n-form-item label="品类" path="categoryCode">
          <n-select
            v-model:value="form.categoryCode"
            @update:value="() => { form.productTypeCode = ''; form.sixDimTags = {} }"
            :options="categoryOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="请选择品类"
            clearable
          />
        </n-form-item>

        <n-form-item :label="form.categoryCode === 'OF' ? '职级/风格' : '风格定位'" path="positioningLabel">
          <n-select
            v-model:value="form.positioningLabel"
            :options="positioningOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            :placeholder="form.categoryCode === 'OF' ? '请选择职级或风格' : '请选择风格'"
            clearable
          />
        </n-form-item>

        <n-form-item label="商品名称" path="productName">
          <n-input v-model:value="form.productName" maxlength="255" placeholder="如：云屿三人位沙发" />
        </n-form-item>
        <n-form-item label="厂内型号" path="externalCode">
          <n-input v-model:value="form.externalCode" maxlength="64" placeholder="与 Excel 导入使用相同的型号" />
        </n-form-item>

        <n-form-item label="主色">
          <n-input v-model:value="form.colorPrimaryName" placeholder="如：深咖色" />
        </n-form-item>

        <n-form-item v-if="form.categoryCode" label="六维标签">
          <SixDimFields
            :category-code="form.categoryCode"
            :product-type-code="form.productTypeCode"
            v-model="form.sixDimTags"
            :disabled="submitting"
            with-product-type
            reset-on-type-change
            @update:product-type-code="changeEntryType(form, $event)"
          />
        </n-form-item>
        <n-form-item label="材质标签">
          <n-select
            v-model:value="form.materialTags"
            :options="materialOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="请选择材质标签"
            multiple
            clearable
          />
        </n-form-item>

        <n-form-item label="面料标签">
          <n-select
            v-model:value="form.fabricTags"
            :options="fabricOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="请选择面料标签"
            multiple
            clearable
          />
        </n-form-item>

        <n-form-item label="场景标签">
          <n-select
            v-model:value="form.sceneTags"
            :options="sceneOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="请选择场景标签"
            multiple
            clearable
          />
        </n-form-item>

        <n-form-item label="产品等级" path="productLevel">
          <n-select
            v-model:value="form.productLevel"
            :options="productLevelOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="请选择产品等级"
            clearable
          />
        </n-form-item>

        <n-form-item label="保修年限">
          <n-input-number v-model:value="form.warrantyYears" placeholder="如：3" :min="0" style="width: 100%;" />
        </n-form-item>

        <n-form-item label="产品图片" required>
          <n-upload
            v-model:file-list="fileList"
            list-type="image-card"
            accept="image/*"
            :default-upload="false"
            multiple
          >
            <n-button>点击上传</n-button>
          </n-upload>
          <div style="color: #999; font-size: 12px; margin-top: 4px;">
            第一张图片将作为主图；支持 JPG/PNG/WebP；单张 ≤10MB；最多 10 张
          </div>
        </n-form-item>

        <n-space justify="end">
          <n-button type="primary" @click="nextStep">下一步</n-button>
        </n-space>
      </n-form>

      <n-form
        v-show="currentStep === 2"
        ref="step2FormRef"
        :model="form"
        :rules="step2Rules"
        label-placement="left"
        label-width="120"
      >
        <n-form-item label="变体显示名称" path="variantDisplayName">
          <n-input v-model:value="form.variantDisplayName" placeholder="如：标准版-布艺" />
        </n-form-item>

        <n-form-item label="尺寸">
          <n-input
            v-model:value="form.dimensions"
            placeholder="可输入尺寸 JSON 或简写 560,580,780"
          />
        </n-form-item>

        <n-form-item label="颜色码">
          <n-input v-model:value="form.colorCode" placeholder="如：BK-001" />
        </n-form-item>

        <n-form-item label="变体主材质码" path="variantMaterialCode">
          <n-select
            v-model:value="form.variantMaterialCode"
            :options="materialOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="请选择主材质"
            clearable
          />
        </n-form-item>

        <n-form-item label="材质组合">
          <n-select
            v-model:value="form.materialMix"
            :options="materialOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="可选多种材质组合"
            multiple
            clearable
          />
        </n-form-item>

        <n-form-item label="工厂" path="factoryCode">
          <n-select
            v-model:value="form.factoryCode"
            :options="factoryOptions"
            placeholder="请选择工厂"
            clearable
          />
          <div v-if="factoryOptions.length === 0" style="color: #999; font-size: 12px; margin-top: 4px;">
            未关联工厂，请联系平台管理员配置
          </div>
        </n-form-item>

        <n-form-item label="工厂 SKU">
          <n-input v-model:value="form.factorySku" placeholder="工厂内部 SKU 编码" />
        </n-form-item>

        <n-form-item label="含税出厂价" path="factoryPrice">
          <!-- 金额以 JS number 提交：≤ 999,999,999.99（两位小数以内）经 JSON → 后端 BigDecimal 全链路精确 -->
          <n-input-number v-model:value="form.factoryPrice" placeholder="请输入含税出厂价" :min="0.01" style="width: 100%;" />
        </n-form-item>

        <n-form-item label="最小起订量">
          <n-input-number v-model:value="form.moq" placeholder="MOQ" :min="1" style="width: 100%;" />
        </n-form-item>

        <n-form-item label="交期（天）">
          <n-input-number v-model:value="form.leadTimeDays" placeholder="交期天数" :min="0" style="width: 100%;" />
        </n-form-item>

        <n-form-item label="发货地">
          <n-input v-model:value="form.shippingFrom" placeholder="如：广东佛山（可选）" />
        </n-form-item>

        <n-form-item label="报价置信度">
          <n-select
            v-model:value="form.quoteConfidence"
            :options="quoteConfidenceOptions"
            placeholder="该报价的可信程度（可选）"
            clearable
          />
        </n-form-item>

        <n-form-item label="差异说明">
          <n-input
            v-model:value="form.diffNotes"
            type="textarea"
            placeholder="与主档描述/图的差异说明（可选）"
            :autosize="{ minRows: 2, maxRows: 4 }"
          />
        </n-form-item>

        <n-space justify="end">
          <n-button @click="prevStep">上一步</n-button>
          <n-button type="primary" :loading="submitting" @click="handleSubmit">提交</n-button>
        </n-space>
      </n-form>
    </n-card>

    <n-modal v-model:show="showSuccessModal" preset="dialog" title="录入成功" :show-icon="true" type="success">
      <div style="margin-bottom: 16px;">
        产品已录入成功，RSPU ID：{{ createdRspuId }}
      </div>
      <n-alert v-if="sixDimWarning" type="warning">{{ sixDimWarning }}</n-alert>
      <template #action>
        <n-space>
          <n-button @click="continueEntry">继续录入</n-button>
          <n-button @click="goToProducts">返回产品库</n-button>
          <n-button type="primary" @click="viewCreatedProduct">查看产品</n-button>
        </n-space>
      </template>
    </n-modal>
  </div>
</template>
