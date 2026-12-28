package com.rsdp.service.entry;

import com.rsdp.exception.BusinessException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EntryDimensionsTest {
    @Test void namedAxesAndSeatHeightRemainSeparate() {
        var chair=EntryDimensions.parse("L52*W41.5*H78(坐高45)CM",null,"尺寸",false);
        assertEquals("520×415×780 mm",chair.products().getFirst().sizeText());
        assertEquals(450,chair.facts().stream().filter(f->f.kind().equals("parameter")).findFirst().orElseThrow().heightMm());
        assertEquals("900×390×1850 mm",EntryDimensions.parse("Ｗ９００＊Ｄ３９０＊Ｈ１８５０",null,"尺寸(mm)",false)
            .products().getFirst().sizeText());
        assertNull(EntryDimensions.parse("W900*D390*H1850",null,"尺寸",false).products().getFirst().dimensions());
        assertThrows(BusinessException.class,()->EntryDimensions.parse("L52*W41.5*H78(坐高45)CM","mm","",false));
    }

    @Test void statesAndCustomRangeDoNotMultiplyPrices() {
        var plan=EntryDimensions.parse("闭合2400*1200*750\n打开2400*1475*750\n能特订：2.0-3.0米",null,"尺寸(mm)",false);
        assertEquals(1,plan.products().size());
        assertEquals(3,plan.facts().size());
        assertEquals(1475,plan.facts().get(1).depthMm());
        assertEquals(2000,plan.facts().getLast().minMm());
        assertEquals(3000,plan.facts().getLast().maxMm());
        var table=EntryDimensions.parse("260*105*76H\n玻璃：100*30*2",null,"产品尺寸(厘米)",false);
        assertEquals("2600×1050×760 mm",table.products().getFirst().sizeText());
        assertEquals(1,table.products().size());
        assertEquals(1000,table.facts().getLast().widthMm());
    }
    @Test void accessoryAndPackingDimensionsRemainEvidenceOnly() {
        var plan=EntryDimensions.parse("ø1350*760\n钢管30*40\n座板500*460\n脚踏：400*300\nCarton 1600*900*800","mm","",false);
        assertEquals(1,plan.products().size());
        assertEquals("Φ1350×760 mm",plan.products().getFirst().sizeText());
        assertEquals(java.util.List.of("body","part","part","part","packing"),
            plan.facts().stream().map(EntryDimensions.Fact::kind).toList());
        assertEquals(1600,plan.facts().getLast().widthMm());
    }

    @Test void saleOptionsAndUnitExceptionsRequireConfirmation() {
        assertThrows(BusinessException.class,()->EntryDimensions.parse("1500*900*760",null,"尺寸(cm)",false));
        assertEquals(1500,EntryDimensions.parse("1500*900*760","mm","尺寸(cm)",false).products().getFirst().dimensions().getW());
        assertThrows(BusinessException.class,()->EntryDimensions.parse("1800*800*760/2000*800*760","mm","",false));
        assertEquals(2,EntryDimensions.parse("1800*800*760/2000*800*760","mm","",true).products().size());
        assertEquals("大花白天然奢石台面",EntryAttributes.finish(Map.of("材质说明","大花白天然奢石台面")));
        assertEquals(3,EntryAttributes.colors(Map.of("木质颜色","浅色\n黑色\n胡桃色")).size());
    }
}
