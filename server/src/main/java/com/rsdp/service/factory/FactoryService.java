package com.rsdp.service.factory;

import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.system.AuditLogService;

import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.rsdp.dto.request.FactoryCreateRequest;
import com.rsdp.dto.request.FactoryLevelCapabilityUpdateRequest;
import com.rsdp.dto.request.FactoryUpdateRequest;
import com.rsdp.dto.response.FactoryResponse;
import com.rsdp.entity.FactoryLevelCapability;
import com.rsdp.entity.FactoryMaster;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.FactoryLevelCapabilityMapper;
import com.rsdp.mapper.FactoryMasterMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 工厂档案服务。
 */
@Service
@RequiredArgsConstructor
public class FactoryService {

    private final FactoryMasterMapper factoryMasterMapper;
    private final FactoryLevelCapabilityMapper capabilityMapper;
    private final DictService dictService;
    private final AuditLogService auditLogService;
    private final DataScopeHelper dataScopeHelper;

    private static final int MAX_LIST_SIZE = 1000;

    /**
     * 查询所有有效工厂。
     *
     * @return 工厂列表
     */
    public List<FactoryResponse> listFactories() {
        List<FactoryMaster> factories = factoryMasterMapper.selectList(
            new QueryWrapper<FactoryMaster>()
                .eq("status", "active")
                .orderByDesc("created_at")
                .last("LIMIT " + MAX_LIST_SIZE)
        );
        List<String> factoryCodes = factories.stream()
            .map(FactoryMaster::getFactoryCode)
            .distinct()
            .toList();
        Map<String, List<String>> capabilityMap = batchListCapableLevels(factoryCodes);
        return factories.stream()
            .map(f -> toResponse(f, capabilityMap))
            .collect(Collectors.toList());
    }

    /**
     * 查询工厂详情。
     *
     * @param factoryCode 工厂代码
     * @return 工厂详情
     */
    public FactoryResponse getFactory(String factoryCode) {
        FactoryMaster factory = factoryMasterMapper.selectById(factoryCode);
        if (factory == null) {
            throw new ResourceNotFoundException("工厂不存在: " + factoryCode);
        }
        return toResponse(factory);
    }

    /**
     * 创建工厂。
     *
     * @param request 创建请求
     */
    @Transactional
    public void createFactory(FactoryCreateRequest request) {
        if (!SecurityOperatorContext.isCurrentUserFactoryAdmin()
            && !SecurityOperatorContext.isPlatformStaff()) {
            throw new BusinessException("无权创建工厂档案");
        }

        if (factoryMasterMapper.selectById(request.getFactoryCode()) != null) {
            throw new BusinessException("工厂代码已存在: " + request.getFactoryCode());
        }

        String primaryLevel = request.getFactoryLevel();
        validateFactoryLevel(primaryLevel);

        Set<String> capableLevels = normalizeCapableLevels(request.getCapableLevels(), primaryLevel);
        capableLevels.forEach(this::validateFactoryLevel);

        FactoryMaster factory = new FactoryMaster();
        factory.setFactoryCode(request.getFactoryCode());
        factory.setFactoryName(request.getFactoryName());
        factory.setFactoryLevel(primaryLevel);
        factory.setHomeCommercialTag(request.getHomeCommercialTag());
        factory.setRegion(request.getRegion());
        factory.setAddress(request.getAddress());
        factory.setContactPerson(request.getContactPerson());
        factory.setContactPhone(request.getContactPhone());
        factory.setNotes(request.getNotes());
        factory.setCertification(request.getCertification());
        factory.setEngineeringCases(request.getEngineeringCases());
        factory.setFactoryArea(request.getFactoryArea());
        factory.setEmployeeCount(request.getEmployeeCount());
        factory.setMonthlyCapacity(request.getMonthlyCapacity());
        factory.setFoundedYear(request.getFoundedYear());
        factory.setEquipmentList(request.getEquipmentList());
        factory.setFrameWood(request.getFrameWood());
        factory.setSpongeSupplier(request.getSpongeSupplier());
        factory.setLeatherFabricSource(request.getLeatherFabricSource());
        factory.setHardwareSupplier(request.getHardwareSupplier());
        factory.setQcItems(request.getQcItems());
        factory.setQcStaffCount(request.getQcStaffCount());
        factory.setShippingFrom(request.getShippingFrom());
        factory.setLogisticsMethods(request.getLogisticsMethods());
        factory.setDefaultPackaging(request.getDefaultPackaging());
        factory.setAuditorSignature(request.getAuditorSignature());
        factory.setFactoryImages(request.getFactoryImages());
        factory.setStatus("active");
        factory.setCreatedAt(LocalDateTime.now());
        factory.setUpdatedAt(LocalDateTime.now());
        factoryMasterMapper.insert(factory);

        saveCapabilities(factory.getFactoryCode(), primaryLevel, capableLevels);

        auditLogService.logCreate("factory_master", factory.getFactoryCode(), factory, SecurityOperatorContext.currentUsername());
    }

