package com.rsdp.service.floorplan;

import com.rsdp.service.system.AuditLogService;

import static com.rsdp.service.floorplan.FloorPlanService.CONFIDENCE_HIGH;
import static com.rsdp.service.floorplan.FloorPlanService.DIM_SOURCE_MANUAL;
import static com.rsdp.service.floorplan.FloorPlanService.GEOMETRY_SOURCE_CAD;
import static com.rsdp.service.floorplan.FloorPlanService.STATUS_AWAITING_CONFIRM;
import static com.rsdp.service.floorplan.FloorPlanService.STATUS_CONFIRMED;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.rsdp.dto.request.FloorPlanConfirmRequest;
import com.rsdp.dto.response.FloorPlanAnalysisResponse;
import com.rsdp.entity.FloorPlanAnalysis;
import com.rsdp.entity.FloorPlanRoom;
import com.rsdp.entity.FloorPlanSceneRevision;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.FloorPlanAnalysisMapper;
import com.rsdp.mapper.FloorPlanRoomMapper;
import com.rsdp.mapper.FloorPlanSceneRevisionMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
final class FloorPlanRoomEdit {

    private final FloorPlanAnalysisMapper analysisMapper;
    private final FloorPlanRoomMapper roomMapper;
    private final AuditLogService auditLogService;
    private final FloorPlanSceneRevisionService sceneRevisionService;
    private final FloorPlanSceneRevisionMapper sceneRevisionMapper;
    private final FloorPlanAccess floorPlanAccess;
    private final FloorPlanJson floorPlanJson;
    private final FloorPlanResponses floorPlanResponses;

    FloorPlanAnalysisResponse confirmRooms(String analysisId, FloorPlanConfirmRequest request) {
        if (request.getAnalysisRevision() != null || request.getBaseRoomRevision() != null) {
            return editRevisionRooms(analysisId, request);
        }
        return legacyConfirmRooms(analysisId, request);
    }

    FloorPlanAnalysisResponse editRevisionRooms(String analysisId, FloorPlanConfirmRequest request) {
        if (request.getAnalysisRevision() == null || request.getBaseRoomRevision() == null) {
            throw new BusinessException("analysisRevision 与 baseRoomRevision 必须成对携带");
        }
        // ① 锁 analysis
        FloorPlanAnalysis analysis = analysisMapper.selectByIdForUpdate(analysisId);
        if (analysis == null) {
            throw new ResourceNotFoundException("户型图分析不存在: " + analysisId);
        }
        FloorPlanAccess.assertCanAccess(analysis);
        if (!STATUS_AWAITING_CONFIRM.equals(analysis.getStatus())
            && !STATUS_CONFIRMED.equals(analysis.getStatus())) {
            throw new BusinessException("当前状态不允许人工校正（仅识别完成待确认后可提交），当前状态: " + analysis.getStatus());
        }
        // ② 锁目标 revision 并校验工作指针与可编辑状态（Invariant 10）
        Integer revisionNo = request.getAnalysisRevision();
        FloorPlanSceneRevision revision = sceneRevisionService.lockRevision(analysisId, revisionNo);
        if (revision == null) {
            throw new ResourceNotFoundException("Scene Revision 不存在或不属于该分析: " + revisionNo);
        }
        if (!FloorPlanSceneRevisionService.revisionEquals(analysis.getWorkingAnalysisRevision(), revisionNo)) {
            throw FloorPlanSceneRevisionService.revisionNotEditable(
                "目标 Revision 不是当前工作 Revision（working=" + analysis.getWorkingAnalysisRevision() + "）");
        }
        if (!FloorPlanSceneRevisionService.EDITABLE_STATUSES.contains(revision.getRevisionStatus())) {
            throw FloorPlanSceneRevisionService.revisionNotEditable(
                "Revision 状态 " + revision.getRevisionStatus() + " 不允许编辑");
        }

        String operator = SecurityOperatorContext.currentUsername();
        String submitHash = sceneRevisionService.submitHash(request.getRooms());
        // ③ 幂等重放：同 base + 同内容 → 返回当前状态，不产生重复写
        if (FloorPlanSceneRevisionService.revisionEquals(revision.getRoomSubmitBase(),
            request.getBaseRoomRevision())
            && submitHash != null && submitHash.equals(revision.getRoomSubmitHash())) {
            log.info("rooms 提交幂等重放，analysisId={}，revision={}，base={}",
                analysisId, revisionNo, request.getBaseRoomRevision());
            return floorPlanResponses.assembleRevisionResponse(analysis, revision);
        }
        // ④ 乐观版本校验（Invariant 4：roomRevision 与 analysisRevision 是两个维度）
        if (!FloorPlanSceneRevisionService.revisionEquals(revision.getRoomRevision(),
            request.getBaseRoomRevision())) {
            throw FloorPlanSceneRevisionService.versionConflict(
                "baseRoomRevision=" + request.getBaseRoomRevision()
                    + " 与当前 roomRevision=" + revision.getRoomRevision() + " 不一致，请刷新后重试");
        }

        // ⑤ 整体替换该 Revision 房间 + Diff
        replaceRevisionRooms(analysis, revision, request.getRooms(), operator, true);

        // ⑥ 版本推进 + 状态迁移 + 幂等键
        revision.setRoomRevision(revision.getRoomRevision() + 1);
        revision.setRevisionStatus(FloorPlanSceneRevision.STATUS_EDITING);
        revision.setRoomSubmitBase(request.getBaseRoomRevision());
        revision.setRoomSubmitHash(submitHash);
        sceneRevisionMapper.updateByRevision(revision);
        sceneRevisionService.applyReadinessTransition(revision);

        analysis.setUpdatedAt(LocalDateTime.now());
        analysisMapper.updateById(analysis);
        return floorPlanResponses.assembleRevisionResponse(analysis, sceneRevisionService.getRevision(analysisId, revisionNo));
    }

