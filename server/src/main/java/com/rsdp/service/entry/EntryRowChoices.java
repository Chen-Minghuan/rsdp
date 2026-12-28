package com.rsdp.service.entry;

import com.rsdp.dto.request.EntryTaskRequest.Specification;
import com.rsdp.exception.BusinessException;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.regex.Pattern;

/** 说明行基于未继承的原件判断。续行只作为提示，只有人工确认才改变归属。 */
final class EntryRowChoices {
    private static final Pattern TITLE=Pattern.compile(
        "(?i)^(?:(?:W|L|长)\\s*[*×x]\\s*(?:D|W|宽)\\s*[*×x]\\s*(?:H|高)\\s*)?[（(]?(?:mm|cm|m|毫米|厘米|米)[)）]?$"
        +"|^.{1,40}系列(?:[（(].*[)）])?$|^(备注|说明|颜色库存|产品说明)[:：]?$|^以上.*|^\\d+[、.．].{5,}");
    private static final Pattern ACCESSORY=Pattern.compile("脚凳|脚踏|抱枕|靠枕|附件|配件");
    private EntryRowChoices() {}

    static void classify(List<Map<String,String>> rows,Map<String,String> mapping,Map<Integer,Specification> specs) {
        for (var row:rows) {
            if (!row.containsKey("__entrySection__") || row.containsKey("__hiddenOnly__")
                    || ExcelSheetLayout.isRepeatedHeaderRow(row)) continue;
            // 重新映射时按本次来源判定，上传阶段的默认映射不锁死行类型。
            row.remove("__productEvidence__");
            row.remove("__rowHint__");
            row.put("__entryRole__",EntrySheetFacts.role(row));
            int n=ExcelRowRules.resolveDisplayRowIndex(row,-1);
            Specification spec=specs==null?null:specs.get(n);
            var text=row.entrySet().stream().filter(e->!e.getKey().startsWith("__"))
                .map(Map.Entry::getValue).filter(StringUtils::hasText).map(String::strip).distinct().toList();
            boolean heading="heading".equals(row.get("__entryRole__")) || row.containsKey("__sourceRowType__");
            boolean title=text.size()==1 && TITLE.matcher(text.getFirst()).find();
            String code=ExcelRowFields.resolveRowExternalCode(row,mapping);
            boolean product=row.containsKey("__hasPicture__") || row.containsKey("__hasQuote__")
                || StringUtils.hasText(code) && !title && code.length()<=96 && !code.startsWith("备注");
            if (!product && !text.isEmpty() && (heading || title || ExcelRowRules.isNoteOrEmptyRow(row,mapping)
                    || text.size()==1 && text.getFirst().length()>80 && !text.getFirst().matches("(?s).*\\d\\s*[*×xX]\\s*\\d.*"))) {
                row.put("__rowHint__","note");
                if (spec!=null && "restore".equals(spec.rowAction())) {
                    row.put("__entryRole__","single");
                    row.put("__restored__","true");
                    row.remove("__sourceRowType__");
                } else row.put("__entryRole__","heading");
            } else if (product && !row.containsKey("__sourceRowType__")) {
                if (heading) row.put("__entryRole__","single");
                row.put("__productEvidence__","true");
            }
        }
    }

    static void link(List<Map<String,String>> rows,Map<String,String> mapping,Map<Integer,Specification> specs,
                     Collection<Integer> skipped) {
        Map<String,String> previous=null;
        for (var row:rows) {
            int index=ExcelRowRules.resolveDisplayRowIndex(row,-1);
            var choice=specs==null?null:specs.get(index);
            String action=choice==null?null:choice.rowAction();
            if ("heading".equals(row.get("__entryRole__")) || ExcelSheetLayout.isRepeatedHeaderRow(row)) {
                previous=null;
                continue;
            }
            String code=ExcelRowFields.resolveRowExternalCode(row,mapping);
            boolean candidate=false;
            if (!StringUtils.hasText(code) && previous!=null && !row.containsKey("__mergedProductGroup__")
                    && Objects.equals(previous.get("__entrySection__"),row.get("__entrySection__"))
                    && ExcelRowRules.resolveDisplayRowIndex(previous,-1)+1==index
                    && StringUtils.hasText(ExcelRowFields.resolveRowExternalCode(previous,mapping))
                    && !StringUtils.hasText(ExcelRowFields.resolveRowProductName(row,mapping))
                    && (StringUtils.hasText(ExcelRowRules.getMappedCellValue(row,mapping,"dimensions"))
                        || StringUtils.hasText(EntryAttributes.structure(row,mapping)))) {
                candidate=true;
                boolean accessory=row.entrySet().stream().anyMatch(e -> !e.getKey().startsWith("__") &&
                    e.getValue()!=null && e.getValue().length()<32 && ACCESSORY.matcher(e.getValue()).find());
                row.put("__rowHint__",accessory?"accessory":"continuation");
                row.put("__previousRow__",String.valueOf(index-1));
            }
            if ("join".equals(action) && !skipped.contains(index)) {
                if (choice.missingModel()) throw new BusinessException("第 "+index+" 行不能同时并入和独立建档");
                if (!candidate || skipped.contains(index-1)) throw new BusinessException("第 "+index+" 行上一款已变化，请重新选择归属");
                row.put("__join__","true");
            }
            previous=row;
        }
    }

    static void verify(Map<String,String> row,Map<String,String> mapping,Specification spec,int n) {
        var issues=new LinkedHashSet<String>();
        check(row,spec,ExcelRowFields.resolveRowExternalCode(row,mapping),issues,n);
        if (!issues.isEmpty()) throw new BusinessException(String.join("、",issues));
    }

    static void check(Map<String,String> row, Specification spec, String code, Set<String> issues,int n) {
        boolean pending=spec!=null && spec.pendingModel(), missing=spec!=null && spec.missingModel();
        if (row.containsKey("__join__")) return;
        if (row.containsKey("__previousRow__") && (spec==null || !"independent".equals(spec.rowAction())))
            issues.add("第 "+n+" 行请确认并入上一款、独立建档或跳过");
        if (!StringUtils.hasText(code)) {
            if (pending || !missing) issues.add("第 "+n+" 行未提供厂家型号，请确认独立建档或补充型号");
        } else if (missing) issues.add("第 "+n+" 行已有型号，请核实原号或选择厂号待校正");
    }
}