    /**
     * 更新工厂主等级。
     *
     * @param factoryCode 工厂代码
     * @param newLevel    新主等级，如 S/A/B/C
     */
    @Transactional
    public void updateFactoryLevel(String factoryCode, String newLevel) {
        FactoryMaster factory = factoryMasterMapper.selectById(factoryCode);
        if (factory == null) {
            throw new ResourceNotFoundException("工厂不存在: " + factoryCode);
        }
        assertCanUpdateFactory(factoryCode);
        if (newLevel == null || newLevel.isBlank()) {
            throw new BusinessException("工厂等级不能为空");
        }
        validateFactoryLevel(newLevel);

        FactoryMaster oldSnapshot = snapshot(factory);
        factory.setFactoryLevel(newLevel);
        factory.setUpdatedAt(LocalDateTime.now());
        factoryMasterMapper.updateById(factory);

        syncPrimaryCapability(factoryCode, newLevel);

        auditLogService.logUpdate("factory_master", factoryCode, oldSnapshot, factory, SecurityOperatorContext.currentUsername());
    }

    /**
     * 更新工厂基本信息（部分字段更新）。
     *
     * @param factoryCode 工厂代码
     * @param request     更新请求
     */
    @Transactional
    public void updateFactory(String factoryCode, FactoryUpdateRequest request) {
        FactoryMaster factory = factoryMasterMapper.selectById(factoryCode);
        if (factory == null) {
            throw new ResourceNotFoundException("工厂不存在: " + factoryCode);
        }
        assertCanUpdateFactory(factoryCode);

        validateFactoryExtendedFields(request);

        FactoryMaster oldSnapshot = snapshot(factory);

        if (request.getFactoryName() != null) {
            factory.setFactoryName(request.getFactoryName());
        }
        if (request.getHomeCommercialTag() != null) {
            factory.setHomeCommercialTag(request.getHomeCommercialTag());
        }
        if (request.getRegion() != null) {
            factory.setRegion(request.getRegion());
        }
        if (request.getAddress() != null) {
            factory.setAddress(request.getAddress());
        }
        if (request.getContactPerson() != null) {
            factory.setContactPerson(request.getContactPerson());
        }
        if (request.getContactPhone() != null) {
            factory.setContactPhone(request.getContactPhone());
        }
        if (request.getNotes() != null) {
            factory.setNotes(request.getNotes());
        }
        if (request.getCertification() != null) {
            factory.setCertification(request.getCertification());
        }
        if (request.getEngineeringCases() != null) {
            factory.setEngineeringCases(request.getEngineeringCases());
        }
        if (request.getFactoryArea() != null) {
            factory.setFactoryArea(request.getFactoryArea());
        }
        if (request.getEmployeeCount() != null) {
            factory.setEmployeeCount(request.getEmployeeCount());
        }
        if (request.getMonthlyCapacity() != null) {
            factory.setMonthlyCapacity(request.getMonthlyCapacity());
        }
        if (request.getFoundedYear() != null) {
            factory.setFoundedYear(request.getFoundedYear());
        }
        if (request.getEquipmentList() != null) {
            factory.setEquipmentList(request.getEquipmentList());
        }
        if (request.getFrameWood() != null) {
            factory.setFrameWood(request.getFrameWood());
        }
        if (request.getSpongeSupplier() != null) {
            factory.setSpongeSupplier(request.getSpongeSupplier());
        }
        if (request.getLeatherFabricSource() != null) {
            factory.setLeatherFabricSource(request.getLeatherFabricSource());
        }
        if (request.getHardwareSupplier() != null) {
            factory.setHardwareSupplier(request.getHardwareSupplier());
        }
        if (request.getQcItems() != null) {
            factory.setQcItems(request.getQcItems());
        }
        if (request.getQcStaffCount() != null) {
            factory.setQcStaffCount(request.getQcStaffCount());
        }
        if (request.getShippingFrom() != null) {
            factory.setShippingFrom(request.getShippingFrom());
        }
        if (request.getLogisticsMethods() != null) {
            factory.setLogisticsMethods(request.getLogisticsMethods());
        }
        if (request.getDefaultPackaging() != null) {
            factory.setDefaultPackaging(request.getDefaultPackaging());
        }
        if (request.getAuditorSignature() != null) {
            factory.setAuditorSignature(request.getAuditorSignature());
        }
        if (request.getFactoryImages() != null) {
            factory.setFactoryImages(request.getFactoryImages());
        }

        factory.setUpdatedAt(LocalDateTime.now());
        factoryMasterMapper.updateById(factory);

        auditLogService.logUpdate("factory_master", factoryCode, oldSnapshot, factory, SecurityOperatorContext.currentUsername());
    }

