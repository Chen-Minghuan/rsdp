package com.rsdp.service.floorplan;

import com.rsdp.service.system.AuditLogService;

import static com.rsdp.service.floorplan.FloorPlanService.CONFIDENCE_HIGH;
import static com.rsdp.service.floorplan.FloorPlanService.DIM_SOURCE_MANUAL;
import static com.rsdp.service.floorplan.FloorPlanService.GEOMETRY_SOURCE_MANUAL;
import static com.rsdp.service.floorplan.FloorPlanService.INPUT_MODE_MANUAL;
import static com.rsdp.service.floorplan.FloorPlanService.SOURCE_ADMIN;
import static com.rsdp.service.floorplan.FloorPlanService.STATUS_CONFIRMED;
import static com.rsdp.service.floorplan.FloorPlanService.STATUS_DRAFT;
import static com.rsdp.service.floorplan.FloorPlanService.VALID_ROOM_TYPES;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.FloorPlanBBox;
import com.rsdp.dto.request.ManualFloorPlanCreateRequest;
import com.rsdp.dto.request.ManualFloorPlanFurnitureSaveRequest;
import com.rsdp.dto.request.ManualFloorPlanLayoutRequest;
import com.rsdp.dto.response.FloorPlanAnalysisResponse;
import com.rsdp.dto.response.ManualFloorPlanCreateResponse;
import com.rsdp.dto.response.ManualFloorPlanLayoutSaveResponse;
import com.rsdp.entity.FloorPlanAnalysis;
import com.rsdp.entity.FloorPlanRoom;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.FloorPlanAnalysisMapper;
import com.rsdp.mapper.FloorPlanRoomMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
final class FloorPlanManual {

    private final FloorPlanAnalysisMapper analysisMapper;
    private final FloorPlanRoomMapper roomMapper;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final ManualLayoutGeometryService manualLayoutGeometryService;
    private final FloorPlanAccess floorPlanAccess;
    private final FloorPlanJson floorPlanJson;
    private final FloorPlanResponses floorPlanResponses;

    ManualFloorPlanCreateResponse createManualLayout(ManualFloorPlanCreateRequest request) {
        String projectId = floorPlanAccess.resolveAccessibleProjectId(request.projectId());
        String sourceName = FloorPlanAccess.normalizeSourceName(request.sourceName());
        ManualFloorPlanLayoutRequest.Layout initialLayout = new ManualFloorPlanLayoutRequest.Layout(
            3,
            new ManualFloorPlanLayoutRequest.Canvas(
                request.canvasWidthMm(), request.canvasHeightMm(), request.gridMm(), "unbounded"),
            List.of());

        String analysisId = IdGenerator.floorPlanAnalysisId();
        String operator = SecurityOperatorContext.currentUsername();
        LocalDateTime now = LocalDateTime.now();
        FloorPlanAnalysis analysis = new FloorPlanAnalysis();
        analysis.setAnalysisId(analysisId);
        analysis.setStatus(STATUS_DRAFT);
        analysis.setSource(SOURCE_ADMIN);
        analysis.setInputMode(INPUT_MODE_MANUAL);
        analysis.setLayoutJson(floorPlanJson.toJson(initialLayout));
        analysis.setLayoutRevision(0L);
        analysis.setProjectId(projectId);
        analysis.setSourceName(sourceName);
        analysis.setCreatedBy(operator);
        analysis.setCreatedAt(now);
        analysis.setUpdatedAt(now);
        analysisMapper.insert(analysis);
        auditLogService.logCreate("floor_plan_analysis", analysisId, analysis, operator);
        return new ManualFloorPlanCreateResponse(analysisId, STATUS_DRAFT, 0L);
    }

    ManualFloorPlanLayoutSaveResponse saveManualLayout(
        String analysisId, ManualFloorPlanLayoutRequest request) {
        FloorPlanAnalysis analysis = requireManualDraft(analysisId);
        String layoutJson = floorPlanJson.toJson(request.layout());
        int updated = analysisMapper.updateManualLayout(
            analysisId, request.expectedRevision(), layoutJson);
        if (updated != 1) {
            FloorPlanAnalysis latest = analysisMapper.selectById(analysisId);
            long latestRevision = latest != null && latest.getLayoutRevision() != null
                ? latest.getLayoutRevision() : -1L;
            throw new BusinessException("布局已在其他页面更新，请刷新后继续（当前版本 " + latestRevision + "）");
        }
        long newRevision = request.expectedRevision() + 1;
        auditLogService.logAction("floor_plan_analysis", analysisId, "SAVE_LAYOUT",
            Map.of("layoutRevision", request.expectedRevision()),
            Map.of("layoutRevision", newRevision),
            SecurityOperatorContext.currentUsername());
        return new ManualFloorPlanLayoutSaveResponse(analysisId, newRevision);
    }

