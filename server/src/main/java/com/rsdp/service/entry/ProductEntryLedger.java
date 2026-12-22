package com.rsdp.service.entry;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.exception.BusinessException;
import com.rsdp.util.AesEncryptionUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;

/** 录入任务账本。任务锁只覆盖单次状态变更或单款事务，断线后按原确认凭据恢复。 */
@Service
@Slf4j
@RequiredArgsConstructor
class ProductEntryLedger {
    private final JdbcTemplate db;
    private final PlatformTransactionManager transactions;
    private final ObjectMapper mapper;

    record Draft(UUID id, List<Integer> rows, String state, String note, String target, int attempts) {}
    record Input(List<Integer> rows, Object payload, String issue, boolean excluded) {}
    record Receipt(UUID token, UUID requestId, String status, List<UUID> selection) {}
    record Written(String target, String note) {}
    record Work(UUID id, String payload) {}

    String seal(Object value) {
        try {
            return AesEncryptionUtil.encryptText(mapper.writeValueAsString(value));
        } catch (JsonProcessingException e) {
            throw new BusinessException("无法保存录入资料", e);
        }
    }

    <T> T open(String cipher, Class<T> type) {
        try {
            return mapper.readValue(AesEncryptionUtil.decryptText(cipher), type);
        } catch (JsonProcessingException e) {
            throw new BusinessException("录入资料版本不兼容", e);
        }
    }

    long lock(String task, String owner) {
        var rows = db.queryForList("""
            SELECT revision FROM product_entry_task WHERE task_id=? AND owner_id=? FOR UPDATE
            """, Long.class, task, owner);
        if (rows.isEmpty()) throw new BusinessException(404, "录入任务不存在或无权访问");
        return rows.getFirst();
    }

    void editable(String task, String owner, long expected) {
        if (lock(task, owner) != expected) throw new BusinessException(409, "草稿已更新，请重新打开任务");
        if (active(task) != null) throw new BusinessException(409, "正在执行，请先查询原提交结果");
    }

    Receipt active(String task) {
        return db.query("SELECT * FROM product_entry_confirmation WHERE task_id=? AND status='running'",
            (r, i) -> receipt(r), task).stream().findFirst().orElse(null);
    }

    private Receipt receipt(java.sql.ResultSet r) throws java.sql.SQLException {
        return new Receipt(r.getObject("token", UUID.class), r.getObject("request_id", UUID.class),
            r.getString("status"), List.of((UUID[]) r.getArray("selection").getArray()));
    }

    List<Draft> drafts(String task) {
        return db.query("SELECT * FROM product_entry_draft WHERE task_id=? ORDER BY source_rows",
            (r, i) -> new Draft(r.getObject("draft_id", UUID.class),
                List.of((Integer[]) r.getArray("source_rows").getArray()), r.getString("state"),
                r.getString("note"), r.getString("target_id"), r.getInt("attempts")), task);
    }

    // 在调用方持有任务锁的事务中保存，按完整原始成员集复用 UUID。禁止将成功行重新分配给别的组。
    void replace(String task, List<Input> inputs) {
        var old = drafts(task);
        Map<List<Integer>, Draft> previous = new HashMap<>();
        old.forEach(d -> previous.put(d.rows(), d));
        Set<Integer> locked = new HashSet<>();
        old.stream().filter(d -> d.target() != null).forEach(d -> locked.addAll(d.rows()));
        Set<Integer> seen = new HashSet<>();
        for (Input input : inputs) {
            if (input.rows().isEmpty() || !input.rows().stream().allMatch(seen::add))
                throw new BusinessException("商品分组重复或为空");
            Draft existing = previous.remove(input.rows());
            if (existing != null && existing.target() != null) continue;
            if (!Collections.disjoint(locked, input.rows()))
                throw new BusinessException("不能重新分配已成功的商品行");
            if (existing!=null && "failed".equals(existing.state()) && input.issue()==null
                && !input.excluded() && unchanged(existing.id(),input.payload())) continue;
            String state = input.excluded() ? "excluded" : input.issue() == null ? "ready" : "blocked";
            db.update("""
                INSERT INTO product_entry_draft(draft_id,task_id,source_rows,payload_cipher,state,note)
                VALUES(?,?,?,?,?,?) ON CONFLICT(draft_id) DO UPDATE SET payload_cipher=excluded.payload_cipher,
                state=excluded.state,note=excluded.note WHERE product_entry_draft.state <> 'done'
                """, existing == null ? UUID.randomUUID() : existing.id(), task,
                input.rows().toArray(Integer[]::new), seal(input.payload()), state, input.issue());
        }
        for (Draft d : previous.values()) {
            if (d.target() != null || d.attempts() > 0)
                throw new BusinessException("已执行的商品不能改变分组，请保留原始行");
            db.update("DELETE FROM product_entry_draft WHERE draft_id=?", d.id());
        }
    }

