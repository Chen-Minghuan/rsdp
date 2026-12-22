package com.rsdp.service.entry;

import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.mapper.ExcelImportBatchMapper;
import com.rsdp.dto.request.EntryTaskRequest.Component;
import com.rsdp.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Pattern;

/** 在本人同厂联合批次内按明确的单元格引用定位，保留来源行，绝不按型号单独合并。 */
@Service
@RequiredArgsConstructor
public class EntryRelations {
    private final EntryCollection collection;
    private final ExcelImportBatchMapper batches;
    private final ExcelAiImportService excel;
    private final com.rsdp.mapper.RskuSupplyMapper supplies;
    private final JdbcTemplate db;

    public record Part(String task,String file,int row,int quantity,String model,String label,String supply,String version,
                String issue) {}
    public record Advice(int row,String kind,String name,List<Part> parts,String issue) {}
    record Source(String task,String file,int row) {}
    record Cell(String sheet,int row) {}
    record Origin(Source source,Map<String,String> data) {}
    record Offer(String label,String supply,String version) {}
    private static final Pattern LINK=Pattern.compile("'?\\[\\d+]([^'!\\[\\]]+)'?!\\$?[A-Z]{1,3}\\$?([1-9]\\d{0,6})");
    private static final Pattern TERM=Pattern.compile("\\$?([A-Z]{1,3})\\$?([1-9]\\d{0,6})(?:\\*([1-9]\\d{0,2}))?");
    private static final Pattern RANGE=Pattern.compile("SUM\\(\\$?([A-Z]{1,3})\\$?(\\d{1,7}):\\$?\\1\\$?(\\d{1,7})\\)");

    static Map<Integer,Integer> quantities(String expression,int row) {
        if (expression==null || expression.length()>512) return Map.of();
        String text=expression.replace(" ","").toUpperCase(Locale.ROOT);
        var range=RANGE.matcher(text);
        Map<Integer,Integer> result=new LinkedHashMap<>();
        if (range.matches()) {
            int first=Integer.parseInt(range.group(2)),last=Integer.parseInt(range.group(3));
            if (first<1 || last>=row || last<=first || last-first>=50) return Map.of();
            for(int i=first;i<=last;i++) result.put(i,1);
            return result;
        }
        String column=null;
        for(String term:text.split("\\+",-1)) {
            var match=TERM.matcher(term);
            if (!match.matches()) return Map.of();
            if (column==null) column=match.group(1);
            if (!column.equals(match.group(1))) return Map.of();
            int index=Integer.parseInt(match.group(2));
            int quantity=match.group(3)==null?1:Integer.parseInt(match.group(3));
            if (index>=row || result.merge(index,quantity,Integer::sum)>999) return Map.of();
        }
        return result.size()>1?result:Map.of();
    }

    static Set<Cell> links(Map<String,String> data) {
        var cells=new LinkedHashSet<Cell>();
        data.forEach((key,value)-> {
            if (!key.startsWith("__formula__") || value==null) return;
            var matcher=LINK.matcher(value);
            if (matcher.matches()) cells.add(new Cell(matcher.group(1),Integer.parseInt(matcher.group(2))));
        });
        return cells;
    }

    private Map<Source,List<Offer>> offers(ExcelImportBatch batch) {
        Map<Source,List<Offer>> out=new HashMap<>();
        // 按变体证据准确定位来源行，再核对该行只有一个有效供应。引用行本身不能继续充当另一条来源。
        db.query("""
            SELECT d.task_id,b.file_name,loc.row_no,q.label,q.supply,q.version
            FROM product_entry_draft d JOIN excel_import_batch b ON d.task_id=b.batch_id
            JOIN entry_source_member m ON m.batch_id=b.batch_id
            CROSS JOIN LATERAL unnest(d.source_rows) loc(row_no)
            JOIN (
            """+EntryComposition.AVAILABLE+"""
            ) q ON true
            JOIN rspu_variant v ON v.variant_id=q.variant AND v.rspu_id=d.target_id
             AND v.plan_evidence @> jsonb_build_array(jsonb_build_object('batch',d.task_id,'row',loc.row_no))
            WHERE m.collection_id=(SELECT collection_id FROM entry_source_member WHERE batch_id=?)
              AND b.created_by=? AND m.factory_code=? AND d.state='done'
              AND NOT EXISTS(SELECT FROM entry_model_review x WHERE x.rspu_id=d.target_id AND x.resolved_at IS NULL)
            """,rs->{
                var source=new Source(rs.getString(1),rs.getString(2),rs.getInt(3));
                out.computeIfAbsent(source,key->new ArrayList<>()).add(new Offer(rs.getString(4),rs.getString(5),rs.getString(6)));
            },batch.getFactoryCode(),batch.getBatchId(),batch.getCreatedBy(),batch.getFactoryCode());
        return out;
    }

