package com.rsdp.service.floorplan;

import static com.rsdp.service.floorplan.FloorPlanService.CAD_EXTENSIONS;
import static com.rsdp.service.floorplan.FloorPlanService.GEOMETRY_SOURCE_CAD;
import static com.rsdp.service.floorplan.FloorPlanService.GEOMETRY_SOURCE_MANUAL;
import static com.rsdp.service.floorplan.FloorPlanService.GEOMETRY_SOURCE_VISION;
import static com.rsdp.service.floorplan.FloorPlanService.INPUT_MODE_MANUAL;
import static com.rsdp.service.floorplan.FloorPlanService.SOURCE_PUBLIC;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.FloorPlanBBox;
import com.rsdp.dto.response.FloorPlanAnalysisListItemResponse;
import com.rsdp.dto.response.FloorPlanAnalysisResponse;
import com.rsdp.dto.response.FloorPlanDrawingBounds;
import com.rsdp.dto.response.FloorPlanFurnitureResponse;
import com.rsdp.dto.response.FloorPlanPoint;
import com.rsdp.dto.response.FloorPlanQualityIssue;
import com.rsdp.dto.response.FloorPlanRoomResponse;
import com.rsdp.dto.response.ManualFloorPlanRectResponse;
import com.rsdp.dto.response.ScaleSuggestionResponse;
import com.rsdp.entity.FloorPlanAnalysis;
import com.rsdp.entity.FloorPlanFurniture;
import com.rsdp.entity.FloorPlanRoom;
import com.rsdp.entity.FloorPlanSceneRevision;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.Project;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.floorplan.parser.dto.CadParseResult;
import com.rsdp.mapper.FloorPlanAnalysisMapper;
import com.rsdp.mapper.FloorPlanRoomMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.ProjectMapper;
import com.rsdp.util.FloorPlanScaleSuggestion;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
final class FloorPlanResponses {

    private final FloorPlanAnalysisMapper analysisMapper;
    private final FloorPlanRoomMapper roomMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final ProjectMapper projectMapper;
    private final ObjectMapper objectMapper;
    private final FloorPlanSceneRevisionService sceneRevisionService;
    private final FloorPlanAccess floorPlanAccess;
    private final FloorPlanTaskDispatch floorPlanTaskDispatch;

    /**
     * 列表项组装（V14 增强）：空间数与几何来源按页内 analysisId 批量聚合（一次查询避免 N+1），
     * 项目名称按页内 projectId 批量取数；缩略图取 CAD 规范预览图优先、回退户型原图。
     *
     * @param records 分析批次记录
     * @return 列表项
     */
    List<FloorPlanAnalysisListItemResponse> toListItems(List<FloorPlanAnalysis> records) {
        Map<String, Long> roomCountMap = new HashMap<>();
        Map<String, String> geometrySourceMap = new HashMap<>();
        floorPlanTaskDispatch.batchRoomStats(records, roomCountMap, geometrySourceMap);
        Map<String, String> projectNameMap = batchProjectNames(records.stream()
            .map(FloorPlanAnalysis::getProjectId).filter(StringUtils::hasText).distinct().toList());

        List<FloorPlanAnalysisListItemResponse> rows = new ArrayList<>();
        for (FloorPlanAnalysis analysis : records) {
            FloorPlanAnalysisListItemResponse item = new FloorPlanAnalysisListItemResponse();
            item.setAnalysisId(analysis.getAnalysisId());
            item.setStatus(analysis.getStatus());
            item.setSource(analysis.getSource());
            item.setRoomCount(roomCountMap.getOrDefault(analysis.getAnalysisId(), 0L));
            item.setCreatedBy(analysis.getCreatedBy());
            item.setCreatedAt(analysis.getCreatedAt());
            item.setUpdatedAt(analysis.getUpdatedAt());
            item.setErrorMessage(analysis.getErrorMessage());
            item.setThumbnailUrl(thumbnailUrlOf(analysis));
            item.setProjectId(analysis.getProjectId());
            // Map.of() 不允许 null 键查询，无归属时直接置 null
            item.setProjectName(StringUtils.hasText(analysis.getProjectId())
                ? projectNameMap.get(analysis.getProjectId()) : null);
            item.setSourceName(analysis.getSourceName());
            String geometrySource = geometrySourceMap.get(analysis.getAnalysisId());
            if (geometrySource == null && INPUT_MODE_MANUAL.equals(analysis.getInputMode())) {
                geometrySource = GEOMETRY_SOURCE_MANUAL;
            }
            item.setGeometrySource(geometrySource);
            item.setQualityIssueCount(qualityIssueCount(analysis.getQualityIssues(), analysis.getRawResult()));
            item.setInputMode(analysis.getInputMode());
            rows.add(item);
        }
        return rows;
    }

