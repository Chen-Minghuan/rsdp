package com.rsdp.service.entry;

import com.rsdp.service.ai.AiCallScope;
import com.rsdp.service.ai.VisionService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.PdfEntry.*;
import com.rsdp.exception.BusinessException;
import com.rsdp.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import static com.rsdp.service.entry.SingleEntryService.owner;

@Service
@RequiredArgsConstructor
public class PdfEntrySources {
    private final PdfEntryAccess access;
    private final ProductEntryLedger ledger;
    private final SingleEntryMedia media;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final VisionService vision;
    private final Semaphore slots=new Semaphore(2);
    @Value("${rsdp.pdf-entry.max-file-size-mb:200}") private int maxMb;
    @Value("${rsdp.document-import.pdf.max-pages:100}") private int maxPages;
    @Value("${rsdp.document-import.pdf.render-dpi:200}") private float dpi;

    /** 只保存签名、页数校验通过的 PDF，不进入旧自动建档队列。 */
    @Transactional
    public String upload(MultipartFile file) throws IOException {
        int operator=access.version();
        if (!slots.tryAcquire()) throw new BusinessException("画册处理中，请稍后重试");
        try {
            var pdf=PdfFileValidator.readValidated(file,maxMb*1024L*1024,maxPages);
            return saveSource(file.getOriginalFilename(),pdf,operator);
        } finally { slots.release(); }
    }

    private String saveSource(String name,PdfFileValidator.ValidatedPdf pdf,int operator) {
        byte[] bytes=pdf.bytes();
        String hash=ContentHashes.sha256Hex(bytes);
        String id="pdf-"+UUID.randomUUID();
        var book=new Book(Objects.toString(name,"画册.pdf"),hash,pdf.pages(),operator,new ArrayList<>(),null);
        db.update("INSERT INTO product_entry_task(task_id,owner_id,source_kind,settings_cipher) VALUES(?,?,'pdf',?)",
            id,owner(),ledger.seal(book));
        // 使用已知长度的流，避免 JDBC setBytes 再复制一份完整画册。
        db.update("INSERT INTO entry_pdf_asset(asset_id,task_id,content_hash,kind,payload) VALUES(?,?,?,'pdf',?)", ps -> {
            ps.setObject(1,UUID.randomUUID());
            ps.setString(2,id);
            ps.setString(3,hash);
            ps.setBinaryStream(4,new ByteArrayInputStream(bytes),bytes.length);
        });
        return id;
    }

    void update(String id,Book book) {
        db.update("UPDATE product_entry_task SET settings_cipher=?,revision=revision+1,updated_at=now() WHERE task_id=?",
            ledger.seal(book),id);
        db.update("""
            UPDATE entry_single_media SET expires_at=now()+interval '30 days'
            WHERE owner_id=? AND locator->>'pdfTask'=? AND expires_at>now()
            """,owner(),id);
    }

    private Asset store(String id,BufferedImage image,List<Float> matrix) throws IOException {
        var bytes=PdfBookParser.png(image);
        var hash=ContentHashes.sha256Hex(bytes);
        var existing=db.queryForList("SELECT asset_id FROM entry_pdf_asset WHERE task_id=? AND kind='image' AND content_hash=?",
            UUID.class,id,hash);
        UUID key=existing.isEmpty()?UUID.randomUUID():existing.getFirst();
        if (existing.isEmpty()) {
            if (db.queryForObject("SELECT sum(octet_length(payload)) FROM entry_pdf_asset WHERE task_id=?",Long.class,id)
                +bytes.length>1024L*1024*1024) throw new IOException("任务素材超过 1GB");
            db.update("INSERT INTO entry_pdf_asset(asset_id,task_id,content_hash,kind,payload) VALUES(?,?,?,'image',?)",
                key,id,hash,bytes);
        }
        return new Asset(key,hash,image.getWidth(),image.getHeight(),matrix);
    }

