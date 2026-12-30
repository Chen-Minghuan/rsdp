<script setup lang="ts">
import { computed } from 'vue'
import { NAlert, NCheckbox, NImage, NSelect, NSpace } from 'naive-ui'
import { getExcelAiPreviewImageUrl } from '@/api/product'
import { useEntryTask } from '@/stores/entryTask'
import { pictureChoice } from './cleanPhotos'
import type { PreviewRowImage } from '@/types/product'
import type { EntryPicture } from '@/types/entryTask'

const props = defineProps<{ batch: string; source: number; rows: number[]; images: PreviewRowImage[] }>()
const entry = useEntryTask()
const roles = [{ label: '保留为整款图', value: 'style' }, { label: '仅用于指定规格', value: 'variant' },
  { label: '不采用', value: 'none' }]
const unique = computed(() => [...new Map(props.images.flatMap(img => img.contentHash
  ? [[img.contentHash, img] as const] : [])).entries()].map(([hash, img]) => {
  const choice = pictureChoice(entry.specs, props.rows, hash)?.decision
  return { hash, img, choice, role: choice && (choice.role === 'style' ? 'style' : choice.targets.length ? 'variant' : 'none') }
}))
function setChoice(hash: string, role: string) {
  for (const row of props.rows) {
    const decisions = entry.specs[row]?.pictures
    if (decisions) delete decisions[hash]
  }
  const row = props.rows[0]
  entry.specs[row] ??= { imageRole: 'variant', primary: false, shareWith: [] }
  const owner = entry.specs[row]
  owner.pictures ??= {}
  const choice: EntryPicture = { role: role === 'style' ? 'style' : 'variant',
    targets: role === 'variant' ? [...props.rows] : [], primary: role === 'style' && unique.value.length === 1 }
  owner.pictures[hash] = choice
}
</script>

<template>
  <n-alert v-if="unique.length" type="warning" :show-icon="false">
    款图来自已跳过的第 {{ source }} 行。请核对是否用于保留的规格，原行报价和附件不会一起录入。
    <n-space v-for="p in unique" :key="p.hash" align="center" style="margin-top: 10px">
      <n-image
        :src="p.img.thumbnailBase64 || getExcelAiPreviewImageUrl(batch, p.img.imageKey)"
        :preview-src="getExcelAiPreviewImageUrl(batch, p.img.imageKey)" width="80" height="62" object-fit="contain"
      />
      <n-select
        :value="p.role ?? null" :options="roles" placeholder="请选择图片用途" style="width: 180px"
        @update:value="(v: string) => setChoice(p.hash,v)"
      />
      <n-select
        v-if="p.choice && p.role === 'variant'" v-model:value="p.choice.targets"
        multiple :options="rows.map(n => ({ label: '第 ' + n + ' 行', value: n }))"
        style="min-width: 200px" @update:value="(v: number[]) => { if (!v.length) setChoice(p.hash, 'none') }"
      />
      <n-checkbox v-if="p.choice && p.role !== 'none'" v-model:checked="p.choice.primary">用作主图</n-checkbox>
    </n-space>
  </n-alert>
</template>
