package com.rsdp.service.entry;

import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFPicture;
import org.apache.poi.xssf.usermodel.XSSFPictureData;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** 仅用于显式启用的本机报价册回归。按原件首表的已知列与锚点检查，不跨行推断。 */
record SingleEntryBookChecks(String supplier, String file, int start, int image, int name, int size,
                             int price, String unit, String category, int firstWidth) {
    private static final String NUMBER = "(\\d+(?:\\.\\d+)?)";
    private static final Pattern BODY = Pattern.compile(NUMBER + "[*×xX]" + NUMBER + "[*×xX]" + NUMBER + "H?(?:\\(\\d+\\))?");

    record Sample(String title, String source, String raw, String unit, String category,
                  List<Integer> mm, BigDecimal amount, XSSFPictureData picture) {}

    private static byte[] digest(Path path) throws Exception {
        try (var input = Files.newInputStream(path)) {
            var digest = MessageDigest.getInstance("SHA-256");
            var buffer = new byte[65536];
            for (int n; (n = input.read(buffer)) >= 0;) digest.update(buffer, 0, n);
            return digest.digest();
        }
    }

    private String value(Row row, int column) {
        var cell = row == null ? null : row.getCell(column);
        return cell == null || cell.getCellType() != CellType.STRING ? "" : cell.getStringCellValue().strip();
    }

    private List<Integer> dimensions(String raw) {
        var matcher = BODY.matcher(Normalizer.normalize(raw, Normalizer.Form.NFKC).replaceAll("\\s+", ""));
        if (!matcher.matches()) return List.of();
        var mm = new ArrayList<Integer>();
        try {
            for (int i = 1; i <= 3; i++) {
                int value = new BigDecimal(matcher.group(i)).movePointRight(unit.equals("cm") ? 1 : 0).intValueExact();
                if (value <= 0) return List.of();
                mm.add(value);
            }
        } catch (ArithmeticException notWhole) {
            return List.of();
        }
        return mm;
    }

    // 只读取已明确的同厂配套文件，绝不按工作簿外链打开路径或联网。
    private Map<String,Map<String,BigDecimal>> peers(Path directory) throws Exception {
        var sources = new HashMap<String,Map<String,BigDecimal>>();
        if (!supplier.equals("沃高")) return sources;
        for (String name : List.of("实木座椅", "轻奢座椅", "茶车+茶盘类", "博古架+花架类")) {
            Path local = directory.resolve(name + ".xlsx");
            if (!Files.isRegularFile(local)) continue;
            var before = digest(local);
            try (var input = Files.newInputStream(local); var book = new XSSFWorkbook(input)) {
                var sheet = book.getSheetAt(0);
                if (name.equals(sheet.getSheetName())) sources.put(name,EntrySheetFacts.numbers(sheet));
            } finally {
                assertArrayEquals(before, digest(local), name + " 原文件内容发生变化");
            }
        }
        return sources;
    }

    void verify(Path root, Consumer<Sample> check) throws Exception {
        Path path = root.resolve(file);
        var original = digest(path);
        var report = new ArrayList<String>();
        var reasons = new LinkedHashMap<String,Integer>();
        int passed = 0;
        int prices = 0, formulas = 0, cross = 0;
        var sources = peers(path.getParent());
        try (var input = Files.newInputStream(path); var book = new XSSFWorkbook(input)) {
            var sheet = book.getSheetAt(0);
            var verified = EntrySheetFacts.numbers(sheet);
            var confirmed = new EntrySheetFacts(sheet).crossChecks(sources);
            var images = sheet.getDrawingPatriarch().getShapes().stream()
                .filter(XSSFPicture.class::isInstance).map(XSSFPicture.class::cast)
                .filter(p -> p.getClientAnchor() != null && p.getClientAnchor().getCol1() == image)
                .collect(Collectors.groupingBy(p -> p.getClientAnchor().getRow1()));
            for (int i = start; i <= sheet.getLastRowNum(); i++) {
                var row = sheet.getRow(i);
                var anchors = images.getOrDefault(i, List.of());
                var title = value(row, name);
                var raw = value(row, size);
                var mm = dimensions(raw);
                var cell = row == null ? null : row.getCell(price);
                BigDecimal value = cell == null ? null : verified.get(cell.getAddress().formatAsString());
                boolean formula = cell != null && cell.getCellType() == CellType.FORMULA;
                boolean linked = formula && value == null;
                if (formula) {
                    value = confirmed.getOrDefault(i + 1,List.of()).contains(cell.getAddress().formatAsString())
                        ? BigDecimal.valueOf(cell.getNumericCellValue()) : null;
                }
                BigDecimal cost = value == null ? null : value.stripTrailingZeros();
                boolean valid = cost != null && cost.signum() > 0 && cost.scale() <= 2;
                if (valid) {
                    prices++;
                    if (formula) formulas++;
                    if (linked) cross++;
                }
                var problems = new ArrayList<String>();
                if (anchors.isEmpty()) problems.add("本行无独立图锚点");
                if (anchors.size() > 1) problems.add("本行多图");
                if (anchors.size() == 1 && anchors.getFirst().getPictureData().getData().length > 10L*1024*1024)
                    problems.add("原图超过单品上传 10 MiB 限制");
                if (title.isBlank()) problems.add("需核实名称或合并单元格");
                if (mm.isEmpty()) problems.add(raw.isEmpty() ? "无独立尺寸" : "复杂尺寸");
                if (!valid) problems.add(formula ? "公式待核实" : "需核实价格单元格");
                if (i == start) {
                    assertTrue(problems.isEmpty(), supplier + " 首条基准记录已变化，请核对列和图锚点 " + problems);
                    assertEquals(firstWidth, mm.getFirst());
                }
                String source = sheet.getSheetName() + " 行 " + (i + 1);
                if (problems.isEmpty()) {
                    var sample = new Sample(title,source + " " + raw,raw,unit,category,mm,cost,anchors.getFirst().getPictureData());
                    assertDoesNotThrow(() -> check.accept(sample), supplier + " " + source);
                    passed++;
                }
                problems.forEach(reason -> reasons.merge(reason,1,Integer::sum));
                report.add("| " + (i + 1) + " | " + anchors.size() + " | "
                    + (problems.isEmpty() ? "隔离核对通过" : String.join("、", problems)) + " |");
            }
        } finally {
            assertArrayEquals(original, digest(path), "原文件内容发生变化");
        }
        var dir = Files.createDirectories(Path.of("target", "entry-review"));
        var heading = List.of("# " + supplier + " · " + path.getFileName(), "",
            "首表检查 " + report.size() + " 行，隔离核对通过 " + passed + " 行，待人工复核 " + (report.size()-passed) + " 行。", "",
            "正数且精度合规的价格单元格 " + prices + " 个，其中 " + formulas + " 个公式通过受限算术与缓存核对，含 " + cross + " 个依赖配套表的公式。", "",
            "按图片起始锚点匹配，不猜测跨行归属。计数含合并行、说明和空行，各原因可重叠。", "",
            "通过表示原图绑定哈希、毫米三维、报价回读、管理端与公开目录售价通过技术核对。工厂、品类、税制和等级为测试条件。", "",
            reasons.entrySet().stream().map(e -> e.getKey() + " " + e.getValue() + " 行").collect(Collectors.joining("，")), "",
            "| Excel 行号 | 图锚点数 | 结果或复核原因 |", "| ---: | ---: | --- |");
        report.addAll(0,heading);
        Files.write(dir.resolve(supplier + ".md"), report);
    }
}
