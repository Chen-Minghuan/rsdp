package com.rsdp.service.entry;

import com.rsdp.dto.request.*;
import com.rsdp.dto.response.BookTextAdvice;
import com.rsdp.exception.BusinessException;
import com.rsdp.service.ai.BookTextClient;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

import static com.rsdp.service.entry.SingleEntryService.owner;

/** 从锁定的两份草稿重建最小证据集。没有关联、预选或商品写权限。 */
@Component
@RequiredArgsConstructor
class EntryBookText {
    private final JdbcTemplate db;
    private final ProductEntryLedger ledger;
    private final PdfEntryAccess access;
    private final SingleProductWriter writer;
    private final BookTextClient client;
    private static final String SIZE_TRIPLE="\\d{2,4}[x×*]\\d{2,4}[x×*]\\d{2,4}(?:[/-]\\d{2,4})?(?:H|mm|cm)?";
    private static final Pattern SIZE_IN_MATERIAL=Pattern.compile("(?i)(?:"
        + SIZE_TRIPLE+"(?:\\(此尺寸有误差\\))?|内尺寸:?"+SIZE_TRIPLE+"外展尺寸:?"+SIZE_TRIPLE
        + "|\\d{1,2}(?:\\.\\d{1,2})?米)");
    private static final Pattern PRIVATE=Pattern.compile(
        "(?i)价|金额|成本|折扣|税|客户|姓名|买家|收件|联系|电话|微信|地址|订单|收货|公司|工厂|供应商|备注|先生|女士|手机|元|[￥¥$@]"
            + "|https?|phone|address|client|customer|email|price|cost|RMB|CNY|USD|EUR|HKD"
            + "|[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}"
            + "|\\d(?:[ ()+./,、—_-]*\\d){6}"
            + "|\\d\\s*(?:/|每|一)\\s*(?:套|件|个|张|把|组|款|只|台|箱|米|平方|平米|对|块|位|pcs?\\b|sets?\\b|units?\\b)");