    private void assertCanUpdateFactory(String factoryCode) {
        if (!dataScopeHelper.canAccessFactory(factoryCode)) {
            throw new BusinessException("无权维护该工厂资料: " + factoryCode);
        }
    }

    private void validateFactoryExtendedFields(FactoryUpdateRequest request) {
        if (request.getFactoryArea() != null && request.getFactoryArea().compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException("工厂面积不能为负数");
        }
        if (request.getEmployeeCount() != null && request.getEmployeeCount() < 0) {
            throw new BusinessException("员工人数不能为负数");
        }
        if (request.getMonthlyCapacity() != null && request.getMonthlyCapacity() < 0) {
            throw new BusinessException("月产能不能为负数");
        }
        if (request.getFoundedYear() != null && (request.getFoundedYear() < 1800 || request.getFoundedYear() > 2100)) {
            throw new BusinessException("成立年份不合法");
        }
        if (request.getQcStaffCount() != null && request.getQcStaffCount() < 0) {
            throw new BusinessException("QC 人数不能为负数");
        }
    }

    /**
     * 更新工厂兼做等级列表。
     *
     * @param factoryCode 工厂代码
     * @param request     兼做等级更新请求
     */
    @Transactional
    public void updateCapableLevels(String factoryCode, FactoryLevelCapabilityUpdateRequest request) {
        FactoryMaster factory = factoryMasterMapper.selectById(factoryCode);
        if (factory == null) {
            throw new ResourceNotFoundException("工厂不存在: " + factoryCode);
        }
        assertCanUpdateFactory(factoryCode);

        String primaryLevel = factory.getFactoryLevel();
        Set<String> capableLevels = normalizeCapableLevels(request.getCapableLevels(), primaryLevel);
        capableLevels.forEach(this::validateFactoryLevel);

        saveCapabilities(factoryCode, primaryLevel, capableLevels);
    }

    private Set<String> normalizeCapableLevels(List<String> capableLevels, String primaryLevel) {
        Set<String> levels = new HashSet<>();
        if (capableLevels != null) {
            levels.addAll(capableLevels);
        }
        levels.add(primaryLevel);
        return levels;
    }

