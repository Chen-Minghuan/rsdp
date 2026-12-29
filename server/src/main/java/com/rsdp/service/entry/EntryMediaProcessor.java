package com.rsdp.service.entry;

import com.rsdp.service.ai.AiCallScope;
import com.rsdp.service.ai.AiRecognitionPersistenceService;
import com.rsdp.service.ai.EmbeddingService;
import com.rsdp.service.ai.VisionService;
import com.rsdp.service.dictionary.DictResolverService;
import com.rsdp.service.dictionary.KnowledgeProductTypeService;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.RspuMaster;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.service.storage.StorageService;
import com.rsdp.service.vector.ProductVectorStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Set;

/** 使用已确认封面生成检索向量和待核建议。两个步骤相互独立，不走旧版自动建档或换图。 */
@Service
@Slf4j
@RequiredArgsConstructor
public class EntryMediaProcessor {
    private final AsyncTaskMapper tasks;
    private final RspuMapper products;
    private final ImageAssetsMapper images;
    private final StorageService storage;
    private final DictResolverService dicts;
    private final VisionService vision;
    private final EmbeddingService embedding;
    private final ProductVectorStore vectors;
    private final KnowledgeProductTypeService types;
    private final AiRecognitionPersistenceService persistence;
    private final JdbcTemplate db;
    private final org.springframework.context.ApplicationEventPublisher events;
    record SmartReview(String taskId,String target,String username,String owner) {}
    private final ObjectMapper json;

    @Value("${rsdp.ai.model}")
    private String model;
    @Value("${rsdp.ai.max-image-size:20971520}")
    private int maxBytes=20*1024*1024;

    /** 提交后投递失败时用独立事务记录，允许按原商品重试。 */
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void reject(String id) {
        db.update("""
            UPDATE async_task SET status='failed',completed_at=now(),progress=100,error_message='图片任务队列已满，请重试'
            WHERE task_id=? AND task_type='entry_media' AND status='pending'
            """,id);
    }

    /** 原子认领后复核商品、主图及内容版本，避免在图片替换后沿用旧建议。 */
    @Async("imageRecognitionExecutor")
    public void run(String id) {
        if (tasks.claimPendingTask(id)==0) return;
        try {
            var task=tasks.selectById(id);
            JsonNode args=json.readTree(task.getInputData());
            String target=args.path("rspuId").asText();
            var product=products.selectById(target);
            var image=images.selectById(args.path("imageId").asText());
            long revision=args.path("revision").asLong();
            if (product==null || image==null || image.getDeletedAt()!=null || !target.equals(image.getRspuId())
                    || !Boolean.TRUE.equals(image.getPrimary()) || image.getContentRevision()!=revision
                    || !args.path("objectKey").asText().equals(image.getStoragePath())) {
                finish(id,"failed",json.createObjectNode(),"主图已变化或商品不存在，请核对");
                return;
            }
            byte[] bytes;
            try (var stream=storage.get(image.getStoragePath())) {
                bytes=com.rsdp.util.ImageResizer.readForAnalysis(stream,maxBytes);
            }
            if (bytes.length==0 || bytes.length>maxBytes) {
                finish(id,"failed",json.createObjectNode(),"图片为空或超过识别大小限制");
                return;
            }
            try (var scope=AiCallScope.source(id,target,null,args.path("source").asText("entry_media"),product.getCategoryCode())) {
                process(id,args,task,product,image,revision,bytes);
            }
        } catch (Exception ex) {
            log.warn("读取录入图片任务失败 task={}",id,ex);
            finish(id,"failed",json.createObjectNode(),"读取主图或任务失败");
        }
    }

    private void process(String id,JsonNode args,AsyncTask task,RspuMaster product,com.rsdp.entity.ImageAssets image,
                         long revision,byte[] bytes) {
        var target=product.getRspuId();
        // 向量任务只写自己的结果。复核直接关联原始视觉任务，不复制建议、采纳或评测状态。
        var result=json.createObjectNode();
        var errors=new ArrayList<String>();
        if (args.path("vectorize").asBoolean()) {
            try {
                // 重试期间其他任务可能已补齐向量，只复用同一原图版本和模型配置的结果。
                var existing=vectors.findExisting(java.util.List.of(image.getImageId())).get(image.getImageId());
                if (existing==null || existing.sourceRevision()!=revision ||
                        !com.rsdp.service.vector.ProductVectorProfile.CURRENT.equals(existing.profileId())) {
                    var encoded=embedding.forEntry(new ByteArrayInputStream(bytes));
                    vectors.upsert(image.getImageId(),revision,encoded.inputHash(),encoded.vector());
                }
                result.put("vectorReady",true);
            } catch (Exception ex) {
                log.warn("录入向量失败 task={}",id,ex);
                String error=ex instanceof com.rsdp.exception.BusinessException ? "向量受预算或业务限制" : "向量生成或写入失败";
                result.put("vectorError",error);
                errors.add(error);
            }
        }
        if (args.path("recognize").asBoolean()) {
            db.update("UPDATE async_task SET progress=55,result_data=?::jsonb WHERE task_id=? AND status='processing'",
                result.toString(),id);
            try {
                suggest(id,product,image.getImageId(),revision,bytes,result,args.hasNonNull("reviewOwner"));
                result.set("fieldSuggestions",json.valueToTree(ProductAiFields.suggestions(result)));
                result.put("visionReady",true);
            } catch (Exception ex) {
                log.warn("录入视觉建议失败 task={}",id,ex);
                String error=vision.simulated() ? "模拟模式不生成商品建议"
                    : ex instanceof com.rsdp.exception.BusinessException ? "视觉受预算或业务限制" : "视觉识别或建议校验失败";
                result.put("visionError",error);
                errors.add(error);
            }
        }
        boolean any=result.path("visionReady").asBoolean() || result.path("vectorReady").asBoolean();
        // 向量失败只需重试向量，不改变已完成的视觉判断。
        boolean smart=args.hasNonNull("reviewOwner") && "smart".equals(args.path("reviewMode").asText())
            && result.path("visionReady").asBoolean();
        if (smart) result.put("autoNote",ProductAiReview.AUTO_WAIT);
        finish(id,errors.isEmpty()?"done":any?"partial_success":"failed",result,
            errors.isEmpty()?null:String.join("，",errors));
        if (smart) events.publishEvent(new SmartReview(id,target,task.getCreatedBy(),args.path("reviewOwner").asText()));
    }

