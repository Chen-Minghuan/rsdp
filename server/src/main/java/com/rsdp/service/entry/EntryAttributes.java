package com.rsdp.service.entry;

import java.util.*;
import java.util.regex.Pattern;

/** 属性依据真实列与原始内容，价格、图片位置与行号均不参与规格身份。 */
final class EntryAttributes {
    private static final Pattern TOP=Pattern.compile("(?:台面|面板|桌面)\\s*[:：]\\s*([^\\r\\n；;]+)|([^\\r\\n；;]{1,48}(?:台面|桌面))");
    private static final Pattern MODEL=Pattern.compile("(?i)(?<![a-z0-9])[a-z]{1,10}[-_][a-z0-9_-]*\\d[a-z0-9_-]*");
    static String model(String text) {
        var matcher=MODEL.matcher(Objects.toString(text,""));
        return matcher.find()?matcher.group().toUpperCase(Locale.ROOT):null;
    }
    static String field(Map<String,String> row,String keyword) {
        return row.entrySet().stream().filter(e -> !e.getKey().startsWith("__") && e.getKey().contains(keyword))
            .map(Map.Entry::getValue).filter(Objects::nonNull).map(String::strip).filter(x -> !x.isEmpty()).findFirst().orElse("");
    }
    private static final Pattern LABELLED=Pattern.compile("(?m)^\\h*(?:厂家|产品)?型号\\h*[:：]\\h*([^\\s,，;；]*)");
    private static final Pattern NAME=Pattern.compile("(?m)^\\h*(?:品名|产品名称)\\h*[:：]\\h*([^\\r\\n]+)");

    record Labelled(String code,String name) {}

    /** 先读整格标签，避免分隔符截断型号，空型号也不能取下一行的图布或品名。 */
    static Labelled labelled(String raw) {
        if (raw==null) return null;
        var found=LABELLED.matcher(raw);
        if (!found.find()) return null;
        var name=NAME.matcher(raw);
        return new Labelled(found.group(1).isBlank()?null:found.group(1),name.find()?name.group(1).strip():null);
    }

    static String description(Map<String,String> row, Map<String,String> mapping) {
        var parts=new LinkedHashSet<String>();
        mapping.forEach((h,f)->{
            String text=Objects.toString(row.get(h),"").strip();
            if (text.isEmpty()) return;
            if (ExcelHeaderMapping.mapsField(f,"description") || ExcelHeaderMapping.mapsField(f,"materialTags")
                    || ExcelHeaderMapping.mapsField(f,"externalCode") && LABELLED.matcher(text).find()
                    || ExcelHeaderMapping.mapsField(f,"dimensions") && text.matches("(?s).*(拆装|整装|包装|装箱).*"))
                parts.add(h+" · "+text);
        });
        return parts.isEmpty()?null:String.join("\n",parts);
    }

    static String name(Map<String,String> row,String mapped,String file) {
        String type=field(row,"类别");
        String combined=field(row,"型号");
        boolean combinedName=row.keySet().stream().anyMatch(h->h.contains("型号") && h.contains("品名") && !h.startsWith("__"));
        if (mapped!=null && !mapped.isBlank() && !mapped.equals(combined) && !LABELLED.matcher(mapped).find())
            return mapped.strip().replaceAll("\\s+"," ");
        var labelled=labelled(combined);
        if (labelled!=null) {
            if (labelled.name()!=null) return labelled.name();
            String prefix=type.length()>24?"":type;
            return (prefix+" "+Objects.toString(labelled.code(),"")).strip();
        }
        String raw=combinedName || mapped==null || mapped.isBlank()?combined:mapped;
        if (raw.contains("\n") && model(raw)!=null) {
            String[] parts=MODEL.matcher(raw).replaceAll("").split("\\R");
            for (String part:parts) {
                if (part.matches(".*(沙发|床|桌|椅|凳|柜|镜|架|几|茶台|茶盘|茶车|屏风).*")) return part.strip();
            }
        }
        if ("bundle".equals(row.get("__entryRole__")) && !type.isEmpty()) return type;
        String label=MODEL.matcher(raw).replaceAll("")
            .replaceAll("^[\\s/|、-]+|[\\s/|、-]+$","").replaceAll("\\s+"," ");
        if (label.matches(".*[\\p{IsHan}].*") && label.length()<80 && !label.matches("^(高配|低配|标配|标准版|原版复刻)$")) return label;
        if (mapped!=null && !mapped.isBlank() && !mapped.equals(field(row,"型号")) && model(mapped)==null) return mapped;
        if (!type.isEmpty() && type.length()<=24) return type;
        String config=field(row,"配置")+field(row,"材质");
        var part=Pattern.compile("(茶车|茶盘|花架|博古架|主椅|客椅|茶台|茶桌)").matcher(config);
        if (part.find()) return part.group(1);
        var suffix=Pattern.compile("(茶几|座椅|餐椅|沙发|茶桌|餐桌|柜体|书桌|床)\\.xlsx?$").matcher(Objects.toString(file,""));
        return suffix.find()?suffix.group(1):null;
    }
    static Map<String,String> formulas(Map<String,String> row) {
        var result=new LinkedHashMap<String,String>();
        row.forEach((key,value) -> {
            if (key.startsWith("__formula__")) {
                String header=key.substring("__formula__".length());
                result.put(header,row.containsKey("__checked__"+header)?"已核算":row.containsKey("__sum__"+header)?"合计":"待核算");
            }
        });
        return result;
    }

