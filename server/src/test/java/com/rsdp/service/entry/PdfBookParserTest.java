package com.rsdp.service.entry;

import com.rsdp.dto.ProductBoundingBox;
import com.rsdp.exception.BusinessException;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class PdfBookParserTest {
    @Test void modelPrefixesDoNotShareTheFirstImageAndRepeatedCodesStayAmbiguous() throws Exception {
        for (String second:List.of("M-10","M-100")) {
            try (var doc=new PDDocument(); var out=new java.io.ByteArrayOutputStream()) {
                var page=new PDPage();
                doc.addPage(page);
                var font=new PDType1Font(Standard14Fonts.FontName.HELVETICA);
                try (var content=new PDPageContentStream(doc,page)) {
                    for (int i=0;i<2;i++) {
                        var bitmap=new java.awt.image.BufferedImage(360,360,java.awt.image.BufferedImage.TYPE_INT_RGB);
                        bitmap.setRGB(0,0,i);
                        content.drawImage(LosslessFactory.createFromImage(doc,bitmap),20+320*i,500,180,180);
                        content.beginText();
                        content.setFont(font,12);
                        content.newLineAtOffset(100+320*i,475-20*i);
                        content.showText("Model "+(i==0?"M-100":second));
                        content.endText();
                    }
                }
                doc.save(out);
                var parsed=PdfBookParser.parse(out.toByteArray(),1,0,72,(img,matrix)->new com.rsdp.dto.request.PdfEntry.Asset(
                    java.util.UUID.randomUUID(),"test",img.getWidth(),img.getHeight(),matrix));
                assertEquals(2,parsed.images().size());
                assertEquals(2,parsed.hints().size());
                if (second.equals("M-10")) {
                    assertEquals(0,parsed.hints().getFirst().image());
                    assertEquals(1,parsed.hints().getLast().image());
                } else assertTrue(parsed.hints().stream().allMatch(h->h.image()==null));
            }
        }
    }

    @Test void localHintsKeepSpecificationsSeparate() throws Exception {
        var parser=new PdfBookParser.Lines();
        var hints=parser.hints("型号 A-301 品名 圆桌 90×80×75 cm 材质 木 颜色 灰\n型号 S-66 单椅 600x500x800mm",List.of());
        assertEquals(2,hints.size());
        assertEquals("圆桌",hints.getFirst().name());
        assertEquals("cm",hints.getFirst().unit());
        assertEquals("木",hints.getFirst().material());
        assertEquals("灰",hints.getFirst().color());
        assertNull(hints.getLast().material());
        assertEquals("600x500x800",hints.getLast().size());
        assertTrue(parser.hints("目录\nA-301 餐桌 80x80 cm",List.of()).isEmpty());
    }

    @Test void numericPrefixModelsAndNamedVariantsKeepTheirBoundaries() throws Exception {
        var parser=new PdfBookParser.Lines();
        var codes=parser.hints("27NLM001 升降主管台 1800x1600x750\n27NHS001 升降主管台 1800x1600x750\n产品编号：27FTD104 升降桌",List.of());
        assertEquals(List.of("27NLM001","27NHS001","27FTD104"),codes.stream().map(h->h.model()).toList());
        var items=parser.hints("素格小柜 A款 素格小柜 B款 素格小柜 C款\n尺寸：900*350*850 尺寸：900*350*850 尺寸：900*350*850",List.of());
        assertEquals(List.of("素格小柜A款","素格小柜B款","素格小柜C款"),items.stream().map(h->h.name()).toList());
        assertTrue(items.stream().allMatch(h->h.image()==null && h.model()==null && "900*350*850".equals(h.size())));
        var different=parser.hints("书柜 A款 800*400 书柜 B款 900*400",List.of());
        assertTrue(different.stream().allMatch(h->h.size()==null));
        var split=parser.hints("绳编沙漏凳（圆 +方）#\n圆：300*430\n方：320*320*430",List.of());
        assertEquals(List.of("300*430","320*320*430"),split.stream().map(h->h.size()).toList());
        assertEquals("绳编沙漏凳（方）",split.getLast().name());
    }

    @Test void inlineBitmapKeepsItsNativeSizeAndPageRotation() throws Exception {
        byte[] pdf;
        try (var doc=new org.apache.pdfbox.pdmodel.PDDocument();
             var bytes=new java.io.ByteArrayOutputStream()) {
            var page=new org.apache.pdfbox.pdmodel.PDPage();
            page.setRotation(270);
            doc.addPage(page);
            var content=new org.apache.pdfbox.pdmodel.common.PDStream(doc);
            try (var stream=content.createOutputStream()) {
                stream.write("q 250 0 0 125 30 60 cm BI /W 160 /H 100 /CS /RGB /BPC 8 ID ".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                stream.write(new byte[160*100*3]);
                stream.write("\nEI Q\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            }
            page.setContents(content);
            doc.save(bytes);
            pdf=bytes.toByteArray();
        }
        var parsed=PdfBookParser.parse(pdf,1,0,72,(img,matrix)->new com.rsdp.dto.request.PdfEntry.Asset(
            java.util.UUID.randomUUID(),"test",img.getWidth(),img.getHeight(),matrix));
        assertEquals(1,parsed.images().size());
        var raw=parsed.images().getFirst();
        assertEquals(100,raw.width());
        assertEquals(160,raw.height());
        assertEquals(List.of(160f,100f),raw.matrix().subList(6,8));
    }

    @Test void alignCabinetRowsWithoutManufacturingModelsFromAxesOrSwatches() throws Exception {
        var parser=new PdfBookParser.Lines();
        var text=new StringBuilder("序号 参考图片 产品名称 产品规格 标配颜色 说明\n");
        for (int n=1;n<=6;n++) text.append(n+" 飞翔-通门文件柜 W900*D390*H1850 400 449 K-056 亚光灰\n");
        var hints=parser.hints(text.toString(),List.of());
        assertEquals(6,hints.size());
        for (var item:hints) {
            assertNull(item.model());
            assertNull(item.image());
            assertEquals("飞翔-通门文件柜",item.name());
            assertEquals("900×390×1850",item.size());
            assertEquals("K-056 亚光灰",item.color());
            assertFalse(item.raw().contains("449"));
        }
        var explicit=parser.hints("型号 K-056 品名 文件柜 W900 D390 H1850mm 标配颜色 K-056",List.of());
        assertEquals(1,explicit.size());
        assertEquals("K-056",explicit.getFirst().model());
        assertEquals("mm",explicit.getFirst().unit());
        var withHeader=parser.hints("序号 产品型号 产品名称 规格 标配颜色\n1 K-056 文件柜 W900D390H1850 K-056",List.of());
        assertEquals("K-056",withHeader.getFirst().model());
        assertEquals("文件柜",withHeader.getFirst().name());
        assertEquals("W900",parser.hints("型号 W900 单椅 100x300x700mm",List.of()).getFirst().model());
    }

    @Test void mixedPageKeepsModelsAfterNamesAndOutsideTable() throws Exception {
        var parser=new PdfBookParser.Lines();
        var hints=parser.hints("序号 名称 型号 规格 颜色\n1 文件柜 K-056 W900 D390 H1850 K-056 灰\n"
            +"型号 A-301 品名 圆桌 90×80×75 cm",List.of());
        assertEquals(List.of("K-056","A-301"),hints.stream().map(h->h.model()).toList());
        assertEquals("文件柜",hints.getFirst().name());
        assertEquals("圆桌",hints.getLast().name());
    }

    @Test void manualDepthIsBoundToTheCandidatePageAndSourceRow() {
        var match=new com.rsdp.dto.request.EntryTaskRequest.Match(java.util.UUID.randomUUID(),140,true,java.util.Map.of(),false,21,1360);
        assertDoesNotThrow(()->EntryBook.checkDepth(match,140,List.of(21)));
        assertThrows(BusinessException.class,()->EntryBook.checkDepth(match,-1,List.of(21)));
        assertThrows(BusinessException.class,()->EntryBook.checkDepth(match,140,List.of(22)));
    }

    @Test void coordinateMappingUsesExactPixelEdges() {
        assertArrayEquals(new int[]{100,120,200,240},
            PdfBookParser.rectangle(new ProductBoundingBox(.1,.2,.2,.4),1000,600));
        for(double width:new double[]{-1,0,Double.NaN,Double.POSITIVE_INFINITY,1.1})
            assertThrows(BusinessException.class,()->PdfBookParser.rectangle(new ProductBoundingBox(0,0,width,.5),100,100));
    }
}
