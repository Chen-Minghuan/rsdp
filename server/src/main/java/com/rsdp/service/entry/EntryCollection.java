package com.rsdp.service.entry;

import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.exception.BusinessException;
import com.rsdp.util.ContentHashes;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.*;

/** 多个工作簿共享同一轮核对，单个文件仍按原批次保存和续办。 */
@Service
@RequiredArgsConstructor
class EntryCollection {
    private final JdbcTemplate db;
    private final ProductEntryLedger ledger;
    private final ExcelAiImportService excel;

    record Checks(Map<Integer,List<String>> checked,Map<Integer,String> conflicts,String sheet) {}
    record Position(String batch,String name,int row,boolean reference) {}
    private byte[] bytes(ExcelImportBatch batch) {
        byte[] bytes=excel.readBatchFileBytes(batch);
        if (bytes==null || !ContentHashes.sha256Hex(bytes).equals(batch.getEntryFileHash()))
            throw new BusinessException("原始文件已发生变化");
        return bytes;
    }

    UUID connect(List<ExcelImportBatch> batches,String factory) {
        UUID id=UUID.randomUUID();
        Map<String,Map<String,BigDecimal>> values=new HashMap<>();
        Set<String> hashes=new HashSet<>();
        var models=new TreeMap<String,List<Position>>();
        for (var batch:batches) {
            if (!hashes.add(batch.getEntryFileHash()+"#"+batch.getSheetIndex()+"#"+batch.getDataStartRow()))
                throw new BusinessException("不能重复选择相同的文件和区段");
            if (batch.getFactoryCode()!=null && !factory.equals(batch.getFactoryCode()))
                throw new BusinessException("所选文件属于不同工厂");
            if (db.queryForObject("SELECT EXISTS(SELECT FROM product_entry_task WHERE task_id=? UNION ALL SELECT FROM entry_source_member WHERE batch_id=?)",
                Boolean.class,batch.getBatchId(),batch.getBatchId())) throw new BusinessException("请使用尚未保存的预览");
            try (var book=WorkbookFactory.create(new ByteArrayInputStream(bytes(batch)))) {
                var sheet=book.getSheetAt(batch.getSheetIndex());
                if (values.containsKey(sheet.getSheetName())) values.put(sheet.getSheetName(),Map.of());
                else values.put(sheet.getSheetName(),EntrySheetFacts.numbers(sheet));
            } catch(Exception ex) { throw new BusinessException("联合核对需要有效的 Excel 工作簿",ex); }
            for (var row:excel.loadRawDataRows(batch)) {
                String model=EntryAttributes.model(EntryAttributes.field(row,"型号"));
                if (model==null || "bundle".equals(row.get("__entryRole__"))) continue;
                boolean ref=row.entrySet().stream().anyMatch(e->e.getKey().startsWith("__formula__") && e.getValue().contains("!"));
                models.computeIfAbsent(model,k->new ArrayList<>()).add(new Position(batch.getBatchId(),
                    batch.getFileName(),Integer.parseInt(row.get("__rowIndex__")),ref));
            }
        }
        Map<String,Map<Integer,String>> problems=new HashMap<>();
        for (var group:models.values()) {
            if (group.stream().map(Position::batch).distinct().count()<2) continue;
            var independent=group.stream().filter(x->!x.reference()).map(Position::batch).distinct().toList();
            for (var spot:group) {
                if (independent.size()==1 && independent.contains(spot.batch())) continue;
                String others=group.stream().filter(o->!o.batch().equals(spot.batch()))
                    .sorted(Comparator.comparing(Position::reference).thenComparing(Position::name).thenComparingInt(Position::row))
                    .limit(4).map(o->o.name()+" 第 "+o.row()+" 行").collect(java.util.stream.Collectors.joining("、"));
                problems.computeIfAbsent(spot.batch(),k->new HashMap<>()).put(spot.row(),
                    (spot.reference()?"跨表引用，优先核对独立商品并排除重复行":"同厂跨文件同号，核实后处理")+"（"+others+"）");
            }
        }
        for (var batch:batches) {
            String batchId=batch.getBatchId();
            try (var book=WorkbookFactory.create(new ByteArrayInputStream(bytes(batch)))) {
                var sheet=book.getSheetAt(batch.getSheetIndex());
                var peers=new HashMap<>(values);
                peers.remove(sheet.getSheetName());
                var checks=new Checks(new EntrySheetFacts(sheet).crossChecks(peers),problems.getOrDefault(batchId,Map.of()),sheet.getSheetName());
                db.update("INSERT INTO entry_source_member VALUES(?,?,?,?)",batchId,id,factory,ledger.seal(checks));
                db.update("UPDATE excel_import_batch SET factory_code=?,retention_hold=true WHERE batch_id=?",factory,batchId);
            } catch (Exception ex) { throw new BusinessException("无法保存联合核对结果",ex); }
        }
        return id;
    }

    String sheetName(ExcelImportBatch batch) {
        var sheet=checks(batch.getBatchId()).sheet();
        if (sheet!=null) return sheet;
        // 兼容早期未快照表名的联合任务。
        try (var book=WorkbookFactory.create(new ByteArrayInputStream(bytes(batch)))) {
            return book.getSheetName(batch.getSheetIndex());
        } catch (Exception ex) {
            throw new BusinessException("无法读取来源工作表",ex);
        }
    }

    Checks checks(String id) {
        var data=db.queryForList("SELECT checks_cipher FROM entry_source_member WHERE batch_id=?",String.class,id);
        return data.isEmpty()?new Checks(Map.of(),Map.of(),null):ledger.open(data.getFirst(),Checks.class);
    }
}
