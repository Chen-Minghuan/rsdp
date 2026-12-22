using NetTopologySuite;
using NetTopologySuite.Geometries;
using RsdpCadParser.Domain;

namespace RsdpCadParser.Parser;

// 空间识别、非建筑块过滤、叠层标注与栅格重建共用同一组内部模型。
public static partial class CadParsePipeline
{
    /// <summary>一次空间分析路径的产出（主路径 / 块展开回退共用结构）。</summary>
    private sealed class SpaceAnalysis
    {
        public List<AlignedSpace> Spaces { get; set; } = new();
        public WallExtractor.WallExtractionResult Walls { get; set; } = new();
        public List<FlatEntity> Texts { get; set; } = new();
        /// <summary>剔除堆叠标签后的指派用文字。</summary>
        public List<FlatEntity> AssignTexts { get; set; } = new();
        public List<FlatEntity> Dims { get; set; } = new();
        /// <summary>堆叠标签组（点位质心 + 去重标签名），供候选名 hint。</summary>
        public List<(Coordinate Center, List<string> Names)> StackedGroups { get; set; } = new();
        /// <summary>P1-E 栅格重建产出（置信度一律 low，需人工复核）。</summary>
        public bool RasterRebuilt { get; set; }
        public bool LabelPartitioned { get; set; }
        public bool LabelSnapped { get; set; }
        /// <summary>局部墙体/门洞候选恢复的标签空间数量。</summary>
        public int LocalLabelRecovered { get; set; }
        /// <summary>
        /// 内侧面吸附质量门（暂存）：AnalyzeSpaces/TryRasterRebuild 可能是被放弃的候选路径，
        /// 由编排层在确定最终采用的分析后才并入全局 issues，避免废弃路径的提示泄漏。
        /// </summary>
        public List<QualityIssue> SnapIssues { get; set; } = new();
    }

    /// <summary>
    /// 空间分析单路径（④ HATCH 墙体 → ⑤ 线网多边形化 → ⑥ 语义对齐 + 标签指派）。
    /// 堆叠标签在指派前剔除（含 SpaceAligner 的凹位归并保护），避免整户标签挂到单个空间。
    /// </summary>
    private static SpaceAnalysis AnalyzeSpaces(
        List<FlatEntity> scopeEntities, ParserOptions o,
        List<SemanticAnnotation> semanticAnns, System.Text.RegularExpressions.Regex labelRe,
        string tag, List<QualityIssue> issues, List<string> diag)
    {
        var analysis = new SpaceAnalysis { Walls = WallExtractor.Extract(scopeEntities, o, diag) };
        analysis.Texts = scopeEntities.Where(e => e.Kind == FlatKind.Text).ToList();
        analysis.Dims = scopeEntities.Where(e => e.Kind == FlatKind.Dimension).ToList();
        diag.Add($"{tag}目标区域文字 {analysis.Texts.Count}、DIMENSION {analysis.Dims.Count}");

        var stacked = DetectStackedLabels(analysis.Texts, labelRe, o);
        analysis.StackedGroups = stacked.Select(g => (g.Center, g.Names)).ToList();
        var stackedSet = new HashSet<FlatEntity>();
        foreach (var g in stacked) foreach (var e in g.Entities) stackedSet.Add(e);
        analysis.AssignTexts = stackedSet.Count == 0
            ? analysis.Texts
            : analysis.Texts.Where(t => !stackedSet.Contains(t)).ToList();

        var cells = RoomPolygonizer.BuildRooms(analysis.Walls, analysis.Texts, o, issues, diag);
        analysis.Spaces = SpaceAligner.Align(cells, analysis.AssignTexts, analysis.Walls, semanticAnns, o, issues, diag);
        foreach (var sp in analysis.Spaces)
            RoomLabelMatcher.AssignLabel(sp, analysis.AssignTexts, labelRe);
        // P2-S：房间轮廓统一贴合墙体内侧面（Room Polygon Snap 到 Wall Inner Face）。
        // 质量门暂存 SnapIssues：本路径可能被放弃，由编排层在采用后统一并入。
        if (o.WallSnapEnabled)
        {
            var faces = WallInnerFaceExtractor.Build(scopeEntities, analysis.Walls, o, diag);
            RoomWallSnapper.SnapAll(analysis.Spaces, faces, analysis.Walls.WallUnion, o, analysis.SnapIssues, diag, tag);
        }
        return analysis;
    }