    /** 一次只处理指定页。重试不替换已保存的草稿和裁剪证据。 */
    @Transactional
    public Page parse(String id,long revision,int page,int correction,boolean retry) {
        ledger.editable(id,owner(),revision);
        var book=access.read(id);
        if (page<1 || page>book.count() || !Set.of(0,90,180,270).contains(correction)) throw new BusinessException("页码或角度无效");
        var previous=book.pages().stream().filter(p->p.number()==page).findFirst().orElse(null);
        Page parsed;
        if (!retry && previous!=null && previous.failure()==null && previous.correction()==correction) parsed=previous;
        else {
            var before=db.queryForList("SELECT asset_id FROM entry_pdf_asset WHERE task_id=?",UUID.class,id);
            if (!slots.tryAcquire()) throw new BusinessException("画册解析繁忙，请稍后重试");
            try {
                var source=db.queryForObject("SELECT payload FROM entry_pdf_asset WHERE task_id=? AND kind='pdf'",byte[].class,id);
                parsed=PdfBookParser.parse(source,page,correction,dpi,(pixels,matrix)->store(id,pixels,matrix));
            } catch(IOException | IllegalArgumentException | IllegalStateException e) {
                db.update("DELETE FROM entry_pdf_asset WHERE task_id=? AND NOT(asset_id=ANY(?))",id,before.toArray(UUID[]::new));
                if (previous!=null && previous.preview()!=null) throw new BusinessException("重解析失败，保留上次页面");
                parsed=new Page(page,0,correction,0,null,"",null,null,List.of(),List.of(),List.of(),"页面异常或超过资源限制，请重试或跳过");
            } finally { slots.release(); }
        }
        book.pages().removeIf(p->p.number()==page);
        book.pages().add(parsed);
        update(id,book);
        return parsed;
    }

    /** 原图预览，不能读取 PDF 文件本身或其他任务的素材。 */
    public byte[] image(String id,UUID source) {
        access.read(id);
        return bytes(id,source);
    }

    record BookImage(String name,String bookHash,Asset asset,byte[] bytes) {}

    // 工作表持锁后再锁画册。按当前页重验来源，不能直接传缩略图、过期资产或其他页的 ID。
    BookImage supplement(String id,int number,UUID source) {
        if (db.queryForList("""
                SELECT task_id FROM product_entry_task WHERE task_id=? AND owner_id=? AND source_kind='pdf' FOR UPDATE
                """,String.class,id,owner()).isEmpty())
            throw new BusinessException(410,"画册已关闭或无权访问");
        var book=access.read(id);
        var page=book.pages().stream().filter(p->p.number()==number && p.failure()==null && p.preview()!=null)
            .findFirst().orElseThrow(()->new BusinessException("请先解析所选画册页"));
        var asset=page.preview().id().equals(source) ? page.preview() : page.images().stream()
            .filter(a->a.id().equals(source)).findFirst().orElseThrow(()->new BusinessException("图片不属于所选画册页"));
        return new BookImage(book.name(),book.hash(),asset,bytes(id,source));
    }

    /** 等比缩略后供工作表在本地比图。解码时采样，避免并发请求持有多张完整大图。 */
    public byte[] thumbnail(String id,UUID source) throws IOException {
        var data=image(id,source);
        try (var in=new javax.imageio.stream.MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            var reader=ImageIO.getImageReadersByFormatName("png").next();
            try {
                reader.setInput(in,true,true);
                int size=Math.max(reader.getWidth(0),reader.getHeight(0));
                if (size<=256) return data;
                var param=reader.getDefaultReadParam();
                int step=Math.max(1,size/512);
                param.setSourceSubsampling(step,step,0,0);
                return PdfBookParser.png(PdfBookParser.resize(reader.read(0,param),256));
            } finally { reader.dispose(); }
        }
    }

    private byte[] bytes(String id,UUID source) {
        return db.queryForList("SELECT payload FROM entry_pdf_asset WHERE task_id=? AND asset_id=? AND kind='image'",
            byte[].class,id,source).stream().findFirst().orElseThrow(()->new BusinessException("找不到画册图片"));
    }