    private boolean unchanged(UUID draft, Object payload) {
        String current = db.queryForObject("SELECT payload_cipher FROM product_entry_draft WHERE draft_id=?",String.class,draft);
        return mapper.valueToTree(open(current,Object.class)).equals(mapper.valueToTree(payload));
    }

    static void validate(List<Draft> drafts, List<UUID> ids) {
        if (ids == null || ids.isEmpty() || ids.stream().anyMatch(Objects::isNull) || new HashSet<>(ids).size() != ids.size())
            throw new BusinessException("请选择不重复的商品");
        Set<UUID> allowed = new HashSet<>();
        for (Draft d : drafts) {
            if ("ready".equals(d.state()) || "failed".equals(d.state())) allowed.add(d.id());
        }
        if (!allowed.containsAll(ids)) throw new BusinessException(409, "清单含已入库、待处理、排除或其他任务的商品");
    }

    UUID preview(String task, String owner, long version, List<UUID> ids, Object snapshot) {
        editable(task, owner, version);
        validate(drafts(task), ids);
        UUID token = UUID.randomUUID();
        db.update("""
            INSERT INTO product_entry_confirmation(token,task_id,revision,selection,snapshot_cipher,expires_at)
            VALUES(?,?,?,?,?,now()+interval '20 minutes')
            """, token, task, version, ids.toArray(UUID[]::new), seal(snapshot));
        return token;
    }

    Receipt find(String task, UUID token) {
        return db.query("SELECT * FROM product_entry_confirmation WHERE task_id=? AND token=?",
            (r, i) -> receipt(r), task, token).stream().findFirst()
            .orElseThrow(() -> new BusinessException("确认凭据无效"));
    }

