package com.rsdp.service.floorplan;

import static com.rsdp.service.floorplan.FloorPlanService.STATUS_AWAITING_CONFIRM;
import static com.rsdp.service.floorplan.FloorPlanService.STATUS_CONFIRMED;

import com.rsdp.dto.request.FloorPlanFurnitureConfirmRequest;
import com.rsdp.dto.response.FloorPlanFurnitureEditResponse;
import com.rsdp.dto.response.FloorPlanPoint;
import com.rsdp.entity.FloorPlanAnalysis;
import com.rsdp.entity.FloorPlanFurniture;
import com.rsdp.entity.FloorPlanRoom;
import com.rsdp.entity.FloorPlanSceneRevision;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.FloorPlanAnalysisMapper;
import com.rsdp.mapper.FloorPlanFurnitureMapper;
import com.rsdp.mapper.FloorPlanRoomMapper;
import com.rsdp.mapper.FloorPlanSceneRevisionMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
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
final class FloorPlanFurnitureEdit {

    private final FloorPlanAnalysisMapper analysisMapper;
    private final FloorPlanRoomMapper roomMapper;
    private final FloorPlanSceneRevisionService sceneRevisionService;
    private final FloorPlanSceneRevisionMapper sceneRevisionMapper;
    private final FloorPlanFurnitureMapper furnitureMapper;
    private final FloorPlanJson floorPlanJson;
    private final FloorPlanResponses floorPlanResponses;

