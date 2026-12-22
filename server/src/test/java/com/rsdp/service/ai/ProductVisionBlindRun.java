package com.rsdp.service.ai;

import com.rsdp.service.dictionary.DictResolverService;
import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.dictionary.KnowledgeProductTypeService;
import com.rsdp.service.dictionary.SixDimSchemaService;
import com.rsdp.service.dictionary.SixDimSelectionService;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.config.properties.ExtendedCategoryProperties;
import com.rsdp.dto.CategoryShadowPrediction;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.KnowledgeProductType;
import com.rsdp.entity.RspuMaster;
import com.rsdp.mapper.CategoryDictMapper;
import com.rsdp.mapper.KnowledgeProductTypeMapper;
import com.rsdp.mapper.SixDimSchemaMapper;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;

import java.io.ByteArrayInputStream;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

/** 手动运行的付费盲测。不开启 Spring Boot、迁移、持久化或后台任务。 */
final class ProductVisionBlindRun {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String MODEL = "qwen3-vl-plus";
    private record Sample(String code, String category, String type, String tags, String path, ProductVisionContext context) {}
    private record Image(String hash, byte[] bytes) {}
    private record Prediction(CategoryShadowPrediction classification, Map<String,List<String>> raw,
                              Map<String,List<String>> tags, Map<String,String> certainty) {}

    private final JdbcTemplate jdbc;
    private final VisionService vision;
    private final SixDimSelectionService selection;
    private final Set<String> categories;
    private final List<KnowledgeProductType> types;

    private ProductVisionBlindRun() throws Exception {
        var ds = new DriverManagerDataSource(
            "jdbc:postgresql://127.0.0.1:5432/rsdp?options=-c%20default_transaction_read_only%3Don",
            env("POSTGRES_USER"), env("POSTGRES_PASSWORD"));
        jdbc = new JdbcTemplate(ds);
        if (!"on".equals(jdbc.queryForObject("show transaction_read_only", String.class))) {
            throw new IllegalStateException("需要只读数据库连接");
        }
        var config = new MybatisConfiguration();
        config.getTypeHandlerRegistry().register(java.time.LocalDateTime.class,
            new com.rsdp.config.typehandler.PgLocalDateTimeTypeHandler());
        config.addMapper(CategoryDictMapper.class);
        config.addMapper(KnowledgeProductTypeMapper.class);
        config.addMapper(SixDimSchemaMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setConfiguration(config);
        var session = new SqlSessionTemplate(Objects.requireNonNull(factory.getObject()));
        var extended = new ExtendedCategoryProperties();
        extended.setEnabled(true);
        var dict = new DictService(session.getMapper(CategoryDictMapper.class), null, JSON, extended);
        var schema = new SixDimSchemaService(session.getMapper(SixDimSchemaMapper.class), dict);
        var knowledge = new KnowledgeProductTypeService(session.getMapper(KnowledgeProductTypeMapper.class), JSON, jdbc);
        categories = dict.listByType("category").stream().map(CategoryDict::getDictCode)
            .collect(Collectors.toCollection(LinkedHashSet::new));
        types = knowledge.listActive();
        selection = new SixDimSelectionService(new DictResolverService(dict, JSON), knowledge, JSON);
        var timeout = Duration.ofSeconds(60);
        var http = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(timeout).build());
        http.setReadTimeout(timeout);
        var client = RestClient.builder().requestFactory(http).baseUrl("https://dashscope.aliyuncs.com/compatible-mode/v1")
            .defaultHeader("Authorization", "Bearer " + env("DASHSCOPE_API_KEY")).build();
        vision = new VisionService(client, JSON, dict, schema, knowledge);
        ReflectionTestUtils.setField(vision, "model", MODEL);
    }

    private static String env(String key) {
        var value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("缺少 " + key);
        return value;
    }

