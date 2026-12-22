package com.rsdp.service.product;

import com.rsdp.service.ai.EmbeddingService;

import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ExternalServiceException;
import com.rsdp.service.vector.ProductVectorProfile;
import com.rsdp.service.vector.ProductVectorStore;
import com.rsdp.service.vector.VectorHit;
import com.rsdp.util.ImageUploadValidator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Stores short-lived search queries and scores the current visible catalog on demand. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ScopedCatalogSearchService {
    private static final int MAX_IMAGE_BYTES = 10 * 1024 * 1024;
    private static final int MAX_QUERIES = 256;
    private static final long TTL_MS = Duration.ofMinutes(30).toMillis();

    private final EmbeddingService embeddings;
    private final ProductVectorStore vectors;
    private final ProductQueryService products;
    private final ImageUploadValidator images;

    private final Map<String, Query> queries = new LinkedHashMap<>(16, 0.75f, true);

    /** Encodes text or an uploaded reference image once. Only the query vector and text stay in memory. */
    public Started start(String actor, String scope, String description, MultipartFile image) {
        String text = description == null ? "" : description.strip();
        if (actor == null || !scope.matches("[a-f0-9]{64}") || text.length() > 120
            || text.isEmpty() == (image == null)) {
            throw new BusinessException("请选择文字描述或一张参考图");
        }
        float[] vector = null;
        if (image != null) {
            images.validate(image, MAX_IMAGE_BYTES);
            try (var stream = image.getInputStream()) {
                vector = embeddings.embedImage(stream);
                ProductVectorProfile.validate(vector);
            } catch (IOException e) {
                throw new BusinessException("参考图读取失败，请重新上传");
            } catch (ExternalServiceException | IllegalArgumentException e) {
                throw new BusinessException("参考图搜索暂时不可用，请重试");
            }
        } else {
            try {
                float[] encoded = embeddings.embedText(text);
                ProductVectorProfile.validate(encoded);
                vector = encoded;
            } catch (ExternalServiceException | IllegalArgumentException e) {
                log.warn("目录描述搜索回退到商品名称和编码，原因={}", e.getClass().getSimpleName());
            }
        }
        String id = UUID.randomUUID().toString();
        synchronized (queries) {
            queries.put(id, new Query(actor, scope, text.toLowerCase(Locale.ROOT), vector,
                System.currentTimeMillis() + TTL_MS));
            if (queries.size() > MAX_QUERIES) {
                queries.remove(queries.keySet().iterator().next());
            }
        }
        return new Started(id, vector == null);
    }

    /** Scores only candidates authorized at request time. Exact and partial field matches retain their priority. */
    public List<Hit> rank(String actor, String scope, String searchId, List<String> candidateIds) {
        Query query;
        synchronized (queries) {
            query = queries.get(searchId);
            if (query != null && query.expiresAt() <= System.currentTimeMillis()) {
                queries.remove(searchId);
                query = null;
            }
        }
        if (query == null || !Objects.equals(actor, query.actor()) || !query.scope().equals(scope)) {
            throw new BusinessException("智能搜索已失效，请重新提交描述或参考图");
        }
        List<RspuMaster> visible = products.visibleCatalogSearchCandidates(candidateIds);
        if (visible.isEmpty()) return List.of();
        Map<String, Double> distances = query.vector() == null ? Map.of() : vectors.scoreCatalogCandidates(
            query.vector(), visible.stream().map(RspuMaster::getRspuId).toList()).stream()
            .collect(Collectors.toMap(VectorHit::rspuId, VectorHit::distance));
        String text = query.text();
        return visible.stream().map(product -> new Hit(product.getRspuId(),
            lexicalRank(product, text), distances.get(product.getRspuId())))
            .filter(hit -> hit.lexicalRank() > 0 || hit.distance() != null).toList();
    }

    private int lexicalRank(RspuMaster product, String text) {
        if (text.isEmpty()) return 0;
        return Stream.of(product.getProductName(), product.getRspuCode(), product.getExternalCode(), product.getRspuId())
            .filter(Objects::nonNull).map(value -> value.toLowerCase(Locale.ROOT))
            .mapToInt(value -> value.equals(text) ? 2 : value.contains(text) ? 1 : 0)
            .max().orElse(0);
    }

    public record Started(String searchId, boolean keywordOnly) {}
    public record Hit(String rspuId, int lexicalRank, Double distance) {}
    private record Query(String actor, String scope, String text, float[] vector, long expiresAt) {}
}
