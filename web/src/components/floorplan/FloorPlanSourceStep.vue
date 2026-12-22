<script setup lang="ts">
import {
  NButton,
  NCard,
  NInput,
  NInputNumber,
  NRadioButton,
  NRadioGroup,
  NSelect,
  NSpace,
  NSpin,
  NUpload
} from 'naive-ui'
import type { UploadFileInfo } from 'naive-ui'

const entryMode = defineModel<'upload' | 'manual'>('entryMode', { required: true })
const fileList = defineModel<UploadFileInfo[]>('fileList', { required: true })
const cadFileList = defineModel<UploadFileInfo[]>('cadFileList', { required: true })
const manualGridMm = defineModel<number>('manualGridMm', { required: true })
const uploadProjectId = defineModel<string | null>('uploadProjectId', { required: true })
const sourceName = defineModel<string>('sourceName', { required: true })
const hint = defineModel<string>('hint', { required: true })
defineProps<{
  uploading: boolean
  analyzing: boolean
  projectOptions: Array<{ label: string; value: string }>
  selectedFile: File | null
  selectedCadFile: File | null
  cadOnlyUpload: boolean
  handleAnalyze: () => void
  handleCreateManualLayout: () => void
  handleFileChange: (info: { fileList: UploadFileInfo[] }) => void
  handleCadFileChange: (info: { fileList: UploadFileInfo[] }) => void
}>()
</script>

<template>
  <n-card :title="entryMode === 'manual' ? '设置空白画布' : '创建空间布局'" :class="{ 'manual-create-card': entryMode === 'manual' }">
    <n-spin :show="uploading || analyzing">
      <n-space vertical :size="16">
        <n-radio-group v-model:value="entryMode" :disabled="uploading || analyzing">
          <n-radio-button value="upload">上传图纸识别</n-radio-button>
          <n-radio-button value="manual">无图纸手画</n-radio-button>
        </n-radio-group>

        <template v-if="entryMode === 'upload'">
          <p class="hint-text">
            单独上传户型图片走 AI 识别；图片 + CAD 一起上传走 CAD 精确解析（图片做底图叠加精确空间轮廓）；也可仅传 CAD（无底图）。识别结果均可在下一步人工修正。
          </p>
          <n-space vertical :size="8" align="start">
            <span class="hint-text">户型图片（展示用，JPG / PNG / PDF ≤10MB）</span>
            <n-upload
              v-model:file-list="fileList"
              :default-upload="false"
              accept=".jpg,.jpeg,.png,.pdf"
              :max="1"
              :disabled="uploading || analyzing"
              @change="handleFileChange"
            >
              <n-button>选择户型图片</n-button>
            </n-upload>
            <span class="hint-text">CAD 文件（精确数据，DWG / DXF ≤20MB，可选）</span>
            <n-upload
              v-model:file-list="cadFileList"
              :default-upload="false"
              accept=".dwg,.dxf"
              :max="1"
              :disabled="uploading || analyzing"
              @change="handleCadFileChange"
            >
              <n-button secondary>选择 CAD 文件</n-button>
            </n-upload>
          </n-space>
        </template>
        <template v-else>
          <div class="manual-create-intro">
            <span class="manual-create-index">01</span>
            <div>
              <strong>进入无限画布</strong>
              <p>首次进入默认显示约 18 × 12 米的视野，仅用于方便开始绘制，不是画布边界。之后可向任意方向平移、缩放、绘制；重新打开时会适应已有内容。</p>
            </div>
          </div>
          <div class="manual-create-grid">
            <div class="manual-create-field">
              <span>第一次打开</span>
              <strong>约 18 × 12 米</strong>
              <small>仅是默认可见范围</small>
            </div>
            <div class="manual-create-field">
              <span>绘图范围</span>
              <strong>无限延伸</strong>
              <small>不限制空间实际尺寸与位置</small>
            </div>
            <label class="manual-create-field">
              <span>网格精度</span>
              <n-input-number v-model:value="manualGridMm" :min="10" :max="1000" :step="10" />
              <small>默认 50mm；数值输入可精确到 1mm</small>
            </label>
          </div>
        </template>

        <n-space align="center" :size="12" :class="{ 'manual-create-meta': entryMode === 'manual' }">
          <n-select
            v-model:value="uploadProjectId"
            :options="projectOptions"
            clearable
            filterable
            placeholder="归属项目（可选）"
            :disabled="uploading || analyzing"
            style="width: 240px;"
          />
          <n-input
            v-model:value="sourceName"
            placeholder="户型名称（可选），如：滨江华府 3-2-1 东边套"
            :disabled="uploading || analyzing"
            style="width: 300px;"
          />
        </n-space>
        <n-input
          v-if="entryMode === 'upload'"
          v-model:value="hint"
          type="textarea"
          placeholder="补充说明（可选），如：这是三室两厅，客厅朝南"
          :autosize="{ minRows: 2, maxRows: 4 }"
          :disabled="uploading || analyzing"
          style="max-width: 480px;"
        />
        <n-space align="center">
          <n-button
            v-if="entryMode === 'upload'"
            type="primary"
            :disabled="(!selectedFile && !selectedCadFile) || uploading || analyzing"
            :loading="uploading"
            @click="handleAnalyze"
          >
            开始识别
          </n-button>
          <n-button
            v-else
            type="primary"
            :loading="uploading"
            :disabled="uploading || analyzing"
            @click="handleCreateManualLayout"
          >
            开始绘制
          </n-button>
          <span v-if="analyzing" class="hint-text">{{ cadOnlyUpload ? 'CAD 解析中，正在识别空间与家具…' : 'AI 正在识别空间与尺寸，请稍候…' }}</span>
        </n-space>
      </n-space>
    </n-spin>
  </n-card>
</template>

<style scoped>
.hint-text {
  margin: 0;
  font-size: 13px;
  color: var(--rsdp-text-secondary);
}

.manual-create-intro {
  display: flex;
  max-width: 760px;
  align-items: center;
  gap: 18px;
  padding: 16px 18px;
  border-left: 2px solid var(--rsdp-primary);
  background: color-mix(in srgb, var(--rsdp-primary) 4%, transparent);
}

.manual-create-index {
  color: color-mix(in srgb, var(--rsdp-primary) 40%, transparent);
  font-family: var(--rsdp-font-display);
  font-size: 38px;
  line-height: 1;
}

.manual-create-intro > div { display: flex; flex-direction: column; gap: 5px; }
.manual-create-intro strong { color: var(--rsdp-text); font-size: 14px; font-weight: 500; }
.manual-create-intro p { margin: 0; color: var(--rsdp-text-secondary); font-size: 12px; line-height: 1.6; }

.manual-create-grid {
  display: grid;
  max-width: 760px;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  border: 1px solid var(--rsdp-border);
}

.manual-create-field {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 7px;
  padding: 14px;
  border-right: 1px solid var(--rsdp-border);
  color: var(--rsdp-text-secondary);
  font-size: 11px;
}

.manual-create-field:last-child { border-right: 0; }
.manual-create-field strong { color: var(--rsdp-text); font-size: 14px; font-weight: 500; }
.manual-create-field small { color: var(--rsdp-text-secondary); font-family: var(--rsdp-font-mono); font-size: 9px; }
.manual-create-meta { padding-top: 4px; }

@media (max-width: 680px) {
  .manual-create-grid { grid-template-columns: 1fr; }
  .manual-create-field { border-right: 0; border-bottom: 1px solid var(--rsdp-border); }
  .manual-create-field:last-child { border-bottom: 0; }
}
</style>
