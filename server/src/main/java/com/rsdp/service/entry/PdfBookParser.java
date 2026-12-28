package com.rsdp.service.entry;

import com.rsdp.dto.request.PdfEntry.*;
import com.rsdp.dto.ProductBoundingBox;
import com.rsdp.exception.BusinessException;
import com.rsdp.util.PdfImageOrientationCorrector;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.state.*;
import org.apache.pdfbox.cos.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDInlineImage;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.*;
import org.apache.pdfbox.util.Matrix;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import java.util.regex.Pattern;

/** 单页工作集。只把像素交给临时存储，不持有正式商品服务。 */
final class PdfBookParser extends PDFStreamEngine {
    interface Sink { Asset save(BufferedImage image,List<Float> matrix) throws IOException; }
    private final List<Asset> images=new ArrayList<>();
    private final Set<COSBase> subsampled=new HashSet<>();
    private final Set<COSBase> checked=new HashSet<>();
    private final Sink sink;
    private int depth,operators;
    private long pixels,expanded;
    private final List<List<Integer>> sampled=new ArrayList<>();
    private final PDDocument document;
    private final PDPage page;
    private final int rotation;

    private PdfBookParser(PDDocument document,PDPage page,Sink sink) {
        this.document=document;
        this.sink=sink;
        this.page=page;
        rotation=page.getRotation();
        addOperator(new org.apache.pdfbox.contentstream.operator.state.Save(this));
        addOperator(new Restore(this));
        addOperator(new Concatenate(this));
    }

    static Page parse(byte[] pdf,int number,int correction,float dpi,Sink sink) throws IOException {
        try(var doc=Loader.loadPDF(pdf)) {
            var page=doc.getPage(number-1);
            int rotation=page.getRotation();
            page.setRotation((rotation+correction)%360);
            var bounds=page.getCropBox();
            float w=bounds.getWidth(),h=bounds.getHeight();
            if (!(w>0 && h>0 && w<30000 && h<30000)) throw new IOException("画幅异常");
            var parser=new PdfBookParser(doc,page,sink);
            var streams=page.getContentStreams();
            while(streams.hasNext()) parser.checkStream(streams.next().getCOSObject());
            parser.processPage(page);
            var text=new Lines();
            text.setStartPage(number);
            text.setEndPage(number);
            text.setSortByPosition(true);
            String raw=text.getText(doc).replace("\u0000","");
            if (raw.length()>64000) throw new IOException("文字层超限");
            float scale=(float)Math.min(Math.min(dpi/72,5000/Math.max(w,h)),Math.sqrt(12_000_000d/(w*h)));
            var renderer=new PDFRenderer(doc);
            renderer.setSubsamplingAllowed(true);
            var view=renderer.renderImage(number-1,scale);
            var hints=text.hints(raw,parser.images);
            if (hints.isEmpty() && raw.isBlank() && !parser.sampled.isEmpty())
                hints=List.of(new Hint(null,null,null,null,null,null,"",null));
            return new Page(number,rotation,correction,scale,
                new float[]{bounds.getLowerLeftX(),bounds.getLowerLeftY(),w,h},raw,
                sink.save(view,List.of()),sink.save(resize(view,168),List.of()),parser.images,
                hints,parser.sampled,null);
        }
    }

    private void checkStream(COSStream stream) throws IOException {
        if (!checked.add(stream)) return;
        try(var in=stream.createInputStream()) {
            byte[] buffer=new byte[8192];
            for(int n;(n=in.read(buffer))!=-1;) {
                expanded+=n;
                if (expanded>16*1024*1024) throw new IOException("内容流展开超限");
            }
        }
    }

