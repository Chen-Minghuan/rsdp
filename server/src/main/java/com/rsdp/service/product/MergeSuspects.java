package com.rsdp.service.product;

import com.rsdp.service.system.AuditLogService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RspuDuplicateSuspect;
import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RspuDuplicateSuspectMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.security.SecurityOperatorContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Component
@RequiredArgsConstructor
final class MergeSuspects {

    private final RspuMapper rspuMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final RspuDuplicateSuspectMapper duplicateSuspectMapper;
    private final AuditLogService auditLogService;
    private final RspuPriceSummaryService rspuPriceSummaryService;

    List<Map<String, Object>> listPendingSuspects(String rspuId) {
        if (rspuMapper.selectById(rspuId) == null) {
            throw new ResourceNotFoundException("产品不存在: " + rspuId);
        }
        List<RspuDuplicateSuspect> suspects = duplicateSuspectMapper.selectList(
            new QueryWrapper<RspuDuplicateSuspect>()
                .eq("rspu_id", rspuId)
                .eq("status", "pending")
                .orderByDesc("similarity"));
        var ids = suspects.stream().map(RspuDuplicateSuspect::getMatchedRspuId)
            .filter(java.util.Objects::nonNull).distinct().toList();
        Map<String, RspuMaster> matches = ids.isEmpty() ? Map.of()
            : rspuMapper.selectBatchIds(ids).stream().collect(Collectors.toMap(RspuMaster::getRspuId, r -> r));
        List<Map<String, Object>> result = new ArrayList<>();
        for (RspuDuplicateSuspect suspect : suspects) {
            RspuMaster matched = matches.get(suspect.getMatchedRspuId());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("suspectId", suspect.getSuspectId());
            item.put("matchedRspuId", suspect.getMatchedRspuId());
            item.put("matchedRspuCode", matched != null ? matched.getRspuCode() : null);
            item.put("matchedProductName", matched != null ? matched.getProductName() : null);
            item.put("similarity", suspect.getSimilarity());
            item.put("createdAt", suspect.getCreatedAt());
            result.add(item);
        }
        return result;
    }

    List<Map<String, Object>> listAllPendingSuspects() {
        List<RspuDuplicateSuspect> suspects = duplicateSuspectMapper.selectList(
            new QueryWrapper<RspuDuplicateSuspect>()
                .eq("status", "pending")
                .orderByDesc("similarity"));
        // 批量预取双侧产品 / 主图 / 价格投影（消除 N+1）
        List<String> ids = suspects.stream()
            .flatMap(su -> java.util.stream.Stream.of(su.getRspuId(), su.getMatchedRspuId()))
            .distinct().toList();
        Map<String, RspuMaster> productMap = ids.isEmpty() ? Map.of()
            : rspuMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(RspuMaster::getRspuId, r -> r));
        Map<String, String> primaryImageMap = ids.isEmpty() ? Map.of()
            : imageAssetsMapper.selectList(new QueryWrapper<ImageAssets>()
                    .select("rspu_id", "image_id")
                    .in("rspu_id", ids).eq("is_primary", true))
                .stream().collect(Collectors.toMap(ImageAssets::getRspuId,
                    img -> "/api/v1/images/" + img.getImageId(), (a, b) -> a));
        Map<String, com.rsdp.entity.RspuPriceSummary> summaryMap = ids.isEmpty() ? Map.of()
            : rspuPriceSummaryService.batchSummaries(ids);

