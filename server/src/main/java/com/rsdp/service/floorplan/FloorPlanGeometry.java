package com.rsdp.service.floorplan;

import com.rsdp.service.ai.VisionService;

import static com.rsdp.service.floorplan.FloorPlanService.CONFIDENCE_HIGH;
import static com.rsdp.service.floorplan.FloorPlanService.CONFIDENCE_LOW;
import static com.rsdp.service.floorplan.FloorPlanService.CONFIDENCE_MID;
import static com.rsdp.service.floorplan.FloorPlanService.DIM_SOURCE_AI_ESTIMATE;
import static com.rsdp.service.floorplan.FloorPlanService.DIM_SOURCE_CAD;
import static com.rsdp.service.floorplan.FloorPlanService.DIM_SOURCE_OCR;
import static com.rsdp.service.floorplan.FloorPlanService.DIM_SOURCE_SCALE_CALC;
import static com.rsdp.service.floorplan.FloorPlanService.GEOMETRY_SOURCE_CAD;
import static com.rsdp.service.floorplan.FloorPlanService.GEOMETRY_SOURCE_VISION;
import static com.rsdp.service.floorplan.FloorPlanService.VALID_ROOM_TYPES;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.FloorPlanBBox;
import com.rsdp.dto.FloorPlanDetectResult;
import com.rsdp.entity.FloorPlanAnalysis;
import com.rsdp.entity.FloorPlanFurniture;
import com.rsdp.entity.FloorPlanRoom;
import com.rsdp.entity.ImageAssets;
import com.rsdp.floorplan.parser.dto.CadParseResult;
import com.rsdp.mapper.FloorPlanAnalysisMapper;
import com.rsdp.mapper.FloorPlanFurnitureMapper;
import com.rsdp.mapper.FloorPlanRoomMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.util.Dimensions;
import com.rsdp.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 将 CAD 或视觉识别结果转换为房间、家具及尺寸数据。 */
@Slf4j
@Component
@RequiredArgsConstructor
final class FloorPlanGeometry {

    private final FloorPlanAnalysisMapper analysisMapper;
    private final FloorPlanRoomMapper roomMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final VisionService visionService;
    private final ObjectMapper objectMapper;
    private final FloorPlanFurnitureMapper furnitureMapper;
    private final FloorPlanJson floorPlanJson;

    /** AI 估算提示词（尺寸三级提取第③级：无标注无比例尺时按常见户型经验估算）。 */
    private static final String ESTIMATE_SYSTEM_PROMPT =
        "你是住宅户型尺寸估算专家。按中国常见户型经验估算指定空间的开间和进深（单位毫米）。"
            + "只输出 JSON：{\"widthMm\": 4200, \"depthMm\": 3800}，不要任何其他文字。";

    void buildRooms(String analysisId, FloorPlanDetectResult detected) {
        buildRooms(analysisId, 1, detected);
    }