    @Override
    protected void processOperator(Operator op,List<COSBase> args) throws IOException {
        if (++operators>200000) throw new IOException("页面操作过多");
        if ("BI".equals(op.getName())) {
            var dict=op.getImageParameters();
            int w=dict.getInt(COSName.W,COSName.WIDTH),h=dict.getInt(COSName.H,COSName.HEIGHT);
            budget(w,h);
            if (Math.min(w,h)>=96 && images.size()<32)
                original(new PDInlineImage(dict,op.getImageData(),getResources()));
            return;
        }
        if (!"Do".equals(op.getName()) || args.isEmpty() || !(args.getFirst() instanceof COSName name)) {
            super.processOperator(op,args);
            return;
        }
        var obj=getResources().getXObject(name);
        if (obj instanceof PDFormXObject form) {
            if (++depth>12) throw new IOException("嵌套过深");
            checkStream(form.getCOSObject());
            showForm(form);
            depth--;
        } else if (obj instanceof PDImageXObject image) {
            int w=image.getWidth(),h=image.getHeight();
            // 大幅扫描 JPEG 在解码端采样，替换的仅是本次加载的内存页，原件始终只读。
            // 禁止将采样图标为原位图。带蒙版、其他编码和更大画幅仍走安全拒绝。
            if ((long)w*h>25_000_000 && w>0 && h>0 && w<=32000 && h<=32000
                && (long)w*h<=72_000_000 && "jpg".equalsIgnoreCase(image.getSuffix())
                && image.getSoftMask()==null && image.getMask()==null && !image.isStencil()) {
                int factor=(int)Math.ceil(Math.sqrt((double)w*h/12_000_000));
                budget((w+factor-1)/factor,(h+factor-1)/factor);
                var thumb=image.getImage(null,factor);
                var replacement=org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(document,thumb);
                subsampled.add(replacement.getCOSObject());
                getResources().put(name,replacement);
                sampled.add(List.of(w,h,factor));
                return;
            }
            budget(w,h);
            var mask=image.getSoftMask();
            if (mask!=null) budget(mask.getWidth(),mask.getHeight());
            if (!subsampled.contains(image.getCOSObject())) original(image);
        }
    }

    private void original(PDImage image) throws IOException {
        int w=image.getWidth(),h=image.getHeight();
        if (Math.min(w,h)<96 || image.isStencil() || images.size()>=32) return;
        Matrix m=getGraphicsState().getCurrentTransformationMatrix();
        float a=m.getScaleX(),b=m.getShearY(),c=m.getShearX(),d=m.getScaleY();
        if (Math.abs(a*d-b*c)<64) return;
        // 任意角或斜切保留原始像素供人工查看，排版角度以页图为准。
        boolean angled=Math.min(Math.abs(a)+Math.abs(d),Math.abs(b)+Math.abs(c))>.01;
        // PDF 的页面旋转为顺时针。先无损重排原图像素，保存原 CTM 和原始宽高。
        Matrix display=switch(rotation) {
            case 90 -> new Matrix(b,-a,d,-c,0,0);
            case 180 -> new Matrix(-a,-b,-c,-d,0,0);
            case 270 -> new Matrix(-b,a,-d,c,0,0);
            default -> m;
        };
        var bounds=page.getCropBox();
        float x=(m.getTranslateX()+(a+c)/2-bounds.getLowerLeftX())/bounds.getWidth();
        float y=1-(m.getTranslateY()+(b+d)/2-bounds.getLowerLeftY())/bounds.getHeight();
        var oriented=angled?image.getImage():PdfImageOrientationCorrector.restoreDisplayOrientation(image.getImage(),display);
        images.add(sink.save(oriented,List.of(a,b,c,d,m.getTranslateX(),m.getTranslateY(),(float)w,(float)h,x,y)));
    }

    private void budget(int w,int h) throws IOException {
        long size=(long)w*h;
        if (w<=0 || h<=0 || w>32000 || h>32000 || size>25_000_000 || (pixels+=size)>72_000_000)
            throw new IOException("图片像素超限");
    }

    static BufferedImage resize(BufferedImage source,int max) {
        double ratio=Math.min(1,(double)max/Math.max(source.getWidth(),source.getHeight()));
        if (ratio==1) return source;
        var out=new BufferedImage(Math.max(1,(int)(source.getWidth()*ratio)),
            Math.max(1,(int)(source.getHeight()*ratio)),BufferedImage.TYPE_INT_RGB);
        var g=out.createGraphics();
        try {
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(source,0,0,out.getWidth(),out.getHeight(),java.awt.Color.WHITE,null);
        } finally { g.dispose(); }
        return out;
    }

