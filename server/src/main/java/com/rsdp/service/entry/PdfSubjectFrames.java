package com.rsdp.service.entry;

import com.rsdp.dto.ProductBoundingBox;
import com.rsdp.util.ProductBoxRefiner;
import com.rsdp.dto.request.PdfEntry.Subject;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/** 仅调整视觉建议，人工选框始终按用户的边界裁剪。 */
final class PdfSubjectFrames {
    private PdfSubjectFrames() {}

    static List<Subject> refine(BufferedImage image,List<Subject> proposed) {
        // 严格拒绝越界值后，复用现有像素下限、面积和 IoU 去重，保留较完整框及其标签。
        var valid=proposed.stream().filter(s->s.box()!=null && s.box().isValid()).toList();
        var unique=ProductBoxRefiner.refineAll(valid,Subject::box,image.getWidth(),image.getHeight())
            .stream().map(ProductBoxRefiner.Refined::source)
            // 大框优先只用于去重，画布编号保持模型的阅读顺序。
            .sorted(java.util.Comparator.comparingInt(valid::indexOf)).toList();
        var result=new ArrayList<Subject>();
        boolean plain=plainBorder(image);
        for (var item:unique) {
            var core=item.box();
            var others=unique.stream().filter(s->s!=item).map(Subject::box).toList();
            var recovered=plain?PdfImageEdges.recoverCutEdges(image,core,others):core;
            // 对场景图只留少量余量。相邻或重叠的物品之间不再扩大已有交叠。
            var box=limit(core,recovered,others,plain?.012:.006);
            result.add(new Subject(box,item.category(),item.label(),item.occlusion(),item.reason(),item.confidence()));
        }
        return result;
    }

    private static boolean plainBorder(BufferedImage image) {
        int w=image.getWidth()-1,h=image.getHeight()-1,blank=0;
        for (int i=0;i<32;i++) {
            int x=i*w/31,y=i*h/31;
            for (int rgb:new int[]{image.getRGB(x,0),image.getRGB(x,h),image.getRGB(0,y),image.getRGB(w,y)})
                if ((rgb>>>24)<16 || ((rgb>>16&255)>230 && (rgb>>8&255)>230 && (rgb&255)>230)) blank++;
        }
        return blank>=120;
    }

    private static ProductBoundingBox limit(ProductBoundingBox b,ProductBoundingBox recovered,
                                             List<ProductBoundingBox> others,double pad) {
        double dx=b.getWidth()*pad,dy=b.getHeight()*pad;
        double l=Math.max(0,recovered.getX()-dx),r=Math.min(1,right(recovered)+dx);
        double t=Math.max(0,recovered.getY()-dy),d=Math.min(1,bottom(recovered)+dy);
        for (var other:others) {
            if (other.getX()>=r || right(other)<=l || other.getY()>=d || bottom(other)<=t) continue;
            if (right(other)<=b.getX()) l=Math.max(l,(right(other)+b.getX())/2);
            else if (other.getX()>=right(b)) r=Math.min(r,(other.getX()+right(b))/2);
            else if (bottom(other)<=b.getY()) t=Math.max(t,(bottom(other)+b.getY())/2);
            else if (other.getY()>=bottom(b)) d=Math.min(d,(other.getY()+bottom(b))/2);
            else return b;
        }
        return new ProductBoundingBox(l,t,r-l,d-t);
    }

    private static double right(ProductBoundingBox b) { return b.getX()+b.getWidth(); }
    private static double bottom(ProductBoundingBox b) { return b.getY()+b.getHeight(); }
}
