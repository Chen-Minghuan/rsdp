<script setup lang="ts">
import { computed, ref } from 'vue'
import { NButton, NSelect, NPopconfirm, NInputNumber } from 'naive-ui'
import type { Task, RecordRow } from '@/types/pdfEntry'
import { rowNumbers } from '@/utils/entryDisplay'
const props = defineProps<{
  task?: Task
  records: RecordRow[]
  factory?: string | null
  connected: boolean
  stale?: boolean
  ready: boolean
}>()
defineEmits<{ parse: []; connect: []; disconnect: []; refresh: []; upload: [event: Event]; resume: [id: string] }>()
const start = defineModel<number | null>('start', { required: true })
const end = defineModel<number | null>('end', { required: true })
const input = ref<HTMLInputElement>()
const range = computed(() => (start.value === end.value ? start.value : start.value + '–' + end.value))
const invalid = computed(
  () => !start.value || !end.value || start.value > end.value || end.value > (props.task?.book.count || 0),
)
const failed = computed(() => props.task?.book.pages.filter((p) => p.failure).map((p) => p.number) ?? [])
function setStart(n: number | null) {
  if (start.value === end.value || (n && (!end.value || end.value < n))) end.value = n
  start.value = n
}
</script>
<template>
  <section>
    <template v-if="!connected">
      <h3>选择工厂 {{ factory }} 的 PDF 画册</h3>
      <p>优先比对商品图片，高度相似的图片会自动勾选。可逐张取消，型号、尺寸和报价沿用 Excel。</p>
      <div class="line">
        <input
          hidden
          type="file"
          ref="input"
          aria-label="上传同厂 PDF"
          accept=".pdf"
          @change="$emit('upload', $event)"
        >
        <n-button @click="input?.click()">上传 PDF</n-button>
        <span>或</span>
        <n-select
          class="grow"
          filterable
          placeholder="选择已保存的画册"
          :value="task?.task"
          :options="records.map((t) => ({ label: t.name + ' · ' + t.pages + ' 页', value: t.task }))"
          @update:value="(id) => $emit('resume', id)"
        />
      </div>
    </template>
    <template v-if="task">
      <div v-if="!ready && connected" class="file">{{ task.book.name }} · 共 {{ task.book.count }} 页</div>
      <template v-if="stale">
        <p>画册已更新。同步后需要重新核对未入库的匹配，原来的选图会保留。</p>
        <n-button type="primary" @click="$emit('connect')">同步画册并重新核对</n-button>
      </template>
      <template v-else-if="!connected && task.drafts.some((d) => !d.item.excluded && !d.target)">
        <p>
          已解析
          {{
            task.book.pages.filter((p) => !p.failure).length
          }}
          页，可以从已有结果开始核对。
        </p>
        <n-button type="primary" @click="$emit('connect')">确认同厂，开始匹配</n-button>
      </template>
      <template v-else>
        <h3>{{ ready ? '补充画册页' : '先选商品所在页' }}</h3>
        <p>先填起始页，单页只需填一次。解析结果会保存到画册草稿。</p>
        <div class="line">
          <n-input-number
            :value="start"
            aria-label="起始页"
            placeholder="起始页"
            :min="1"
            :max="task.book.count"
            :precision="0"
            :show-button="false"
            @update:value="setStart"
          />
          至
          <n-input-number
            v-model:value="end"
            aria-label="结束页"
            placeholder="结束页"
            :min="1"
            :max="task.book.count"
            :precision="0"
            :show-button="false"
          />
          <n-button type="primary" :disabled="invalid" @click="$emit('parse')">
            {{ connected ? '' : '确认同厂并' }}{{ invalid ? '解析选页' : '解析第 ' + range + ' 页' }}
          </n-button>
        </div>
        <p v-if="invalid" class="warn">请填写 1 到 {{ task.book.count }} 之间的页码，结束页应大于或等于起始页。</p>
        <p v-if="!ready && task.book.pages.some((p) => !p.failure)">已读页没有可匹配商品，请换页或在画册工作台核实。</p>
      </template>
      <p v-if="!connected">新批次入库后，后台默认识别主图、自动打标并生成以图搜图向量。可在入库清单调整。</p>
      <p v-if="failed.length" class="warn">第 {{ rowNumbers(failed) }} 页解析失败，可重新选择这些页重试。</p>
    </template>
    <div class="line tools">
      <a
        :href="task ? '/products/pdf-entry?task=' + encodeURIComponent(task.task) : '/products/pdf-entry'"
        target="_blank"
        rel="noopener"
      >画册工作台 ↗</a>
      <template v-if="connected">
        <n-button size="small" text @click="$emit('refresh')">刷新画册</n-button>
        <n-popconfirm positive-text="解除" negative-text="取消" @positive-click="$emit('disconnect')">
          <template #trigger><n-button size="small" text>解除关联</n-button></template>
          将清除本表待入库的画册匹配和选图，保留已采用的表格值及画册草稿。继续吗？
        </n-popconfirm>
      </template>
    </div>
  </section>
</template>
<style scoped>
section {
  padding: 20px 24px;
}
h3 {
  margin: 0;
  font-size: 16px;
}
.line {
  display: flex;
  gap: 12px;
  align-items: center;
  flex-wrap: wrap;
}
.grow {
  flex: 1;
  min-width: min(180px, 100%);
}
.n-input-number {
  width: 90px;
}
p,
.line {
  font-size: 13px;
  color: #616161;
  margin: 6px 0 14px;
}
.file {
  padding: 12px 0;
  font-weight: 600;
  overflow-wrap: anywhere;
}
.tools {
  margin: 20px 0 0;
  border-top: 1px solid var(--rsdp-border);
  padding-top: 12px;
  gap: 20px;
}
a {
  color: inherit;
}
.warn {
  color: #995323;
}
</style>