    FloorPlanFurnitureEditResponse editRevisionFurniture(String analysisId,
                                                                FloorPlanFurnitureConfirmRequest request) {
        // ① 锁 analysis
        FloorPlanAnalysis analysis = analysisMapper.selectByIdForUpdate(analysisId);
        if (analysis == null) {
            throw new ResourceNotFoundException("户型图分析不存在: " + analysisId);
        }
        FloorPlanAccess.assertCanAccess(analysis);
        if (!STATUS_AWAITING_CONFIRM.equals(analysis.getStatus())
            && !STATUS_CONFIRMED.equals(analysis.getStatus())) {
            throw new BusinessException("当前状态不允许家具校正（仅识别完成待确认后可提交），当前状态: " + analysis.getStatus());
        }
        // ② 锁目标 revision + 工作指针/状态校验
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
        String submitHash = sceneRevisionService.submitHash(request.getFurniture());
        // ③ 幂等重放
        if (FloorPlanSceneRevisionService.revisionEquals(revision.getFurnitureSubmitBase(),
            request.getBaseFurnitureRevision())
            && submitHash != null && submitHash.equals(revision.getFurnitureSubmitHash())) {
            log.info("furniture 提交幂等重放，analysisId={}，revision={}，base={}",
                analysisId, revisionNo, request.getBaseFurnitureRevision());
            return buildFurnitureEditResponse(revision);
        }
        // ④ 乐观版本校验
        if (!FloorPlanSceneRevisionService.revisionEquals(revision.getFurnitureRevision(),
            request.getBaseFurnitureRevision())) {
            throw FloorPlanSceneRevisionService.versionConflict(
                "baseFurnitureRevision=" + request.getBaseFurnitureRevision()
                    + " 与当前 furnitureRevision=" + revision.getFurnitureRevision() + " 不一致，请刷新后重试");
        }

        List<FloorPlanFurnitureConfirmRequest.FurnitureItem> items = request.getFurniture() != null
            ? request.getFurniture() : List.of();
        for (FloorPlanFurnitureConfirmRequest.FurnitureItem item : items) {
            validateFurnitureItem(item);
        }

        List<FloorPlanFurniture> existing = sceneRevisionService.listFurniture(analysisId, revisionNo);
        Map<String, FloorPlanFurniture> existingMap = existing.stream()
            .collect(Collectors.toMap(FloorPlanFurniture::getFurnitureId, Function.identity()));

        Set<String> submittedIds = new HashSet<>();
        for (FloorPlanFurnitureConfirmRequest.FurnitureItem item : items) {
            if (StringUtils.hasText(item.getFurnitureId())) {
                if (!existingMap.containsKey(item.getFurnitureId())) {
                    throw new BusinessException("家具不存在或不属于该分析 Revision: " + item.getFurnitureId());
                }
                submittedIds.add(item.getFurnitureId());
            }
            if (StringUtils.hasText(item.getRoomId())) {
                FloorPlanRoom room = roomMapper.selectById(item.getRoomId());
                if (room == null || !analysisId.equals(room.getAnalysisId())
                    || !FloorPlanSceneRevisionService.revisionEquals(room.getAnalysisRevision(), revisionNo)) {
                    throw new BusinessException("归属房间不存在或不属于该分析 Revision: " + item.getRoomId());
                }
            }
        }

        LocalDateTime now = LocalDateTime.now();
        // 缺席 ID 软删（MP 逻辑删除：deleteById 生成 SET deleted_at=now()
        // WHERE deleted_at IS NULL；setDeletedAt+updateById 不落库）+ DELETE Diff
        for (FloorPlanFurniture furniture : existing) {
            if (!submittedIds.contains(furniture.getFurnitureId())) {
                furniture.setDeletedAt(now);
                furniture.setUpdatedAt(now);
                furnitureMapper.deleteById(furniture.getFurnitureId());
                sceneRevisionService.recordFeedback(analysisId, revisionNo, revision.getParserVersion(),
                    com.rsdp.entity.CadAnalysisFeedback.OBJECT_TYPE_FURNITURE, furniture.getFurnitureId(),
                    com.rsdp.entity.CadAnalysisFeedback.TYPE_DELETE,
                    Map.of("category", furniture.getCategory() != null ? furniture.getCategory() : "",
                        "semanticLabel", furniture.getSemanticLabel() != null ? furniture.getSemanticLabel() : ""),
                    operator);
            }
        }

        // SPLIT 检测：同一来源 ID 被多个新对象引用
        Map<String, List<String>> sourceToTargets = new HashMap<>();
        for (FloorPlanFurnitureConfirmRequest.FurnitureItem item : items) {
            if (item.getDerivedFromIds() != null) {
                for (String sourceId : item.getDerivedFromIds()) {
                    sourceToTargets.computeIfAbsent(sourceId, k -> new ArrayList<>())
                        .add(StringUtils.hasText(item.getFurnitureId()) ? item.getFurnitureId() : "(new)");
                }
            }
        }

        int sort = 0;
        for (FloorPlanFurnitureConfirmRequest.FurnitureItem item : items) {
            if (StringUtils.hasText(item.getFurnitureId())) {
                FloorPlanFurniture furniture = existingMap.get(item.getFurnitureId());
                boolean changed = applyFurnitureItem(furniture, item);
                furniture.setSortOrder(sort);
                if (changed) {
                    furniture.setConfirmationStatus(FloorPlanFurniture.CONFIRM_MANUAL_EDITED);
                    sceneRevisionService.recordFeedback(analysisId, revisionNo, revision.getParserVersion(),
                        com.rsdp.entity.CadAnalysisFeedback.OBJECT_TYPE_FURNITURE, furniture.getFurnitureId(),
                        com.rsdp.entity.CadAnalysisFeedback.TYPE_UPDATE,
                        Map.of("category", furniture.getCategory() != null ? furniture.getCategory() : "",
                            "semanticLabel",
                            furniture.getSemanticLabel() != null ? furniture.getSemanticLabel() : ""),
                        operator);
                } else if (FloorPlanFurniture.CONFIRM_AUTO.equals(furniture.getConfirmationStatus())) {
                    furniture.setConfirmationStatus(FloorPlanFurniture.CONFIRM_CONFIRMED);
                }
                if (item.getDerivedFromIds() != null && !item.getDerivedFromIds().isEmpty()) {
                    furniture.setDerivedFromIds(floorPlanJson.toJson(item.getDerivedFromIds()));
                }
                furniture.setUpdatedAt(now);
                furnitureMapper.updateById(furniture);
            } else {
                FloorPlanFurniture furniture = new FloorPlanFurniture();
                furniture.setFurnitureId(IdGenerator.floorPlanFurnitureId());
                furniture.setAnalysisId(analysisId);
                furniture.setAnalysisRevision(revisionNo);
                furniture.setSourceKind(FloorPlanFurniture.SOURCE_KIND_MANUAL);
                applyFurnitureItem(furniture, item);
                furniture.setSortOrder(sort);
                furniture.setConfirmationStatus(FloorPlanFurniture.CONFIRM_MANUAL_ADDED);
                if (item.getDerivedFromIds() != null && !item.getDerivedFromIds().isEmpty()) {
                    furniture.setDerivedFromIds(floorPlanJson.toJson(item.getDerivedFromIds()));
                }
                furniture.setCreatedBy(operator);
                furniture.setCreatedAt(now);
                furniture.setUpdatedAt(now);
                furnitureMapper.insert(furniture);
                sceneRevisionService.recordFeedback(analysisId, revisionNo, revision.getParserVersion(),
                    com.rsdp.entity.CadAnalysisFeedback.OBJECT_TYPE_FURNITURE, furniture.getFurnitureId(),
                    com.rsdp.entity.CadAnalysisFeedback.TYPE_ADD,
                    Map.of("category", furniture.getCategory() != null ? furniture.getCategory() : "",
                        "semanticLabel",
                        furniture.getSemanticLabel() != null ? furniture.getSemanticLabel() : ""),
                    operator);
                recordSplitMergeFeedback(analysisId, revisionNo, revision.getParserVersion(),
                    furniture.getFurnitureId(), item.getDerivedFromIds(), sourceToTargets, operator);
            }
            sort++;
        }

        // 已有对象携带 derivedFromIds 的 SPLIT/MERGE Diff
        for (FloorPlanFurnitureConfirmRequest.FurnitureItem item : items) {
            if (StringUtils.hasText(item.getFurnitureId())
                && item.getDerivedFromIds() != null && !item.getDerivedFromIds().isEmpty()) {
                recordSplitMergeFeedback(analysisId, revisionNo, revision.getParserVersion(),
                    item.getFurnitureId(), item.getDerivedFromIds(), sourceToTargets, operator);
            }
        }

        revision.setFurnitureRevision(revision.getFurnitureRevision() + 1);
        revision.setRevisionStatus(FloorPlanSceneRevision.STATUS_EDITING);
        revision.setFurnitureSubmitBase(request.getBaseFurnitureRevision());
        revision.setFurnitureSubmitHash(submitHash);
        sceneRevisionMapper.updateByRevision(revision);
        sceneRevisionService.applyReadinessTransition(revision);

        analysis.setUpdatedAt(LocalDateTime.now());
        analysisMapper.updateById(analysis);
        return buildFurnitureEditResponse(sceneRevisionService.getRevision(analysisId, revisionNo));
    }

