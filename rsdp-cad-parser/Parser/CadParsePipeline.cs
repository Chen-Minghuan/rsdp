using NetTopologySuite;
using NetTopologySuite.Geometries;
using RsdpCadParser.Domain;

namespace RsdpCadParser.Parser;

/// <summary>
/// 解析流水线编排：载入 → 单位判定 → XREF 检测 → 实体抽取 + INSERT 块递归展开 →
/// 子图聚类（混排计数）→ 标签定位目标副本（含候选清单）→ HATCH 墙体提取 → 空间多边形化 →
/// 语义对齐 → 标签关联 → DIMENSION 交叉验证 → INSERT 家具识别 → 能力/状态装配 → CadParseResult。
///
/// P0 契约：parseStatus（success=false 当且仅当 FAILED）、capabilities、unitResolution、
/// targetScene / targetSceneCandidates、furniture[]、unsupportedEntitySummary、资源守卫。
/// </summary>
public static partial class CadParsePipeline
{
    public class DetailedResult
    {
        public required CadParseResult Result { get; set; }
        public List<AreaAnnotation> AreaAnnotations { get; set; } = new();
        public List<string> Diagnostics { get; set; } = new();
    }

    public static CadParseResult Parse(byte[] bytes, string? fileName, ParserOptions? options = null,
        string? targetId = null, CancellationToken ct = default)
        => ParseDetailed(bytes, fileName, options, targetId, ct).Result;

    public static DetailedResult ParseDetailed(byte[] bytes, string? fileName, ParserOptions? options = null,
        string? targetId = null, CancellationToken ct = default)
    {
        var opt = options ?? new ParserOptions();
        var issues = new List<QualityIssue>();
        var diag = new List<string>();
        var result = new CadParseResult
        {
            QualityIssues = issues,
            SceneVersion = ParserInfo.SceneVersion,
            ParserVersion = ParserInfo.ParserVersion
        };
        var annotations = new List<AreaAnnotation>();
        var unsupported = new Dictionary<string, int>();

        // Stage ⑦ Scene Assembly 输入：输入指纹 + 空间分析墙体/尺寸产出（早期失败路径为 null）
        var inputHash = Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(bytes)).ToLowerInvariant();
        WallExtractor.WallExtractionResult? sceneWalls = null;
        List<FlatEntity>? sceneDims = null;

        // 统一收口：所有返回路径都经 Scene Assembly 装配 parsedScene（纯新增字段，不动顶层语义）
        DetailedResult Finish(CadParseResult r)
        {
            r.ParsedScene = SceneAssembly.CadSceneAssembler.Assemble(r, sceneWalls, sceneDims, inputHash, opt);
            return new DetailedResult { Result = r, AreaAnnotations = annotations, Diagnostics = diag };
        }

        // 资源守卫：解析超时（与调用方取消令牌联动）
        using var timeoutCts = opt.MaxParseTimeSeconds > 0
            ? CancellationTokenSource.CreateLinkedTokenSource(ct)
            : null;
        if (timeoutCts != null)
        {
            timeoutCts.CancelAfter(TimeSpan.FromSeconds(opt.MaxParseTimeSeconds));
            ct = timeoutCts.Token;
        }

