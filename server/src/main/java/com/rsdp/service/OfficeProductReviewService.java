package com.rsdp.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.common.PageResult;
import com.rsdp.dto.request.OfficeProductIntakeRequest;
import com.rsdp.dto.request.OfficeProductIntakeRequest.*;
import com.rsdp.dto.request.OfficeProductReviewDecision;
import com.rsdp.dto.response.OfficeProductReviewResponse.*;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.util.ContentHashes;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.*;

/** Office 商品候选接收、版本维护和逐商品审核。 */
@Service
@RequiredArgsConstructor
public class OfficeProductReviewService {
    private static final RowMapper<Batch> BATCH = (r, i) -> new Batch(r.getObject("review_id", UUID.class),
        r.getObject("batch_id", UUID.class), r.getString("workspace_id"), r.getString("actor_name"),
        r.getObject("created_at", OffsetDateTime.class), r.getLong("total"), r.getLong("pending"),
        r.getLong("accepted"), r.getLong("declined"), r.getLong("superseded"));
    private static final String BATCH_SELECT = """
        select r.*, count(i.item_id) as total,
            count(*) filter (where i.state = 'PENDING') as pending,
            count(*) filter (where i.state = 'ACCEPTED') as accepted,
            count(*) filter (where i.state = 'DECLINED') as declined,
            count(*) filter (where i.state = 'SUPERSEDED') as superseded
        from office_product_review r left join office_product_review_item i on i.review_id = r.review_id
        """;
    private static final String ITEMS_SELECT = """
        select i.*, r.workspace_id, r.batch_id, r.actor_id, r.actor_name, s.latest_revision, s.rspu_id as linked_rspu_id, s.managed,
            s.variant_mapping::text, s.image_mapping::text
        from office_product_review_item i join office_product_review r on r.review_id = i.review_id
        join office_product_review_source s on s.workspace_id = r.workspace_id and s.office_product_id = i.office_product_id
        """;

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ProductService products;
    private final RspuVariantService variants;

    private record ReviewRow(Item item, String workspace, int latestRevision, Map<UUID, String> variants,
                             Map<UUID, String> images, ProductService.ReviewedOfficeEntry entry) {}

    /** Persisted decisions survive review and attachment retention. */
    public List<String> linkedRspuIds(String workspace) {
        return jdbc.queryForList("""
            select distinct rspu_id from office_product_review_source
            where workspace_id = ? and rspu_id is not null
            order by rspu_id
            """, String.class, workspace);
    }