    void buildRooms(String analysisId, Integer analysisRevision, FloorPlanDetectResult detected) {
        LocalDateTime now = LocalDateTime.now();
        // 第②级换算上下文按批次解析一次（scaleText 为全图级标注）：解析不出可靠关系为 null
        ScaleContext scaleContext = resolveScaleConversion(analysisId, detected.getScaleText());
        int sortOrder = 0;
        for (FloorPlanDetectResult.Room detectedRoom : detected.getRooms()) {
            FloorPlanRoom room = new FloorPlanRoom();
            room.setRoomId(IdGenerator.floorPlanRoomId());
            room.setAnalysisId(analysisId);
            room.setAnalysisRevision(analysisRevision);
            room.setRoomType(normalizeRoomType(detectedRoom.getRoomType()));
            room.setLabel(detectedRoom.getLabel());
            room.setDimensionText(detectedRoom.getDimensionText());
            if (detectedRoom.getX() != null && detectedRoom.getY() != null
                && detectedRoom.getW() != null && detectedRoom.getH() != null) {
                room.setBbox(floorPlanJson.toJson(new FloorPlanBBox(detectedRoom.getX(), detectedRoom.getY(),
                    detectedRoom.getW(), detectedRoom.getH())));
            }

            int[] dims = Dimensions.parseDimensionMm(detectedRoom.getDimensionText());
            if (dims != null) {
                // 第①级：图上尺寸标注 OCR
                room.setDimensionSource(DIM_SOURCE_OCR);
                room.setDimensionConfidence(CONFIDENCE_HIGH);
            } else {
                // 第②级：比例尺换算（需可靠 像素↔毫米 关系 + 空间 bbox）
                dims = scaleCalcDimensions(detectedRoom, scaleContext);
                if (dims != null) {
                    room.setDimensionSource(DIM_SOURCE_SCALE_CALC);
                    room.setDimensionConfidence(CONFIDENCE_MID);
                } else {
                    // 第③级：AI 估算
                    dims = estimateRoomDimensions(room.getRoomType(), detectedRoom.getLabel());
                    if (dims != null) {
                        room.setDimensionSource(DIM_SOURCE_AI_ESTIMATE);
                    }
                    room.setDimensionConfidence(CONFIDENCE_LOW);
                }
            }
            if (dims != null) {
                room.setWidthMm(dims[0]);
                room.setDepthMm(dims[1]);
                room.setAreaM2(computeAreaM2(dims[0], dims[1]));
            }

            room.setGeometrySource(GEOMETRY_SOURCE_VISION);
            room.setSortOrder(sortOrder++);
            room.setCreatedAt(now);
            room.setUpdatedAt(now);
            roomMapper.insert(room);
        }
    }

    void buildCadRooms(String analysisId, CadParseResult cadResult) {
        buildCadRooms(analysisId, cadResult, false);
    }

    void buildCadRooms(String analysisId, CadParseResult cadResult, boolean codeNameMode) {
        buildCadRooms(analysisId, 1, cadResult, codeNameMode);
    }

    Map<String, String> buildCadRooms(String analysisId, Integer analysisRevision,
                                             CadParseResult cadResult, boolean codeNameMode) {
        LocalDateTime now = LocalDateTime.now();
        CadParseResult.Bounds drawingBounds = cadResult.getDrawingBounds();
        int sortOrder = 0;
        Map<String, String> parserRoomIdMap = new HashMap<>();

        List<CadParseResult.Room> cadRooms = cadResult.getRooms() != null
            ? cadResult.getRooms() : List.of();
        for (CadParseResult.Room cadRoom : cadRooms) {
            FloorPlanRoom room = newCadRoom(analysisId, analysisRevision, cadRoom.getPolygon(),
                drawingBounds, cadRoom.getLabelPoint(), now);
            room.setLabel(cadRoom.getLabel());
            room.setRoomType(normalizeCadRoomType(cadRoom.getRoomType()));
            room.setWidthMm(roundMm(cadRoom.getWidthMm()));
            room.setDepthMm(roundMm(cadRoom.getDepthMm()));
            room.setAreaM2(roundAreaM2(cadRoom.getAreaM2()));
            room.setDimensionConfidence(normalizeConfidence(cadRoom.getConfidence()));
            if (cadRoom.getDimensionCheck() != null
                && StringUtils.hasText(cadRoom.getDimensionCheck().getAnnotated())) {
                // 图上尺寸标注原文（DIMENSION 交叉验证值），供确认页展示对照
                room.setDimensionText(cadRoom.getDimensionCheck().getAnnotated());
            }
            room.setSortOrder(sortOrder++);
            roomMapper.insert(room);
            if (StringUtils.hasText(cadRoom.getRoomId())) {
                parserRoomIdMap.put(cadRoom.getRoomId(), room.getRoomId());
            }
        }

        List<CadParseResult.UnnamedRegion> unnamedRegions = cadResult.getUnnamedRegions() != null
            ? cadResult.getUnnamedRegions() : List.of();
        int unnamedIndex = 0;
        for (CadParseResult.UnnamedRegion region : unnamedRegions) {
            FloorPlanRoom room = newCadRoom(analysisId, analysisRevision, region.getPolygon(),
                drawingBounds, region.getLabelPoint(), now);
            room.setLabel("未命名空间 " + (++unnamedIndex));
            room.setRoomType("OTHER");
            room.setWidthMm(roundMm(region.getWidthMm()));
            room.setDepthMm(roundMm(region.getDepthMm()));
            room.setAreaM2(roundAreaM2(region.getAreaM2()));
            room.setDimensionConfidence(CONFIDENCE_LOW);
            room.setSortOrder(sortOrder++);
            roomMapper.insert(room);
            // P1：Parser 为未命名空间也分配稳定 roomId，纳入家具归属映射
            if (StringUtils.hasText(region.getRoomId())) {
                parserRoomIdMap.put(region.getRoomId(), room.getRoomId());
            }
        }
        log.info("CAD 户型空间明细已落库，analysisId={}，revision={}，房间数={}，未命名空间数={}",
            analysisId, analysisRevision, cadRooms.size(), unnamedRegions.size());
        return parserRoomIdMap;
    }

