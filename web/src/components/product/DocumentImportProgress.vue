<script setup lang="ts">
import { onMounted } from 'vue'
import { NAlert, NButton, NCard, NProgress, NSpace } from 'naive-ui'
import StatusPill from '@/components/StatusPill.vue'
import { useDocumentImportStore } from '@/stores/documentImport'
import { useUserStore } from '@/stores/user'
import { PERMISSIONS } from '@/utils/constants'

const store = useDocumentImportStore()
const user = useUserStore()
const labels = {
  pending: '排队中', processing: '处理中', done: '已完成', partial_success: '部分成功', failed: '失败'
}

onMounted(() => store.restoreFromStorage())
</script>

<template>
  <n-alert v-if="store.errorMessage" type="warning" title="旧版 PDF 导入进度">
    {{ store.errorMessage }}
  </n-alert>
  <n-card v-else-if="store.importResult" title="旧版 PDF 导入进度" size="small">
    <template #header-extra>
      <n-button v-if="!store.batchRunning && !store.pendingTaskCount" text @click="store.clearAll">
        关闭
      </n-button>
    </template>
    <n-space vertical>
      <n-space align="center">
        <StatusPill :value="store.importResult.status" :label="labels[store.importResult.status]" />
        <span>批次号 {{ store.batchId }}</span>
        <span>已处理 {{ store.importResult.processedPages }} / {{ store.importResult.totalPages }} 页</span>
      </n-space>
      <n-progress v-if="store.batchRunning" :percentage="store.batchProgressPercent" />
      <n-alert v-if="store.batchPollError" type="warning">进度查询异常，稍后自动重试。{{ store.batchPollError }}</n-alert>
      <n-alert v-if="store.importResult.errorMessage" type="error">{{ store.importResult.errorMessage }}</n-alert>
      <div>
        商品页 {{ store.importResult.productPages }} · 共 {{ store.importResult.totalProducts }} 款 ·
        成功 {{ store.importResult.successCount }} · 失败 {{ store.importResult.failedCount }} ·
        已存在跳过 {{ store.importResult.skippedCount }}
      </div>
      <details v-if="store.importResult.failures.length">
        <summary>失败与跳过明细</summary>
        <div v-for="(failure, index) in store.importResult.failures" :key="index">
          第 {{ failure.pageIndex + 1 }} 页 · {{ failure.reason }}
        </div>
      </details>
      <details v-if="store.taskList.length">
        <summary>识别任务 · 已结束 {{ store.taskList.length - store.pendingTaskCount }} / {{ store.taskList.length }}</summary>
        <n-space v-for="task in store.taskList" :key="task.taskId" align="center">
          {{ task.fileName }}
          <StatusPill :value="task.status" :label="labels[task.status]" />
          <span>{{ task.progress }}%</span>
          <router-link v-if="task.rspuId && user.hasPermission(PERMISSIONS.PRODUCT_READ)" :to="'/products/' + task.rspuId">
            查看商品
          </router-link>
          <span v-if="task.errorMessage || task.pollError">{{ task.errorMessage || task.pollError }}</span>
        </n-space>
      </details>
    </n-space>
  </n-card>
</template>

<style scoped>
.n-card, .n-alert {
  margin-bottom: 16px;
  overflow-wrap: anywhere;
}
summary {
  cursor: pointer;
}
</style>
