import { ref, type Ref } from 'vue'
import { updateFactory } from '@/api/factory'
import type { Factory, FactoryUpdateRequest } from '@/types/factory'

interface Options {
  factory: Ref<Factory | null>
  errorMessage: Ref<string>
  successMessage: Ref<string>
  factoryCode: Ref<string>
  loadFactory: () => Promise<void>
}

export function useFactoryEdit({ factory, errorMessage, successMessage, factoryCode, loadFactory }: Options) {
  const showEditModal = ref(false)
  const submittingEdit = ref(false)
  const editForm = ref<FactoryUpdateRequest>({})

  function openEditModal() {
    if (!factory.value) return
    editForm.value = {
      factoryName: factory.value.factoryName,
      homeCommercialTag: factory.value.homeCommercialTag,
      region: factory.value.region,
      address: factory.value.address,
      contactPerson: factory.value.contactPerson,
      contactPhone: factory.value.contactPhone,
      notes: factory.value.notes,
      certification: factory.value.certification,
      engineeringCases: factory.value.engineeringCases,
      factoryArea: factory.value.factoryArea,
      employeeCount: factory.value.employeeCount,
      monthlyCapacity: factory.value.monthlyCapacity,
      foundedYear: factory.value.foundedYear,
      equipmentList: factory.value.equipmentList,
      frameWood: factory.value.frameWood,
      spongeSupplier: factory.value.spongeSupplier,
      leatherFabricSource: factory.value.leatherFabricSource,
      hardwareSupplier: factory.value.hardwareSupplier,
      qcItems: factory.value.qcItems,
      qcStaffCount: factory.value.qcStaffCount,
      shippingFrom: factory.value.shippingFrom,
      logisticsMethods: factory.value.logisticsMethods,
      defaultPackaging: factory.value.defaultPackaging,
      auditorSignature: factory.value.auditorSignature,
      factoryImages: factory.value.factoryImages
    }
    showEditModal.value = true
  }

  function buildUpdateRequest(): FactoryUpdateRequest {
    const request: FactoryUpdateRequest = {}
    const source = editForm.value
    if (source.factoryName !== undefined) request.factoryName = source.factoryName
    if (source.homeCommercialTag !== undefined) request.homeCommercialTag = source.homeCommercialTag
    if (source.region !== undefined) request.region = source.region
    if (source.address !== undefined) request.address = source.address
    if (source.contactPerson !== undefined) request.contactPerson = source.contactPerson
    if (source.contactPhone !== undefined) request.contactPhone = source.contactPhone
    if (source.notes !== undefined) request.notes = source.notes
    if (source.certification !== undefined) request.certification = source.certification
    if (source.engineeringCases !== undefined) request.engineeringCases = source.engineeringCases
    if (source.factoryArea !== undefined) request.factoryArea = source.factoryArea
    if (source.employeeCount !== undefined) request.employeeCount = source.employeeCount
    if (source.monthlyCapacity !== undefined) request.monthlyCapacity = source.monthlyCapacity
    if (source.foundedYear !== undefined) request.foundedYear = source.foundedYear
    if (source.equipmentList !== undefined) request.equipmentList = source.equipmentList
    if (source.frameWood !== undefined) request.frameWood = source.frameWood
    if (source.spongeSupplier !== undefined) request.spongeSupplier = source.spongeSupplier
    if (source.leatherFabricSource !== undefined) request.leatherFabricSource = source.leatherFabricSource
    if (source.hardwareSupplier !== undefined) request.hardwareSupplier = source.hardwareSupplier
    if (source.qcItems !== undefined) request.qcItems = source.qcItems
    if (source.qcStaffCount !== undefined) request.qcStaffCount = source.qcStaffCount
    if (source.shippingFrom !== undefined) request.shippingFrom = source.shippingFrom
    if (source.logisticsMethods !== undefined) request.logisticsMethods = source.logisticsMethods
    if (source.defaultPackaging !== undefined) request.defaultPackaging = source.defaultPackaging
    if (source.auditorSignature !== undefined) request.auditorSignature = source.auditorSignature
    if (source.factoryImages !== undefined) request.factoryImages = source.factoryImages
    return request
  }

  async function handleUpdateFactory() {
    submittingEdit.value = true
    errorMessage.value = ''
    successMessage.value = ''

    try {
      await updateFactory(factoryCode.value, buildUpdateRequest())
      successMessage.value = '工厂资料更新成功'
      showEditModal.value = false
      await loadFactory()
    } catch (e) {
      errorMessage.value = e instanceof Error ? e.message : '更新工厂资料失败'
    } finally {
      submittingEdit.value = false
    }
  }

  return { showEditModal, submittingEdit, editForm, openEditModal, handleUpdateFactory }
}
