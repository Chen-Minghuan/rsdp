package com.rsdp.service.scheme;

import com.rsdp.service.system.AuditLogService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.rsdp.common.PageResult;
import com.rsdp.dto.request.ProjectRequest;
import com.rsdp.dto.request.ProjectShareRequest;
import com.rsdp.dto.response.ProjectDetailResponse;
import com.rsdp.dto.response.ProjectResponse;
import com.rsdp.dto.response.SchemeSummaryResponse;
import com.rsdp.entity.Project;
import com.rsdp.entity.Scheme;
import com.rsdp.entity.SysUser;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ForbiddenException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.ProjectMapper;
import com.rsdp.mapper.SchemeMapper;
import com.rsdp.mapper.SysUserMapper;
import com.rsdp.security.SecurityOperatorContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import com.rsdp.util.IdGenerator;
import java.util.stream.Collectors;

/**
 * 设计项目服务：项目 CRUD 与归属校验，详情聚合项目下方案。
 */
@Service
@RequiredArgsConstructor
public class ProjectService {

    private final ProjectMapper projectMapper;
    private final SchemeMapper schemeMapper;
    private final SysUserMapper sysUserMapper;
    private final AuditLogService auditLogService;
    private final SchemeSalePriceService schemeSalePriceService;

    /**
     * 分页查询项目列表。
     *
     * @param keyword 关键词（匹配项目名称/企业名称，可选）
     * @param scope   范围：all=全部（仅 ADMIN 生效），mine=仅自己的；为空时非 ADMIN 仅自己的、ADMIN 全部
     * @param page    页码（从 1 开始）
     * @param size    每页条数
     * @return 分页结果
     */
    public PageResult<ProjectResponse> list(String keyword, String scope, long page, long size) {
        String userId = currentUserIdRequired();
        boolean admin = SecurityOperatorContext.isCurrentUserAdmin();
        boolean ownerOnly = !admin || "mine".equalsIgnoreCase(scope);

        QueryWrapper<Project> wrapper = new QueryWrapper<>();
        if (ownerOnly) {
            wrapper.eq("owner_id", userId);
        }
        if (StringUtils.hasText(keyword)) {
            wrapper.and(w -> w.like("project_name", keyword).or().like("company_name", keyword));
        }
        wrapper.orderByDesc("created_at");

        Page<Project> result = projectMapper.selectPage(Page.of(page, size), wrapper);
        Map<String, SchemeStats> statsMap = batchSchemeStats(
            result.getRecords().stream().map(Project::getProjectId).toList());
        List<ProjectResponse> rows = result.getRecords().stream()
            .map(p -> toResponse(p, statsMap.get(p.getProjectId())))
            .toList();
        return PageResult.of(result.getTotal(), page, size, rows);
    }

    /**
     * 创建设计项目。企业名称留空时默认取当前登录用户的企业（企业团队轻量版）。
     *
     * @param request 创建请求
     * @return 创建后的项目
     */
    @Transactional
    public ProjectResponse create(ProjectRequest request) {
        String userId = currentUserIdRequired();
        Project project = new Project();
        project.setProjectId(IdGenerator.projectId());
        project.setProjectName(request.getProjectName().trim());
        project.setProjectType(StringUtils.hasText(request.getProjectType()) ? request.getProjectType() : null);
        project.setCompanyName(resolveCompanyName(request, userId));
        project.setRemark(StringUtils.hasText(request.getRemark()) ? request.getRemark() : null);
        project.setOwnerId(userId);
        project.setStatus("active");
        project.setCreatedAt(LocalDateTime.now());
        project.setUpdatedAt(LocalDateTime.now());
        projectMapper.insert(project);
        auditLogService.logCreate("project", project.getProjectId(), project, currentUsername());
        return toResponse(project, null);
    }

    /**
     * 解析项目企业名称：请求值优先；为空时回退当前登录用户的企业名称。
     *
     * @param request 创建请求
     * @param userId  当前登录用户 ID
     * @return 企业名称，请求与用户均无企业时为 null
     */
    private String resolveCompanyName(ProjectRequest request, String userId) {
        if (StringUtils.hasText(request.getCompanyName())) {
            return request.getCompanyName();
        }
        SysUser currentUser = sysUserMapper.selectById(userId);
        return currentUser != null && StringUtils.hasText(currentUser.getCompanyName())
            ? currentUser.getCompanyName()
            : null;
    }

