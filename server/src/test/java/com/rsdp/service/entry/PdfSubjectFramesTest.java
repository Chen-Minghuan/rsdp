package com.rsdp.service.entry;

import com.rsdp.dto.ProductBoundingBox;
import com.rsdp.dto.request.PdfEntry.Subject;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PdfSubjectFramesTest {
    private Subject chair(double x,double y,double w,double h) {
        return new Subject(new ProductBoundingBox(x,y,w,h),"FS","单椅","部分遮挡","靠背",.8);
    }

    @Test void restoresThinLegsBackAndArmButStopsBeforeCaptionAndNeighbour() {
        var image=new BufferedImage(500,400,BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0,0,500,400);
        g.setColor(Color.DARK_GRAY);
        g.fillRect(120,60,160,165);
        g.fillRect(90,170,225,18);
        g.fillRect(125,220,3,110);
        g.fillRect(270,220,3,110);
        g.fillRect(100,345,80,12);
        g.fillRect(327,80,150,200);
        g.dispose();
        var core=chair(.2,.2,.4,.55);
        var frames=PdfSubjectFrames.refine(image,List.of(core,chair(.201,.2,.4,.55),chair(.654,.2,.3,.5)));
        assertEquals(2,frames.size());
        int[] px=PdfBookParser.rectangle(frames.getFirst().box(),1000,800);
        assertTrue(px[0]<=180 && px[1]<=120);
        assertTrue(px[0]+px[2]>=630 && px[0]+px[2]<=654);
        assertTrue(px[1]+px[3]>=660 && px[1]+px[3]<690);
        assertEquals(.55,core.box().getHeight());
    }

    @Test void dropsPageMarksAndKeepsMetadataOfLargerDuplicate() {
        var image=new BufferedImage(1000,800,BufferedImage.TYPE_INT_RGB);
        var larger=new Subject(new ProductBoundingBox(.1,.1,.5,.5),"FS","整椅","无","含扶手",.9);
        var frames=PdfSubjectFrames.refine(image,List.of(chair(.11,.11,.48,.49),larger,
            chair(.95,.95,.02,.02),chair(.91,.2,.3,.4)));
        assertEquals(1,frames.size());
        assertEquals("整椅",frames.getFirst().label());
    }

    @Test void overlappingAndSceneSubjectsDoNotGrowIntoOtherProducts() {
        var image=new BufferedImage(500,400,BufferedImage.TYPE_INT_RGB);
        var core=chair(.1,.2,.5,.5);
        assertEquals(core,PdfSubjectFrames.refine(image,List.of(core,chair(.4,.4,.5,.6))).getFirst());
        var set=PdfSubjectFrames.refine(image,List.of(chair(0,0,1,1))).getFirst();
        assertArrayEquals(new int[]{0,0,500,400},PdfBookParser.rectangle(set.box(),500,400));
        assertTrue(PdfSubjectFrames.refine(image,List.of(core)).getFirst().box().getWidth()<.51);
    }
}
