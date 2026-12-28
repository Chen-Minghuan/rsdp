<script setup lang="ts">
import { computed, ref } from 'vue'
import { NButton, NPopconfirm, useMessage } from 'naive-ui'
import { restoreProduct } from '@/api/product'
import { useEntryTask } from '@/stores/entryTask'
import type { EntryConflict } from '@/types/entryTask'

const props = defineProps<{ draft: string }>()
const entry = useEntryTask()
const message = useMessage()
const hits = computed(() => entry.task?.conflicts?.filter(hit => hit.draft === props.draft))
const restoring = ref(false)
async function restore(hit: EntryConflict) {
  if (!hit.restore || !hit.target || restoring.value || entry.busy) return
  const task = entry.task
  restoring.value = true
  try {
    await restoreProduct(hit.target)
    message.success('已恢复原商品，仍需核对历史记录')
    if (task === entry.task) await entry.save()
  } finally {
    restoring.value = false
  }
}
</script>

<template>
  <div v-if="hits?.length" class="history">
    <div v-for="hit in hits" :key="hit.kind + hit.row">
      第 {{ hit.row }} 行 · {{ hit.kind === 'model' ? '同厂型号已存在' : '原件同表同行已入库，核对画册无法解除历史冲突' }}
      <router-link v-if="hit.state === 'active' && hit.target" :to="{ name: 'ProductDetail', params: { rspuId: hit.target } }" target="_blank" rel="noopener">
        查看已有商品 · {{ hit.code }} {{ hit.name }}
      </router-link>
      <details v-else-if="hit.state === 'recycled'">
        <summary>查看回收记录</summary>
        {{ hit.code }} {{ hit.name }} · 已移至回收站
        <n-popconfirm v-if="hit.restore && !entry.task?.active" @positive-click="restore(hit)">
          <template #trigger><n-button :disabled="entry.busy || restoring" size="small">恢复原商品</n-button></template>
          确认恢复「{{ hit.name }}」？恢复后仍会拦截重复录入。
        </n-popconfirm>
        <span v-else>请联系有恢复权限的人员。</span>
      </details>
      <span v-else>请联系有权限的人员核实历史商品。</span>
    </div>
  </div>
</template>

<style scoped>
.history { margin-top: 8px; font-size: 13px; overflow-wrap: anywhere; }
.history > div { display: flex; gap: 12px; flex-wrap: wrap; }
summary { cursor: pointer; }
</style>
