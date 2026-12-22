<script setup lang="ts">
import {
  NAlert,
  NButton,
  NCheckbox,
  NForm,
  NFormItem,
  NInput,
  NInputNumber,
  NModal,
  NSelect,
  NSpace
} from 'naive-ui'
import type { Factory } from '@/types/factory'
import type { DictItem } from '@/types/dict'
import type { RskuCreateRequest } from '@/types/rsku'

const showRskuModal = defineModel<boolean>('showRskuModal', { required: true })
const rskuForm = defineModel<RskuCreateRequest>('rskuForm', { required: true })
defineProps<{
  selectableFactories: Factory[]
  variantOptions: Array<{ value: string; label: string }>
  productLevelOptions: DictItem[]
  materialOptions: DictItem[]
  quoteConfidenceOptions: DictItem[]
  submittingRsku: boolean
  rskuProductLevel: string | undefined | null
  isFactoryCapable: boolean
  selectedFactory: Factory | undefined
  handleCreateRsku: () => void
}>()
</script>

<template>
  <n-modal
    v-model:show="showRskuModal"
    title="新增工厂报价"
    preset="card"
    class="product-dialog product-dialog--medium"
  >
    <n-form label-placement="top" class="product-form">
      <n-form-item label="工厂" required>
        <n-select
          v-model:value="rskuForm.factoryCode"
          :options="selectableFactories.map(f => ({ label: `${f.factoryName} (${f.factoryCode})`, value: f.factoryCode }))"
          placeholder="选择工厂"
        />
      </n-form-item>
      <n-form-item label="变体" required>
        <n-select
          v-model:value="rskuForm.variantId"
          :options="variantOptions"
          placeholder="选择变体"
        />
      </n-form-item>
      <n-form-item label="产品等级">
        <n-input v-if="rskuProductLevel" :value="rskuProductLevel" disabled />
        <n-select
          v-else
          v-model:value="rskuForm.productLevel"
          :options="productLevelOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
          placeholder="请选择产品等级"
        />
      </n-form-item>
      <n-alert
        v-if="rskuForm.factoryCode && rskuProductLevel && !isFactoryCapable"
        type="error"
        :show-icon="true"
      >
        工厂 {{ selectedFactory?.factoryName }} 未声明 {{ rskuProductLevel }} 级能力，无法录入该等级报价。
      </n-alert>
      <n-form-item class="span-all" v-if="rskuForm.factoryCode && rskuProductLevel && !isFactoryCapable">
        <n-checkbox v-model:checked="rskuForm.autoExtendCapability">
          同时将 {{ rskuProductLevel }} 级加入该工厂能力等级
        </n-checkbox>
      </n-form-item>
      <n-form-item label="工厂 SKU">
        <n-input
          v-model:value="rskuForm.factorySku"
          placeholder="如 A001-CH-2024-07（工厂内部型号）"
        />
      </n-form-item>
      <h3 class="form-heading">报价与交付</h3>
      <n-form-item label="含税出厂价" required>
        <!-- 金额以 JS number 提交：JSON.stringify 输出可精确往返的十进制文本，后端 Jackson 反序列化为 BigDecimal；
             ≤ 999,999,999.99（两位小数以内）全链路精确，超限需改字符串传输 -->
        <n-input-number v-model:value="rskuForm.factoryPrice" :min="0.01" placeholder="含税出厂价" />
      </n-form-item>
      <n-form-item label="材质编码">
        <n-select
          v-model:value="rskuForm.materialCode"
          :options="materialOptions.map(d => ({ label: `${d.dictName}（${d.dictCode}）`, value: d.dictCode }))"
          placeholder="选择材质编码"
          clearable
          filterable
        />
      </n-form-item>
      <n-form-item label="材质说明">
        <n-input v-model:value="rskuForm.materialDescription" placeholder="材质说明" />
      </n-form-item>
      <n-form-item label="交期（天）">
        <n-input-number v-model:value="rskuForm.leadTimeDays" :min="0" placeholder="交期天数" />
      </n-form-item>
      <n-form-item label="最小起订量">
        <n-input-number v-model:value="rskuForm.moq" :min="1" placeholder="最小起订量" />
      </n-form-item>
      <n-form-item label="质保（年）">
        <n-input-number v-model:value="rskuForm.warrantyYears" :min="0" placeholder="质保年限" />
      </n-form-item>
      <n-form-item label="发货地">
        <n-input v-model:value="rskuForm.shippingFrom" placeholder="发货地" />
      </n-form-item>
      <n-form-item label="报价置信度">
        <n-select
          v-model:value="rskuForm.quoteConfidence"
          :options="quoteConfidenceOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
          placeholder="报价置信度"
          clearable
        />
      </n-form-item>
      <n-form-item label="差异备注" class="span-all">
        <n-input v-model:value="rskuForm.diffNotes" type="textarea" placeholder="差异备注" />
      </n-form-item>
    </n-form>

    <template #footer>
      <n-space justify="end">
        <n-button @click="showRskuModal = false">取消</n-button>
        <n-button type="primary" :loading="submittingRsku" @click="handleCreateRsku">
          提交报价
        </n-button>
      </n-space>
    </template>
  </n-modal>
</template>
