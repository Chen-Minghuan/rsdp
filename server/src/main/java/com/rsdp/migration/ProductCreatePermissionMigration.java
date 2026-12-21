package com.rsdp.migration;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 同步不可变 V1 基线和存量库的商品创建权限名称。 */
@Component
@RequiredArgsConstructor
public class ProductCreatePermissionMigration {
    private final JdbcTemplate db;

    /** 仅更新原默认名称，保留自定义名称和角色授权。 */
    public void execute() {
        db.update("""
            UPDATE sys_permission SET permission_name='创建商品'
            WHERE permission_code='product:create' AND permission_name='新品录入'
            """);
    }
}
