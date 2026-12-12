package com.rsdp.migration;

import com.rsdp.config.CacheConfig;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;

/** Installs the reviewed dictionary and converts historical scalar tags without reclassifying them. */
@Component
@RequiredArgsConstructor
public class SixDimCatalogMigration {
    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;

    /** Applies the seed and wraps historical scalars in arrays. Re-running is safe. */
    @Transactional
    @CacheEvict(cacheNames = {CacheConfig.CACHE_NAME_DICTS, CacheConfig.CACHE_NAME_SIX_DIM_SCHEMA}, allEntries = true)
    public void execute() {
        ResourceDatabasePopulator seed = new ResourceDatabasePopulator(
            new ClassPathResource("dictionary/six_dim_catalog.sql"));
        seed.setSqlScriptEncoding("UTF-8");
        seed.execute(dataSource);

        jdbcTemplate.update("""
            UPDATE rspu_master r SET six_dim_tags = (
                SELECT jsonb_object_agg(tag.key, CASE WHEN tag.key NOT IN ('A', 'B', 'C', 'D', 'E', 'F') THEN tag.value ELSE CASE jsonb_typeof(tag.value)
                    WHEN 'string' THEN jsonb_build_array(tag.value)
                    WHEN 'null' THEN '[]'::jsonb
                    ELSE tag.value END END)
                FROM jsonb_each(r.six_dim_tags) tag
            )
            WHERE jsonb_typeof(r.six_dim_tags) = 'object'
              AND EXISTS (
                SELECT 1 FROM jsonb_each(CASE WHEN jsonb_typeof(r.six_dim_tags) = 'object'
                    THEN r.six_dim_tags ELSE '{}'::jsonb END) tag
                WHERE tag.key IN ('A', 'B', 'C', 'D', 'E', 'F')
                  AND jsonb_typeof(tag.value) IN ('string', 'null')
              )
            """);
    }
}