    private void saveCapabilities(String factoryCode, String primaryLevel, Set<String> capableLevels) {
        capabilityMapper.delete(
            new QueryWrapper<FactoryLevelCapability>().eq("factory_code", factoryCode)
        );

        LocalDateTime now = LocalDateTime.now();
        for (String level : capableLevels) {
            FactoryLevelCapability capability = new FactoryLevelCapability();
            capability.setFactoryCode(factoryCode);
            capability.setLevelCode(level);
            capability.setIsPrimary(level.equals(primaryLevel));
            capability.setCreatedAt(now);
            capabilityMapper.insert(capability);
        }
    }

    private void syncPrimaryCapability(String factoryCode, String newPrimaryLevel) {
        List<FactoryLevelCapability> capabilities = capabilityMapper.selectList(
            new QueryWrapper<FactoryLevelCapability>().eq("factory_code", factoryCode)
        );

        // 若 capability 表为空（老数据），则把新主等级作为唯一能力写入
        if (capabilities.isEmpty()) {
            FactoryLevelCapability capability = new FactoryLevelCapability();
            capability.setFactoryCode(factoryCode);
            capability.setLevelCode(newPrimaryLevel);
            capability.setIsPrimary(true);
            capability.setCreatedAt(LocalDateTime.now());
            capabilityMapper.insert(capability);
            return;
        }

        // 部分唯一索引即时检查：先清除旧主项，再提升新主项，不依赖查询顺序。
        for (FactoryLevelCapability capability : capabilities) {
            if (Boolean.TRUE.equals(capability.getIsPrimary())
                && !capability.getLevelCode().equals(newPrimaryLevel)) {
                capability.setIsPrimary(false);
                capabilityMapper.updateById(capability);
            }
        }
        for (FactoryLevelCapability capability : capabilities) {
            if (capability.getLevelCode().equals(newPrimaryLevel)
                && !Boolean.TRUE.equals(capability.getIsPrimary())) {
                capability.setIsPrimary(true);
                capabilityMapper.updateById(capability);
            }
        }

        // 确保新主等级一定在 capability 表中
        boolean primaryExists = capabilities.stream()
            .anyMatch(c -> c.getLevelCode().equals(newPrimaryLevel));
        if (!primaryExists) {
            FactoryLevelCapability capability = new FactoryLevelCapability();
            capability.setFactoryCode(factoryCode);
            capability.setLevelCode(newPrimaryLevel);
            capability.setIsPrimary(true);
            capability.setCreatedAt(LocalDateTime.now());
            capabilityMapper.insert(capability);
        }
    }

    private void validateFactoryLevel(String level) {
        boolean exists = dictService.listByType("factory_level").stream()
            .anyMatch(d -> level.equals(d.getDictCode()) || level.equals(d.getDictName()));
        if (!exists) {
            throw new BusinessException("工厂等级不存在: " + level);
        }
    }

    private FactoryMaster snapshot(FactoryMaster source) {
        FactoryMaster copy = new FactoryMaster();
        copy.setFactoryCode(source.getFactoryCode());
        copy.setFactoryName(source.getFactoryName());
        copy.setFactoryLevel(source.getFactoryLevel());
        copy.setHomeCommercialTag(source.getHomeCommercialTag());
        copy.setRegion(source.getRegion());
        copy.setAddress(source.getAddress());
        copy.setContactPerson(source.getContactPerson());
        copy.setContactPhone(source.getContactPhone());
        copy.setNotes(source.getNotes());
        copy.setCertification(source.getCertification());
        copy.setEngineeringCases(source.getEngineeringCases());
        copy.setFactoryArea(source.getFactoryArea());
        copy.setEmployeeCount(source.getEmployeeCount());
        copy.setMonthlyCapacity(source.getMonthlyCapacity());
        copy.setFoundedYear(source.getFoundedYear());
        copy.setEquipmentList(source.getEquipmentList());
        copy.setFrameWood(source.getFrameWood());
        copy.setSpongeSupplier(source.getSpongeSupplier());
        copy.setLeatherFabricSource(source.getLeatherFabricSource());
        copy.setHardwareSupplier(source.getHardwareSupplier());
        copy.setQcItems(source.getQcItems());
        copy.setQcStaffCount(source.getQcStaffCount());
        copy.setShippingFrom(source.getShippingFrom());
        copy.setLogisticsMethods(source.getLogisticsMethods());
        copy.setDefaultPackaging(source.getDefaultPackaging());
        copy.setAuditorSignature(source.getAuditorSignature());
        copy.setFactoryImages(source.getFactoryImages());
        copy.setStatus(source.getStatus());
        copy.setCreatedAt(source.getCreatedAt());
        copy.setUpdatedAt(source.getUpdatedAt());
        return copy;
    }

