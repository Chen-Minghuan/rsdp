<script setup lang="ts">
import {
  NAlert,
  NButton,
  NCard,
  NDivider,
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
import type { RspuVariant } from '@/types/variant'
import type { useBatchRsku } from '@/composables/useBatchRsku'

const props = defineProps<{
  selectableFactories: Factory[]
  variantOptions: Array<{ value: string; label: string }>
  productLevelOptions: DictItem[]
  materialOptions: DictItem[]
  quoteConfidenceOptions: DictItem[]
  variantList: RspuVariant[]
  batch: ReturnType<typeof useBatchRsku>
}>()

const {
  showBatchRskuModal,
  submittingBatchRsku,
  batchRskuForm,
  batchRskuResult,
  BATCH_RSKU_LIMIT,
  batchUniformQuote,
  batchFactoryCodes,
  applyUniformToAllFactories,
  batchRskuTotalCount,
  batchRskuProductLevel,
  getBatchFactoryName,
  getBatchVariantLabel,
  handleBatchCreateRsku
} = props.batch
</script>

<template>
  <n-modal
    v-model:show="showBatchRskuModal"
    title="批量新增工厂报价"
    preset="card"
    class="product-dialog product-dialog--wide"
  >
    <n-alert v-if="variantList.length === 0" type="warning" :show-icon="true" style="margin-bottom: 16px;">
      当前产品暂无变体，请先添加变体，或等待 AI 识别完成后自动创建默认变体。
    </n-alert>

    <n-form label-placement="top" class="product-form">
      <n-form-item label="变体" required class="span-all">
        <n-select
          v-model:value="batchRskuForm.variantIds"
          multiple
          :options="variantOptions"
          placeholder="选择要录入报价的变体（可多选）"
        />
      </n-form-item>
      <n-form-item label="产品等级">
        <n-input v-if="batchRskuProductLevel" :value="batchRskuProductLevel" disabled />
        <n-select
          v-else
          v-model:value="batchRskuForm.productLevel"
          :options="productLevelOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
          placeholder="请选择产品等级"
        />
      </n-form-item>
      <n-form-item label="工厂" required>
        <n-select
          v-model:value="batchFactoryCodes"
          multiple
          :options="selectableFactories.map(f => ({ label: `${f.factoryName} (${f.factoryCode})`, value: f.factoryCode }))"
          placeholder="选择要录入报价的工厂（可多选）"
        />
      </n-form-item>
    </n-form>

    <n-divider title-placement="left">统一报价模板</n-divider>

    <n-alert type="info" :show-icon="true" style="margin-bottom: 12px;">
      新选的工厂会带入模板值。修改模板后，点击「应用到所有已选工厂」可覆盖已填报价。
    </n-alert>

    <n-form label-placement="top" class="product-form">
      <n-form-item label="统一含税出厂价">
        <n-input-number v-model:value="batchUniformQuote.factoryPrice" :min="0.01" placeholder="统一含税出厂价" style="width: 100%;" />
      </n-form-item>
      <n-form-item label="工厂 SKU 模板">
        <n-input v-model:value="batchUniformQuote.factorySku" placeholder="各家工厂默认型号（可选）" />
      </n-form-item>
      <n-form-item label="材质编码">
        <n-select
          v-model:value="batchUniformQuote.materialCode"
          :options="materialOptions.map(d => ({ label: `${d.dictName}（${d.dictCode}）`, value: d.dictCode }))"
          placeholder="选择材质编码"
          clearable
          filterable
        />
      </n-form-item>
      <n-form-item label="材质说明">
        <n-input v-model:value="batchUniformQuote.materialDescription" placeholder="材质说明" />
      </n-form-item>
      <n-form-item label="交期（天）">
        <n-input-number v-model:value="batchUniformQuote.leadTimeDays" :min="0" placeholder="交期天数" style="width: 100%;" />
      </n-form-item>
      <n-form-item label="最小起订量">
        <n-input-number v-model:value="batchUniformQuote.moq" :min="1" placeholder="最小起订量" style="width: 100%;" />
      </n-form-item>
      <n-form-item label="质保（年）">
        <n-input-number v-model:value="batchUniformQuote.warrantyYears" :min="0" placeholder="质保年限" style="width: 100%;" />
      </n-form-item>
      <n-form-item label="发货地">
        <n-input v-model:value="batchUniformQuote.shippingFrom" placeholder="发货地" />
      </n-form-item>
      <n-form-item label="差异备注" class="span-all">
        <n-input v-model:value="batchUniformQuote.diffNotes" type="textarea" placeholder="差异备注" />
      </n-form-item>
      <n-form-item label="报价置信度">
        <n-select
          v-model:value="batchUniformQuote.quoteConfidence"
          :options="quoteConfidenceOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
          placeholder="报价置信度"
          clearable
        />
      </n-form-item>
      <n-form-item>
        <n-button type="primary" secondary :disabled="batchRskuForm.factoryQuotes.length === 0" @click="applyUniformToAllFactories">
          应用到所有已选工厂
        </n-button>
      </n-form-item>
    </n-form>

    <n-alert
      type="info"
      :show-icon="true"
      style="margin: 16px 0;"
    >
      将创建 {{ batchRskuTotalCount }} 条 RSKU（{{ batchRskuForm.variantIds.length }} 个变体 × {{ batchRskuForm.factoryQuotes.length }} 家工厂）
    </n-alert>
    <n-alert
      v-if="batchRskuTotalCount > BATCH_RSKU_LIMIT"
      type="warning"
      :show-icon="true"
      style="margin-bottom: 16px;"
    >
      单次最多创建 {{ BATCH_RSKU_LIMIT }} 条报价，当前 {{ batchRskuTotalCount }} 条，请减少变体或工厂数量
    </n-alert>

    <n-card
      v-for="quote in batchRskuForm.factoryQuotes"
      :key="quote.factoryCode"
      :title="getBatchFactoryName(quote.factoryCode)"
      size="small"
      style="margin-bottom: 12px;"
    >
      <n-form label-placement="top" class="product-form">
        <n-form-item label="工厂 SKU">
          <n-input v-model:value="quote.factorySku" placeholder="工厂内部型号" />
        </n-form-item>
        <n-form-item label="含税出厂价" required>
          <n-input-number v-model:value="quote.factoryPrice" :min="0.01" placeholder="含税出厂价" style="width: 100%;" />
        </n-form-item>
        <n-form-item label="材质编码">
          <n-select
            v-model:value="quote.materialCode"
            :options="materialOptions.map(d => ({ label: `${d.dictName}（${d.dictCode}）`, value: d.dictCode }))"
            placeholder="选择材质编码"
            clearable
            filterable
          />
        </n-form-item>
        <n-form-item label="材质说明">
          <n-input v-model:value="quote.materialDescription" placeholder="材质说明" />
        </n-form-item>
        <n-form-item label="交期（天）">
          <n-input-number v-model:value="quote.leadTimeDays" :min="0" placeholder="交期天数" style="width: 100%;" />
        </n-form-item>
        <n-form-item label="最小起订量">
          <n-input-number v-model:value="quote.moq" :min="1" placeholder="最小起订量" style="width: 100%;" />
        </n-form-item>
        <n-form-item label="质保（年）">
          <n-input-number v-model:value="quote.warrantyYears" :min="0" placeholder="质保年限" style="width: 100%;" />
        </n-form-item>
        <n-form-item label="发货地">
          <n-input v-model:value="quote.shippingFrom" placeholder="发货地" />
        </n-form-item>
        <n-form-item label="差异备注" class="span-all">
          <n-input v-model:value="quote.diffNotes" type="textarea" placeholder="差异备注" />
        </n-form-item>
        <n-form-item label="报价置信度">
          <n-select
            v-model:value="quote.quoteConfidence"
            :options="quoteConfidenceOptions.map(d => ({ label: d.dictName, value: d.dictCode }))"
            placeholder="报价置信度"
            clearable
          />
        </n-form-item>
      </n-form>
    </n-card>

    <n-alert
      v-if="batchRskuResult && batchRskuResult.failedCount > 0"
      type="warning"
      :show-icon="true"
      style="margin-bottom: 16px;"
    >
      <div>成功 {{ batchRskuResult.successCount }} 条，失败 {{ batchRskuResult.failedCount }} 条</div>
      <ul style="margin: 8px 0 0 0; padding-left: 16px;">
        <li v-for="f in batchRskuResult.failures" :key="`${f.factoryCode}-${f.variantId}`">
          {{ getBatchFactoryName(f.factoryCode) }} / {{ getBatchVariantLabel(f.variantId) }}：{{ f.reason }}
        </li>
      </ul>
    </n-alert>

    <template #footer>
      <n-space justify="end">
        <n-button @click="showBatchRskuModal = false">取消</n-button>
        <n-button type="primary" :loading="submittingBatchRsku" @click="handleBatchCreateRsku">
          批量提交
        </n-button>
      </n-space>
    </template>
  </n-modal>
</template>