    Receipt execute(String task, String owner, UUID token, UUID key, Consumer<String> verify,
                    Function<Work, Written> writer) {
        TransactionTemplate tx = new TransactionTemplate(transactions);
        Receipt plan = tx.execute(status -> {
            long version = lock(task, owner);
            Receipt existing = find(task, token);
            if (key == null) throw new BusinessException("缺少提交标识");
            if (existing.requestId() != null) {
                if (!key.equals(existing.requestId())) throw new BusinessException(409, "请查询原提交结果");
                return existing;
            }
            if (active(task) != null || !db.queryForList(
                "SELECT token FROM product_entry_confirmation WHERE task_id=? AND request_id=?", task, key).isEmpty())
                throw new BusinessException(409, "重复提交标识或已有执行中的任务");
            validate(drafts(task), existing.selection());
            if (db.update("""
                UPDATE product_entry_confirmation SET request_id=?,status='running'
                WHERE token=? AND revision=? AND expires_at>now()
                """, key, token, version) != 1) throw new BusinessException(409, "摘要已失效，请重新预检");
            verify.accept(db.queryForObject("SELECT snapshot_cipher FROM product_entry_confirmation WHERE token=?",
                String.class, token));
            db.update("UPDATE product_entry_task SET revision=revision+1,updated_at=now() WHERE task_id=?", task);
            return find(task, token);
        });
        if ("done".equals(plan.status())) return plan;
        for (UUID id : plan.selection()) {
            try {
                tx.executeWithoutResult(status -> {
                    if (completed(task, owner, token, id)) return;
                    String payload = db.queryForObject("""
                        SELECT payload_cipher FROM product_entry_draft
                        WHERE task_id=? AND draft_id=? AND state IN ('ready','failed') FOR UPDATE
                        """, String.class, task, id);
                    Written result = writer.apply(new Work(id, payload));
                    Objects.requireNonNull(result.target());
                    record(token, id, result);
                });
            } catch (RuntimeException failure) {
                // 权限撤销中止本轮，保留原凭据与已完成项，不能消耗尚未尝试的商品。
                if (failure instanceof BusinessException denied && denied.getCode()==403) throw denied;
                if (!(failure instanceof BusinessException)) {
                    log.warn("商品组执行异常 task={} draft={} type={}",task,id,failure.getClass().getSimpleName());
                }
                // 事务回滚后才写失败。先查提交记录，不能把提交结果未知的商品重做。
                tx.executeWithoutResult(status -> {
                    if (!completed(task, owner, token, id)) {
                        String note = failure instanceof BusinessException ? failure.getMessage() : "写入失败，请核对后重试";
                        record(token, id, new Written(null, note));
                    }
                });
            }
        }
        return tx.execute(status -> {
            lock(task, owner);
            db.update("UPDATE product_entry_confirmation SET status='done' WHERE token=?", token);
            return find(task, token);
        });
    }

    /** 单品只需一个事务。写入失败时连同凭据状态一起回滚，可继续编辑。 */
    String single(String task, String owner, UUID token, UUID key, Consumer<String> verify,
                  Function<Work, String> writer) {
        long revision = lock(task, owner);
        Receipt receipt = find(task, token);
        if (key == null || receipt.selection().size() != 1) throw new BusinessException("无效提交");
        UUID id = receipt.selection().getFirst();
        if ("done".equals(receipt.status()) && key.equals(receipt.requestId())) {
            return db.queryForObject("SELECT target_id FROM product_entry_outcome WHERE token=? AND draft_id=?",
                String.class, token, id);
        }
        validate(drafts(task), receipt.selection());
        if (!"preview".equals(receipt.status()) || db.update("""
            UPDATE product_entry_confirmation SET request_id=?, status='done'
            WHERE token=? AND revision=? AND expires_at>now()
            """, key, token, revision) != 1) throw new BusinessException(409, "确认已过期，请重新核对");
        verify.accept(db.queryForObject("SELECT snapshot_cipher FROM product_entry_confirmation WHERE token=?",
            String.class, token));
        String payload = db.queryForObject("SELECT payload_cipher FROM product_entry_draft WHERE draft_id=? AND task_id=?",
            String.class, id, task);
        String target = Objects.requireNonNull(writer.apply(new Work(id, payload)));
        record(token, id, new Written(target, null));
        db.update("UPDATE product_entry_task SET revision=revision+1,updated_at=now() WHERE task_id=?", task);
        return target;
    }

    private boolean completed(String task, String owner, UUID token, UUID id) {
        lock(task, owner);
        return !db.queryForList("SELECT 1 FROM product_entry_outcome WHERE token=? AND draft_id=?", token, id).isEmpty();
    }

    private void record(UUID token, UUID id, Written result) {
        db.update("INSERT INTO product_entry_outcome(token,draft_id,target_id,note) VALUES(?,?,?,?)",
            token, id, result.target(), result.note());
        db.update("""
            UPDATE product_entry_draft SET state=?, target_id=?,note=?,attempts=attempts+1 WHERE draft_id=?
            """, result.target() == null ? "failed" : "done", result.target(), result.note(), id);
    }
}