    private BufferedImage decode(String id,UUID source) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(bytes(id,source)));
    }

    /** 仅显式请求定位。按账号、像素和模型版本串行复用成功响应（含空匹配）。 */
    @Transactional(rollbackFor=Exception.class)
    public Detection detect(String id,UUID source) throws IOException {
        var book=access.read(id);
        if (book.pages().stream().noneMatch(p->p.preview()!=null && (p.preview().id().equals(source)
            || p.images().stream().anyMatch(a->a.id().equals(source)))))
            throw new BusinessException("请重新选择当前页图或原图");
        var hash=db.queryForList("SELECT content_hash FROM entry_pdf_asset WHERE task_id=? AND asset_id=? AND kind='image'",
            String.class,id,source).stream().findFirst().orElseThrow(()->new BusinessException("图片不可用"));
        db.queryForList("SELECT pg_advisory_xact_lock(hashtext(?))",owner()+hash);
        var cache=db.queryForList("""
            SELECT a.detection_cipher FROM entry_pdf_asset a JOIN product_entry_task t USING(task_id)
            WHERE t.owner_id=? AND a.content_hash=? AND a.detection_cipher IS NOT NULL
              AND t.source_kind='pdf' AND t.updated_at>now()-interval '30 days'
            """,String.class,owner(),hash);
        for (var cipher:cache) {
            var result=ledger.open(cipher,Detection.class);
            if (vision.pdfDetector().equals(result.model())) return result;
        }
        var input=PdfBookParser.resize(decode(id,source),2048);
        Detection result;
        try (var scope=AiCallScope.source(id,null,id,"pdf_entry",null)) {
            result=new Detection(vision.pdfDetector(),input.getWidth(),input.getHeight(),
                PdfSubjectFrames.refine(input,vision.pdfSubjects(PdfBookParser.png(input))));
        }
        db.update("UPDATE entry_pdf_asset SET detection_cipher=? WHERE asset_id=?",ledger.seal(result),source);
        return result;
    }

    /** 在已定向的原像素或同版页图上裁剪，预览与模型只等比缩放，没有补边。 */
    @Transactional(rollbackFor=Exception.class)
    public SingleEntryMedia.Temp crop(String id,long revision,Crop request) throws IOException {
        ledger.editable(id,owner(),revision);
        var book=access.read(id);
        var page=book.pages().stream().filter(p->p.number()==request.page() && p.preview()!=null)
            .findFirst().orElseThrow(()->new BusinessException("请先解析本页"));
        var asset=page.preview().id().equals(request.source())?page.preview():page.images().stream()
            .filter(a->a.id().equals(request.source())).findFirst().orElseThrow(()->new BusinessException("原图不在本页"));
        var rect=PdfBookParser.rectangle(request.box(),asset.width(),asset.height());
        double ratio=Math.min(1,2048d/Math.max(asset.width(),asset.height()));
        var locator=json.createObjectNode().put("pdfTask",id).put("file",book.name()).put("fileHash",book.hash())
            .put("sourceVersion",1).put("page",page.number()).put("rotation",page.rotation())
            .put("correction",page.correction()).put("renderScale",page.scale()).put("coordinates","top-left-normalized")
            .put("padding",0).put("inputWidth",Math.max(1,(int)(asset.width()*ratio)))
            .put("inputHeight",Math.max(1,(int)(asset.height()*ratio))).put("cropVersion",Math.max(1,request.version()));
        locator.set("sampled",json.valueToTree(page.sampled()));
        locator.set("bounds",json.valueToTree(page.bounds()));
        locator.set("source",json.valueToTree(asset));
        locator.set("box",json.valueToTree(request.box()));
        locator.set("pixels",json.valueToTree(rect));
        // 同任务同来源同像素时沿用首次裁图证据。JSONB @> 对数组不校验顺序，像素必须逐项相等。
        var existing=db.query("""
            SELECT media_id,content_hash FROM entry_single_media WHERE owner_id=? AND locator->>'pdfTask'=?
              AND locator->>'page'=? AND locator->'source'->>'id'=? AND locator->>'correction'=?
              AND locator->'pixels'=?::jsonb AND expires_at>now() LIMIT 1
            """,(r,i)->new SingleEntryMedia.Temp(r.getObject(1,UUID.class),rect[2],rect[3],r.getString(2)),
            owner(),id,""+page.number(),asset.id().toString(),""+page.correction(),locator.get("pixels").toString());
        if (!existing.isEmpty()) return existing.getFirst();
        byte[] bytes;
        if (rect[2]==asset.width() && rect[3]==asset.height()) bytes=bytes(id,asset.id());
        else bytes=PdfBookParser.png(decode(id,asset.id()).getSubimage(rect[0],rect[1],rect[2],rect[3]));
        if (db.queryForObject("""
            SELECT coalesce(sum(octet_length(pixels)),0) FROM entry_single_media
            WHERE owner_id=? AND locator->>'pdfTask'=?
            """,Long.class,owner(),id)+bytes.length>1024L*1024*1024)
            throw new BusinessException("本任务裁剪素材超过 1GB，请分册处理");
        return media.store(bytes,locator);
    }

    /** 回收过期画册二进制，已建档的图片与来源记录独立保留。 */
    @Scheduled(cron="0 35 3 * * *")
    public void expire() {
        db.update("""
            DELETE FROM entry_pdf_asset WHERE task_id IN (
                SELECT task_id FROM product_entry_task WHERE source_kind='pdf' AND updated_at<=now()-interval '30 days'
                AND NOT EXISTS (SELECT 1 FROM product_entry_confirmation c
                    WHERE c.task_id=product_entry_task.task_id AND c.status='running') FOR UPDATE SKIP LOCKED)
            """);
    }
}