    /**
     * 把请求项的人工可编辑字段应用到家具实体；返回是否有实质变更（自动快照字段不在此列）。
     *
     * <p>变更为「规范化值比较」：rotationDeg 用 compareTo（90.0 与 90.00 相等）、
     * position/footprintPolygon 解析为数值结构后比较（忽略 JSON 文本格式与整数/小数写法）、
     * 空串归一为 null；字段为 null 表示「保持现状」，显式空串表示清除。
     * 避免格式差异把未变更项误判为 MANUAL_EDITED（P2-9）。</p>
     */
    private boolean applyFurnitureItem(FloorPlanFurniture furniture,
                                       FloorPlanFurnitureConfirmRequest.FurnitureItem item) {
        boolean changed = false;
        String category = StringUtils.hasText(item.getCategory()) ? item.getCategory().trim().toUpperCase() : null;
        if (category != null && !category.equals(furniture.getCategory())) {
            furniture.setCategory(category);
            changed = true;
        }
        if (item.getSemanticLabel() != null) {
            String submitted = StringUtils.hasText(item.getSemanticLabel())
                ? item.getSemanticLabel().trim() : null;
            if (!java.util.Objects.equals(submitted, furniture.getSemanticLabel())) {
                furniture.setSemanticLabel(submitted);
                changed = true;
            }
        }
        if (item.getRoomId() != null) {
            String submittedRoomId = StringUtils.hasText(item.getRoomId()) ? item.getRoomId().trim() : null;
            if (!java.util.Objects.equals(submittedRoomId, furniture.getRoomId())) {
                furniture.setRoomId(submittedRoomId);
                changed = true;
            }
        }
        if (item.getPosition() != null) {
            FloorPlanPoint current = floorPlanResponses.parsePoint(furniture.getPosition());
            boolean same = current != null && current.getX() != null && current.getY() != null
                && item.getPosition().getX() != null && item.getPosition().getY() != null
                && Double.compare(current.getX(), item.getPosition().getX()) == 0
                && Double.compare(current.getY(), item.getPosition().getY()) == 0;
            if (!same) {
                furniture.setPosition(floorPlanJson.toJson(Map.of("x", item.getPosition().getX(),
                    "y", item.getPosition().getY())));
                changed = true;
            }
        }
        if (item.getRotationDeg() != null
            && (furniture.getRotationDeg() == null
                || item.getRotationDeg().compareTo(furniture.getRotationDeg()) != 0)) {
            furniture.setRotationDeg(item.getRotationDeg());
            changed = true;
        }
        if (item.getFootprintPolygon() != null
            && !item.getFootprintPolygon().equals(floorPlanResponses.parsePolygon(furniture.getFootprintPolygon()))) {
            furniture.setFootprintPolygon(floorPlanJson.toJson(item.getFootprintPolygon()));
            changed = true;
        }
        if (item.getEffectiveWidthMm() != null
            && !item.getEffectiveWidthMm().equals(furniture.getEffectiveWidthMm())) {
            furniture.setEffectiveWidthMm(item.getEffectiveWidthMm());
            changed = true;
        }
        if (item.getEffectiveDepthMm() != null
            && !item.getEffectiveDepthMm().equals(furniture.getEffectiveDepthMm())) {
            furniture.setEffectiveDepthMm(item.getEffectiveDepthMm());
            changed = true;
        }
        if (item.getHeightMm() != null && !item.getHeightMm().equals(furniture.getHeightMm())) {
            furniture.setHeightMm(item.getHeightMm());
            changed = true;
        }
        return changed;
    }