    private void finish(String id,String status,ObjectNode result,String error) {
        db.update("""
            UPDATE async_task SET status=?,progress=100,result_data=?::jsonb,error_message=?,completed_at=now()
            WHERE task_id=? AND status='processing'
            """,status,result.toString(),error,id);
    }

    private java.util.List<String> clean(java.util.List<String> labels) {
        return labels==null?java.util.List.of():labels.stream().filter(StringUtils::hasText).limit(16).toList();
    }

    private void suggest(String id,RspuMaster product,String image,long revision,byte[] bytes,ObjectNode result,boolean smart) {
        long start=System.nanoTime();
        var labels=analyze(id,product.getCategoryCode(),product.getProductTypeCode(),revision,bytes,result,smart);
        result.put("model",model);
        persistence.saveSuggestion(id,product.getRspuId(),image,revision,model,labels,
            (int)((System.nanoTime()-start)/1_000_000));
    }

    com.rsdp.dto.AiLabels analyze(String id,String category,String type,long revision,byte[] bytes,ObjectNode result) {
        return analyze(id,category,type,revision,bytes,result,false);
    }

    private com.rsdp.dto.AiLabels analyze(String id,String category,String type,long revision,byte[] bytes,ObjectNode result,boolean smart) {
        vision.requireProductModel();
        if (StringUtils.hasText(type)) result.put("knownType",type);
        if (!StringUtils.hasText(type)) {
            try {
                var options=types.listActive().stream().filter(t -> category.equals(t.getSchemaCategoryCode())
                    && category.equals(t.getBusinessCategoryCode())).toList();
                if (!options.isEmpty()) {
                    var prediction=vision.classifyCategoryShadow(new ByteArrayInputStream(bytes),Set.of(category),options);
                    if (prediction!=null && category.equals(prediction.categoryCode()) && prediction.productType()!=null) {
                        type=types.validateCode(category,prediction.productType());
                        result.put("suggestedType",type);
                        result.put("typeConfidence",prediction.confidence());
                        for (var option:options) {
                            if (option.getTypeCode().equals(type)) result.put("suggestedTypeName",option.getTypeName());
                        }
                    }
                }
            } catch (RuntimeException ex) {
                log.warn("二级类型建议不可用，沿用一级品类 task={}",id);
            }
        }
        // 首轮猜测的扶手椅会把“无扶手”从词表中排除。先独立识别两侧，再用已证实的类型做本地校验。
        boolean verifyArms="FS".equals(category) && "ARMCHAIR".equals(type) && !result.hasNonNull("knownType");
        var input=new ByteArrayInputStream(bytes);
        var labels=smart ? vision.recognizeForAdoption(input,category,verifyArms ? null : type)
            : vision.recognizeTypedImage(input,null,category,verifyArms ? null : type);
        // 在独立对象上校验建议，避免变更已保存的分类或六维。
        var scope=new RspuMaster();
        scope.setCategoryCode(category);
        scope.setProductTypeCode(verifyArms ? null : type);
        var prediction=persistence.reviewSuggestions(scope,labels);
        if (verifyArms) {
            if (SeatEvidence.specificArms(prediction.tags().get("C"),prediction.certainty().get("C"))) {
                scope.setProductTypeCode(type);
                prediction=persistence.reviewSuggestions(scope,labels);
            } else {
                result.remove(java.util.List.of("suggestedType","suggestedTypeName","typeConfidence"));
            }
        }
        // 原始建议保留缺失自评的状态。智能模式在写入锁内按本次证据重选并标明推测。
        var levels=new java.util.LinkedHashMap<>(prediction.certainty());
        levels.replaceAll((axis,level)->labels.getSixDimCertainty().containsKey(axis)?level:"unknown");
        result.put("promptVersion",smart ? "product-v6" : "product-v5");
        result.put("categoryCode",category).put("style",labels.getStyle()).put("imageRevision",revision);
        result.put("suggestedStyle",dicts.resolveCodeByName("style",labels.getStyle()));
        result.put("confidence",labels.getConfidence());
        result.set("ambiguousDimensions",json.valueToTree(labels.getSixDimAlternatives().keySet()));
        String color=labels.getColorPrimaryName();
        if (ProductAiReview.usableColor(color))
            result.put("color",color.strip());
        result.set("material",json.valueToTree(dicts.resolveCodesByNames("material",clean(labels.getMaterialTags()))));
        result.set("fabric",json.valueToTree(dicts.resolveCodesByNames("fabric",clean(labels.getFabricTags()))));
        result.set("scene",json.valueToTree(dicts.resolveCodesByNames("scene",clean(labels.getSceneTags()))));
        result.set("sixDimSuggestions",json.valueToTree(prediction.tags()));
        result.set("sixDimCertainty",json.valueToTree(levels));
        if (prediction.warning()!=null) {
            result.put("sixDimWarning",prediction.warning());
            result.set("conflictDimensions",json.valueToTree(prediction.conflicts()));
        }
        return labels;
    }
}