    /**
     * legacy 兼容包装（V20 §18.7 选项 2）：旧前端/官网/视觉通道不带 Revision 参数时，
     * 仅 latest=1 的分析允许（否则 400 REVISION_REQUIRED），内部绑定 Revision 1，
     * 保持旧可观察语义（整体替换 + status=confirmed + confirmed_rooms 快照 + 审计），
     * 同事务内把 Revision 1 置 ACTIVE（隐式激活：active=1、working=NULL）。
     *
     * @param analysisId 分析批次 ID
     * @param request    校正后的空间列表 + 可选比例尺/项目
     * @return 校正后的分析详情
     */
    private FloorPlanAnalysisResponse legacyConfirmRooms(String analysisId, FloorPlanConfirmRequest request) {
        FloorPlanAnalysis analysis = analysisMapper.selectByIdForUpdate(analysisId);
        if (analysis == null) {
            throw new ResourceNotFoundException("户型图分析不存在: " + analysisId);
        }
        FloorPlanAccess.assertCanAccess(analysis);
        // 状态机：仅识别完成待确认（或已确认后再次修改）可提交校正
        if (!STATUS_AWAITING_CONFIRM.equals(analysis.getStatus())
            && !STATUS_CONFIRMED.equals(analysis.getStatus())) {
            throw new BusinessException("当前状态不允许人工校正（仅识别完成待确认后可提交），当前状态: " + analysis.getStatus());
        }
        if (analysis.getLatestAnalysisRevision() != null && analysis.getLatestAnalysisRevision() != 1) {
            throw new BusinessException(400,
                "REVISION_REQUIRED: 该分析已存在多个 Scene Revision，请显式携带 analysisRevision + baseRoomRevision 提交");
        }

        String operator = SecurityOperatorContext.currentUsername();
        FloorPlanSceneRevision revision = sceneRevisionService.lockRevision(analysisId, 1);
        if (revision == null) {
            // 防御：V20 回填前创建且未完成解析的记录，补建 Revision 1
            revision = new FloorPlanSceneRevision();
            revision.setAnalysisId(analysisId);
            revision.setAnalysisRevision(1);
            revision.setRevisionTrigger(FloorPlanSceneRevision.TRIGGER_LEGACY_IMPORT);
            revision.setRevisionStatus(FloorPlanSceneRevision.STATUS_READY);
            revision.setRoomRevision(1);
            revision.setFurnitureRevision(1);
            revision.setCreatedAt(LocalDateTime.now());
            sceneRevisionMapper.insert(revision);
        }
        if (!FloorPlanSceneRevisionService.EDITABLE_STATUSES.contains(revision.getRevisionStatus())
            && !FloorPlanSceneRevision.STATUS_ACTIVE.equals(revision.getRevisionStatus())) {
            throw FloorPlanSceneRevisionService.revisionNotEditable(
                "Revision 状态 " + revision.getRevisionStatus() + " 不允许编辑");
        }

        List<FloorPlanConfirmRequest.RoomItem> items = request.getRooms() != null
            ? request.getRooms() : List.of();
        replaceRevisionRooms(analysis, revision, items, operator, true);

        // V14：传了 projectId 则校验项目可见性后覆盖写入项目归属（补挂/改挂），并记审计日志
        if (StringUtils.hasText(request.getProjectId())) {
            String newProjectId = floorPlanAccess.resolveAccessibleProjectId(request.getProjectId());
            if (!newProjectId.equals(analysis.getProjectId())) {
                String oldProjectId = analysis.getProjectId();
                analysis.setProjectId(newProjectId);
                auditLogService.logAction("floor_plan_analysis", analysisId, "LINK_PROJECT",
                    oldProjectId != null ? Map.of("projectId", oldProjectId) : null,
                    Map.of("projectId", newProjectId),
                    SecurityOperatorContext.currentUsername());
                log.info("户型图分析已挂靠项目，analysisId={}，projectId={} → {}",
                    analysisId, oldProjectId, newProjectId);
            }
        }

        // 旧可观察语义：status=confirmed + confirmed_rooms 快照 + 审计；同事务隐式激活 Revision 1
        LocalDateTime now = LocalDateTime.now();
        revision.setRoomRevision(2);
        revision.setRevisionStatus(FloorPlanSceneRevision.STATUS_ACTIVE);
        revision.setConfirmedAt(now);
        revision.setActivatedAt(now);
        revision.setActivatedBy(operator);
        sceneRevisionMapper.updateByRevision(revision);

        analysis.setStatus(STATUS_CONFIRMED);
        analysis.setConfirmedRooms(floorPlanJson.toJson(items));
        if (request.getScaleRatio() != null) {
            analysis.setScaleRatio(request.getScaleRatio());
        }
        analysis.setActiveAnalysisRevision(1);
        analysis.setWorkingAnalysisRevision(null);
        analysis.setLatestAnalysisRevision(1);
        analysis.setUpdatedAt(now);
        updateAnalysis(analysis);
        auditLogService.logUpdate("floor_plan_analysis", analysisId, null, analysis,
            SecurityOperatorContext.currentUsername());

        return floorPlanResponses.assembleRevisionResponse(analysis, revision);
    }