    /** 列表缩略图（V14）：CAD 规范预览图优先，空则回退户型原图；均无图为 null。 */
    private static String thumbnailUrlOf(FloorPlanAnalysis analysis) {
        String imageId = StringUtils.hasText(analysis.getPreviewImageId())
            ? analysis.getPreviewImageId() : analysis.getImageId();
        return StringUtils.hasText(imageId) ? "/api/v1/images/" + imageId : null;
    }

    /**
     * 质量提示数（V14）：优先读 quality_issues 冗余列；历史 CAD 记录该列为空时，
     * 回退 raw_result.qualityIssues，确保迁移前的分析记录也能正确展示质量提示数。
     */
    private int qualityIssueCount(String qualityIssuesJson, String rawResultJson) {
        try {
            if (StringUtils.hasText(qualityIssuesJson)) {
                JsonNode node = objectMapper.readTree(qualityIssuesJson);
                return node.isArray() ? node.size() : 0;
            }
            if (StringUtils.hasText(rawResultJson)) {
                JsonNode qualityIssues = objectMapper.readTree(rawResultJson).path("qualityIssues");
                return qualityIssues.isArray() ? qualityIssues.size() : 0;
            }
            return 0;
        } catch (Exception e) {
            log.warn("解析户型分析质量提示失败，按 0 处理", e);
            return 0;
        }
    }

    /**
     * 按 projectId 批量取项目名称（列表/详情避免 N+1）；入参为空返回空 Map（不触库）。
     *
     * @param projectIds 项目 ID 列表（已去重、非空元素）
     * @return projectId → projectName
     */
    private Map<String, String> batchProjectNames(List<String> projectIds) {
        if (projectIds.isEmpty()) {
            return Map.of();
        }
        return projectMapper.selectBatchIds(projectIds).stream()
            .collect(Collectors.toMap(Project::getProjectId, Project::getProjectName, (a, b) -> a));
    }

    FloorPlanAnalysisResponse getAnalysisInternal(String analysisId, Integer analysisRevision,
                                                          boolean enforceOwner) {
        FloorPlanAnalysis analysis = analysisMapper.selectById(analysisId);
        if (analysis == null) {
            throw new ResourceNotFoundException("户型图分析不存在: " + analysisId);
        }
        if (enforceOwner) {
            FloorPlanAccess.assertCanAccess(analysis);
        } else if (!SOURCE_PUBLIC.equals(analysis.getSource())) {
            throw new ResourceNotFoundException("户型图分析不存在: " + analysisId);
        }
        floorPlanTaskDispatch.syncStatusFromTask(analysis);

        FloorPlanSceneRevision revision = resolveDisplayRevision(analysis, analysisRevision);
        if (revision == null) {
            // 兜底：无 Revision 行的历史数据（V20 回填后不应出现）按旧装配读取
            List<FloorPlanRoom> rooms = roomMapper.selectList(new QueryWrapper<FloorPlanRoom>()
                .eq("analysis_id", analysisId)
                .orderByAsc("sort_order"));
            FloorPlanAnalysisResponse legacy = toResponse(analysis, rooms);
            if (!GEOMETRY_SOURCE_CAD.equals(legacy.getGeometrySource())) {
                legacy.setScaleSuggestion(buildScaleSuggestion(analysis, rooms));
            }
            return legacy;
        }

        List<FloorPlanRoom> rooms = sceneRevisionService.listRooms(analysisId, revision.getAnalysisRevision());
        List<FloorPlanFurniture> furniture = sceneRevisionService.listFurniture(analysisId,
            revision.getAnalysisRevision());
        FloorPlanAnalysisResponse response = toResponse(analysis, revision, rooms, furniture);
        // CAD 通道尺寸来自真实几何，跳过自动标定建议（CAD 户型导入 P3）
        if (!GEOMETRY_SOURCE_CAD.equals(response.getGeometrySource())
            && !GEOMETRY_SOURCE_MANUAL.equals(response.getGeometrySource())) {
            response.setScaleSuggestion(buildScaleSuggestion(analysis, rooms));
        }
        return response;
    }

