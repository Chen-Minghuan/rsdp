package com.rsdp.service.entry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.config.EncryptionProperties;
import com.rsdp.exception.BusinessException;
import com.rsdp.util.AesEncryptionUtil;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class ProductEntryLedgerTest {
    @Test
    void rejectMixedSuccessBlockedDuplicateAndForeignIds() {
        var ready = new ProductEntryLedger.Draft(UUID.randomUUID(), List.of(2), "ready", null, null, 0);
        for (String state : List.of("blocked","excluded","done")) {
            var locked = new ProductEntryLedger.Draft(UUID.randomUUID(), List.of(3), state, null, null, 1);
            assertThrows(BusinessException.class, () -> ProductEntryLedger.validate(List.of(ready, locked),
                List.of(ready.id(), locked.id())));
        }
        assertThrows(BusinessException.class, () -> ProductEntryLedger.validate(List.of(ready), List.of(UUID.randomUUID())));
        assertThrows(BusinessException.class, () -> ProductEntryLedger.validate(List.of(ready), List.of(ready.id(), ready.id())));
    }

    // 仅在独立临时库运行。合成组验证事务与重放，不代表真实工厂回归。
    @Test
    @EnabledIfSystemProperty(named="entry.isolated", matches="true")
    void partialCommitAndReplay() {
        try (var pool = new HikariDataSource()) {
            pool.setJdbcUrl("jdbc:postgresql://127.0.0.1:55489/entry_test");
            pool.setUsername("rsdp");
            pool.setPassword("rsdp");
            var db = new JdbcTemplate(pool);
            var manager = new DataSourceTransactionManager(pool);
            var tx = new TransactionTemplate(manager);
            var properties = new EncryptionProperties();
            properties.setDecodedKey(new byte[32]);
            new AesEncryptionUtil(properties).init();
            var ledger = new ProductEntryLedger(db, manager, new ObjectMapper());
            String task = UUID.randomUUID().toString();
            db.update("INSERT INTO product_entry_task(task_id,owner_id,source_kind,settings_cipher) VALUES(?,'tester','excel',?)",
                task, ledger.seal("test"));
            var inputs = IntStream.range(0,400).mapToObj(i ->
                new ProductEntryLedger.Input(List.of(i+2), i, i>=391 ? "待补" : null, false)).toList();
            tx.executeWithoutResult(s -> ledger.replace(task, inputs));
            var ids = ledger.drafts(task).stream().map(ProductEntryLedger.Draft::id).toList();
            AtomicInteger calls = new AtomicInteger();
            int version = 1;
            for (int[] range : List.of(new int[]{0,391,388},new int[]{388,398,398},new int[]{398,400,400})) {
                long revision = version++;
                var selected = ids.subList(range[0],range[1]);
                UUID token = tx.execute(s -> ledger.preview(task, "tester", revision, selected, "frozen"));
                UUID key = UUID.randomUUID();
                if (revision == 1) {
                    var denied = assertThrows(BusinessException.class, () -> ledger.execute(task, "tester", token, key,
                        x -> assertEquals("frozen", ledger.open(x,String.class)), work -> {
                            if (calls.get() == 1) throw new BusinessException(403,"用户权限已变化");
                            String target = "RSPU-"+work.id();
                            db.update("INSERT INTO rspu_master(rspu_id,category_code,category_path,positioning_label) VALUES(?,'FS','[]','TBD')", target);
                            calls.incrementAndGet();
                            return new ProductEntryLedger.Written(target,null);
                        }));
                    assertEquals(403,denied.getCode());
                    assertEquals("running",ledger.find(task,token).status());
                    assertEquals(1,ledger.drafts(task).stream().mapToInt(ProductEntryLedger.Draft::attempts).sum());
                }
                ledger.execute(task, "tester", token, key, x -> assertEquals("frozen", ledger.open(x,String.class)), work -> {
                    int index = ledger.open(work.payload(),Integer.class);
                    calls.incrementAndGet();
                    String target = "RSPU-"+work.id();
                    db.update("INSERT INTO rspu_master(rspu_id,category_code,category_path,positioning_label) VALUES(?,'FS','[]','TBD')",target);
                    if(index>=range[2]) throw new BusinessException("测试回滚");
                    return new ProductEntryLedger.Written(target,null);
                });
                ledger.execute(task, "tester", token, key, x -> fail(), work -> fail());
                assertEquals(range[2],ledger.drafts(task).stream().filter(d -> d.target()!=null).count());
                assertThrows(BusinessException.class, () -> ledger.execute(task,"other",token,key,x -> fail(),w -> fail()));
                if (revision == 1) {
                    tx.executeWithoutResult(s -> ledger.replace(task,inputs.stream().map(i ->
                        new ProductEntryLedger.Input(i.rows(),i.payload(),null,false)).toList()));
                    assertThrows(BusinessException.class, () -> tx.execute(s -> ledger.preview(task,"tester",2,
                        List.of(ids.getFirst(),ids.getLast()),"invalid")));
                }
            }
            assertEquals(403,calls.get());
        }
    }
}