    static byte[] png(BufferedImage image) throws IOException {
        var bytes=new ByteArrayOutputStream();
        if (!ImageIO.write(image,"png",bytes) || bytes.size()>64*1024*1024) throw new IOException("图片过大");
        return bytes.toByteArray();
    }

    static int[] rectangle(ProductBoundingBox box,int w,int h) {
        if (box==null || !box.isValid() || box.getX()>=1 || box.getY()>=1) throw new BusinessException("选区越界");
        int x=(int)Math.floor(box.getX()*w+1e-9),y=(int)Math.floor(box.getY()*h+1e-9);
        int right=Math.min(w,(int)Math.ceil((box.getX()+box.getWidth())*w-1e-9));
        int bottom=Math.min(h,(int)Math.ceil((box.getY()+box.getHeight())*h-1e-9));
        if (right<=x || bottom<=y) throw new BusinessException("空选区");
        return new int[]{x,y,right-x,bottom-y};
    }

    private static final Pattern MODEL=Pattern.compile("(?i)(?:型号|货号|款号|产品编号|model)\\s*[:：#]?\\s*([A-Z0-9][A-Z0-9_./-]{1,39})|(?<![A-Z0-9])(\\d{2,4}[A-Z]{2,6}[- ]?\\d{3,8}[A-Z]?|[A-Z]{1,6}[- ]?\\d{2,8}(?:[-/][A-Z0-9]+)*[A-Z]?)(?![A-Z0-9])");
    private static final Pattern SIZE=Pattern.compile("(?i)(\\d+(?:\\.\\d+)?(?:\\s*[x×*X]\\s*\\d+(?:\\.\\d+)?){1,2})\\s*(mm|cm|毫米|厘米|米|m)?");
    private static final Pattern NAME=Pattern.compile("(?:品名|名称)\\s*[:：]?\\s*([^\\s，,;；]{1,32})|([\\p{IsHan}]{0,8}(?:沙发|茶几|餐桌|圆桌|方桌|单椅|床头柜|电视柜|边几|餐椅|书桌|落地灯|床|凳|桌|椅|柜))");

    // 只拆分有明确标题的分款。没有型号时不能把 A/B/C 的标记当作厂家编号。
    private static final Pattern EDITION=Pattern.compile("([\\p{IsHan}]{1,12}[柜桌椅凳床几])\\s*([A-Z]{1,2})\\s*款");
    private static final Pattern SHAPE=Pattern.compile("([\\p{IsHan}]{1,12}[凳桌几])\\s*[（(]([圆方])(?:\\s*\\+\\s*([圆方]))?[）)]");
    private static final Pattern SHAPE_SIZE=Pattern.compile("([圆方])\\s*[:：]\\s*"+SIZE.pattern(),Pattern.CASE_INSENSITIVE);

    private static List<Hint> editions(String raw) {
        var titles=new LinkedHashSet<String>();
        var captions=EDITION.matcher(raw);
        while(captions.find() && titles.size()<64) titles.add(captions.group(1)+captions.group(2)+"款");
        if (!titles.isEmpty()) {
            var sizes=new LinkedHashSet<String>();
            var size=SIZE.matcher(raw);
            while(size.find()) sizes.add(size.group().strip());
            // 多列文字提取顺序不代表图片或尺寸归属，仅同一组共同尺寸可提示。
            boolean common=sizes.size()==1 && size.reset().find();
            var result=new ArrayList<Hint>();
            for (String title:titles) result.add(new Hint(null,title,common?size.group(1):null,
                common?size.group(2):null,null,null,raw.strip().substring(0,Math.min(512,raw.strip().length())),null));
            return result;
        }
        var shape=SHAPE.matcher(raw);
        if (!shape.find()) return List.of();
        var result=new ArrayList<Hint>();
        var sizes=SHAPE_SIZE.matcher(raw);
        while(sizes.find() && result.size()<64) {
            String kind=sizes.group(1);
            if (kind.equals(shape.group(2)) || kind.equals(shape.group(3)))
                result.add(new Hint(null,shape.group(1)+"（"+kind+"）",sizes.group(2),sizes.group(3),
                    null,null,sizes.group(),null));
        }
        return result;
    }

    private static String field(String raw,String key) {
        var m=Pattern.compile(key+"\\s*[:：]?\\s*([^\\s，,;；]{1,30})").matcher(raw);
        return m.find()?m.group(1):null;
    }

