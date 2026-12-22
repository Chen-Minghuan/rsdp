package com.rsdp.service.product;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.rsdp.entity.ImageAssets;
import com.rsdp.mapper.ImageAssetsMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ProductPrimaryImagesTest {

    @Test
    void emptyInputDoesNotQueryAllImages() {
        var mapper = mock(ImageAssetsMapper.class);
        assertEquals(Map.of(), ProductPrimaryImages.urls(mapper, List.of()));
        verifyNoInteractions(mapper);
    }

    @Test
    void restrictsTheBatchToPrimaryImagesAndKeepsTheFirstPerProduct() {
        var mapper = mock(ImageAssetsMapper.class);
        ArgumentCaptor<QueryWrapper<ImageAssets>> query = ArgumentCaptor.captor();
        when(mapper.selectList(any())).thenReturn(List.of(
            image("A", "a1"), image("B", "b1"), image("A", "a2")));

        var result = ProductPrimaryImages.urls(mapper, List.of("A", "B", "C"));

        assertEquals(Map.of("A", "/api/v1/images/a1", "B", "/api/v1/images/b1"), result);
        verify(mapper).selectList(query.capture());
        var wrapper = query.getValue();
        assertTrue(wrapper.getSqlSegment().contains("rspu_id IN"));
        assertTrue(wrapper.getSqlSegment().contains("is_primary ="));
        assertTrue(wrapper.getParamNameValuePairs().values().containsAll(List.of("A", "B", "C", true)));
    }

    private ImageAssets image(String product, String id) {
        var image = new ImageAssets();
        image.setRspuId(product);
        image.setImageId(id);
        return image;
    }
}
