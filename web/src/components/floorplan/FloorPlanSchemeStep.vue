<script setup lang="ts">
import {
  NButton,
  NCard,
  NInputNumber,
  NRadioButton,
  NRadioGroup,
  NSelect,
  NSpace,
  NSpin
} from 'naive-ui'
import type { SofaWallDirection } from '@/types/floorPlan'

const currentStep = defineModel<number>('currentStep', { required: true })
const targetRoomIds = defineModel<string[]>('targetRoomIds', { required: true })
const stylePreference = defineModel<string | null>('stylePreference', { required: true })
const budgetLimit = defineModel<number | null>('budgetLimit', { required: true })
const sofaWall = defineModel<SofaWallDirection>('sofaWall', { required: true })
defineProps<{
  isManualFlow: boolean
  isManualGeometry: boolean
  readonlyMode: boolean
  generating: boolean
  canGenerate: boolean
  targetRoomOptions: Array<{ label: string; value: string }>
  styleOptions: Array<{ label: string; value: string }>
  handleGenerateScheme: () => void
}>()
</script>

<template>
  <n-card :title="isManualFlow ? '设置搭配条件' : '生成搭配方案'">
    <n-spin :show="generating">
      <n-space vertical :size="16">
        <n-button v-if="isManualGeometry && !readonlyMode" secondary @click="currentStep = 2">返回画布摆放家具</n-button>
        <p class="hint-text">
          系统将按空间尺寸硬规则从产品库筛选候选，再由 AI 按风格协调性终审，生成一套搭配方案（落入方案列表，可转报价单）；选择多个空间时将逐空间搭配并合并为一套方案。
        </p>
        <n-space align="center" :size="12">
          <n-select
            v-model:value="targetRoomIds"
            :options="targetRoomOptions"
            placeholder="目标空间（可多选）"
            multiple
            clearable
            max-tag-count="responsive"
            style="width: 320px;"
          />
          <n-select
            v-model:value="stylePreference"
            :options="styleOptions"
            placeholder="风格偏好"
            clearable
            style="width: 180px;"
          />
          <n-input-number
            v-model:value="budgetLimit"
            :min="0"
            :max="99999999"
            placeholder="预算上限（可选）"
            clearable
            style="width: 200px;"
          >
            <template #prefix>
              ¥
            </template>
          </n-input-number>
        </n-space>
        <n-space align="center" :size="12">
          <span class="hint-text">沙发靠墙方向</span>
          <n-radio-group v-model:value="sofaWall" size="small">
            <n-radio-button value="width">开间方向墙</n-radio-button>
            <n-radio-button value="depth">进深方向墙</n-radio-button>
          </n-radio-group>
          <n-button
            type="primary"
            :loading="generating"
            :disabled="!canGenerate"
            @click="handleGenerateScheme"
          >
            生成搭配
          </n-button>
        </n-space>
        <span v-if="generating" class="hint-text">正在筛选产品并生成搭配，请稍候…</span>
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
</style>