    private static Part part(Origin origin,int quantity,Map<Source,List<Offer>> offers,String problem) {
        Source key=origin.source();
        var choices=offers.getOrDefault(key,List.of());
        if (problem==null && choices.size()!=1) problem=choices.isEmpty()?"请先确认此行单品，或手动选择已有供应":"多个可售档位，请手动选择";
        var offer=problem==null?choices.getFirst():null;
        return new Part(key.task(),key.file(),key.row(),quantity,EntryAttributes.model(EntryAttributes.field(origin.data(),"型号")),
            offer==null?null:offer.label(),offer==null?null:offer.supply(),offer==null?null:offer.version(),problem);
    }

    private static Part resolve(Origin origin,int quantity,Map<Cell,Origin> index,Map<Source,List<Offer>> offers,
                                Map<String,java.math.BigDecimal> prices,List<String> headers) {
        var links=links(origin.data());
        if (links.isEmpty()) return part(origin,quantity,offers,null);
        if (links.size()!=1) return part(origin,quantity,offers,"公式指向多个来源，需人工核对");
        var link=links.iterator().next();
        var target=index.get(link);
        if (target==null) return part(origin,quantity,offers,"请补充或核对唯一来源 "+link.sheet()+" 第 "+link.row()+" 行");
        String model=EntryAttributes.model(EntryAttributes.field(origin.data(),"型号"));
        String actual=EntryAttributes.model(EntryAttributes.field(target.data(),"型号"));
        String issue=null;
        if (model==null || !model.equals(actual) || !links(target.data()).isEmpty()
                || target.source().task().equals(origin.source().task())) issue="引用与独立商品型号不一致或引用嵌套";
        var candidate=part(target,quantity,offers,issue);
        if (candidate.issue()!=null) return candidate;
        String sourceSize=EntryAttributes.field(origin.data(),"尺寸").replaceAll("\\s+","");
        String targetSize=EntryAttributes.field(target.data(),"尺寸").replaceAll("\\s+","");
        if (!sourceSize.isBlank() && !targetSize.isBlank() && !sourceSize.equalsIgnoreCase(targetSize))
            return part(target,quantity,offers,"双方尺寸不同，请人工确认");
        var amounts=headers.stream().map(origin.data()::get).filter(v->v!=null && !v.isBlank()).toList();
        if (!amounts.isEmpty()) {
            var amount = ExcelPriceRules.parseEntryPrice(amounts.getFirst());
            var current=prices.get(candidate.supply());
            if (amounts.size()!=1 || amount==null || current==null || amount.compareTo(current)!=0)
                return part(target,quantity,offers,"引用行与独立供应含税出厂价不一致或档位不明确");
        }
        return candidate;
    }