    private List<Sample> candidates() {
        return jdbc.query("""
            WITH goods AS (
              SELECT DISTINCT ON (m.rspu_id) m.rspu_id, m.rspu_code, m.category_code, m.product_type_code,
                m.six_dim_tags::text AS tags, i.storage_path, m.description, m.key_specs::text AS specs
              FROM rspu_master m JOIN image_assets i USING(rspu_id)
              WHERE m.deleted_at IS NULL AND i.deleted_at IS NULL AND i.is_primary
                AND m.product_type_code IS NOT NULL AND m.rspu_code IS NOT NULL
                AND jsonb_exists_all(m.six_dim_tags, ARRAY['A','B','C','D','E','F'])
              ORDER BY m.rspu_id, i.created_at DESC, i.image_id
            )
            SELECT * FROM goods ORDER BY row_number() OVER
              (PARTITION BY product_type_code ORDER BY md5('p172-' || rspu_id)), md5(rspu_id)
            """, (rs, i) -> new Sample(rs.getString("rspu_code"), rs.getString("category_code"),
                rs.getString("product_type_code"), rs.getString("tags"), rs.getString("storage_path"),
                ProductVisionContext.from(JSON, rs.getString("description"), rs.getString("specs"))));
    }

    // 仅传图像及可选的部件词和尺寸，不传参考分类或标签。
    private Prediction predict(byte[] bytes, CategoryShadowPrediction previous, ProductVisionContext context) {
        var prediction = previous != null ? previous
            : vision.classifyCategoryShadow(new ByteArrayInputStream(bytes), categories, types, context);
        if (prediction == null) return null;
        var blank = new RspuMaster();
        blank.setCategoryCode(prediction.categoryCode());
        blank.setProductTypeCode(prediction.productType());
        var labels = vision.recognizeTypedImage(new ByteArrayInputStream(bytes), null,
            prediction.categoryCode(), prediction.productType(), context);
        var selected = selection.predict(blank, labels);
        return new Prediction(prediction, labels.getSixDimTags(), selected.tags(), selected.certainty());
    }

    // 先核对整批指纹和坐标。只在内存中取框选区域，永不覆盖商品图。
    private static byte[] subject(byte[] bytes, List<Integer> box) throws Exception {
        if (box.size() != 4) throw new IllegalArgumentException("框选须给 x,y,w,h");
        var image = javax.imageio.ImageIO.read(new ByteArrayInputStream(bytes));
        var crop = image.getSubimage(box.get(0), box.get(1), box.get(2), box.get(3));
        var out = new java.io.ByteArrayOutputStream();
        if (!javax.imageio.ImageIO.write(crop, "png", out)) throw new IllegalStateException("PNG");
        return out.toByteArray();
    }

    record Input(String code, String hash, List<Integer> box) {}

    private void compare(Path manifest, Path output, int limit) throws Exception {
        var inputs = JSON.readValue(manifest.toFile(), Input[].class);
        if (inputs.length == 0 || inputs.length > 48 || inputs.length * 2 != limit) {
            throw new IllegalArgumentException("请求上限必须等于输入数的两倍");
        }
        var source = candidates().stream().collect(Collectors.toMap(Sample::code, s -> s));
        var root = Path.of(env("RSDP_ROOT"), "data", "uploads", "images").toRealPath();
        var images = new LinkedHashMap<Input,byte[]>();
        var unique = new HashSet<String>();
        for (var input : inputs) {
            var row = Objects.requireNonNull(source.get(input.code()), input.code());
            var path = root.getParent().resolve(row.path()).toRealPath();
            if (!path.startsWith(root)) throw new IllegalArgumentException("非法主图路径");
            var bytes = Files.readAllBytes(path);
            var hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            if (!hash.equals(input.hash()) || !unique.add(hash + "/" + input.box())) {
                throw new IllegalArgumentException("主图已变更或重复 " + row.code());
            }
            images.put(input, input.box() == null ? bytes : subject(bytes, input.box()));
        }
        Files.createFile(output);
        for (var item : images.entrySet()) {
            var key = item.getKey();
            var row = source.get(key.code());
            var record = new LinkedHashMap<String,Object>(Map.of("model", MODEL, "code", row.code(),
                "hash", key.hash(), "category", row.category(), "type", row.type(),
                "expected", JSON.readTree(row.tags()), "mode", key.box() == null ? "whole" : "subject"));
            try {
                var result = predict(item.getValue(), null, ProductVisionContext.EMPTY);
                if (result == null) record.put("failure", "no_valid_category");
                else record.put("result", result);
            } catch (com.rsdp.exception.ExternalServiceException ex) {
                record.put("failure", ex.getClass().getSimpleName());
            }
            Files.writeString(output, JSON.writeValueAsString(record) + System.lineSeparator(), StandardOpenOption.APPEND);
            if (record.containsKey("failure")) throw new IllegalStateException("盲测中断，请先检查服务及剩余额度");
        }
    }