    /**
     * 查询项目详情（含项目下方案列表）。
     *
     * @param projectId 项目 ID
     * @return 项目详情
     */
    public ProjectDetailResponse detail(String projectId) {
        Project project = getAccessibleProject(projectId);
        List<Scheme> schemes = schemeMapper.selectList(new QueryWrapper<Scheme>()
            .eq("project_id", projectId)
            .orderByDesc("created_at"));

        // 售价合计（销售价口径改造，方式 A）：批量实时换算各方案售价合计，项目级为其求和
        Map<String, BigDecimal> saleByScheme = schemeSalePriceService.batchTotalSalePrices(
            schemes.stream().map(Scheme::getSchemeId).toList());

        ProjectDetailResponse response = new ProjectDetailResponse();
        copyBaseFields(toResponse(project, null), response);
        response.setSchemes(schemes.stream()
            .map(s -> toSchemeSummary(s, saleByScheme.getOrDefault(s.getSchemeId(), BigDecimal.ZERO)))
            .toList());
        response.setSchemeCount(schemes.size());
        // 成本口径总价仅平台员工可见；销售价合计全角色可见
        response.setTotalPrice(SecurityOperatorContext.isPlatformStaff()
            ? schemes.stream()
                .map(Scheme::getTotalPrice)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
            : null);
        response.setTotalSalePrice(saleByScheme.values().stream()
            .reduce(BigDecimal.ZERO, BigDecimal::add));
        return response;
    }

    /**
     * 更新设计项目。
     *
     * @param projectId 项目 ID
     * @param request   更新请求（仅更新非空字段）
     * @return 更新后的项目
     */
    @Transactional
    public ProjectResponse update(String projectId, ProjectRequest request) {
        Project project = getAccessibleProject(projectId);
        Project oldSnapshot = snapshot(project);
        if (StringUtils.hasText(request.getProjectName())) {
            project.setProjectName(request.getProjectName().trim());
        }
        if (request.getProjectType() != null) {
            project.setProjectType(StringUtils.hasText(request.getProjectType()) ? request.getProjectType() : null);
        }
        if (request.getCompanyName() != null) {
            project.setCompanyName(StringUtils.hasText(request.getCompanyName()) ? request.getCompanyName() : null);
        }
        if (request.getRemark() != null) {
            project.setRemark(StringUtils.hasText(request.getRemark()) ? request.getRemark() : null);
        }
        project.setUpdatedAt(LocalDateTime.now());
        projectMapper.updateById(project);
        auditLogService.logUpdate("project", projectId, oldSnapshot, project, currentUsername());
        Map<String, SchemeStats> statsMap = batchSchemeStats(List.of(projectId));
        return toResponse(project, statsMap.get(projectId));
    }

    /**
     * 软删除设计项目；项目下方案保留，project_id 置空。
     *
     * @param projectId 项目 ID
     */
    @Transactional
    public void delete(String projectId) {
        Project project = getAccessibleProject(projectId);
        Project oldSnapshot = snapshot(project);
        projectMapper.deleteById(projectId);
        schemeMapper.update(null, new UpdateWrapper<Scheme>()
            .eq("project_id", projectId)
            .set("project_id", null));
        auditLogService.logDelete("project", projectId, oldSnapshot, currentUsername());
    }

    /**
     * 设置项目画布分享开关（阶段 9）。仅项目负责人或 ADMIN。
     *
     * @param projectId 项目 ID
     * @param request   分享请求（开关 + 有效期天数，空=永久）
     * @return 更新后的项目
     */
    @Transactional
    public ProjectResponse updateShare(String projectId, ProjectShareRequest request) {
        Project project = getAccessibleProject(projectId);
        Project oldSnapshot = snapshot(project);

        project.setShareEnabled(request.getShareEnabled());
        if (Boolean.TRUE.equals(request.getShareEnabled()) && request.getExpireDays() != null) {
            project.setShareExpireAt(LocalDateTime.now().plusDays(request.getExpireDays()));
        } else {
            project.setShareExpireAt(null);
        }
        project.setUpdatedAt(LocalDateTime.now());
        projectMapper.updateById(project);
        auditLogService.logUpdate("project", projectId, oldSnapshot, project, currentUsername());
        return toResponse(project, null);
    }

    /**
     * 校验项目存在且当前用户可访问（归属人或 ADMIN）。
     *
     * @param projectId 项目 ID
     * @return 项目实体
     */
    public Project getAccessibleProject(String projectId) {
        Project project = projectMapper.selectById(projectId);
        if (project == null) {
            throw new ResourceNotFoundException("项目不存在: " + projectId);
        }
        if (!SecurityOperatorContext.isCurrentUserAdmin()
            && !project.getOwnerId().equals(SecurityOperatorContext.currentUserId())) {
            throw new ForbiddenException("无权访问该项目: " + projectId);
        }
        return project;
    }

    private String currentUserIdRequired() {
        String userId = SecurityOperatorContext.currentUserId();
        if (!StringUtils.hasText(userId)) {
            throw new BusinessException("无法获取当前用户 ID");
        }
        return userId;
    }

    private String currentUsername() {
        String username = SecurityOperatorContext.currentUsername();
        return StringUtils.hasText(username) ? username : "unknown";
    }

    private Project snapshot(Project source) {
        Project copy = new Project();
        copy.setProjectId(source.getProjectId());
        copy.setProjectName(source.getProjectName());
        copy.setProjectType(source.getProjectType());
        copy.setCompanyName(source.getCompanyName());
        copy.setOwnerId(source.getOwnerId());
        copy.setRemark(source.getRemark());
        copy.setStatus(source.getStatus());
        copy.setShareEnabled(source.getShareEnabled());
        copy.setShareExpireAt(source.getShareExpireAt());
        copy.setCreatedAt(source.getCreatedAt());
        copy.setUpdatedAt(source.getUpdatedAt());
        return copy;
    }