    private FactoryResponse toResponse(FactoryMaster factory) {
        return toResponse(factory, Map.of());
    }

    private FactoryResponse toResponse(FactoryMaster factory,
                                       Map<String, List<String>> capabilityMap) {
        FactoryResponse response = new FactoryResponse();
        response.setFactoryCode(factory.getFactoryCode());
        response.setFactoryName(factory.getFactoryName());
        response.setFactoryLevel(factory.getFactoryLevel());
        response.setCapableLevels(resolveCapableLevels(factory, capabilityMap));
        response.setHomeCommercialTag(factory.getHomeCommercialTag());
        response.setRegion(factory.getRegion());
        response.setAddress(factory.getAddress());
        response.setContactPerson(factory.getContactPerson());
        response.setContactPhone(factory.getContactPhone());
        response.setFirstAuditDate(factory.getFirstAuditDate());
        response.setNextVisitDate(factory.getNextVisitDate());
        response.setNotes(factory.getNotes());
        response.setCertification(factory.getCertification());
        response.setEngineeringCases(factory.getEngineeringCases());
        response.setFactoryArea(factory.getFactoryArea());
        response.setEmployeeCount(factory.getEmployeeCount());
        response.setMonthlyCapacity(factory.getMonthlyCapacity());
        response.setFoundedYear(factory.getFoundedYear());
        response.setEquipmentList(factory.getEquipmentList());
        response.setFrameWood(factory.getFrameWood());
        response.setSpongeSupplier(factory.getSpongeSupplier());
        response.setLeatherFabricSource(factory.getLeatherFabricSource());
        response.setHardwareSupplier(factory.getHardwareSupplier());
        response.setQcItems(factory.getQcItems());
        response.setQcStaffCount(factory.getQcStaffCount());
        response.setShippingFrom(factory.getShippingFrom());
        response.setLogisticsMethods(factory.getLogisticsMethods());
        response.setDefaultPackaging(factory.getDefaultPackaging());
        response.setAuditorSignature(factory.getAuditorSignature());
        response.setFactoryImages(factory.getFactoryImages());
        response.setStatus(factory.getStatus());
        response.setCreatedAt(factory.getCreatedAt());
        response.setUpdatedAt(factory.getUpdatedAt());
        return response;
    }

    private List<String> resolveCapableLevels(FactoryMaster factory,
                                              Map<String, List<String>> capabilityMap) {
        return sortLevels(effectiveLevels(factory, capabilityMap.get(factory.getFactoryCode())));
    }

    // 仅在没有能力声明时兼容历史主等级。显式声明不能与主等级取并集。
    /** 按工厂配置和已声明的等级确定可用报价档位。 */
    public static List<String> effectiveLevels(FactoryMaster factory, List<String> declared) {
        if (declared != null && !declared.isEmpty()) return declared;
        return factory != null && StringUtils.hasText(factory.getFactoryLevel())
            ? List.of(factory.getFactoryLevel()) : List.of();
    }

    /**
     * 批量查询多个工厂的能力等级列表。
     *
     * @param factoryCodes 工厂编码列表
     * @return key 为工厂编码，value 为该工厂的能力等级代码列表
     */
    public Map<String, List<String>> batchListCapableLevels(List<String> factoryCodes) {
        if (factoryCodes.isEmpty()) {
            return Map.of();
        }
        List<FactoryLevelCapability> capabilities = capabilityMapper.selectList(
            new QueryWrapper<FactoryLevelCapability>()
                .in("factory_code", factoryCodes)
        );
        return capabilities.stream()
            .collect(Collectors.groupingBy(
                FactoryLevelCapability::getFactoryCode,
                Collectors.mapping(FactoryLevelCapability::getLevelCode, Collectors.toList())
            ));
    }