    List<Advice> suggest(ExcelImportBatch batch) {
        List<String> members=db.queryForList("""
            SELECT m.batch_id FROM entry_source_member m JOIN excel_import_batch b ON b.batch_id=m.batch_id
            WHERE m.collection_id=(SELECT collection_id FROM entry_source_member WHERE batch_id=?)
              AND m.factory_code=? AND b.created_by=? AND b.factory_code=? AND b.status='entry_draft'
            ORDER BY m.batch_id
            """,String.class,batch.getBatchId(),batch.getFactoryCode(),batch.getCreatedBy(),batch.getFactoryCode());
        if (members.isEmpty()) return List.of();
        var index=new HashMap<Cell,Origin>();
        var local=new TreeMap<Integer,Origin>();
        Set<String> sheets=new HashSet<>(),ambiguous=new HashSet<>();
        for (String member:members) {
            var source=member.equals(batch.getBatchId())?batch:batches.selectById(member);
            var name=collection.sheetName(source);
            if (!sheets.add(name)) ambiguous.add(name);
            for (var data:excel.loadRawDataRows(source)) {
                int row=Integer.parseInt(data.get("__rowIndex__"));
                var origin=new Origin(new Source(member,source.getFileName(),row),data);
                index.put(new Cell(name,row),origin);
                if (member.equals(batch.getBatchId())) local.put(row,origin);
            }
        }
        index.keySet().removeIf(cell->ambiguous.contains(cell.sheet()));
        var offers=offers(batch);
        var headers=excel.loadPriceColumns(batch).stream().filter(p->"factory".equals(p.getRole()))
            .map(com.rsdp.dto.response.PriceColumnInfo::getHeader).toList();
        var ids=offers.values().stream().flatMap(List::stream).map(Offer::supply).distinct().toList();
        var prices=new HashMap<String,java.math.BigDecimal>();
        for(int i=0;i<ids.size();i+=500) {
            for(var sku:supplies.selectBatchIds(ids.subList(i,Math.min(i+500,ids.size()))))
                prices.put(sku.getRskuId(),sku.getFactoryPrice());
        }
        List<Advice> result=new ArrayList<>();
        local.forEach((row,origin)->{
            var data=origin.data();
            String name=EntryAttributes.field(data,"类别");
            if ("bundle".equals(data.get("__entryRole__"))) {
                var candidates=data.entrySet().stream().filter(e->e.getKey().startsWith("__formula__") && e.getKey().contains("价"))
                    .map(e->quantities(e.getValue(),row)).filter(v->!v.isEmpty()).distinct().toList();
                if (candidates.size()!=1 || !local.keySet().containsAll(candidates.getFirst().keySet())) {
                    result.add(new Advice(row,"bundle",name,List.of(),"数量或构成不明确，请手动选择明细"));
                    return;
                }
                var parts=candidates.getFirst().entrySet().stream().map(item->resolve(local.get(item.getKey()),item.getValue(),index,offers,prices,headers)).toList();
                String issue=parts.stream().anyMatch(p->p.issue()!=null)?"需先核对明细":null;
                if (issue==null && parts.stream().map(Part::supply).distinct().count()!=parts.size()) issue="重复供应，请核实数量";
                result.add(new Advice(row,"bundle",name,parts,issue));
            } else if (!links(data).isEmpty()) {
                var part=resolve(origin,1,index,offers,prices,headers);
                result.add(new Advice(row,"reference",name,List.of(part),part.issue()));
            }
        });
        return result;
    }

    void validate(ExcelImportBatch batch, Map<Integer,Component> choices, List<ProductEntryLedger.Input> groups) {
        if (choices==null || choices.isEmpty()) return;
        var remaining=new HashSet<>(choices.keySet());
        for(var draft:db.queryForList("SELECT unnest(source_rows) FROM product_entry_draft WHERE task_id=? AND state='done'",
            Integer.class,batch.getBatchId())) remaining.remove(draft);
        if (remaining.isEmpty()) return;
        var expected=new HashMap<Integer,Component>();
        for(var item:suggest(batch)) {
            if (!item.kind().equals("reference") || item.issue()!=null) continue;
            var part=item.parts().getFirst();
            expected.put(item.row(),new Component(0,1,part.supply(),part.version()));
        }
        for (var group:groups) {
            for (int row:group.rows()) {
                if (!remaining.remove(row)) continue;
                if (group.excluded() || group.rows().size()!=1 || !expected.containsKey(row)
                        || !expected.get(row).equals(choices.get(row)))
                    throw new BusinessException("第 "+row+" 行引用已变更或不唯一，请刷新核对");
            }
        }
        if (!remaining.isEmpty()) throw new BusinessException("引用行不属于本次来源");
    }
}