    /** 创建或重放上传批次，在正式目录之外保存不可变候选。 */
    @Transactional
    public Receipt receive(OfficeProductIntakeRequest request, Set<String> allowedFactories) {
        validate(request, allowedFactories);
        String workspace = request.workspaceId();
        lock("office-review:" + workspace);
        String hash = ContentHashes.sha256Hex(write(request).getBytes(StandardCharsets.UTF_8));
        var prior = jdbc.query("""
            select review_id, request_hash from office_product_review where workspace_id = ? and batch_id = ?
            union all
            select review_id, request_hash from office_product_review_receipt where workspace_id = ? and batch_id = ?
            """,
            (r, i) -> {
                if (!hash.equals(r.getString(2))) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "同一录入批次内容冲突");
                }
                return new Receipt(r.getObject(1, UUID.class));
            }, workspace, request.batchId(), workspace, request.batchId()).stream().findFirst().orElse(null);
        if (prior != null) return prior;
        UUID reviewId = UUID.randomUUID();
        jdbc.update("""
            insert into office_product_review(review_id, workspace_id, batch_id, actor_id, actor_name, request_hash)
            values (?, ?, ?, ?, ?, ?)
            """, reviewId, workspace, request.batchId(), request.actorId(), request.actorName(), hash);
        for (Product product : request.products()) {
            int revision = product.revision();
            Integer latest = jdbc.query("""
                select latest_revision from office_product_review_source where workspace_id = ? and office_product_id = ?
                """, (r, i) -> r.getInt(1), workspace, product.id()).stream().findFirst().orElse(null);
            if (latest != null && latest == revision) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "同一商品版本已属于另一个批次");
            }
            boolean stale = latest != null && latest > revision;
            if (!stale) {
                jdbc.update("""
                    insert into office_product_review_source(workspace_id, office_product_id, latest_revision)
                    values (?, ?, ?) on conflict (workspace_id, office_product_id)
                    do update set latest_revision = excluded.latest_revision
                    """, workspace, product.id(), revision);
                jdbc.update("""
                    update office_product_review_item i set state = 'SUPERSEDED', reviewed_at = statement_timestamp()
                    from office_product_review r where i.review_id = r.review_id and r.workspace_id = ?
                    and i.office_product_id = ? and i.state = 'PENDING' and i.source_revision < ?
                    """, workspace, product.id(), revision);
            } else if (Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (
                    select 1 from office_product_review_item i join office_product_review r on r.review_id = i.review_id
                    where r.workspace_id = ? and i.office_product_id = ? and i.source_revision = ?
                    union all
                    select 1 from office_product_review_receipt where workspace_id = ?
                      and decisions @> jsonb_build_array(jsonb_build_object(
                          'officeProductId', cast(? as uuid), 'sourceRevision', cast(? as integer)
                      ))
                )
                """, Boolean.class, workspace, product.id(), revision, workspace, product.id(), revision))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "同一旧商品版本已属于另一个批次");
            }
            UUID item = UUID.randomUUID();
            var snapshot = new Product(product.id(), revision, product.name(), product.categoryCode(), product.factoryCode(),
                product.factoryModel(), product.variants(), product.images().stream()
                    .map(image -> new Image(image.id(), image.mediaType(), null)).toList());
            jdbc.update("""
                insert into office_product_review_item(item_id, review_id, office_product_id, source_revision, snapshot, state, reviewed_at)
                values (?, ?, ?, ?, ?::jsonb, ?, case when ? then statement_timestamp() end)
                """, item, reviewId, product.id(), revision, write(snapshot), stale ? "SUPERSEDED" : "PENDING", stale);
            for (Image image : product.images()) {
                jdbc.update("""
                    insert into office_product_review_image(item_id, image_id, media_type, content) values (?, ?, ?, ?)
                    """, item, image.id(), image.mediaType(), image.content());
            }
        }
        return new Receipt(reviewId);
    }

    /** 分页读取审核批次及各状态计数。 */
    public PageResult<Batch> list(int page) {
        int boundedPage = Math.max(1, page);
        long total = Objects.requireNonNull(jdbc.queryForObject("select count(*) from office_product_review", Long.class));
        List<Batch> rows = jdbc.query(BATCH_SELECT + """
            group by r.review_id order by r.created_at desc, r.review_id limit 30 offset ?
            """, BATCH, (boundedPage - 1L) * 30);
        return PageResult.of(total, boundedPage, 30, rows);
    }

    /** 读取当前审核批次及各商品快照，图片内容通过独立鉴权入口读取。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail detail(UUID reviewId) {
        Batch batch = jdbc.query(BATCH_SELECT + "where r.review_id = ? group by r.review_id", BATCH, reviewId)
            .stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("审核单不存在"));
        var items = jdbc.query(ITEMS_SELECT + "where i.review_id = ? order by i.item_id", this::mapRow, reviewId);
        return new Detail(batch, items.stream().map(ReviewRow::item).toList());
    }

    /** 读取某待审核商品的图片，用于管理端预览。 */
    public Image image(UUID itemId, UUID imageId) {
        return jdbc.query("select media_type, content from office_product_review_image where item_id = ? and image_id = ?",
            (r, i) -> new Image(imageId, r.getString(1), r.getBytes(2)), itemId, imageId)
            .stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("审核图片不存在"));
    }

    /** 按准确的供应厂与型号查询现有正式商品，包含回收站记录。 */
    public List<Match> matches(UUID itemId) {
        return matches(find(itemId).item().product());
    }

    /** 单商品独立提交，失败时正式商品、映射和审核决定一起回滚。 */
    @Transactional(rollbackFor = IOException.class)
    public Result decide(UUID itemId, OfficeProductReviewDecision decision) throws IOException {
        if (decision == null || !Set.of("CREATE", "UPDATE", "LINK", "DECLINE").contains(
                Objects.toString(decision.action(), ""))) throw new BusinessException("请选择审核操作");
        if (decision.retailPrice() != null && !"CREATE".equals(decision.action())) {
            throw new BusinessException("仅新建公共商品时可在审核中填写公共销售价");
        }
        ReviewRow initial = find(itemId);
        lock("office-review:" + initial.workspace());
        ReviewRow current = find(itemId);
        Item item = current.item();
        Product product = item.product();
        String targetState = "DECLINE".equals(decision.action()) ? "DECLINED" : "ACCEPTED";
        if (item.state().equals(targetState)) return new Result(itemId, item.state(), item.rspuId());
        if (!"PENDING".equals(item.state()) || current.latestRevision() != product.revision()) {
            throw new BusinessException("该商品版本已处理或已被新版本替代");
        }
        String reviewer = Objects.requireNonNull(SecurityOperatorContext.currentUserId(), "审核账号必须有用户 ID");
        String reason = decision.reason() == null ? null : decision.reason().strip();
        if (reason != null && reason.length() > 1000) throw new BusinessException("处理意见最多 1000 字");
        if ("DECLINED".equals(targetState) && (reason == null || reason.isBlank())) {
            throw new BusinessException("请填写不收入的理由");
        }
        String rspuId = null;
        if ("ACCEPTED".equals(targetState)) {
            lock("office-model:" + product.factoryCode() + ":" + product.factoryModel());
            Published published = publish(current, decision);
            rspuId = published.rspuId();
            jdbc.update("""
                update office_product_review_source set rspu_id = ?, managed = ?, variant_mapping = ?::jsonb,
                    image_mapping = ?::jsonb, factory_code = ?, factory_model = ?
                where workspace_id = ? and office_product_id = ?
                """, rspuId, !"LINK".equals(decision.action()), write(published.variants()), write(published.images()),
                product.factoryCode(), product.factoryModel(), current.workspace(), product.id());
        }
        jdbc.update("""
            update office_product_review_item set state = ?, reviewer_id = ?, reviewed_at = statement_timestamp(), reason = ?, rspu_id = ?
            where item_id = ?
            """, targetState, reviewer, reason, rspuId, itemId);
        return new Result(itemId, targetState, rspuId);
    }

    private Published publish(ReviewRow row, OfficeProductReviewDecision decision) throws IOException {
        Product product = row.item().product();
        Item item = row.item();
        if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from factory_master where factory_code = ? and status = 'active')",
                Boolean.class, product.factoryCode()))) throw new BusinessException("供应厂未在 RSDP 启用");
        var matches = matches(product);
        String linked = item.linkedRspuId();
        if ("LINK".equals(decision.action())) {
            String target = decision.existingRspuId();
            if (item.managed() || (linked != null && !linked.equals(target))
                    || matches.stream().noneMatch(match -> match.rspuId().equals(target) && !match.deleted())) {
                throw new BusinessException("只能关联同供应厂、同型号的未删除商品");
            }
            return new Published(target, variants.matchOfficeVariants(target, product.variants()), Map.of());
        }
        boolean create = "CREATE".equals(decision.action());
        if (create && (linked != null || !matches.isEmpty())) throw new BusinessException("该型号已有主档，请核对并关联");
        if (!create && (!item.managed() || linked == null
                || matches.stream().noneMatch(match -> linked.equals(match.rspuId()) && !match.deleted()))) {
            throw new BusinessException("来源商品的供应厂或型号已变化，或者正式主档不可更新");
        }
        if (product.images().isEmpty()) throw new BusinessException("收入公共库前需要商品主图");
        var files = product.images().stream().map(ref -> image(item.id(), ref.id())).toList();
        return products.publishOfficeProduct(product, files, create ? null : linked, row.variants(), row.images(),
            decision.productLevel(), decision.retailPrice(), row.entry());
    }

    private List<Match> matches(Product product) {
        return jdbc.query("""
            select p.rspu_id, p.rspu_code, p.product_name, p.category_code, p.deleted_at is not null as deleted
            from rspu_master p
            where (p.owner_factory_code = ? and p.external_code = ?) or exists (
                select 1 from rsku_supply s where s.rspu_id = p.rspu_id and s.factory_code = ? and s.factory_sku = ?)
                or exists (select 1 from office_product_review_source s
                    where s.rspu_id = p.rspu_id and s.factory_code = ? and s.factory_model = ?)
            order by p.deleted_at nulls first, p.rspu_id
            """, (r, i) -> new Match(r.getString(1), r.getString(2), r.getString(3), r.getString(4), r.getBoolean(5)),
            product.factoryCode(), product.factoryModel(), product.factoryCode(), product.factoryModel(),
            product.factoryCode(), product.factoryModel());
    }

    private ReviewRow find(UUID itemId) {
        return jdbc.query(ITEMS_SELECT + "where i.item_id = ?", this::mapRow, itemId)
            .stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("审核商品不存在"));
    }

    private ReviewRow mapRow(java.sql.ResultSet r, int index) throws java.sql.SQLException {
        var item = new Item(r.getObject("item_id", UUID.class), read(r.getString("snapshot"), new TypeReference<>() {}),
            r.getString("state"), r.getString("reviewer_id"), r.getObject("reviewed_at", OffsetDateTime.class),
            r.getString("reason"), r.getString("rspu_id"), r.getString("linked_rspu_id"), r.getBoolean("managed"));
        return new ReviewRow(item, r.getString("workspace_id"), r.getInt("latest_revision"),
            read(r.getString("variant_mapping"), new TypeReference<>() {}), read(r.getString("image_mapping"), new TypeReference<>() {}),
            new ProductService.ReviewedOfficeEntry(r.getString("workspace_id"), r.getObject("batch_id", UUID.class),
                r.getString("actor_id"), r.getString("actor_name")));
    }

    private void lock(String key) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", (r, i) -> 0, key);
    }

    private void validate(OfficeProductIntakeRequest request, Set<String> factories) {
        require(request != null && request.schemaVersion() == 1 && request.batchId() != null
            && valid(request.workspaceId(), 64, true) && valid(request.actorId(), 64, true) && valid(request.actorName(), 255, true)
            && request.products() != null && !request.products().isEmpty() && request.products().size() <= 100, "无效录入批次");
        Set<UUID> productIds = new HashSet<>();
        long bytes = 0;
        for (Product p : request.products()) {
            require(p != null && p.id() != null && productIds.add(p.id()) && p.revision() > 0
                && valid(p.name(), 200, true) && valid(p.categoryCode(), 16, true)
                && valid(p.factoryCode(), 16, true) && valid(p.factoryModel(), 64, true), "无效商品字段");
            if (!factories.contains(p.factoryCode())) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "工作区供应厂未配置");
            require(p.variants() != null && !p.variants().isEmpty() && p.variants().size() <= 30
                && p.images() != null && p.images().size() <= 6, "规格或图片数量无效");
            Set<UUID> variantIds = new HashSet<>();
            for (Variant v : p.variants()) {
                require(v != null && v.id() != null && variantIds.add(v.id()) && valid(v.name(), 128, true)
                    && valid(v.sizeText(), 64, false) && valid(v.color(), 64, false) && valid(v.material(), 128, false)
                    && v.dimensions() != null && "mm".equals(v.dimensions().unit())
                    && mm(v.dimensions().w()) && mm(v.dimensions().d())
                    && (v.dimensions().h() == null || mm(v.dimensions().h())), "无效商品规格");
            }
            Set<UUID> imageIds = new HashSet<>();
            for (Image image : p.images()) {
                require(image != null && image.id() != null && imageIds.add(image.id()) && validImage(image), "无效商品图片");
                bytes += image.content().length;
                require(bytes <= 12 * 1024 * 1024, "批次图片过大");
            }
        }
    }

    private boolean validImage(Image image) {
        byte[] data = image.content();
        if (data == null || data.length < 12 || data.length > 2 * 1024 * 1024) return false;
        String type = switch (HexFormat.of().formatHex(data, 0, 4)) {
            case "89504e47" -> HexFormat.of().formatHex(data, 4, 8).equals("0d0a1a0a") ? "image/png" : "";
            case "52494646" -> new String(data, 8, 4, StandardCharsets.US_ASCII).equals("WEBP") ? "image/webp" : "";
            default -> HexFormat.of().formatHex(data, 0, 3).equals("ffd8ff") ? "image/jpeg" : "";
        };
        return !type.isEmpty() && type.equals(image.mediaType());
    }

    private boolean valid(String value, int limit, boolean required) {
        return value == null ? !required : value.length() <= limit && (!required || !value.isBlank());
    }

    private boolean mm(BigDecimal value) {
        return value != null && value.signum() > 0 && value.compareTo(BigDecimal.valueOf(100_000)) <= 0
            && value.stripTrailingZeros().scale() <= 2;
    }

    private void require(boolean valid, String message) {
        if (!valid) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, message);
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("审核快照写入失败", e);
        }
    }

    private <T> T read(String value, TypeReference<T> type) {
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("审核快照读取失败", e);
        }
    }
}
