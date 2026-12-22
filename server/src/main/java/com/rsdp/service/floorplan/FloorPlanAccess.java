package com.rsdp.service.floorplan;

import com.rsdp.service.scheme.ProjectService;

import com.rsdp.entity.FloorPlanAnalysis;
import com.rsdp.entity.Project;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.ProjectMapper;
import com.rsdp.security.SecurityOperatorContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
@RequiredArgsConstructor
final class FloorPlanAccess {

    private final ProjectService projectService;
    private final ProjectMapper projectMapper;

    /**
     * 校验并规整归属项目 ID（V14）：非空时去首尾空白并复用
     * {@link ProjectService#getAccessibleProject} 校验项目存在（未软删）且当前用户可见
     * （归属人或 ADMIN）；空值返回 null（不挂项目）。
     *
     * @param projectId 项目 ID，可空
     * @return 规整后的项目 ID，空入参返回 null
     */
    String resolveAccessibleProjectId(String projectId) {
        if (!StringUtils.hasText(projectId)) {
            return null;
        }
        String trimmed = projectId.trim();
        projectService.getAccessibleProject(trimmed);
        return trimmed;
    }

    /**
     * 规整户型名称/备注（V14）：去首尾空白，空值返回 null；
     * 超过 source_name 列长（128）抛 400 中文提示。
     */
    static String normalizeSourceName(String sourceName) {
        if (!StringUtils.hasText(sourceName)) {
            return null;
        }
        String trimmed = sourceName.trim();
        if (trimmed.length() > 128) {
            throw new BusinessException("户型名称长度不能超过 128");
        }
        return trimmed;
    }

    /** 详情项目名称解析：无归属或项目已删除返回 null（防御性，不阻断详情查询）。 */
    String resolveProjectName(String projectId) {
        if (!StringUtils.hasText(projectId)) {
            return null;
        }
        Project project = projectMapper.selectById(projectId);
        return project != null ? project.getProjectName() : null;
    }

    /**
     * 归属校验：平台运营人员（ADMIN/EDITOR）可访问任意分析，其他用户仅能访问自己创建的
     * （与 async_task 同口径，v3.0 §3 数据归属）。
     */
    static void assertCanAccess(FloorPlanAnalysis analysis) {
        if (!SecurityOperatorContext.isPlatformStaff()) {
            String currentUser = SecurityOperatorContext.currentUsername();
            String creator = analysis.getCreatedBy();
            if (creator == null || !creator.equals(currentUser)) {
                throw new ResourceNotFoundException("户型图分析不存在: " + analysis.getAnalysisId());
            }
        }
    }
}
