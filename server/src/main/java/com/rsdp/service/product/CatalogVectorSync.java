package com.rsdp.service.product;

import com.rsdp.service.ai.VectorBackfillService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** Reconciles the catalog with the vector index in small background batches. */
@Slf4j
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
@ConditionalOnProperty(name = "rsdp.ai.catalog-vector-sync.enabled", havingValue = "true")
public class CatalogVectorSync {

    private final VectorBackfillService backfill;
    private String afterImageId;

    @Value("${rsdp.ai.catalog-vector-sync.batch-size:10}")
    private int batchSize;

    /** Keeps remote embedding requests off the scheduler used for other maintenance. */
    @Bean(defaultCandidate = false)
    public ThreadPoolTaskScheduler catalogVectorSyncScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("rsdp-catalog-vectors-");
        return scheduler;
    }

    /** Advances the cursor between ticks and revisits failed or newly eligible images on the next pass. */
    @Scheduled(scheduler = "catalogVectorSyncScheduler",
        fixedDelayString = "${rsdp.ai.catalog-vector-sync.interval-ms:60000}",
        initialDelayString = "${rsdp.ai.catalog-vector-sync.interval-ms:60000}")
    public void sync() {
        var page = backfill.indexBatch(afterImageId, Math.clamp(batchSize, 1, 100));
        afterImageId = page.nextImageId();
        if (page.counts().successCount() > 0 || page.counts().failedCount() > 0) {
            log.info("商品向量同步批次完成，新增或更新={}，失败={}",
                page.counts().successCount(), page.counts().failedCount());
        }
    }
}
