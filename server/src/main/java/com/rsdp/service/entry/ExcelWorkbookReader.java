package com.rsdp.service.entry;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.context.AnalysisContext;
import com.alibaba.excel.metadata.data.ReadCellData;
import com.alibaba.excel.read.listener.ReadListener;
import com.rsdp.dto.response.ExcelSheetInfo;
import com.rsdp.dto.response.ImageColumnHint;
import com.rsdp.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.ss.usermodel.ClientAnchor;
import org.apache.poi.ss.usermodel.Drawing;
import org.apache.poi.ss.usermodel.Picture;
import org.apache.poi.ss.usermodel.Shape;
import org.apache.poi.ss.usermodel.ShapeContainer;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.springframework.util.StringUtils;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 只读取工作簿内容和图片锚点，保留原始行号和公式，不访问数据库或 AI。 */
@Slf4j
final class ExcelWorkbookReader {
    static final int MAX_ROWS = 3000;
    /** 预留标题扫描行数，还需为双行表头保留两行。 */
    static final int MAX_TITLE_SCAN_ROWS = 10;

    private ExcelWorkbookReader() {
    }

    /**
     * Excel 非空行（含物理行号，0-based）。
     */
    record IndexedRow(int physicalRowIndex, Map<Integer, String> values, Map<Integer, String> formulas) {
    }

    /**
     * 解析 Excel 全部非空行，并保留每行的物理行号（0-based）。
     *
     * <p>物理行号用于将 EasyExcel 行与 POI 图片锚点行精确对齐——真实工厂表格
     * 常见双行表头/标题行/中间空行，不能用「数据序号 + 1」反推物理行号。</p>
     *
     * @param fileBytes  Excel 文件字节
     * @param sheetIndex 待解析的工作表索引（0-based）
     * @return 非空行列表（含物理行号）
     */
    static List<IndexedRow> parseExcelRaw(byte[] fileBytes, int sheetIndex) {
        List<IndexedRow> rows = new ArrayList<>();
        try (InputStream stream = new ByteArrayInputStream(fileBytes)) {
            EasyExcel.read(stream, new ReadListener<Map<Integer, String>>() {
                /** 保留物理行号与源公式，并在超出导入上限时中止读取。 */
                @Override
                public void invoke(Map<Integer, String> row, AnalysisContext context) {
                    // 行数上限流式控制：超限即中断解析，不把超限文件全量读入内存。
                    // 阈值预留标题/表头余量（MAX_TITLE_SCAN_ROWS + 双行表头），合法文件不受影响，
                    // 精确判定仍由调用方按表头布局复核
                    if (rows.size() >= MAX_ROWS + MAX_TITLE_SCAN_ROWS + 2) {
                        throw new RowLimitExceededException();
                    }
                    Integer rowIndex = context.readRowHolder().getRowIndex();
                    Map<Integer, String> formulas = new LinkedHashMap<>();
                    context.readRowHolder().getCellMap().forEach((column, cell) -> {
                        if (cell instanceof ReadCellData<?> data && data.getFormulaData() != null
                                && StringUtils.hasText(data.getFormulaData().getFormulaValue())) {
                            formulas.put(column, data.getFormulaData().getFormulaValue());
                        }
                    });
                    rows.add(new IndexedRow(rowIndex != null ? rowIndex : rows.size(), row, formulas));
                }

                /** 行数据已由监听器逐行收集。 */
                @Override
                public void doAfterAllAnalysed(AnalysisContext context) {
                }
            }).sheet(sheetIndex).headRowNumber(0).doRead();
        } catch (Exception e) {
            if (isRowLimitExceeded(e)) {
                throw new BusinessException("单次导入不能超过 " + MAX_ROWS + " 行数据");
            }
            log.error("解析 Excel 失败", e);
            throw new BusinessException("解析 Excel 失败，请检查文件格式");
        }
        return rows;
    }

    /** 行数超限中断解析的标记异常（流式上限控制用，见 parseExcelRaw）。 */
    private static final class RowLimitExceededException extends RuntimeException {
    }