    static String structure(Map<String,String> row,Map<String,String> mapping) {
        return mapping.entrySet().stream().filter(e -> "variantDisplayName".equals(e.getValue()))
            .sorted(Map.Entry.comparingByKey()).map(e->row.get(e.getKey())).filter(Objects::nonNull)
            .map(v -> v.strip().replaceAll("\\s+"," ")).filter(v->!v.isBlank() && !v.equals("/") && v.length()<=64)
            .distinct().collect(java.util.stream.Collectors.joining(" · "));
    }

    static String rowTier(Map<String,String> row) {
        String material=field(row,"材质").replaceAll("\\s+"," ");
        if (material.matches(".*(面料|皮|布艺|羊毛|马毛|藤编|棉麻).*") && !material.contains("木皮") && material.length()<=100)
            return material;
        return null;
    }

    static boolean conditional(Map<String,String> row) {
        return row.entrySet().stream().filter(e->!e.getKey().startsWith("__")
            && (e.getKey().contains("价") || e.getKey().contains("尺寸"))).map(Map.Entry::getValue)
            .filter(Objects::nonNull).anyMatch(v -> v.matches("(?s).*(元[/／]?(平方|平方米|㎡|米)|按业务员报价|另询|另议).*"));
    }

    static String finish(Map<String,String> row) {
        for (var e:row.entrySet()) {
            if (e.getKey().startsWith("__") || e.getValue()==null) continue;
            String header=e.getKey().replaceAll("\\s+","");
            String value=e.getValue().strip();
            if (header.matches(".*(材质|台面|面板|配置).*")) {
                var m=TOP.matcher(value);
                if (m.find()) {
                    String label=Objects.requireNonNullElse(m.group(1),m.group(2)).strip();
                    if (label.length()<=64) return label;
                }
                if (header.matches(".*(台面|面板|配置).*") && value.length()<=64 && !value.isBlank()) return value;
            }
            if (header.contains("材质") && (value.contains("木皮") || value.contains("木饰面")) && value.length()<=64) return value;
            if (header.contains("型号")) {
                var m=Pattern.compile("[（(]([^）)]{1,24})[）)]").matcher(value);
                if (m.find() && m.group(1).matches(".*(石|板|木|玻璃|金属|柜).*")) return m.group(1);
            }
        }
        return null;
    }
    // 仅留原表标识。组合色号保持原文，不推断多张图片与各色号的对应顺序。
    static String swatchCode(Map<String,String> row) {
        return row.entrySet().stream()
            .filter(e -> !e.getKey().startsWith("__") && !"颜色".equals(e.getKey().strip())
                && ExcelMergedPictures.isSwatchCodeHeader(e.getKey()))
            .map(Map.Entry::getValue).filter(Objects::nonNull).map(String::strip)
            .filter(value -> !value.isEmpty() && !value.startsWith("="))
            .findFirst().orElse(null);
    }

    static List<String> colors(Map<String,String> row) {
        return row.entrySet().stream().filter(e -> !e.getKey().startsWith("__") && e.getKey().contains("颜色"))
            .map(Map.Entry::getValue).filter(Objects::nonNull).flatMap(x -> Arrays.stream(x.split("[、/，,;；\\n]")))
            .map(String::strip).filter(x -> !x.isBlank()).distinct().toList();
    }
    static Map<String,String> inherited(Map<String,String> row) {
        var result=new LinkedHashMap<String,String>();
        row.forEach((key,value) -> { if (key.startsWith("__mergedFrom__")) result.put(key.substring("__mergedFrom__".length()),value); });
        return result;
    }
}
