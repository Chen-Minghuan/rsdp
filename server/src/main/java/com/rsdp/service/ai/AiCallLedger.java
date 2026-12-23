package com.rsdp.service.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.math.BigDecimal;

/** 每次 HTTP 尝试独立预占日预算。网络调用不持有预算锁，业务事务回滚不抹掉用量。 */
@Service
@Slf4j
public class AiCallLedger {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    @Value("${rsdp.ai.chat-estimate-cny:}") private BigDecimal chat;
    @Value("${rsdp.ai.embedding-estimate-cny:}") private BigDecimal embedding;
    @Value("${rsdp.ai.daily-budget-cny:}") private BigDecimal budget;
    @Value("${rsdp.ai.batch-budget-cny:}") private BigDecimal batchBudget;

    /** 使用独立事务记录费用，避免和商品写入共享回滚边界。 */
    public AiCallLedger(JdbcTemplate db,ObjectMapper json,PlatformTransactionManager manager) {
        this.db=db;
        this.json=json;
        tx=new TransactionTemplate(manager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 读取视觉或向量调用的计价单价。 */
    public BigDecimal unit(boolean vector) {
        BigDecimal price=vector?embedding:chat;
        return price!=null && price.signum()>0 ? price.setScale(8,java.math.RoundingMode.UP) : null;
    }

    /** 返回配置的调用预算。 */
    public BigDecimal budget() { return budget; }

    /** 统计当前计费范围的用量金额。 */
    public BigDecimal spent() {
        return db.queryForObject("""
            SELECT coalesce(sum(coalesce(actual_cny,estimated_cny)),0) FROM ai_call_log
            WHERE status<>'blocked' AND started_at >= date_trunc('day',now() AT TIME ZONE 'Asia/Shanghai') AT TIME ZONE 'Asia/Shanghai'
            """,BigDecimal.class);
    }

    @Value("${rsdp.ai.book-text.estimate-cny:}") private BigDecimal bookPrice;

    private long reserve(int attempt) {
        var context=AiCallScope.current();
        var origin=context.origin;
        var price="book_text".equals(origin.source())
            ? (bookPrice!=null && bookPrice.signum()>0 ? bookPrice.setScale(8,java.math.RoundingMode.UP) : null)
            : unit(context.embedding);
        long id=tx.execute(status->{
            String batch=origin.batch();
            if (batch==null && origin.task()!=null && origin.product()!=null) {
                batch=db.queryForList("""
                    SELECT d.task_id FROM async_task a JOIN product_entry_draft d ON d.draft_id::text=a.input_data->>'entryDraft'
                    WHERE a.task_id=? AND d.target_id=? AND d.state='done'
                    """,String.class,origin.task(),origin.product()).stream().findFirst().orElse(null);
            }
            boolean blocked=false;
            if (budget!=null || (batchBudget!=null && batch!=null)) {
                db.queryForList("SELECT pg_advisory_xact_lock(hashtext('rsdp.ai.daily-budget'))");
                blocked=price==null || (budget!=null && spent().add(price).compareTo(budget)>0);
                if (!blocked && batchBudget!=null && batch!=null) {
                    BigDecimal prior=db.queryForObject("""
                        SELECT coalesce(sum(coalesce(actual_cny,estimated_cny)),0) FROM ai_call_log
                        WHERE status<>'blocked' AND batch_id=?
                        """,BigDecimal.class,batch);
                    blocked=prior.add(price).compareTo(batchBudget)>0;
                }
            }
            long key=db.queryForObject("""
                INSERT INTO ai_call_log(task_id,rspu_id,batch_id,factory_code,category_code,source,
                    operation,model,attempt,status,estimated_cny)
                SELECT x.task,x.product,x.batch,coalesce(e.factory_code,
                    (SELECT min(factory_code) FROM rspu_factory_mapping m WHERE m.rspu_id=x.product
                        AND m.status='active' HAVING count(DISTINCT factory_code)=1)),
                    coalesce(?,p.category_code),?,?,?,?,?,?
                FROM (SELECT ?::text task,?::text product,?::text batch) x
                LEFT JOIN rspu_master p ON p.rspu_id=x.product
                LEFT JOIN product_entry_task e ON e.task_id=x.batch
                RETURNING call_id
                """,Long.class,origin.category(),origin.source(),context.operation,context.model,attempt,
                blocked?"blocked":"running",price,origin.task(),origin.product(),batch);
            return blocked ? -key : key;
        });
        if (id<0) throw new BusinessException("AI 日预算或批次预算不足，或未配置单次估价，已停止发送");
        return id;
    }

    @FunctionalInterface
    public interface Exchange {
        /** 只执行一次底层网络请求。 */
        ClientHttpResponse send() throws IOException;
    }

    /** 统计 HTTP 结果，业务识别和写入状态另由 async_task 记录。响应由客户端工厂缓冲。 */
    public ClientHttpResponse attempt(int attempt,Exchange exchange) throws IOException {
        long id=reserve(attempt);
        long start=System.nanoTime();
        Integer code=null;
        JsonNode usage=json.missingNode();
        try {
            var response=exchange.send();
            code=response.getStatusCode().value();
            if (response.getStatusCode().is2xxSuccessful()) {
                try {
                    var body=json.readTree(response.getBody());
                    if (body!=null) usage=body.path("usage");
                } catch (IOException ignored) {
                    // 交给原有解码逻辑处理。绝不因计量解析失败发起第二次请求。
                }
            }
            return response;
        } finally {
            finish(id,code,(System.nanoTime()-start)/1_000_000,usage);
        }
    }

    private void finish(long id,Integer code,long millis,JsonNode usage) {
        try {
            JsonNode cost=usage.path("cost_cny");
            BigDecimal actual=cost.isNumber() && cost.decimalValue().signum()>=0 ? cost.decimalValue() : null;
            tx.executeWithoutResult(status->db.update("""
                UPDATE ai_call_log SET status=?,duration_ms=?,http_status=?,input_tokens=?,output_tokens=?,
                    total_tokens=?,image_count=?,actual_cny=? WHERE call_id=?
                """,code!=null && code>=200 && code<300?"success":"failed",millis,code,
                count(usage,"prompt_tokens","input_tokens"),count(usage,"completion_tokens","output_tokens"),
                count(usage,"total_tokens"),count(usage,"image_count","imageCount"),actual,id));
        } catch (RuntimeException ex) {
            log.warn("AI 用量结算失败，保留预算预占 call={}",id);
        }
    }

    private static Long count(JsonNode usage,String... names) {
        for (String name:names) {
            JsonNode value=usage.path(name);
            if (value.isIntegralNumber() && value.canConvertToLong() && value.longValue()>=0) return value.longValue();
        }
        return null;
    }
}