    /**
     * 解析展示 Revision（V20）：指定参数时校验属于本分析；默认 working ?? active ?? latest。
     *
     * @param analysis         分析记录
     * @param analysisRevision 指定 Revision，可空
     * @return 展示 Revision；无 Revision 行返回 null（调用方走旧装配兜底）
     */
    private FloorPlanSceneRevision resolveDisplayRevision(FloorPlanAnalysis analysis, Integer analysisRevision) {
        if (analysisRevision != null) {
            FloorPlanSceneRevision revision = sceneRevisionService.getRevision(
                analysis.getAnalysisId(), analysisRevision);
            if (revision == null) {
                throw new ResourceNotFoundException(
                    "Scene Revision 不存在或不属于该分析: " + analysisRevision);
            }
            return revision;
        }
        Integer displayNo = analysis.getWorkingAnalysisRevision() != null
            ? analysis.getWorkingAnalysisRevision()
            : analysis.getActiveAnalysisRevision() != null
                ? analysis.getActiveAnalysisRevision()
                : analysis.getLatestAnalysisRevision();
        return displayNo != null
            ? sceneRevisionService.getRevision(analysis.getAnalysisId(), displayNo) : null;
    }

    /**
     * 自动标定建议（户型图优化二期）：用落库房间的高置信 OCR 尺寸 + bbox 反推全图比例
     * （mm/px）。在查询时基于已落库明细实时计算（不落库、不改表），像素宽/高取自
     * image_assets（上传时落库的天然宽高）；图片或像素尺寸缺失时 status=null。
     */
    private ScaleSuggestionResponse buildScaleSuggestion(FloorPlanAnalysis analysis,
                                                         List<FloorPlanRoom> rooms) {
        Integer imageWidthPx = null;
        Integer imageHeightPx = null;
        if (StringUtils.hasText(analysis.getImageId())) {
            ImageAssets imageAsset = imageAssetsMapper.selectById(analysis.getImageId());
            if (imageAsset != null) {
                imageWidthPx = imageAsset.getWidth();
                imageHeightPx = imageAsset.getHeight();
            }
        }
        List<FloorPlanScaleSuggestion.RoomExtent> extents = rooms.stream()
            .map(room -> {
                FloorPlanBBox bbox = parseBBox(room.getBbox());
                return new FloorPlanScaleSuggestion.RoomExtent(
                    roomTypeLabel(room.getRoomType()), room.getDimensionText(),
                    bbox != null ? bbox.getW() : null,
                    bbox != null ? bbox.getH() : null);
            })
            .toList();
        return FloorPlanScaleSuggestion.suggest(extents, imageWidthPx, imageHeightPx);
    }

    /** room_type 字典码 → 中文标注名（标定建议 basisLabel 展示用）。 */
    private static String roomTypeLabel(String roomType) {
        if (!StringUtils.hasText(roomType)) {
            return null;
        }
        return switch (roomType.trim().toUpperCase()) {
            case "LIVING_ROOM" -> "客厅";
            case "DINING_ROOM" -> "餐厅";
            case "BEDROOM" -> "卧室";
            case "KITCHEN" -> "厨房";
            case "BATHROOM" -> "卫生间";
            case "BALCONY" -> "阳台";
            case "STUDY_ROOM", "STUDY" -> "书房";
            case "HALLWAY" -> "过道";
            default -> "其他";
        };
    }

