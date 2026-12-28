package com.rsdp.service.entry;

import com.rsdp.dto.request.EntryTaskRequest;
import com.rsdp.exception.BusinessException;

import java.util.*;

/** 只对本次勾选的加密草稿计算摘要，不从页面显示文本反推金额或规格。 */
record EntryReview(int row, String model, int variants, List<String> dimensions, List<String> parameters,
                   Map<String,String> amounts, Map<String,String> revisions, List<Integer> imageSources) {
    static List<EntryReview> describe(ExcelAiImportService.EntryRows input, EntryTaskRequest form,
                                      List<String> prices) {
        var mapping=ExcelHeaderMapping.sanitizeMapping(form.settings().getMapping());
        var result=new ArrayList<EntryReview>();
        for (var row:input.values()) {
            int n=ExcelRowRules.resolveDisplayRowIndex(row,-1);
            var spec=form.specifications()==null?null:form.specifications().get(n);
            EntryRowChoices.verify(row,mapping,spec,n);
            var plan=EntryVariantPlan.evaluate(row,mapping,spec,prices);
            var sizes=plan.products().stream().filter(Objects::nonNull).map(s ->
                s.dimensions()==null?s.sizeText()+"（未换算）":s.sizeText()).toList();
            var parameters=plan.facts().stream().filter(f -> "parameter".equals(f.kind())).map(f ->
                f.raw()+(f.heightMm()==null?"":" → "+f.heightMm()+" mm")).toList();
            var amounts=new LinkedHashMap<String,String>();
            var revisions=new LinkedHashMap<String,String>();
            if (spec==null || !spec.omitQuote()) {
                String missing=EntryAmounts.missing(row,prices);
                if (missing!=null && !EntryAmounts.byComponents(row,prices,spec)) throw new BusinessException("第 "+n+" 行"+missing);
                for (String header:prices) {
                    String issue=ExcelPriceRules.entryPriceIssue(row,header);
                    if (issue!=null) throw new BusinessException("第 "+n+" 行"+issue);
                    var value=ExcelPriceRules.parseEntryPrice(row.get(header));
                    if (value==null) continue;
                    amounts.put(header,value.toPlainString());
                    if (row.containsKey("__manual__"+header))
                        revisions.put(header,row.get("__manual__"+header));
                }
            }
            var sources=new LinkedHashSet<Integer>();
            if (spec!=null && spec.pictures()!=null && input.sharedPhotos()!=null)
                spec.pictures().forEach((hash,pic) -> {
                    var source=input.sharedPhotos().get(hash);
                    if (source!=null && ("style".equals(pic.role()) || !pic.targets().isEmpty())) sources.add(source);
                });
            result.add(new EntryReview(n,ExcelRowFields.resolveRowExternalCode(row,mapping),plan.products().size(),sizes,parameters,
                amounts,revisions,List.copyOf(sources)));
        }
        return result;
    }
}