    /**
     * 分析记录更新（BUG-2 修复）：MyBatis-Plus updateById 与 update(entity, wrapper)
     * 的实体 SET 都跳过 null 字段——working 指针需要清空时必须经 Wrapper 显式
     * {@code set(..., null)} 才会落库；其余字段仍走实体（含 JSONB TypeHandler）。
     *
     * @param analysis 已就地完成字段修改的分析实体
     */
    void updateAnalysis(FloorPlanAnalysis analysis) {
        com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<FloorPlanAnalysis> wrapper =
            new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<FloorPlanAnalysis>()
                .eq("analysis_id", analysis.getAnalysisId());
        if (analysis.getWorkingAnalysisRevision() == null) {
            wrapper.set("working_analysis_revision", null);
        }
        analysisMapper.update(analysis, wrapper);
    }

    /**
     * 整体替换某 Revision 的房间集合（V20，§8.4.1：所有读写带 analysis_id + analysis_revision
     * 双条件）：带 roomId 就地更新、不带 roomId 新增、未提交的已识别空间软删。
     * 视觉识别空间按人工提交的矩形尺寸重算并标记 manual/high；CAD 空间只允许校正名称、
     * 类型和顺序，精确多边形、面积、包围盒及 CAD 尺寸元数据保持不变。
     * 提交即视为人工确认：在列房间 confirmation_status=CONFIRMED，并记录 ADD/DELETE/UPDATE Diff。
     *
     * @param analysis      分析记录
     * @param revision      目标 Revision（已锁）
     * @param items         提交的空间列表
     * @param operator      操作人
     * @param recordDiff    是否记录 Diff 反馈
     */
    private void replaceRevisionRooms(FloorPlanAnalysis analysis, FloorPlanSceneRevision revision,
                                      List<FloorPlanConfirmRequest.RoomItem> items,
                                      String operator, boolean recordDiff) {
        String analysisId = analysis.getAnalysisId();
        Integer revisionNo = revision.getAnalysisRevision();
        List<FloorPlanRoom> existingRooms = roomMapper.selectList(new QueryWrapper<FloorPlanRoom>()
            .eq("analysis_id", analysisId)
            .eq("analysis_revision", revisionNo));
        Map<String, FloorPlanRoom> existingMap = existingRooms.stream()
            .collect(Collectors.toMap(FloorPlanRoom::getRoomId, Function.identity()));

        Set<String> submittedIds = new HashSet<>();
        for (FloorPlanConfirmRequest.RoomItem item : items) {
            if (StringUtils.hasText(item.getRoomId())) {
                if (!existingMap.containsKey(item.getRoomId())) {
                    throw new BusinessException("空间不存在或不属于该分析 Revision: " + item.getRoomId());
                }
                submittedIds.add(item.getRoomId());
            }
        }

        LocalDateTime now = LocalDateTime.now();
        // 未提交的已识别空间视为误识别，软删（MP 逻辑删除：deleteById 生成
        // SET deleted_at=now() WHERE deleted_at IS NULL；setDeletedAt+updateById 不落库）
        for (FloorPlanRoom room : existingRooms) {
            if (!submittedIds.contains(room.getRoomId())) {
                room.setDeletedAt(now);
                roomMapper.deleteById(room.getRoomId());
                if (recordDiff) {
                    sceneRevisionService.recordFeedback(analysisId, revisionNo, revision.getParserVersion(),
                        com.rsdp.entity.CadAnalysisFeedback.OBJECT_TYPE_ROOM, room.getRoomId(),
                        com.rsdp.entity.CadAnalysisFeedback.TYPE_DELETE,
                        Map.of("label", room.getLabel() != null ? room.getLabel() : "",
                            "roomType", room.getRoomType()), operator);
                }
            }
        }

        int sort = 0;
        for (FloorPlanConfirmRequest.RoomItem item : items) {
            String roomType = FloorPlanGeometry.normalizeRoomType(item.getRoomType());
            BigDecimal areaM2 = FloorPlanGeometry.computeAreaM2(item.getWidthMm(), item.getDepthMm());
            String bboxJson = floorPlanJson.toJson(item.getBbox());
            if (StringUtils.hasText(item.getRoomId())) {
                FloorPlanRoom room = existingMap.get(item.getRoomId());
                boolean changed = false;
                if (!roomType.equals(room.getRoomType())) {
                    changed = true;
                }
                if (StringUtils.hasText(item.getLabel()) && !item.getLabel().trim().equals(room.getLabel())) {
                    changed = true;
                }
                room.setRoomType(roomType);
                if (StringUtils.hasText(item.getLabel())) {
                    room.setLabel(item.getLabel().trim());
                }
                if (!GEOMETRY_SOURCE_CAD.equals(room.getGeometrySource())) {
                    if (!java.util.Objects.equals(room.getWidthMm(), item.getWidthMm())
                        || !java.util.Objects.equals(room.getDepthMm(), item.getDepthMm())) {
                        changed = true;
                    }
                    room.setWidthMm(item.getWidthMm());
                    room.setDepthMm(item.getDepthMm());
                    room.setAreaM2(areaM2);
                    room.setBbox(bboxJson);
                    room.setDimensionSource(DIM_SOURCE_MANUAL);
                    room.setDimensionConfidence(CONFIDENCE_HIGH);
                }
                room.setSortOrder(sort);
                room.setConfirmationStatus("CONFIRMED");
                room.setUpdatedAt(now);
                roomMapper.updateById(room);
                if (recordDiff && changed) {
                    sceneRevisionService.recordFeedback(analysisId, revisionNo, revision.getParserVersion(),
                        com.rsdp.entity.CadAnalysisFeedback.OBJECT_TYPE_ROOM, room.getRoomId(),
                        com.rsdp.entity.CadAnalysisFeedback.TYPE_UPDATE,
                        Map.of("roomType", roomType,
                            "label", room.getLabel() != null ? room.getLabel() : "",
                            "widthMm", room.getWidthMm() != null ? room.getWidthMm() : 0,
                            "depthMm", room.getDepthMm() != null ? room.getDepthMm() : 0), operator);
                }
            } else {
                FloorPlanRoom room = new FloorPlanRoom();
                room.setRoomId(IdGenerator.floorPlanRoomId());
                room.setAnalysisId(analysisId);
                room.setAnalysisRevision(revisionNo);
                room.setRoomType(roomType);
                if (StringUtils.hasText(item.getLabel())) {
                    room.setLabel(item.getLabel().trim());
                }
                room.setWidthMm(item.getWidthMm());
                room.setDepthMm(item.getDepthMm());
                room.setAreaM2(areaM2);
                room.setBbox(bboxJson);
                room.setDimensionSource(DIM_SOURCE_MANUAL);
                room.setDimensionConfidence(CONFIDENCE_HIGH);
                room.setConfirmationStatus("CONFIRMED");
                room.setSortOrder(sort);
                room.setCreatedAt(now);
                room.setUpdatedAt(now);
                roomMapper.insert(room);
                if (recordDiff) {
                    sceneRevisionService.recordFeedback(analysisId, revisionNo, revision.getParserVersion(),
                        com.rsdp.entity.CadAnalysisFeedback.OBJECT_TYPE_ROOM, room.getRoomId(),
                        com.rsdp.entity.CadAnalysisFeedback.TYPE_ADD,
                        Map.of("roomType", roomType,
                            "label", room.getLabel() != null ? room.getLabel() : ""), operator);
                }
            }
            sort++;
        }
    }

    /** confirmed_rooms 快照元素（与旧确认提交结构兼容：roomId/roomType/label/尺寸/bbox）。 */
    Map<String, Object> toConfirmedRoomSnapshot(FloorPlanRoom room) {
        Map<String, Object> snapshot = new HashMap<>();
        snapshot.put("roomId", room.getRoomId());
        snapshot.put("roomType", room.getRoomType());
        snapshot.put("label", room.getLabel());
        snapshot.put("widthMm", room.getWidthMm());
        snapshot.put("depthMm", room.getDepthMm());
        snapshot.put("bbox", floorPlanResponses.parseBBox(room.getBbox()));
        return snapshot;
    }
}
