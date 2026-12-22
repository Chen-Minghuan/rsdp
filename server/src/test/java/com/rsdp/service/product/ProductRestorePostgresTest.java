package com.rsdp.service.product;

import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuVariantMapper;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.sql.DriverManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 用同一连接的临时表验证三个生产 Mapper，避免接触业务表。 */
@EnabledIfEnvironmentVariable(named = "RSDP_TEST_POSTGRES_URL", matches = ".+")
class ProductRestorePostgresTest {
    @Test
    void restoresOnlyChildrenDeletedWithThisMaster() throws Exception {
        var config = new Configuration();
        config.addMapper(RspuMapper.class);
        config.addMapper(RspuVariantMapper.class);
        config.addMapper(RskuSupplyMapper.class);
        var factory = new SqlSessionFactoryBuilder().build(config);
        try (var connection = DriverManager.getConnection(System.getenv("RSDP_TEST_POSTGRES_URL"),
                System.getenv("RSDP_TEST_POSTGRES_USER"), System.getenv("RSDP_TEST_POSTGRES_PASSWORD"))) {
            connection.setAutoCommit(false);
            try (var session = factory.openSession(connection); var sql = connection.createStatement()) {
                sql.execute("SET LOCAL search_path = pg_temp");
                sql.execute("CREATE TEMP TABLE rspu_master (rspu_id text PRIMARY KEY, deleted_at timestamp, updated_at timestamp)");
                sql.execute("INSERT INTO rspu_master VALUES ('a', now()), ('b', now())");
                var children = java.util.List.of("rspu_variant", "rsku_supply");
                for (String table : children) {
                    sql.execute("CREATE TEMP TABLE " + table
                        + " (id text PRIMARY KEY, rspu_id text, deleted_at timestamp, updated_at timestamp)");
                    sql.execute("INSERT INTO " + table + " VALUES ('same', 'a', now()),"
                        + " ('isolated', 'a', now() - interval '1 second'), ('other', 'b', now())");
                }
                var variants = session.getMapper(RspuVariantMapper.class);
                var supplies = session.getMapper(RskuSupplyMapper.class);
                assertEquals(1, variants.restoreByRspuId("a"));
                assertEquals(1, supplies.restoreByRspuId("a"));
                assertEquals(1, session.getMapper(RspuMapper.class).restoreById("a"));
                assertEquals(0, variants.restoreByRspuId("a"));
                assertEquals(0, supplies.restoreByRspuId("a"));
                for (String table : children) {
                    try (var result = sql.executeQuery("SELECT count(*), count(*) FILTER (WHERE id='same' AND deleted_at IS NULL),"
                            + " count(*) FILTER (WHERE id='isolated' AND deleted_at=now() - interval '1 second'),"
                            + " count(*) FILTER (WHERE id='other' AND deleted_at=now()) FROM " + table)) {
                        assertTrue(result.next());
                        assertEquals(3, result.getInt(1), table);
                        assertEquals(1, result.getInt(2), table);
                        assertEquals(1, result.getInt(3), table);
                        assertEquals(1, result.getInt(4), table);
                    }
                }
                session.rollback(true);
            }
        }
    }
}
