package com.rsdp.service.entry;

import com.rsdp.exception.BusinessException;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellReference;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.regex.Pattern;

/** 只核对报价的算术依赖。POI 还原共享公式的相对引用，不调用 Excel 公式执行器。 */
final class EntrySheetFacts {
    private static final Pattern TERM = Pattern.compile("(?i)\\$?[A-Z]{1,3}\\$?[1-9]\\d{0,6}|\\d+(?:\\.\\d+)?");
    private static final Pattern TOTAL = Pattern.compile("(?i)SUM\\((\\$?[A-Z]{1,3}\\$?\\d+):(\\$?[A-Z]{1,3}\\$?\\d+)\\)");
    private static final Pattern LINK=Pattern.compile("'?\\[\\d+]([^'!\\[\\]]+)'?!\\$?([A-Z]{1,3})\\$?([1-9]\\d{0,6})");
    private final Sheet sheet;
    private Map<String,Map<String,BigDecimal>> peers=Map.of();

    // 只读取同一批内唯一同名工作表已经核算过的数值，不访问原始外部路径。
    static Map<String,BigDecimal> numbers(Sheet sheet) {
        var result=new HashMap<String,BigDecimal>();
        var facts=new EntrySheetFacts(sheet);
        for (Row row:sheet) for (Cell cell:row) {
            if (cell.getCellType()!=CellType.NUMERIC && cell.getCellType()!=CellType.FORMULA) continue;
            if (result.size()>=100000) throw new BusinessException("引用单元格数量超出限制");
            try { result.put(cell.getAddress().formatAsString(),facts.value(cell,new HashSet<>())); }
            catch (RuntimeException ignored) { /* 无法独立验证的引用不能作为依据。 */ }
        }
        return result;
    }

    Map<Integer,List<String>> crossChecks(Map<String,Map<String,BigDecimal>> sources) {
        peers=sources;
        var results=new HashMap<Integer,List<String>>();
        for (Row row:sheet) for (Cell cell:row) {
            if (cell.getCellType()!=CellType.FORMULA) continue;
            try {
                BigDecimal checked=value(cell,new HashSet<>());
                if (checked.signum()>0 && !TOTAL.matcher(cell.getCellFormula()).matches())
                    results.computeIfAbsent(row.getRowNum()+1,k->new ArrayList<>()).add(cell.getAddress().formatAsString());
            } catch (RuntimeException ignored) { /* 未解决的依赖保持待核实。 */ }
        }
        return results;
    }
    private final Map<String,BigDecimal> verified = new HashMap<>();
    private int budget = 100000;

    EntrySheetFacts(Sheet sheet) {
        this.sheet = sheet;
    }

    static Set<String> inspect(byte[] bytes, int index, Map<Integer,String> headers, List<Map<String,String>> rows,
                               List<com.rsdp.dto.response.PriceColumnInfo> columns) {
        try (var book = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            var facts = new EntrySheetFacts(book.getSheetAt(index));
            Set<String> hidden=new HashSet<>();
            headers.forEach((col,key)->{ if (facts.sheet.isColumnHidden(col)) hidden.add(key); });
            Map<Integer,String> amounts=new HashMap<>();
            var priceNames=new HashSet<String>();
            for (var p:columns) if (!"none".equals(p.getRole()) || Boolean.TRUE.equals(p.getManualOnly()))
                priceNames.add(p.getHeader());
            headers.forEach((col,h) -> { if (priceNames.contains(h) && !hidden.contains(h)) amounts.put(col,h); });
            for (var row : rows) {
                int physical=Integer.parseInt(row.get("__rowIndex__"))-1;
                EntryAmounts.read(facts.sheet.getRow(physical),amounts,row);
                facts.annotate(physical, headers, row);
                if (!hidden.isEmpty() && row.entrySet().stream().noneMatch(e -> !e.getKey().startsWith("__")
                    && !hidden.contains(e.getKey()) && e.getValue()!=null && !e.getValue().isBlank()))
                    row.put("__hiddenOnly__","true");
            }
            return hidden;
        } catch (Exception ex) {
            throw new BusinessException("无法核对工作表公式，请检查原文件", ex);
        }
    }

    void annotate(int index, Map<Integer,String> headers, Map<String,String> values) {
        Row row = sheet.getRow(index);
        if (row == null) return;
        for (Cell cell : row) {
            String header = headers.get(cell.getColumnIndex());
            if (header == null || cell.getCellType()!=CellType.FORMULA) continue;
            String address = cell.getAddress().formatAsString();
            values.put("__cell__"+header,address);
            values.put("__formula__"+header, address);
            try {
                if (cell.getCachedFormulaResultType()==CellType.NUMERIC && values.get(header)!=null && values.get(header).matches("[0-9,.]+")
                        && BigDecimal.valueOf(cell.getNumericCellValue()).compareTo(new BigDecimal(values.get(header).replace(",","")))==0)
                    values.put("__numericCache__"+header,address);
                String expression = cell.getCellFormula();
                values.put("__formula__"+header, expression);
                if (TOTAL.matcher(expression).matches()) {
                    values.put("__sum__"+header, address);
                    continue;
                }
                BigDecimal checked = value(cell, new HashSet<>());
                if (checked.signum()>0 && new BigDecimal(values.get(header).replace(",","")).compareTo(checked)==0)
                    values.put("__checked__"+header, address);
            } catch (RuntimeException ignored) {
                // 缺系数、外部依赖、无缓存和不支持的运算均保留为待核公式。
            }
        }
    }