    ManualFloorPlanLayoutSaveResponse saveManualFurnitureLayout(
        String analysisId, ManualFloorPlanFurnitureSaveRequest request) {
        FloorPlanAnalysis analysis = analysisMapper.selectById(analysisId);
        if (analysis == null) throw new ResourceNotFoundException("户型图分析不存在: " + analysisId);
        FloorPlanAccess.assertCanAccess(analysis);
        if (!INPUT_MODE_MANUAL.equals(analysis.getInputMode()) || !STATUS_CONFIRMED.equals(analysis.getStatus())) {
            throw new BusinessException("仅已确认的无图纸手画布局可单独保存规划家具");
        }
        ManualFloorPlanLayoutRequest.Layout oldLayout;
        try {
            oldLayout = objectMapper.readValue(analysis.getLayoutJson(), ManualFloorPlanLayoutRequest.Layout.class);
        } catch (Exception e) {
            log.warn("读取已确认手画布局失败，analysisId={}", analysisId, e);
            throw new BusinessException("已确认的手画布局无法读取");
        }
        ManualFloorPlanLayoutRequest.Layout nextLayout = new ManualFloorPlanLayoutRequest.Layout(
            Math.max(2, oldLayout.version()), oldLayout.canvas(), oldLayout.rooms(), request.furniture());
        manualLayoutGeometryService.compute(nextLayout);
        int updated = analysisMapper.updateManualFurnitureLayout(
            analysisId, request.expectedRevision(), floorPlanJson.toJson(nextLayout));
        if (updated != 1) {
            FloorPlanAnalysis latest = analysisMapper.selectById(analysisId);
            long latestRevision = latest != null && latest.getLayoutRevision() != null
                ? latest.getLayoutRevision() : -1L;
            throw new BusinessException("布局已在其他页面更新，请刷新后继续（当前版本 " + latestRevision + "）");
        }
        long newRevision = request.expectedRevision() + 1;
        auditLogService.logAction("floor_plan_analysis", analysisId, "SAVE_FURNITURE_LAYOUT",
            Map.of("layoutRevision", request.expectedRevision()),
            Map.of("layoutRevision", newRevision, "furnitureCount", request.furniture().size()),
            SecurityOperatorContext.currentUsername());
        return new ManualFloorPlanLayoutSaveResponse(analysisId, newRevision);
    }

