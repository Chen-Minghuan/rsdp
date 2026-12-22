package com.rsdp.service.entry;

import com.rsdp.entity.FactoryMaster;
import java.util.*;
import java.util.regex.Pattern;

/** 仅采信文件内标题和显式厂商字段，不按文件名、产品型号或相似图片推断。 */
final class EntryFactoryMatcher {
    private static final Pattern LABEL = Pattern.compile("^(?:生产厂家|生产工厂|制造商|工厂|供货商|供应商|厂商|厂家|公司)(?:名称|代码|编码|编号)?(?:[：:](.*))?$");

    static String match(List<Map<Integer,String>> rows, int header, List<FactoryMaster> factories) {
        Set<String> evidence = new HashSet<>();
        Set<String> titles = new HashSet<>();
        Set<Integer> columns = new HashSet<>();
        for (int i=0; i<rows.size(); i++) {
            var row = rows.get(i);
            for (var cell : row.entrySet()) {
                String text = normalize(cell.getValue());
                if (text.isEmpty()) continue;
                if (i > header) {
                    if (columns.contains(cell.getKey())) evidence.add(text);
                    continue;
                }
                var label = LABEL.matcher(text);
                if (label.matches()) {
                    if (label.group(1)!=null && !label.group(1).isBlank()) evidence.add(label.group(1));
                    else if (i==header) columns.add(cell.getKey());
                    else evidence.add(normalize(row.get(cell.getKey()+1)));
                }
                titles.add(text.replaceFirst("[（(](?:19|20)\\d\\d年?(?:产品)?报价(?:单|表)?[）)]$",""));
                titles.add(text.replaceFirst("(?:产品)?(?:报价单|报价表|价格表|产品目录)$",""));
            }
        }
        evidence.remove("");
        Set<String> matches = new HashSet<>();
        for (String value : evidence) {
            boolean found = false;
            for (var factory : factories) {
                if (value.equals(normalize(factory.getFactoryCode())) || value.equals(normalize(factory.getFactoryName()))) {
                    matches.add(factory.getFactoryCode());
                    found = true;
                }
            }
            if (!found) return null;
        }
        for (var f : factories) {
            String name = normalize(f.getFactoryName());
            if (name.length()>=3 && titles.contains(name)) matches.add(f.getFactoryCode());
        }
        return matches.size()==1 ? matches.iterator().next() : null;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.replaceAll("[\\s　]+","").toUpperCase(Locale.ROOT);
    }
}
