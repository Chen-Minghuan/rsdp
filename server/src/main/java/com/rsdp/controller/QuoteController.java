package com.rsdp.controller;

import com.rsdp.common.Result;
import com.rsdp.dto.request.QuoteGenerateRequest;
import com.rsdp.dto.response.QuoteResponse;
import com.rsdp.service.quote.QuoteExportService;
import com.rsdp.service.quote.QuoteService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * 报价单接口。
 */
@RestController
@RequestMapping("/api/v1/quotes")
@RequiredArgsConstructor
@Validated
public class QuoteController {

    private final QuoteService quoteService;
    private final QuoteExportService quoteExportService;

    /**
     * 根据 RSKU 列表生成报价单。
     *
     * @param request 请求
     * @return 报价单
     */
    @PostMapping("/generate")
    public Result<QuoteResponse> generate(@Valid @RequestBody QuoteGenerateRequest request) {
        return Result.ok(quoteService.generateQuote(request.getItems(), request.getMode()));
    }

    /**
     * 根据 RSKU 列表导出 Excel 报价单。
     *
     * @param request 请求
     * @return Excel 文件流
     */
    @PostMapping("/export")
    public ResponseEntity<byte[]> export(@Valid @RequestBody QuoteGenerateRequest request) {
        byte[] content = quoteExportService.exportQuote(request.getItems(), request.getMode());
        // 文件名按口径区分（销售报价单 sales_quote / 成本核价单 quote）；
        // 时间戳 + 8 位随机后缀，避免并发导出文件名重复
        String prefix = QuoteService.MODE_SALE.equals(QuoteService.resolveMode(request.getMode()))
            ? "sales_quote_" : "quote_";
        String filename = prefix + System.currentTimeMillis() + "_"
            + UUID.randomUUID().toString().substring(0, 8) + ".xlsx";
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
            .contentType(MediaType.APPLICATION_OCTET_STREAM)
            .body(content);
    }
}