    /**
     * 沿异常链查找行数超限标记（EasyExcel 可能将监听器异常包装后抛出）。
     *
     * @param e 解析异常
     * @return true 表示因行数超限中断
     */
    private static boolean isRowLimitExceeded(Throwable e) {
        while (e != null) {
            if (e instanceof RowLimitExceededException) {
                return true;
            }
            e = e.getCause();
        }
        return false;
    }

    /**
     * 枚举工作簿全部工作表（名称 + 近似行数）。CSV 等非 Excel 内容回退单工作表。
     *
     * <p>xlsx 走 OPCPackage + XSSFReader 只读枚举（不触发 XSSF 全量加载整个工作簿）；
     * .xls 二进制保留 WorkbookFactory 方式（文件量小）。</p>
     *
     * @param fileBytes  文件字节
     * @param fileName   原始文件名（日志用）
     * @return 工作表列表（至少含一个元素）
     */
    static List<ExcelSheetInfo> listSheets(byte[] fileBytes, String fileName) {
        return listSheets(fileBytes,fileName,0);
    }

    static List<ExcelSheetInfo> listSheets(byte[] fileBytes,String fileName,int sheetIndex) {
        if (isXlsxContent(fileBytes)) return listXlsxSheets(fileBytes, sheetIndex);
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(fileBytes))) {
            List<ExcelSheetInfo> sheets = new ArrayList<>();
            for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
                // lastRowNum + 1 为物理行数上限（含表头/标题行），作为近似行数即可
                sheets.add(new ExcelSheetInfo(i, workbook.getSheetName(i),
                    workbook.getSheetAt(i).getLastRowNum() + 1));
            }
            return sheets.isEmpty() ? List.of(new ExcelSheetInfo(0, "Sheet1", 0)) : sheets;
        } catch (Exception e) {
            if (!isCsvContent(fileBytes,fileName)) throw new BusinessException("无法打开工作簿，请核实文件格式或加密状态",e);
            // CSV 等非 POI 可解析内容：无工作表概念，按单表处理
            log.debug("枚举工作表失败（按单工作表处理），file={}", fileName, e);
            return List.of(new ExcelSheetInfo(0, "Sheet1", 0));
        }
    }

    /**
     * 按 ZIP 魔数（PK）判断是否为 xlsx 内容。
     *
     * @param fileBytes 文件字节
     * @return true 表示 xlsx（ZIP 容器）
     */
    private static boolean isXlsxContent(byte[] fileBytes) {
        return fileBytes != null && fileBytes.length >= 2 && fileBytes[0] == 'P' && fileBytes[1] == 'K';
    }

    /**
     * 用 OPCPackage + XSSFReader 只读枚举 xlsx 工作表：名称直接读取，
     * 行数用 SAX 流式统计 sheet XML 的 row 元素，不做 XSSF 全量加载。
     * 识别为 XLSX 后枚举失败须提示，不能伪造单工作表。
     *
     * @param fileBytes 文件字节
     * @param sheetIndex 当前选择的工作表索引
     * @return 工作表列表
     */
    private static List<ExcelSheetInfo> listXlsxSheets(byte[] fileBytes, int sheetIndex) {
        List<ExcelSheetInfo> sheets = new ArrayList<>();
        try (OPCPackage pkg = OPCPackage.open(new ByteArrayInputStream(fileBytes))) {
            XSSFReader reader = new XSSFReader(pkg);
            XSSFReader.SheetIterator sheetIterator = (XSSFReader.SheetIterator) reader.getSheetsData();
            int index = 0;
            while (sheetIterator.hasNext()) {
                try (InputStream sheetStream = sheetIterator.next()) {
                    sheets.add(new ExcelSheetInfo(index++, sheetIterator.getSheetName(),
                        countSheetRows(sheetStream)));
                }
            }
            if (sheets.isEmpty()) throw new IllegalArgumentException("空工作簿");
            return sheets;
        } catch (Exception e) {
            throw EntryWorkbookCheck.openFailure(fileBytes,sheetIndex,e);
        }
    }

    /**
     * SAX 流式统计 sheet XML 中的 row 元素数（近似物理行数，与 lastRowNum+1 同为上限口径）。
     *
     * @param sheetStream sheet XML 输入流
     * @return row 元素数
     */
    private static int countSheetRows(InputStream sheetStream) throws Exception {
        XMLReader parser = XMLHelper.newXMLReader();
        int[] rowCount = {0};
        parser.setContentHandler(new DefaultHandler() {
            /** 按工作表 XML 的行元素计数。 */
            @Override
            public void startElement(String uri, String localName, String qName, Attributes attributes) {
                if ("row".equals(localName) || "row".equals(qName)) {
                    rowCount[0]++;
                }
            }
        });
        parser.parse(new InputSource(sheetStream));
        return rowCount[0];
    }

    /**
     * 扫描内嵌图片锚点列（只读锚点元数据，不读图片字节）：统计每列锚定的图片数量，
     * 供映射确认页提示「该列图片自动提取，无需映射」。
     *
     * @param fileBytes     Excel 文件字节
     * @param sheetIndex    工作表索引
     * @param mergedHeaders 列索引 → 合并表头
     * @return 图片列提示列表（按列索引升序）；解析失败返回空列表（不阻断预览）
     */
    static List<ImageColumnHint> scanImageColumnHints(byte[] fileBytes, int sheetIndex,
                                                       Map<Integer, String> mergedHeaders) {
        Map<Integer, Integer> countByColumn = new HashMap<>();
        try (InputStream in = new ByteArrayInputStream(fileBytes);
             Workbook workbook = WorkbookFactory.create(in)) {
            if (sheetIndex < 0 || sheetIndex >= workbook.getNumberOfSheets()) {
                return List.of();
            }
            Sheet sheet = workbook.getSheetAt(sheetIndex);
            Drawing<?> drawing = sheet.getDrawingPatriarch();
            if (drawing == null) {
                return List.of();
            }
            for (Shape shape : drawing) {
                collectImageAnchorCount(shape, countByColumn);
            }
        } catch (Exception e) {
            log.warn("扫描内嵌图片锚点失败（不影响预览）: {}", e.getMessage());
            return List.of();
        }
        List<ImageColumnHint> result = new ArrayList<>();
        for (Map.Entry<Integer, Integer> entry : countByColumn.entrySet().stream()
                .sorted(Map.Entry.comparingByKey()).toList()) {
            String header = mergedHeaders.get(entry.getKey());
            result.add(new ImageColumnHint(
                StringUtils.hasText(header) ? header : "第 " + (entry.getKey() + 1) + " 列",
                entry.getValue()));
        }
        return result;
    }

    /** 递归统计锚点列（ShapeContainer 编组展开，与 ExcelImageExtractor 同口径）。 */
    private static void collectImageAnchorCount(Shape shape, Map<Integer, Integer> countByColumn) {
        if (shape instanceof ShapeContainer container && !(shape instanceof Picture)) {
            for (Object child : container) {
                if (child instanceof Shape childShape) {
                    collectImageAnchorCount(childShape, countByColumn);
                }
            }
            return;
        }
        if (!(shape instanceof Picture picture)) {
            return;
        }
        ClientAnchor anchor = picture.getClientAnchor();
        if (anchor != null && anchor.getCol1() >= 0) {
            countByColumn.merge((int) anchor.getCol1(), 1, Integer::sum);
        }
    }

    /**
     * 判断文件内容是否为 CSV（与 ExcelFileValidator 同思路：按魔数判断，文件名为兜底）。
     * 文件已通过上传校验，非 XLSX（ZIP）/XLS（OLE2）魔数即为 CSV。
     *
     * @param bytes    文件字节
     * @param fileName 原始文件名
     * @return true 表示 CSV（无内嵌图片）
     */
    static boolean isCsvContent(byte[] bytes, String fileName) {
        if (bytes != null && bytes.length >= 4) {
            boolean xlsxMagic = bytes[0] == 'P' && bytes[1] == 'K';
            boolean xlsMagic = (bytes[0] & 0xFF) == 0xD0 && (bytes[1] & 0xFF) == 0xCF;
            return !xlsxMagic && !xlsMagic;
        }
        return fileName != null && fileName.toLowerCase().endsWith(".csv");
    }
}