    private ProjectResponse toResponse(Project project, SchemeStats stats) {
        ProjectResponse response = new ProjectResponse();
        response.setProjectId(project.getProjectId());
        response.setProjectName(project.getProjectName());
        response.setProjectType(project.getProjectType());
        response.setCompanyName(project.getCompanyName());
        response.setOwnerId(project.getOwnerId());
        response.setStatus(project.getStatus());
        response.setRemark(project.getRemark());
        response.setShareEnabled(project.getShareEnabled());
        response.setShareExpireAt(project.getShareExpireAt());
        response.setSchemeCount(stats != null ? stats.count() : 0);
        // 成本口径总价仅平台员工可见；销售价合计全角色可见
        response.setTotalPrice(SecurityOperatorContext.isPlatformStaff()
            ? (stats != null ? stats.totalPrice() : BigDecimal.ZERO)
            : null);
        response.setTotalSalePrice(stats != null ? stats.totalSalePrice() : BigDecimal.ZERO);
        response.setCreatedAt(project.getCreatedAt());
        response.setUpdatedAt(project.getUpdatedAt());
        return response;
    }

    private void copyBaseFields(ProjectResponse source, ProjectDetailResponse target) {
        target.setProjectId(source.getProjectId());
        target.setProjectName(source.getProjectName());
        target.setProjectType(source.getProjectType());
        target.setCompanyName(source.getCompanyName());
        target.setOwnerId(source.getOwnerId());
        target.setStatus(source.getStatus());
        target.setRemark(source.getRemark());
        target.setCreatedAt(source.getCreatedAt());
        target.setUpdatedAt(source.getUpdatedAt());
    }

    private SchemeSummaryResponse toSchemeSummary(Scheme scheme, BigDecimal totalSalePrice) {
        SchemeSummaryResponse summary = new SchemeSummaryResponse();
        summary.setSchemeId(scheme.getSchemeId());
        summary.setSchemeName(scheme.getSchemeName());
        summary.setItemCount(scheme.getItemCount());
        // 成本口径总价仅平台员工可见；其他角色用 totalSalePrice（销售价合计，全角色可见）
        summary.setTotalPrice(SecurityOperatorContext.isPlatformStaff() ? scheme.getTotalPrice() : null);
        summary.setTotalSalePrice(totalSalePrice);
        summary.setCreatedBy(scheme.getCreatedBy());
        summary.setCreatedAt(scheme.getCreatedAt());
        return summary;
    }

    private Map<String, SchemeStats> batchSchemeStats(List<String> projectIds) {
        if (projectIds.isEmpty()) {
            return Map.of();
        }
        List<Map<String, Object>> rows = schemeMapper.selectMaps(new QueryWrapper<Scheme>()
            .select("project_id", "COUNT(*) AS scheme_count", "COALESCE(SUM(total_price), 0) AS total_price")
            .in("project_id", projectIds)
            .groupBy("project_id"));
        // 售价合计（销售价口径，方式 A 响应层实时换算）：按项目聚合各方案售价合计
        Map<String, BigDecimal> saleByProject = batchProjectSaleTotals(projectIds);
        return rows.stream().collect(Collectors.toMap(
            row -> (String) row.get("project_id"),
            row -> new SchemeStats(
                ((Number) row.get("scheme_count")).intValue(),
                row.get("total_price") instanceof BigDecimal bd ? bd : new BigDecimal(row.get("total_price").toString()),
                saleByProject.getOrDefault((String) row.get("project_id"), BigDecimal.ZERO)),
            (a, b) -> a
        ));
    }

    /**
     * 批量聚合项目销售价合计：项目下各方案售价合计（{@link SchemeSalePriceService} 实时换算）求和。
     *
     * @param projectIds 项目 ID 列表
     * @return projectId → 销售价合计（无方案或无已定价项的项目不出现）
     */
    private Map<String, BigDecimal> batchProjectSaleTotals(List<String> projectIds) {
        List<Scheme> schemes = schemeMapper.selectList(new QueryWrapper<Scheme>()
            .select("scheme_id", "project_id")
            .in("project_id", projectIds));
        if (schemes.isEmpty()) {
            return Map.of();
        }
        Map<String, BigDecimal> saleByScheme = schemeSalePriceService.batchTotalSalePrices(
            schemes.stream().map(Scheme::getSchemeId).toList());
        Map<String, BigDecimal> result = new java.util.HashMap<>();
        for (Scheme scheme : schemes) {
            BigDecimal saleTotal = saleByScheme.get(scheme.getSchemeId());
            if (saleTotal != null) {
                result.merge(scheme.getProjectId(), saleTotal, BigDecimal::add);
            }
        }
        return result;
    }

    private record SchemeStats(int count, BigDecimal totalPrice, BigDecimal totalSalePrice) {
    }
}
