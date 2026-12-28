package com.rsdp.service.entry;

import com.rsdp.dto.request.EntryTaskRequest;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.exception.BusinessException;
import java.util.*;

/** 同一逻辑款的首个图片列锚点落在跳过行时，保存来源与明确选择，绝不整行回填。 */
final class EntrySharedPhotos {
    private final ExcelWorkbookFiles files;
    private final ExcelImportBatch batch;
    private final ExcelPhysicalLayout.PhysicalLayout layout;
    private ExcelWorkbookFiles.EmbeddedImagesResult embedded;

    EntrySharedPhotos(ExcelWorkbookFiles files, ExcelImportBatch batch, ExcelPhysicalLayout.PhysicalLayout layout) {
        this.files=files;
        this.batch=batch;
        this.layout=layout;
    }

    Map<String,Integer> resolve(List<Integer> group, Set<Integer> skipped, EntryTaskRequest form, Set<String> issues) {
        if (layout==null || layout.imageColumns().isEmpty() || Collections.disjoint(group,skipped)
            || skipped.containsAll(group)) return Map.of();
        if (embedded==null) {
            byte[] bytes=files.readBatchFileBytes(batch);
            if (bytes==null || !com.rsdp.util.ContentHashes.sha256Hex(bytes).equals(batch.getEntryFileHash()))
                throw new BusinessException("原件已变化，请核对款图来源");
            embedded=files.loadEmbeddedImages(bytes,batch.getFileName(),batch.getBatchId());
        }
        if (embedded.truncated() || embedded.errorMessage()!=null)
            throw new BusinessException("图片提取不完整，请检查原件");
        int sheet=Objects.requireNonNullElse(batch.getSheetIndex(),0);
        for (int row:group) {
            var candidates=embedded.images().getOrDefault(sheet+","+(row-1),List.of()).stream()
                .filter(img -> layout.imageColumns().contains(img.colIndex()) && !ExcelPreviewImages.isUnsupportedWebImageFormat(img.extension()))
                .map(img -> ExcelPreviewImages.contentHash(img.bytes())).distinct().toList();
            if (candidates.isEmpty()) continue;
            if (!skipped.contains(row)) return Map.of();
            var sources=new LinkedHashMap<String,Integer>();
            for (var hash:candidates) {
                boolean decided=group.stream().filter(n -> !skipped.contains(n))
                    .map(n -> form.specifications()==null?null:form.specifications().get(n))
                    .anyMatch(s -> s!=null && s.pictures()!=null && s.pictures().containsKey(hash));
                if (!decided) issues.add("款图位于已跳过的第 "+row+" 行，请在数据清洗中选择保留、指定规格或不采用");
                else sources.put(hash,row);
            }
            return sources;
        }
        return Map.of();
    }
}