    private BigDecimal value(Cell cell, Set<String> visiting) {
        if (cell==null || visiting.size()>=24 || --budget<0) throw new IllegalArgumentException();
        String key = cell.getAddress().formatAsString();
        if (verified.containsKey(key)) return verified.get(key);
        if (!visiting.add(key)) throw new IllegalArgumentException();
        try {
            if (cell.getCellType()==CellType.NUMERIC) return BigDecimal.valueOf(cell.getNumericCellValue());
            if (cell.getCellType()!=CellType.FORMULA || cell.getCachedFormulaResultType()!=CellType.NUMERIC)
                throw new IllegalArgumentException();
            String expr = cell.getCellFormula();
            if (expr.length()>512) throw new IllegalArgumentException();
            BigDecimal result = calculate(expr,visiting);
            BigDecimal cached = BigDecimal.valueOf(cell.getNumericCellValue());
            if (cached.setScale(2,RoundingMode.HALF_UP).compareTo(result.setScale(2,RoundingMode.HALF_UP))!=0)
                throw new IllegalArgumentException();
            verified.put(key,cached);
            return cached;
        } finally {
            visiting.remove(key);
        }
    }

    private BigDecimal calculate(String expr, Set<String> visiting) {
        if (expr.contains("!")) {
            var links=LINK.matcher(expr);
            expr=links.replaceAll(m -> {
                var source=peers.get(m.group(1));
                BigDecimal n=source==null?null:source.get(m.group(2)+m.group(3));
                if (n==null || n.signum()<0) throw new IllegalArgumentException();
                return n.toPlainString();
            });
        }
        var sum = TOTAL.matcher(expr);
        if (sum.matches()) {
            var from = new CellReference(sum.group(1));
            var to = new CellReference(sum.group(2));
            if (from.getCol()!=to.getCol() || to.getRow()<from.getRow() || to.getRow()-from.getRow()>1000)
                throw new IllegalArgumentException();
            BigDecimal amount=BigDecimal.ZERO;
            for (int i=from.getRow();i<=to.getRow();i++)
                amount=amount.add(value(sheet.getRow(i).getCell(from.getCol()),visiting));
            return amount;
        }
        var matcher = TERM.matcher(expr);
        BigDecimal total=BigDecimal.ZERO, product=BigDecimal.ONE;
        int pos=0;
        char op='+';
        while (true) {
            if (!matcher.region(pos,expr.length()).lookingAt()) throw new IllegalArgumentException();
            String atom=matcher.group();
            BigDecimal n;
            if (Character.isDigit(atom.charAt(0))) n=new BigDecimal(atom);
            else {
                var ref=new CellReference(atom);
                n=value(sheet.getRow(ref.getRow()).getCell(ref.getCol()),visiting);
            }
            if (op=='*') product=product.multiply(n,java.math.MathContext.DECIMAL128);
            else {
                if (pos>0) total=total.add(product);
                product=op=='-' ? n.negate() : n;
            }
            if (Math.abs((long)product.scale())>1024) throw new IllegalArgumentException();
            if (matcher.end()==expr.length()) return total.add(product);
            op=expr.charAt(matcher.end());
            if ("+-*".indexOf(op)<0) throw new IllegalArgumentException();
            pos=matcher.end()+1;
        }
    }

    static String role(Map<String,String> row) {
        if ("true".equals(row.get("__hiddenOnly__"))) return "heading";
        var visible=row.entrySet().stream().filter(e->!e.getKey().startsWith("__") && e.getValue()!=null
            && !e.getValue().isBlank()).toList();
        if (visible.size()==1 && visible.getFirst().getValue().strip().matches("^[一二三四五六七八九十]{1,3}[、，.．].+"))
            return "heading";
        for (var e:row.entrySet()) {
            if (e.getKey().startsWith("__") || e.getValue()==null || !e.getKey().matches(".*(类别|类型|规格|名称|品名|模块|型号).*")) continue;
            String name=e.getValue().strip();
            if (name.matches(".*(一桌.{1,3}[椅凳]|整套|经典组合|全套).*")) return "bundle";
            if (name.matches("^(合计|小计|总计|合计金额)[:：]?$")) return "total";
            if (name.matches(".*模块\\s*\\d+.*")) return "module";
        }
        return "single";
    }
}