    /// <summary>
    /// 建筑几何回退实体集（P1 Scene-aware Block Fallback）：块展开图元中，
    /// 剔除 FURNITURE 角色节点的线/填充（家具轮廓不围合空间）与排除图层（机电/淡显/窗帘等），
    /// 文字/尺寸全保留（标签与标注来源）。ARCHITECTURE / SCENE_CONTAINER / UNKNOWN 角色的
    /// 建筑线（墙/柱/梁/门窗洞口线）由此进入线网多边形化。
    /// </summary>
    private static readonly System.Text.RegularExpressions.Regex NonArchitectureBlockPattern = new(
        @"(?i)(给排水|管网|空调|吸尘器|电视机|家电|洁具|灯具|烟感|喷淋|摄像|equipment|plumbing|hvac)",
        System.Text.RegularExpressions.RegexOptions.Compiled);

    private static List<FlatEntity> BuildArchitectureFallbackEntities(
        IReadOnlyList<BlockResolver.InsertNode> roots, Envelope targetRegion, ParserOptions opt, List<string> diag,
        bool relaxedForRaster = false)
    {
        // 栅格重建用更宽的排除集：0 层/淡显层在深化图里常承载既有建筑结构（墙线），
        // 只剔除硬噪声（机电点位/文字标注/窗帘等），杂质交给形态学与面积过滤吸收
        var pattern = relaxedForRaster
            ? opt.RasterExcludeLayerPattern
            : opt.FallbackExcludeLayerPattern;
        var excludeRe = new System.Text.RegularExpressions.Regex(pattern);
        var list = new List<FlatEntity>();
        int furnitureNodes = 0, layerDropped = 0;

        void Walk(BlockResolver.InsertNode node)
        {
            var role = BlockRoleClassifier.Classify(node, opt);
            bool isFurniture = role.Role == BlockRole.FURNITURE;
            // 家具/设备父块的子树也属于该实例，不让显式 0 层子块重新进入建筑集。
            // 方案容器仍需下钻，因为它同时封装建筑与家具。
            bool excludedInstance = role.Role != BlockRole.SCENE_CONTAINER
                && (isFurniture || excludeRe.IsMatch(node.Layer ?? "")
                    || NonArchitectureBlockPattern.IsMatch(node.BlockName ?? ""));
            if (isFurniture) furnitureNodes++;
            if (excludedInstance)
            {
                list.AddRange(node.AllPrimitives().Where(p => p.Kind is FlatKind.Text or FlatKind.Dimension
                    && !p.BBox.IsNull && p.BBox.Intersects(targetRegion)));
                return;
            }
            foreach (var p in node.Primitives)
            {
                if (p.BBox.IsNull || !p.BBox.Intersects(targetRegion)) continue;
                bool isTextDim = p.Kind is FlatKind.Text or FlatKind.Dimension;
                if (!isTextDim)
                {
                    if (isFurniture) continue;
                    // 矢量回退（线网）对图层噪声敏感：块内 0 层线不可信（方案容器里墙线/家具线混杂），宁缺毋滥；
                    // 栅格重建对噪声容忍度高（膨胀封口+泛洪+面积过滤），0 层线放行
                    if (!relaxedForRaster && (p.Layer is "" or "0")) { layerDropped++; continue; }
                    if (excludeRe.IsMatch(p.Layer ?? "")) { layerDropped++; continue; }
                }
                list.Add(p);
            }
            foreach (var c in node.Children) Walk(c);
        }

        foreach (var r in roots) Walk(r);
        diag.Add($"块展开建筑几何{(relaxedForRaster ? "（栅格宽集）" : "")}：{list.Count} 图元（排除家具角色节点 {furnitureNodes} 个、噪声图层 {layerDropped} 图元）");
        return list;
    }

