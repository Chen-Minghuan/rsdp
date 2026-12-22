<script setup lang="ts">
import { NAlert, NButton, NCard, NSpace, NSpin } from 'naive-ui'
import { placementStyle, type PlacementGroup } from '@/utils/floorPlanPlacement'

defineProps<{
  isManualFlow: boolean
  schemeId: string
  canShowPlacement: boolean
  placementLoading: boolean
  placementGroups: PlacementGroup[]
  editorImageUrl: string
  goSchemeDetail: () => void
  addingToBasket: boolean
  handleAddSchemeToBasket: () => void
  resetAll: () => void
}>()
</script>

<template>
  <n-card :title="isManualFlow ? '手绘空间搭配已生成' : '方案已生成'">
    <n-space vertical :size="16">
      <n-alert type="success" :show-icon="false">
        搭配方案已生成并落入方案列表，方案编号：<span class="rsdp-mono">{{ schemeId }}</span>
      </n-alert>
      <!-- 产品摆放示意（纯前端；无本地原图时整块隐藏；多空间按空间分组各画一块） -->
      <div v-if="canShowPlacement" class="placement-pane">
        <p class="hint-text">
          产品摆放示意：按产品宽深等比绘制占位矩形（沙发贴所选墙、茶几居中于沙发前），仅作布局参考；无尺寸数据的产品未绘制。
        </p>
        <n-spin :show="placementLoading">
          <div class="placement-groups">
            <div v-for="group in placementGroups" :key="group.roomId" class="placement-group">
              <p v-if="placementGroups.length > 1" class="hint-text">
                {{ group.roomName }}（<span class="rsdp-mono">{{ group.room.widthMm ?? '?' }}×{{ group.room.depthMm ?? '?' }}</span>mm）
              </p>
              <div class="room-image-wrap placement-wrap">
                <img :src="editorImageUrl" alt="户型图" class="room-image">
                <div
                  v-if="group.room.bbox"
                  class="placement-room"
                  :style="{
                    left: `${(group.room.bbox?.x ?? 0) * 100}%`,
                    top: `${(group.room.bbox?.y ?? 0) * 100}%`,
                    width: `${(group.room.bbox?.w ?? 0) * 100}%`,
                    height: `${(group.room.bbox?.h ?? 0) * 100}%`
                  }"
                />
                <div
                  v-for="item in group.items"
                  :key="item.key"
                  class="placement-item"
                  :style="placementStyle(item, group.room)"
                >
                  <span class="placement-name">{{ item.name }}</span>
                </div>
              </div>
            </div>
          </div>
          <p v-if="!placementLoading && placementGroups.every(g => g.items.length === 0)" class="hint-text">
            方案产品均无可用尺寸数据，未生成摆放示意。
          </p>
        </n-spin>
      </div>
      <n-space>
        <n-button type="primary" @click="goSchemeDetail">查看方案详情</n-button>
        <n-button :loading="addingToBasket" @click="handleAddSchemeToBasket">全部加入选品篮</n-button>
        <n-button quaternary @click="resetAll">{{ isManualFlow ? '再画一个空间布局' : '再上传一张户型图' }}</n-button>
      </n-space>
    </n-space>
  </n-card>
</template>

<style scoped>
.hint-text {
  margin: 0;
  font-size: 13px;
  color: var(--rsdp-text-secondary);
}

.room-image-wrap {
  position: relative;
  border: 1px solid var(--rsdp-border);
  border-radius: var(--rsdp-radius);
  overflow: hidden;
  background: var(--rsdp-card-bg);
}

.room-image {
  display: block;
  width: 100%;
  height: auto;
}

/* 步骤 4 产品摆放示意 */
.placement-pane {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.placement-groups {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.placement-group {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.placement-wrap {
  width: 60%;
}

.placement-room {
  position: absolute;
  border: 1.5px solid var(--rsdp-warning);
  pointer-events: none;
}

.placement-item {
  position: absolute;
  border: 1.5px solid var(--rsdp-success);
  background: var(--rsdp-success-bg);
  overflow: hidden;
  pointer-events: none;
}

.placement-name {
  position: absolute;
  top: 2px;
  left: 2px;
  padding: 0 5px;
  font-size: 11px;
  line-height: 1.6;
  color: var(--rsdp-success);
  background: var(--rsdp-card-bg);
  border-radius: 3px;
  white-space: nowrap;
}
</style>
