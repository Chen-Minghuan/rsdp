<script setup lang="ts">
import {
  NButton, NEmpty, NInput, NModal, NSelect, NSpace, NText, useMessage
} from 'naive-ui'
import { computed, ref, watch } from 'vue'
import { useUserStore } from '@/stores/user'
import { PERMISSIONS } from '@/utils/constants'
import { useEntryTask } from '@/stores/entryTask'
import { getExcelAiPreviewRowImages } from '@/api/product'
import { listEntryReviews, correctEntryModel, entryInventory, supplementEntryImage, type EntryReview } from '@/api/entryTask'
import type { PreviewRowImage } from '@/types/product'

const user = useUserStore()
const entry = useEntryTask()
const toast = useMessage()
const reviews = ref<EntryReview[]>([])
const active = ref<EntryReview>()
const model = ref('')
const pending = ref(false)
const opened = ref(false)
const row = ref<number | null>(null)
const role = ref('style')
const inventory = ref<string[]>([])
const photos = ref<PreviewRowImage[]>([])
const hash = ref('')
const source = computed(() => entry.done.find(d => row.value && d.rows.includes(row.value)))
const rows = computed(() => entry.done.flatMap(d => d.rows.map(n => ({
  value: n, label: '第 ' + n + ' 行 · ' + (entry.specs[n]?.name || d.target)
}))))
const roles = [{ value: 'style', label: '款式图' }, { value: 'scene', label: '场景图' },
  { value: 'dimension', label: '尺寸图' }, { value: 'factory', label: '工厂实拍' }]
function errorText(e: unknown) {
  toast.error(e instanceof Error ? e.message : '请刷新后重试')
}
watch(() => entry.task?.revision, async () => {
  const current = entry.task
  if (!current) return
  try {
    const result = await listEntryReviews(current.id)
    if (entry.task === current) reviews.value = result
  } catch (e) { errorText(e) }
}, { immediate: true })
async function correct() {
  const current = entry.task
  const selected = active.value
  if (!current || !selected || !model.value.trim() || pending.value) return
  pending.value = true
  try {
    await correctEntryModel(current.id, selected, model.value.trim())
    if (entry.task !== current) return
    reviews.value = reviews.value.filter(item => item !== selected)
    const draft = entry.done.find(d => d.id === selected.draft)
    if (draft && !reviews.value.some(v => v.draft === draft.id)) draft.note = '已核实厂号'
    active.value = undefined
    toast.success('厂号已校正，款式和供应编码保持不变')
  } catch (e) { errorText(e) } finally { pending.value = false }
}
async function preview(n: number) {
  const task = entry.task
  row.value = n
  photos.value = []
  inventory.value = []
  hash.value = ''
  if (!task || !source.value) return
  pending.value = true
  try {
    const [existing, candidates] = await Promise.all([
      entryInventory(task.id, source.value.id, n), getExcelAiPreviewRowImages(task.id, n)
    ])
    if (task !== entry.task || row.value !== n) return
    inventory.value = existing
    photos.value = candidates.filter(p => !!p.contentHash && !!p.thumbnailBase64)
  } catch (e) { errorText(e) } finally { pending.value = false }
}
async function add() {
  if (!entry.task || !source.value || !row.value || !hash.value || pending.value) return
  pending.value = true
  try {
    await supplementEntryImage(entry.task.id, source.value.id, row.value, hash.value, role.value, inventory.value)
    toast.success('已新增一张图片，原主图保留')
    opened.value = false
    hash.value = ''
  } catch (e) { errorText(e) } finally { pending.value = false }
}
</script>

<template>
  <n-space v-if="user.hasPermission(PERMISSIONS.PRODUCT_UPDATE)" align="center">
    <n-button size="small" @click="opened = true; row = null; photos = []; hash = ''; inventory = []">已入库商品补图</n-button>
    <n-text v-if="reviews.length" type="warning">厂号待补或待校正 {{ reviews.length }} 项</n-text>
    <n-button
      v-for="item in reviews" :key="item.draft + item.original" size="small" secondary
      @click="active = item; model = ''"
    >
      {{ item.name }} · {{ item.original || '未提供厂号' }}
    </n-button>
  </n-space>
  <n-modal :show="!!active" preset="dialog" title="核实工厂型号" :mask-closable="false" @close="active = undefined">
    <template v-if="active">
      <p>{{ active.name }} · {{ active.code }}</p>
      <p v-if="!active.original">原件未提供厂号。请根据工厂确认的信息补录，保留原业务编码。</p>
      <p v-else>原厂号 {{ active.original }} 将保留在核实记录中。请核对工厂和款式后填写。</p>
      <n-input v-model:value="model" :maxlength="128" placeholder="核实后的厂号" />
    </template>
    <template #action>
      <n-button :disabled="pending" @click="active = undefined">取消</n-button>
      <n-button type="primary" :loading="pending" :disabled="!model.trim()" @click="correct">确认校正</n-button>
    </template>
  </n-modal>
  <n-modal v-model:show="opened" preset="card" title="核对来源图片" style="width: min(620px, 96vw)">
    <n-space vertical>
      <n-select :value="row" filterable :options="rows" :disabled="pending" placeholder="选择已入库或复用单品的原表行" @update:value="preview" />
      <template v-if="row && !pending">
        <n-text>目标 {{ source?.target }} · 保留原有 {{ inventory.length }} 张图片及主图，新增 1 张详情图。</n-text>
        <n-empty v-if="!photos.length" description="此行没有可用原图" />
        <n-space>
          <n-button
            v-for="photo in photos" :key="photo.imageKey" style="height: auto; padding: 6px"
            :type="hash === photo.contentHash ? 'primary' : 'default'" :disabled="inventory.includes(photo.contentHash!)"
            @click="hash = photo.contentHash!"
          >
            <img :src="photo.thumbnailBase64!" alt="原表图片" style="max-width: 100px">
            {{ inventory.includes(photo.contentHash!) ? '已存在' : '新增' }}
          </n-button>
        </n-space>
        <n-select v-model:value="role" :options="roles" />
      </template>
      <n-button :loading="pending" :disabled="!hash" type="primary" @click="add">确认补图</n-button>
    </n-space>
  </n-modal>
</template>