    /**
     * Revision 详情装配（编辑/激活/legacy 包装共用）：按目标 Revision 实时组装
     * （Invariant 1：一次响应只来自一个 analysisRevision）。
     *
     * @param analysis 分析记录
     * @param revision 目标 Revision
     * @return 分析详情
     */
    FloorPlanAnalysisResponse assembleRevisionResponse(FloorPlanAnalysis analysis,
                                                               FloorPlanSceneRevision revision) {
        List<FloorPlanRoom> rooms = sceneRevisionService.listRooms(
            analysis.getAnalysisId(), revision.getAnalysisRevision());
        List<FloorPlanFurniture> furniture = sceneRevisionService.listFurniture(
            analysis.getAnalysisId(), revision.getAnalysisRevision());
        return toResponse(analysis, revision, rooms, furniture);
    }

    /**
     * Revision 化详情装配（V20）：旧字段回归 + Revision 元数据/快照字段/家具/激活就绪度。
     * 预览图取本 Revision 的 preview_image_id；质量提示与 bounds 优先 Revision 列，
     * 回退 Revision 快照，再回退分析级旧列（历史数据兼容）。
     *
     * @param analysis  分析记录
     * @param revision  展示 Revision
     * @param rooms     该 Revision 未软删房间
     * @param furniture 该 Revision 未软删家具
     * @return 分析详情
     */
    FloorPlanAnalysisResponse toResponse(FloorPlanAnalysis analysis, FloorPlanSceneRevision revision,
                                                 List<FloorPlanRoom> rooms,
                                                 List<FloorPlanFurniture> furniture) {
        FloorPlanAnalysisResponse response = toResponse(analysis, rooms);
        String revisionRaw = StringUtils.hasText(revision.getRawResult())
            ? revision.getRawResult() : analysis.getRawResult();

        String previewImageId = StringUtils.hasText(revision.getPreviewImageId())
            ? revision.getPreviewImageId() : analysis.getPreviewImageId();
        response.setPreviewImageId(previewImageId);
        response.setPreviewUrl(previewImageId != null ? "/api/v1/images/" + previewImageId : null);
        response.setQualityIssues(parseQualityIssuesColumn(revision.getQualityIssues(), revisionRaw));
        response.setDrawingBounds(parseBoundsColumn(revision.getDrawingBounds(),
            parseDrawingBounds(revisionRaw)));
        response.setPreviewBounds(parseBoundsColumn(revision.getPreviewBounds(),
            parsePreviewBounds(revisionRaw)));

        response.setAnalysisRevision(revision.getAnalysisRevision());
        response.setRevisionStatus(revision.getRevisionStatus());
        response.setActiveAnalysisRevision(analysis.getActiveAnalysisRevision());
        response.setWorkingAnalysisRevision(analysis.getWorkingAnalysisRevision());
        response.setLatestAnalysisRevision(analysis.getLatestAnalysisRevision());
        response.setRoomRevision(revision.getRoomRevision());
        response.setFurnitureRevision(revision.getFurnitureRevision());
        response.setParseStatus(revision.getParseStatus());
        response.setCapabilities(parseJsonField(revisionRaw, "capabilities"));
        Object unitResolution = parseJsonObject(revision.getUnitResolution());
        response.setUnitResolution(unitResolution != null ? unitResolution
            : parseJsonField(revisionRaw, "unitResolution"));
        response.setTargetScene(parseJsonField(revisionRaw, "targetScene"));
        Object candidates = parseJsonObject(revision.getTargetSceneCandidates());
        response.setTargetSceneCandidates(candidates != null ? candidates
            : parseJsonField(revisionRaw, "targetSceneCandidates"));
        response.setFurniture(furniture.stream().map(this::toFurnitureResponse).toList());
        response.setActivationReadiness(sceneRevisionService.evaluateReadiness(revision));
        return response;
    }

