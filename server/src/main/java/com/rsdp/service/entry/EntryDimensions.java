package com.rsdp.service.entry;

import com.rsdp.exception.BusinessException;
import com.rsdp.util.SizeSpecParser;
import com.rsdp.util.SizeSpecParser.SizeSpec;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;

/** 按语义拆分成品、可售规格和附属参数。原文由加密草稿和绘图证据保留。 */
record EntryDimensions(List<SizeSpec> products, List<Fact> facts) {
    record Fact(String kind, String raw, String sourceUnit, Integer widthMm, Integer depthMm, Integer heightMm,
                Integer minMm, Integer maxMm) {}
    private static final Pattern UNIT=Pattern.compile("(?i)毫米|厘米|米|(?<![a-z])(?:mm|cm|m)(?![a-z])");
    private static final Pattern RANGE=Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*[-~～至]\\s*(\\d+(?:\\.\\d+)?)");
    private static final Pattern NUMBER=Pattern.compile("\\d+(?:\\.\\d+)?");

    // 仅拆分带明确坐高/扶手高标签的括号，括号外的单位仍属于主体。
    private static final Pattern PARAMETER=Pattern.compile(
        "(?i)[(（]\\s*((?:座高|坐高|扶手高)\\s*[:：]?\\s*(\\d+(?:\\.\\d+)?)\\s*(?:mm|cm|m|毫米|厘米|米)?)\\s*[)）]");
    private static final Pattern AXES=Pattern.compile(
        "(?i)(?:W\\s*(\\d+(?:\\.\\d+)?)\\s*[*×x]\\s*D|L\\s*(\\d+(?:\\.\\d+)?)\\s*[*×x]\\s*W)"
        + "\\s*(\\d+(?:\\.\\d+)?)\\s*[*×x]\\s*H\\s*(\\d+(?:\\.\\d+)?)");
    private static final Pattern AMBIGUOUS_DH=Pattern.compile(
        "(?i)(?<![a-z0-9])D\\s*\\d+(?:\\.\\d+)?\\s*[*×x]\\s*H\\s*\\d");

    private static String normalizeAxes(String text) {
        return AXES.matcher(text).replaceAll(m -> (m.group(1)==null?m.group(2):m.group(1))
            +"×"+m.group(3)+"×"+m.group(4));
    }

    static String unit(String text) {
        var match=UNIT.matcher(Objects.toString(text,""));
        if (!match.find()) return null;
        return switch(match.group().toLowerCase(Locale.ROOT)) {
            case "厘米","cm" -> "cm";
            case "毫米","mm" -> "mm";
            default -> "m";
        };
    }

    private static int mm(String number,String unit) {
        try { return new BigDecimal(number).movePointRight("m".equals(unit)?3:"cm".equals(unit)?1:0).intValueExact(); }
        catch (ArithmeticException ex) { throw new BusinessException("尺寸精度不足整毫米，请核实"); }
    }

    private static String kind(String part) {
        if (part.matches(".*(定制|特订|订做|订制).*")) return "custom";
        if (part.matches(".*(包装|外箱|纸箱|装箱|箱规|(?i:carton|packag(?:ing|e)|packing)).*")) return "packing";
        if (part.matches(".*(座高|坐高|扶手高|拼接处|建议展开).*")) return "parameter";
        if (part.matches(".*(玻璃|坐垫|座垫|靠枕|抱枕|上架|下架|边柜|靠垫|脚踏尺寸|面板尺寸).*")) return "part";
        if (part.matches(".*(闭合|收起|收拢|打开|展开|外展|内收|合拢).*")) return "state";
        if (part.matches(".*(内尺寸|外尺寸|内空|内径).*")) return "innerOuter";
        return SizeSpecParser.isAuxiliaryDimension(part) ? "part" : "body";
    }

    static EntryDimensions fromRow(Map<String,String> row, Map<String,String> mapping,
                                   com.rsdp.dto.request.EntryTaskRequest.Specification spec) {
        String header = ExcelRowRules.mappedHeader(row, mapping, "dimensions");
        return parse(header == null ? null : row.get(header), spec == null ? null : spec.unit(),
            header, spec != null && spec.sharedPrice());
    }

