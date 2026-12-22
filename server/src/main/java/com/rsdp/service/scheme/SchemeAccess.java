package com.rsdp.service.scheme;

import com.rsdp.entity.Scheme;
import com.rsdp.exception.BusinessException;
import com.rsdp.security.SecurityOperatorContext;
import org.springframework.util.StringUtils;

final class SchemeAccess {
    private SchemeAccess() {}

    static void assertSchemeOwnerOrAdmin(Scheme scheme) {
        if (SecurityOperatorContext.isCurrentUserAdmin()) {
            return;
        }
        String currentUser = currentUsername();
        if (scheme.getCreatedBy() == null || !scheme.getCreatedBy().equals(currentUser)) {
            throw new BusinessException("无权操作该方案");
        }
    }

    static String currentUsername() {
        String username = SecurityOperatorContext.currentUsername();
        return StringUtils.hasText(username) ? username : "unknown";
    }
}
