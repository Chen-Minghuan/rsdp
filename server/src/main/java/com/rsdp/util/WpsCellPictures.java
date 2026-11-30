package com.rsdp.util;

import lombok.extern.slf4j.Slf4j;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackagingURIHelper;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Resolves WPS DISPIMG formulas to media stored inside the workbook. */
@Slf4j
final class WpsCellPictures {

    private static final String DRAWING_NS = "http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing";
    private static final String IMAGE_NS = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final Pattern DISPIMG = Pattern.compile("(?i)^(?:_xlfn\\.)?DISPIMG\\s*\\(\\s*\"(ID_[A-Za-z0-9]+)\"\\s*,");
    private static final int MAX_INDEX_BYTES = 5 * 1024 * 1024;

    private WpsCellPictures() {
    }

    static String pictureId(Cell cell) {
        if (cell.getCellType() != CellType.FORMULA) {
            return null;
        }
        var match = DISPIMG.matcher(cell.getCellFormula().strip());
        return match.find() ? match.group(1) : null;
    }

    static Map<String, PackagePart> readIndex(XSSFWorkbook workbook) {
        try {
            PackagePart index = workbook.getPackage().getPart(PackagingURIHelper.createPartName("/xl/cellimages.xml"));
            if (index == null) {
                return Map.of();
            }
            var pictures = readXml(index).getElementsByTagNameNS(DRAWING_NS, "pic");
            Map<String, PackagePart> result = new HashMap<>();
            for (int i = 0; i < pictures.getLength(); i++) {
                Element picture = (Element) pictures.item(i);
                Element properties = (Element) picture.getElementsByTagNameNS(DRAWING_NS, "cNvPr").item(0);
                Element blip = (Element) picture.getElementsByTagNameNS(IMAGE_NS, "blip").item(0);
                if (properties == null || blip == null) {
                    continue;
                }
                var relation = index.getRelationship(blip.getAttributeNS(REL_NS, "embed"));
                if (relation == null || relation.getTargetMode() != TargetMode.INTERNAL) {
                    continue;
                }
                var uri = PackagingURIHelper.resolvePartUri(index.getPartName().getURI(), relation.getTargetURI());
                if (uri.getPath() == null || !uri.getPath().startsWith("/xl/media/") || uri.getFragment() != null) {
                    continue;
                }
                PackagePart data = workbook.getPackage().getPart(PackagingURIHelper.createPartName(uri));
                if (data != null) {
                    result.putIfAbsent(properties.getAttribute("name"), data);
                }
            }
            return result;
        } catch (IOException | InvalidFormatException | ParserConfigurationException | SAXException e) {
            log.warn("无法读取 WPS 单元格图片索引，继续提取浮动图片", e);
            return Map.of();
        }
    }

    private static Element readXml(PackagePart index) throws IOException, ParserConfigurationException, SAXException {
        try (InputStream input = index.getInputStream()) {
            byte[] bytes = input.readNBytes(MAX_INDEX_BYTES + 1);
            if (bytes.length > MAX_INDEX_BYTES) {
                throw new IOException("WPS 单元格图片索引超过大小上限");
            }
            var factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            return factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes)).getDocumentElement();
        }
    }
}
