package com.rsdp.service.entry;

import com.rsdp.dto.request.PdfEntry.Asset;
import com.rsdp.dto.request.PdfEntry.Hint;

import java.util.*;
import java.util.regex.Pattern;

/** 只对具有行结构的规格表按行提取。几何位置只产生原图线索，绝不指定商品主图。 */
final class PdfTableHints {
    private static final String N="(\\d+(?:\\.\\d+)?)";
    private static final Pattern AXES=Pattern.compile("(?i)(?<![a-z0-9])W\\h*"+N+
        "\\h*[*×x✕]?\\h*D\\h*"+N+"\\h*[*×x✕]?\\h*H\\h*"+N+"\\h*(mm|cm|毫米|厘米|米|m)?(?![a-z0-9])");
    private static final Pattern COLOR=Pattern.compile("(?i)(?:标配颜色|颜色|色号|色卡|colou?r)\\h*[:：#]?\\h*([A-Z]{1,8}[-/]?\\d{2,8})(?![a-z0-9])");
    private static final Pattern SWATCH=Pattern.compile("(?i)(?<![A-Z0-9])([A-Z]{1,6}-\\d{2,8})(?:\\h+([\\p{IsHan}]{1,6}色?|灰|白|黑))?");
    private static final Pattern NUMBERED=Pattern.compile("^\\d{1,4}[、.．]?\\h+(.+)$");
    private static final Pattern MODEL_COLUMN=Pattern.compile("(?i)(?:产品型号|型号|货号|款号|产品编号|model)");
    private static final String CODE="([A-Z0-9][A-Z0-9_./-]{1,39})";
    private static final Pattern BEFORE_NAME=Pattern.compile("(?i)^"+CODE+"\\h+(.+)$");
    private static final Pattern AFTER_NAME=Pattern.compile("(?i)^(.+)\\h+"+CODE+"$");

    record Table(List<Hint> items, String remainder) {}

    private PdfTableHints() {}

    static String modelText(String raw) {
        // 保持 UTF-16 偏移不变，后续仍从原文截取证据。
        String masked=AXES.matcher(raw).replaceAll(m -> " ".repeat(m.group().length()));
        return COLOR.matcher(masked).replaceAll(m -> " ".repeat(m.group().length()));
    }

    static String[] dimensions(String raw) {
        var axes=AXES.matcher(raw);
        return axes.find()?new String[]{axes.group(1)+"×"+axes.group(2)+"×"+axes.group(3),axes.group(4)}:null;
    }

    static Table rows(String raw,List<Asset> images,Map<String,Float> baselines) {
        var lines=raw.lines().map(String::strip).toList();
        String header=lines.stream().filter(s->s.contains("名称") && (s.contains("规格") || s.contains("尺寸")))
            .findFirst().orElse("");
        if (header.isEmpty()) return new Table(List.of(),raw);
        var modelHeader=MODEL_COLUMN.matcher(header);
        boolean modelColumn=modelHeader.find(), colorColumn=header.contains("颜色") || header.contains("色号");
        boolean modelFirst=modelColumn && modelHeader.start()<header.indexOf("名称");
        var result=new ArrayList<Hint>();
        var remaining=new StringJoiner("\n");
        for (String line:lines) {
            if (line.equals(header)) continue;
            var axes=AXES.matcher(line);
            if (!axes.find()) {
                remaining.add(line);
                continue;
            }
            String prefix=line.substring(0,axes.start()).strip();
            var numbered=NUMBERED.matcher(prefix);
            if (numbered.matches() && (header.contains("序号") || !modelColumn)) prefix=numbered.group(1);
            String code=null;
            if (modelColumn) {
                var item=(modelFirst?BEFORE_NAME:AFTER_NAME).matcher(prefix);
                if (!item.matches()) {
                    remaining.add(line);
                    continue;
                }
                code=item.group(modelFirst?1:2);
                prefix=item.group(modelFirst?2:1);
            }
            if (prefix.length()>48 || !prefix.matches(".*\\p{IsHan}.*") || MODEL_COLUMN.matcher(prefix).find()) {
                remaining.add(line);
                continue;
            }
            var swatch=SWATCH.matcher(line.substring(axes.end()));
            String color=colorColumn && swatch.find()?swatch.group().strip():null;
            String size=axes.group(1)+"×"+axes.group(2)+"×"+axes.group(3);
            String evidence=prefix+" "+axes.group().strip()+(color==null?"":" "+color);
            result.add(new Hint(code,prefix,size,axes.group(4),color,null,evidence,aligned(baselines.get(prefix),images)));
            if (result.size()==64) break;
        }
        return new Table(result,remaining.toString());
    }

    private static Integer aligned(Float y,List<Asset> images) {
        if (y==null || images.size()<2) return null;
        Integer only=null;
        for (int i=0;i<images.size();i++) {
            var matrix=images.get(i).matrix();
            if (matrix==null || matrix.size()<10 || Math.abs(matrix.get(9)-y)>.038) continue;
            if (only!=null) return null;
            only=i;
        }
        return only;
    }
}