    static class Lines extends PDFTextStripper {
        private final Map<String,float[]> positions=new HashMap<>();
        private final Map<String,Float> baselines=new HashMap<>();
        Lines() throws IOException {}

        @Override
        protected void writeString(String text,List<TextPosition> chars) throws IOException {
            // 与提示解析共用完整型号。相同型号多次出现时不按出现顺序猜测归属。
            if (!chars.isEmpty() && baselines.size()<4096) {
                var first=chars.getFirst();
                for (String token:text.split("\\s+")) if (token.matches(".*\\p{IsHan}.*") && token.length()<=48)
                    baselines.put(token,baselines.containsKey(token)?null:Float.valueOf(first.getYDirAdj()/first.getPageHeight()));
            }
            var matches=MODEL.matcher(PdfTableHints.modelText(text));
            while (!chars.isEmpty() && positions.size()<4096 && matches.find()) {
                int group=matches.group(1)!=null?1:2;
                String code=matches.group(group);
                var p=chars.get(Math.min(matches.start(group),chars.size()-1));
                positions.put(code,positions.containsKey(code)?null:
                    new float[]{p.getXDirAdj()/p.getPageWidth(),p.getYDirAdj()/p.getPageHeight()});
            }
            super.writeString(text,chars);
        }

        private Integer nearest(String code,List<Asset> images) {
            if (code==null) return null;
            if (images.size()==1) return 0;
            var position=positions.get(code);
            if (position==null) return null;
            double min=Double.POSITIVE_INFINITY,second=Double.POSITIVE_INFINITY;
            Integer best=null;
            for (int i=0;i<images.size();i++) {
                var m=images.get(i).matrix();
                double distance=Math.hypot(m.get(8)-position[0],m.get(9)-position[1]);
                if (distance<min) { second=min; min=distance; best=i; }
                else second=Math.min(second,distance);
            }
            return min>=.45 || second-min<.035?null:best;
        }

        List<Hint> hints(String raw,List<Asset> images) {
            if (raw.stripLeading().matches("(?is)^(目录|品牌介绍|关于我们|contents|封面|封底|公司简介).*")) return List.of();
            var table=PdfTableHints.rows(raw,images,baselines);
            if (table.items().isEmpty()) return textHints(raw,images);
            // 同页可以另有带型号的单品，不能把整页都当作同一个表。
            var items=new ArrayList<>(table.items());
            if (items.size()<64 && MODEL.matcher(PdfTableHints.modelText(table.remainder())).find()) {
                textHints(table.remainder(),images).stream().limit(64-items.size()).forEach(items::add);
            }
            return items;
        }

        private List<Hint> textHints(String raw,List<Asset> images) {
            var matches=MODEL.matcher(PdfTableHints.modelText(raw));
            var starts=new ArrayList<Integer>();
            var codes=new ArrayList<String>();
            while(matches.find() && codes.size()<64) {
                starts.add(matches.start());
                codes.add(matches.group(1)!=null?matches.group(1):matches.group(2));
            }
            if (codes.isEmpty()) {
                if (raw.isBlank() && images.isEmpty()) return List.of();
                var labeled=editions(raw);
                if (!labeled.isEmpty()) return labeled;
                starts.add(0);
                codes.add(null);
            }
            starts.add(raw.length());
            var result=new ArrayList<Hint>();
            for(int i=0;i<codes.size();i++) {
                String block=raw.substring(codes.size()==1?0:starts.get(i),starts.get(i+1)).strip();
                var name=NAME.matcher(block);
                var size=SIZE.matcher(block);
                boolean sized=size.find();
                var axes=PdfTableHints.dimensions(block);
                String code=codes.get(i);
                String title=name.find()?Objects.requireNonNullElse(name.group(1),name.group(2)):null;
                if (code==null && title==null && images.isEmpty()) continue;
                result.add(new Hint(code,title,axes!=null?axes[0]:sized?size.group(1):null,axes!=null?axes[1]:sized?size.group(2):null,
                    field(block,"颜色"),field(block,"材质"),block,codes.size()>1 && images.size()==1?null:nearest(code,images)));
            }
            return result;
        }
    }
}
