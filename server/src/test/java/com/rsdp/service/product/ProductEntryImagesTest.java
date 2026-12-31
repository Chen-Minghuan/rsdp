package com.rsdp.service.product;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.service.storage.StorageService;
import com.rsdp.service.system.AuditLogService;
import com.rsdp.util.ImageUploadValidator;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class ProductEntryImagesTest {
    @Test
    void rollbackCleansEarlierUploadsWhenALaterFileIsInvalid() throws Exception {
        var storage = mock(StorageService.class);
        when(storage.store(any(), anyString(), anyLong(), anyString())).thenReturn("images/first.png");
        var images = new ProductEntryImages(mock(RspuMapper.class), mock(ImageAssetsMapper.class),
            new ImageUploadValidator(), storage, mock(AuditLogService.class), new ObjectMapper(),
            mock(ProductSubjectCropService.class), "10MB");
        var first = new MockMultipartFile("file", "first.png", "image/png", new byte[]{1});
        var invalid = new MockMultipartFile("file", "invalid.png", "image/png", new byte[0]);
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThrows(BusinessException.class,
                () -> images.storeEntryImages("product", "variant", List.of(first, invalid)));
            for (var callback : TransactionSynchronizationManager.getSynchronizations()) {
                callback.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            verify(storage).delete("images/first.png");
        } finally {
            TransactionSynchronizationManager.clear();
        }
    }
}
