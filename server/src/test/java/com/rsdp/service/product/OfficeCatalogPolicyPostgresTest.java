package com.rsdp.service.product;

import com.rsdp.service.system.AuditLogService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.response.OfficeCatalogPolicyResponse.Link;
import com.rsdp.dto.response.OfficeCatalogPolicyResponse.Price;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

@EnabledIfEnvironmentVariable(named = "RSDP_TEST_POSTGRES_URL", matches = ".+")
class OfficeCatalogPolicyPostgresTest {
    @Test
    void keepsGrantsIsolatedAndSuppressesTheEntireConfirmedSharedProduct() {
        var source = new DriverManagerDataSource(System.getenv("RSDP_TEST_POSTGRES_URL"),
            System.getenv("RSDP_TEST_POSTGRES_USER"), System.getenv("RSDP_TEST_POSTGRES_PASSWORD"));
        String schema = "office_policy_" + UUID.randomUUID().toString().replace("-", "");
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("create schema " + schema);
        try {
            source.setSchema(schema);
            jdbc.execute("create table rspu_master (rspu_id varchar(64) primary key, status text, deleted_at timestamptz)");
            jdbc.execute("""
                create table rspu_variant (variant_id varchar(64) primary key, rspu_id varchar(64) references rspu_master,
                    status text, deleted_at timestamptz)
                """);
            jdbc.execute("""
                create table office_product_review_source (workspace_id varchar(64), office_product_id uuid,
                    rspu_id varchar(64), variant_mapping jsonb, primary key (workspace_id, office_product_id))
                """);
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/V33__office_catalog_display_price.sql"))
                .execute(source);
            jdbc.update("insert into rspu_master (rspu_id, status) values ('P1', 'active'), ('P2', 'active')");
            jdbc.update("""
                insert into rspu_variant (variant_id, rspu_id, status)
                values ('PV1', 'P1', 'active'), ('PV2', 'P1', 'active'), ('PV3', 'P2', 'active')
                """);
            var service = new OfficeCatalogPolicyService(jdbc, new ObjectMapper(), mock(AuditLogService.class));
            var workspaceA = "WS-A";
            var workspaceB = "WS-B";
            var localId = UUID.randomUUID();
            var localVariant = UUID.randomUUID();
            var aPrice = new BigDecimal("1200.00");
            var bPrice = new BigDecimal("1400.00");
            assertEquals(List.of(), service.policy(workspaceA).prices());
            service.changePrice(workspaceA, "PV1", aPrice);
            service.changePrice(workspaceA, "PV2", aPrice);
            service.changePrice(workspaceA, "PV3", aPrice);
            service.changePrice(workspaceB, "PV1", bPrice);
            assertEquals(3, service.policy(workspaceA).prices().size());

            jdbc.update("insert into office_product_review_source values (?, ?, ?, jsonb_build_object(?::text, ?::text))",
                workspaceA, localId, "P1", localVariant.toString(), "PV1");
            var snapshot = service.policy(workspaceA);
            assertEquals(List.of(new Link(localId.toString(), "P1", Map.of(localVariant.toString(), "PV1"))),
                snapshot.links());
            assertEquals(List.of(new Price("P2", "PV3", aPrice)), snapshot.prices());
            assertEquals(List.of(new Price("P1", "PV1", bPrice)), service.policy(workspaceB).prices());

            service.changePrice(workspaceA, "PV3", null);
            assertEquals(List.of(), service.policy(workspaceA).prices());
            jdbc.update("update rspu_variant set status = 'inactive' where variant_id = 'PV1'");
            assertEquals(List.of(), service.policy(workspaceB).prices());
        } finally {
            source.setSchema(null);
            jdbc.execute("drop schema " + schema + " cascade");
        }
    }
}
