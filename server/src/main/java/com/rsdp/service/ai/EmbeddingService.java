package com.rsdp.service.ai;

import com.rsdp.dto.DashScopeEmbeddingRequest;
import com.rsdp.dto.DashScopeEmbeddingResponse;
import com.rsdp.exception.ExternalServiceException;
import com.rsdp.util.ImageResizer;
import com.rsdp.service.vector.ProductVectorProfile;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.InputStream;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * 图片/文本 embedding 服务。
 * <p>当前使用 DashScope 多模态 embedding API。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmbeddingService {

    private final RestClient embeddingRestClient;

    // 图搜和录入共用近期有效向量，键包含模型、编码配置及实际送出的图片哈希。强制重建、历史回填继续走原始编码路径。
    private record Recent(float[] vector, long expires) {}
    private final java.util.LinkedHashMap<String,Recent> recentVectors = new java.util.LinkedHashMap<>();
    private final Object[] locks = java.util.stream.IntStream.range(0,64).mapToObj(i -> new Object()).toArray();

    @Value("${rsdp.ai.embedding-model}")
    private String embeddingModel;

    /**
     * 图片 embedding 结果：向量 + 实际送入 API 字节的 SHA-256。
     *
     * @param vector    浮点向量（维度取决于当前编码配置）
     * @param inputHash 实际送入 embedding API 的字节 SHA-256 hex（缩放后），
     *                  用于向量重建时识别"输入未变化、无需重编码"
     */
    public record ImageEmbedding(float[] vector, String inputHash) {
    }

    /**
     * 根据图片流生成 embedding 向量。
     *
     * <p>送 Embedding API 前会将长边超过 1024px 的图片等比缩放为 JPEG，
     * 减少传输体积；缩放失败时降级使用原图，不阻断流程。</p>
     *
     * @param imageStream 图片输入流
     * @return 浮点向量
     */
    public float[] embedImage(InputStream imageStream) {
        return encode(imageStream, true).vector();
    }

    /**
     * 根据图片流生成 embedding 向量，并返回实际送入 API 字节的 SHA-256。
     *
     * <p>送 Embedding API 前会将长边超过 1024px 的图片等比缩放为 JPEG，
     * 减少传输体积；缩放失败时降级使用原图，不阻断流程。
     * {@code inputHash} 针对缩放后的实际字节计算，保证与向量输入严格一致。</p>
     *
     * @param imageStream 图片输入流
     * @return 向量与输入哈希的封装
     */
    public ImageEmbedding embedImageWithHash(InputStream imageStream) {
        return encode(imageStream, false);
    }

    /** 生成录入图片的向量与模型信息。 */
    public ImageEmbedding forEntry(InputStream stream) {
        return encode(stream, true);
    }

    private ImageEmbedding encode(InputStream imageStream, boolean reuse) {
        try (imageStream) {
            byte[] bytes = imageStream.readAllBytes();
            if (bytes.length == 0) {
                throw new ExternalServiceException("图片流为空");
            }
            byte[] actualBytes = resizeIfNecessary(bytes);
            String inputHash = sha256Hex(actualBytes);
            if (!reuse) return new ImageEmbedding(embedImageBase64(Base64.getEncoder().encodeToString(actualBytes)), inputHash);
            String key = ProductVectorProfile.CURRENT + ":" + embeddingModel + ":" + inputHash;
            synchronized (locks[Math.floorMod(key.hashCode(), locks.length)]) {
                synchronized (recentVectors) {
                    var recent = recentVectors.get(key);
                    if (recent != null && recent.expires() > System.currentTimeMillis())
                        return new ImageEmbedding(recent.vector().clone(), inputHash);
                }
                var vector = embedImageBase64(Base64.getEncoder().encodeToString(actualBytes));
                try {
                    ProductVectorProfile.validate(vector);
                    synchronized (recentVectors) {
                        recentVectors.put(key, new Recent(vector.clone(), System.currentTimeMillis() + 1800000L));
                        if (recentVectors.size() > 256) recentVectors.pollFirstEntry();
                    }
                } catch (IllegalArgumentException invalid) {
                    // 缓存只接收可入库的向量。保留原调用方的校验与降级语义。
                    log.warn("向量未写入短期缓存：{}", invalid.getMessage());
                }
                return new ImageEmbedding(vector, inputHash);
            }
        } catch (IOException e) {
            log.error("读取图片流失败", e);
            throw new ExternalServiceException("读取图片流失败", e);
        }
    }

    /** 计算字节数组的 SHA-256 hex（小写）。 */
    private String sha256Hex(byte[] bytes) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest(bytes)) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 算法不可用", e);
        }
    }

    private byte[] resizeIfNecessary(byte[] bytes) {
        try {
            return ImageResizer.resizeToJpeg(bytes, ImageResizer.DEFAULT_MAX_DIMENSION, ImageResizer.DEFAULT_JPEG_QUALITY);
        } catch (Exception e) {
            log.warn("图片缩放失败，降级使用原图生成 embedding: {}", e.getMessage());
            return bytes;
        }
    }

    /**
     * 根据图片 Base64 生成 embedding 向量。
     *
     * @param base64 图片 Base64 编码（不含 data URI 前缀）
     * @return 浮点向量
     */
    public float[] embedImageBase64(String base64) {
        DashScopeEmbeddingRequest.Input input = new DashScopeEmbeddingRequest.Input(
            List.of(Map.of("image", "data:image/jpeg;base64," + base64))
        );
        DashScopeEmbeddingRequest request = new DashScopeEmbeddingRequest(embeddingModel, input);
        return executeEmbedding(request);
    }

    /**
     * 根据文本生成 embedding 向量。
     *
     * @param text 文本
     * @return 浮点向量
     */
    public float[] embedText(String text) {
        DashScopeEmbeddingRequest.Input input = new DashScopeEmbeddingRequest.Input(
            List.of(Map.of("text", text))
        );
        DashScopeEmbeddingRequest request = new DashScopeEmbeddingRequest(embeddingModel, input);
        return executeEmbedding(request);
    }

    private float[] executeEmbedding(DashScopeEmbeddingRequest request) {
        long start = System.currentTimeMillis();
        DashScopeEmbeddingResponse response;
        try (var scope=AiCallScope.call(request.getInput().getContents().getFirst().containsKey("image")?"图片向量":"文本向量",embeddingModel,true)) {
            response = embeddingRestClient.post()
                .body(request)
                .retrieve()
                .body(DashScopeEmbeddingResponse.class);
        } catch (com.rsdp.exception.BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new ExternalServiceException("Embedding API 调用失败: " + e.getClass().getSimpleName());
        }
        long cost = System.currentTimeMillis() - start;
        log.info("Embedding 生成完成，耗时 {}ms", cost);

        if (response == null || response.getOutput() == null
            || response.getOutput().getEmbeddings() == null
            || response.getOutput().getEmbeddings().isEmpty()) {
            throw new ExternalServiceException("Embedding API 返回为空");
        }

        List<Double> values = response.getOutput().getEmbeddings().get(0).getEmbedding();
        if (values == null || values.isEmpty()) {
            throw new ExternalServiceException("Embedding API 返回向量值为空");
        }
        float[] result = new float[values.size()];
        for (int i = 0; i < values.size(); i++) {
            result[i] = values.get(i).floatValue();
        }
        return result;
    }
}
