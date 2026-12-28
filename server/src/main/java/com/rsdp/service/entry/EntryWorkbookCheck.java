package com.rsdp.service.entry;

import com.rsdp.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipFile;

/** 只在打开失败时读取 ZIP 目录诊断，不解压媒体，不改变 POI 的全局保护。 */
@Slf4j
final class EntryWorkbookCheck {
    private EntryWorkbookCheck() {}

    static BusinessException openFailure(byte[] bytes, int sheet, Exception cause) {
        Path temp=null;
        int entries=0, pictures=0;
        try {
            temp=Files.createTempFile("entry-index-", ".xlsx");
            Files.write(temp,bytes);
            try (var zip=new ZipFile(temp.toFile())) {
                entries=zip.size();
                pictures=(int)zip.stream().filter(e->!e.isDirectory() && e.getName().startsWith("xl/media/")).count();
            }
        } catch (Exception ignored) {
            log.debug("工作簿目录不可读");
        } finally {
            if (temp!=null) try { Files.deleteIfExists(temp); } catch (Exception ex) { log.warn("工作簿诊断副本清理失败"); }
        }
        long limit=ZipSecureFile.getMaxFileCount();
        log.warn("工作簿打开/枚举失败 sheetIndex={} entries={} media={} limit={} cause={}",
            sheet,entries,pictures,limit,cause.getClass().getSimpleName());
        String reason=entries>limit?"压缩条目 "+entries+" 个，超过上限 "+limit+" 个，含媒体 "+pictures+" 个"
            :"无法枚举工作表，请检查文件是否损坏、加密或超过解压限制";
        return new BusinessException("打开 XLSX 失败，"+reason+"。请保留原件，将目标工作表另存为独立工作簿，核对行号、公式和图片后重新上传",cause);
    }

    static Set<Integer> imageRows(ExcelWorkbookFiles.EmbeddedImagesResult images,int sheet,String stage) {
        if (images==null) throw new BusinessException("图片核验未完成，请重新上传");
        if (images.truncated() || images.errorMessage()!=null) {
            int count=images.images().values().stream().mapToInt(List::size).sum();
            String reason=images.truncated()?images.truncationReason():"无法解析工作簿图片";
            log.warn("{}读取图片失败 sheetIndex={} extracted={} reason={}",stage,sheet,count,reason);
            throw new BusinessException(stage+"时读取图片失败（选中第 "+(sheet+1)+" 张表，工作簿已提取 "+count+" 张）：" +
                reason+"。请保留原件，按工作表拆分或压缩图片后重新上传");
        }
        Set<Integer> rows=new HashSet<>();
        String prefix=sheet+",";
        images.images().forEach((key,value)->{
            if (key.startsWith(prefix) && !value.isEmpty()) rows.add(Integer.parseInt(key.substring(prefix.length()))+1);
        });
        return rows;
    }
}
