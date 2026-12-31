package com.rsdp.service.entry;

import com.rsdp.dto.request.PdfEntry.Book;
import com.rsdp.exception.BusinessException;
import com.rsdp.security.Permissions;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import static com.rsdp.security.SecurityOperatorContext.*;
import static com.rsdp.service.entry.SingleEntryService.owner;

/** 与旧画册一样限平台导入人员，另需建档权限。 */
@Component
@RequiredArgsConstructor
class PdfEntryAccess {
    private final JdbcTemplate db;
    private final ProductEntryLedger ledger;

    int version() {
        if (!isPlatformStaff() || !hasAuthority(Permissions.PRODUCT_IMPORT) || !hasAuthority(Permissions.PRODUCT_CREATE))
            throw new BusinessException(403,"需要平台画册导入及新增权限");
        return db.queryForList("SELECT coalesce(token_version,0) FROM sys_user WHERE user_id=? AND status='active'",
            Integer.class,owner()).stream().findFirst().orElseThrow(()->new BusinessException(403,"账号已失效"));
    }

    Book read(String id) {
        int version=version();
        var cipher=db.queryForList("""
            SELECT settings_cipher FROM product_entry_task WHERE task_id=? AND owner_id=? AND source_kind='pdf'
              AND updated_at>now()-interval '30 days'
            """,String.class,id,owner());
        if (cipher.isEmpty()) throw new BusinessException(410,"画册不存在、已过期或无权访问");
        var book=ledger.open(cipher.getFirst(),Book.class);
        if (book.operator()!=version) throw new BusinessException(403,"授权已变化");
        return book;
    }

    // 调用者已锁定并核实本人的画册。工作表入库和入库后补图共用同一份原件归属。
    void claimFactory(String id,String hash,String factory) {
        db.update("INSERT INTO entry_file_factory(file_hash,factory_code) VALUES(?,?) ON CONFLICT DO NOTHING",hash,factory);
        if (!factory.equals(db.queryForObject("SELECT factory_code FROM entry_file_factory WHERE file_hash=?",String.class,hash))
            || db.update("UPDATE product_entry_task SET factory_code=? WHERE task_id=? AND (factory_code IS NULL OR factory_code=?)",
                factory,id,factory)!=1) throw new BusinessException("画册与工作簿工厂不一致");
    }
}