    /// <summary>
    /// 堆叠标签检测：半径 StackedLabelRadiusMm 内不同房间标签数 ≥ StackedLabelMinCount 的
    /// 标签簇判为堆叠（深化图整户标签块位置塌缩到同一点的典型形态）。
    /// </summary>
    private static List<(Coordinate Center, List<string> Names, List<FlatEntity> Entities)> DetectStackedLabels(
        List<FlatEntity> texts, System.Text.RegularExpressions.Regex labelRe, ParserOptions opt)
    {
        var labels = texts
            .Where(t => t.Kind == FlatKind.Text && t.Text != null && t.TextPos != null
                        && t.Text.Length <= 12 && labelRe.IsMatch(t.Text) && !RoomLabelMatcher.IsCompositeName(t.Text))
            .ToList();
        int n = labels.Count;
        var parent = Enumerable.Range(0, n).ToArray();
        int Find(int x) { while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x]; } return x; }
        for (int i = 0; i < n; i++)
            for (int j = i + 1; j < n; j++)
                if (labels[i].TextPos!.Distance(labels[j].TextPos!) <= opt.StackedLabelRadiusMm)
                { int a = Find(i), b = Find(j); if (a != b) parent[a] = b; }

        var result = new List<(Coordinate, List<string>, List<FlatEntity>)>();
        foreach (var g in labels.Select((e, i) => (e, root: Find(i))).GroupBy(x => x.root))
        {
            var members = g.Select(x => x.e).ToList();
            var names = members.Select(m => m.Text!).Distinct().ToList();
            if (names.Count < opt.StackedLabelMinCount) continue;
            double cx = members.Average(m => m.TextPos!.X), cy = members.Average(m => m.TextPos!.Y);
            result.Add((new Coordinate(cx, cy), names, members));
        }
        return result;
    }

    /// <summary>未命名空间的堆叠候选名 hint：空间多边形覆盖堆叠点时，给出候选名清单。</summary>
    private static string? StackedCandidateHint(AlignedSpace space,
        List<(Coordinate Center, List<string> Names)> stackedGroups)
    {
        foreach (var g in stackedGroups)
        {
            var point = Nts.GeometryFactory.CreatePoint(g.Center);
            if (space.Polygon.Contains(point) || space.Polygon.Touches(point))
                return "候选名：" + string.Join("/", g.Names);
        }
        return null;
    }

    /// <summary>
    /// 栅格重建尝试（P1-E）：从建筑实体集提取墙/门线 → RasterRoomReconstructor →
    /// 套用堆叠标签隔离与标签指派；有可输出空间时返回新的 SpaceAnalysis，否则 null。
    /// </summary>
    private static SpaceAnalysis? TryRasterRebuild(
        List<FlatEntity> archEntities, ParserOptions geometryOpt,
        SpaceAnalysis textSource, Envelope targetRegion, ParserOptions opt,
        System.Text.RegularExpressions.Regex labelRe, List<string> diag,
        List<FlatEntity>? rasterEntities = null, IReadOnlyList<FlatEntity>? visibleEntities = null)
    {
        // 栅格对图层噪声不敏感：用更宽的实体集（含块内 0 层/淡显层墙线）
        var walls = WallExtractor.Extract(rasterEntities ?? archEntities, geometryOpt, diag);
        int doorThresholds = DoorBoundaryReconstructor.Apply(walls);
        if (doorThresholds > 0) diag.Add($"门洞局部阈线：{doorThresholds} 处（门扇/开启弧及两侧建筑线共同确认）");
        // 栅格区域 = 目标标签区 ∪ 墙线实际分布：标签堆叠/残缺时标签区域可能偏离
        // 建筑主体（601 实测：12m 标签区只盖住公寓一半），以墙线包围盒为准兜底
        var rasterRegion = targetRegion.Copy();
        foreach (var pts in walls.WallLines.Concat(walls.DoorLines))
            foreach (var p in pts) rasterRegion.ExpandToInclude(p);
        var fillRings = walls.WallSolids.Select(g => g.ExteriorRing.Coordinates.ToList()).ToList();
        (List<AlignedSpace> Spaces, int SplitCount, int IndependentLabels, int CoveredLabels, int RawCount)
            Candidate(double radius, bool verbose)
        {
            var candidateOpt = opt.Clone();
            candidateOpt.RasterWallDilateMm = radius;
            var rebuilt = RasterRoomReconstructor.Rebuild(walls.WallLines, walls.DoorLines, rasterRegion,
                candidateOpt, verbose ? diag : null, fillRings,
                textSource.AssignTexts.Where(t => t.Kind == FlatKind.Text && t.Text != null
                    && labelRe.IsMatch(t.Text) && !RoomLabelMatcher.IsCompositeName(t.Text)).ToList());
            var split = RasterLabelPartitioner.Split(rebuilt.Spaces, textSource.AssignTexts, labelRe,
                opt.MinRoomAreaM2, out int count);
            foreach (var sp in split) RoomLabelMatcher.AssignLabel(sp, textSource.AssignTexts, labelRe);
            int labels = split.SelectMany(sp => (sp.Label == null ? Array.Empty<string>() : new[] { sp.Label })
                    .Concat(sp.MemberLabels)).Distinct().Count();
            int independent = split.Count(sp => sp.Label != null && sp.MemberLabels.Count == 0);
            return (split, count, independent, labels, rebuilt.Spaces.Count);
        }

        var best = Candidate(opt.RasterWallDilateMm, true);
        double bestRadius = opt.RasterWallDilateMm;
        int totalLabels = textSource.AssignTexts.Where(t => t.Kind == FlatKind.Text && t.Text != null
            && labelRe.IsMatch(t.Text)).Select(t => t.Text!).Distinct().Count();
        // 可见标签远多于围合空间时，补测较宽门洞；以可独立指派的标签数选结果。
        if (totalLabels >= 6 && best.IndependentLabels < totalLabels * 0.8)
            foreach (double radius in new[] { 100.0, 150.0, 200.0, 300.0, 450.0, 600.0, 650.0 }.Where(r => r != opt.RasterWallDilateMm))
            {
                var candidate = Candidate(radius, false);
                if (candidate.IndependentLabels <= best.IndependentLabels) continue;
                best = candidate;
                bestRadius = radius;
            }
        if (best.Spaces.Count == 0) return null;
        var assignedNames = best.Spaces.SelectMany(sp => (sp.Label == null ? Array.Empty<string>() : new[] { sp.Label })
            .Concat(sp.MemberLabels)).ToHashSet();
        var unmatchedTexts = textSource.AssignTexts.Where(t => t.Kind == FlatKind.Text && t.Text != null
                && t.TextPos != null && labelRe.IsMatch(t.Text) && !assignedNames.Contains(t.Text))
            .GroupBy(t => t.Text).Select(g => g.First()).ToList();
        int snapped = 0;
        foreach (var space in best.Spaces.Where(sp => sp.Label == null))
        {
            var near = unmatchedTexts.Select(t => (Text: t, Distance: space.Polygon.Distance(Nts.GeometryFactory.CreatePoint(t.TextPos!))))
                .OrderBy(x => x.Distance).ToList();
            if (near.Count == 0 || near[0].Distance > Math.Min(500, bestRadius)
                || near.Count > 1 && near[1].Distance - near[0].Distance < 150) continue;
            space.Label = near[0].Text.Text;
            unmatchedTexts.Remove(near[0].Text);
            snapped++;
        }
        // 主尺度保持已识别空间；其他尺度仅补回遗漏标签对应的独立小房间。
        // 不用整套候选替换主结果，避免找回公卫却丢失玄关等空间。
        int recovered = 0;
        foreach (double radius in new[] { 300.0, 450.0, 600.0, 650.0 }.Where(r => r != bestRadius))
        {
            var alternative = Candidate(radius, false);
            foreach (var space in alternative.Spaces.Where(sp => sp.Label != null && sp.MemberLabels.Count == 0))
            {
                if (best.Spaces.Any(sp => sp.Label == space.Label || sp.MemberLabels.Contains(space.Label!))) continue;
                if (space.Polygon.Area / 1e6 > 8) continue;
                var label = unmatchedTexts.FirstOrDefault(t => t.Text == space.Label);
                if (label?.TextPos == null || !space.Polygon.Covers(Nts.GeometryFactory.CreatePoint(label.TextPos))) continue;
                var occupied = NetTopologySuite.Operation.Union.UnaryUnionOp.Union(
                    best.Spaces.Select(sp => (Geometry)sp.Polygon).ToList());
                var remaining = space.Polygon.Difference(occupied);
                if (remaining is not Polygon polygon || polygon.IsEmpty
                    || polygon.Area / space.Polygon.Area < 0.8
                    || polygon.Area / 1e6 < opt.MinRoomAreaM2
                    || !polygon.Covers(Nts.GeometryFactory.CreatePoint(label.TextPos))) continue;
                best.Spaces.Add(new AlignedSpace { Polygon = polygon, Label = space.Label });
                unmatchedTexts.Remove(label);
                recovered++;
            }
        }
        if (recovered > 0) diag.Add($"多尺度补回独立小房间 {recovered} 个（不覆盖已有空间，需人工复核）");
        diag.Add($"栅格重建选择封口半径 {bestRadius:F0}mm：原始空间 {best.RawCount}，标签分区 {best.SplitCount} 处 → {best.Spaces.Count} 个，独立标签 {best.IndependentLabels}、覆盖标签 {best.CoveredLabels}/{totalLabels}");
        if (snapped > 0) diag.Add($"封口墙带附近的可见标签就近指派 {snapped} 个");
        // P2-S：栅格轮廓统一贴合墙体内侧面（与栅格墙线同实体集，含完成面类图层线）
        var snapIssues = new List<QualityIssue>();
        WallInnerFaceSet? faces = null;
        if (opt.WallSnapEnabled)
        {
            faces = WallInnerFaceExtractor.Build(rasterEntities ?? archEntities, walls, opt, diag);
            RoomWallSnapper.SnapAll(best.Spaces, faces, walls.WallUnion, opt, snapIssues, diag, "【栅格重建】");
        }
        int finishRecovered = FinishRoomRecovery.Recover(best.Spaces, rasterEntities ?? archEntities,
            textSource.AssignTexts, labelRe, opt);
        if (finishRecovered > 0) diag.Add($"闭合完成面恢复 {finishRecovered} 个房间（替换估计边界）");
        int locallyRecovered = LocalLabelRoomRecovery.Recover(best.Spaces, rasterEntities ?? archEntities,
            textSource.AssignTexts, labelRe, opt, diag);
        if (locallyRecovered > 0)
            foreach (var space in best.Spaces)
                RoomLabelMatcher.AssignLabel(space, textSource.AssignTexts, labelRe);
        if (locallyRecovered > 0) diag.Add($"局部墙体/门洞边界恢复 {locallyRecovered} 个未闭合标签空间（结果待人工复核）");
        if (OpenPassageRefiner.Refine(best.Spaces, textSource.AssignTexts, opt, diag))
        {
            OpenLivingDiningRefiner.Refine(best.Spaces, textSource.AssignTexts,
                visibleEntities ?? rasterEntities ?? archEntities, opt, diag);
            if (faces != null)
                RoomWallSnapper.RefreshFaceNotFoundIssue(best.Spaces, faces, walls.WallUnion, opt, snapIssues);
        }
        return new SpaceAnalysis
        {
            Spaces = best.Spaces,
            Walls = walls,
            Texts = textSource.Texts,
            AssignTexts = textSource.AssignTexts,
            Dims = textSource.Dims,
            StackedGroups = textSource.StackedGroups,
            RasterRebuilt = true,
            LabelPartitioned = best.SplitCount > 0,
            LabelSnapped = snapped > 0,
            LocalLabelRecovered = locallyRecovered,
            SnapIssues = snapIssues
        };
    }
}