    /** 质量提示：优先 Revision quality_issues 列（JSON 数组），回退快照 raw_result.qualityIssues。 */
    private List<FloorPlanQualityIssue> parseQualityIssuesColumn(String qualityIssuesJson, String rawResult) {
        if (StringUtils.hasText(qualityIssuesJson)) {
            try {
                JsonNode issuesNode = objectMapper.readTree(qualityIssuesJson);
                if (issuesNode.isArray()) {
                    List<FloorPlanQualityIssue> issues = new ArrayList<>();
                    for (JsonNode node : issuesNode) {
                        issues.add(new FloorPlanQualityIssue(
                            textOrNull(node.get("level")), textOrNull(node.get("code")),
                            textOrNull(node.get("message"))));
                    }
                    return issues;
                }
            } catch (Exception e) {
                log.warn("解析 Revision 质量提示列失败，回退快照", e);
            }
        }
        return parseQualityIssues(rawResult);
    }

    /** bounds 列 JSON → FloorPlanDrawingBounds；缺失/解析失败返回 fallback。 */
    private FloorPlanDrawingBounds parseBoundsColumn(String boundsJson, FloorPlanDrawingBounds fallback) {
        if (!StringUtils.hasText(boundsJson)) {
            return fallback;
        }
        try {
            JsonNode node = objectMapper.readTree(boundsJson);
            if (!node.isObject()) {
                return fallback;
            }
            FloorPlanDrawingBounds bounds = new FloorPlanDrawingBounds();
            bounds.setMinX(doubleOrNull(node.get("minX")));
            bounds.setMinY(doubleOrNull(node.get("minY")));
            bounds.setMaxX(doubleOrNull(node.get("maxX")));
            bounds.setMaxY(doubleOrNull(node.get("maxY")));
            return bounds;
        } catch (Exception e) {
            log.warn("解析 Revision bounds 列失败，回退快照", e);
            return fallback;
        }
    }