    void buildCadFurniture(String analysisId, Integer analysisRevision, CadParseResult cadResult,
                                  Map<String, String> parserRoomIdMap) {
        List<CadParseResult.Furniture> items = cadResult != null && cadResult.getFurniture() != null
            ? cadResult.getFurniture() : List.of();
        if (items.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        int sortOrder = 0;
        for (CadParseResult.Furniture item : items) {
            FloorPlanFurniture furniture = new FloorPlanFurniture();
            furniture.setFurnitureId(IdGenerator.floorPlanFurnitureId());
            furniture.setAnalysisId(analysisId);
            furniture.setAnalysisRevision(analysisRevision);
            furniture.setSourceKind(StringUtils.hasText(item.getSourceKind())
                ? item.getSourceKind() : FloorPlanFurniture.SOURCE_KIND_INSERT);
            furniture.setCategory(StringUtils.hasText(item.getCategory()) ? item.getCategory() : "UNKNOWN");
            furniture.setSemanticLabel(item.getSemanticLabel());
            furniture.setRoomId(StringUtils.hasText(item.getRoomId()) && parserRoomIdMap != null
                ? parserRoomIdMap.get(item.getRoomId()) : null);
            furniture.setBlockName(item.getBlockName());
            furniture.setSourceHandles(floorPlanJson.toJson(item.getSourceHandles()));
            furniture.setInsertPath(floorPlanJson.toJson(item.getInsertPath()));
            furniture.setPosition(item.getPosition() != null
                ? floorPlanJson.toJson(Map.of("x", item.getPosition().getX(), "y", item.getPosition().getY())) : null);
            furniture.setRotationDeg(item.getRotationDeg() != null
                ? BigDecimal.valueOf(item.getRotationDeg()) : null);
            furniture.setFootprintPolygon(floorPlanJson.toJson(item.getFootprintPolygon()));
            furniture.setGeometryWidthMm(roundMm(item.getGeometryWidthMm()));
            furniture.setGeometryDepthMm(roundMm(item.getGeometryDepthMm()));
            furniture.setAnnotatedWidthMm(roundMm(item.getAnnotatedWidthMm()));
            furniture.setAnnotatedDepthMm(roundMm(item.getAnnotatedDepthMm()));
            furniture.setEffectiveWidthMm(roundMm(item.getEffectiveWidthMm()));
            furniture.setEffectiveDepthMm(roundMm(item.getEffectiveDepthMm()));
            furniture.setHeightMm(roundMm(item.getHeightMm()));
            furniture.setDimensionSource(item.getDimensionSource());
            furniture.setSemanticSource(item.getSemanticSource());
            furniture.setEvidence(floorPlanJson.toJson(item.getEvidence()));
            furniture.setQualityFlags(floorPlanJson.toJson(item.getQualityFlags()));
            furniture.setDetectionConfidence(item.getDetectionConfidence());
            furniture.setCategoryConfidence(item.getCategoryConfidence());
            furniture.setConfirmationStatus(FloorPlanFurniture.CONFIRM_AUTO);
            // P1：候选清洗/去重分组/视觉语义分组原样落库（REJECTED/DUPLICATE 仅标记不删除）
            furniture.setCandidateStatus(StringUtils.hasText(item.getCandidateStatus())
                ? item.getCandidateStatus() : "VALID");
            furniture.setGeometryFingerprint(item.getGeometryFingerprint());
            furniture.setDuplicateGroupId(item.getDuplicateGroupId());
            furniture.setDuplicateStatus(item.getDuplicateStatus());
            furniture.setDuplicateCount(item.getDuplicateCount());
            furniture.setVisionGroupId(item.getVisionGroupId());
            furniture.setSortOrder(sortOrder++);
            furniture.setCreatedAt(now);
            furniture.setUpdatedAt(now);
            furnitureMapper.insert(furniture);
        }
        log.info("CAD 家具候选已落库，analysisId={}，revision={}，家具数={}",
            analysisId, analysisRevision, items.size());
    }

    /** 构造 CAD 通道空间明细公共字段（polygon/centroid/bbox/dimensionSource/geometrySource/时间戳）。 */
    private FloorPlanRoom newCadRoom(String analysisId, Integer analysisRevision, List<List<Double>> polygon,
                                     CadParseResult.Bounds drawingBounds,
                                     CadParseResult.Point labelPoint, LocalDateTime now) {
        FloorPlanRoom room = new FloorPlanRoom();
        room.setRoomId(IdGenerator.floorPlanRoomId());
        room.setAnalysisId(analysisId);
        room.setAnalysisRevision(analysisRevision);
        room.setConfirmationStatus("AUTO");
        room.setPolygon(floorPlanJson.toJson(polygon));
        room.setCentroid(floorPlanJson.toJson(labelPoint != null && labelPoint.getX() != null && labelPoint.getY() != null
            ? Map.of("x", labelPoint.getX(), "y", labelPoint.getY())
            : computeCentroid(polygon)));
        room.setBbox(floorPlanJson.toJson(deriveNormalizedBBox(polygon, drawingBounds)));
        room.setDimensionSource(DIM_SOURCE_CAD);
        room.setGeometrySource(GEOMETRY_SOURCE_CAD);
        room.setCreatedAt(now);
        room.setUpdatedAt(now);
        return room;
    }

    /** CAD 通道 room_type 归一：字典码大写化（study → STUDY_ROOM 沿用视觉通道映射），越界兜底 OTHER。 */
    private static String normalizeCadRoomType(String roomType) {
        String normalized = normalizeRoomType(roomType);
        return VALID_ROOM_TYPES.contains(normalized) ? normalized : "OTHER";
    }

    /** 置信度归一：仅接受 high/mid/low，其余兜底 mid（CAD 服务置信度分级的防御性校验）。 */
    private static String normalizeConfidence(String confidence) {
        if (CONFIDENCE_HIGH.equals(confidence) || CONFIDENCE_MID.equals(confidence)
            || CONFIDENCE_LOW.equals(confidence)) {
            return confidence;
        }
        return CONFIDENCE_MID;
    }

    /** 毫米数取整（CAD 服务为 double，落库 INTEGER）；空值/非正数返回 null。 */
    private static Integer roundMm(Double mm) {
        return mm != null && mm > 0 ? (int) Math.round(mm) : null;
    }

    /** 面积（平方米，两位小数）；空值/非正数返回 null。 */
    private static BigDecimal roundAreaM2(Double areaM2) {
        return areaM2 != null && areaM2 > 0
            ? BigDecimal.valueOf(areaM2).setScale(2, RoundingMode.HALF_UP) : null;
    }

    /** 质心：顶点均值（毫米），{"x":..,"y":..}；顶点缺失返回 null。 */
    private static Map<String, Double> computeCentroid(List<List<Double>> polygon) {
        if (polygon == null || polygon.isEmpty()) {
            return null;
        }
        double sumX = 0;
        double sumY = 0;
        int count = 0;
        for (List<Double> point : polygon) {
            if (point != null && point.size() >= 2 && point.get(0) != null && point.get(1) != null) {
                sumX += point.get(0);
                sumY += point.get(1);
                count++;
            }
        }
        if (count == 0) {
            return null;
        }
        return Map.of("x", sumX / count, "y", sumY / count);
    }

    /**
     * 由 polygon 外包络派生归一化 bbox（[0,1]，兼容现有编辑器）：外包络相对
     * drawingBounds（图纸外包络）归一；drawingBounds 缺失时以 polygon 自身外包络
     * 为参照（bbox 退化为 0,0,1,1）。顶点缺失返回 null。
     */
    private static FloorPlanBBox deriveNormalizedBBox(List<List<Double>> polygon, CadParseResult.Bounds drawing) {
        if (polygon == null || polygon.isEmpty()) {
            return null;
        }
        double minX = Double.MAX_VALUE;
        double minY = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxY = -Double.MAX_VALUE;
        boolean hasPoint = false;
        for (List<Double> point : polygon) {
            if (point != null && point.size() >= 2 && point.get(0) != null && point.get(1) != null) {
                minX = Math.min(minX, point.get(0));
                minY = Math.min(minY, point.get(1));
                maxX = Math.max(maxX, point.get(0));
                maxY = Math.max(maxY, point.get(1));
                hasPoint = true;
            }
        }
        if (!hasPoint) {
            return null;
        }
        double originX = drawing != null && drawing.getMinX() != null ? drawing.getMinX() : minX;
        double originY = drawing != null && drawing.getMinY() != null ? drawing.getMinY() : minY;
        double spanX = drawing != null && drawing.getMaxX() != null && drawing.getMinX() != null
            ? drawing.getMaxX() - drawing.getMinX() : maxX - minX;
        double spanY = drawing != null && drawing.getMaxY() != null && drawing.getMinY() != null
            ? drawing.getMaxY() - drawing.getMinY() : maxY - minY;
        if (spanX <= 0 || spanY <= 0) {
            return null;
        }
        return new FloorPlanBBox(
            (minX - originX) / spanX, (minY - originY) / spanY,
            (maxX - minX) / spanX, (maxY - minY) / spanY);
    }

    /**
     * 解析第②级比例尺换算上下文（批次级）：scaleText 有标注时才查原图像素宽/高
     * （image_assets.width/height，上传时落库）。bbox 为归一化坐标，任何写法都需要
     * 原图像素尺寸才能把 bbox 换算成空间像素尺寸，故换算关系或像素尺寸任一缺失
     * 返回 null（落到第③级）。
     */
    private ScaleContext resolveScaleConversion(String analysisId, String scaleText) {
        if (!StringUtils.hasText(scaleText)) {
            return null;
        }
        Integer imageWidthPx = null;
        Integer imageHeightPx = null;
        FloorPlanAnalysis analysis = analysisMapper.selectById(analysisId);
        if (analysis != null && StringUtils.hasText(analysis.getImageId())) {
            ImageAssets imageAsset = imageAssetsMapper.selectById(analysis.getImageId());
            if (imageAsset != null) {
                imageWidthPx = imageAsset.getWidth();
                imageHeightPx = imageAsset.getHeight();
            }
        }
        Dimensions.MmPerPixel conversion =
            Dimensions.parseScaleConversion(scaleText, imageWidthPx, imageHeightPx);
        if (conversion == null || imageWidthPx == null || imageWidthPx <= 0
            || imageHeightPx == null || imageHeightPx <= 0) {
            return null;
        }
        log.info("比例尺换算关系已确立，analysisId={}，scaleText={}，mmPerPixel={}/{}",
            analysisId, scaleText, conversion.x(), conversion.y());
        return new ScaleContext(conversion.x(), conversion.y(), imageWidthPx, imageHeightPx);
    }

    /**
     * 第②级比例尺换算：空间 bbox 归一化尺寸 × 原图像素尺寸 × 每像素毫米数；
     * 换算上下文缺失或 bbox 缺失/结果非正数返回 null（落到第③级）。
     */
    private static int[] scaleCalcDimensions(FloorPlanDetectResult.Room detectedRoom, ScaleContext scale) {
        if (scale == null || detectedRoom.getW() == null || detectedRoom.getH() == null
            || detectedRoom.getW() <= 0 || detectedRoom.getH() <= 0) {
            return null;
        }
        int widthMm = (int) Math.round(detectedRoom.getW() * scale.imageWidthPx() * scale.mmPerPixelX());
        int depthMm = (int) Math.round(detectedRoom.getH() * scale.imageHeightPx() * scale.mmPerPixelY());
        if (widthMm <= 0 || depthMm <= 0) {
            return null;
        }
        return new int[] {widthMm, depthMm};
    }

    /**
     * scale_calc 换算上下文：每像素毫米数（横向/纵向）+ 原图像素宽/高。
     *
     * @param mmPerPixelX   横向每像素毫米数
     * @param mmPerPixelY   纵向每像素毫米数
     * @param imageWidthPx  原图像素宽
     * @param imageHeightPx 原图像素高
     */
    record ScaleContext(double mmPerPixelX, double mmPerPixelY,
                                int imageWidthPx, int imageHeightPx) {
    }

    /**
     * 尺寸三级提取第③级：AI 按空间类型估算开间/进深（轻量文本调用），失败返回 null。
     */
    private int[] estimateRoomDimensions(String roomType, String label) {
        try {
            String roomDesc = StringUtils.hasText(label) ? label : roomType;
            String json = visionService.chatText(ESTIMATE_SYSTEM_PROMPT,
                "请估算空间「" + roomDesc + "」的开间和进深。");
            JsonNode node = objectMapper.readTree(json);
            JsonNode width = node.get("widthMm");
            JsonNode depth = node.get("depthMm");
            if (width != null && width.isNumber() && depth != null && depth.isNumber()
                && width.asInt() > 0 && depth.asInt() > 0) {
                return new int[] {width.asInt(), depth.asInt()};
            }
            log.warn("AI 尺寸估算输出格式不符，按无尺寸处理，roomType={}，json={}", roomType, json);
        } catch (Exception e) {
            log.warn("AI 尺寸估算失败，按无尺寸处理，roomType={}", roomType, e);
        }
        return null;
    }

    /**
     * 空间类型归一：AI 枚举（living_room 等）映射为 room_type 字典码（LIVING_ROOM 等），
     * 其余大写化，空值兜底 OTHER。
     */
    static String normalizeRoomType(String roomType) {
        if (!StringUtils.hasText(roomType)) {
            return "OTHER";
        }
        return switch (roomType.trim().toLowerCase()) {
            case "living_room" -> "LIVING_ROOM";
            case "dining_room" -> "DINING_ROOM";
            case "study" -> "STUDY_ROOM";
            default -> roomType.trim().toUpperCase();
        };
    }

    static BigDecimal computeAreaM2(Integer widthMm, Integer depthMm) {
        if (widthMm == null || depthMm == null || widthMm <= 0 || depthMm <= 0) {
            return null;
        }
        return BigDecimal.valueOf((long) widthMm * depthMm)
            .divide(BigDecimal.valueOf(1_000_000L), 2, RoundingMode.HALF_UP);
    }
}
