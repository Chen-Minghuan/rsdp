package com.rsdp.service;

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

    @Test void coordinateMappingUsesExactPixelEdges() {
        assertArrayEquals(new int[]{100,120,200,240},
            PdfBookParser.rectangle(new ProductBoundingBox(.1,.2,.2,.4),1000,600));
        for(double width:new double[]{-1,0,Double.NaN,Double.POSITIVE_INFINITY,1.1})
            assertThrows(BusinessException.class,()->PdfBookParser.rectangle(new ProductBoundingBox(0,0,width,.5),100,100));
    }
}