    /** 配对模式 --compare 清单 新输出 请求上限。常规模式为缓存名、起止序号（1–48）、可选分类轮次或 joint。 */
    public static void main(String[] args) throws Exception {
        if (args.length == 4 && "--compare".equals(args[0])) {
            new ProductVisionBlindRun().compare(Path.of(args[1]), Path.of(args[2]), Integer.parseInt(args[3]));
            return;
        }
        if (args.length < 3 || args.length > 4 || !args[0].matches("[a-z0-9-]+")) {
            throw new IllegalArgumentException("round first last [classification-round]");
        }
        var prior = new HashMap<String,CategoryShadowPrediction>();
        boolean joint = args.length == 4 && "joint".equals(args[3]);
        if (args.length == 4 && !joint) {
            if (!args[3].matches("[a-z0-9-]+") || args[0].equals(args[3])) throw new IllegalArgumentException();
            for (String line : Files.readAllLines(Path.of("target", "blind-" + args[3] + ".jsonl"))) {
                var previous = JSON.readTree(line);
                prior.put(previous.required("hash").asText(), JSON.treeToValue(
                    previous.required("result").required("classification"), CategoryShadowPrediction.class));
            }
        }
        int first = Integer.parseInt(args[1]), last = Integer.parseInt(args[2]);
        if (first < 1 || last < first || last > 48) throw new IllegalArgumentException("范围 1–48");
        var root = Path.of(env("RSDP_ROOT"), "data", "uploads", "images").toRealPath();
        var output = Path.of("target", "blind-" + args[0] + ".jsonl");
        var done = new HashSet<String>();
        if (Files.exists(output)) {
            for (String line : Files.readAllLines(output)) done.add(JSON.readTree(line).get("hash").asText());
        }
        var run = new ProductVisionBlindRun();
        var seen = new HashSet<String>();
        var jobs = new ArrayList<java.util.concurrent.Callable<Void>>();
        for (Sample row : run.candidates()) {
            var path = root.getParent().resolve(row.path()).normalize();
            if (!Files.isRegularFile(path) || !path.toRealPath().startsWith(root)) continue;
            byte[] bytes = Files.readAllBytes(path);
            var image = new Image(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)), bytes);
            if (!seen.add(image.hash())) continue;
            int index = seen.size();
            if (index > last) break;
            if (index < first || done.contains(image.hash())) continue;
            var previous = prior.get(image.hash());
            if (args.length == 4 && !joint && previous == null) throw new IllegalStateException("缺少同图分类预测");
            jobs.add(() -> {
                var record = new LinkedHashMap<String,Object>(Map.of("index", index, "model", MODEL,
                    "hash", image.hash(), "code", row.code(), "category", row.category(), "type", row.type(),
                    "expected", JSON.readTree(row.tags())));
                // 失败样本也进入分母。只记录异常类型，不存储原始 HTTP 报文或图片。
                try {
                    var context = joint ? row.context() : ProductVisionContext.EMPTY;
                    record.put("hasFeatures", !context.features().isBlank());
                    record.put("hasSize", !context.dimensions().isBlank());
                    var result = run.predict(image.bytes(), previous, context);
                    if (result == null) record.put("failure", "no_valid_category");
                    else record.put("result", result);
                } catch (com.rsdp.exception.ExternalServiceException ex) {
                    record.put("failure", ex.getClass().getSimpleName());
                }
                synchronized (output) {
                    Files.writeString(output, JSON.writeValueAsString(record) + System.lineSeparator(),
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                    System.out.println((record.containsKey("result") ? "OK " : "FAILED ") + index);
                }
                return null;
            });
        }
        if (seen.size() < last) throw new IllegalStateException("可用主图不足");
        try (var pool = Executors.newFixedThreadPool(4)) {
            for (var task : pool.invokeAll(jobs)) task.get();
        }
    }
}