    /** 提取快照 JSON 字段为通用对象（capabilities/unitResolution/targetScene/candidates）。 */
    private Object parseJsonField(String rawJson, String field) {
        if (!StringUtils.hasText(rawJson)) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(rawJson).get(field);
            return node != null && !node.isNull() ? objectMapper.convertValue(node, Object.class) : null;
        } catch (Exception e) {
            log.warn("解析快照字段失败，field={}", field, e);
            return null;
        }
    }

    /** 解析 JSON 列为通用对象；缺失/失败返回 null。 */
    private Object parseJsonObject(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, Object.class);
        } catch (Exception e) {
            log.warn("解析 JSON 列失败", e);
            return null;
        }
    }

    /** 家具实体 → 响应（JSONB 列反序列化为契约结构）。 */
    FloorPlanFurnitureResponse toFurnitureResponse(FloorPlanFurniture furniture) {
        FloorPlanFurnitureResponse response = new FloorPlanFurnitureResponse();
        response.setFurnitureId(furniture.getFurnitureId());
        response.setSourceKind(furniture.getSourceKind());
        response.setCategory(furniture.getCategory());
        response.setSemanticLabel(furniture.getSemanticLabel());
        response.setRoomId(furniture.getRoomId());
        response.setBlockName(furniture.getBlockName());
        response.setSourceHandles(parseStringList(furniture.getSourceHandles()));
        response.setInsertPath(parseStringList(furniture.getInsertPath()));
        response.setPosition(parsePoint(furniture.getPosition()));
        response.setRotationDeg(furniture.getRotationDeg());
        response.setFootprintPolygon(parsePolygon(furniture.getFootprintPolygon()));
        response.setGeometryWidthMm(furniture.getGeometryWidthMm());
        response.setGeometryDepthMm(furniture.getGeometryDepthMm());
        response.setAnnotatedWidthMm(furniture.getAnnotatedWidthMm());
        response.setAnnotatedDepthMm(furniture.getAnnotatedDepthMm());
        response.setEffectiveWidthMm(furniture.getEffectiveWidthMm());
        response.setEffectiveDepthMm(furniture.getEffectiveDepthMm());
        response.setHeightMm(furniture.getHeightMm());
        response.setDimensionSource(furniture.getDimensionSource());
        response.setSemanticSource(furniture.getSemanticSource());
        response.setEvidence(parseStringList(furniture.getEvidence()));
        response.setQualityFlags(parseStringList(furniture.getQualityFlags()));
        response.setDetectionConfidence(furniture.getDetectionConfidence());
        response.setCategoryConfidence(furniture.getCategoryConfidence());
        response.setConfirmationStatus(furniture.getConfirmationStatus());
        response.setCandidateStatus(furniture.getCandidateStatus());
        response.setDuplicateGroupId(furniture.getDuplicateGroupId());
        response.setDuplicateStatus(furniture.getDuplicateStatus());
        response.setDuplicateCount(furniture.getDuplicateCount());
        response.setVisionGroupId(furniture.getVisionGroupId());
        response.setVisionConfidence(furniture.getVisionConfidence());
        response.setMatchedFromObjectId(furniture.getMatchedFromObjectId());
        response.setDerivedFromIds(parseStringList(furniture.getDerivedFromIds()));
        response.setSortOrder(furniture.getSortOrder());
        return response;
    }

    /** 解析字符串数组 JSON 列；缺失/失败返回 null（可空字段）。 */
    private List<String> parseStringList(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json,
                objectMapper.getTypeFactory().constructCollectionType(List.class, String.class));
        } catch (Exception e) {
            log.warn("解析字符串数组 JSON 失败", e);
            return null;
        }
    }

    /** 旧装配（分析级字段 + 房间列表）；Revision 化装配在此基础上叠加 Revision 字段。 */
    FloorPlanAnalysisResponse toResponse(FloorPlanAnalysis analysis, List<FloorPlanRoom> rooms) {
        FloorPlanAnalysisResponse response = new FloorPlanAnalysisResponse();
        response.setAnalysisId(analysis.getAnalysisId());
        response.setImageId(analysis.getImageId());
        response.setImageUrl(analysis.getImageId() != null ? "/api/v1/images/" + analysis.getImageId() : null);
        ImageAssets sourceAsset = analysis.getImageId() != null
            ? imageAssetsMapper.selectById(analysis.getImageId()) : null;
        boolean sourceIsCad = sourceAsset != null && sourceAsset.getFormat() != null
            && CAD_EXTENSIONS.contains(sourceAsset.getFormat().toLowerCase());
        response.setReferenceImageUrl(!sourceIsCad ? response.getImageUrl() : null);
        response.setPreviewImageId(analysis.getPreviewImageId());
        response.setPreviewUrl(analysis.getPreviewImageId() != null
            ? "/api/v1/images/" + analysis.getPreviewImageId() : null);
        response.setStatus(analysis.getStatus());
        response.setTaskId(analysis.getTaskId());
        response.setScaleRatio(analysis.getScaleRatio());
        response.setSource(analysis.getSource());
        response.setProjectId(analysis.getProjectId());
        response.setProjectName(floorPlanAccess.resolveProjectName(analysis.getProjectId()));
        response.setSourceName(analysis.getSourceName());
        response.setErrorMessage(analysis.getErrorMessage());
        response.setCreatedBy(analysis.getCreatedBy());
        response.setCreatedAt(analysis.getCreatedAt());
        response.setUpdatedAt(analysis.getUpdatedAt());
        List<FloorPlanRoomResponse> roomResponses = new ArrayList<>();
        for (FloorPlanRoom room : rooms) {
            roomResponses.add(toRoomResponse(room));
        }
        response.setRooms(roomResponses);
        response.setGeometrySource(resolveGeometrySource(analysis, rooms));
        response.setQualityIssues(parseQualityIssues(analysis.getRawResult()));
        response.setDrawingBounds(parseDrawingBounds(analysis.getRawResult()));
        response.setPreviewBounds(parsePreviewBounds(analysis.getRawResult()));
        response.setInputMode(analysis.getInputMode());
        response.setLayout(parseJsonTree(analysis.getLayoutJson()));
        response.setLayoutRevision(analysis.getLayoutRevision());
        return response;
    }

    /**
     * 几何来源判定（CAD 户型导入 P3，前端契约）：优先取落库明细的 geometry_source；
     * 无明细（pending/failed/空结果）按原图格式判定（dwg/dxf → cad_geometry），兜底 ai_vision。
     */
    private String resolveGeometrySource(FloorPlanAnalysis analysis, List<FloorPlanRoom> rooms) {
        for (FloorPlanRoom room : rooms) {
            if (StringUtils.hasText(room.getGeometrySource())) {
                return room.getGeometrySource();
            }
        }
        if (INPUT_MODE_MANUAL.equals(analysis.getInputMode())) {
            return GEOMETRY_SOURCE_MANUAL;
        }
        if (StringUtils.hasText(analysis.getImageId())) {
            ImageAssets imageAsset = imageAssetsMapper.selectById(analysis.getImageId());
            if (imageAsset != null && imageAsset.getFormat() != null
                && CAD_EXTENSIONS.contains(imageAsset.getFormat().toLowerCase())) {
                return GEOMETRY_SOURCE_CAD;
            }
        }
        return GEOMETRY_SOURCE_VISION;
    }

    /**
     * 从 raw_result 提取质量问题清单（CAD 通道 raw_result 即 CadParseResult，
     * 含 qualityIssues；视觉通道无此字段，恒返回空数组——前端契约：无问题为空数组而非 null）。
     */
    private List<FloorPlanQualityIssue> parseQualityIssues(String rawResult) {
        if (!StringUtils.hasText(rawResult)) {
            return List.of();
        }
        try {
            JsonNode issuesNode = objectMapper.readTree(rawResult).get("qualityIssues");
            if (issuesNode == null || !issuesNode.isArray()) {
                return List.of();
            }
            List<FloorPlanQualityIssue> issues = new ArrayList<>();
            for (JsonNode node : issuesNode) {
                issues.add(new FloorPlanQualityIssue(
                    textOrNull(node.get("level")), textOrNull(node.get("code")), textOrNull(node.get("message"))));
            }
            return issues;
        } catch (Exception e) {
            log.warn("解析户型分析质量问题清单失败，按无问题处理", e);
            return List.of();
        }
    }

    private static String textOrNull(JsonNode node) {
        return node != null && node.isTextual() ? node.asText() : null;
    }

    /**
     * 从 raw_result 提取 CAD 图纸外包络（CAD 户型导入增强·双文件通道，前端契约）：
     * CAD 通道 raw_result 即 CadParseResult（含 drawingBounds 毫米坐标系范围），
     * 前端用它把 polygon 毫米坐标归一化叠加到底图上；视觉通道/缺失恒返回 null。
     */
    private FloorPlanDrawingBounds parseDrawingBounds(String rawResult) {
        if (!StringUtils.hasText(rawResult)) {
            return null;
        }
        try {
            JsonNode boundsNode = objectMapper.readTree(rawResult).get("drawingBounds");
            if (boundsNode == null || !boundsNode.isObject()) {
                return null;
            }
            FloorPlanDrawingBounds bounds = new FloorPlanDrawingBounds();
            bounds.setMinX(doubleOrNull(boundsNode.get("minX")));
            bounds.setMinY(doubleOrNull(boundsNode.get("minY")));
            bounds.setMaxX(doubleOrNull(boundsNode.get("maxX")));
            bounds.setMaxY(doubleOrNull(boundsNode.get("maxY")));
            if (bounds.getMinX() == null && bounds.getMinY() == null
                && bounds.getMaxX() == null && bounds.getMaxY() == null) {
                return null;
            }
            return bounds;
        } catch (Exception e) {
            log.warn("解析户型分析图纸外包络失败，按无外包络处理", e);
            return null;
        }
    }

    /** 从 CAD raw_result.preview.bounds 提取规范预览坐标范围；旧数据回退 drawingBounds。 */
    private FloorPlanDrawingBounds parsePreviewBounds(String rawResult) {
        if (!StringUtils.hasText(rawResult)) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(rawResult);
            JsonNode previewNode = root.get("preview");
            JsonNode boundsNode = previewNode != null ? previewNode.get("bounds") : null;
            if (boundsNode == null || !boundsNode.isObject()) {
                return parseDrawingBounds(rawResult);
            }
            FloorPlanDrawingBounds bounds = new FloorPlanDrawingBounds();
            bounds.setMinX(doubleOrNull(boundsNode.get("minX")));
            bounds.setMinY(doubleOrNull(boundsNode.get("minY")));
            bounds.setMaxX(doubleOrNull(boundsNode.get("maxX")));
            bounds.setMaxY(doubleOrNull(boundsNode.get("maxY")));
            return bounds;
        } catch (Exception e) {
            log.warn("解析 CAD 规范预览坐标范围失败，回退 drawingBounds", e);
            return parseDrawingBounds(rawResult);
        }
    }

    private static Double doubleOrNull(JsonNode node) {
        return node != null && node.isNumber() ? node.asDouble() : null;
    }

    private FloorPlanRoomResponse toRoomResponse(FloorPlanRoom room) {
        FloorPlanRoomResponse response = new FloorPlanRoomResponse();
        response.setRoomId(room.getRoomId());
        response.setRoomType(room.getRoomType());
        response.setLabel(room.getLabel());
        response.setPolygon(parsePolygon(room.getPolygon()));
        response.setLabelPoint(parsePoint(room.getCentroid()));
        response.setBbox(parseBBox(room.getBbox()));
        response.setWidthMm(room.getWidthMm());
        response.setDepthMm(room.getDepthMm());
        response.setAreaM2(room.getAreaM2());
        response.setDimensionSource(room.getDimensionSource());
        response.setDimensionConfidence(room.getDimensionConfidence());
        response.setDimensionText(room.getDimensionText());
        response.setSortOrder(room.getSortOrder());
        response.setConfirmationStatus(room.getConfirmationStatus());
        response.setShapeParts(parseManualRects(room.getShapeParts()));
        response.setPlacementZone(parseManualRect(room.getPlacementZone()));
        response.setPlacementZones(parsePlacementZones(room.getPlacementZone()));
        return response;
    }

    private JsonNode parseJsonTree(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            log.warn("解析手画布局 JSON 失败，按空布局处理", e);
            return null;
        }
    }

    private List<ManualFloorPlanRectResponse> parseManualRects(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, objectMapper.getTypeFactory()
                .constructCollectionType(List.class, ManualFloorPlanRectResponse.class));
        } catch (Exception e) {
            log.warn("解析手画空间组成块失败", e);
            return null;
        }
    }

    private ManualFloorPlanRectResponse parseManualRect(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            return objectMapper.treeToValue(node.has("primary") ? node.get("primary") : node,
                ManualFloorPlanRectResponse.class);
        } catch (Exception e) {
            log.warn("解析手画空间主布置区失败", e);
            return null;
        }
    }

    private List<ManualFloorPlanRectResponse> parsePlacementZones(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            if (node.has("zones") && node.get("zones").isArray()) {
                return objectMapper.convertValue(node.get("zones"), objectMapper.getTypeFactory()
                    .constructCollectionType(List.class, ManualFloorPlanRectResponse.class));
            }
            return List.of(objectMapper.treeToValue(node, ManualFloorPlanRectResponse.class));
        } catch (Exception e) {
            log.warn("解析手画空间布置区列表失败", e);
            return null;
        }
    }

    FloorPlanPoint parsePoint(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, FloorPlanPoint.class);
        } catch (Exception e) {
            log.warn("解析 CAD 空间标签锚点失败", e);
            return null;
        }
    }

    FloorPlanBBox parseBBox(String bboxJson) {
        if (!StringUtils.hasText(bboxJson)) {
            return null;
        }
        try {
            return objectMapper.readValue(bboxJson, FloorPlanBBox.class);
        } catch (Exception e) {
            log.warn("解析空间 bbox 失败，按无框处理，bbox={}", bboxJson, e);
            return null;
        }
    }

    /** 解析空间 polygon JSON（[[x,y],...] 毫米坐标）；缺失/解析失败返回 null（可空字段）。 */
    List<List<Double>> parsePolygon(String polygonJson) {
        if (!StringUtils.hasText(polygonJson)) {
            return null;
        }
        try {
            return objectMapper.readValue(polygonJson,
                objectMapper.getTypeFactory().constructCollectionType(List.class,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, Double.class)));
        } catch (Exception e) {
            log.warn("解析空间 polygon 失败，按无多边形处理，polygon={}", polygonJson, e);
            return null;
        }
    }
}
