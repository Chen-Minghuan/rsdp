<script setup lang="ts">
import { NButton, NForm, NFormItem, NInput, NModal, NSelect, NSpace } from 'naive-ui'
import type { RspuVariantCreateRequest } from '@/types/variant'
import type { DictItem } from '@/types/dict'
import DimsEditor from '@/components/DimsEditor.vue'

const showVariantModal = defineModel<boolean>('showVariantModal', { required: true })
const variantForm = defineModel<RspuVariantCreateRequest>('variantForm', { required: true })
defineProps<{
  submittingVariant: boolean
  handleCreateVariant: () => void
  sizeOptions: DictItem[]
  colorOptions: DictItem[]
  materialOptions: DictItem[]
  priceBandOptions: DictItem[]
  productLevelOptions: DictItem[]
}>()
</script>

<template>
  <n-modal
    v-model:show="showVariantModal"
    title="新增变体"
    preset="card"
    class="product-dialog product-dialog--medium"
  >
    <n-form label-placement="top" class="product-form">
      <n-form-item label="显示名称" required>
        <n-input
          v-model:value="variantForm.displayName"
          placeholder="如：兰卡沙发 2450mm 布艺版"
        />
      </n-form-item>
      <n-form-item label="变体编码">
        <n-input v-model:value="variantForm.variantCode" placeholder="如：单人位 / S / M / L" />
      </n-form-item>
      <h3 class="form-heading">尺寸与外观</h3>
      <n-form-item label="尺寸码">
        <n-select
          v-model:value="variantForm.sizeCode"
          :options="sizeOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
          placeholder="选择尺寸码"
          clearable
        />
      </n-form-item>
      <n-form-item label="颜色码">
        <n-select
          v-model:value="variantForm.colorCode"
          :options="colorOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
          placeholder="选择颜色码"
          clearable
        />
      </n-form-item>
      <n-form-item label="具体尺寸" class="span-all">
        <DimsEditor v-model="variantForm.dimensions" />
      </n-form-item>
      <n-form-item label="主材质" required>
        <n-select
          v-model:value="variantForm.materialCode"
          :options="materialOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
          placeholder="选择主材质"
        />
      </n-form-item>
      <n-form-item label="参考价格带">
        <n-select
          v-model:value="variantForm.referencePriceBand"
          :options="priceBandOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
          placeholder="选择参考价格带"
          clearable
        />
      </n-form-item>
      <n-form-item label="产品等级">
        <n-select
          v-model:value="variantForm.productLevel"
          :options="productLevelOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
          placeholder="选择产品等级（覆盖 RSPU 默认等级）"
          clearable
        />
      </n-form-item>
    </n-form>

    <template #footer>
      <n-space justify="end">
        <n-button @click="showVariantModal = false">取消</n-button>
        <n-button type="primary" :loading="submittingVariant" @click="handleCreateVariant">
          提交变体
        </n-button>
      </n-space>
    </template>
  </n-modal>
</template>