        try
        {
            // ① 载入与单位规范化（UnitResolver：归一化毫米 ≠ 已确认物理毫米）
            ct.ThrowIfCancellationRequested();
            var doc = CadDocumentLoader.Load(bytes, fileName);
            double scale = CadDocumentLoader.ScaleToMm(doc);
            result.UnitResolution = UnitResolver.Resolve(doc, scale);
            diag.Add($"DWG/DXF 版本={doc.Header.VersionString}，INSUNITS={doc.Header.InsUnits}，毫米系数={scale}");
            if (result.UnitResolution.ScaleAssumed)
                issues.Add(new QualityIssue { Level = "warn", Code = "UNIT_ASSUMED", Message = "文件无单位标记（INSUNITS=Unitless），按毫米处理，单位待确认" });

            // ①b XREF 检测（P0 仅检测，不解析外部文件）
            issues.AddRange(XrefDetector.Detect(doc));

            // ② 实体抽取（不支持类型计入 unsupportedEntitySummary）+ INSERT 块递归展开
            ct.ThrowIfCancellationRequested();
            var ext = EntityExtractor.ExtractDetailed(doc.ModelSpace.Entities, scale, ct, diag);
            foreach (var kv in ext.Unsupported) unsupported[kv.Key] = unsupported.GetValueOrDefault(kv.Key) + kv.Value;
            var blocks = BlockResolver.Resolve(doc, scale, opt, ct, diag, unsupported);
            issues.AddRange(blocks.Issues);
            // 房间/墙体/标签/标注算法（P1/P2 调参基线）继续只消费模型空间直接实体——
            // 块展开几何仅用于家具识别与规范预览，避免改变已调参的空间多边形化行为（P1 门窗对象化时再接入）。
            // 例外：全部几何都在块内（无直接实体）时回退使用展开实体做空间分析，优于直接判 FAILED。
            var allEntities = ext.Entities.Concat(blocks.ExpandedEntities).ToList();
            var entities = ext.Entities.Count > 0 ? ext.Entities : allEntities;
            diag.Add($"模型空间实体：直接 {entities.Count} 个（另块展开 {blocks.ExpandedEntities.Count} 个供家具/预览）");
            if (allEntities.Count == 0)
            {
                result.Success = false;
                result.ParseStatus = "FAILED";
                result.ErrorCode = "NO_GEOMETRY";
                result.ErrorMessage = "文件中没有任何可恢复的实体数据";
                return Finish(result);
            }
            if (allEntities.Count > opt.MaxTotalPrimitives)
                issues.Add(new QualityIssue
                {
                    Level = "warn",
                    Code = "ENTITY_LIMIT",
                    Message = $"图元总数 {allEntities.Count} 超过上限 {opt.MaxTotalPrimitives}，结果可能不完整"
                });

            // ②b 平面性检查：Z 范围超容差 → warn，不静默压平
            if (ext.MinZ != double.MaxValue && ext.MaxZ - ext.MinZ > opt.PlanarityToleranceMm)
                issues.Add(new QualityIssue
                {
                    Level = "warn",
                    Code = "NON_PLANAR_GEOMETRY",
                    Message = $"模型空间 Z 范围 {ext.MinZ:F0}~{ext.MaxZ:F0}mm 超过容差 {opt.PlanarityToleranceMm}mm，存在多高程/三维信息，已按 XY 投影处理"
                });

            // ③ 子图聚类拆分（实体密度聚类用于混排计数与兜底；目标选择走标签定位）
            ct.ThrowIfCancellationRequested();
            var clusters = SubDrawingClusterer.Split(entities, opt);
            foreach (var c in clusters)
                diag.Add($"子图 #{c.Index}：实体 {c.Entities.Count}，跨度 {c.SpanXm / 1000:F1}m×{c.SpanYm / 1000:F1}m，房间标签命中 {c.LabelHits}");
            if (clusters.Count > 1)
                issues.Add(new QualityIssue
                {
                    Level = "warn",
                    Code = "SUB_DRAWINGS_SKIPPED",
                    Message = $"检测到 {clusters.Count} 个子图混排，已按房间标签定位目标户型，跳过 {clusters.Count - 1} 个非目标子图"
                });

            annotations = AnnotationExtractor.DistinctAreas(AnnotationExtractor.ExtractAreaAnnotations(entities));
            diag.Add($"面积标注（去重后）：{annotations.Count} 处 → [{string.Join(", ", annotations.Select(a => a.AreaM2.ToString("F2")))}]");

            // ③b 标签定位目标户型副本 → 目标场景 + 候选清单
            // 房间名常位于 INSERT 中；可见性过滤后才可用于定位目标方案。
            // 只合并块中文字，避免家具细线改变无标签图纸的实体聚类兜底。
            var selectionEntities = entities.Concat(blocks.ExpandedEntities.Where(e => e.Kind == FlatKind.Text)).ToList();
            var selection = TargetSelector.SelectDetailed(selectionEntities, annotations, opt, diag);
            var selectionSource = "AUTO";
            var target = selection.Best;
            if (!string.IsNullOrWhiteSpace(targetId))
            {
                var manual = selection.Candidates.FirstOrDefault(c => CandidateId(c) == targetId);
                if (manual == null)
                {
                    result.Success = false;
                    result.ParseStatus = "FAILED";
                    result.ErrorCode = "TARGET_NOT_FOUND";
                    result.ErrorMessage = $"指定的 targetId「{targetId}」不在本次解析的 {selection.Candidates.Count} 个目标场景候选中";
                    return Finish(result);
                }
                target = manual;
                selectionSource = "MANUAL";
                diag.Add($"手动指定目标场景 {targetId}");
            }
            var targetEntities = entities.Where(e => e.BBox.Intersects(target.Region)).ToList();
            diag.Add($"目标区域内实体：{targetEntities.Count} 个");
            if (!target.FromLabels)
                issues.Add(new QualityIssue { Level = "warn", Code = "NO_ROOM_LABELS", Message = "全图未命中房间名标签，已取最大实体簇作为目标" });

            // targetScene / targetSceneCandidates 输出装配
            result.TargetScene = new TargetSceneDto
            {
                TargetId = CandidateId(target),
                SourceSpace = "MODEL_SPACE",
                Bounds = ToBounds(target.Region),
                SelectionSource = selectionSource,
                SelectionConfidence = target.FromLabels ? (target.AnnotationCount > 0 ? "high" : "mid") : "low",
                Reasons = target.Reasons
            };
            result.TargetSceneCandidates = selection.Candidates.Select((c, i) => new TargetSceneCandidateDto
            {
                TargetId = CandidateId(c),
                SourceSpace = "MODEL_SPACE",
                Bounds = ToBounds(c.Region),
                Score = c.Score,
                Reasons = c.Reasons,
                Recommended = i == 0
            }).ToList();

            result.DrawingBounds = ToBounds(target.Region); // 兜底值：无房间产出时使用（见 ⑦ 末尾的几何外包络逻辑）

            // ④~⑥ 空间分析：语义标注配对（两条路径共用）→ 主路径（模型空间直接实体）→
            // 无产出时按块角色回退块展开建筑几何（P1 Scene-aware Block Fallback）
            ct.ThrowIfCancellationRequested();
            var semanticAnns = AnnotationExtractor.PairWithNames(annotations, entities, opt.RoomLabelPattern);
            foreach (var sa in semanticAnns)
                diag.Add($"语义标注：「{sa.Name}」{sa.AreaM2:F2}㎡{(sa.IsComposite ? "（合并空间）" : "")}");
            var labelRe = new System.Text.RegularExpressions.Regex(opt.RoomLabelPattern);

            var analysis = AnalyzeSpaces(targetEntities, opt, semanticAnns, labelRe, "", issues, diag);
            // 回退触发：主路径无任何"可输出"空间（含被 MinRoomAreaM2 面积下限过滤掉的碎片）——
            // 不能只看 Spaces.Count，否则碎片区会挡住回退（深化图直接实体常只剩杂线围出的小碎片）
            var visibleLabels = selectionEntities.Where(e => e.Kind == FlatKind.Text && e.Text != null
                    && e.TextPos != null && target.Region.Contains(e.TextPos) && labelRe.IsMatch(e.Text))
                .Select(e => e.Text!).Distinct().ToHashSet();
            bool HasOutput(SpaceAnalysis a)
            {
                var output = a.Spaces.Where(sp =>
                {
                    double area = sp.Polygon.Area / 1e6;
                    return area >= opt.MinRoomAreaM2 && area <= opt.MaxRoomAreaM2;
                }).ToList();
                // 多个可见房间名却只有无标签小碎片时，不能让碎片挡住块几何/栅格回退。
                if (output.Count == 0) return false;
                var assignedLabels = output.SelectMany(sp =>
                    (sp.Label == null ? Array.Empty<string>() : new[] { sp.Label })
                    .Concat(sp.MemberLabels)).Distinct().Count();
                return visibleLabels.Count < 3 || (assignedLabels > 0
                    && (visibleLabels.Count < 6 || assignedLabels >= Math.Ceiling(visibleLabels.Count * 0.6)));
            }
            SpaceAnalysis? fbAnalysis = null;
            List<FlatEntity>? fbEntities = null;
            ParserOptions? fbOpt = null;
            if (!HasOutput(analysis) && opt.BlockGeometryFallbackEnabled && blocks.ExpandedEntities.Count > 0)
            {
                ct.ThrowIfCancellationRequested();
                fbOpt = opt.CloneForBlockFallback();
                fbEntities = targetEntities
                    .Concat(BuildArchitectureFallbackEntities(blocks.Roots, target.Region, opt, diag))
                    .ToList();
                if (fbEntities.Count > 0)
                {
                    var fb = AnalyzeSpaces(fbEntities, fbOpt, semanticAnns, labelRe, "【块展开回退】", issues, diag);
                    if (fb.Spaces.Count > 0 && HasOutput(fb))
                    {
                        analysis = fb;
                        issues.Add(new QualityIssue
                        {
                            Level = "warn",
                            Code = "ROOMS_FROM_BLOCK_FALLBACK",
                            Message = "模型空间直接实体未围合出空间，已回退用块展开建筑几何分析（墙体/面积需人工复核）"
                        });
                    }
                    else
                    {
                        diag.Add("块展开回退仍无空间产出");
                        fbAnalysis = fb; // 留作栅格重建的墙线/文字来源
                    }
                }
            }

            // ④c P1-E 栅格空间重建（最终回退）：深化图断线墙体矢量补缝不可靠时，
            // 位图膨胀封洞 → 泛洪分房 → 轮廓矢量化。文字/标签沿用回退路径集合
            if (!HasOutput(analysis) && opt.RasterRebuildEnabled)
            {
                ct.ThrowIfCancellationRequested();
                // 栅格墙线来源：直接实体 ∪ 块展开宽集（含 0 层/淡显层建筑线）。
                // 注意实体收集不能再用 target.Region 裁剪：标签区域常偏出建筑主体
                // （601 实测 12m 标签区只盖住公寓一半），按 2× TargetRegionMarginMm 外扩收集
                var rasterFilterRegion = target.Region.Copy();
                rasterFilterRegion.ExpandBy(opt.TargetRegionMarginMm * 2);
                var rasterEntities = ext.Entities.Where(e => e.BBox.Intersects(rasterFilterRegion))
                    .Concat(BuildArchitectureFallbackEntities(blocks.Roots, rasterFilterRegion, opt, diag, relaxedForRaster: true))
                    .ToList();
                var raster = TryRasterRebuild(
                    fbEntities ?? targetEntities, fbOpt ?? opt,
                    fbAnalysis ?? analysis, target.Region, opt, labelRe, diag,
                    rasterEntities.Count > 0 ? rasterEntities : null, allEntities);
                if (raster != null)
                {
                    analysis = raster;
                    issues.Add(new QualityIssue
                    {
                        Level = "warn",
                        Code = "ROOMS_FROM_RASTER_REBUILD",
                        Message = "墙体断线过多，已用栅格形态学估计空间；轮廓与面积需逐房间复核"
                    });
                    if (raster.LabelPartitioned)
                        issues.Add(new QualityIssue
                        {
                            Level = "warn",
                            Code = "ROOMS_FROM_LABEL_PARTITION",
                            Message = "部分连通区域依据可见房间名位置临时分区；分界线为估计线，需按参考图逐房间校正"
                        });
                    if (raster.LabelSnapped)
                        issues.Add(new QualityIssue
                        {
                            Level = "warn",
                            Code = "ROOM_LABEL_SNAPPED",
                            Message = "个别房间名位于封口墙带内，已就近指派给无名区域；名称需人工复核"
                        });
                }
            }
            if (analysis.LocalLabelRecovered > 0)
                issues.Add(new QualityIssue
                {
                    Level = "warn",
                    Code = "ROOM_LABELS_LOCALLY_RECOVERED",
                    Message = $"有 {analysis.LocalLabelRecovered} 个房间使用局部墙体/门洞尺寸链恢复轮廓，面积与分界仍需人工复核"
                });
            var walls = analysis.Walls;
            var texts = analysis.Texts;
            var dims = analysis.Dims;
            var spaces = analysis.Spaces;
            // 采用路径确定后，并入该路径的墙体内侧面吸附质量门（废弃路径的提示已随候选对象丢弃）
            issues.AddRange(analysis.SnapIssues);
            sceneWalls = walls;
            sceneDims = dims;
            var resolvedLabels = spaces.SelectMany(sp =>
                (sp.Label == null ? Array.Empty<string>() : new[] { sp.Label })
                .Concat(sp.MemberLabels)).ToHashSet();
            var missingLabels = visibleLabels.Except(resolvedLabels).OrderBy(name => name).ToList();
            if (missingLabels.Count > 0)
                issues.Add(new QualityIssue
                {
                    Level = "warn",
                    Code = "ROOM_LABELS_WITHOUT_GEOMETRY",
                    Message = $"可见房间名尚有 {missingLabels.Count} 个无对应空间：{string.Join("、", missingLabels)}；需在校对页补画或调整边界"
                });

            // 堆叠标签降级（P1）：同一点位堆叠多枚房间名（深化图标签块常见）不参与房间指派，
            // 降级为未命名空间的候选名清单，避免一个房间继承整户标签
            if (analysis.StackedGroups.Count > 0)
            {
                var names = analysis.StackedGroups.SelectMany(g => g.Names).Distinct().ToList();
                issues.Add(new QualityIssue
                {
                    Level = "warn",
                    Code = "LABELS_STACKED",
                    Message = $"检测到 {analysis.StackedGroups.Count} 处房间名标签堆叠（{names.Count} 个标签无法定位：{string.Join("、", names.Take(10))}），相关空间以未命名输出，请人工命名"
                });
                diag.Add($"堆叠标签 {analysis.StackedGroups.Count} 处，{names.Count} 个标签降级为候选名");
            }

            // ⑦ 尺寸交叉验证 + 输出装配
            ct.ThrowIfCancellationRequested();
            var outputEnvelope = new Envelope(); // 产出空间（房间+未命名）多边形并集外包络
            // DTO 与原始 NTS 多边形（含内环/孔洞）的并行索引：家具归属判定必须用带孔几何，
            // DTO 只保留外环（前端契约），直接回转会丢失孔洞导致墙条/框形空间误判包含
            var spaceGeomIndex = new List<(object Dto, Polygon Geom)>();
            foreach (var s in spaces.OrderByDescending(x => x.Polygon.Area))
            {
                double areaM2 = Math.Round(s.Polygon.Area / 1e6, 2);
                if (areaM2 < opt.MinRoomAreaM2 || areaM2 > opt.MaxRoomAreaM2) continue;
                outputEnvelope.ExpandToInclude(s.Polygon.EnvelopeInternal);
                var bb = s.Polygon.EnvelopeInternal;
                double dx = bb.MaxX - bb.MinX, dy = bb.MaxY - bb.MinY;
                double widthMm = Math.Round(Math.Max(dx, dy), 0), depthMm = Math.Round(Math.Min(dx, dy), 0);

                if (s.Label == null)
                {
                    // 无标签空间 → 待命名清单（带相邻标签 hint）
                    var unnamedDto = new UnnamedRegionDto
                    {
                        Polygon = ToPolygon(s.Polygon),
                        BBox = ToBounds(bb),
                        WidthMm = widthMm,
                        DepthMm = depthMm,
                        AreaM2 = areaM2,
                        LabelPoint = ToPoint(s.Polygon.InteriorPoint.Coordinate),
                        Hint = StackedCandidateHint(s, analysis.StackedGroups)
                               ?? RoomLabelMatcher.NearestLabelHint(s, analysis.AssignTexts, labelRe)
                    };
                    result.UnnamedRegions.Add(unnamedDto);
                    spaceGeomIndex.Add((unnamedDto, s.Polygon));
                    continue;
                }

                // 交叉验证：DIMENSION 实测 + 铺贴面积标注
                var checks = new List<(string Annotated, bool Consistent)>();
                var dimCheck = DimensionExtractor.CheckDimensions(
                    s.Polygon, widthMm, depthMm, dims, opt, issues, s.Label);
                if (dimCheck != null) checks.Add(dimCheck.Value);
                if (s.Annotation != null)
                {
                    double geom = s.Annotation.IsComposite && s.GroupAreaM2.HasValue ? s.GroupAreaM2.Value : areaM2;
                    double err = Math.Abs(geom - s.Annotation.AreaM2) / s.Annotation.AreaM2;
                    checks.Add(($"面积: {s.Annotation.AreaM2:F2}㎡", err <= 0.03));
                    if (err > 0.03 && !s.Annotation.IsComposite)
                        issues.Add(new QualityIssue
                        {
                            Level = "warn",
                            Code = "DIM_MISMATCH",
                            Message = $"{s.Label}：几何 {geom:F2}㎡ 与铺贴标注 {s.Annotation.AreaM2:F2}㎡ 偏差 {err:P1}（几何值为准）"
                        });
                }

                var roomDto = new RoomDto
                {
                    Label = s.Label,
                    RoomType = RoomLabelMatcher.MapRoomType(s.Label),
                    MemberLabels = s.MemberLabels.Count > 0 ? s.MemberLabels : null,
                    SpaceGroup = s.SpaceGroup,
                    Polygon = ToPolygon(s.Polygon),
                    BBox = ToBounds(bb),
                    WidthMm = widthMm,
                    DepthMm = depthMm,
                    AreaM2 = areaM2,
                    LabelPoint = ToPoint(s.Polygon.InteriorPoint.Coordinate),
                    DimensionSource = "cad_geometry",
                    DimensionCheck = checks.Count > 0
                        ? new DimensionCheckDto
                        {
                            Annotated = string.Join("；", checks.Select(c => c.Annotated)),
                            Consistent = checks.All(c => c.Consistent)
                        }
                        : null,
                    Confidence = analysis.RasterRebuilt ? "low"
                        : checks.Count > 0 && checks.All(c => c.Consistent) ? "high" : "mid"
                };
                result.Rooms.Add(roomDto);
                spaceGeomIndex.Add((roomDto, s.Polygon));
            }
            diag.Add($"输出：命名房间 {result.Rooms.Count}，未命名空间 {result.UnnamedRegions.Count}");

            // 房间稳定 ID：按 labelPoint 排序确定性编号（ROOM-001…），家具 roomId 引用之；
            // 未命名空间续编同一序列（P1：未命名空间也参与家具归属）
            RoomIdAssigner.Assign(result.Rooms, result.UnnamedRegions);

            var furniturePreviewPrimitives = new List<FlatEntity>();
            // ⑦b INSERT 家具识别（P0-B Parser 侧）
            ct.ThrowIfCancellationRequested();
            string? DtoId(object d) => d switch
            {
                RoomDto r => r.RoomId,
                UnnamedRegionDto u => u.RoomId,
                _ => null
            };
            var roomGeoms = spaceGeomIndex
                .Select(x => (Id: DtoId(x.Dto), x.Geom))
                .Where(x => x.Id != null)
                .Select(x => (x.Id!, x.Geom))
                .ToList();
            try
            {
                var furnResult = FurnitureDetector.DetectDetailed(blocks.Roots, roomGeoms, target.Region, diag, opt);
                result.Furniture = furnResult.Items;
                furniturePreviewPrimitives = furnResult.PreviewPrimitives;

                // P1-C isolation 视图（请求方开启 EmitIsolationImages 时）：每个视觉语义分组
                // 渲染一张白底线稿小图（块局部坐标，旋转已归一化），供后端视觉模型识别语义
                if (opt.EmitIsolationImages && furnResult.VisionGroupLocalPrims.Count > 0)
                {
                    var images = new Dictionary<string, string>();
                    foreach (var kv in furnResult.VisionGroupLocalPrims)
                    {
                        ct.ThrowIfCancellationRequested();
                        try
                        {
                            var bb = new Envelope();
                            foreach (var p in kv.Value)
                                if (!p.BBox.IsNull) bb.ExpandToInclude(p.BBox);
                            if (bb.IsNull) continue;
                            double margin = Math.Max(bb.MaxX - bb.MinX, bb.MaxY - bb.MinY) * 0.1 + 50;
                            bb.ExpandBy(margin);
                            var iso = CadPreviewRenderer.Render(kv.Value, ToBounds(bb), opt.IsolationImageMaxSide);
                            if (iso.PngBase64 != null) images[kv.Key] = iso.PngBase64;
                        }
                        catch (OperationCanceledException) { throw; }
                        catch (Exception isoEx) { diag.Add($"isolation 渲染失败（{kv.Key}）：{isoEx.Message}"); }
                    }
                    if (images.Count > 0)
                    {
                        result.IsolationImages = images;
                        diag.Add($"isolation 视图：{images.Count} 个视觉语义分组");
                    }
                }
            }
            catch (Exception furnEx)
            {
                issues.Add(new QualityIssue
                {
                    Level = "warn",
                    Code = "FURNITURE_DETECTION_FAILED",
                    Message = $"家具识别异常（不影响房间结果）：{furnEx.Message}"
                });
                diag.Add("家具识别异常：" + furnEx);
                result.Furniture = new List<FurnitureDto>();
            }

            // drawingBounds = 产出空间多边形并集外包络 + OutputBoundsMarginMm 边距
            // （前端以此为图片叠加归一化基准，必须与公寓本体范围对齐，而非标签区域边距）；
            // 无产出空间时回退 target.Region（上面已设兜底值）。
            if (!outputEnvelope.IsNull)
            {
                outputEnvelope.ExpandBy(opt.OutputBoundsMarginMm);
                result.DrawingBounds = ToBounds(outputEnvelope);
                diag.Add($"drawingBounds（几何外包络+{opt.OutputBoundsMarginMm}mm）：({outputEnvelope.MinX:F0},{outputEnvelope.MinY:F0})~({outputEnvelope.MaxX:F0},{outputEnvelope.MaxY:F0})");
            }
            else
            {
                // 无产出空间：目标标签区域可能偏离家具主体（标签堆叠/残缺时常见），
                // 扩展到覆盖全部家具候选包围盒，保证规范预览与 context 裁剪能覆盖家具
                if (result.Furniture != null)
                {
                    var furnitureExtent = new Envelope();
                    foreach (var f in result.Furniture)
                    {
                        if (f.FootprintPolygon == null) continue;
                        foreach (var p in f.FootprintPolygon)
                            furnitureExtent.ExpandToInclude(p[0], p[1]);
                    }
                    if (!furnitureExtent.IsNull)
                    {
                        var expanded = ToEnvelope(result.DrawingBounds!);
                        expanded.ExpandToInclude(furnitureExtent);
                        if (!expanded.Equals(ToEnvelope(result.DrawingBounds!)))
                        {
                            result.DrawingBounds = ToBounds(expanded);
                            diag.Add("drawingBounds 扩展覆盖家具包围盒（标签区域未覆盖全部家具）");
                        }
                    }
                }
                issues.Add(new QualityIssue { Level = "warn", Code = "BOUNDS_FALLBACK", Message = "无产出空间，drawingBounds 回退为目标标签区域（已扩展覆盖家具范围）" });
            }

            // 单候选以房间范围起算，多候选以所有候选的并集起算，再纳入附近线稿。
            var previewBounds = result.DrawingBounds!;
            if (selection.Candidates.Count > 1)
            {
                var union = new Envelope();
                foreach (var c in selection.Candidates) union.ExpandToInclude(c.Region);
                union.ExpandBy(opt.OutputBoundsMarginMm);
                previewBounds = ToBounds(union);
            }
            try
            {
                ct.ThrowIfCancellationRequested();
                var previewEntities = CanonicalPreviewSelector.Select(ext.Entities, blocks.Roots, opt);
                previewEntities = previewEntities.Concat(furniturePreviewPrimitives).Distinct().ToList();
                previewBounds = ExpandPreviewBounds(previewBounds, previewEntities.Select(e => e.BBox));
                result.Preview = CadPreviewRenderer.Render(previewEntities, previewBounds, inputHash);
                diag.Add($"规范预览：{result.Preview.Width}×{result.Preview.Height}px，建筑与家具图元 {previewEntities.Count}/{allEntities.Count}");
            }
            catch (OperationCanceledException) { throw; }
            catch (Exception renderEx)
            {
                issues.Add(new QualityIssue
                {
                    Level = "warn",
                    Code = "PREVIEW_RENDER_FAILED",
                    Message = $"CAD 几何识别成功，但规范预览生成失败：{renderEx.Message}"
                });
                diag.Add("预览渲染异常：" + renderEx);
            }

            // 无几何对应的语义标注进质量门（如"盥洗间 2.46㎡"无墙围合）
            foreach (var sa in semanticAnns.Where(sa => !sa.IsComposite
                         && !spaces.Any(s => s.Annotation == sa)))
                issues.Add(new QualityIssue
                {
                    Level = "warn",
                    Code = "ANNOTATION_NO_GEOMETRY",
                    Message = $"铺贴标注「{sa.Name} {sa.AreaM2:F2}㎡」无对应墙体围合空间，需人工指定"
                });

            if (unsupported.Count > 0)
            {
                result.UnsupportedEntitySummary = unsupported.OrderByDescending(kv => kv.Value)
                    .ToDictionary(kv => kv.Key, kv => kv.Value);
                issues.Add(new QualityIssue
                {
                    Level = "warn",
                    Code = "UNSUPPORTED_ENTITIES",
                    Message = $"存在不支持/降级的实体类型（已保留包围盒，未静默丢弃）：{string.Join("，", result.UnsupportedEntitySummary.Take(5).Select(kv => $"{kv.Key}×{kv.Value}"))}"
                });
            }

            // parseStatus 兼容映射（§18.3）：房间阶段的 block 级问题（无墙体/无闭合空间）在
            // 存在其他可用事实（房间/家具/有效标签候选）时降级为 warn —— FAILED 只留给
            // "目标 Scene 无法形成且无有效候选 / 无可恢复数据" 的情况。
            var roomStageBlock = new HashSet<string> { "NO_WALLS_FOUND", "NO_CLOSED_REGION" };
            bool hasUsableFacts = result.Rooms.Count > 0 || result.UnnamedRegions.Count > 0
                                  || (result.Furniture?.Count ?? 0) > 0 || target.FromLabels;
            if (hasUsableFacts)
                foreach (var i in issues.Where(i => i.Level == "block" && roomStageBlock.Contains(i.Code)))
                    i.Level = "warn";

            result.Success = issues.All(i => i.Level != "block");
            if (!result.Success)
                result.ErrorCode = issues.First(i => i.Level == "block").Code;

            result.Capabilities = BuildCapabilities(result, blocks, dims.Count);
            result.ParseStatus = DeriveParseStatus(result, issues);
            if (!result.Success && result.ParseStatus != "FAILED")
                result.ParseStatus = "FAILED";
            diag.Add($"parseStatus={result.ParseStatus}，capabilities={string.Join(",", result.Capabilities.Select(kv => kv.Key + ":" + kv.Value))}");
        }
        catch (OperationCanceledException)
        {
            // 超时/取消：已有可展示结果 → PARTIAL；完全无可用结果 → FAILED
            diag.Add("解析超时或已取消");
            result.UnsupportedEntitySummary = unsupported.Count > 0 ? unsupported : null;
            if (result.Rooms.Count > 0 || (result.Furniture?.Count ?? 0) > 0 || result.DrawingBounds != null)
            {
                result.Success = true;
                result.ParseStatus = "PARTIAL";
                result.QualityIssues.Add(new QualityIssue
                {
                    Level = "warn",
                    Code = "PARSER_TIMEOUT",
                    Message = $"解析超过时间上限（{opt.MaxParseTimeSeconds}s）或被取消，输出已产生的部分结果"
                });
                result.Capabilities ??= BuildCapabilities(result, null, 0);
            }
            else
            {
                result.Success = false;
                result.ParseStatus = "FAILED";
                result.ErrorCode = "PARSER_TIMEOUT";
                result.ErrorMessage = $"解析超过时间上限（{opt.MaxParseTimeSeconds}s）且无可恢复结果";
            }
            return Finish(result);
        }
        catch (Exception ex)
        {
            result.Success = false;
            result.ParseStatus = "FAILED";
            result.ErrorCode = "FILE_CORRUPT";
            result.ErrorMessage = $"CAD 文件解析失败：{ex.Message}";
            diag.Add("异常：" + ex);
            return Finish(result);
        }