    /**
     * 查询工厂的能力等级列表。
     *
     * <p>工厂不存在或已删除时返回空列表，由调用方决定如何处理；
     * 避免一个缺失工厂导致整批查询/列表接口失败。</p>
     *
     * @param factoryCode 工厂代码
     * @return 能力等级代码列表，不存在时返回空列表
     */
    public List<String> getFactoryCapableLevels(String factoryCode) {
        if (!StringUtils.hasText(factoryCode)) {
            return List.of();
        }
        FactoryMaster factory = factoryMasterMapper.selectById(factoryCode);
        if (factory == null) {
            return List.of();
        }

        return effectiveLevels(factory, listCapableLevels(factoryCode));
    }

    /**
     * 为工厂扩展一个能力等级。
     *
     * <p>显式使用 {@link Propagation#REQUIRED}，确保在 {@link RskuService#createRsku}
     * 等调用方事务内执行，与 RSKU 创建同属一个事务，避免能力扩展成功但报价创建失败的
     * 数据不一致。</p>
     *
     * @param factoryCode 工厂代码
     * @param level       等级代码
     */
    @Transactional(propagation = Propagation.REQUIRED, noRollbackFor = BusinessException.class)
    public void extendCapability(String factoryCode, String level) {
        FactoryMaster factory = factoryMasterMapper.selectById(factoryCode);
        if (factory == null) {
            throw new ResourceNotFoundException("工厂不存在: " + factoryCode);
        }
        assertCanUpdateFactory(factoryCode);
        validateFactoryLevel(level);

        FactoryLevelCapability existing = capabilityMapper.selectOne(
            new QueryWrapper<FactoryLevelCapability>()
                .eq("factory_code", factoryCode)
                .eq("level_code", level)
        );
        if (existing != null) {
            return;
        }

        // 老数据兼容：若 capability 表为空，先把工厂主等级写入，避免扩展后丢失主等级
        long capabilityCount = capabilityMapper.selectCount(
            new QueryWrapper<FactoryLevelCapability>().eq("factory_code", factoryCode)
        );
        if (capabilityCount == 0) {
            FactoryLevelCapability primary = new FactoryLevelCapability();
            primary.setFactoryCode(factoryCode);
            primary.setLevelCode(factory.getFactoryLevel());
            primary.setIsPrimary(true);
            primary.setCreatedAt(LocalDateTime.now());
            capabilityMapper.insert(primary);
        }

        FactoryLevelCapability capability = new FactoryLevelCapability();
        capability.setFactoryCode(factoryCode);
        capability.setLevelCode(level);
        capability.setIsPrimary(level.equals(factory.getFactoryLevel()));
        capability.setCreatedAt(LocalDateTime.now());
        capabilityMapper.insert(capability);
    }

    private static final List<String> LEVEL_ORDER = List.of("S", "A", "B", "C");

    private List<String> listCapableLevels(String factoryCode) {
        List<String> levels = capabilityMapper.selectList(
            new QueryWrapper<FactoryLevelCapability>()
                .eq("factory_code", factoryCode)
        ).stream()
            .map(FactoryLevelCapability::getLevelCode)
            .distinct()
            .collect(Collectors.toList());
        return sortLevels(levels);
    }

    private List<String> sortLevels(List<String> levels) {
        List<String> sorted = new ArrayList<>(levels);
        sorted.sort((a, b) -> {
            int idxA = LEVEL_ORDER.indexOf(a);
            int idxB = LEVEL_ORDER.indexOf(b);
            if (idxA >= 0 && idxB >= 0) {
                return Integer.compare(idxA, idxB);
            }
            return idxA >= 0 ? -1 : (idxB >= 0 ? 1 : a.compareTo(b));
        });
        return sorted;
    }
}