    /** 家具提交项契约校验：枚举合法、坐标有限、轮廓闭合、尺寸非负。 */
    private static void validateFurnitureItem(FloorPlanFurnitureConfirmRequest.FurnitureItem item) {
        if (StringUtils.hasText(item.getCategory())) {
            String category = item.getCategory().trim().toUpperCase();
            if (!Set.of("SOFA", "BED", "TABLE", "CHAIR", "CABINET", "OTHER", "UNKNOWN").contains(category)) {
                throw new BusinessException("家具类别非法: " + item.getCategory());
            }
        }
        if (item.getPosition() != null) {
            validateFiniteCoordinate(item.getPosition().getX(), "position.x");
            validateFiniteCoordinate(item.getPosition().getY(), "position.y");
        }
        if (item.getRotationDeg() != null && item.getRotationDeg().scale() > 2) {
            throw new BusinessException("rotationDeg 最多保留 2 位小数");
        }
        if (item.getFootprintPolygon() != null && !item.getFootprintPolygon().isEmpty()) {
            List<List<Double>> polygon = item.getFootprintPolygon();
            for (List<Double> point : polygon) {
                if (point == null || point.size() < 2) {
                    throw new BusinessException("footprintPolygon 顶点坐标不完整");
                }
                validateFiniteCoordinate(point.get(0), "footprintPolygon");
                validateFiniteCoordinate(point.get(1), "footprintPolygon");
            }
            if (polygon.size() >= 3) {
                List<Double> first = polygon.get(0);
                List<Double> last = polygon.get(polygon.size() - 1);
                if (!first.get(0).equals(last.get(0)) || !first.get(1).equals(last.get(1))) {
                    throw new BusinessException("footprintPolygon 必须为闭合多边形（首尾顶点一致）");
                }
            }
        }
        validateNonNegativeInt(item.getEffectiveWidthMm(), "effectiveWidthMm");
        validateNonNegativeInt(item.getEffectiveDepthMm(), "effectiveDepthMm");
        validateNonNegativeInt(item.getHeightMm(), "heightMm");
    }

    private static void validateFiniteCoordinate(Double value, String field) {
        if (value == null || !Double.isFinite(value)) {
            throw new BusinessException(field + " 必须为有限数值");
        }
    }

    private static void validateNonNegativeInt(Integer value, String field) {
        if (value != null && value < 0) {
            throw new BusinessException(field + " 不能为负数");
        }
    }

    /** SPLIT/MERGE Diff：derivedFromIds 多于 1 个来源 → MERGE；来源被多个对象引用 → SPLIT。 */
    private void recordSplitMergeFeedback(String analysisId, Integer revisionNo, String parserVersion,
                                          String targetId, List<String> derivedFromIds,
                                          Map<String, List<String>> sourceToTargets, String operator) {
        if (derivedFromIds == null || derivedFromIds.isEmpty()) {
            return;
        }
        if (derivedFromIds.size() > 1) {
            sceneRevisionService.recordFeedback(analysisId, revisionNo, parserVersion,
                com.rsdp.entity.CadAnalysisFeedback.OBJECT_TYPE_FURNITURE, targetId,
                com.rsdp.entity.CadAnalysisFeedback.TYPE_MERGE,
                Map.of("sourceIds", derivedFromIds, "targetId", targetId), operator);
        }
        for (String sourceId : derivedFromIds) {
            List<String> targets = sourceToTargets.getOrDefault(sourceId, List.of());
            if (targets.size() > 1) {
                sceneRevisionService.recordFeedback(analysisId, revisionNo, parserVersion,
                    com.rsdp.entity.CadAnalysisFeedback.OBJECT_TYPE_FURNITURE, sourceId,
                    com.rsdp.entity.CadAnalysisFeedback.TYPE_SPLIT,
                    Map.of("sourceId", sourceId, "targetIds", targets), operator);
            }
        }
    }

    /** 家具编辑响应装配（幂等重放与正常提交共用；revisionStatus/readiness 按当前保存后状态实时计算）。 */
    private FloorPlanFurnitureEditResponse buildFurnitureEditResponse(FloorPlanSceneRevision revision) {
        FloorPlanFurnitureEditResponse response = new FloorPlanFurnitureEditResponse();
        response.setAnalysisRevision(revision.getAnalysisRevision());
        response.setFurnitureRevision(revision.getFurnitureRevision());
        response.setRevisionStatus(revision.getRevisionStatus());
        response.setActivationReadiness(sceneRevisionService.evaluateReadiness(revision));
        List<FloorPlanFurniture> furniture = sceneRevisionService.listFurniture(
            revision.getAnalysisId(), revision.getAnalysisRevision());
        response.setFurniture(furniture.stream().map(floorPlanResponses::toFurnitureResponse).toList());
        return response;
    }
}
