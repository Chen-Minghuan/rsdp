<script setup lang="ts">
import { computed, ref } from 'vue'
import { NButton, NPopconfirm, useMessage } from 'naive-ui'
import { updateProduct } from '@/api/product'
import type { ProductDetail } from '@/types/product'
import { armlessDiningCorrection } from '@/utils/seatEvidence'

const props = defineProps<{ master: ProductDetail['rspu']; dining?: boolean }>()
const emit = defineEmits<{ saved: [] }>()
const patch = computed(() => props.dining && armlessDiningCorrection(props.master))
const busy = ref(false)
const message = useMessage()

async function correct() {
  if (busy.value || !patch.value) return
  busy.value = true
  try {
    const warning = await updateProduct(props.master.rspuId, patch.value)
    if (warning) message.warning(warning)
    else message.success('已改为餐椅，侧部标注为无扶手')
    emit('saved')
  } catch (e) {
    message.error(e instanceof Error ? e.message : '未能保存，请刷新后重新核对')
    return false
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="side-review">
    <span><b>请核对扶手</b>看座面上方两侧能否托住前臂。座下横档、椅腿和背柱都不算扶手。</span>
    <n-popconfirm
      v-if="patch" positive-text="确认修改" negative-text="取消" :positive-button-props="{ loading: busy }"
      @positive-click="correct"
    >
      <template #trigger>
        <n-button size="small" :disabled="busy">改为无扶手餐椅</n-button>
      </template>
      确认主图两侧敞开？将二级品类改为“餐椅”，侧部改为“无扶手”。其余五项保持原值。
    </n-popconfirm>
    <span v-else>若无扶手，请在“编辑元数据”中先改二级品类，再选“无扶手”。</span>
  </div>
</template>

<style scoped>
.side-review b { margin-right: 10px; }
.side-review { display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap;
  padding: 10px 12px; margin-top: 14px; background: var(--rsdp-warning-bg); border-radius: 6px; font-size: 13px; }
</style>