    BookTextAdvice compare(EntryTaskRequest form,BookTextRequest request,Set<String> prices) {
        var link=form.book();
        String id=form.settings().getBatchId(),factory=form.settings().getDefaultFactoryCode();
        if (link==null || link.revision()!=request.pdfRevision() || factory==null
                || new HashSet<>(request.candidates()).size()!=request.candidates().size())
            throw new BusinessException(409,"请保存当前同厂联合草稿后重试");
        ledger.editable(link.task(),owner(),request.pdfRevision());
        var book=access.read(link.task());
        if (!Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS (SELECT FROM product_entry_task p JOIN product_entry_task x ON x.factory_code=p.factory_code
              JOIN entry_file_factory f ON f.factory_code=p.factory_code AND f.file_hash=?
              WHERE p.task_id=? AND x.task_id=? AND p.factory_code=? AND x.source_kind='excel' AND p.source_kind='pdf')
            """,Boolean.class,book.hash(),link.task(),id,factory)))
            throw new BusinessException(403,"仅限已保存的同厂画册");
        var rows=db.queryForList("""
            SELECT payload_cipher FROM product_entry_draft WHERE task_id=? AND ?=ANY(source_rows)
              AND state IN ('ready','failed','blocked') AND target_id IS NULL
            """,String.class,id,request.row());
        if (rows.size()!=1 || form.references()!=null && form.references().containsKey(request.row()))
            throw new BusinessException("请选择未入库且未复用的原行");
        var row=ledger.open(rows.getFirst(),ExcelAiImportService.EntryRows.class).values().stream()
            .filter(r->ExcelRowRules.resolveDisplayRowIndex(r,-1)==request.row()).findFirst()
            .orElseThrow(()->new BusinessException("原行已排除"));
        var facts=sheet(row,form.settings().getMapping(),prices);
        var candidates=new LinkedHashMap<UUID,Map<String,String>>();
        for (var key:request.candidates()) {
            var payload=db.queryForList("""
                SELECT payload_cipher FROM product_entry_draft WHERE task_id=? AND draft_id=?
                  AND state IN ('ready','failed') AND target_id IS NULL AND (joined_by IS NULL OR joined_by=?)
                """,String.class,link.task(),key,id);
            if (payload.isEmpty()) throw new BusinessException(409,"候选不可用，请刷新画册");
            var c=ledger.open(payload.getFirst(),PdfEntry.Candidate.class);
            writer.checkScope(c.form(),null,null);
            if (c.form().variants().stream().anyMatch(v->!v.quotes().isEmpty() || !v.bundles().isEmpty() || !v.parts().isEmpty()))
                throw new BusinessException("仅允许无报价和组合引用的画册候选");
            var data=new TreeMap<String,String>();
            put(data,"型号",c.model());
            put(data,"品名",c.form().productName());
            if (c.form().materialTags()!=null) put(data,"材质",String.join("、",c.form().materialTags()));
            int i=0;
            for (var v:c.form().variants()) {
                if (++i>8) break;
                var hint=originalHint(book,c,v);
                if (!"默认规格".equals(v.name())) put(data,"规格"+i,v.name());
                if (v.size()!=null && !v.size().isBlank()) put(data,"尺寸"+i,v.size()+Objects.toString(v.unit(),""));
                else if (hint!=null && hint.size()!=null) put(data,"尺寸"+i,hint.size()+Objects.toString(hint.unit(),"单位待核"));
                put(data,"材质"+i,v.material());
                if (hint!=null) put(data,"材质"+i,hint.material());
            }
            if (!data.isEmpty()) candidates.put(key,data);
        }
        return client.compare(id,request.row(),facts,candidates);
    }

    // 仅用源摘要在当前页唯一反查解析器的结构化提示，绝不发送原文或工作区内容。
    private static PdfEntry.Hint originalHint(PdfEntry.Book book,PdfEntry.Candidate c,SingleEntry.Variant v) {
        if (v.source()==null) return null;
        var matches=new ArrayList<PdfEntry.Hint>();
        for (var page:book.pages()) {
            if (!c.pages().contains(page.number())) continue;
            for (var h:page.hints()) {
                if (h.raw()==null || h.raw().isBlank()) continue;
                String source="PDF P"+page.number()+" · "+h.raw().substring(0,Math.min(240,h.raw().length()));
                if (source.equals(v.source())) matches.add(h);
            }
        }
        return matches.size()==1?matches.getFirst():null;
    }

    static Map<String,String> sheet(Map<String,String> row,Map<String,String> mapping,Set<String> prices) {
        var facts=new TreeMap<String,String>();
        var allowed=Map.of("externalCode","型号","productName","品名","dimensions","尺寸",
            "materialTags","材质","sizeCode","规格");
        for (var h:row.keySet()) {
            String mapped=mapping==null?null:mapping.get(h);
            if (mapped==null || h.startsWith("__") || prices.contains(h)) continue;
            String header=Normalizer.normalize(h,Normalizer.Form.NFKC).strip();
            var keys=Arrays.asList(mapped.split(","));
            boolean combined=keys.contains("externalCode") && keys.contains("productName");
            // 只放行已核对的双语表头，不扩大备注、材质等其他列的外发范围。
            if (combined && header.matches("(?i)型号品名\\s+ITEM\\s+NO\\s*/\\s*DESCRIPTION")) header="型号品名";
            if (keys.equals(List.of("dimensions")) &&
                header.matches("(?i)产品尺寸\\(毫米\\)\\s+W\\*D\\*H\\s+SIZE\\s*\\(MM\\)")) header="产品尺寸";
            if (PRIVATE.matcher(header).find() ||
                !header.matches("(?i).*(型号|货号|编号|款号|品名|名称|系列|尺寸|规格|材质|材料|model|size|name|material|sku).*")) continue;
            if (combined) {
                putIdentity(facts,row.get(h));
                continue;
            }
            for (String key:keys) {
                if (!allowed.containsKey(key)) continue;
                boolean series="productName".equals(key) && header.matches("系列(名|名称)?");
                put(facts,series?"系列":allowed.get(key),row.get(h));
            }
        }
        return facts;
    }

    // 整格先过隐私过滤，不能把被拒绝的价格或电话切开后再尝试发送。
    private static void putIdentity(Map<String,String> facts,String raw) {
        if (raw==null || raw.length()>80) return;
        raw=Normalizer.normalize(raw,Normalizer.Form.NFKC).strip();
        if (ExcelRowFields.modelLineBreak(raw)>0) raw=raw.replaceFirst("[ \\t]*\\R[ \\t]*"," ");
        String value=clean(raw);
        if (value==null) return;
        var row=Map.of("型号品名",value);
        var mapping=Map.of("型号品名","externalCode,productName");
        String code=ExcelRowFields.resolveRowExternalCode(row,mapping);
        String name=ExcelRowFields.resolveRowProductName(row,mapping);
        if (code!=null && code.matches("(?=.*[0-9])[a-zA-Z0-9][a-zA-Z0-9_-]{1,30}")
                && name!=null && name.matches("[A-Za-z]{0,16}\\p{IsHan}.*")) {
            put(facts,"型号",code);
            put(facts,"品名",name);
        } else {
            put(facts,"品名",value);
        }
    }

    private static String clean(String raw) {
        if (raw==null || raw.length()>80) return null;
        String value=Normalizer.normalize(raw,Normalizer.Form.NFKC).strip();
        if (value.isBlank() || PRIVATE.matcher(value).find() || !value.matches("[\\p{IsHan}a-zA-Z0-9 ×*./()、,+_—-]+")) return null;
        return value;
    }

    // 与管理端保持一致。仅排除明显错列的值，不推断材质、报价档位或单位。
    static boolean sizeInMaterial(String raw) {
        return raw!=null && SIZE_IN_MATERIAL.matcher(
            Normalizer.normalize(raw,Normalizer.Form.NFKC).replaceAll("\\s+","")).matches();
    }

    private static void put(Map<String,String> out,String key,String raw) {
        if (key.startsWith("材质") && sizeInMaterial(raw)) return;
        String value=clean(raw);
        if (value==null) return;
        if (key.startsWith("尺寸") && !value.matches("(?i).*\\d\\s*[x×*]\\s*\\d.*")) return;
        if (value.matches("[0-9. ]+") && !"型号".equals(key)) return;
        out.putIfAbsent(key,value);
    }
}
