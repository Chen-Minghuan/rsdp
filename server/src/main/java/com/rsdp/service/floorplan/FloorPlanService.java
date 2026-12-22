package com.rsdp.service.floorplan;

import com.rsdp.service.scheme.ProjectService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.rsdp.common.PageResult;
import com.rsdp.dto.FloorPlanDetectResult;
import com.rsdp.dto.request.FloorPlanActivateRequest;
import com.rsdp.dto.request.FloorPlanConfirmRequest;
import com.rsdp.dto.request.FloorPlanFurnitureConfirmRequest;
import com.rsdp.dto.request.FloorPlanTargetSceneRequest;
import com.rsdp.dto.request.ManualFloorPlanCreateRequest;
import com.rsdp.dto.request.ManualFloorPlanFurnitureSaveRequest;
import com.rsdp.dto.request.ManualFloorPlanLayoutRequest;
import com.rsdp.dto.response.FloorPlanAnalysisListItemResponse;
import com.rsdp.dto.response.FloorPlanAnalysisResponse;
import com.rsdp.dto.response.FloorPlanBatchDeleteResponse;
import com.rsdp.dto.response.FloorPlanFurnitureEditResponse;
import com.rsdp.dto.response.ManualFloorPlanCreateResponse;
import com.rsdp.dto.response.ManualFloorPlanLayoutSaveResponse;
import com.rsdp.entity.FloorPlanAnalysis;
import com.rsdp.exception.BusinessException;
import com.rsdp.floorplan.parser.FloorPlanParserRegistry;
import com.rsdp.floorplan.parser.dto.CadParseResult;
import com.rsdp.mapper.FloorPlanAnalysisMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.util.Dimensions;
import com.rsdp.util.ImageUploadValidator;
import com.rsdp.util.PdfRenderer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 户型图分析服务（管理端，方案 v3.0 §4.2/§4.4/§4.5）。
 *
 * <p>职责：上传建单（接口 1）、分析状态与空间列表查询（接口 2，以 task 状态同步校正
 * analysis 状态）、人工校正整体替换（接口 3）、软删（接口 5），以及尺寸三级提取与
 * 空间明细落库（{@link #buildRooms}，由 {@link AsyncTaskProcessor#processFloorPlanAnalysis}
 * 在异步任务中调用，v3.0 §4.4「尺寸三级优先级在 FloorPlanService 内实现」）。</p>
 *
 * <p>归属校验与 async_task 同口径：平台运营人员（ADMIN/EDITOR）可见全部，
 * 其他用户仅能访问自己创建的分析（v3.0 §3 数据归属）。</p>
 */
@Service
@RequiredArgsConstructor
public class FloorPlanService {

    private final FloorPlanAnalysisMapper analysisMapper;
    private final ProjectService projectService;
    private final FloorPlanFurnitureEdit floorPlanFurnitureEdit;
    private final FloorPlanGeometry floorPlanGeometry;
    private final FloorPlanLifecycle floorPlanLifecycle;
    private final FloorPlanManual floorPlanManual;
    private final FloorPlanResponses floorPlanResponses;
    private final FloorPlanRevisions floorPlanRevisions;
    private final FloorPlanRoomEdit floorPlanRoomEdit;
    private final FloorPlanStorage floorPlanStorage;
    private final FloorPlanUpload floorPlanUpload;

    /** 分析状态机：pending → analyzing → awaiting_confirm → confirmed；失败为 failed。 */
    public static final String STATUS_DRAFT = "draft";

    public static final String STATUS_PENDING = "pending";

    public static final String STATUS_ANALYZING = "analyzing";

    public static final String STATUS_AWAITING_CONFIRM = "awaiting_confirm";

    public static final String STATUS_CONFIRMED = "confirmed";

    public static final String STATUS_FAILED = "failed";

    /** 异步任务类型（async_task.task_type）。 */
    public static final String TASK_TYPE = "floor_plan_analysis";

    static final String SOURCE_ADMIN = "admin";

    static final String SOURCE_PUBLIC = "public";

    /** 官网匿名落库的审计操作人（created_by 仍为 null，仅审计日志可辨识度）。 */
    static final String PUBLIC_OPERATOR = "anonymous";

    static final String DIM_SOURCE_OCR = "ocr_text";

    static final String DIM_SOURCE_SCALE_CALC = "scale_calc";

    static final String DIM_SOURCE_AI_ESTIMATE = "ai_estimate";

    static final String DIM_SOURCE_MANUAL = "manual";

    static final String DIM_SOURCE_CAD = "cad_geometry";

    /** 几何来源（floor_plan_room.geometry_source / 响应 geometrySource，前端契约不可改）。 */
    public static final String GEOMETRY_SOURCE_VISION = "ai_vision";

    public static final String GEOMETRY_SOURCE_CAD = "cad_geometry";

    public static final String GEOMETRY_SOURCE_MANUAL = "manual_geometry";

    static final String INPUT_MODE_IMAGE = "image";

    static final String INPUT_MODE_PDF = "pdf";

    static final String INPUT_MODE_CAD = "cad";

    static final String INPUT_MODE_MANUAL = "manual";

    /** CAD 通道 room_type 合法字典码集合（CAD 服务已给字典码，越界兜底 OTHER）。 */
    static final Set<String> VALID_ROOM_TYPES = Set.of(
        "LIVING_ROOM", "DINING_ROOM", "BEDROOM", "KITCHEN", "BATHROOM",
        "BALCONY", "STUDY_ROOM", "HALLWAY", "OTHER");

    static final Set<String> CAD_EXTENSIONS = Set.of("dwg", "dxf");

    static final String CONFIDENCE_HIGH = "high";

    static final String CONFIDENCE_MID = "mid";

    static final String CONFIDENCE_LOW = "low";

    /**
     * 接口 1：上传户型图，落图 → 建 analysis 记录（source=admin）→ 创建异步任务 → 事务提交后触发分析。
     *
     * <p>支持 jpg/png 图片与 PDF（v3.0 §8 P2）：PDF 仅渲染第 1 页为 PNG
     * （{@link PdfRenderer#renderFirstPageAsPng}，DPI 走 {@code rsdp.floor-plan.pdf-render-dpi}，
     * 默认 200）后进入既有识别管线，image_assets 存渲染后的 PNG（format=png），
     * PDF 原文件不留存；PDF 非法/加密/空页返回 400 中文可读提示。</p>
     *
     * <p>CAD 户型导入 P3 起支持 dwg/dxf（≤{@code rsdp.floor-plan.max-cad-file-size-mb}，
     * 默认 20MB）：原文件留存（format=dwg/dxf，供失败重试沿用），解析走
     * {@link FloorPlanParserRegistry} 路由到 CAD 解析通道（rsdp-cad-parser 微服务），
     * 跳过视觉识别/精修/自动标定。</p>
     *
     * @param file 户型图（jpg/png 图片或 PDF ≤10MB，或 dwg/dxf ≤20MB，
     *             走 {@link ImageUploadValidator#validateImageOrPdfOrCad}）
     * @param hint 用户补充说明（如"这是三室两厅"），可空
     * @return analysisId + taskId
     */
    @Transactional
    public Map<String, String> analyze(MultipartFile file, String hint) {
        return floorPlanUpload.analyze(file, hint);
    }

    /**
     * 接口 1（重载，V14 项目归属）：支持透传可选 projectId / sourceName。
     *
     * <p>projectId 非空时校验项目存在且当前用户可见
     * （复用 {@link ProjectService#getAccessibleProject}：归属人或 ADMIN），
     * 校验通过写入 floor_plan_analysis.project_id；sourceName 为户型名称/备注（≤128 字），
     * 两者均为可空，官网匿名链路（{@link #savePublicAnalysis}）不经过本方法、project_id 恒为 NULL。</p>
     *
     * @param file       户型图（同 {@link #analyze(MultipartFile, String)}）
     * @param hint       用户补充说明，可空
     * @param projectId  归属项目 ID，可空
     * @param sourceName 户型名称/备注，可空
     * @return analysisId + taskId
     */
    @Transactional
    public Map<String, String> analyze(MultipartFile file, String hint, String projectId, String sourceName) {
        return floorPlanUpload.analyze(file, hint, projectId, sourceName);
    }

    /**
     * 接口 1（图片+CAD 双文件通道，CAD 户型导入增强）：image/cad 至少其一。
     *
     * <ul>
     *   <li>仅 image：委托 {@link #analyze(MultipartFile, String)}，现有视觉/CAD 单文件行为零变化；</li>
     *   <li>仅 cad：委托 {@link #analyze(MultipartFile, String)}（按单文件 CAD 处理，保留自动命名，无底图）；</li>
     *   <li>image + cad（双文件模式）：CAD 走 rsdp-cad-parser 出精确数据和同坐标系规范预览，
     *       image 仅作为只读参考图存 image_assets，<b>不跑视觉识别</b>；CAD 已识别的名称和类型保留，
     *       仅未命名区域等待人工命名。</li>
     * </ul>
     *
     * @param image 户型底图（jpg/png 等图片，≤{@code rsdp.floor-plan.max-file-size-mb}），可空
     * @param cad   CAD 图纸（dwg/dxf，≤{@code rsdp.floor-plan.max-cad-file-size-mb}），可空
     * @param hint  用户补充说明，可空
     * @return analysisId + taskId
     */
    @Transactional
    public Map<String, String> analyze(MultipartFile image, MultipartFile cad, String hint) {
        return floorPlanUpload.analyze(image, cad, hint);
    }

    /**
     * 接口 1（双文件通道重载，V14 项目归属）：在
     * {@link #analyze(MultipartFile, MultipartFile, String)} 基础上支持透传可选
     * projectId / sourceName（校验规则同 {@link #analyze(MultipartFile, String, String, String)}）。
     *
     * @param image      户型底图，可空
     * @param cad        CAD 图纸，可空
     * @param hint       用户补充说明，可空
     * @param projectId  归属项目 ID，可空
     * @param sourceName 户型名称/备注，可空
     * @return analysisId + taskId
     */
    @Transactional
    public Map<String, String> analyze(MultipartFile image, MultipartFile cad, String hint,
                                       String projectId, String sourceName) {
        return floorPlanUpload.analyze(image, cad, hint, projectId, sourceName);
    }

    /**
     * 创建无图纸手画布局草稿。该路径不创建图片资产和异步 AI 任务，直接进入 draft 状态。
     *
     * @param request 画布、项目与户型名称
     * @return 分析批次 ID、draft 状态与初始 revision
     */
    @Transactional
    public ManualFloorPlanCreateResponse createManualLayout(ManualFloorPlanCreateRequest request) {
        return floorPlanManual.createManualLayout(request);
    }

    /**
     * 以乐观锁保存手画布局完整快照。草稿允许暂时存在重叠或不连通形状，严格几何校验在确认时执行。
     *
     * @param analysisId 分析批次 ID
     * @param request 布局快照与 expectedRevision
     * @return 保存后的新 revision
     */
    @Transactional
    public ManualFloorPlanLayoutSaveResponse saveManualLayout(
        String analysisId, ManualFloorPlanLayoutRequest request) {
        return floorPlanManual.saveManualLayout(analysisId, request);
    }

    /**
     * 在已确认的手画户型上仅保存规划家具；空间几何与已物化房间保持不变。
     *
     * @param analysisId 分析批次 ID
     * @param request 家具列表与乐观锁版本
     * @return 保存后的新 revision
     */
    @Transactional
    public ManualFloorPlanLayoutSaveResponse saveManualFurnitureLayout(
        String analysisId, ManualFloorPlanFurnitureSaveRequest request) {
        return floorPlanManual.saveManualFurnitureLayout(analysisId, request);
    }

    /**
     * 确认手画布局：后端权威重算矩形并集，校验连通性、孔洞、跨空间重叠和主布置区，
     * 原子物化为 floor_plan_room，随后复用现有方案生成链路。
     *
     * @param analysisId 分析批次 ID
     * @return 已确认的分析详情
     */
    @Transactional
    public FloorPlanAnalysisResponse confirmManualLayout(String analysisId) {
        return floorPlanManual.confirmManualLayout(analysisId);
    }

    /**
     * 官网游客 CAD 分析：复用受保护端的 CAD 异步管线，但将分析标记为公开来源且不绑定用户。
     *
     * <p>调用方必须通过独立的短期访问凭证保护后续状态查询和文件读取；本方法本身不生成
     * 凭证。支持仅 CAD，以及 JPG/PNG 参考图 + CAD 双文件模式。</p>
     *
     * @param image      可选 JPG/PNG 参考图
     * @param cad        DWG/DXF 图纸
     * @param sourceName 户型名称，可空
     * @return analysisId + taskId
     */
    @Transactional
    public Map<String, String> analyzePublicCad(MultipartFile image, MultipartFile cad,
                                                 String sourceName) {
        Map<String, String> result = floorPlanUpload.analyze(image, cad, null, null, sourceName);
        FloorPlanAnalysis analysis = analysisMapper.selectById(result.get("analysisId"));
        if (analysis == null) {
            throw new BusinessException("游客户型分析创建失败");
        }
        analysis.setSource(SOURCE_PUBLIC);
        analysis.setCreatedBy(null);
        analysis.setUpdatedAt(LocalDateTime.now());
        analysisMapper.updateById(analysis);
        return result;
    }

    /**
     * 分析历史列表（P1）：分页 + 可选 status 过滤，按创建时间倒序。
     *
     * <p>归属隔离与 {@link #getAnalysis} 同口径：平台运营（ADMIN/EDITOR）可见全部
     * （含官网匿名 created_by=null 的记录），其他角色仅 created_by=本人。
     * roomCount 按页内 analysisId 批量统计，避免 N+1。</p>
     *
     * @param page   页码（从 1 开始）
     * @param size   每页条数（1~100，非法值按 20 处理）
     * @param status 状态过滤（可空）
     * @return 分页列表
     */
    public PageResult<FloorPlanAnalysisListItemResponse> listAnalyses(long page, long size, String status) {
        return listAnalyses(page, size, status, null, false);
    }

    /**
     * 分析历史列表（重载，V14 项目归属）：支持按 projectId 过滤；
     * 列表项增强缩略图、项目名称、几何来源与质量提示数（见 {@link FloorPlanResponses#toListItems}）。
     *
     * @param page      页码（从 1 开始）
     * @param size      每页条数（1~100，非法值按 20 处理）
     * @param status    状态过滤（可空）
     * @param projectId 归属项目过滤（可空）
     * @return 分页列表
     */
    public PageResult<FloorPlanAnalysisListItemResponse> listAnalyses(long page, long size,
                                                                      String status, String projectId) {
        return listAnalyses(page, size, status, projectId, false);
    }

    /**
     * 分析历史列表：支持项目精确过滤或仅查询未归属记录，筛选在数据库分页前完成，
     * 保证总数与分页结果一致。
     *
     * @param page       页码（从 1 开始）
     * @param size       每页条数（1~100，非法值按 20 处理）
     * @param status     状态过滤（可空）
     * @param projectId  归属项目过滤（可空）
     * @param unassigned 是否只查询 project_id 为空的记录；为 true 时忽略 projectId
     * @return 分页列表
     */
    public PageResult<FloorPlanAnalysisListItemResponse> listAnalyses(long page, long size,
                                                                      String status, String projectId,
                                                                      boolean unassigned) {
        long safePage = Math.max(1, page);
        long safeSize = size < 1 ? 20 : Math.min(size, 100);

        QueryWrapper<FloorPlanAnalysis> wrapper = new QueryWrapper<>();
        if (StringUtils.hasText(status)) {
            wrapper.eq("status", status.trim());
        }
        if (unassigned) {
            wrapper.isNull("project_id");
        } else if (StringUtils.hasText(projectId)) {
            wrapper.eq("project_id", projectId.trim());
        }
        if (!SecurityOperatorContext.isPlatformStaff()) {
            wrapper.eq("created_by", SecurityOperatorContext.currentUsername());
        }
        wrapper.orderByDesc("created_at");

        Page<FloorPlanAnalysis> result = analysisMapper.selectPage(Page.of(safePage, safeSize), wrapper);
        return PageResult.of(result.getTotal(), safePage, safeSize, floorPlanResponses.toListItems(result.getRecords()));
    }

    /**
     * 项目下户型图分析批次列表（V14，GET /api/v1/projects/{projectId}/floor-plans）：
     * 校验项目可见性（复用 {@link ProjectService#getAccessibleProject}）后返回该项目下
     * 未软删的全部批次（created_at DESC），列表项结构与历史列表一致。
     *
     * @param projectId 项目 ID
     * @return 项目下分析批次列表
     */
    public List<FloorPlanAnalysisListItemResponse> listByProject(String projectId) {
        projectService.getAccessibleProject(projectId);
        List<FloorPlanAnalysis> records = analysisMapper.selectList(new QueryWrapper<FloorPlanAnalysis>()
            .eq("project_id", projectId.trim())
            .orderByDesc("created_at"));
        return floorPlanResponses.toListItems(records);
    }

    /**
     * 接口 2：查询分析状态与空间列表。
     *
     * <p>v3.0 §4.5 补充要求：analysis 表不做独立收割——若 JVM 崩溃，async_task 会被
     * AsyncTaskReaper 收割标 failed，而 analysis 行可能永远停在 analyzing。本方法在返回前
     * 以 task 状态为准同步校正 analysis 状态（task=failed → analysis=failed + error_message 透传）。</p>
     *
     * @param analysisId 分析批次 ID
     * @return 分析详情（含未软删空间列表，按 sort_order 升序）
     */
    public FloorPlanAnalysisResponse getAnalysis(String analysisId) {
        return getAnalysis(analysisId, null);
    }

    /**
     * 接口 2（V20 Revision 化）：默认装配 revision = working ?? active ?? latest；
     * 指定 analysisRevision 时校验其属于本分析（否则 404）。
     * 房间/家具只来自同一 Revision（Invariant 1/2：禁止跨 Revision 拼装）。
     *
     * @param analysisId       分析批次 ID
     * @param analysisRevision 指定 Revision 序号，可空
     * @return 分析详情
     */
    public FloorPlanAnalysisResponse getAnalysis(String analysisId, Integer analysisRevision) {
        return floorPlanResponses.getAnalysisInternal(analysisId, analysisRevision, true);
    }

    /**
     * 查询官网游客 CAD 分析详情；调用方须在进入本方法前完成匿名访问凭证校验。
     *
     * @param analysisId 分析批次 ID
     * @return 分析详情
     */
    public FloorPlanAnalysisResponse getPublicAnalysis(String analysisId) {
        return floorPlanResponses.getAnalysisInternal(analysisId, null, false);
    }

    /**
     * 查询官网游客 CAD 分析详情（V20，可指定 Revision；与受保护端走同一装配逻辑，保持回归）。
     *
     * @param analysisId       分析批次 ID
     * @param analysisRevision 指定 Revision 序号，可空
     * @return 分析详情
     */
    public FloorPlanAnalysisResponse getPublicAnalysis(String analysisId, Integer analysisRevision) {
        return floorPlanResponses.getAnalysisInternal(analysisId, analysisRevision, false);
    }

    /**
     * 接口 3（V20 Revision 化）：人工校正整体提交。
     *
     * <p>请求携带 analysisRevision + baseRoomRevision 时走 Revision-aware 编辑语义
     * （{@link #editRevisionRooms}）：只修改目标工作 Revision 的 Room 对象，
     * <b>不</b>改 active 指针、<b>不</b>置 analysis.status=confirmed（Invariant 6/9）。</p>
     *
     * <p>不携带时为 legacy 兼容包装（{@link FloorPlanRoomEdit#legacyConfirmRooms}）：仅
     * latest_analysis_revision=1 的分析允许（否则 400 REVISION_REQUIRED），内部绑定
     * Revision 1，保持旧可观察语义（整体替换 + status=confirmed + confirmed_rooms 快照 +
     * 审计），同事务隐式激活 Revision 1。</p>
     *
     * @param analysisId 分析批次 ID
     * @param request    校正后的空间列表 + 可选比例尺/Revision 版本
     * @return 校正后的分析详情
     */
    @Transactional
    public FloorPlanAnalysisResponse confirmRooms(String analysisId, FloorPlanConfirmRequest request) {
        return floorPlanRoomEdit.confirmRooms(analysisId, request);
    }

    /**
     * Revision-aware Room 编辑（V20，设计文档 V1.2.3 §18.7）。
     *
     * <p>流程（§8.4.6 锁顺序 + 乐观版本 + 幂等重放）：锁 analysis → 锁目标 revision →
     * 校验 revision 属于本分析且 == working_analysis_revision、状态 ∈ READY/EDITING/
     * READY_TO_ACTIVATE（否则 409 REVISION_NOT_EDITABLE）→ 幂等重放判定
     * （baseRoomRevision==room_submit_base 且请求哈希一致 → 返回当前状态）→
     * baseRoomRevision==room_revision（否则 409 VERSION_CONFLICT）→ 整体替换该 Revision
     * 房间（已有 ID 更新、缺席软删、无 ID 新增；CAD 几何房仍只允许改 label/roomType/
     * sortOrder）→ room_revision+1 → revision_status=EDITING → readiness 重算
     * （通过 → READY_TO_ACTIVATE）→ 记录 Room Diff（cad_analysis_feedback）。</p>
     *
     * @param analysisId 分析批次 ID
     * @param request    空间列表 + analysisRevision + baseRoomRevision
     * @return 校正后的分析详情（含新 roomRevision）
     */
    @Transactional
    public FloorPlanAnalysisResponse editRevisionRooms(String analysisId, FloorPlanConfirmRequest request) {
        return floorPlanRoomEdit.editRevisionRooms(analysisId, request);
    }

    /**
     * Revision-aware 家具编辑（V20，设计文档 V1.2.3 §18.6，PUT /{analysisId}/furniture）。
     *
     * <p>写保护/版本校验/幂等与 rooms 同构（furniture_submit_base/hash）。
     * 整体替换该 Revision 家具列表：已有 ID 仅可更新人工字段（category/semanticLabel/
     * roomId/position/rotationDeg/footprintPolygon/effective 尺寸/heightMm/sortOrder；自动快照
     * 字段不可变），未变更 → CONFIRMED、有变更 → MANUAL_EDITED；缺席 ID 软删（DELETE Diff）；
     * 无 ID 新增（source_kind=MANUAL、服务端发号、MANUAL_ADDED；可带 derivedFromIds 记
     * SPLIT/MERGE Diff）。<b>不</b>改 active 指针、<b>不</b>置 confirmed（Invariant 6/9）。</p>
     *
     * @param analysisId 分析批次 ID
     * @param request    家具列表 + analysisRevision + baseFurnitureRevision
     * @return {analysisRevision, furnitureRevision, furniture[]}
     */
    @Transactional
    public FloorPlanFurnitureEditResponse editRevisionFurniture(String analysisId,
                                                                FloorPlanFurnitureConfirmRequest request) {
        return floorPlanFurnitureEdit.editRevisionFurniture(analysisId, request);
    }

    /**
     * Scene 原子激活（V20，设计文档 V1.2.3 §8.5）：显式、整版、单事务。
     *
     * <p>步骤：①锁 analysis ②锁目标 revision ③校验 baseActive==active_analysis_revision
     * ④目标是 working 且 READY_TO_ACTIVATE 且无运行中解析任务 ⑤expected* 版本一致
     * （任一不符 409）⑥Scene Activation Validator（失败 409 ACTIVATION_VALIDATION_FAILED）
     * ⑦旧 ACTIVE → SUPERSEDED ⑧目标 → ACTIVE ⑨active 指针切换 ⑩working=NULL
     * ⑪analysis.status=confirmed + confirmed_rooms 快照（从目标 Revision 房间生成）
     * + preview/quality 投影同步 ⑫审计。任何失败整体回滚。</p>
     *
     * @param analysisId 分析批次 ID
     * @param revisionNo 目标 Revision 序号
     * @param request    激活请求（baseActive/expected 版本）
     * @return 激活后的分析详情
     */
    @Transactional
    public FloorPlanAnalysisResponse activateRevision(String analysisId, Integer revisionNo,
                                                      FloorPlanActivateRequest request) {
        return floorPlanRevisions.activateRevision(analysisId, revisionNo, request);
    }

    /**
     * 派生工作 Revision（V20，POST /{analysisId}/working-revision）：从 active（无 active 则
     * latest）复制已确认/未软删 Room+Furniture 对象（新行新对象 ID，家具以
     * matched_from_object_id 记录来源）+ 复制自动快照/预览/质量问题引用。
     * 已有工作 Revision 时 409 WORKING_REVISION_EXISTS。
     *
     * @param analysisId 分析批次 ID
     * @return {analysisId, analysisRevision, revisionStatus}
     */
    @Transactional
    public Map<String, Object> createWorkingRevision(String analysisId) {
        return floorPlanRevisions.createWorkingRevision(analysisId);
    }

    /**
     * Target Scene 切换（V20，设计文档 V1.2.3 §8.2，PUT /{analysisId}/target-scene）：
     * 不重新上传 DWG，从 cad_object_key 读取原文件重跑 Parser，产生新 Analysis Revision
     * （latest+1，PROCESSING，trigger=TARGET_SCENE_SWITCH，parent=base）；旧 Revision 不删不改。
     * 异步执行，HTTP 202。
     *
     * @param analysisId 分析批次 ID
     * @param request    {baseAnalysisRevision, targetId}
     * @return {analysisId, analysisRevision, taskId, status=PROCESSING}
     */
    @Transactional
    public Map<String, Object> switchTargetScene(String analysisId, FloorPlanTargetSceneRequest request) {
        return floorPlanRevisions.switchTargetScene(analysisId, request);
    }

    /**
     * 解析成功落库（V20 新写路径，由 {@link AsyncTaskProcessor} 调用）：
     * 房间/家具带 analysis_revision 落库 → 预览存 image_assets → Revision 快照一次性写入
     * 并冻结（READY）→ 工作指针指向本 Revision → analysis=awaiting_confirm。
     * 分析级 raw_result 列不再写入（Invariant 12）。
     *
     * @param analysisId   分析批次 ID
     * @param revisionNo   目标 Revision
     * @param cadResult    CAD 解析结果
     * @param previewBytes 规范预览 PNG 字节，可空
     * @param codeNameMode 历史代号模式标记（兼容保留）
     */
    @Transactional
    public void finalizeCadParseSuccess(String analysisId, Integer revisionNo, CadParseResult cadResult,
                                        byte[] previewBytes, boolean codeNameMode) {
        floorPlanRevisions.finalizeCadParseSuccess(analysisId, revisionNo, cadResult, previewBytes, codeNameMode);
    }

    /**
     * 视觉通道解析成功落库（V20 新写路径）：房间带 analysis_revision 落库 →
     * Revision 1 快照 READY（parser_version='vision'）→ analysis=awaiting_confirm。
     *
     * @param analysisId 分析批次 ID
     * @param revisionNo 目标 Revision
     * @param detected   视觉识别结果
     */
    @Transactional
    public void finalizeVisionParseSuccess(String analysisId, Integer revisionNo,
                                           FloorPlanDetectResult detected) {
        floorPlanRevisions.finalizeVisionParseSuccess(analysisId, revisionNo, detected);
    }

    /**
     * 解析失败落库（V20 新写路径）：Revision → FAILED（保存诊断，不产生对象）。
     *
     * <p>裁决 #11（FAILED Revision 不占工作指针）：若 working 指针正指向失败 Revision
     * （target-scene 重解析场景），则回退——父 Revision 仍处于可编辑状态
     * （READY/EDITING/READY_TO_ACTIVATE）则回退到父 Revision，否则置 null；
     * 同时分析状态回退（有 active → confirmed，否则 awaiting_confirm），
     * 保证旧工作版可继续编辑。首解析/重试失败（working 未指向失败 Revision）维持
     * analysis=failed（retry 语义不变）。</p>
     *
     * @param analysisId   分析批次 ID
     * @param revisionNo   目标 Revision
     * @param errorMessage 失败原因
     */
    @Transactional
    public void finalizeParseFailure(String analysisId, Integer revisionNo, String errorMessage) {
        floorPlanRevisions.finalizeParseFailure(analysisId, revisionNo, errorMessage);
    }

    /**
     * 接口 5：软删分析批次（@TableLogic 模式），级联软删其下空间明细与家具对象
     * （V20：全部 Revision 的对象一并级联；Scene Revision 头表无 deleted_at，保留留档）。
     *
     * @param analysisId 分析批次 ID
     */
    @Transactional
    public void deleteAnalysis(String analysisId) {
        floorPlanLifecycle.deleteAnalysis(analysisId);
    }

    /**
     * 批量软删户型图分析记录。
     *
     * <p>去重后逐条在独立事务中复用 {@link #deleteAnalysis}，保留原有归属校验、
     * 空间级联软删和审计语义；单条失败不会回滚已成功的其他记录。</p>
     *
     * @param analysisIds 待删除的分析批次 ID 列表
     * @return 删除结果（成功数 + 失败明细）
     */
    public FloorPlanBatchDeleteResponse batchDeleteAnalyses(List<String> analysisIds) {
        return floorPlanLifecycle.batchDeleteAnalyses(analysisIds);
    }

    /**
     * 失败重试（P1）：仅 failed 状态可重试。重置 analysis 状态为 pending 并清 errorMessage，
     * 软删上一轮可能残留的空间明细（避免识别中途失败后重复落明细），新建异步任务并触发
     * {@link AsyncTaskProcessor#processFloorPlanAnalysis}（与 {@link #analyze} 同模式）。
     *
     * <p>状态判定前先以 task 状态同步校正（{@link FloorPlanTaskDispatch#syncStatusFromTask}）：JVM 崩溃导致
     * analysis 停在 analyzing 而 task 已被收割为 failed 的场景也可重试。</p>
     *
     * @param analysisId 分析批次 ID
     * @return 新任务 taskId
     */
    @Transactional
    public Map<String, String> retry(String analysisId) {
        return floorPlanLifecycle.retry(analysisId);
    }

    /**
     * 官网匿名分析落库（v3.0 §4.6 策略 B）：同步识别完成后由
     * {@link PublicAiMatchService#analyze} 调用，将识别结果作为数据资产沉淀。
     *
     * <p>落图（image_type=floor_plan，匿名上传 uploadedBy=null）→ 建 analysis
     * （source=public、created_by=null、同步识别已完成故状态直接 awaiting_confirm、
     * raw_result 留档 AI 原始结果、confirmed_rooms 为空）→ 空间明细落 floor_plan_room
     * （尺寸标注解析成功 dimension_source=ocr_text/high，否则 source 留空、confidence=low；
     * 官网同步链路不做 AI 估算，避免拖慢响应）。</p>
     *
     * @param imageBytes       户型原图字节
     * @param originalFilename 原始文件名（取扩展名）
     * @param detected         AI 空间识别结果
     * @return analysisId
     */
    @Transactional
    public String savePublicAnalysis(byte[] imageBytes, String originalFilename,
                                     FloorPlanDetectResult detected) {
        return floorPlanUpload.savePublicAnalysis(imageBytes, originalFilename, detected);
    }

    /**
     * 尺寸三级提取并落空间明细（由 {@link AsyncTaskProcessor#processFloorPlanAnalysis} 调用，
     * v3.0 §4.4「尺寸三级优先级在 FloorPlanService 内实现」）：
     *
     * <ol>
     *   <li>图上尺寸标注 OCR：dimensionText 经 {@link Dimensions} 解析，source=ocr_text / high；</li>
     *   <li>比例尺换算 scale_calc（P1）：scaleText 经
     *       {@link Dimensions#parseScaleConversion} 解析出可靠 像素↔毫米 关系时，
     *       结合原图像素宽/高（image_assets.width/height）与空间 bbox 归一化尺寸推算，
     *       source=scale_calc / mid；解析不出可靠关系（如仅有 "1:100"）直接跳过；</li>
     *   <li>AI 估算：无标注无可用比例尺时按常见户型经验轻量估算，source=ai_estimate / low；
     *       估算也失败则尺寸留空、confidence=low，由人工校正兜底。</li>
     * </ol>
     *
     * @param analysisId 分析批次 ID
     * @param detected   AI 空间识别结果
     */
    public void buildRooms(String analysisId, FloorPlanDetectResult detected) {
        floorPlanGeometry.buildRooms(analysisId, detected);
    }

    /**
     * 尺寸三级提取并落空间明细（V20 Revision 化重载）：明细带 analysis_revision 落库，
     * confirmation_status=AUTO（待人工确认）。
     *
     * @param analysisId       分析批次 ID
     * @param analysisRevision 目标 Scene Revision
     * @param detected         AI 空间识别结果
     */
    public void buildRooms(String analysisId, Integer analysisRevision, FloorPlanDetectResult detected) {
        floorPlanGeometry.buildRooms(analysisId, analysisRevision, detected);
    }

    /**
     * CAD 解析结果落空间明细（CAD 户型导入 P3，由
     * {@link AsyncTaskProcessor#processFloorPlanAnalysis} 调用）：
     *
     * <ul>
     *   <li>rooms：label/roomType（CAD 服务已给字典码，越界兜底 OTHER）/polygon（毫米坐标
     *       原样落库）/bbox（由 polygon 外包络按 drawingBounds 归一化 [0,1] 派生，兼容现有编辑器）
     *       /centroid（优先使用保证位于多边形内部的 labelPoint）/widthMm/depthMm/areaM2，dimension_source=cad_geometry，
     *       confidence 取 CAD 服务分级，geometry_source=cad_geometry；</li>
     *   <li>unnamedRegions：落 roomType=OTHER、label="未命名空间 N"、confidence=low，
     *       尺寸和面积均取 CAD 几何值，引导确认页人工命名；</li>
     *   <li>qualityIssues 不落明细，随 CadParseResult 整体存 floor_plan_analysis.raw_result 备查。</li>
     * </ul>
     *
     * @param analysisId 分析批次 ID
     * @param cadResult  CAD 解析服务输出（success=true 才进入本方法）
     */
    public void buildCadRooms(String analysisId, CadParseResult cadResult) {
        floorPlanGeometry.buildCadRooms(analysisId, cadResult);
    }

    /**
     * CAD 解析结果落空间明细（重载，CAD 户型导入增强·双文件通道）。
     *
     * <p>历史参数 codeNameMode 为兼容已入队任务保留，但不再丢弃 CAD 已识别出的房间名称和类型；
     * 双文件模式与单 CAD 模式均以 CAD 语义为初始值，用户可在确认页校正。</p>
     *
     * @param analysisId   分析批次 ID
     * @param cadResult    CAD 解析服务输出（success=true 才进入本方法）
     * @param codeNameMode 历史代号模式标记（兼容保留，当前不改变落库语义）
     */
    public void buildCadRooms(String analysisId, CadParseResult cadResult, boolean codeNameMode) {
        floorPlanGeometry.buildCadRooms(analysisId, cadResult, codeNameMode);
    }

    /**
     * CAD 解析结果落空间明细（V20 Revision 化）：明细带 analysis_revision 落库，
     * confirmation_status=AUTO；返回 Parser 侧 roomId → 落库 room_id 映射
     * （供家具归属解析；Parser 未输出 roomId 的房间不在映射中）。
     *
     * @param analysisId       分析批次 ID
     * @param analysisRevision 目标 Scene Revision
     * @param cadResult        CAD 解析服务输出
     * @param codeNameMode     历史代号模式标记（兼容保留）
     * @return Parser roomId → DB roomId 映射
     */
    public Map<String, String> buildCadRooms(String analysisId, Integer analysisRevision,
                                             CadParseResult cadResult, boolean codeNameMode) {
        return floorPlanGeometry.buildCadRooms(analysisId, analysisRevision, cadResult, codeNameMode);
    }

    /**
     * CAD 家具候选落库（V20，P0-B）：每件 Parser 家具候选落一行 floor_plan_furniture
     * （analysis_revision 双条件），confirmation_status=AUTO（待人工逐件确认）。
     * 家具归属房间按 Parser roomId → DB room_id 映射解析，无法解析（跨房间/开放空间/
     * 目标区域外）置 null 并提示人工确认（§18.8）。UNKNOWN 类别不丢失。
     *
     * @param analysisId       分析批次 ID
     * @param analysisRevision 目标 Scene Revision
     * @param cadResult        CAD 解析服务输出
     * @param parserRoomIdMap  Parser roomId → DB roomId 映射
     */
    public void buildCadFurniture(String analysisId, Integer analysisRevision, CadParseResult cadResult,
                                  Map<String, String> parserRoomIdMap) {
        floorPlanGeometry.buildCadFurniture(analysisId, analysisRevision, cadResult, parserRoomIdMap);
    }

    /**
     * 存储 CAD 解析器生成的规范 PNG 预览，并关联到分析批次。
     * 预览与 {@link CadParseResult#getDrawingBounds()} 共用 CAD 坐标范围，仅用于展示，
     * 不替代用户上传的原始文件。
     *
     * @param analysisId  分析批次 ID
     * @param previewBytes PNG 字节；为空时跳过（解析器可在渲染失败时仍返回几何结果）
     * @param preview     预览元数据（宽、高、坐标范围）
     */
    @Transactional
    public void storeCadPreview(String analysisId, byte[] previewBytes, CadParseResult.Preview preview) {
        floorPlanStorage.storeCadPreview(analysisId, previewBytes, preview);
    }

    /**
     * 计算面积（平方米，两位小数）；尺寸缺失或非正数返回 null。
     *
     * @param widthMm 开间 mm
     * @param depthMm 进深 mm
     * @return 面积（㎡）
     */
    public static BigDecimal computeAreaM2(Integer widthMm, Integer depthMm) {
        return FloorPlanGeometry.computeAreaM2(widthMm, depthMm);
    }
}