        return Finish(result);
    }

    // 搜索窗口固定，避免沿相邻线稿不断扩张。预览边距不影响房间外包络。
    internal static BoundsDto ExpandPreviewBounds(BoundsDto source, IEnumerable<Envelope> entities)
    {
        var preview = ToEnvelope(source);
        var nearby = preview.Copy();
        nearby.ExpandBy(1000);
        foreach (var box in entities)
        {
            if (box.Intersects(nearby) && box.Width <= nearby.Width && box.Height <= nearby.Height)
                preview.ExpandToInclude(box);
        }
        preview.ExpandBy(100);
        return ToBounds(preview);
    }

    private static string CandidateId(TargetSelector.TargetRegion c)
        => ParserInfo.TargetId("MODEL_SPACE", c.Region.MinX, c.Region.MinY, c.Region.MaxX, c.Region.MaxY);

    /// <summary>能力级状态装配（设计文档 §18）。</summary>
    private static Dictionary<string, string> BuildCapabilities(
        CadParseResult result, BlockResolver.ResolveResult? blocks, int dimensionCount)
    {
        // 一处有名称的空间不能证明整户已恢复。栅格重建的边界本身需要复核；
        // 未命名空间或堆叠标签意味着房间语义尚未完整。
        bool rasterRebuilt = result.QualityIssues.Any(i => i.Code == "ROOMS_FROM_RASTER_REBUILD");
        bool labelsStacked = result.QualityIssues.Any(i => i.Code == "LABELS_STACKED");
        bool missingLabels = result.QualityIssues.Any(i => i.Code == "ROOM_LABELS_WITHOUT_GEOMETRY");
        string rooms = rasterRebuilt || (result.Rooms.Count == 0 && result.UnnamedRegions.Count == 0)
            ? "NEEDS_REVIEW"
            : result.UnnamedRegions.Count > 0 || labelsStacked || missingLabels
                ? "PARTIAL"
                : "SUCCESS";

        string furniture;
        var furn = result.Furniture;
        if (blocks == null)
            furniture = "NEEDS_REVIEW";
        else if (furn == null || furn.Count == 0)
            furniture = blocks.Roots.Count == 0 ? "SUCCESS" : "PARTIAL";
        else if (furn.Any(f => f.QualityFlags.Contains("UNRESOLVED_BLOCK")))
            furniture = "PARTIAL";
        else if (furn.All(f => f.Category == "UNKNOWN"))
            furniture = "NEEDS_REVIEW";
        else if (furn.Any(f => f.Category == "UNKNOWN"))
            furniture = "PARTIAL";
        else
            furniture = "SUCCESS";

        return new Dictionary<string, string>
        {
            ["rooms"] = rooms,
            ["walls"] = result.Rooms.Count > 0 ? "PARTIAL" : "NEEDS_REVIEW",
            ["doors"] = "NOT_IMPLEMENTED",
            ["windows"] = "NOT_IMPLEMENTED",
            ["furniture"] = furniture,
            ["dimensions"] = dimensionCount > 0 ? "PARTIAL" : "SUCCESS"
        };
    }

    /// <summary>
    /// parseStatus 派生（设计文档 §18.1-§18.3）：success=false 当且仅当 FAILED；
    /// XREF_UNRESOLVED / 家具全部 UNKNOWN / 栅格重建 → NEEDS_REVIEW；其余 warn → PARTIAL。
    /// </summary>
    private static string DeriveParseStatus(CadParseResult result, List<QualityIssue> issues)
    {
        if (!result.Success) return "FAILED";

        bool allUnknown = result.Furniture is { Count: > 0 } f && f.All(x => x.Category == "UNKNOWN");
        var needsReview = new HashSet<string>
        {
            "XREF_UNRESOLVED", "FURNITURE_DETECTION_FAILED", "ROOMS_FROM_RASTER_REBUILD"
        };
        if (allUnknown || issues.Any(i => needsReview.Contains(i.Code)))
            return "NEEDS_REVIEW";
        if (issues.Any(i => i.Level is "warn" or "block"))
            return "PARTIAL";
        return "SUCCESS";
    }

    private static Envelope ToEnvelope(BoundsDto b) => new(b.MinX, b.MaxX, b.MinY, b.MaxY);

    private static BoundsDto ToBounds(Envelope e) => new()
    {
        MinX = Math.Round(e.MinX, 1),
        MinY = Math.Round(e.MinY, 1),
        MaxX = Math.Round(e.MaxX, 1),
        MaxY = Math.Round(e.MaxY, 1)
    };

    private static PointDto ToPoint(Coordinate p) => new()
    {
        X = Math.Round(p.X, 1),
        Y = Math.Round(p.Y, 1)
    };

    private static double[][] ToPolygon(Polygon p)
    {
        return p.ExteriorRing.Coordinates
            .Select(c => new[] { Math.Round(c.X, 1), Math.Round(c.Y, 1) })
            .ToArray();
    }
}