    static EntryDimensions parse(String raw,String chosen,String header,boolean shared) {
        var products=new ArrayList<SizeSpec>();
        var facts=new ArrayList<Fact>();
        if (raw==null || raw.isBlank()) return new EntryDimensions(Collections.singletonList(null),facts);
        String fallback=chosen==null || chosen.isBlank()?unit(header):chosen;
        // 同一格同一行的装箱数量不能当成成品尺寸的第一轴。
        String separated=raw.replaceAll("((?:拆装|整装)\\s*(?:\\d+\\s*[张件箱套包]\\s*)+)(?=[WLwl]?\\d+\\s*[*×xX])","$1\n");
        String[] parts=separated.split("[\\r\\n；;，、]+|/\\s*(?=[\\p{IsHan}])|(?<=[\\dHh])\\s*(?=打开|闭合|外展尺寸|可定制|坐高|扶手高)");
        for (String piece:parts) {
            String part=java.text.Normalizer.normalize(piece,java.text.Normalizer.Form.NFKC).strip();
            if (part.isEmpty()) continue;
            String original=piece.strip();
            if (part.matches("^(拆装|整装|包装|装箱).*") && !part.matches(".*\\d\\s*[*×xX].*")) {
                facts.add(new Fact("packing",original,null,null,null,null,null,null));
                continue;
            }
            var parameter=PARAMETER.matcher(part);
            part=parameter.replaceAll("").strip();
            String baseUnit=unit(part);
            if (baseUnit==null) baseUnit=fallback;
            parameter.reset();
            while (parameter.find()) {
                String paramUnit=unit(parameter.group(1));
                if (paramUnit==null) paramUnit=baseUnit;
                facts.add(new Fact("parameter",parameter.group(1),paramUnit,null,null,
                    paramUnit==null?null:mm(parameter.group(2),paramUnit),null,null));
            }
            if (part.isBlank()) continue;
            String kind=kind(part);
            String u=unit(part);
            if (u!=null && "body".equals(kind) && chosen!=null && !chosen.isBlank() && !u.equals(chosen))
                throw new BusinessException("选择的单位与规格原文冲突，请核对尺寸");
            if (u==null) u=fallback;
            var range=RANGE.matcher(part);
            if (kind.equals("custom") && range.find() && u!=null) {
                facts.add(new Fact(kind,part,u,null,null,null,mm(range.group(1),u),mm(range.group(2),u)));
                continue;
            }
            // 完整的 W×D×H 已归一。单独的 D×H 可能缺宽度，也可能是圆形，不能当作空尺寸放行。
            String axes=normalizeAxes(part);
            if (kind.equals("body") && AMBIGUOUS_DH.matcher(axes).find())
                throw new BusinessException("尺寸中的 D 可能指直径或深度。请核实高度和单位，直径填 Φ直径×高度，深度请补齐宽×深×高");
            String numeric=axes.replaceFirst("^[^0-9ΦφФфØø⌀直]*","").replaceFirst("^直径","Φ");
            var specs=SizeSpecParser.parse(numeric);
            if (specs.isEmpty() && numeric.matches("(?i)\\d+(?:\\.\\d+)?\\s*(mm|cm|m|米|厘米|毫米)"))
                specs=List.of(new SizeSpec(numeric,null));
            if (specs.isEmpty()) specs=Collections.singletonList(SizeSpecParser.parseFirst(numeric));
            if (kind.equals("body") && numeric.matches(".*\\d.*[×*xX].*[×*xX].*")
                    && specs.stream().noneMatch(s -> s!=null && s.dimensions()!=null && s.dimensions().getH()!=null)
                    && !RANGE.matcher(numeric).find())
                throw new BusinessException("原文包含未能解析的三维，请核实尺寸、单位或拆分说明");
            for (var spec:specs) {
                var actual=spec==null || spec.dimensions()==null?u:spec.dimensions().getUnit();
                if (actual==null) actual=u;
                if (actual==null && spec!=null && spec.dimensions()!=null) {
                    facts.add(new Fact(kind,original,null,null,null,null,null,null));
                    if (kind.equals("body")) products.add(new SizeSpec(spec.sizeText(),null));
                    continue;
                }
                var normalized=SizeSpecParser.forEntry(spec,actual);
                var dim=normalized==null?null:normalized.dimensions();
                if (dim!=null && !"mm".equals(dim.getUnit())) throw new BusinessException("请核对尺寸单位");
                if (dim!=null && "body".equals(kind) && "m".equals(actual)
                        && java.util.stream.Stream.of(dim.getW(),dim.getD(),dim.getH())
                            .anyMatch(axis -> axis!=null && axis>=100_000))
                    throw new BusinessException("按米换算后成品尺寸达到 100 米，请核对原文单位，毫米请改为 mm");
                if (dim!=null && (chosen==null || chosen.isBlank()) && "cm".equals(actual) && unit(part)==null
                        && dim.getW()!=null && dim.getW()>=10000)
                    throw new BusinessException("按表头厘米换算后尺寸异常，建议核实本段是否为毫米");
                Integer width=dim==null?null:dim.getW();
                var scalar=NUMBER.matcher(part);
                if (kind.equals("parameter") && width==null && u!=null && scalar.find()) width=mm(scalar.group(),u);
                facts.add(new Fact(kind,original,actual,width,dim==null?null:dim.getD(),dim==null?null:dim.getH(),null,null));
                if (!kind.equals("body") || normalized==null) continue;
                if (dim!=null) {
                    boolean round=normalized.sizeText().startsWith("Φ");
                    String label=(round?"Φ":"")+dim.getW()+(round || dim.getD()==null?"":"×"+dim.getD())
                        +(dim.getH()==null?"":"×"+dim.getH())+" mm";
                    normalized=new SizeSpec(label,dim);
                }
                if (!products.contains(normalized)) products.add(normalized);
            }
        }
        if (products.size()>1 && !shared) throw new BusinessException("存在多种可选尺寸，请确认共价或拆分规格");
        if (products.isEmpty()) products.add(null);
        return new EntryDimensions(products,facts);
    }
}