        List<Map<String, Object>> result = new ArrayList<>();
        for (RspuDuplicateSuspect suspect : suspects) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("suspectId", suspect.getSuspectId());
            item.put("sideA", buildSuspectSide(suspect.getRspuId(), productMap, primaryImageMap, summaryMap));
            item.put("sideB", buildSuspectSide(suspect.getMatchedRspuId(), productMap, primaryImageMap, summaryMap));
            item.put("similarity", suspect.getSimilarity());
            item.put("createdAt", suspect.getCreatedAt());
            result.add(item);
        }
        return result;
    }

    List<Map<String, Object>> listSuspectClusters() {
        List<RspuDuplicateSuspect> suspects = duplicateSuspectMapper.selectList(
            new QueryWrapper<RspuDuplicateSuspect>().eq("status", "pending"));
        if (suspects.isEmpty()) {
            return List.of();
        }
        // 并查集：同款关系是连通语义（A 像 B、B 像 C → ABC 一组）
        Map<String, String> parent = new HashMap<>();
        java.util.function.Function<String, String> find = new java.util.function.Function<>() {
            @Override
            public String apply(String x) {
                String p = parent.getOrDefault(x, x);
                if (!p.equals(x)) {
                    p = apply(p);
                    parent.put(x, p);
                }
                return p;
            }
        };
        for (RspuDuplicateSuspect suspect : suspects) {
            parent.putIfAbsent(suspect.getRspuId(), suspect.getRspuId());
            parent.putIfAbsent(suspect.getMatchedRspuId(), suspect.getMatchedRspuId());
            String pa = find.apply(suspect.getRspuId());
            String pb = find.apply(suspect.getMatchedRspuId());
            if (!pa.equals(pb)) {
                parent.put(pa, pb);
            }
        }
        Map<String, List<RspuDuplicateSuspect>> clusterPairs = new LinkedHashMap<>();
        Map<String, Set<String>> clusterMembers = new LinkedHashMap<>();
        for (RspuDuplicateSuspect suspect : suspects) {
            String root = find.apply(suspect.getRspuId());
            clusterPairs.computeIfAbsent(root, k -> new ArrayList<>()).add(suspect);
            clusterMembers.computeIfAbsent(root, k -> new LinkedHashSet<>()).add(suspect.getRspuId());
            clusterMembers.get(root).add(suspect.getMatchedRspuId());
        }

        List<String> allIds = clusterMembers.values().stream()
            .flatMap(Set::stream).distinct().toList();
        Map<String, RspuMaster> productMap = rspuMapper.selectBatchIds(allIds).stream()
            .collect(Collectors.toMap(RspuMaster::getRspuId, r -> r));
        Map<String, String> primaryImageMap = imageAssetsMapper.selectList(new QueryWrapper<ImageAssets>()
                .select("rspu_id", "image_id").in("rspu_id", allIds).eq("is_primary", true))
            .stream().collect(Collectors.toMap(ImageAssets::getRspuId,
                img -> "/api/v1/images/" + img.getImageId(), (a, b) -> a));
        Map<String, com.rsdp.entity.RspuPriceSummary> summaryMap = rspuPriceSummaryService.batchSummaries(allIds);

        List<Map<String, Object>> clusters = new ArrayList<>();
        for (Map.Entry<String, Set<String>> entry : clusterMembers.entrySet()) {
            Map<String, Object> cluster = new LinkedHashMap<>();
            List<Map<String, Object>> members = entry.getValue().stream()
                .map(id -> buildSuspectSide(id, productMap, primaryImageMap, summaryMap))
                .toList();
            double maxSimilarity = clusterPairs.get(entry.getKey()).stream()
                .mapToDouble(su -> su.getSimilarity().doubleValue()).max().orElse(0);
            cluster.put("clusterKey", entry.getKey());
            cluster.put("members", members);
            cluster.put("memberCount", members.size());
            cluster.put("maxSimilarity", maxSimilarity);
            cluster.put("pairCount", clusterPairs.get(entry.getKey()).size());
            // 组内配对相似度明细（前端计算"各成员对所选基准的相似度"排序用）
            List<Map<String, Object>> pairDetails = new ArrayList<>();
            for (RspuDuplicateSuspect su : clusterPairs.get(entry.getKey())) {
                Map<String, Object> pair = new LinkedHashMap<>();
                pair.put("rspuId", su.getRspuId());
                pair.put("matchedRspuId", su.getMatchedRspuId());
                pair.put("similarity", su.getSimilarity());
                pairDetails.add(pair);
            }
            cluster.put("pairs", pairDetails);
            clusters.add(cluster);
        }
        clusters.sort((a, b) -> Double.compare((Double) b.get("maxSimilarity"), (Double) a.get("maxSimilarity")));
        return clusters;
    }

    /** 构建配对一侧的产品信息（图片/编码/品名/品类/风格/主色/价格投影/报价数）。 */
    private static Map<String, Object> buildSuspectSide(String rspuId, Map<String, RspuMaster> productMap,
                                                 Map<String, String> primaryImageMap,
                                                 Map<String, com.rsdp.entity.RspuPriceSummary> summaryMap) {
        RspuMaster product = productMap.get(rspuId);
        com.rsdp.entity.RspuPriceSummary summary = summaryMap.get(rspuId);
        Map<String, Object> side = new LinkedHashMap<>();
        side.put("rspuId", rspuId);
        side.put("rspuCode", product != null ? product.getRspuCode() : null);
        side.put("productName", product != null ? product.getProductName() : null);
        side.put("categoryPath", product != null ? product.getCategoryPath() : null);
        side.put("positioningLabel", product != null ? product.getPositioningLabel() : null);
        side.put("colorPrimaryName", product != null ? product.getColorPrimaryName() : null);
        side.put("primaryImageUrl", primaryImageMap.get(rspuId));
        side.put("retailPrice", product != null ? product.getRetailPrice() : null);
        side.put("minFactoryPrice", summary != null ? summary.getMinFactoryPrice() : null);
        side.put("activeRskuCount", summary != null ? summary.getActiveRskuCount() : 0);
        return side;
    }

    void dismissSuspect(Long suspectId) {
        if (!SecurityOperatorContext.isPlatformStaff()) {
            throw new BusinessException("同款配对排除仅平台运营人员可执行");
        }
        String operator = SecurityOperatorContext.currentUsername();
        int updated = duplicateSuspectMapper.update(null, new UpdateWrapper<RspuDuplicateSuspect>()
            .eq("suspect_id", suspectId)
            .eq("status", "pending")
            .set("status", "dismissed")
            .set("resolved_by", operator)
            .set("resolved_at", LocalDateTime.now()));
        if (updated == 0) {
            throw new ResourceNotFoundException("疑似同款配对不存在或已处理: " + suspectId);
        }
        auditLogService.logUpdate("rspu_duplicate_suspect", String.valueOf(suspectId),
            Map.of("status", "pending"), Map.of("status", "dismissed"), operator);
    }
}
