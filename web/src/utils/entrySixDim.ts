interface EntrySixDim {
  productTypeCode: string
  sixDimTags: Record<string, string[]>
}

/** 仅用于新建表单。E 跨类型通用，已有商品的历史标签由详情页单独处理。 */
export function changeEntryType(form: EntrySixDim, type: string) {
  if (form.productTypeCode === type) return
  form.productTypeCode = type
  const { E } = form.sixDimTags
  form.sixDimTags = E?.length ? { E } : {}
}

/** 清掉空选择，未填写时保持原有工厂请求和幂等签名。 */
export function entrySixDimPayload(form: EntrySixDim) {
  const values = Object.entries(form.sixDimTags).filter(([, tags]) => tags.length > 0)
  return {
    productTypeCode: form.productTypeCode || undefined,
    sixDimTags: values.length ? Object.fromEntries(values) : undefined
  }
}
