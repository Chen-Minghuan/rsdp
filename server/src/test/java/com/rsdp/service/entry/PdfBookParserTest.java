package com.rsdp.service.entry;

import com.rsdp.dto.ProductBoundingBox;
import com.rsdp.exception.BusinessException;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class PdfBookParserTest {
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

    @Test void coordinateMappingUsesExactPixelEdges() {
        assertArrayEquals(new int[]{100,120,200,240},
            PdfBookParser.rectangle(new ProductBoundingBox(.1,.2,.2,.4),1000,600));
        for(double width:new double[]{-1,0,Double.NaN,Double.POSITIVE_INFINITY,1.1})
            assertThrows(BusinessException.class,()->PdfBookParser.rectangle(new ProductBoundingBox(0,0,width,.5),100,100));
    }
}