    FloorPlanAnalysisResponse confirmManualLayout(String analysisId) {
        FloorPlanAnalysis analysis = requireManualDraft(analysisId);
        ManualFloorPlanLayoutRequest.Layout layout;
        try {
            layout = objectMapper.readValue(
                analysis.getLayoutJson(), ManualFloorPlanLayoutRequest.Layout.class);
        } catch (Exception e) {
            log.warn("读取手画布局草稿失败，analysisId={}", analysisId, e);
            throw new BusinessException("手画布局草稿无法读取，请重新保存后再确认");
        }
        if (layout.rooms() == null || layout.rooms().isEmpty()) {
            throw new BusinessException("至少绘制一个空间后才能确认布局");
        }
        ManualLayoutGeometryService.ComputedLayout computed = manualLayoutGeometryService.compute(layout);

        double bboxOriginX = 0;
        double bboxOriginY = 0;
        double bboxWidth = layout.canvas().widthMm();
        double bboxHeight = layout.canvas().heightMm();
        if (layout.version() >= 3 && "unbounded".equals(layout.canvas().mode())) {
            int minX = computed.rooms().stream().mapToInt(room -> room.bounds().minX()).min().orElseThrow();
            int minY = computed.rooms().stream().mapToInt(room -> room.bounds().minY()).min().orElseThrow();
            int maxX = computed.rooms().stream().mapToInt(room -> room.bounds().maxX()).max().orElseThrow();
            int maxY = computed.rooms().stream().mapToInt(room -> room.bounds().maxY()).max().orElseThrow();
            double marginX = Math.max(500, (maxX - minX) * 0.05);
            double marginY = Math.max(500, (maxY - minY) * 0.05);
            bboxOriginX = minX - marginX;
            bboxOriginY = minY - marginY;
            bboxWidth = (maxX - minX) + marginX * 2;
            bboxHeight = (maxY - minY) + marginY * 2;
        }

        roomMapper.delete(new QueryWrapper<FloorPlanRoom>().eq("analysis_id", analysisId));
        LocalDateTime now = LocalDateTime.now();
        int sortOrder = 0;
        for (ManualLayoutGeometryService.ComputedRoom computedRoom : computed.rooms()) {
            ManualFloorPlanLayoutRequest.Room source = computedRoom.source();
            String roomType = FloorPlanGeometry.normalizeRoomType(source.roomType());
            if (!VALID_ROOM_TYPES.contains(roomType)) {
                throw new BusinessException("不支持的空间类型: " + source.roomType());
            }
            String label = StringUtils.hasText(source.label())
                ? source.label().trim() : "未命名空间 " + (sortOrder + 1);
            ManualLayoutGeometryService.Bounds bounds = computedRoom.bounds();
            ManualFloorPlanLayoutRequest.Rect placement = computedRoom.placementZone();

            FloorPlanRoom room = new FloorPlanRoom();
            room.setRoomId(IdGenerator.floorPlanRoomId());
            room.setAnalysisId(analysisId);
            room.setRoomType(roomType);
            room.setLabel(label);
            room.setPolygon(floorPlanJson.toJson(computedRoom.polygon().stream()
                .map(point -> List.of((double) point.x(), (double) point.y()))
                .toList()));
            room.setCentroid(floorPlanJson.toJson(Map.of(
                "x", (double) computedRoom.labelPoint().x(),
                "y", (double) computedRoom.labelPoint().y())));
            room.setBbox(floorPlanJson.toJson(new FloorPlanBBox(
                (bounds.minX() - bboxOriginX) / bboxWidth,
                (bounds.minY() - bboxOriginY) / bboxHeight,
                (bounds.maxX() - bounds.minX()) / bboxWidth,
                (bounds.maxY() - bounds.minY()) / bboxHeight)));
            room.setWidthMm(placement.w());
            room.setDepthMm(placement.h());
            room.setAreaM2(BigDecimal.valueOf(computedRoom.areaMm2())
                .divide(BigDecimal.valueOf(1_000_000L), 2, RoundingMode.HALF_UP));
            room.setDimensionSource(DIM_SOURCE_MANUAL);
            room.setDimensionConfidence(CONFIDENCE_HIGH);
            room.setGeometrySource(GEOMETRY_SOURCE_MANUAL);
            room.setAnalysisRevision(1);
            room.setConfirmationStatus("CONFIRMED");
            room.setShapeParts(floorPlanJson.toJson(source.parts()));
            room.setPlacementZone(floorPlanJson.toJson(Map.of(
                "primary", placement,
                "zones", computedRoom.placementZones())));
            room.setSortOrder(sortOrder++);
            room.setCreatedAt(now);
            room.setUpdatedAt(now);
            roomMapper.insert(room);
        }

        analysis.setStatus(STATUS_CONFIRMED);
        analysis.setConfirmedRooms(floorPlanJson.toJson(layout.rooms()));
        analysis.setUpdatedAt(now);
        analysisMapper.updateById(analysis);
        auditLogService.logUpdate("floor_plan_analysis", analysisId, null, analysis,
            SecurityOperatorContext.currentUsername());
        List<FloorPlanRoom> rooms = roomMapper.selectList(new QueryWrapper<FloorPlanRoom>()
            .eq("analysis_id", analysisId)
            .orderByAsc("sort_order"));
        return floorPlanResponses.toResponse(analysis, rooms);
    }

    private FloorPlanAnalysis requireManualDraft(String analysisId) {
        FloorPlanAnalysis analysis = analysisMapper.selectById(analysisId);
        if (analysis == null) {
            throw new ResourceNotFoundException("户型图分析不存在: " + analysisId);
        }
        FloorPlanAccess.assertCanAccess(analysis);
        if (!INPUT_MODE_MANUAL.equals(analysis.getInputMode())) {
            throw new BusinessException("当前记录不是无图纸手画布局");
        }
        if (!STATUS_DRAFT.equals(analysis.getStatus())) {
            throw new BusinessException("当前状态不允许编辑手画布局: " + analysis.getStatus());
        }
        return analysis;
    }
}
