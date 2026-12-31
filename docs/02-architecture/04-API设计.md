> 本文档描述 RSDP 的目标 API 契约。当前已实现认证、产品（录入/产品库/变体/导出）、图片访问、供应/工厂、搭配推荐与空间校验、报价单、搭配方案、设计项目、设计订单、收藏夹、企业团队、官网 CMS 与公开接口（/api/v1/public/**）、户型图分析等模块接口。

## Office 商品审核

| 方法与路径 | 行为 |
| --- | --- |
| `POST /api/v1/integrations/office-product-intake` | 服务间接收 Office 的版本化商品快照。校验 `X-Office-Intake-Key` 与工作区工厂绑定，以工作区和批次 ID 幂等创建审核单，返回审核单 ID。 |
| `GET /api/v1/office-product-reviews` | 按页列出审核单及待审、收入、不收入和已被替代的商品数。 |
| `GET /api/v1/office-product-reviews/{reviewId}` | 返回该批次的规格、毫米尺寸、图片引用及逐商品决定。 |
| `GET /api/v1/office-product-reviews/items/{itemId}/images/{imageId}` | 受审核权限保护的候选图片。 |
| `GET /api/v1/office-product-reviews/items/{itemId}/matches` | 查找同供应厂、同型号的正式商品。 |
| `POST /api/v1/office-product-reviews/items/{itemId}/decision` | 独立处理一个商品，动作 `CREATE`、`UPDATE`、`LINK`、`DECLINE`。新建提供 `productLevel`，关联提供 `existingRspuId`，不收入提供 `reason`。 |

管理端接口需要 ADMIN 或 EDITOR 角色及 `product:create`。接入报文含 `schemaVersion`、`batchId`、`workspaceId`、Office 录入人和商品快照。正式目录仅使用完成审核的正式主档。

审核单全部处理完毕满 7 天后会由定时任务移除，管理端原单详情按不存在处理。Office 重试同批次仍收到原审核单 ID，报文不一致时仍返回冲突。

## Office 商品目录读接口

以下接口要求 `product:read`，并按当前 RSDP 账号的目录资格过滤。共享视图只返回在售主档，工厂账号缺少全库资格时按其已有的私有目录范围读取；`managed` 必须传已关联的 `factoryCode`，仅返回归属该厂的商品。

- `GET /api/v1/products/catalog-page` 接受 `page`、`size`、`search`、`status`、`viewMode`、`factoryCode` 和可选的 `rspuId`。页码从 1 开始，每页最多 100 条，状态可选 `active` 或 `other`。返回当页 `rows`、过滤后 `total`、过滤前 `catalogTotal` 和 `activeTotal`。
- `GET /api/v1/products/variants/retail-prices` 接受重复的 `variantId` 查询参数（1–50 个）以及 `viewMode`、`factoryCode`。仅返回可见在售主档的有效规格和正数价格，优先取独立规格售价，缺省沿用主档销售价。
- `GET /api/v1/products/variants/catalog-items` 接受重复的 `variantId` 查询参数（1–50 个）。返回共享视图可见在售规格的主档 ID、品名、主图和规格描述。出厂价继续通过原 RSKU 接口和授权读取。

### Office 工作区同款关联与授权展示价

- 新版 Office 按目录权限读取可见公共商品及规格的销售价。已确认的本地同款在对应工作区整件过滤。原展示价接口保留给仍使用该契约的旧版客户端。
- 商品审核只处理资料和关联，旧请求中的非空 `retailPrice` 会提示前往商品库维护价格。
- `GET /api/v1/integrations/office-catalog-policy?workspaceId=…` 校验独立的 `X-Office-Link-Key` 和接入工作区绑定。返回 `links`（本地商品 ID、公共主档 ID 和本地到公共规格映射）及 `prices`（公共主档 ID、规格 ID 和明确授予该工作区的金额）。已确认同款的整件公共商品不返回价格。
- `GET /api/v1/integrations/office-product-links?workspaceId=…` 使用相同授权，返回兼容的公共同款 ID 列表。
- `GET /api/v1/office-product-reviews/display-prices/workspaces` 列出已配置的工作区。`GET /api/v1/office-product-reviews/display-prices` 通过 `workspaceId` 和 `rspuId` 查询授权记录。
- `PUT /api/v1/office-product-reviews/display-prices/{variantId}?workspaceId=…` 接收正数人民币 `amount`，最多两位小数。`DELETE` 同一路径撤销授权。展示价管理接口要求 ADMIN 和 `product:update`。

## 通用约定

- 业务 API 基地址：`http://localhost:8081/api/v1`
- 统一响应：`{ code, message, data }`
- 分页响应：`{ total, page, rows }`


### 商品六维字典与多值录入

- 工厂新建页可独立填写二级类型或六维。未选类型和空标签不传，避免改变原空字段请求的幂等签名。手工与工厂新建页切换一级品类时清空类型和六维，切换二级类型时保留 E 并重置其余结构维度。已有商品仍按原值和编辑差异处理。
- PD 的 AI 主选和备选分别处理。若同批 C 同时包含无连接单片和其他可识别连接，先核冲突再检查类型。已有明确多片轮廓时过滤单片否定并复核接口，其他情况下该组连接留空并返回 `sixDimWarning`，同维备选不补回。原文“直立隔断”“独立屏”“单片无铰”单独出现也转复核。标准码、人工选择和历史原文仍按原约定处理。无新增接口字段。
- 手工和工厂单条录入的 `request` 支持可空的 `productTypeCode` 和 `sixDimTags`。Excel 的 `sixDimTags` 标准字段使用同一 JSON 对象，例如 `{"A":["OF-直线"],"C":["OF-承重落地副柜","OF-端屏"],"E":["material:WO","fabric:WB"],"F":["OF-线盒","OF-吊抽"]}`。
- A–F 的值统一按数组返回。兼容旧请求中的单个字符串，材料使用 `material:<code>` 或 `fabric:<code>`，历史原词仍可读取。已经选定专属词表的类型按词表约束主轮廓数量。
- `PUT /api/v1/products/{rspuId}` 用 `sixDimTagChanges` 原子提交变更的维度。省略的维度保持原值，空数组清除该维。`sixDimTagChanges` 为空对象时不设置六维人工修正标记。旧字段 `sixDimTags` 保留全量替换语义。二级类型使用 `productTypeCode` 更新，空字符串清除类型。
- `PATCH /api/v1/products/{rspuId}/six-dim-tags` 使用 `{ "dimKey": "F", "value": ["OF-线盒","OF-吊抽"] }`。必须显式提供 `value`，空数组或 `null` 清除该维，兼容旧字符串。省略 `value`、数组内含 `null` 或非字符串值时拒绝写入。保存时锁定商品行并记录审计和人工修正。
- 列表的 `dimA` 至 `dimF` 可各传逗号分隔的字典码。`sixDimMatch=all` 为同一维全部匹配，`any` 为同一维任一匹配，维度之间同时满足。旧单值和字典同名旧值可筛选。带品类前缀的结构码仅在本品类匹配历史裸名称。可通过 `productTypeCode` 精确过滤二级类型。
- `GET /api/v1/dicts/product-types?categoryCode=OF` 返回启用类型的 `{code,name,aliases}`，其中 `aliases` 为常见叫法字符串数组。`GET /api/v1/dicts/product-type-profiles?categoryCode=OF&productTypeCode=STAFF_DESK` 返回该类型的词表组、各维判断说明、适用字典码和俯视图匹配要点。无专属词表时继续使用通用品类字典。
- 手工、工厂、编辑和 Excel 对新增标签按品类、维度、启用状态和当前类型候选范围归一。提交别名或中文名将转为编码，按归一结果去重、验证主轮廓上限及冲突项。原样保留的历史值在类型未变时可存续，指定新类型时重新核对 A、B、C、D、F。E 使用跨类型共享字典，保留已有裸名称，新增重名值仍需明确来源。AI 仅采信可归一且无冲突的标签，保留识别原文。被拦截的 E 维预测不会写入材质或面料。人工清空并标记的材质、面料、六维字段受保护。
- 同维冲突按归一后的编码逐对判断，顺序不影响两词能否共存。在各自可选范围内，灯具 F 允许 `LT-无装饰` 与 `LT-调光`，书桌 C 允许 `DK-无明显侧件` 与 `DK-走线孔/线盒`。加入第三项仍逐对校验，无装饰与水晶挂饰、无明显侧件与落地侧板仍冲突。AI 主选同时有依据时可保留上述双选。
- 手工、工厂、编辑和 Excel 在其余校验通过时，书桌 C 无明显侧件与 D 板式落地侧板、办公 D 三脚与五星滚轮可保存并提示按同一规格复核。历史名称或别名可归一时也提示，原值保留。返回沿用下述 `sixDimWarning`、保存消息或 `reviewOnly`。正向侧板描述及三脚加移动不触发此提示。
- 识别建议同时保留上述两项时，书桌 C、D 或办公 D 的展示等级为 `inferred`。灯具 F 无装饰、书桌 C 无明显侧件与同维有效候选互斥时也提示，检查主选内部、主选与备选、仅备选三种情况。沿用原选择顺序及自动补空逻辑，有冲突的该维展示为 `inferred`。超范围、无法归一和重复候选不触发本轮复核。原始识别记录不改，已标未知的维度仍留空。
- PD 隔断出现 A 多片轮廓与 C 无连接单片，或 A 单片直立与 C 明确片间连接时，按同一屏体提示核实。主档缺少片组归属，人工值可保留。现有词表、同维互斥和单选限制仍有效。返回首个冲突的可读说明，不新增请求参数。
  - 手工及工厂录入成功时可返回 `data.sixDimWarning`。PUT 商品和 PATCH 单维保存成功仍为 `code=200`、空数据，需复核时 `message` 返回“已保存”及具体提示，普通成功仍为 `success`。
  - Excel 成功行的六维提示、价格列回退到行级或默认材质及保留未归一材质原文的提示，在现有 `failures` 明细中附加 `reviewOnly: true`，行号及说明仍用 `rowIndex` 和 `reason`。这类提示单列显示，不增加失败计数或进入失败重试。旧明细缺失该字段时维持原处理，同一行另有实际问题时独立保留。
  - 识别任务结果可返回 `sixDimWarning`。先主选后备选，主选优先明确项。同级冲突按现有 A 到 F 顺序先保留 A，明确项之间冲突时将 A 降为推测。过滤冲突词后继续检查其他候选。建议与自动补空共用筛选结果，原始识别内容仍保留。
- Excel 新增可选商品级字段 `productTypeCode`（二级品类）。导入可使用本类启用编码、名称或唯一别名。平台更新已有商品只补空缺，既有类型不一致时记录行提示并保留原类型及六维。非平台补空不修改分类。手工 API 仍传二级类型编码。
- E 维同名材质和面料必须明确来源。按 `material:MESH`、`fabric:WB` 分别查确定来源，`dimE=网布` 仅查裸名称旧值。停用的混合词可按旧码单独查，不推断具体选项。等义词和窗饰手拉的兼容规则见 [P1 修订表](../08-roadmap/六维字典P1修订与验收.md)。
- 公开详情继续通过 `sixDimTags` 提供 A–F 数组。`sixDimTagLabels` 优先显示启用词条的当前名称，E 维按材质或面料来源解析，无法解析时保留原值。

## 认证

```
POST   /api/v1/auth/login
       # 用户登录
       # Request:  { username, password }
       # Response: { token, tokenType, userId, username, nickname, role, roles, permissions }
       # 说明：登录成功后，前端应将 token 存入 localStorage，
       #      并在后续请求头中携带 Authorization: Bearer <token>

POST   /api/v1/auth/register
       # 公开注册（免登录，可携带邀请码归因）
       # Request:  { username, password, nickname?, inviteCode? }
       # Response: { userId, username, nickname, inviteCode }
       # 说明：默认 USER 角色（只读）；inviteCode 有效时绑定
       #      invited_by 并写 invite_record，无效码/自邀请返回业务错误

GET    /api/v1/auth/me
       # 获取当前登录用户信息（需认证）
       # Response: { tokenType, userId, username, nickname, role, roles, permissions,
       #            viewFullCatalog, factoryCodes, inviteCode, certifiedDesigner, companyId }
       # 说明：token 为空；roles/permissions 用于前端权限控制；
       #      历史账号无邀请码时本接口懒生成 inviteCode

PUT    /api/v1/auth/me/profile
       # 更新当前登录用户资料（需认证）
       # Request: { nickname }
       # Response: UserResponse

PUT    /api/v1/auth/me/password
       # 修改当前登录用户密码（需认证）
       # Request: { oldPassword, newPassword }（新密码 6-64 位）
       # Response: void
       # 说明：校验原密码，成功后递增 token_version，旧 token 失效需重新登录

PUT    /api/v1/auth/me/preferences
       # 更新当前登录用户偏好设置（需认证）
       # Request: { viewFullCatalog: boolean }
       # Response: UserResponse
       # 说明：当前仅支持「显示全产品库（去重）」开关；口径（2026-09-09 决策点①）：
       #      默认严格隔离，仅平台运营人员可通过用户管理接口为用户开启，
       #      非平台员工不可自助开启（尝试开启返回业务错误），已开启者可自行关闭
```

## 核心 API 端点设计

### 产品管理

```
POST   /api/v1/products/single-entry
       # 保存单品草稿。素材、预检、确认、草稿恢复和编辑规则见下文「单品录入与编辑」。
POST   /api/v1/products/single-entry/{id}/preview
       # 核对本次写入范围，返回确认凭据。
POST   /api/v1/products/single-entry/{id}/confirm
       # 使用 token 和 requestId 确认，返回正式商品 ID。

POST   /api/v1/products/factory-entry
       # 工厂单条录入（原子创建 RSPU + 默认变体 + 图片 + 首条 RSKU）
       # Header: Idempotency-Key（必填，1–64 位字母、数字、下划线或短横线）
       # Request: multipart/form-data
       #   request: application/json
       #     productName、externalCode（厂内型号）、factoryCode、categoryCode、positioningLabel、
       #     productLevel、variantDisplayName、variantMaterialCode、factoryPrice（大于 0）必填
       #     moq、leadTimeDays 等报价字段可选
       #   images: File[]（可选，第一张为主图，单张 ≤10MB）
       # Response: { rspuId, variantId, rskuId, imageIds: string[], rspuCode: string|null }
       #           （rspuCode 为发放的 RSPU 业务编码；未传 sizeCode 等发号失败时为 null，录入照常成功）
       # 说明：
       #   - 仅拥有 `product:create` 权限的 `FACTORY_ADMIN` 可调用。已认证用户未通过方法权限检查时，HTTP 和业务码均为 403
       #   - 必须属于 `factoryCode` 指定工厂，否则返回 403
       #   - 同一张图片同时作为主图写入 `image_assets`，并用于创建首条 RSKU

GET    /api/v1/tasks/{taskId}
       # 查询异步任务状态（前端轮询用）
       # Response: {
       #   taskId, taskType, status: "pending"|"processing"|"done"|"partial_success"|"failed",
       #   progress: 0..100,
       #   result: { aiLabels }  // 商品识别完成或部分成功时可用，结果缺失时为 {}
       #     sixDimTags 为任务结束时的主档快照。sixDimSuggestions 为可选的本次模型建议，
       #     经过字典归一及冲突筛选，不因主档受保护而替换成主档值，不会额外调用模型。
       #     sixDimCertainty（可选）按 A–F 表示本次 sixDimSuggestions 的依据，不代表人工确认或正确率。
       #     clear 表示模型能明确辨认，inferred 表示推测、采用备选、滤掉冲突或缺少逐维自评，
       #     unknown 表示无依据或没有通过校验的候选。旧任务缺少此字段时不从整图 confidence 补推。
       #     备选仅在本维主选均不可用时参与筛选，不作为附加的共存特征。原始备选不在任务接口返回。
       #     旧任务可能缺少建议，此时界面仅展示任务记录，不允许一键采用。
       #   errorMessage: ""       // status=failed 时
       #   createdAt, completedAt
       # }

GET    /api/v1/tasks?ids=a,b,c
       # 批量查询异步任务状态（前端一轮一请求，消除逐任务轮询风暴）
       # Query: ids 逗号分隔任务 ID（去重后上限 100 个，超限 400）
       # Response: {
       #   tasks: [ 同 /tasks/{taskId} 的单任务结构 ],  // 按请求顺序，仅含可见任务
       #   skippedIds: string[]                          // 不存在或无权限的 id（不整单 403）
       # }
       # 归属校验与单查同口径：非平台运营只能看自己创建的任务；无权限的 id 进 skippedIds，
       # 前端按「进度查询异常」（pollError）口径展示，不覆盖任务真实状态

GET    /api/v1/products
       # 产品列表（分页+多条件筛选，已实现）
       # Query: page, size, categoryCode, positioningLabel（风格码）, sceneCode,
       #        materialTag（材质码）, status,
       #        keyword（搜 product_name、category_path 或 rspu_id，最多 300 字符）,
       #        semantic=true（管理端同时匹配 SPU 业务编码、未删除供应记录的工厂编码，不区分大小写；
       #        常规工厂编码 A019、款式前缀 FS-MC 和新旧款式编码仅查字段，其他文本补充语义召回。默认 false）,
       #        imageSearchId（参考图搜索 ID；与 keyword 同传时以图片为准）,
       #        viewMode: "own" | "full" (可选, 默认 own),
       #        factoryCode: string (可选, 工厂管理员可指定本厂编码),
       #        rspuCode: string (可选, SPU 业务编码 rspu_code 模糊),
       #        supplierCode: string (可选, 存在该工厂代码 RSKU 报价的产品, 模糊),
       #        createdFrom / createdTo: yyyy-MM-dd (可选, 创建时间范围, 含当日),
       #        dimA ～ dimF: string，维度内可用逗号分隔多个字典码
       #        sixDimMatch: all|any（默认 all）；productTypeCode: 二级类型编码
       #        statusTab: "onSale"|"warehouse"|"soldOut"|"recycled" (可选, 商城状态页签;
       #                 onSale=status=active, warehouse=status!=active,
       #                 soldOut=恒空, recycled=回收站即已软删除记录),
       #        hasPrimaryImage: boolean (可选, 主图资产有无三态筛选,
       #                 true=仅有主图, false=仅无主图, 缺省不过滤; 服务 AI 搭配数据补齐),
       #        priceMin / priceMax: number (可选, 价格区间闭区间; 口径按角色区分:
       #                 平台员工按 rspu_price_summary.min_factory_price 投影列
       #                 与 minFactoryPrice 同源, 其他角色按 retail_price;
       #                 价格为 null 的产品在任何价格区间筛选下不返回),
       #        sort: "newest"|"price_asc"|"price_desc" (可选, 默认 newest
       #                 = created_at DESC 原行为; 价格排序与价格筛选同口径,
       #                 价格为 null 的排在最后, 同价按 created_at DESC)
       # Response: { total, page, size, rows: [ProductSummary...] }
       # 说明：
       #   - positioningLabel / sceneCode / materialTag 均按字典码精确查询
       #   - 语义搜索优先显示商品名精确命中，再显示包含或点名命中、内部字段命中、
       #     相似候选。全部结果复用列表筛选和数据权限。向量服务异常时保留字段匹配
       #   - own：仅返回当前用户所属工厂已录入 RSKU 的 RSPU（工厂管理员/业务员）
       #   - full：平台全量 RSPU，按 `factory_product_capability` 能力覆盖去重，
       #     对已被本厂能力覆盖且本厂未报价的 RSPU 进行折叠隐藏；
       #     口径（2026-09-09 决策点①，默认严格隔离）：仅工厂管理员且平台已为其
       #     显式开启 `sys_user.view_full_catalog=true` 时生效；未开启的工厂账号
       #     传 viewMode=full 时服务端强制回退 own 视图（忽略 full，不返回全库数据）；
       #     平台运营人员（ADMIN/EDITOR）/设计师不受该开关影响，始终全库视图
       #   - statusTab=recycled 时走独立回收站查询（绕过逻辑删除过滤），
       #     其他搜索条件不叠加，行内最低出厂价/供应商编码为空
       #   - ProductSummary.minFactoryPrice（跨厂聚合最低出厂价）仅平台运营
       #     （ADMIN/EDITOR）可见，其余角色掩码为 null（2026-09-06 起，
       #     含 DESIGNER/FACTORY_ADMIN；工厂看本厂报价走 RSKU 详情按厂掩码）

GET    /api/v1/products/status-counts
       # 商城商品列表状态页签统计（已实现）
       # Query: 同产品列表（statusTab 忽略，统计复用其余过滤条件）
       # Response: { onSale, inWarehouse, soldOut, recycled }
       # 说明：soldOut 当前无业务概念恒为 0；recycled 为全库软删除总数（不叠加搜索条件）

POST   /api/v1/products/image-search
       # 需 product:read。multipart/form-data，字段 image（图片，最大 10 MB）
       # Response data: string，作为 imageSearchId 传入商品列表和页签统计
       # 单实例临时 ID，最长保留 30 分钟。候选缓存只保存款式 ID

GET    /api/v1/products/{rspuId}
       # 产品详情（含图片、整套组成、AI 识别记录和风格信息）
       # rspu.derivedPricing 为 true 时 retailPrice 是计算出的起售价，编辑时省略此字段。单一规格以其自身售价为准。
       # Response: {
       #   rspu: RspuMaster,
       #   images: [ImageAssets...],
       #   recognitions: [AiRecognition...],
       #   imageBindings: [ImageBinding...],
       #   bundleParts: [BundlePart...],
       #   styleMatches: [ProductStyleMatchResponse...],
       #   styleCodes: [string...]
       # }

POST   /api/v1/products/{rspuId}/images
       # 需 product:update 和该商品维护权限。multipart/form-data 的 file 每次上传一张 JPG、PNG、GIF 或 BMP。
       # 单张不超过 10 MiB、3200 万像素。校验文件名、类型和实际内容，拒绝截断的 JPEG 及已入库的重复图片。
       # 详情上传与入库后批量补图按内容哈希串行查重，防止并发上传同一图片时重复写入。
       # 直接保存整款图（style），没有主图时设为主图。data 返回新图片 ID。不会触发裁剪或 AI 调用。

DELETE /api/v1/products/{rspuId}/images/{imageId}
       # 权限同上。软删本商品图片并移除该图在本款的全部绑定，保留原始录入记录。不能删除 RSKU 图片。
       # 若该图仍有排队或处理中的 product_entry 任务，返回业务码 409，识别结束后可重试。
       # 删除主图后按已有封面规则补选，兼容未绑定的历史整款原图和白底图。无合适图片时允许无主图。
       # data 返回 true。增删图片均刷新商品 updatedAt，客户端重新读取商品详情。

~~PUT /api/v1/products/{rspuId}/review~~（已下线，2026-09-28，V18）
       # 二次复核机制已整体移除：数据清洗环节即人工审核确认，执行导入直接入库。
       # 状态机语义：识别成功→active；识别失败/收割超时→processing（可重新识别）；
       #       疑似同款→落 rspu_duplicate_suspect 配对（合并工具处置），不再翻转产品状态

POST   /api/v1/products/{rspuId}/re-recognize
       # 复用图文识别。若图片绑定变体，仅从本款该有效变体取尺寸；否则用主档的一组明确成品规格，
       # 缺失时尝试唯一有效变体。未绑定且有多个变体时不任选一个。保留人工保护和已确认的二级品类。
       # 重新触发产品 AI 识别（已实现，2026-09-10；需 product:update 权限，URL 规则 + @PreAuthorize 双保险）
       # Response: { taskId, message }
       # 说明：识别中（processing）产品的手动重试入口（识别任务失败/被收割器标记失败后的重识别）。
       #       校验 RSPU 存在 + 数据归属（工厂仅可重识别本厂已报价产品，平台员工均可）；
       #       无 is_primary 主图时报 400「产品没有主图，无法重新识别」；
       #       已有 pending/processing 识别任务在途时报 400 拒绝重复触发；
       #       通过后 RSPU 置回 processing（记审计），
       #       新建 product_entry 异步任务（source=re_recognize）afterCommit 投递，识别成功/失败由异步链路正常翻转状态

GET    /api/v1/products/{rspuId}/duplicate-suspects
       # 查询产品的 pending 疑似同款配对（已实现，2026-09-12 合并工具 M2；走 GET /products/** = product:read）
       # Response: [{ suspectId, matchedRspuId, matchedRspuCode, matchedProductName, similarity, createdAt }]
       # 说明：数据来自 rspu_duplicate_suspect 结构化配对表（向量同款检测命中落库，M2）；
       #       配对状态机 pending → merged（合并）/ dismissed（副本合并删除时闭环）

POST   /api/v1/products/merge/preview
       # 合并预览（只读，2026-09-12 M4；product:update + 服务内强制平台员工，守卫口径与正式合并一致）
       # Request: { sourceRspuId, targetRspuId }
       # Response: { sourceRspuId, targetRspuId, movedVariantCount, rskuCount, imageCount,
       #             fieldDiffs: [{ field, label, sourceValue, targetValue, willFill }],
       #             conflicts: [{ rskuId, factoryCode, conflictRskuId }] }
       # 说明：willFill=true 表示默认「仅补空缺」会自动填入；conflicts 未全部裁决时正式合并 400 拒绝

POST   /api/v1/products/merge
       # 同款产品合并（已实现，2026-09-12 合并工具 M3；product:update + 服务内强制平台员工）
       # Request: { sourceRspuId, targetRspuId, takeSourceFields?, rskuConflictResolutions? }
       #        takeSourceFields: 指定这些字段取副本值覆盖目标（白名单：productName/description/retailPrice/
       #          colorPrimaryName/materialTags/fabricTags/sixDimTags/referencePriceBand/productLevel/warrantyYears/keySpecs）；
       #          缺省 = 目标已有值不动、仅补空缺
       #        rskuConflictResolutions: { 副本rskuId: "keepSource"|"keepTarget" }——目标已有同(变体,工厂,supplier_configuration_key)报价时必须逐条裁决；不同供应配置可并存，
       #          未裁决整体 400 拒绝（单事务回滚，不产生半合并状态）
       # Response: { sourceRspuId, targetRspuId, changedFields, movedVariantCount, migratedCount, migratedRskuIds,
       #             conflictKeepTargetDeleted, conflictKeepSourceReplaced, movedImageCount,
       #             movedSupplierRefs, removedDuplicateSupplierRefs, message }
       # 说明：守卫 source≠target/双方非识别中；变体按 uk_variant_attrs 同 key 自动映射或改挂；
       #       图片改挂主键不变（pgvector 向量无需重建）；scheme_item/收藏/产品集/工厂关联/识别历史等
       #       supplier_product_ref 供应商身份同身份键去重后改指目标（2026-10-14 P0 修复，
       #       合并后副本厂型号再导入命中目标而非空坟）；
       #       迁移 RSKU 保留原 rsku_code（2026-10-14 编码规则：发放后永不变更，不再置空重发）

GET    /api/v1/products/merge/suspects
       # 全局待归类队列（2026-10-14 归类工作台 P2；product:update）：所有 pending 疑似同款配对，按相似度降序
       # Response: [{ suspectId, rspuId, rspuCode, productName, matchedRspuId, matchedRspuCode,
       #              matchedProductName, similarity, createdAt }]

POST   /api/v1/products/merge/suspects/{suspectId}/dismiss
       # 人工排除疑似同款配对（确认不是同款，2026-10-14 P2；product:update + 服务内强制平台员工）
       # Response: 空；配对状态 pending → dismissed

POST   /api/v1/products/merge/batch
       # 批量同款合并（2026-10-14 P2；product:update）：逐项执行单对合并（每项独立事务，单项失败不影响其余项）
       # Request: { items: [{ sourceRspuId, targetRspuId, takeSourceFields?, rskuConflictResolutions? }] }
       # Response: { succeeded, failed, results: [{ sourceRspuId, targetRspuId, ok, message? }] }

POST   /api/v1/products/{rspuId}/variants/merge
       # 变体归并（2026-10-14 P2；product:update + 服务内强制平台员工）：同一 RSPU 下语义重复变体收口，
       # 源变体 RSKU（同厂同供应配置冲突须 rskuConflictResolutions 逐条裁决）与图片改挂目标变体，源变体软删
       # Request: { sourceVariantId, targetVariantId, rskuConflictResolutions? }
       # Response: { sourceVariantId, targetVariantId, migratedRskuCount, migratedRskuIds,
       #             conflictKeepTargetDeleted, conflictKeepSourceReplaced, movedImageCount }

       #       引用全部改指目标；双投影重算；rsku_code 置空重发（旧码记审计）；
       #       副本最后走既有 deleteProduct 软删（回收站可见，级联/审计/向量清理复用既有链路）

PUT    /api/v1/products/{rspuId}
       # 更新产品元数据（产品名称、定位标签、颜色、材质、场景、六维标签、价格带、零售参考价retailPrice、保修年限等，已实现）
       # Request: JSON Body（只传要更新的字段；定位标签/风格、场景会同步更新 rspu_style / rspu_scene 关联表）
       #        expectedUpdatedAt: 可选。原样回传详情 rspu.updatedAt（含小数秒），在归属校验及主档行锁下比对。
       #        已被修改时拒绝整次保存，返回业务错误“商品已被修改，请重新加载最新资料后再保存”。省略时兼容旧行为。
       #        管理端编辑元数据只发送变更字段与打开时的 expectedUpdatedAt。省略 materialTags 保持原值，[] 清空标准标签。
       #        历史未匹配材质整组原样回传时按未修改处理，不写本字段人工标记。修改标签只接受启用的材质字典码，
       #        缺少其他原文记录的旧材质说明随变更保留在 description。Excel 新建款式保留材质原文，仅将明确匹配的编码写入标签。
       #        识别结果核对只发送上述版本值及变更过的 productName、productTypeCode、sixDimTagChanges。
       #        未改动时不请求。核对不新增审批状态，不改一级品类、规格、业务编码或上下架状态。
       #        status: "active"|"inactive"（可选，销售状态上下架，非法值返回 400）
       # 说明：需 product:update，服务端按主档录入归属检查维护权限，工厂须为已核验归属方。
       # 2026-07-22：新增 productName 字段（≤256，空串视为清空）；产品列表摘要响应同步返回 productName

PATCH  /api/v1/products/{rspuId}/six-dim-tags
       # 六维标签单维度修正（权限 product:update，数据口径同 PUT；新增）
       # Request: { dimKey: "A".."F", value: string[] | null }，空数组或 null 清除，兼容旧单值
       # 只更新目标维度，校验权限并写审计和人工修正标记

DELETE /api/v1/products/{rspuId}
       # 软删除（已实现）
       # Response: void
       # 说明：rspu_master 软删（deleted_at），变体/RSKU/图片级联软删，风格/场景关联物理删除；
       #       pgvector 向量（product_image_embedding 表）经 RspuDeletedEvent 事务提交后异步清理；其他工厂已关联时拒绝删除

POST   /api/v1/products/{rspuId}/restore
       # 回收站恢复（已实现，需 product:delete 权限）
       # Response: void
       # 说明：主表 + 变体/RSKU/图片级联恢复（清 deleted_at）；
       #       变体与报价只恢复与主档同一删除事务的记录，保留更早的单独软删。
       #       风格/场景关联删除时已物理清除无法恢复，需重新识别或补充；未删除的产品返回 400

DELETE /api/v1/products/{rspuId}/permanent
       # 彻底删除（已实现，仅 ADMIN 角色）
       # Response: void
       # 说明：仅回收站中（已软删）的产品可彻底删除；物理删除主表与全部关联行（含工厂映射/风格匹配/收藏条目），
       #       事务提交后清理存储图片文件并幂等清理残留向量；订单/方案明细为快照语义保留；
       #       产品被方案明细（scheme_item）引用时拒绝彻底删除（返回 400，提示列出具体引用方案，
       #       区分使用中/已删除并引导到方案回收站彻底删除），需先处理相关方案

~~GET    /api/v1/products/import-template~~ 已下线（2026-11-03 导入入口合并）
~~POST   /api/v1/products/import~~ 已下线（2026-11-03 导入入口合并）
       # 说明：固定模板「Excel 批量导入」链路（仅建 RSPU 不建 RSKU）已整体并入
       #   Excel AI 导入（/excel-ai-import/**），前后端入口与实现同步删除；
       #   标准导入模板改为前端静态文件（web/public/templates/产品导入标准模板.xlsx），
       #   同结构表头可经 excel_import_mapping_template 免 AI 直导（V26）

POST   /api/v1/products/document-import
       # 旧版 PDF 自动建档接口，仅供兼容。管理端新上传统一使用 /api/v1/products/pdf-entry。
       # Request: multipart/form-data
       #   file: File (必填, PDF, ≤100MB, ≤100 页 —— 2026-09-11 决策点③正式口径)
       #   categoryHint: string (可选, 品类提示如 SF/TB/FC)
       # Response: { batchId: string }
       # 说明：
       #   - 服务端只做校验 + 原始 PDF 落存储 + 建批次（document_import_batch，pending）
       #     + 建异步任务（async_task task_type=document_import），立即返回 batchId
       #   - 批处理在后台分块逐页流式执行（渲染一块 → AI 检测 → 裁剪产品图 → 释放该块位图，
       #     全程不保留全量页位图）；逐产品建档前按图片 contentHash 查 image_assets（未软删）
       #     查重，命中跳过建档并在批次明细记「已存在跳过」
       #   - 画册首页仅凭原账号在本浏览器保存的 batchId 恢复下方查询，不重发上传

GET    /api/v1/products/document-import/{batchId}
       # 文档导入批次状态/进度/结果查询（已实现；仅批次创建者本人或 ADMIN 可访问）
       # Response: {
       #   batchId: string,
       #   status: "pending"|"processing"|"done"|"partial_success"|"failed",
       #   errorMessage?: string,          # 批次级错误（failed 时）
       #   totalPages: number,
       #   processedPages: number,          # 已处理页数（进度轮询）
       #   productPages: number,
       #   totalProducts: number,
       #   successCount: number,
       #   failedCount: number,
       #   skippedCount: number,            # 图片查重命中（已存在）跳过建档数
       #   taskIds: string[],               # 建档 product_entry 任务（与 rspuIds 一一对应）
       #   rspuIds: string[],
       #   failures: [{ pageIndex, reason }] # 含「已存在跳过」明细
       # }
       # 说明：
       #   - 批次进入终态（done/partial_success/failed）后，前端再按 taskIds 轮询
       #     每个产品的 AI 识别任务（GET /api/v1/tasks/{taskId}，既有链路不变）

POST   /api/v1/products/excel-ai-import/preview
       # Excel AI 辅助字段映射预览（已实现）
       # Request: multipart/form-data
       #   file: File (必填, Excel .xlsx/.xls, ≤200MB)
       #   sheetIndex: int (可选, 默认 0；多 Sheet 文件逐一导入时指定工作表)
       # Response: {
       #   batchId: string,
       #   headers: string[],
       #   previewRows: { [header: string]: string }[],
       #   suggestedMapping: { [header: string]: string },
       #   priceColumns: [{ header: string, materialName: string, suggestedField: string,
       #                    role: "factory"|"review"|"none" }], // 含税出厂价、待确认、跳过
       #   categoryMappings: [{ rawValue: string, suggestedCode: string, source: "dict"|"alias"|"ai"|"none" }],
       #   unmappedColumns: [{ header: string, sampleValues: string[] }], // 未被 AI 映射的列（含最多 3 个非空样例值），供用户忽略或手动映射
       #   categoryGuess: string,
       #   notes: string,
       #   sheetIndex: number,                            // 回显本次解析的工作表
       #   sheets: [{ index: number, name: string, rowCount: number }],  // 工作簿全部工作表（rowCount 为近似行数）
       #   standardFields: [{ label: string, value: string }]  // 可映射标准字段清单（ExcelAiStandardFields 下发；前端硬编码仅作兜底）
       #   templateHit: boolean,                    // 2026-10-14 标准模板直导：表头指纹命中已保存映射模板
       #   templateName: string                     // 命中模板的名称（templateHit=true 时返回）
       # }
       # 说明：
       #   - 映射模板直导（V26，2026-10-14）：清洗合并后表头按列序取 SHA-256 指纹，
       #     命中 excel_import_mapping_template 时跳过 AI 识别，直接使用模板固化的映射与价格列角色；
       #     未命中走 AI 识别原链路。批次记录 header_signature（供确认时保存模板）
       #   - 支持单行/多行表头：先清洗表头（去掉英文备注、括号单位），再合并父子表头
       #   - 表头定位：关键词密度扫描（型号/价格/图片/序号/类别/ITEM/NO 等 ≥2 个）定位真表头行，
       #     其前低密度行视为公司标题行跳过（如曼柯行1-3标题、行5表头）
       #   - 英文对照副表头行（如 SERIAL/PICTURE/SORT/ITEM NO.）只跳过，不与中文行合并。
       #     至少两列与上行对应表头的含义匹配，且匹配数必须超过该行非空单元格数的一半。
       #     任一单元格含中文、阿拉伯数字或去空白后以 { 开头，均不按英文副表头跳过。
       #     例如 BAR_CHAIR、BS、A 等短码占多数时，带型号数字或六维 JSON 的首条商品仍进入预览。
       #     中文材质子表头（A级布/半皮）仍走父子合并（价格-A级布）
       #   - AI 根据清洗后的表头和样例数据推荐字段映射；value 为标准字段名
       #   - 复合表头「型号品名」会映射为 "externalCode,productName"，导入时按空格/斜杠拆分
       #   - 交期列（交期/货期/生产周期/LEAD TIME 等）映射为标准字段 leadTimeDays
       #   - 长文本描述列（材质解析/功能配置/配置说明等）映射为标准字段 description → rspu_master.description
       #   - 仅接收已整理的含税出厂金额，按原金额保存并标记 tax_included=true。销售与未税金额跳过。
       #   - 多材质价格列（如「价格-A级布」「价格-AA级布」）映射为特殊字段 "__PRICE__:材质名"，
       #     并在 priceColumns 中独立列出（含 role），供前端勾选与指定角色
       #   - 返回的 mapping key 为合并后的原始表头，对应后续确认导入接口的字段名
       #   - 品类中文名归一（方案三：分层解析 + 用户确认 + 别名自学习）：品类列 distinct 值（≤50 个）
       #     逐层解析——字典码 / 字典中文名精确匹配（source=dict）、dict_alias 别名库（source=alias）；
       #     未命中词批量一次 AI 归一（source=ai，失败降级 source=none，不阻断预览，prompt 注入工作表名线索），
       #     结果经 categoryMappings 返回供用户在确认页编辑
       #   - 原始 Excel 文件会持久化到 storage，用于确认阶段重新读取和内嵌图片提取
       #   - 文件大小上限 200MB；单次导入行数上限 500 行；单张内嵌/URL 图片上限 20MB
       #   - 200MB 大文件内含大量图片时，内嵌图片提取可能占用较多内存，建议优先使用图片 URL

POST   /api/v1/products/excel-ai-import/import
       # Excel AI 辅助确认导入（已实现；阶段 3.2 起异步化：受理后立即返回，导入在后台批次执行）
       # 2026-12-12 成品尺寸解析。包装、箱规、体积、尺寸图等列不能作为 dimensions 或 sizeCode。
       # 优先取尺寸列，缺失时从说明兜底。Φ直径×高按等宽深处理。可调高度在规格文字中保留范围。
       # 成品与包装以斜杠混写时按明确标签区分，如“产品尺寸：1800×800×750mm / 包装尺寸：1900×900×850mm”仅取前者。
       # 多宽度共用深高并带价格时提示逐规格拆行，含 W1600/2000*800*730 等写法。两组宽深后共用 /420H 等含义不明确时提示核对成品尺寸。
       # OF 的 positioningLabel 支持 grade 字典码和名称（如 ST、职员级），保留原风格匹配。职级不写入 rspu_style，已发编码不回改。
       # Request: JSON Body
       #   {
       #     batchId: string,
       #     mapping: { [header: string]: string },
       #     categoryHint: string,          // 品类提示，如 FS；Excel 无品类列时必填
       #     selectedPriceColumns: string[], // 要导入的价格列 header 列表；缺省/null 导入全部，显式空数组 [] 表示不选任何价格列（只建 RSPU/变体/图片，不建 RSKU）；旧契约兼容，全部视为 factory 角色
       #     priceColumnSelections: [{ header: string, role: "factory"|"none" }], // 优先于 selectedPriceColumns；review 列必须明确选择
       #                                            // factory 生成含税供应报价；旧 sales 选择按跳过处理
       #     defaultFactoryCode: string,    // 默认工厂编码，用于生成 RSKU 与 RSPU-工厂映射；存在 factory 角色价格列时必填，否则抛 400「存在出厂价价格列，必须填写默认工厂编码」
       #     shippingWarehouseId: string,   // 默认发货仓库 ID（关联 factory_warehouse）
       #     defaultShippingFrom: string,   // 默认发货地（冗余显示字段）
       #     defaultLeadTimeDays: number,   // 默认基础交期天数；优先级：Excel 行级交期列 > 工厂交期规则 > 本默认值
       #     defaultMoq: number             // 默认最小起订量
       #     defaultProductLevel: string,   // 默认产品等级（factory_level 字典码或名称，≤16 字符）；行内无产品等级列时兜底，
       #                                    // 落到 RSPU/变体/RSKU 创建请求；非法值记行级 failures「默认产品等级未识别」不阻断导入
       #     updateIfExists: boolean        // externalCode 已存在时：true 复用并更新已有 RSPU，false（默认）跳过该行
       #     categoryMapping: { [rawValue: string]: string }  // 用户确认的品类映射（原始值 → 字典码），行级解析最高优先；导入后写回别名库
       #     previewEdits: [{ rowIndex: number, header: string, value: string|null }]  // 数据清洗阶段对原始单元格的编辑；按 rowIndex + header 定位覆盖，优先级高于 forward fill
       #     saveAsTemplate: boolean,       // 2026-10-14 标准模板直导：true 时把本次确认映射+价格列角色按批次表头指纹 upsert 为映射模板
       #     templateName: string           // saveAsTemplate=true 时必填（≤128 字符），否则 400
       #   }
       # Response（3.2 异步化契约变更，不再同步返回导入结果）: {
       #   batchId: string,
       #   taskId: string,                  // 批次导入异步任务（task_type=excel_import，input_data 携带 batchId + 确认后的请求）
       #   status: "importing"              // 受理后批次状态；导入结果凭 batchId 轮询 GET /excel-ai-import/{batchId} 获取
       # }
       # 说明：
       #   - 异步化流程（3.2）：confirm 只做 前置校验（映射/工厂/权限）→ 原子抢占批次 → 建异步任务 →
       #     事务提交后投递，立即返回受理状态；导入本体（数据预处理链 + 行循环）由 AsyncTaskProcessor
       #     processExcelImport 认领后驱动 ExcelAiImportService.executeImport 在后台线程执行；
       #     异步线程按批次创建人重建 SecurityContext（行内数据权限分流/审计操作人与原同步口径一致）
       #   - 终态：成功 → 批次 done（结果字段/失败明细落 excel_import_batch，同原同步口径）；
       #     致命失败 → 批次 failed + 失败原因写入批次 failures（rowIndex=0 批次级），任务状态同步 failed；
       #     建任务/投递失败 → 批次沿用快照复位（done 批次恢复历史结果，其余回 pending）
       #   - 心跳：行循环逐行刷新批次 updated_at（条件更新仅命中 importing），
       #     防止长导入被 reapStaleImporting 误判僵死收割
       #   - 按 mapping 读取 Excel 每一行，逐行独立事务写入 RSPU / 变体 / 图片 / RSKU
       #   - 并发防重：导入前原子抢占批次状态（pending/done/failed → importing），抢占失败抛业务异常；
       #     done 批次允许重新抢占（「以更新模式重新导入」），failed 批次（异步执行致命失败终态）允许重新抢占重试，
       #     抢占时重置 success/failed/failures 结果字段，
       #     excel_import_row 旧记录整体删除后按同一批物理行号重建；importing 中拒绝
       #   - 批次归属：confirm/getStatus/listRows 均校验 createdBy == 当前用户（平台 ADMIN 放行）
       #   - 「规格/模块」列映射为标准字段 variantDisplayName，作为变体显示名称
       #   - 品类分层解析（normalizeCategoryCode）：用户确认 categoryMapping > 字典码 > 字典中文名 > dict_alias 别名库；
       #     未命中保留原值由 validateRow 报错；导入完成后 categoryMapping 词条经 saveAlias 写回别名库自学习
       #   - 品类兜底链（行无品类值时）：工作表名归一（字典码 > 字典中文名 > 别名库，无品类列的多 Sheet 文件
       #     常按品类分 sheet）> categoryHint 用户品类提示 > 预览时 AI 的 categoryGuess
       #   - 多 Sheet 导入：confirm 按批次 sheet_index 重新解析对应工作表（物理布局 + 内嵌图片
       #     均按 "sheetIndex,物理行" key 取本工作表），修复硬编码 sheet 0 的问题
       #   - 同 RSPU 下尺寸/颜色/材质组合相同的变体直接复用（如归组的连续模块行），不重复创建
       #   - RSKU/变体创建失败不静默：记入 failures（如「工厂报价失败：xxx」），成功 RSKU 回填 excel_import_row
       #   - EMF/WMF/TIFF 等非 web 内嵌图片格式跳过不入库，记入 failures「不支持的图片格式」
       #   - 产品归组：型号/品名列按纵向合并单元格语义向下填充后，同型号连续行归入同一 RSPU
       #     （共享主图与 AI 识别任务），每个规格模块行 + 每个选中的价格列创建 1 个变体 + 1 条 RSKU
       #   - 内嵌图片按「物理行号 + 物理列索引」精确关联（重解析原始文件重建布局，不受 jsonb 键序影响）：
       #     产品图样列的图 = 主图候选；其他数据列（如规格/模块列）的图 = 模块样式图，
       #     挂本行变体（image_assets.variant_id）且永不当主图；数据区域外的图（logo/二维码）忽略；
       #     严格主图模式：表格有图片列时，行内无产品图样图则该产品无主图，模块图不兜底升主图
       #   - 容错：空价格列跳过不报错；文件中间重复的表头行自动识别跳过；
       #     「更新日期/产品下单说明/注意事项」等说明尾注行自动跳过
       #   - 交期：Excel 行级交期列（映射 leadTimeDays，容忍「30天」「25-30天」写法）优先，
       #     其次按 factory_lead_time_rule 动态计算，最后回退 defaultLeadTimeDays
       #   - 产品等级兜底链：Excel 行级产品等级列归一 > defaultProductLevel 请求默认值
       #     （persistRow 统一归一校验一次后透传 RSPU/变体/RSKU 组装）
       #   - 价格列材质回退：价格列材质名归一失败时依次回退 行级材质码 > 行材质标签首值归一
       #     （覆盖「单列出厂价 + 行材质列」场景），记 failures「价格列材质未识别: X，已回退行级材质 Y」；
       #     全部落空才按原文保留 material_text 并采集 dict_unresolved_value 待治理
       #   - 主数据创建成功后为每个 RSPU 触发异步 AI 识别任务；confirm 异步化后前端经批次状态接口的
       #     tasks 配对（taskId ↔ rspuId，从 excel_import_row 聚合）恢复识别任务轮询
       #   - 失败行不影响其他行，失败原因写入返回结果
       #   - 当指定 defaultFactoryCode 时，会为每个 RSPU 创建 RSPU-工厂关联（rspu_factory_mapping），
       #     并标记为主供工厂；同时每个价格列生成的 RSKU 会写入工厂报价、发货地、MOQ、动态交期
       #   - 每行 Excel 数据会写入 excel_import_row，记录原始值、处理阶段、生成实体 ID 与失败原因
       #   - SINGLE/MIXED + expectedRevision：category-revision 同时接收 previewEdits 与 skipRows，
       #     在创建新 Revision 前应用单元格修正并剔除跳过行；源行加密存于敏感值表，
       #     normalized_payload 只保存引用。confirm 校验 mapping_hash，异步执行从已确认
       #     Revision 解密并校验 HMAC 后读取源行。确认请求携带非空 previewEdits 时返回 409，
       #     请先保存新版本。跳过行以确认的 Revision 为准。无 Revision 的旧批次沿用原请求级处理。
       #   - 旧路径 previewEdits：在 forwardFillKeyColumns 后按 rowIndex + header 覆盖；
       #     找不到的行/列仅记日志跳过，不阻断导入
       #   - 工厂身份（FACTORY_ADMIN，数据范围 FACTORY_LIST）导入的归属规则（阶段 1.3）：
       #     1) 新建 RSPU 行（本行事务刚 insert）：变体创建走录入旁路 createVariantForEntry、
       #        工厂映射走 saveMappingForEntry，跳过对"刚创建尚无本厂 RSKU"必然误伤的
       #        assertCanAccessRspu；更新已有 RSPU 的行不旁路，保留原校验
       #     2) updateIfExists 命中已有 RSPU 时按数据范围分流：
       #        平台员工（ALL）行为不变（全量覆盖共享字段 + 风格/场景重建）；
       #        非 ALL 先校验 canAccessRspu——非本厂已报价产品：记 failures
       #        「该产品非本厂已报价产品，跳过更新共享信息，仅登记本厂报价」，
       #        rspu_master 共享字段与风格/场景关联均不动，本厂 RSKU 报价照常 upsert
       #        （RskuService 自有 canAccessRskuFactory 校验，仅本厂编码可通过）；
       #        本厂已报价的共管产品：「仅补空缺」——只填 RSPU 上为空的字段不覆盖已有值，
       #        categoryCode/categoryPath 一律不改；风格/场景关联表（先删后插的覆盖语义）不动
       #     3) confirm 前置校验：defaultFactoryCode 必须存在且 canAccessFactory 通过
       #        （工厂身份只能使用本厂编码），否则 400

       # v3.3 目标契约（已定设计，尚未实施；上述“已实现”契约在 P0 切换前仍是现状真相）：
       #   - Request 新增 expectedRevision + policySchemaVersion + 完整 policy；policy 包含
       #     updateExisting / allowWarnings / conflictPolicy / quotePolicy / nullValuePolicy /
       #     manualCorrectionPolicy / overrideReason，服务端物化默认值后将正文+哈希固化到 Attempt
       #   - Response 新增 attemptId；Attempt done 时返回持久化 outcome
       #     (success/partial_success/business_rejected) + resultSummary
       #   - 请求处理为 Replay-first：鉴权/数据范围后先查找已有 Attempt；
       #     done 直接返回历史结果，只有无 Attempt 的新执行检查 expected=current=confirmed
       #   - Snapshot 为每个标准化 Variant/Quote 返回 variantKey/quoteKey；
       #     品类门禁（未确定/同组多品类）在 confirm 时直接校验快照负载拒绝导入
       #   - 执行单元从“逐行事务”切换为 ProductGroup 事务；领域写入与 AttemptItem
       #     终态同事务，不同 Group 互相隔离
       #   - 横向供应商等级报价生成 supplierConfigurationKey，RSKU 目标唯一性为
       #     (variantId, factoryCode, supplierConfigurationKey)，不再把 A/AA/S 级价格覆盖到同一 RSKU
       #   - supplierConfigurationKey 的 TEXT→CODE / Normalizer 升级必须先绑定原 RSKU；
       #     收敛或歧义返回 blocker，不按新 Key 静默新建
       #   - Snapshot Quote 按 targetRskuKey 预聚合；完全等价重复报价合并并保留全部来源，
       #     DUPLICATE_QUOTE_TARGET 若返回仅为 info/non_blocking，不受 allowWarnings 影响
       #   - 同一目标的非等价多报价（含相同 quoteKey 但价格不同）返回
       #     MULTIPLE_CURRENT_QUOTES_FOR_RSKU，级别 blocker/quote_blocking，不依赖遍历顺序选值
       #   - replace_if_newer 对 quoteDate NULL/同日同值有固定分支；人工修正保护读取
       #     当前实体 manualOverrideFields，不依赖可到期 Lineage
       #   - Request 另新增 per-sheet 品类策略与行级编辑字段（承接 09 方案）：
       #     categoryMode: "SINGLE"|"MIXED"（SINGLE 必须 categoryHint 非空且 candidateCategoryCodes 为空，
       #     MIXED 的 categoryHint 为空，旧批次须提交至少两个候选码。entry_draft 可省略优先品类，详见商品录入任务）。
       #     categoryHint: string；candidateCategoryCodes: string[]；
       #     rowCategorySelections: { [rowIndex: string]: categoryCode }（键为 Excel 物理行号 1-based，
       #     作为带 expectedRevision 的编辑命令物化进新 Snapshot）；
       #     per-sheet 策略作为 Snapshot Header 持久化到 excel_import_preview_revision，
       #     每次修改插入新 Revision
       #   - 已实现 POST /api/v1/products/excel-ai-import/{batchId}/category-revision：
       #     Request = expectedRevision、categoryMode、categoryHint、candidateCategoryCodes、
       #     mapping、categoryMapping、rowCategorySelections、previewEdits、skipRows；
       #     修改源单元格或跳过行后须提交此命令取得新 previewRevision，再 confirm。
       #     响应丢失后，原操作人可重试完全相同的命令并获得当前等值版本。不同的编辑仍返回 409。
       #     签名版本已退役时，同一请求须核验原快照及 AES-GCM 源行，再用现行签名创建新版本。
       #   - 详细语义见 v3.3 完整收口版 §18.3/§24/§32/§34.1/§38.1/§47.1.5/§49/§50/§72；
       #     正式实施时本节必须将“现状”和“目标”合并为单一已实现契约

       # v3.3 目标契约（新增端点，已定设计，尚未实施；与上文同属 Excel 导入目标契约）：
       #   POST /api/v1/products/excel-ai-import/{batchId}/preview-edits
       #        # Preview Edit：提交 mapping / categoryMode / categoryHint / candidateCategoryCodes /
       #        # rowCategorySelections 等编辑命令 + expectedRevision；命中当前 Revision 则物化
       #        # 新 Revision 并返回新 previewRevision；expectedRevision 过期返回
       #        # 409 preview_revision_conflict
       #   POST /api/v1/products/excel-ai-import/{batchId}/confirm
       #        # Confirm：将 current Revision 固化为 confirmed；品类完整性门禁（09 §20）在此兜底校验
       #   - （2026-09-24 评审后取消）Issue 查询/处置端点不实施：Issue 底表已摘除，
       #     品类门禁改为 confirm 时直接校验 confirmed Snapshot 负载
       #   - 错误码（目标契约新增）：409 preview_revision_conflict（expectedRevision 乐观锁冲突）；
       #     410 snapshot_expired（Snapshot 已过保留期被 GC，归档摘要 snapshot_archive_summary
       #     不含可解密敏感值、不具备重建能力）

GET    /api/v1/products/excel-ai-import/{batchId}/preview-data
       # Excel AI 导入前全量预览（数据清洗用，已实现）
       # Response: {
       #   batchId: string,
       #   totalRows: number,
       #   headers: string[],                          // 原始表头列表（按列顺序，不含内部字段）
       #   rows: [{
       #     rowIndex: number,                         // Excel 物理行号（1-based）
       #     modelStart: boolean,                    // 源文件中型号有值的产品块起点
       #     systemExcluded: boolean,                // 分页重复标题/表头/说明行，不进入商品组
       #     images: PreviewRowImage[],              // 原表行图，含符合共用条件的商品图
       #     imageReviewHint?: string | null,        // 图片归属不明确时的原因和原表核对范围
       #     rawValues: { [header: string]: string },  // 原始表头 → 单元格值
       #     mappedFieldByHeader: { [header: string]: string|null }  // 原始表头 → 系统字段（未映射为 null）
       #   }]
       #   groups: [{
       #     representativeRowIndex: number,          // 商品首行（编辑与覆盖图操作行）
       #     externalCode: string,                    // 清洗页显示的工厂型号
       #     productName: string | null,              // 清洗页显示的商品名称
       #     imageRowIndex: number,                   // 本款读取商品图的行号；无主图候选时为 0
       #     images: PreviewRowImage[]                // 仅产品图样列主图候选，不含模块示例图
       #     variants: [{ images: PreviewRowImage[] }] // 各行模块/变体示意图，不含产品图样列
       #   }]
       # }
       # 说明：
       #   - 以原始表头为视角返回全量数据行，避免复合映射列（如「型号品名」同时映射到
       #     externalCode 与 productName）在编辑时产生歧义
       #   - rows 和 groups 的 PreviewRowImage.sharedFromRow 为可选的原图来源行号（Excel 从 1 开始）。
       #     合并商品图片列中有多个型号、品名或品类可核对且一致、原图唯一时，缺商品图的型号共用原图。
       #     仍按当前行的 imageRowIndex 和 imageKey 读取、覆盖及排除，sharedFromRow 仅用于标注来源。
       #     多图、跨界或品名品类不明时保留原图位置并提示核对，不自动从相邻商品或色板取图。
       #   - rows[].swatchCode 为工厂原表色板编号，组合色号保留原文。预览图片元数据 swatch=true
       #     表示木色或色板图，primaryCandidate=false。按行获取缩略图时以 imageKey 关联预览元数据。
       #   - 前端数据清洗页的编辑以 (rowIndex, header) 为键，通过 previewEdits 在 category-revision 提交
       #   - 清洗页分别显示品名和型号，复合列的原始单元格仍供编辑
       #   - 横向合并表头覆盖但实际有数据的列以「未命名列+Excel 列字母」保留（如未命名列C）；
       #     同一模块字段可由互斥的多列填入，空单元格不会覆盖另一列的非空值
       #   - 「型号品名」复合列按型号+品名组织，同款跨页重复起始行会归到同一组；
       #     其他模板沿用型号分组；型号与中文品名相连时拆分（如 MJ-S96欧拉沙发）。
       #     确认导入前，同一型号对应不同品名会报错并给出源行号；旧归一版本批次需重新上传

POST   /api/v1/products/excel-ai-import/{batchId}/preview-data
       # 按确认后的字段映射重建清洗预览，响应同 GET
       # Body 为原始表头到系统字段的映射，例如 {"名称":"productName","规格尺寸":"dimensions"}
       # 名称列只映射到产品名称时，同一个纵向合并单元格内的多行仍归到同一商品

POST   /api/v1/products/excel-ai-import/{batchId}/rows/{sourceRowIndex}/clone-images-to/{targetRowIndex}
       # 复制源行生效的图片。可选 JSON 请求体为源款已排除的 contentHash 字符串数组，兼容空请求体。
       # 源行有覆盖图时只复用覆盖图 key。否则按商品主图优先、物理列升序复制 Excel 内嵌原图。
       # 返回目标行最终生效的覆盖图 key 列表。过滤后无可用商品图或读取失败时保留目标行原有设置。

GET    /api/v1/products/excel-ai-import/{batchId}
       # 查询 Excel AI 导入批次状态（已实现）
       # Response: {
       #   batchId: string,
       #   status: "pending"|"importing"|"done"|"failed",
       #   totalRows: number,
       #   successCount: number,
       #   failedCount: number,
       #   processedRows: number,            // success+failed+skipped 终态行聚合，importing 期间前端进度条展示用
       #   skippedCount: number,             // 说明行/重复表头行/已存在跳过 的行数
       #   tasks: [{ taskId, rspuId }],      // 从 excel_import_row 聚合，供前端超时恢复后重建识别轮询
       #   failures: [{ rowIndex, reason }]  // rowIndex 为 Excel 物理行号；rowIndex=0 为批次级问题（如图片提取截断）
       # }
```

### Office 商品录入与本厂维护（INTEG-002）

伟豪员工使用各自的 RSDP 工厂管理员账号录入。Office 的专用连接账号验证工作区和工厂后读取目录与历史批次。首次录入与后续操作各自记录。

- 伟豪员工通过 RSDP `POST /api/v1/products/factory-entry` 与原生 Excel 确认入库。单条请求必填 `Idempotency-Key`、厂内型号和商品名，回执以工厂与账号隔离。Excel 工厂账号必须携带确认预览版本。已登记的同厂型号在商品回收后仍绑定原主档，单条及 Excel 均提示联系平台恢复。
- 首次录入账号和渠道在主档保存。列表在权限允许时返回 `entryActorName` 与 `entryActorUsername`，详情的 `entrySource` 包含首次时间、工厂与可用批次。Office 连接身份不读取录入人个人信息。
- Office 专用角色 `OFFICE_CATALOG_READER` 关联一家工厂。允许目录、规格、图片以及授权历史的读取。历史接口为 `GET /api/v1/products/office/batches` 与 `GET /api/v1/products/office/batches/{batchId}/status`，按配置的连接账号、工作区、工厂与原操作人校验。
- 已移除旧 `POST/PUT /api/v1/products/office/**` 的处理器，权限层继续拦截。Office 端旧录入页面退回商品库，新批次在 RSDP 录入中心操作。
- 商品列表支持 `viewMode=managed`、`rspuId` 和 `sourceChannel`。授权详情返回 `entrySource`，可见目录返回来源渠道和核验过的录入工厂。
- 历史 Office 来源使用 OFFICE_LEGACY。目录可显示由建档审计确认的 sourceFactoryName。它描述首次录入来源，维护权继续由已核验的主档归属校验。

### 图片访问

```
GET    /api/v1/images/{imageId}
       # 根据图片 ID 获取图片文件流
       # 底层存储由 StorageService 统一封装，支持 local / minio 两种实现
       # Response: image/jpeg | image/png | image/webp 等二进制流
```

### 供应管理

> 权限（2.9 起 URL 规则 + 方法级 @PreAuthorize 双重校验）：list/detail → rsku:read；create/batchCreate → rsku:create；updatePrice → rsku:update；delete → rsku:delete。
> 价格校验口径统一为「必须 > 0」：factoryPrice 在 DTO（@Positive）与服务层（createRsku/updateRskuPrice 兜底）双重校验，0 价与负价均拒绝。

```
GET    /api/v1/products/{rspuId}/rsku
       # 查询某 RSPU 下的 RSKU 工厂报价列表（已实现，权限 rsku:read）
       # Response: [RskuSupply...]

GET    /api/v1/products/{rspuId}/rsku/{rskuId}
       # 查询单个 RSKU 报价详情（已实现，权限 rsku:read）
       # Response: RskuSupply

GET    /api/v1/products/{rspuId}/variants
       # 查询某 RSPU 下的变体列表（已实现）
       # Response: [RspuVariant...]

POST   /api/v1/products/{rspuId}/variants
       # 为 RSPU 创建变体（尺寸 × 颜色 × 材质组合，已实现）
       # Request: { displayName, variantCode?, sizeCode?, dimensions?, colorCode?, materialCode, materialMix?, referencePriceBand? }
       # Response: RspuVariant

POST   /api/v1/products/{rspuId}/rsku
       # 为该 RSPU 新增工厂报价（已实现，权限 rsku:create）
       # Request: { factoryCode, variantId（必填）, factorySku?, factoryPrice（必填且 > 0）, materialCode?, materialDescription?,
       #            leadTimeDays?, moq?, warrantyYears?, shippingFrom?, diffNotes?, quoteConfidence? }
       # Response: void
       # 说明：rsku_code 可空——所属 RSPU 未发号（rspu_code 为空）时报价先创建、编码留空，
       #       待 AI 补码（补发 rspu_code）后由 RskuCodeService.backfillCodesByRspu 联动补发

PUT    /api/v1/products/{rspuId}/rsku/{rskuId}/price
       # 更新 RSKU 出厂价，自动写入 price_history（已实现，权限 rsku:update）
       # Request: { factoryPrice（必填且 > 0）, changeReason? }
       # Response: void

GET    /api/v1/rsku/{rskuId}/price-history
       # 查询 RSKU 价格历史（已实现）
       # Response: [PriceHistory...]

DELETE /api/v1/sku/{rskuId}
       # 软删除报价（该厂不再供应，已实现）
       # Response: void
       # 说明：仅设置 rsku_supply.deleted_at，数据库中保留数据

GET    /api/v1/sku/compare/{rspuId}
       # 同款多厂比价列表（产品详情页 RSKU 列表已覆盖该能力，独立接口待评估）
```

### 搭配推荐

```
POST   /api/v1/matching/room-scheme
       # 按空间类型一键生成搭配方案（已实现，接入 DashScope qwen3-vl-plus）
       # 预算口径（批次 2 起）：prompt 与响应均为销售价口径——候选行「参考售价」=
       # 该 RSPU 候选 RSKU 经 PricingService.resolveSalePrice 解析的最低标准售价，
       # 无售价候选标注「价格待定」不阻止入选；预算上限指客户应付的销售价总额；
       # 出厂价数值与字样不再进 prompt（红线）
       # Request: { roomType: "LIVING_ROOM", budgetLimit: 30000, stylePreference?: "MC" }
       # Response: { roomType, budgetLimit,
       #             totalPrice（成本口径，仅平台运营/本厂管理员可见，其他角色 null；
       #                        前端新代码应使用 totalSalePrice）,
       #             totalSalePrice（销售价口径合计，全角色可见，未定价产品跳过求和）,
       #             hasUnpricedItems（是否存在未定价产品）, itemCount, reasoning,
       #             items: [SchemeItem + salePrice（参考售价，全角色可见，未定价 null）...] }
       # SchemeItem.factoryPrice/subtotal 维持角色掩码不变

POST   /api/v1/matching/recommend
       # 以某个产品为锚点推荐搭配产品（已实现）
       # 候选行价格口径同 room-scheme（参考售价，无售价标注「价格待定」）；
       # items 同样带 salePrice（全角色可见），factoryPrice/subtotal 掩码不变
       # Request: { existingRspuId, targetCategoryCode }
       # Response: { existingRspuId, targetCategoryCode, reasoning, items: [SchemeItem...] }
```

### 空间校验

```
POST   /api/v1/spatial/check
       # 产品组合 → 冲突报告

POST   /api/v1/spatial/table-chair
       # 餐桌椅耦合校验

POST   /api/v1/spatial/floor-plan
       # 平面占位计算
```

### 工厂管理

```
GET    /api/v1/factories
       # 工厂列表（已实现）
       # Query: keyword（搜 factory_name / factory_code）
       # Response: [FactoryResponse...]
       # FactoryResponse 增加 capableLevels: 可承接的所有等级

POST   /api/v1/factories
       # 新增工厂（已实现）
       # Request: {
       #   factoryCode, factoryName, factoryLevel（主等级）,
       #   capableLevels?（兼做等级列表，默认自动包含主等级）,
       #   contactPerson?, contactPhone?, address?, region?, notes?
       # }

PUT    /api/v1/factories/{code}
       # 更新工厂基本信息（部分字段更新，已实现）
       # Request: {
       #   factoryName?, homeCommercialTag?, region?, address?,
       #   contactPerson?, contactPhone?, notes?,
       #   certification?（JSON 字符串）, engineeringCases?（JSON 字符串）,
       #   factoryArea?, employeeCount?, monthlyCapacity?, foundedYear?,
       #   equipmentList?（JSON 数组字符串）, frameWood?, spongeSupplier?,
       #   leatherFabricSource?, hardwareSupplier?,
       #   qcItems?（JSON 数组字符串）, qcStaffCount?,
       #   shippingFrom?, logisticsMethods?（JSON 数组字符串）,
       #   defaultPackaging?（JSON 数组字符串）, auditorSignature?, factoryImages?（JSON 数组字符串）
       # }
       # Response: void
       # 说明：仅更新请求中非 null 字段；需要 `factory:update` 权限

PUT    /api/v1/factories/{code}/level
       # 更新工厂主等级，工厂代码保持不变（已实现）
       # Request: { factoryLevel: "S"|"A"|"B"|"C" }
       # Response: void
       # 说明：修改主等级后会同步更新 factory_level_capability 表中的 is_primary 标记

PUT    /api/v1/factories/{code}/capable-levels
       # 更新工厂兼做等级列表（已实现）
       # Request: { capableLevels: ["S", "A", ...] }
       # Response: void
       # 说明：列表必须包含当前主等级，后端会自动确保主等级存在

GET    /api/v1/factories/{code}
       # 工厂详情（已实现）
       # Response: FactoryResponse

GET    /api/v1/factories/{code}/rsku
       # 查询某工厂的所有 RSKU 报价（已实现）
       # Response: [RskuSupply...]

GET    /api/v1/factories/{code}/lead-time-rules
       # 查询某工厂的所有生效交期规则（已实现）
       # Response: [FactoryLeadTimeRuleResponse...]

POST   /api/v1/factories/{code}/lead-time-rules
       # 创建/更新工厂交期规则（已实现）
       # Request: {
       #   ruleId?,                 // 为空则创建，否则更新
       #   categoryCode?,           // 品类码，如 FS；为空表示通配
       #   materialGradeCode?,      // 材质等级码，如 FABRIC_A；为空表示通配
       #   processType?,            // 工艺类型，默认 standard
       #   baseDays: number,        // 基础交期天数（必填）
       #   batchSizeThreshold?,     // 批量阈值，超过则加 batchExtraDays
       #   batchExtraDays?,         // 批量额外天数
       #   materialSwitchExtraDays?,// 换材质额外天数（预留）
       #   priority?,               // 优先级，数字越小越优先，默认 100
       #   status?,                 // 默认 active
       #   notes?
       # }
       # Response: { ruleId: number }

DELETE /api/v1/factories/{code}/lead-time-rules/{ruleId}
       # 删除交期规则（已实现）

GET    /api/v1/factories/{code}/lead-time-rules/calculate
       # 动态计算交期（已实现）
       # Query: categoryCode?, materialGradeCode?, processType?（默认 standard）, quantity?（默认 1）
       # Response: { leadTimeDays: number | null }
       # 说明：按 精确匹配 → 忽略材质 → 忽略工艺 → 工厂默认 的优先级返回交期；无规则返回 null
```

### RSPU-工厂关联

```
GET    /api/v1/products/{rspuId}/factories
       # 查询某 RSPU 的所有工厂关联（已实现）
       # Query: province?（发货省份，如"广东"）
       # Response: [RspuFactoryMappingResponse...]
       # 说明：返回字段含 factoryName、factoryLevel、warehouseName、province、city、moq、baseLeadTimeDays

POST   /api/v1/products/{rspuId}/factories
       # 创建/更新 RSPU-工厂关联（已实现）
       # Request: {
       #   mappingId?,              // 为空则创建，否则更新
       #   factoryCode: string,     // 工厂编码（必填）
       #   isPrimary?: boolean,     // 是否主供工厂；为 true 时自动取消该 RSPU 其他主供
       #   shippingWarehouseId?: string, // 发货仓库 ID，必须属于 factoryCode 指定工厂
       #   moq?: number,
       #   baseLeadTimeDays?: number,
       #   status?: string,         // 默认 active
       #   notes?: string
       # }
       # Response: { mappingId: number }

DELETE /api/v1/products/{rspuId}/factories/{mappingId}
       # 删除 RSPU-工厂关联（已实现）
```

### 商品录入任务（2026-12-20，Excel）

前缀 `/api/v1/products/entry-tasks`，统一返回 `Result`。要求 `product:import` 权限，仅本人能访问，并校验工厂范围和有效状态。新来源状态为 `entry_draft`，旧整批确认接口不能执行该来源。原在途批次保留原接口。

| 方法和相对路径 | 输入与结果 |
| --- | --- |
| POST `/excel` | multipart 的 `file`、从 0 开始的 `sheetIndex` 和 `sectionIndex`（默认 0）。返回的 sections 包含分组的 headerRow、lastRow 与 sourceRows，计数含表头。相同表头可合并非连续行，实际来源以物理行号为准。每个映射组独立保存，使用同一文件工厂。返回 `ExcelAiMappingResponse`，含 `entryTask=true`、批次、预览版本、列建议、工作表和 `suggestedFactoryCode`。未匹配时人工选择工厂。无模型和正式商品写入 |
| POST `/excel/{batchId}/sections` | 传查询参数 `sheetIndex` 和 `sectionIndex`（默认 0）。首个响应含 `reusableWorkbook=true` 时，可凭本人有权访问的批次切换，返回新的独立预览。服务端核对原件哈希和工厂，无需重复上传 |
| POST `/collections?factory=T001` | JSON 数组传 2–32 个不同的本人未保存预览 ID。逐个复核文件、工厂、所有权和哈希，成功返回联合批次 UUID。独立来源按各自任务保存、预检、执行 |
| GET `/{id}/mapping` | 恢复联合批次中尚未保存的来源映射，返回 ExcelAiMappingResponse |
| GET `/{id}/supplies?keyword=…` | 按任务工厂及型号、商品名、供应或款式编码查有效单件，最多 50 条。返回 supply、variant、label 和 version，供套装选择，无成本金额 |
| GET `/{id}/suggestions` | 联合批次候选，按物理行返回 row、kind（reference 或 bundle）、name、parts、issue。明细含来源任务、文件、行、数量、型号、label、supply、version 和问题。供应或证据不唯一时不提供可直接采用的供应。只返回核对结论，不回传出厂价 |
| GET `/{id}/analysis` | 当前录入任务每个已完成商品的最新图片任务。返回 draft、name、rspuId、taskId、imageId、status、progress、recognize、vectorize、visionReady、vectorReady 和 errorMessage。附带 code、typeCode、typeName、style、styleCode、tags、inferredDimensions（推测维度 A–F 的数组）、canAdopt、fillStyle、reviewReason 和 alreadyRecognized。fillStyle 表示可以补全风格，已有风格或人工清空时为 false，不影响缺失类型和六维的复核。vectorReady 校验当前主图、内容版本及向量配置。无任务返回空列表，详情使用现有任务查询接口 |
| POST `/{id}/analysis/missing` | 需 `product:import` 和 `product:update`。提交 `{drafts: UUID[], recognize: boolean, vectorize: boolean}`，至少开启一项。只对本人任务中勾选的已入库商品补缺，跳过复用、在途、无图和已完成项。返回 `{processed, skipped: UUID[]}`，processed 为入队数，执行结果查 analysis |
| POST `/{id}/analysis/adopt` | 同上权限。每项传 `{draft, taskId, complete?}`，taskId 使用 suggestionTaskId。默认人工确认完整推荐，保留已有风格。`complete:true` 为智能批次一键补齐，使用当前主图既有识别结果，补齐六维、必要的二级类型、主色、面料和场景，不追补风格。无新模型调用。复查权限、工厂、版本、品类、人工保护与字典，逐款保存及审计。返回 `{processed, skipped: UUID[]}`，processed 为成功写入的款数，saved 只表示六维完整性。两个提交接口均限制 1–3000 款，不允许重复草稿 |
| POST `/{id}/analysis/{draft}/retry?previous=任务ID` | 需 `product:import` 和 `product:update`。校验任务归属、上次任务、商品与主图版本，仅重试失败或部分成功任务中未完成的处理，返回 true |
| GET `/{id}/reviews` | 本任务已入库商品的待补号及待纠号记录，返回 draft、original、name、code。未提供原号时 original 为空 |
| POST `/{id}/reviews` | 另需 `product:update`。提交 `{draft,original,model}`。补号传 `original=null`，纠号传原始声明。锁定本任务的有效商品并复核待办、管理权限、同厂唯一性后建立正式映射，记录审计并保留业务编码。返回 true |
| GET `/{id}/supplements?draft=…&row=…` | 另需 `product:update`。查询已完成组目标的现有图片指纹，旧图片无指纹时使用图片 ID |
| POST `/{id}/supplements` | 另需 `product:update`。提交 `{draft,row,hash,role,inventory}`。inventory 须与上次查询完全一致，hash 必须属于原行。仅允许新增 style、scene、dimension 或 factory，返回图片 ID。拒绝重复、越权或覆盖主图 |
| GET `/{id}/supplement-images` | 另需 `product:read` 和 `product:update`。列出本人本批已入库、仍关联同厂且可维护的商品，每款一条 `{draft,target,name,code,models,imageId,hashes}`。target 为 RSPU 主键，models 取该厂当前正式型号，imageId 为当前主图 ID，无主图时为空，hashes 为现有有效图片的内容指纹 |
| POST `/{id}/supplement-images` | 另需 `product:update`。multipart 逐张提交，必填 `draft`、`target` 和 `role`（style、scene、detail、dimension、factory）。上传原图传 `file`（JPG、PNG、GIF 或 BMP，最多 10 MB、3200 万像素），或传 `pdfTask`、`page`（从 1 开始）、`asset`（该页内嵌图或预览页图 ID）。返回 `{imageId,duplicate}`，同款重复返回已有 ID，不改原用途 |
| GET 根路径 | 仅返回未删除的录入记录，含 revision（待配置为 0）、active（入库或图片任务执行中）、联合批次 collection、待配置标记 unmapped、任务 id、文件名、sheet（从 0 开始）、first_row（原表首条商品行）、工厂、总组数、成功数和剩余数 |
| DELETE `/{id}?revision=列表版本` | 删除本人有权访问的单条记录，成功返回 true。版本变更、入库执行中、图片排队或处理中拒绝删除。来源状态变为 `entry_deleted`，作废未提交的摘要，拒绝续办和编辑。保留正式商品、报价、图片、来源证据及执行账本。同批其他文件不随之删除 |
| POST `/drafts` | `{revision,settings,specifications,references?,book?,recognize?,vectorize?,reviewMode?}`。首次 revision 为 0，其后使用任务最新 revision。settings 沿用 ExcelAiMappingRequest，含 batchId、expectedRevision（Excel 预览版本）、defaultFactoryCode、映射、清洗修订和价格用途。禁止 updateIfExists。管理端新批次默认提交 recognize=true、vectorize=true、reviewMode=smart。关联、补读画册与恢复草稿均保留本批设置。直接调用接口时，省略的开关为 false，省略模式按人工复核处理。首次保存绑定整份文件，所有工作表共享工厂 |
| GET `/{id}` | 返回任务版本、价格列、表单、商品组及执行中的 active 凭据。商品组返回独立 UUID、原表行号、状态、提示、已写入的款式 ID 和尝试次数 |
| POST `/{id}/preview` | `{revision,ids}` 只允许本任务 ready 和 failed 组，不接受空集、重复、成功、阻断及排除项。返回 token、新建款数 products、复用数 references、行数 rows、工厂 factory 及本次新建的 Excel 行明细 details，凭据 20 分钟内有效。修改草稿或来源后需重新预检 |
| POST `/{id}/confirm` | `{token,requestId}` 均为 UUID。仅执行预检清单，每组独立事务。同步返回累计任务结果，断线后查任务，重试沿用原凭据和请求 ID。失败组修正后用新清单预检 |

**主图处理**　每款新商品在入库事务中按批次设置登记主图任务，提交成功后异步执行千问识别和向量存储。自动写入模式按权限补齐标签空项，保留已有值和人工修改。无可用主图、复用商品和已成功的重复提交均不会新建任务。进度见 `GET /{id}/analysis`。

**入库后批量补图**　管理端按用户确认的配对逐张提交。每次重新核实任务、成功组和目标商品的归属，允许同批共图，拒绝复用批次外已登记的图片。PDF 另需 ADMIN 或 EDITOR 角色及 `product:create` 权限。后端只从本人未过期的画册任务读取已解析页的原件，新增图片时校验画册和工作簿的工厂一致，首次使用时登记工厂归属。新图按整款追加，记录来源和审计，仅在无主图时将首张款式图设为主图，不改变已有绑定、报价或商品编码。单张失败可以独立重试。

画册整页预览及绘制面积达到页面 92% 的内嵌图须手动配对，不参与 AI 相似款搜索。同一张图出现多个厂号时，只有全部指向同一款且与主图判断无冲突才预选。提交时复查录入任务与工作表的绑定，工厂不一致返回业务码 409。

**跨表核对**　按独立商品、引用与套装两步确认。独立商品未完成时，建议显示依赖文件和来源行。前端刷新核对并明确勾选后，references 以原表行号为键，值为 `{row:0,quantity:1,supply,version}`。仅适用于未独立编辑的单行组。确认仅关联目标，不重复写入供应。套装用 specifications 的 components 明细，已有单件使用供应版本和数量，本组模块使用其行号。omitQuote 为 true 时按明细计价。预检和写入复查同厂、状态和版本。执行中账号权限版本改变会中止，重新授权后沿用原请求续办，完成组保持锁定。

**清洗值**　`settings.previewEdits` 中显式传入 `value=null` 表示清空该单元格。恢复原值时删除对应行号和表头的编辑项。确认采用金额底值时保留该项并传入原值。

**混合品类**　新建 `entry_draft` 默认选择 `MIXED`。预分类、品类版本和任务设置中的 `candidateCategoryCodes` 可省略或传空数组，也可传一个或多个启用品类作为偏好。服务端按优先项在前的顺序将完整启用品类集写入快照。行内品类和人工选择优先，管理端对空缺行依次按品类名、字典别名和家具常用名匹配。同一级有多个结果时，仅在优先项可唯一确定品类时预填。最终结果随 `rowCategorySelections` 传入。打开已保存任务时需手动应用补全。

**木色与色板**　原表合并范围内的品名、材质、色号可以跨过空白物理行，遇到表头或分区停止。多型号共用同一合并色板格时，限品名或品类可核对、色号无冲突且图片未跨界的区域，支持多图。默认按规格写入 `product_image_binding.role=detail`，不作为主图。原表色号保留在 `rspu_variant.plan_evidence[].swatchCode`，不新增颜色或材质字典项。逐图指定、排除和行覆盖沿用既有优先级。

**型号来源**　复合列中的“型号”“厂家型号”“产品型号”标签优先于空格或斜杠拆分，标签为空时不跨行取值。独立的“品名”或“产品名称”标签可提供商品名称。同批次的 `mapping` 至多一列包含 `externalCode`，允许与品名共用一列。自动映射优先采用唯一的产品型号，序号、编号、SAP 编码不默认用作厂号。映射冲突在保存和预检时拒绝。

**同款规格厂号**　统一 Excel 录入的清洗预览在 `groups[]` 增加可选的 `variantModelPrefix`。例如同一合并序号内的书桌 B400101 至 B400104 显示主型号 B4001。组的 `externalCode` 仍是代表行完整厂号，每行从 `rows[].rawValues` 读取自己的厂号和图片所在行。厂号、图片与报价按行核对，确认后完整厂号分别登记到 `supplier_product_ref` 和对应报价的 `factory_sku`。主型号只用于展示，不参与发号。

自动归组限同一区段、同一纵向合并的数字序号、同品名且有尺寸的独立单件。厂号须由相同的字母和数字主型号加两位不同的数字尾码构成，尺寸、材质或颜色码可区分规格。只共用商品图、品名或型号前缀时保留原分组。清洗时指定 `specifications[row].rowAction="independent"` 可单独拆出该行并保留厂号，撤销时移除该值。保存时只在原表已识别的规格组内复核归属，已执行的独立行保持原组。品类或款名冲突、修改后规格相同、单位换算后规格重合均需复核。

**异常尺寸**　成品按米换算后任一边达到 100 米时，录入任务要求核对尺寸原文。请核实后通过 `settings.previewEdits` 更正单元格，系统不会自动把 `m` 改写为 `mm`。

**报价选择**　`priceColumns[].role=review` 需要显式选用或排除。材质档位候选至少含 3 个非空样本且有效金额比例达到 80% 才建议核对。可人工指定的数字列返回 `manualOnly=true, role=none`，须在 `settings.priceColumnSelections` 以原表头声明 `factory` 才可采用，不能与普通字段重复映射。不能将未登记列、隐藏列、销售价、面价、未税价、附加费改作出厂价。未选报价列允许只建档。选定列全空时须补价或以 `specifications[row].omitQuote=true` 明确排除，按已指定模块合计的套装可无独立报价。

**核实金额**　新 Excel 预览的 `rows[].rawValues` 保留数值报价的有效精度。格式化导致差异时 `priceDisplays` 按表头列出原表显示文本。用 `settings.previewEdits` 提交物理行号、原始表头和确认值，原值照填代表确认，另填为人工修订。仍须通过正数和精度校验，未确认不能写入。按列核实会逐格提交，换列或编辑须保存并重新预检。

**预检明细**　`details[]` 来自勾选的草稿，按物理行返回 `row, model, variants, dimensions, parameters, amounts, revisions, imageSources`。`variants` 是这一行预计生成的规格数，含无尺寸规格。清单、预检与写入使用相同的规格依据，落库前复查实际生成数。报价按列以十进制字符串返回，复用和画册拆款不计入明细。按格统计不能直接代表去重或拆分后的供应条数。报价仅在当前操作者的录入核对界面展示。

**报价校验**　仅对本次选用的出厂价列检查公式和金额。单个空格不建报价。非空值须为单个正数，最多两位小数，允许规范千分位和人民币标记。新录入只采用含税出厂价。允许依赖完整且与缓存一致的受限算术公式。联合来源仅在同批具有唯一同名工作表、可核算引用及一致缓存时参与核算，不访问外部路径。条件、区间、多价、负数、未核公式和合计需先处理。执行时复查存量草稿。

**公式原值核实**　录入草稿的单格覆盖项 `PreviewEdit` 增加可选布尔值 `confirmedPrice`。仅当用户逐格核实待核算公式的原金额时，提交原值并设为 `true`。普通原值回填和批量确认显示差额不会通过公式核价，合计和非法金额仍需处理。

**尺寸单位**　`specifications[row].unit` 可填 mm、cm 或 m，使用与原文一致的单位。多列映射到尺寸时，按该行首个有值的尺寸列读取数值及其表头单位。写入变体 dimensions 时，整数和小数均按原始单位换算成整毫米，优先原文、人工选择、表头，状态和部件尺寸作为证据，保留来源原文。单位冲突或无法精确表示整毫米时拒绝该组并提示核对。

`specifications` 按 Excel 物理行号（从 1 开始）保存 structure、direction、unit、imageRole、shareWith 和 primary。共图目标必须是同款本次参与的规格行，场景图、尺寸图和细节图不能选作主图。商品详情返回 imageBindings，角色为 style、variant、module、bundle、scene、dimension、detail 或 factory。历史图片仍可从原字段读取。

**跳过行款图**　同款首个产品图片列的锚点行被跳过时，在保留行的 `specifications[row].pictures[contentHash]` 中明确选择。整款图用 `role=style`，指定规格用 `role=variant` 和非空 `targets`，不采用用 `role=variant, targets=[], primary=false`。目标限本款保留行。服务端从工作簿和图片列确定来源，不接受客户端另传来源。可用原有 `GET /api/v1/products/excel-ai-import/{batchId}/preview-images/{imageKey}` 放大查看本工作表已缓存的原图。按批次、工作表、物理行和内容指纹核验，采用时记录原锚点，跳过行的规格与价格不参与写入。

**工作簿预检**　XLSX 打开或枚举失败时不创建虚构的 Sheet1。超过 POI 条目限制时返回条目数、上限和媒体文件数。上传预检与提交分别检查图片提取状态，截断时返回步骤、选中工作表序号、已提取数量及原因。媒体文件数和图片引用次数可能不同。

**画册提示**　选页解析时，能定位名称、规格列的 W/D/H 表格按商品行返回 `hints`，色号和连续轴尺寸不作为厂号。明确的型号列可以使用同形编码。未识别厂号时 `model` 留空。图片索引 `image` 是原始 `images` 的零基下标，仅供定位。整页无可提取文字时可按页码选择并框图。旧画册草稿不自动重新生成候选。

**行归属**　预览行的 `rowHint` 为 note（默认排除，可恢复）、continuation（可能续行）或 accessory（可能附件）。后两者含 `previousRow`，仅对相邻行给出建议。可选 `specifications[row].rowAction` 取 restore（恢复说明行）、join（并入上一款）、independent（独立建档）。跳过沿用 `settings.skipRows`。提交前按编辑后的型号、实际区段和排除状态重新判断。并入不复制上一行报价。无型号独立建档需明确提交 `missingModel=true`，有原号待校正用 `pendingModel=true`。缺号标记写入规格来源证据，不创建占位厂号。

**历史冲突**　任务的 `conflicts[]` 按草稿返回 `draft, row, kind, state, target, code, name, restore`。`kind=model` 指本厂型号已有归属，`source` 指联合录入命中原件相同工作表及物理行。两类均可与画册待核对原因并存。无商品读取权或超出数据范围时仅返回 unavailable 状态及冲突来源，不提供目标信息。有权时 active 可打开商品详情，recycled 可在清单查看回收记录。恢复另需 `product:delete`，复用 `POST /api/v1/products/{rspuId}/restore`。恢复和画册确认都不解除历史防重。

**清洗字段**　预览行附 entryRole、suggestedName、suggestedStructure、suggestedFinish、colorOptions、inherited、formulaStatus。specifications 按行可选 name、finish、priceTier、sharedPrice（多个可售尺寸确认共价）、omitQuote（放弃本行价格）、pendingModel（独立建档，原厂号留待校正，整组需一致）。新建款使用倍率售价，不写手动零售价。

**规格与组合**　`specifications[row].kind` 为 single、module 或 bundle，未提供时使用 single。模块和整套需写明 structure。整套可选 `components: [{row, quantity}]`，按顺序引用本组本次提交的模块行，每行限一条有效供应。跨款套装改传 components 数组，每项含 row=0、quantity、supply 和 version，必须来自本厂已建档的有效单件，不可混用两种明细。重复组件通过数量 1–999 表达。前端和预检拒绝跨组、已排除、重复及非模块行，写库事务核对真实供应工厂、规格、状态及报价。整套独立报价优先，未报价时按明细保存预设，不合成新价格。商品详情的 `bundleParts` 按工厂权限过滤，返回 variantId、factoryCode、pricingMode、moduleVariantId 和 quantity。

**按图指定**　预览行图接口返回 contentHash。每款中，同一哈希只指定一次 `specifications[row].pictures[contentHash] = {role,targets,primary}`，targets 为本组本次参与的原表行号数组。单图设置覆盖行默认值。style 为款式图，其他用途的空目标只留在原件与草稿。尺寸图与场景图不作主图。变更图片后应重新核对，旧哈希未命中会回滚该款。按行展开多个变体时，各变体保留该行证据和适用图片。

### Excel 导入行记录

```
GET    /api/v1/products/excel-ai-import/{batchId}/rows
       # 查询某导入批次下所有行级记录（已实现）
       # Response: [ExcelImportRow...]
       # 说明：用于导入后逐行核对成功/失败/跳过状态、原始值、生成实体与失败原因
```

### 导出

```
POST   /api/v1/export/ppt
POST   /api/v1/export/excel
POST   /api/v1/export/batch-import
```

### 字典

```
GET    /api/v1/dicts
       # 字典类型汇总（字典管理中心左栏数据源，V23 新增）
       # Response: [{ dictType, count }]

GET    /api/v1/dicts/{dictType}?all=false
       # 查询指定类型的字典项（已实现）
       # dictType: style, scene, category, material, fabric, size, color,
       #           room_type, quote_confidence, review_status, factory_level, product_status 等
       # all=true 时返回含停用项的全部条目（字典管理中心使用）；默认仅启用项
       # Response: [{ dictCode, dictName, dictNameEn, parentCode, sortOrder, status, aliases, remark }]
       # remark: 备注说明；六维字典为视觉判别要点（AI prompt 锚点，V29 起透传）

POST   /api/v1/dicts
       # 创建新的字典项（V23 起允许扩展全部业务标签类字典：material/fabric/style/scene/
       # category/color/size/wood_type/six_dim_*/factory_level/factory_source_type/
       # equipment_type/process_type/material_grade/packaging_type/logistics_method；
       # 业务状态枚举不允许界面维护）
       # Request:  { dictType, dictCode, dictName, dictNameEn?, parentCode?, aliases?: string[], remark? }
       # 新建与编辑使用相同的别名清洗规则，去首尾空格、去空项并按输入顺序去重。
       # Response: { dictCode, dictName, dictNameEn, parentCode, sortOrder, status, aliases, remark }
       # 注意：
       # 1. 普通类型 dictCode 仅支持字母和数字（≤32），服务端自动归一化为大写；
       #    six_dim_* 类型遵循 V29 编码规范 {品类码}-{中文名}（如 SF-宽厚扶手，≤64），
       #    品类码前缀归一为大写、中文名部分保持原样。
       # 2. 同一类型下 dictCode 重复会返回 400 "字典项已存在"。
       # 3. 创建成功后自动清除 dicts 缓存，前端可立即看到新选项。
       # 4. parentCode 仅 six_dim_* 类型使用（所属品类码），可选，≤32 字符，
       #    省略时从编码前缀补齐，提供时必须与前缀一致。创建后不可修改。
       #    新增、改名、修改别名及重新启用时检查同品类同维度启用项的名称和别名冲突。
       # 5. remark 可选（≤255），六维字典存视觉判别要点（供 AI prompt 锚点与归一）。

PUT    /api/v1/dicts/{dictType}/by-code?dictCode=...         # 权限 dict:update
PATCH  /api/v1/dicts/{dictType}/by-code/status?dictCode=...  # 权限 dict:update
       # 字典管理页使用查询参数传完整编码，例如 FS-异形/其他。请求体及响应与下列兼容接口相同。

PUT    /api/v1/dicts/{dictType}/{dictCode}          # 权限 dict:update（V23 新增）
       # 编辑字典项：名称/英文名/别名/排序/备注（编码与类型不可改）
       # Request:  { dictName?, dictNameEn?, aliases?: string[], sortOrder?, remark? }
       #        （null 字段不修改；remark 传空串表示清空）
       # Response: 更新后的字典项

PATCH  /api/v1/dicts/{dictType}/{dictCode}/status   # 权限 dict:update（V23 新增）
       # 启停用字典项。停用后不再进入 AI 枚举注入与前端下拉，
       # 历史数据的名称解析（resolveNameByCode）不受影响
       # Request:  { status: "active" | "disabled" }

GET    /api/v1/dicts/six-dim-schema                 # 六维标签维度定义（V30 新增，登录可读）
       # Query: categoryCode: string (可选; 不传返回全部品类定义列表,
       #        传则返回该品类定义, 未知品类回退 GENERIC)
       # Response: { categoryCode, categoryName,
       #             dims: { "A": { label, description }, ..., "F": {...} } }
       #        或不传 categoryCode 时为上结构的数组
       # 说明: 前端六维展示/筛选/编辑的运行时数据源（sixDimLabels.ts 带缓存拉取），
       #       数据落 six_dim_schema 表，替代原前后端静态双写

PUT    /api/v1/dicts/six-dim-schema/{categoryCode}/{dimKey}   # 权限 dict:update（V30 新增）
       # 更新六维维度定义（字典管理中心"维度定义"维护入口）
       # Request:  { label: string (必填, ≤64), description: string (可选, ≤255) }
       # Response: 更新后的该品类六维定义（结构同 GET 单品类响应）
```

### 报价单

```
POST   /api/v1/quotes/generate
       # 根据选中的 RSKU 及数量列表生成报价单（已实现）
       # Request: { items: [{ rskuId, quantity }, ...], mode? }
       # mode 报价口径：cost=成本核价（内部，默认，出厂价 + 权限掩码）| sale=销售报价（对客户，
       #   单价优先取规格独立售价，缺省沿用商品主档销售价
       #   未定价 RSKU 整单 400 拦截"产品未定价"）；非法值 400
       # Response: {
       #   items: [QuoteItem...],           # QuoteItem 包含 quantity、subtotal、productName
       #   # （完整商品名称，rspu_master.product_name，可能为空；rspuName 仍为定位标签）
       #   summary: { totalPrice, itemCount, totalQuantity, factoryCount, maxLeadTimeDays },
       #   priceWarning?                    # 仅 sale：售价低于成本的产品名汇总（清库存提示）
       # }
       # sale 口径新增字段：items[].salePrice/belowCost；sale 为对客户口径，
       #   出厂价/成本/毛利一律不返回（items[].factoryPrice/costPrice/marginAmount
       #   与 summary.totalCost/totalMargin 恒为 null，与权限无关）；
       #   sale 口径 subtotal/totalPrice 为售价口径；
       #   items[].salePrice 自 2026-09-07 起双口径均返回（cost 口径同样填充，
       #   全角色可见，未定价为 null）——设计师报价单按售价查看；
       #   items[].primaryImageUrl 为产品主图（前端报价结果表图片列使用）

POST   /api/v1/quotes/export
       # 根据选中的 RSKU 及数量列表导出 Excel 报价单（已实现）
       # Request: { items: [{ rskuId, quantity }, ...], mode? }（口径同 generate）
       # Response: application/octet-stream，Content-Disposition: attachment;
       #   filename="quote_<timestamp>.xlsx"（sale 口径为 sales_quote_<timestamp>.xlsx）
       # 说明：工作簿包含两个 sheet："报价明细"（逐项报价，含数量/小计；sale 口径列名「销售价」
       #   且不含成本列与工厂信息列——工厂编码/名称不导出、工厂 SKU 以「型号」口径展示，cost 口径为「出厂价」）
       #   和"汇总"（报价口径、总价、项数、总数量、最大交期、价格变动提示；
       #   「涉及工厂数」仅 cost 口径输出，sale 口径不输出）
```

### 搭配方案

```
POST   /api/v1/schemes
       # 创建搭配方案（已实现）
       # Request: {
       #   schemeName (max 128 字符),
       #   roomType?,
       #   budgetLimit?,
       #   items: [{ rspuId, rskuId, quantity?, sortOrder?, spaceTag? }] (1..50 项)
       #   # spaceTag 可空空间覆盖标签（场景字典码；空=跟随产品场景推导，
       #   #   编辑保存时回传原值防覆盖丢失；添加产品「放入分区」/户型图搭配回填使用）
       # }
       # Response: SchemeResponse

GET    /api/v1/schemes
       # 分页查询搭配方案列表（已实现）
       # Query: isTemplate? (true 仅查模板), tag? (模板标签筛选),
       #        page? (默认 1), size? (默认 10，上限 100)
       # Response: PageResult<SchemeSummary> { total, page, size, rows }（行含 isTemplate / templateTags）
       # 价格口径（销售价口径改造，方式 A 响应层实时换算，无 DB 变更）：
       #   totalSalePrice = Σ标准售价×数量（PricingService.resolveSalePrice 三级链实时换算，
       #     全角色可见，未定价项跳过求和）；
       #   totalPrice = scheme.total_price 成本口径原值，仅平台员工（ADMIN/EDITOR）可见，
       #     其他角色为 null；前端展示应使用 totalSalePrice
       # 说明：模板选择弹窗等需要全量小列表的场景传 size=100

GET    /api/v1/schemes/{schemeId}
       # 查询搭配方案详情（已实现）
       # Response: SchemeResponse（含 projectId / isTemplate / templateTags / canvasLayout /
       #   totalSalePrice）
       # 价格口径：totalSalePrice（销售价合计，全角色可见，含方案全部明细的实时换算）；
       #   items[].salePrice 为标准售价（全角色可见，未定价为 null）——设计师端方案明细
       #   按售价查看；items[].factoryPrice/subtotal 成本口径仍按 canViewFactoryPrice 掩码；
       #   totalPrice（成本口径）仅平台员工可见，其他角色为 null
       # 说明：canvasLayout 为搭配画布布局（V41，{ "<schemeItemId>": { x, y, scale, z } }，
       #   无布局时为 null，前端首次进入按空间分区自动平铺）；
       #   items[].spaceTag 为生效的空间字典码（scheme_item.space_tag 覆盖优先，
       #   空则回退产品 rspu_scene 首场景码；无空间为 null）；items[].spaceTagName 为显示名
       #   （覆盖/推导码的场景字典名，码已从字典删除时原样返回码，无空间为 null）；
       #   items[].spaceTagOverridden 为是否人工覆盖（true=space_tag 非空，false=跟随产品推导）

PUT    /api/v1/schemes/{schemeId}
       # 更新搭配方案（已实现）
       # Request: {
       #   schemeName (max 128 字符),
       #   roomType?,
       #   projectId?（非空时校验项目归属并更新关联）,
       #   budgetLimit?,
       #   items: [{ rspuId, rskuId, quantity?, sortOrder?, spaceTag? }] (1..50 项)
       # }
       # Response: SchemeResponse
       # 说明：会物理删除旧子项并重新写入，保证幂等；spaceTag 语义同创建
       #   （前端编辑模式回传原覆盖码，防止删旧建新丢失空间覆盖）

DELETE /api/v1/schemes/{schemeId}
       # 删除搭配方案（已实现，软删除，级联软删方案明细；需 scheme:delete + 方案归属或 ADMIN）

GET    /api/v1/schemes/recycle-bin
       # 分页查询回收站中的方案（已实现，需 scheme:read；仅已软删除方案，按删除时间倒序）
       # Query: page? (默认 1), size? (默认 10，上限 100)
       # Response: PageResult<SchemeSummary>（行含 deletedAt；价格口径同活动列表）

DELETE /api/v1/schemes/{schemeId}/purge
       # 彻底删除回收站中的方案（已实现，物理删除不可恢复；需 scheme:delete + 方案归属或 ADMIN）
       # 前置约束：① 方案必须已软删除（未软删返回 400 提示先执行删除）；
       #   ② 被订单引用（design_order.scheme_id，含软删订单）返回 400
       #     "方案已生成订单，属于业务凭证，不能彻底删除"；
       #   ③ 项目内方案同样允许（project_id 仅逻辑关联，project 表无 FK 到 scheme）
       # 物理删除顺序（同事务）：先 scheme_item 全部明细（含软删）→ 再 scheme 行，记审计日志

POST   /api/v1/schemes/{schemeId}/quote
       # 根据搭配方案生成报价单（已实现）
       # Request: { mode? }（可空；mode=cost|sale 报价口径，同 /quotes/generate，默认成本核价）
       # Response: QuoteResponse
       # 说明：采用快照模式，scheme_item 保存创建/更新时的 factory_price。
       #      重新生成报价单时，报价单按 RSKU 最新价格计算；若与快照不一致，
       #      会在 response.priceChanges 中列出变动项：
       #      [{ rspuId, rspuName, rskuId, oldPrice, newPrice }]
       #      方案语境报价项附 spaceTag/spaceTagName（方案明细覆盖码优先，回退产品
       #      场景推导；独立报价构建器 /quotes/generate 不附，恒为 null），
       #      供前端按空间分组展示与导出「空间」列

PUT    /api/v1/schemes/{schemeId}/template
       # 设为/取消方案模板（已实现，需 scheme:update + 方案归属）
       # Request: { isTemplate, templateTags?: string[] }
       # Response: SchemeResponse
       # 说明：取消模板时自动清空 templateTags

PUT    /api/v1/schemes/{schemeId}/items/reorder
       # 方案明细拖拽排序（已实现，需 scheme:update + 方案归属）
       # Request: { itemIds: number[], spaceTags?: { [itemId]: string | null } }
       #   itemIds 为全部明细按新顺序排列的完整不重复列表，否则报错
       #   spaceTags（可选，空间画布跨区拖拽）：键出现时同事务更新 scheme_item.space_tag
       #     （非空码=覆盖空间分区；显式 null=清除覆盖恢复跟随产品推导），键不出现则不动该列
       #     （兼容纯排序调用）；覆盖码不强制校验字典存在（允许先拖入后建字典的兜底）
       # Response: SchemeResponse（items 按 sort_order 升序，含 spaceTag/spaceTagName 空间分区标签）
       # 说明：排序 + 空间覆盖在同一事务内提交，要么都成功要么整体回滚

PUT    /api/v1/schemes/{schemeId}/canvas-layout
       # 保存搭配画布布局（V41，需 scheme:update + 方案归属）
       # Request: { layout: { "<schemeItemId>": { x, y, scale, z } } }
       #   layout 键必须全部为该方案现存明细 ID，否则报错；空对象/null = 清空画布布局
       #   x/y 为 0~1 相对画布坐标（换屏幕不变形），scale 缩放（前端钳制 0.3~3），z 层级
       # Response: SchemeResponse（含 canvasLayout）
       # 说明：方案项被移除时自动从 canvas_layout 剔除对应 key（联动清理）；
       #   搭配画布前端页面 /schemes/{schemeId}/canvas 使用
       #   （白底画布拖拽摆位，首次进入按空间分区自动平铺）

POST   /api/v1/schemes/{schemeId}/copy-from-template
       # 套用模板创建新方案（已实现，需 scheme:create）
       # Request: { projectId, schemeName? }
       # Response: { scheme: SchemeResponse, priceChanges: [...], skippedRskuIds: [...] }
       # 说明：复制模板方案项，价格取 RSKU 当前最新价；与模板保存价的差异列入
       #      priceChanges；已失效 RSKU 跳过并列入 skippedRskuIds；模板自身不修改；
       #      方案项的空间覆盖标签（space_tag）随明细一并复制（模板价值=复用空间布局）

PUT    /api/v1/schemes/{schemeId}/share
       # 设置方案分享开关（V42，需 scheme:update + 方案归属或 ADMIN）
       # Request: { shareEnabled, expireDays? }（有效期 1-365 天，空=永久；关闭时清空过期时间）
       # Response: SchemeResponse（含 shareEnabled / shareExpireAt）
```

### 方案分享公开接口（免登录，V42）

```
GET    /api/v1/public/schemes/{schemeId}
       # 方案独立分享公开只读视图（校验 scheme.share_enabled + share_expire_at，
       #   过期时间为空=永久有效，失效返回 404）
       # Response: { schemeId, schemeName, shareExpireAt,
       #   items: [{ rspuId, productName, imageId, quantity, salePrice, spaceTagName, sortOrder }] }
       # 安全约束：严格白名单组装，只含产品名/主图 imageId/数量/标准售价/空间名/排序，
       #   不含工厂/成本/RSKU 等敏感字段（salePrice 标准售价为对客价格，可公开，未定价为 null）；
       #   spaceTagName = space_tag 覆盖优先，回退产品首场景推导，码已删回退码原文
```

### 设计项目

```
GET    /api/v1/projects
       # 分页查询项目列表（需 project:read；非 ADMIN 仅可见自己的项目）
       # Query: keyword?, scope? (all=全部，仅 ADMIN 生效；mine=仅自己的), page=1, size=10
       # Response: PageResult<ProjectResponse>
       #   { projectId, projectName, projectType, companyName, ownerId, status,
       #     remark, schemeCount, totalPrice, totalSalePrice, createdAt, updatedAt }
       # 价格口径（销售价口径改造，方式 A 响应层实时换算）：
       #   totalSalePrice = 项目下各方案售价合计之和（全角色可见）；
       #   totalPrice = Σscheme.total_price 成本口径，仅平台员工（ADMIN/EDITOR）可见，
       #     其他角色为 null；前端展示应使用 totalSalePrice

POST   /api/v1/projects
       # 创建设计项目（需 project:create）
       # 说明：companyName 留空时默认取当前登录用户的企业名称（sys_user.company_name）
       # Request: { projectName, projectType?, companyName?, remark? }
       # Response: ProjectResponse

GET    /api/v1/projects/{projectId}
       # 查询项目详情（需 project:read + 归属或 ADMIN）
       # Response: ProjectDetailResponse（含 schemes: [SchemeSummary...]）
       # 价格口径：项目级与内嵌方案卡 schemes[] 均为 totalSalePrice 全角色可见、
       #   totalPrice 成本口径仅平台员工可见（其他角色 null）

PUT    /api/v1/projects/{projectId}
       # 更新设计项目（需 project:update + 归属或 ADMIN）
       # Request: { projectName, projectType?, companyName?, remark? }
       # Response: ProjectResponse

PUT    /api/v1/projects/{projectId}/share
       # 设置项目画布分享开关（需 project:update + 归属或 ADMIN）
       # Request: { shareEnabled, expireDays? }（有效期 1-365 天，空=永久；关闭时清空过期时间）
       # Response: ProjectResponse（含 shareEnabled / shareExpireAt）

DELETE /api/v1/projects/{projectId}
       # 软删除设计项目（需 project:delete + 归属或 ADMIN）
       # 说明：项目下方案保留，project_id 置空
```

### 项目画布分享公开接口（免登录）

```
GET    /api/v1/public/projects/{projectId}
       # 项目分享公开只读视图（校验 share_enabled + share_expire_at，失效返回 404）
       # Response: { projectId, projectName, companyName, remark, shareExpireAt,
       #   schemes: [{ schemeId, schemeName, itemCount,
       #     items: [{ rspuId, productName, imageId, quantity, spaceTag }] }] }
       # 安全约束：只含空间分区/产品名/图片/数量，不含工厂/价格/RSKU 等敏感字段

GET    /api/v1/public/projects/{projectId}/schemes/{schemeId}
       # 项目分享页内指定方案的公开只读视图（V42）
       # 校验：项目分享有效（复用项目公开校验）且 scheme.project_id = projectId，否则 404
       # Response: SchemeShareResponse（同下方方案分享公开接口）
```

### 运营统计

```
GET    /api/v1/statistics/overview
       # 统计总览（需 scheme:read；非 ADMIN 仅统计自己的方案/项目）
       # Response: { schemeCount, totalAmount, projectCount, avgSchemeAmount, monthNewSchemes }

GET    /api/v1/statistics/trends
       # 按月趋势（需 scheme:read；缺失月份补零）
       # Query: months=6 (1~24)
       # Response: [{ month, schemeCount, totalAmount }]

GET    /api/v1/statistics/factories
       # 工厂维度方案金额 TOP20（需 scheme:read；按方案项出厂价×数量聚合）
       # Query: months=12 (1~24，默认 12；统计最近 N 个月的活跃方案)
       # Response: [{ factoryCode, factoryName, totalAmount, itemCount }]
```

### 设计订单

```
GET    /api/v1/orders
       # 分页查询订单列表（需 order:read；非 ADMIN 仅可见自己创建的订单）
       # Query: status? (PENDING/CONFIRMED/PRODUCING/COMPLETED/CANCELLED), page=1, size=10
       # Response: { total, page, rows: [OrderResponse...], statusCounts: { 状态: 数量 } }

POST   /api/v1/orders
       # 由方案生成订单（需 order:create + 方案归属或 ADMIN）
       # 说明：到手价 = 标准售价 × 折扣率（保留两位），生成后价格不可变
       #      标准售价优先取规格独立售价，缺省沿用商品主档销售价
       #      RSKU 未定价（两者皆空）整单 400 拦截；
       #      售价低于成本不拦截（清库存），响应 priceWarning 给出警告
       # Request: { schemeId, projectId?, receiverName?, receiverPhone?, receiverArea?,
       #            receiverAddress?, remark? }
       # Response: OrderDetailResponse

GET    /api/v1/orders/{orderId}
       # 查询订单详情（需 order:read + 归属或 ADMIN）
       # Response: OrderDetailResponse（含 items: [{ id, rspuId, rskuId, productName, model,
       #   imageId, quantity, originalPrice, finalPrice, listPrice, belowCost, factoryCode,
       #   subtotal, spaceTag, spaceTagName }], priceWarning?）
       # 说明：items[].productName 为商品名称快照——完整商品名称（rspu_master.product_name）
       #   优先，空则回退定位标签（positioning_label）；仅影响新订单，存量订单快照不变；
       #   items[].spaceTag/spaceTagName 为订单空间快照（由方案明细 space_tag 复制冻结，
       #   场景字典名展示，码已删回退码原文；存量订单为 null）

PUT    /api/v1/orders/{orderId}
       # 更新收件信息与备注（需 order:update + 归属；仅 PENDING 可改）
       # Request: { receiverName?, receiverPhone?, receiverArea?, receiverAddress?, remark? }

PUT    /api/v1/orders/{orderId}/items/{itemId}/price
       # 订单明细行级改价（需 order:update + 归属；仅 PENDING 可改）
       # Request: { adjustPrice? }（到手单价 [0, 99999999.99]；为空表示清除改价）
       # 说明：生效单价 = adjustPrice（非空优先）否则 finalPrice 快照；adjust_price 为 AES
       #      加密列；订单 final_total_price 按 Σ 生效单价 × 数量联动重算；记审计
       # Response: OrderDetailResponse（items 含 adjustPrice / effectivePrice / subtotal）

GET    /api/v1/orders/{orderId}/export
       # 导出订单明细 Excel 清单（需 order:read + 归属）
       # 说明：双 sheet「订单明细 + 汇总」；文件名 {orderNo}-订单明细.xlsx（RFC 5987）
       # Response: xlsx 文件流

POST   /api/v1/orders/{orderId}/contract
       # 上传订单合同文件（需 order:update + 归属；multipart/form-data，字段 file）
       # 说明：仅 doc/docx/pdf 且 ≤20MB；落 image_assets（image_type=contract）+
       #      design_order.contract_file_id 关联；重复上传覆盖旧关联

GET    /api/v1/orders/{orderId}/contract
       # 下载订单合同文件（需 order:read + 归属；专用端点，不走公开图片通道）
       # Response: 文件流，文件名 {orderNo}-合同.{ext}

DELETE /api/v1/orders/{orderId}/contract
       # 清除订单合同关联（需 order:delete + 归属；合同文件软删）

PUT    /api/v1/orders/{orderId}/status
       # 状态机迁移（需 order:update + 归属）
       # PENDING→CONFIRMED/CANCELLED，CONFIRMED→PRODUCING/CANCELLED，PRODUCING→COMPLETED
       # Request: { status }

POST   /api/v1/orders/{orderId}/invite
       # 生成客户邀请链接 token（需 order:update + 归属；重新生成后旧链接立即失效）
       # Response: { token, expireAt }（默认 7 天有效，库里只存 token 的 SHA-256 哈希）

GET    /api/v1/orders/contract-template
       # 下载采购合同 docx 模板（需 order:read）

GET    /api/v1/orders/statistics
       # 订单统计（需 order:read；排除 CANCELLED；非 ADMIN 仅统计自己创建的订单）
       # 说明：到手价为 AES 加密列，实体级解密后内存聚合；商品名/图取订单明细快照
       # Query: dim=product|factory|inviter（必填）, from?, to?（yyyy-MM-dd，含当日，可空）
       #       时间窗默认为最近 90 天，最大不得超过 365 天；结果按 totalAmount 降序取前 50 条
       # Response(dim=product):  [{ rspuId, productName, imageId, totalQuantity, totalAmount }]
       # Response(dim=factory):  [{ factoryCode, factoryName, orderCount, totalQuantity, totalAmount }]
       # Response(dim=inviter):  [{ inviterId, inviterUsername, inviterNickname,
       #   inviteSuccessCount, orderCount, totalAmount,
       #   invitees: [{ userId, username, nickname, orderCount, totalAmount }] }]
       # dim=inviter 说明：按 sys_user.invited_by 归因聚合「邀请成功人数（有订单的被邀请人
       #   去重）/订单数/支付金额」；非 ADMIN 仅统计「我邀请的人」产生的订单
       # 均按 totalAmount 降序
```

### 订单邀请公开接口（免登录）

```
GET    /api/v1/public/orders/invite/{token}
       # 查看邀请页订单视图（HMAC-SHA256 签名 + 过期 + 库存哈希三重校验）
       # Response: { orderNo, status, receiverArea, finalTotalPrice, itemCount,
       #   expectedLeadTime, expireAt, confirmed, confirmedAt,
       #   items: [{ productName, model, imageId, quantity, finalPrice, subtotal,
       #             spaceTag, spaceTagName }] }
       # 说明：spaceTag/spaceTagName 为订单空间快照（仅作分组展示，不含敏感信息；
       #   存量订单为 null，前端此时保持平铺展示）
       # 安全约束：绝不返回 originalPrice/factoryCode/rskuId 等敏感字段

POST   /api/v1/public/orders/invite/{token}/confirm
       # 客户确认订单（PENDING→CONFIRMED，一次性，确认后链接不可再次确认）
```

### 系统配置

```
GET    /api/v1/configs/{key}
       # 读取配置（price_rate 需 order:read）

PUT    /api/v1/configs/{key}
       # 更新配置（仅 ADMIN），如 price_rate 全局折扣率、pricing.markup.global 全局加价倍率
       # pricing.markup.global：标准售价 = 成本 × 倍率（缺省 2.5，必须 > 0；
       #   RSPU 已录入建议销售价 retail_price 时不走倍率；仅影响新订单/新报价）
```

### 商品列表按系数设置售价

平台管理员和编辑需持有 `product:update`。试算与保存接收相同的参数。

- `POST /api/v1/products/batch-sale-price/preview` 返回所选商品的试算结果。
- `PUT /api/v1/products/batch-sale-price` 按提交时的有效报价，在同一事务内更新可定价的商品及规格售价，提交后逐条记审计。
- 请求含 `rspuIds`（1–500 个商品 ID）、`multiplier`（正数，最多 6 位整数和 4 位小数）和 `overwriteExisting`（默认 `false`）。
- 主档以商品的最低有效人民币出厂价计算，规格以本规格最低有效人民币出厂价计算。金额乘系数后四舍五入至两位。明确未税的旧报价跳过，历史未标记报价沿用原金额。默认只补空值，同一次操作可保留已有商品售价同时补齐规格。
- 每个商品返回 `rspuId`、`rspuCode`、`productName`、`minFactoryPrice`、`currentSalePrice`、`newSalePrice`、`status` 和 `variants`。每个规格项含规格 ID、名称、金额和状态。状态为 `READY`、`UPDATED`、`EXISTING`、`UNCHANGED`、`NO_COST`、`INVALID_PRICE` 或 `UNAVAILABLE`。

### 报价定价与兼容接口

```
售价解析链（三级）：RSPU 建议销售价 retail_price（最高优先）
  → 成本 × 品类倍率（pricing_rule，按 RSPU category_code 命中）
  → 成本 × 全局倍率（sys_config pricing.markup.global，缺省 2.5，兜底）
  → 都空则未定价（订单/报价拦截）

GET    /api/v1/pricing/rules
       # 品类加价规则列表（需 product:read；关联 category_dict 返回品类名称）
       # Response: [{ ruleId, categoryCode, categoryName, markupMultiplier, remark,
       #              createdAt, updatedAt }]

PUT    /api/v1/pricing/rules/{categoryCode}
       # 按品类编码 upsert 加价规则（需 pricing:update，仅 ADMIN 持有；记审计日志）
       # Request: { markupMultiplier (必填，>0), remark? }

DELETE /api/v1/pricing/rules/{categoryCode}
       # 按品类编码删除加价规则（需 pricing:update；不存在 404；记审计日志）

GET    /api/v1/pricing/preview
       # 定价试算清单（需 product:read；基准为"在售且成本最低的 RSKU"，与产品列表
       #   "最低出厂价"口径一致；批量查询无 N+1）
       # Query: categoryCode?, source? (MANUAL/CATEGORY_RULE/GLOBAL/NONE，非法 400),
       #        keyword?（匹配商品名称/定位标签/业务编码）, page=1, size=20（上限 200）
       # Response: PageResult<{ rspuId, rspuCode, productName, categoryCode, categoryName,
       #   costPrice?（仅有 factory_price 权限返回）, salePrice, priceSource,
       #   appliedMultiplier?（自动计价时返回）, marginRate?（(售价−成本)/售价 四位小数，
       #   仅有权限时返回）, belowCost }>

GET    /api/v1/pricing/preview/summary
       # 定价试算总览计数（需 product:read）
       # Response: { manual, categoryRule, global, unpriced, belowCost, total }
```

### 视觉/语义检索

```
POST   /api/v1/retrieval/similar
       # 以图搜图 / 以文搜图（已实现）
       # Request: multipart/form-data
       #   image: File (可选，与 text 二选一)
       #   text: string (可选，与 image 二选一)
       #   categoryCode: string (可选，按类别过滤)
       #   positioningLabel: string (可选，按风格/定位过滤)
       #   topK: number (可选，默认 20)
       # Response: [{ rspuId, categoryCode, positioningLabel, mainImageUrl, vectorScore, finalScore, matchReasons }]
       # 说明：三层检索：① DashScope 多模态 embedding 生成查询向量；
       #      ② pgvector 向量召回（product_image_embedding，JOIN image_assets 过滤软删）；③ 按 RSPU 聚合 + 规则重排。
```

### Office 商品目录语义检索

Office 商品库使用商品读取账号访问 `POST /api/v1/products/catalog-search/queries` 和 `POST /api/v1/products/catalog-search/rank`。前者用 multipart 提交 `scope` 与 `description` 或 `image`，返回 `searchId` 和 `keywordOnly`。后者接受 `{scope, searchId, candidateIds}`，每批最多 500 个款式，返回 `{rspuId, lexicalRank, distance}` 列表。RSDP 逐次核验当前账号的商品可见性。查询 ID 绑定账号与调用方会话范围，有效期 30 分钟。

### 管理后台

```
POST   /api/v1/admin/vectors/backfill
       # 处理一批缺少当前有效向量的正式商品图
       # Query: batchSize（默认 100，最大 1000）
       # Response: { successCount, failedCount }

POST   /api/v1/admin/vectors/rebuild
       # 异步遍历缺少当前有效向量的正式商品图。Query: batchSize（默认 500，最大 1000）
       # 返回 taskId。通过 GET /api/v1/tasks/{taskId} 读取 totalSuccess、totalFailed 和终态。
       # 已有正确图片版本与编码配置的向量跳过。单图失败时继续，结束状态为 partial_success。

GET    /api/v1/admin/vectors/coverage
       # 只读统计在售商品，按当前图片版本和编码配置统计覆盖。
       # Response: { activeProductCount, productsWithImages, productsWithCurrentVectors,
       #             eligibleImageCount, currentVectorCount }

GET    /api/v1/admin/async/metrics
       # 异步任务线程池运行时指标（已实现）
       # Response: { corePoolSize, maxPoolSize, queueCapacity, activeCount, queueSize,
       #             completedTaskCount, taskCount, rejectedPolicy }
       # 说明：用于监控 AI 识别等后台任务的线程池状态；rejectedPolicy 取值见
       #      rsdp.async.rejected-policy 配置（abort / discard / discard-oldest / caller-runs）。
```

正式商品图库的向量回填包含在售和下架商品。未删除图片关联正式主档且存储路径非空即可参加回填。AI 识别状态独立。部署时可通过 `RSDP_CATALOG_VECTOR_SYNC_ENABLED=true` 开启后台补齐，默认关闭。`RSDP_CATALOG_VECTOR_SYNC_INTERVAL_MS` 默认 60000，`RSDP_CATALOG_VECTOR_SYNC_BATCH_SIZE` 默认 10。多实例部署只需在一个实例开启后台补齐。全量重建期间可暂停后台补齐以避免重复编码调用。

### 风格数据库（规划中）

```
POST   /api/v1/style-knowledge/import
       # 批量导入风格案例、元素、搭配公式
       # Request: multipart/form-data
       #   file: JSON 或 Excel（格式见 docs/03-guides/04-风格数据库导入数据格式.md）
       # Response: { imported_cases: 12, imported_formulas: 3, errors: [...] }

GET    /api/v1/style-knowledge/cases
       # 案例列表（支持 style_code、is_success、room_type 筛选）
       # Response: { total, page, rows: [StyleCaseSummary...] }

GET    /api/v1/style-knowledge/cases/{caseId}
       # 案例详情（含元素列表）

POST   /api/v1/style-knowledge/formulas
       # 新增/更新搭配公式

GET    /api/v1/style-knowledge/formulas
       # 公式列表

GET    /api/v1/style-knowledge/formulas/{formulaId}
       # 公式详情

POST   /api/v1/style-knowledge/match/{rspuId}
       # 手动触发某个 RSPU 的风格匹配计算
       # Response: { style_code, overall_score, confidence, element_match, formula_scores }

POST   /api/v1/style-knowledge/feedback
       # 提交推荐反馈，用于优化公式
       # Request: { rspu_id, recommended_rspu_id, formula_id, feedback, reason }
```

### 用户管理（仅 ADMIN）

```
GET    /api/v1/admin/users
       # 用户列表（分页+关键字搜索）
       # Query: page, size, keyword（搜 username/nickname/company_name/group_name）
       # Response: { total, page, size, rows: [UserAdminResponse...] }
       # UserAdminResponse: { userId, username, nickname, companyName?, groupName?,
       #                      roleCode, roleName, status, viewFullCatalog,
       #                      factoryCodes: string[], lastLoginAt, createdAt, updatedAt }

POST   /api/v1/admin/users
       # 创建用户
       # Request: { username, nickname?, companyName?, groupName?, password, roleCode,
       #            factoryCodes?: string[], viewFullCatalog? }
       # FACTORY_ADMIN 必须提供至少一个有效的 factoryCode，companyName 用于资料显示。
       # Response: UserAdminResponse

PUT    /api/v1/admin/users/{userId}
       # 账号资料字段缺省/null 时不覆盖原值。
       # 新授予 FACTORY_ADMIN 时须提供工厂关联。保留该角色时，省略 factoryCodes 沿用原绑定。
       # 提供 factoryCodes 时按新列表重置，FACTORY_ADMIN 至少保留一个工厂。
       # Request: { nickname?, companyName?, groupName?, roleCode, factoryCodes?: string[],
       #            viewFullCatalog? }
       # Response: UserAdminResponse

PUT    /api/v1/admin/users/{userId}/reset-password
       # 重置密码
       # Request: { newPassword }
       # Response: void

PUT    /api/v1/admin/users/{userId}/status
       # 启用/禁用用户
       # Query: status (active|disabled)
       # Response: void
```

### 用户中心-企业团队（登录用户自服务）

> 所有端点仅需登录；写操作由 Service 层按「企业管理员（owner）或平台 ADMIN」校验。
> 企业 ≠ 角色：`sys_user.company_id` 非空即企业账号。

```
PUT    /api/v1/member/certified-designer
       # 认证设计师（当前用户一键升级）
       # Response: void
       # 说明：挂 certified_designer 标记；USER 角色补 DESIGNER 角色并
       #      递增 token_version（需重新登录）；已是 DESIGNER/ADMIN/EDITOR 只挂标记

GET    /api/v1/member/company
       # 查询当前用户的企业（无企业时 data 为 null）
       # Response: { companyId, companyName, logoImageId?, priceRatio, ownerId,
       #            ownerNickname, status, memberCount, createdAt, updatedAt }

POST   /api/v1/member/company
       # 创建企业（当前用户成为管理员；已归属企业则拒绝）
       # Request: { companyName, logoImageId?, priceRatio? }（priceRatio ∈ [0,1]，默认 1）

PUT    /api/v1/member/company
       # 更新企业（名称/Logo/折扣率，仅管理员/ADMIN）
       # Request: { companyName?, logoImageId?, priceRatio? }

PUT    /api/v1/member/company/owner
       # 变更企业管理员（新管理员必须是本企业成员）
       # Request: { newOwnerId }

DELETE /api/v1/member/company
       # 软删除企业（成员归属清空，分组级联软删）

GET    /api/v1/member/groups
       # 企业分组列表（含成员数）
       # Response: [{ groupId, companyId, groupName, enabled, memberCount, createdAt }]

POST   /api/v1/member/groups
       # 创建分组（同企业重名拒绝）
       # Request: { groupName, enabled? }

PUT    /api/v1/member/groups/{groupId}
       # 更新分组（改名/启停）
       # Request: { groupName?, enabled? }

DELETE /api/v1/member/groups/{groupId}
       # 软删除分组（成员 group_id 置空）

GET    /api/v1/member/members
       # 企业成员列表（企业成员均可查看）
       # Query: groupId?（按分组过滤）
       # Response: [{ userId, username, nickname, groupId?, groupName?, status,
       #             roleCode?, certifiedDesigner, owner, createdAt }]

GET    /api/v1/member/members/search
       # 搜索可邀请用户（仅管理员/ADMIN；按用户名/昵称，仅未归属企业的启用账号，上限 20）
       # Query: keyword
       # Response: [{ userId, username, nickname, status }]

POST   /api/v1/member/members
       # 邀请用户加入企业
       # Request: { userId, groupId? }

DELETE /api/v1/member/members/{userId}
       # 移出成员（企业管理员需先变更管理员才能被移出）

PUT    /api/v1/member/members/{userId}/group
       # 调整成员分组（groupId 为空表示移出分组）
       # Request: { groupId? }

GET    /api/v1/member/invites
       # 我的邀请记录（邀请裂变）
       # Response: [{ id, inviteeId, inviteeUsername, inviteeNickname, createdAt }]
```

**订单计价折扣率优先级**：当前用户归属企业时使用企业 `price_ratio`，否则回退全局
`order.price_rate`；自价格体系 P1 起折扣率语义为"乘标准售价"（客户折扣，0.9 = 九折），
不再乘出厂价（详见「设计订单」与「系统配置」）。

### 系统

```
GET    /api/v1/enums
       # 前端下拉选项数据

GET    /api/v1/health
       # 健康检查（检查 PostgreSQL（含 pgvector）+ AI + Redis 连通性）
```

### 工厂产品能力档案

```
GET    /api/v1/factories/{factoryCode}/capabilities
       # 查询指定工厂的能力档案列表（需 capability:read）
       # Response: [FactoryProductCapabilityResponse...]

GET    /api/v1/factories/{factoryCode}/capabilities/{id}
       # 查询单条能力档案（需 capability:read）
       # Response: FactoryProductCapabilityResponse

POST   /api/v1/factories/{factoryCode}/capabilities
       # 手工创建能力档案（需 capability:create）
       # Request: { categoryCode, styleCode?, materialCode? }
       # Response: FactoryProductCapabilityResponse

PUT    /api/v1/factories/{factoryCode}/capabilities/{id}
       # 更新能力档案（需 capability:update）
       # Request: { categoryCode, styleCode?, materialCode? }
       # Response: FactoryProductCapabilityResponse

DELETE /api/v1/factories/{factoryCode}/capabilities/{id}
       # 删除能力档案（需 capability:delete）
       # Response: void

POST   /api/v1/factories/{factoryCode}/capabilities/sync
       # 根据当前有效 RSKU 重新同步能力档案（需 capability:create）
       # Response: [FactoryProductCapabilityResponse...]
```

### 产品集

```
GET    /api/v1/collections
       # 查询产品集列表（需 collection:read）
       # 归属隔离（V9）：平台运营（ADMIN/EDITOR）可见全部，其他登录用户仅见自己创建的集合
       # Query: status? (ACTIVE|INACTIVE)
       # Response: [ProductCollectionResponse...]（含 isPublished）

GET    /api/v1/collections/{collectionId}
       # 查询产品集详情（需 collection:read；非归属人/非平台运营 404，不泄露存在性）
       # Response: ProductCollectionResponse（含 items）

POST   /api/v1/collections
       # 创建产品集（需 collection:create；isPublished 恒为 false，发布走更新接口）
       # Request: { collectionCode?, name, description?, categoryCodes?: string[],
       #            styleCodes?: string[], targetSegments?: string[],
       #            isFeatured?: boolean, sortOrder?: int, rspuIds?: string[] }
       # Response: ProductCollectionResponse

PUT    /api/v1/collections/{collectionId}
       # 更新产品集（需 collection:update；非归属人/非平台运营 404）
       # Request: 同创建，字段可选；rspuIds 存在时覆盖原有项；
       #          isPublished?: boolean 发布/下架到官网——仅平台运营可改，其他角色传值 400
       # Response: ProductCollectionResponse

DELETE /api/v1/collections/{collectionId}
       # 删除产品集（需 collection:delete；非归属人/非平台运营 404）
       # Response: void
```

### 收藏夹（V14 两级模型：文件夹 + 收藏条目）

```
GET    /api/v1/favorites
       # 查询当前用户的收藏列表（需登录，数据按用户隔离）
       # Query: folderId? 按文件夹筛选；unfiled?=true 仅未归档
       # Response: [FavoriteResponse...]
       #   { favoriteId, rspuId, groupName?, folderId?, productName?, primaryImageUrl?, createdAt }

POST   /api/v1/favorites
       # 收藏产品（需登录；产品不存在 404，重复收藏报错）
       # Request: { rspuId, folderId? (优先), groupName? (max 64) }
       # 说明：指定 folderId 时校验文件夹归属当前用户，并同步 group_name 轻量文本
       # Response: FavoriteResponse

DELETE /api/v1/favorites/{rspuId}
       # 取消收藏（需登录；未收藏返回 404）
       # Response: void

PUT    /api/v1/favorites/{rspuId}/folder
       # 移动收藏条目到文件夹（folderId 为空表示未归档）
       # Request: { folderId? }
       # Response: FavoriteResponse

GET    /api/v1/favorites/check
       # 批量检查收藏状态（需登录）
       # Query: rspuIds（可重复传参）
       # Response: string[]（其中已收藏的 rspuId 列表）

GET    /api/v1/favorites/folders
       # 我的收藏夹文件夹列表（含收藏数）
       # Response: [{ folderId, folderName, sortOrder, favoriteCount, createdAt }]

POST   /api/v1/favorites/folders
       # 创建文件夹（同用户重名拒绝）
       # Request: { folderName (max 64) }

PUT    /api/v1/favorites/folders/{folderId}
       # 重命名文件夹（同步收藏条目 group_name 轻量文本）
       # Request: { folderName }

DELETE /api/v1/favorites/folders/{folderId}
       # 软删除文件夹（夹内收藏变为未归档）
       # Response: void

GET    /api/v1/favorites/export
       # 导出收藏夹 Excel（明细 + 按文件夹汇总双 sheet）
       # Query: folderId? 按文件夹导出；isSup?=true 显示供应商（工厂/出厂价）
       # 说明：isSup=true 需 factory:read 权限（保护货源，默认仅产品维度）；
       #      文件名按文件夹名或「我的收藏夹」，Content-Disposition RFC 5987 编码
       # Response: xlsx 文件流
```

### 模板标签（受控字典）

```
GET    /api/v1/template-tags/simple-list
       # 启用的模板标签（登录即可读；模板库页/设模板选择器）
       # Response: [{ tagId, tagName, sortOrder, enabled, createdAt }]

GET    /api/v1/template-tags
       # 全部模板标签（含停用，限 ADMIN/EDITOR）

POST   /api/v1/template-tags
       # 创建标签（名称全局唯一，限 ADMIN/EDITOR）
       # Request: { tagName (max 64), sortOrder?, enabled? }

PUT    /api/v1/template-tags/{tagId}
       # 更新标签（重命名/排序/启停；重命名同步替换存量模板方案中的标签名）
       # Request: { tagName, sortOrder?, enabled? }

DELETE /api/v1/template-tags/{tagId}
       # 删除标签（仍被模板使用时拒绝并报使用数）
       # Response: void
```

> 设模板联动：`PUT /api/v1/schemes/{id}/template` 设为模板时校验标签必须存在于
> 受控标签字典；`scheme.template_tags` 仍以名称 JSON 存储（标签以名称为业务键）。

### 官网 CMS（管理端限 ADMIN/EDITOR）

```
POST   /api/v1/platform/images
       # 上传 CMS 图片素材（multipart/form-data，字段 file；≤10MB，jpg/png/webp/gif/bmp）
       # 说明：落 image_assets（image_type=cms，不关联 RSPU），经 StorageService 存储
       # Response: { imageId, url }

GET/POST/PUT/DELETE  /api/v1/platform/banners[/{bannerId}]
       # 首页轮播 Banner CRUD
       # Request: { position?, title?, imageId (必填), linkType? (none/rspu/url),
       #            linkValue?, sortOrder?, status? (active/inactive) }
       # Response: [{ bannerId, position, title, imageId, linkType, linkValue,
       #             sortOrder, status, createdAt, updatedAt }]

GET/POST/PUT/DELETE  /api/v1/platform/cases[/{caseId}]
       # 落地案例 CRUD
       # Request: { title (必填), coverImageId?, content? (富文本 HTML), sortOrder?, status? }

GET/POST/PUT/DELETE  /api/v1/platform/contents[/{contentId}]
       # 内容配置 CRUD（code 唯一，创建后不可修改）
       # Request: { code (小写字母/数字/下划线), title?, contentType? (image/rich_text/embed),
       #            content?, status? }
       # 说明：contentType=image 时 content 存 imageId；rich_text/embed 存 HTML/嵌入代码

GET/POST/PUT/DELETE  /api/v1/platform/custom-dicts[/{dictId}]
       # 自定义字典 CRUD（dict_type + dict_name 唯一）
       # Request: { dictName (必填), dictType (必填), status? }

GET/POST/PUT/DELETE  /api/v1/platform/customizeds[/{customizedId}]
       # 产品定制卡片 CRUD
       # Request: { title (必填), coverImageId?, description?, linkValue?, sortOrder?, status? }

GET    /api/v1/platform/scene-covers
       # 空间场景封面列表（V35；全部 dict_type=scene 字典项，含未手配）
       # Response: [{ code, name, imageId, imageUrl }]（imageUrl=/api/v1/images/{imageId} 或 null）

PUT    /api/v1/platform/scene-covers/{code}
       # 手配/清除空间场景封面（V35；校验字典存在且 dict_type=scene，
       # imageId 非空时校验图片存在；传 null 清除手配；记审计日志并清空字典缓存）
       # Request: { imageId }（null=清除，公开端回退"最新在售产品主图"兜底）
       # Response: { code, name, imageId, imageUrl }
```

### 官网公开读取（免登录，/api/v1/public/**）

```
GET    /api/v1/public/home
       # 首页聚合：启用 Banner（home_top，排序）+ 落地案例（≤12）+ 产品定制（≤10）
       # Response: { banners: [{ bannerId, title, imageUrl, linkType, linkValue }],
       #            cases: [{ caseId, title, coverImageUrl, content }],
       #            customizeds: [{ customizedId, title, coverImageUrl, description, linkValue }] }

GET    /api/v1/public/content/{code}
       # 按编码读取内容配置（仅 active；服务协议 platform_user_agreement /
       # 客服咨询 platform_consulting_service 等；不存在或停用 404）
       # Response: { contentId, code, title, contentType, content, status, ... }

GET    /api/v1/public/products
       # 公开商品分页列表（仅 status=active；红线：绝不包含 RSKU 工厂报价字段）
       # Query: page=1&size=12（上限 50）&category=SF&seatCount=3&color=米白&material=布艺
       #        &priceMin=1000&priceMax=5000&sort=newest|price_asc|price_desc
       #        &keyword=云朵&style=MC&scene=LIVING&semantic=true&imageSearchId=<参考图搜索 ID>
       #        seatCount 匹配变体 dimensions JSONB 的 seat_count/seatCount 键；
       #        价格区间为零售参考价 retail_price（不加密），非工厂报价；
       #        keyword 最多 300 字符，默认仅模糊商品名称。semantic=true 时名称优先、向量补充；
       #        imageSearchId 有值时按参考图排序并叠加目录筛选（如指定价格则在结果内按价格排序）；
       #        style 走 rspu_style 关联表 EXISTS，scene 走 rspu_scene 关联表 EXISTS，
       #        三者均可空、可叠加，不影响现有参数行为
       # Response: PageResult<{ rspuId, rspuCode, productName, categoryCode, categoryPath,
       #            positioningLabel, colorPrimaryName, materialTags[], retailPrice,
       #            primaryImageUrl, variantCount, createdAt }>

POST   /api/v1/public/products/image-search
       # 公开参考图搜索。multipart/form-data，字段 image（图片，最大 10 MB）
       # Response data: string，传入公开列表的 imageSearchId，可用于继续分页和筛选
       # 仅召回在售款式。ID 最长保留 30 分钟。官网语义关键词查询和参考图上传各自按 IP 限流

GET    /api/v1/public/products/{rspuId}
       # 公开商品详情（仅 status=active，下架/不存在返回 code=404「商品不存在或已下架」）
       # 红线同列表：只含展示字段与零售参考价，绝不含出厂价/工厂/RSKU 字段
       # Response: { rspuId, rspuCode, productName, categoryCode, categoryPath, positioningLabel,
       #            colorPrimaryName, colorSecondary, materialTags[], fabricTags[], description,
       #            retailPrice, referencePriceBand, productLevel, warrantyYears,
       #            sixDimTags{}, keySpecs{}, createdAt,
       #            images: [{ imageId, url, primary, variantId? }]（主图在前）,
       #            variants: [{ variantId, displayName, variantCode, sizeCode, sizeText,
       #                         dimensions{}, colorCode, colorText, materialCode, materialText,
       #                         retailPrice }] }
       # 每个规格返回独立销售价。规格缺价时沿用主档销售价，两者均缺省时无可显示的价格。

GET    /api/v1/public/scenes
       # 空间入口列表：启用场景字典 + 每个空间一张代表图（可空）
       # 封面图手配优先（category_dict.image_id，V35），无手配时回退"该场景下最新在售产品主图"
       # Response: [{ sceneCode, sceneName, sceneNameEn, imageUrl }]

GET    /api/v1/public/categories
       # 类目两级树：category_dict 按 parent_code 组装（当前种子为单层，roots 即全部类目）
       # Response: [{ dictCode, dictName, dictNameEn, sortOrder, children: [...] }]

GET    /api/v1/public/collections
       # 已发布产品集列表（V9；仅 is_published=true，按推荐/排序号/创建时间倒序）
       # Response: [{ collectionId, name, description, categoryCodes[], styleCodes[],
       #            targetSegments[], coverImageUrl（首个在售产品主图，可空）, itemCount（在售产品数） }]

GET    /api/v1/public/collections/{collectionId}
       # 已发布产品集详情（未发布/不存在返回 code=404「产品集不存在或未发布」）
       # 产品项仅 status=active 在售产品，字段口径同 /public/products 列表项；
       # 红线：绝不含出厂价/工厂/RSKU 字段
       # Response: { 同上列表项字段, items: [PublicProductItemResponse...] }

POST   /api/v1/public/leads
       # 留资提交（V34 platform_lead；source 限 ai_match/site_form/design_booking，
       # 非法来源 400；初始状态 pending；审计操作人记 anonymous）
       # ⚠️ 限流：IP 维度 5 次/60s（PublicRateLimitFilter，超限 429「请求过于频繁」）
       # Request: { name*, phone*, source*, intent?, budget?, designerId? }
       #          designerId（V9）：设计师分享链接带入的归属设计师 user_id，
       #          非空时须为存在的启用 DESIGNER 角色用户，非法值忽略置 null（不阻断留资）
       # Response: { leadId, status }

POST   /api/v1/public/ai-match/analyze
       # ⚠️ 限流：IP 维度 10 次/60s（ai-match 写端点，PublicRateLimitFilter，超限 429；
       # 配置 rsdp.rate-limit.*：enabled/ai-match-permits/leads-permits/window-seconds，
       # 可用 RSDP_RATE_LIMIT_* 环境变量覆盖；单实例内存计数，多实例部署需换共享计数）
       # AI 户型图分析（multipart；file 为 jpg/png 图片或 PDF（P2）≤10MB，走
       # ImageUploadValidator.validateImageOrPdf（PDF 感知重载，其他上传入口不接受 PDF 不变）；
       # hint 可选用户补充说明）。PDF 仅渲染第 1 页为 PNG（PdfRenderer.renderFirstPageAsPng，
       # DPI 走 rsdp.floor-plan.pdf-render-dpi 默认 200）后进入既有识别管线，落库存渲染后
       # PNG（format=png），PDF 原文件不留存；PDF 非法/加密/空页返回 400 中文可读提示。
       # AI 识别空间 + 尺寸标注解析（mm/米两种写法，
       # 解析成功 confidence=high 并给出 widthMm/depthMm/areaM2，否则 low）。
       # P1 起落库（v3.0 §4.6 策略 B）：写 image_assets（image_type=floor_plan）
       # + floor_plan_analysis（source=public、created_by=null、status=awaiting_confirm、
       # raw_result 留档）+ floor_plan_room；落库失败记 warn 降级为不落库（analysisId=null），
       # 不阻断公开接口。户型原图不开放匿名直读；官网当前页使用本地 ObjectURL 回显。
       # Form: file*, hint?
       # Response: { analysisId, rooms: [{ roomType, roomName, widthMm, depthMm, areaM2,
       #            dimensionText, confidence, x, y, w, h }], scaleSuggestion }
       # （x/y/w/h 为空间位置框，相对原图归一化坐标 [0,1]，未识别出位置为 null；
       #  前端叠加展示与识别精度评测使用）
       # scaleSuggestion（二期自动标定建议，双端统一结构，前端契约字段名不可改）：
       #   { status: "auto"|"candidates"|null,
       #     mmPerPx: 3.42,        // status=auto 时给（簇中位数）
       #     basisLabel: "客厅",   // status=auto 时给（簇内首个房间）
       #     candidates: [{ label, mmPerPx, dimensionText, agreed }],  // status=candidates 时给
       #     outliers: [{ label, mmPerPx, dimensionText }] }  // status=auto 时给（可空数组）
       # agreed：该候选与任何其他候选的相对偏差 ≤5% 即为 true（更可信），仅 candidates 分支给；
       # outliers：status=auto 时被最大一致簇剔除的离群估计（按 mmPerPx 升序，无离群为空数组；
       #  status=candidates/null 时为 null），前端据此提示「另有 N 个标注不一致已忽略」。
       # 规则：OCR 尺寸可解析且有 bbox 的房间反推 mm/px（宽深两估计），存在 ≥2 个
       # 相互偏差 ≤5% 的簇 → auto（最大一致簇中位数，簇外估计剔除为离群；两簇规模
       # 并列时取簇中位数更接近全集中位数者）；各估计互不一致（最大最小偏差 >8%）但
       # 可解析房间 ≥2 → candidates；否则 status=null。官网同步链路精修默认关闭
       # （rsdp.floor-plan.refine-public-enabled=false 保响应速度，评分实测时临时开）

POST   /api/v1/public/ai-match/cad/analyze
       # 官网游客 CAD 异步识别（multipart）：cad* 为 dwg/dxf ≤20MB，image? 为可选
       # JPG/PNG 参考图 ≤10MB，sourceName? ≤128 字；复用既有 CAD 解析、规范预览、
       # CAD + 视觉语义融合管线，analysis 写 source=public、created_by=null、project_id=null。
       # Response: { analysisId, taskId, accessToken }
       # accessToken 为绑定 analysisId 与固定 public-floor-plan 用途的签名凭证，默认 24 小时
       # 有效（rsdp.floor-plan.public-token-hours，可配置），只用于本次匿名任务状态和关联图片读取。
       # ⚠️ POST 计入 AI 限流；游客失败重试重新提交原 CAD，不开放匿名 retry 接口。

POST   /api/v1/public/ai-match/cad/{analysisId}/furniture/enrich?accessToken=
       # 按需触发家具视觉语义回填（官网游客"AI 识别家具名称"按钮，幂等，仅 UNKNOWN/OTHER+AUTO 候选）；
       # 当前仅处理归属客厅/餐厅/厨房的 VALID 非重复家具；未归属与其他房间跳过，同视觉组不跨范围回填。
       # isolation 视图在 CAD 解析时已持久化对象存储（floor-plan-isolation/{analysisId}/{vg}.png），
       # 本端点从存储读图逐组调 qwen3-vl-plus 回填；
       # 官网游客分析默认不自动回填（rsdp.floor-plan.furniture-vision-auto-public=false，API 成本），
       # 管理端恒自动回填。Response: { candidateGroups, processedGroups, adopted, skippedNoImage }

GET    /api/v1/public/ai-match/cad/{analysisId}?accessToken=...
       # 游客 CAD 状态轮询及结果读取；accessToken 必须与路径 analysisId 一致，且记录必须
       # source=public，否则统一 404。响应沿用 FloorPlanAnalysisResponse，并为 imageUrl /
       # referenceImageUrl / previewUrl 自动追加 floorPlanToken，浏览器据此读取本分析关联的
       # image_id / preview_image_id；跨分析图片 ID、过期或伪造凭证统一 404。
       # GET 不触发 AI、不计入公开 AI 写接口限流。游客不进入“我的户型”历史；名称/类型
       # 校对仅在当前浏览器本地确认，不持久化，随后仍调用公开 /scheme 生成安全零售方案。

POST   /api/v1/public/ai-match/scheme
       # AI 户型搭配方案（P0-B 起统一走 FloorPlanMatchingService 双端唯一出口：
       # widthMm/depthMm 提供时尺寸硬规则 R1~R5 生效——面积分档/沙发长度上限/
       # 进深链式校验，官网不再推荐放不下的沙发；缺失时退化为原 AI 选品行为。
       # LLM 终审空返回时规则兜底（每品类取风格分最高者），永远有结果。
       # 预算缺省 999999；红线：绝不透传 factoryCode/factoryName/factoryPrice/totalPrice；
       # 价格口径（批次 2 起）：retailPrice/totalRetailPrice 字段名不变，取值统一为
       # 方案项 salePrice（PricingService 标准售价解析口径），消除零售参考价与
       # 标准售价双口径漂移；未定价条目为 null 且不计入合计）
       # Request: { stylePreference?, budgetLimit?(≥0), widthMm?(≥1), depthMm?(≥1) }
       # Response: { reasoning, totalRetailPrice,
       #            items: [{ rspuId, productName, categoryPath, positioningLabel,
       #            retailPrice, primaryImageUrl }] }
```

### 户型图分析（管理端 + 官网设计师，/api/v1/floor-plan/**，V36）

> 户型图 → 空间尺寸 → 产品搭配 链路（方案 v3.0 §4.2）。异步识别 + 人工校正 + 搭配落 scheme。
> V20（CAD Scene Parser 升级 P0-B）起叠加 Scene Revision 模型：一次分析可有多个 Scene
> Revision，业务正式读取只认 active_analysis_revision（仅 Scene Activation 单事务切换）。
> 响应约定（V20 起统一）：业务冲突（REVISION_NOT_EDITABLE / VERSION_CONFLICT /
> ACTIVATION_VALIDATION_FAILED / WORKING_REVISION_EXISTS / REVISION_NOT_ACTIVATABLE /
> ANALYSIS_TASK_RUNNING）一律 HTTP 200 包裹、body.code=409，message 以「错误码: 中文消息」
> 前缀透传展示；仅 PUT target-scene 使用真实 HTTP 202（异步重解析受理）。
> POST activate 成功响应为完整分析详情（结构同 GET /{analysisId}）。
> readiness 迁移说明（O-N1）：编辑 READY_TO_ACTIVATE 的 Revision 后即时复评 readiness
> （通过则保持 READY_TO_ACTIVATE，未通过回落 EDITING），而非先无条件回落再晋升——
> 与 §8.4.6 字面顺序不同但安全性等价：激活事务内必然重跑 Scene Activation Validator，
> 不会仅凭历史状态放行。
> 数据归属：平台运营（ADMIN/EDITOR）可见全部，其他用户仅本人创建（Service 层校验）。
> 官网 DESIGNER 登录后直接复用本组接口及 HttpOnly JWT Cookie：支持仅图片、仅 CAD、
> 图片 + CAD，轮询任务状态、保存空间校对、失败重试及本人历史记录。游客 CAD 使用上方
> `/api/v1/public/ai-match/cad/**` 临时凭证链路，不具备本组受保护接口权限。
> `image_type=floor_plan/floor_plan_cad_preview` 文件不公开：平台运营可读取全部，其他
> 登录用户仅可读取本人 `floor_plan_analysis.created_by` 记录关联的 image_id/preview_image_id；
> 游客仅可凭绑定 public 分析记录的短期 floorPlanToken 读取该记录原图/预览；无凭证、
> 跨用户或跨分析访问统一返回 404，避免户型隐私文件仅凭 UUID 被读取。
> V23 起增加无图纸手画模式：不创建图片资产和异步 AI 任务，以矩形组成块作为可编辑真相，
> 确认时派生正交 polygon 并复用既有空间搭配链路。

```
POST   /api/v1/floor-plan/analyze          [product:read]
       # 上传户型图并创建异步分析任务（multipart；image/cad 至少其一，hint 可选补充说明）。
       # 三种组合（CAD 户型导入增强·图片+CAD 双文件通道）：
       #   仅 image：jpg/png 图片或 PDF（P2）≤10MB，或 dwg/dxf CAD 图纸 ≤20MB
       #     （CAD 户型导入 P3，配置 rsdp.floor-plan.max-cad-file-size-mb，走
       #     ImageUploadValidator.validateImageOrPdfOrCad，CAD content-type 不可靠仅按扩展名
       #     判定）——现有单文件通道，行为不变；
       #   仅 cad：dwg/dxf ≤20MB，等同单文件 CAD 通道（无底图，保留自动命名）；
       #   image + cad（双文件模式）：CAD 走 rsdp-cad-parser 出精确几何和规范 PNG 预览；
       #     image 一方面作为只读阅览参考存 image_assets，另一方面只跑一次空间语义识别，
       #     用于补全 CAD 区域的 label/roomType，绝不覆盖 CAD polygon、宽深和面积。
       #     视觉坐标先按房间 bbox 并集 + CAD 主体纵横比消除整图白边/标题栏，再做 CAD
       #     polygon 包含与一对一匹配；开放式主体区域可合并为“客厅、餐厅、厨房”等复合标签。
       #     未命中区域仍以 "未命名空间 N"待人工确认；双文件各自校验（image 走图片规则，cad 走
       #     CAD 规则）；CAD 原文件存存储（cad/ 前缀对象键）；历史 codeNameMode 标记仍存
       #     task input_data 供已入队任务/失败重试兼容，但不再改变房间语义。
       # PDF 仅渲染第 1 页为 PNG（PdfRenderer.renderFirstPageAsPng，DPI 走
       # rsdp.floor-plan.pdf-render-dpi 默认 200）后进入既有识别管线，image_assets
       # 存渲染后 PNG（format=png），PDF 原文件不留存；PDF 非法/加密/空页 400 中文提示。
       # CAD 原文件留存（format=dwg/dxf，失败重试沿用），解析走 FloorPlanParserRegistry
       # 路由到 CadFloorPlanParser（rsdp-cad-parser 微服务 POST {rsdp.cad-parser.base-url}/parse，
       # dev 默认 http://localhost:8090，超时 120s），跳过视觉识别/精修/自动标定；
       # 解析失败（success=false/服务不可达）落 failed + 中文可读错误提示。
       # 注：/parse 响应自 Parser P1.5 起新增可选顶层字段 parsedScene（Stage ⑦ Scene Assembly
       # 统一装配视图：metadata/unitResolution/targetScene/rooms/walls/furniture/dimensions/
       # relations/qualityIssues/capabilities；纯新增不改旧字段语义），Java 侧暂忽略该字段。
       # 落图（image_type=floor_plan）
       # → 建 analysis（source=admin，status=pending）→ 建 async_task
       # （task_type=floor_plan_analysis）→ 事务提交后触发解析：
       # 视觉通道 = AI 识别 + 尺寸三级提取
       # （OCR 标注 high / 比例尺换算 scale_calc mid（P1，需可解析的 像素↔毫米 关系，
       # 原图像素宽/高上传时落 image_assets.width/height）/ AI 估算 low）；
       # CAD 通道 = 门洞共线端点闭合 + buildCadRooms 真实几何直落（dimension_source=cad_geometry，
       # polygon/内部标签锚点毫米坐标落库，bbox 由 polygon 外包络按 drawingBounds 归一化派生，
       # unnamedRegions 同样落宽深几何值，roomType=OTHER + label="未命名空间 N" + confidence=low，
       # qualityIssues 随 CadParseResult 整体存 raw_result 备查；V14 起同时冗余提升到
       # analysis.quality_issues 列（写入口在识别完成置 awaiting_confirm 时，raw_result 语义不动）
       # → 规范预览 PNG 落 image_assets（image_type=floor_plan_cad_preview），analysis.preview_image_id 关联
       # → status=awaiting_confirm
       # Form: image?, cad?, hint?, projectId?, sourceName?（image/cad 至少其一）
       # projectId/sourceName（V14，均可选）：projectId 非空时校验项目存在且当前用户可见
       # （复用 ProjectService.getAccessibleProject：归属人或 ADMIN），校验通过写入
       # analysis.project_id；sourceName 为户型名称/备注（≤128 字）；官网匿名链路 project_id 恒 NULL
       # Response: { analysisId, taskId }

POST   /api/v1/floor-plan/manual           [product:read]
       # 创建无图纸手画布局草稿；不上传图片、不创建 async_task，状态直接为 draft。
       # Request: { canvasWidthMm: 1000..100000, canvasHeightMm: 1000..100000,
       #            gridMm: 10..1000, projectId?, sourceName? }
       # canvasWidthMm/canvasHeightMm 现在表示起始视野尺寸，不是空间绘制边界；新草稿为 version=3、canvas.mode=unbounded。
       # Web 新建入口固定传 18000×12000mm，仅首次打开空布局时作为默认可见范围；用户无需填写画布尺寸。
       # Response: { analysisId, status: "draft", layoutRevision: 0 }

PUT    /api/v1/floor-plan/{analysisId}/layout   [登录 + 归属校验]
       # 保存 manual 草稿完整快照；expectedRevision 通过 CAS 乐观锁防止多页面覆盖。
       # 草稿阶段允许暂时不连通/重叠，便于编辑中间态；成功后 revision +1。
       # Request: { expectedRevision, layout: { version: 1 | 2 | 3,
       #   canvas: { widthMm, heightMm, gridMm, mode?: "unbounded" },
       #   rooms: [{ clientId, label, roomType,
       #     parts: [{ id, x, y, w, h }], placementZone?: { x, y, w, h },
       #     placementZones?: [{ x, y, w, h }] }],
       #   furniture?: [{ id, templateId, roomClientId, xMm, yMm, widthMm, depthMm,
       #     rotationDeg: 0|90|180|270, wingWidthMm?, heightMm? }] } }
       # placementZones 为全部布置区，首个是主布置区；旧草稿仅有 placementZone 时按单区处理。
       # version=2 表示含参数化规划家具；旧 version=1 无 furniture 视为空列表。
       # version=3 + mode=unbounded：空间/布置区/家具均使用可为负的世界毫米坐标，
       #   不受起始视野宽高限制；旧 v1/v2 布局继续按原画布边界校验，旧草稿首次编辑升级 v3。
       #   当前 Integer 毫米坐标的技术安全范围约为 ±1000km，仅防整数/面积计算溢出，
       #   不按视野裁切绘制，也不作为常规业务画布边界。
       # Response: { analysisId, layoutRevision }

PUT    /api/v1/floor-plan/{analysisId}/layout/furniture   [登录 + 归属校验]
       # 仅 manual + confirmed；只替换 layout_json.furniture，不修改 rooms/parts/placementZones
       # 或已物化的 floor_plan_room。expectedRevision 采用 CAS，成功后 revision +1。
       # Request: { expectedRevision, furniture: [同上家具实例] }
       # 后端校验 40 个内置模板、毫米尺寸/朝向、归属空间及家具外包矩形完全在空间内；
       # 圆形直径一致，L/U 侧翼宽受限。柜体 heightMm 可选（旧布局兼容），
       # 提供时需匹配底抽柜 100–400、矮柜 401–1500、高柜 1500–3000 mm；
       # 高度不改变俯视占地。家具重叠仅前端提醒，不阻断保存。
       # Response: { analysisId, layoutRevision }

POST   /api/v1/floor-plan/{analysisId}/layout/confirm   [登录 + 归属校验]
       # 仅 manual + draft 可确认。后端权威重算矩形并集，要求每个空间单一连通、无孔洞、
       # 无点接触分叉、不同空间无正面积重叠，每个布置区均完全位于空间内。
       # 确认后物化 floor_plan_room：polygon/areaM2 取完整空间；widthMm/depthMm 取
       # 首个 placementZones（旧草稿取 placementZone，均未设置时默认最大组成块）；
       # placement_zone JSONB 同时保留全部布置区；geometrySource=manual_geometry，状态 confirmed。
       # v3 房间 bbox 按全部房间的实际共同包围盒加留白归一化，负坐标及超起始视野坐标仍落在 [0,1]；
       # 绝对毫米 polygon/shapeParts 原样保留。旧 v1/v2 仍按固定画布归一化，已确认布局的 bbox 不重算。
       # V1 仅支持轴对齐正交轮廓，不支持斜墙、曲线、孔洞、门窗和墙体厚度。
       # Response: 同 GET /api/v1/floor-plan/{analysisId}

GET    /api/v1/floor-plan                  [登录 + 归属过滤]
       # 分析历史列表（P1）：分页 + 可选 status / projectId / unassigned 过滤，按创建时间倒序；
       # roomCount 按页内 analysisId 批量统计（避免 N+1）。
       # 归属过滤与详情同口径：平台运营（ADMIN/EDITOR）全见（含官网匿名 source=public
       # 记录），其他角色仅 created_by=本人
       # Query: page=1&size=20（上限 100）&status?=draft|pending|analyzing|awaiting_confirm|confirmed|failed
       #        &projectId?（V14，归属项目过滤）&unassigned?=true|false
       # unassigned=true 时在数据库分页前筛选 project_id IS NULL，并忽略 projectId，
       # 确保“未归属”筛选的总数与分页结果一致
       # Response: PageResult<{ analysisId, status, source, roomCount, createdBy,
       #            createdAt, updatedAt, errorMessage,
       #            thumbnailUrl, projectId, projectName, sourceName,
       #            geometrySource, qualityIssueCount, inputMode }>
       # 列表项增强（V14，只加不改旧字段）：thumbnailUrl = preview_image_id 图片地址优先、
       #   回退 image_id；projectName JOIN project 取 project_name（无归属 null）；
       #   geometrySource 聚合自批次 rooms（任一 cad_geometry → cad_geometry，否则
       #   ai_vision，无 rooms 为 null）；qualityIssueCount 优先取 quality_issues 数组长度，
       #   历史 CAD 记录该列为空时回退 raw_result.qualityIssues（均无则 0）

GET    /api/v1/floor-plan/{analysisId}     [登录 + 归属校验]
       # 查询分析状态与空间列表（前端轮询入口；以 task 状态同步校正 analysis 状态：
       # task=failed → analysis=failed + errorMessage 透传）
       # Query: analysisRevision?（V20，指定 Scene Revision；缺省 = working ?? active ?? latest；
       #        指定时校验属于本分析，否则 404）
       # Response: { analysisId, imageId, imageUrl, referenceImageUrl,
       #            previewImageId, previewUrl, status, taskId, scaleRatio,
       #            source, projectId, projectName, sourceName,
       #            errorMessage, createdBy, createdAt, updatedAt,
       #            rooms: [{ roomId, roomType, label, polygon, labelPoint, bbox, widthMm, depthMm,
       #            areaM2, dimensionSource, dimensionConfidence, dimensionText, sortOrder,
       #            confirmationStatus, shapeParts, placementZone, placementZones }],
       #            geometrySource, qualityIssues, scaleSuggestion, drawingBounds, previewBounds,
       #            inputMode, layout, layoutRevision,
       #            analysisRevision, revisionStatus,
       #            activeAnalysisRevision, workingAnalysisRevision, latestAnalysisRevision,
       #            roomRevision, furnitureRevision, parseStatus,
       #            capabilities, unitResolution, targetScene, targetSceneCandidates,
       #            furniture: [{ furnitureId, sourceKind, category, semanticLabel, roomId,
       #            blockName, sourceHandles, insertPath, position, rotationDeg,
       #            footprintPolygon, geometryWidthMm, geometryDepthMm, annotatedWidthMm,
       #            annotatedDepthMm, effectiveWidthMm, effectiveDepthMm, heightMm,
       #            dimensionSource, semanticSource, evidence, qualityFlags,
       #            detectionConfidence, categoryConfidence, confirmationStatus,
       #            matchedFromObjectId, derivedFromIds, sortOrder }],
       #            activationReadiness: { ready, issues[] } }
       # V20 Revision 装配（Invariant 1/2）：rooms/furniture 只来自同一 analysisRevision
       #   （SQL 带 analysis_id + analysis_revision 双条件）；
       #   previewUrl 取本 Revision 的 preview_image_id；qualityIssues/drawingBounds/
       #   previewBounds 优先 Revision 列、回退 Revision 快照、再回退分析级旧列；
       #   capabilities/unitResolution/targetScene/targetSceneCandidates 自 Revision 快照提取；
       #   activationReadiness 由 Scene Activation Validator 实时计算（ready + 阻断项 issues）
       # geometrySource（CAD 户型导入 P3，前端契约字段名不可改）：
       #   cad_geometry（CAD 解析）/ ai_vision（视觉识别）/ manual_geometry（手画派生）；
       #   判定：落库明细 geometry_source 优先，无明细按原图格式（dwg/dxf→cad_geometry）
       # qualityIssues（P3，前端契约）：CAD 质量门报告 [{level, code, message}]，
       #   视觉通道/无问题恒为空数组（非 null）；
       #   P1（Scene-aware Block Fallback）新增 code：
       #     ROOMS_FROM_BLOCK_FALLBACK（直接实体围合不出空间，已回退用块展开建筑几何分析），
       #     ROOMS_FROM_RASTER_REBUILD（P1-E：断线墙体矢量围合失败，已用栅格形态学重建，
       #       房间 confidence=low，轮廓与面积需逐房间复核），
       #     LABELS_STACKED（房间名标签在同一点位堆叠无法定位，降级为未命名空间候选名）
       #     ROOMS_FROM_LABEL_PARTITION（栅格连通区按可见标签位置拆成临时分区，边界不是墙线），
       #     ROOM_LABEL_SNAPPED（封口墙带附近的标签就近指派，名称仍需核对），
       #     ROOM_LABELS_WITHOUT_GEOMETRY（列出仍无对应空间的可见标签，需人工补画）
       #   质量状态口径：ROOMS_FROM_RASTER_REBUILD 出现时 parseStatus 与
       #   capabilities.rooms 均为 NEEDS_REVIEW（成功返回可人工校对，但不可宣称整户完整）；
       #   非栅格路径仍有未命名空间、LABELS_STACKED 或 ROOM_LABELS_WITHOUT_GEOMETRY 时 capabilities.rooms=PARTIAL。
       # 解析器契约增补（P1）：unnamedRegions[] 增加 roomId（续命名房间 ROOM-### 序列），
       #   buildCadRooms 将其纳入 Parser roomId → DB room_id 映射，未命名空间内家具可落 room_id
       # 家具语义线（P1-A/B/C，V22）：
       #   Parser furniture[] 增 candidateStatus(VALID/REJECTED 仅标记不删除)、geometryFingerprint、
       #   duplicateGroupId/duplicateStatus(PRIMARY/DUPLICATE)/duplicateCount/sourceInstances（去重成组不删除）、
       #   visionGroupId（同块+同尺寸+同指纹共享一次视觉识别）；请求 withIsolation=true 时
       #   响应带 isolationImages（visionGroupId → 块局部坐标白底线稿 PNG）。
       #   后端 CAD 解析落库后（AsyncTaskProcessor，独立事务）按 visionGroupId 分组调
       #   qwen3-vl-plus（isolation+context 双图，强约束类别枚举 + 自由 semanticLabel + confidence），
       #   ≥0.60 采纳回填 category/semanticLabel/semantic_source=vision_qwen3vl（≥0.85 记 high），
       #   <0.60 仅记 vision_confidence 保留原类别；confirmation_status 仍为 AUTO，
       #   人工确认走既有 PUT /furniture（预测→人工 Diff 沉淀 cad_analysis_feedback）。
       #   开关 rsdp.floor-plan.furniture-vision-enabled（默认 true）/
       #   furniture-vision-max-groups（默认 30，按占地面积降序取）/furniture-vision-context-margin-mm（600）
       # rooms[].label（P3）：空间标签原文（未命名空间为"未命名空间 N"），可空；
       #   单 CAD 保留解析器识别出的名称/类型；双文件还会用阅览图视觉语义补全未命名区域，
       #   未匹配部分不猜测，继续保留“未命名空间 N”
       # rooms[].polygon（P3）：毫米坐标 [[x,y],...]（CAD 通道），可空
       # rooms[].labelPoint：保证位于 polygon 内部的毫米坐标标签锚点（CAD 通道），可空
       # drawingBounds（CAD 户型导入增强，前端契约字段名不可改）：CAD 图纸毫米坐标系
       #   范围 {minX, minY, maxX, maxY}
       # previewUrl/previewBounds：解析器规范 PNG 及其毫米坐标范围；前端只在该图上叠加
       #   polygon，原始 referenceImageUrl 独立页签只读参考，不参与配准；视觉通道恒为 null
       # scaleSuggestion（二期自动标定建议）：结构与规则同官网 analyze 响应
       # （查询时基于落库明细实时计算，像素宽/高取 image_assets 天然宽高）；
       # CAD 通道（geometrySource=cad_geometry）跳过，恒为 null（尺寸来自真实几何）

PUT    /api/v1/floor-plan/{analysisId}/rooms   [登录 + 归属校验]
       # 人工校正（整体替换语义：带 roomId 就地更新 / 不带新增 / 未提交的软删），
       # 仅 awaiting_confirm 或 confirmed 状态可提交；视觉空间按提交尺寸重算并标记 manual/high；
       # CAD 已识别空间仅更新 label/roomType/sortOrder，polygon/labelPoint/bbox/宽深/精确面积/
       # dimensionSource/confidence 均保持不变
       # V20 Revision 化（设计文档 V1.2.3 §18.7）：
       #   携带 analysisRevision + baseRoomRevision（必须成对）→ Revision-aware 编辑：
       #     锁 analysis → 锁 revision → 校验目标 == working_analysis_revision 且状态 ∈
       #     READY/EDITING/READY_TO_ACTIVATE（否则 409 REVISION_NOT_EDITABLE）→
       #     幂等重放（baseRoomRevision==room_submit_base 且请求哈希一致 → 返回当前状态）→
       #     baseRoomRevision==room_revision（否则 409 VERSION_CONFLICT）→
       #     整体替换该 Revision 房间 → room_revision+1 → EDITING → readiness 重算
       #     （通过 → READY_TO_ACTIVATE）→ 记录 Room Diff（cad_analysis_feedback）。
       #     不改 active 指针、不置 analysis.status=confirmed（Invariant 5/6/9）
       #   不携带 → legacy 兼容路径：仅 latest_analysis_revision=1 允许（否则
       #     400 REVISION_REQUIRED），内部绑定 Revision 1，保持旧可观察语义（整体替换 +
       #     status=confirmed + confirmed_rooms 快照 + 审计），同事务隐式激活 Revision 1
       #     （revision_status=ACTIVE、active=1、working=NULL）
       # projectId（V14，可选）：传了则校验项目可见性（同 analyze）后覆盖写入
       # analysis.project_id（补挂/改挂），并记审计日志（action=LINK_PROJECT）；不传不动
       # Request: { rooms: [{ roomId?, roomType*, label?, widthMm?, depthMm?, bbox? }],
       #            scaleRatio?, projectId?, analysisRevision?, baseRoomRevision? }
       # Response: 同 GET（校正后的分析详情，含新 roomRevision/revisionStatus）

PUT    /api/v1/floor-plan/{analysisId}/furniture   [登录 + 归属校验，V20]
       # 家具人工校正（P0-B，整体替换该 Analysis Revision 家具列表）：
       # 已有 furnitureId → 仅可更新人工字段（category/semanticLabel/roomId/position/
       #   rotationDeg/footprintPolygon/effective 尺寸/heightMm/sortOrder；自动快照字段
       #   sourceHandles/insertPath/blockName/evidence/geometry/annotated 不可变），
       #   无实质变更 → CONFIRMED、有变更 → MANUAL_EDITED；
       # 缺席 ID → 软删（记 DELETE Diff）；无 ID → 新增（source_kind=MANUAL、服务端发号、
       #   MANUAL_ADDED；derivedFromIds[] 记录拆分/合并来源 → 记 SPLIT/MERGE Diff）
       # 写保护/版本/幂等同 rooms（furniture_submit_base/hash）：
       #   目标必须是 working 且 READY/EDITING/READY_TO_ACTIVATE（409 REVISION_NOT_EDITABLE）；
       #   baseFurnitureRevision==furniture_revision（409 VERSION_CONFLICT）；
       #   同 base + 同内容哈希 → 幂等重放返回当前状态
       # 提交项校验（400）：类别枚举（SOFA/BED/TABLE/CHAIR/CABINET/OTHER/UNKNOWN）、
       #   坐标有限值、footprintPolygon 闭合、尺寸非负
       # 不改 active 指针、不置 confirmed（Invariant 5/6/9）
       # Request: { analysisRevision*, baseFurnitureRevision*, furniture: [{ furnitureId?,
       #            category?, semanticLabel?, roomId?, position?{x,y}, rotationDeg?,
       #            footprintPolygon?, effectiveWidthMm?, effectiveDepthMm?, heightMm?,
       #            sortOrder?, derivedFromIds?[] }] }
       # Response: { analysisRevision, furnitureRevision, furniture: [同 GET furniture 元素] }

POST   /api/v1/floor-plan/{analysisId}/revisions/{analysisRevision}/activate   [登录 + 归属校验，V20]
       # Scene 原子激活（§8.5，单事务整版切换）：锁 analysis → 锁目标 revision →
       #   校验 baseActiveAnalysisRevision==active_analysis_revision（409 VERSION_CONFLICT）→
       #   目标 == working 且 READY_TO_ACTIVATE（409 REVISION_NOT_ACTIVATABLE）且无运行中
       #   解析任务（409 ANALYSIS_TASK_RUNNING）→ expectedRoom/FurnitureRevision 一致
       #   （409 VERSION_CONFLICT）→ Scene Activation Validator（失败
       #   409 ACTIVATION_VALIDATION_FAILED + issues）→ 旧 ACTIVE → SUPERSEDED →
       #   目标 → ACTIVE（activated_at/by）→ active=目标、working=NULL →
       #   analysis.status=confirmed + confirmed_rooms 快照（自目标 Revision 房间生成）+
       #   preview/quality 投影同步 → 审计（action=ACTIVATE_SCENE_REVISION）。
       #   任何一步失败整体回滚（Invariant 7）
       # Request: { baseActiveAnalysisRevision（可空，此前无激活版本须显式 null）,
       #            expectedRoomRevision*, expectedFurnitureRevision* }
       # Response: 完整分析详情（结构同 GET /{analysisId}，revisionStatus=ACTIVE）

POST   /api/v1/floor-plan/{analysisId}/working-revision   [登录 + 归属校验，V20]
       # 派生工作 Revision（§8.4.6）：从 active（无 active 则 latest）复制未软删
       # Room/Furniture 对象（新行 + 新对象 ID，家具以 matched_from_object_id 记录来源）
       # + 复制自动快照/预览/质量问题引用（trigger=MANUAL_EDIT、parent=源 revision、
       # room_revision=2 视同人工确认起点）；readiness 通过则直接 READY_TO_ACTIVATE，
       # 否则 EDITING。已有工作 Revision 时 409 WORKING_REVISION_EXISTS
       # Response: { analysisId, analysisRevision, revisionStatus }

PUT    /api/v1/floor-plan/{analysisId}/target-scene   [登录 + 归属校验，V20，HTTP 202]
       # Target Scene 切换（§8.2）：不重新上传 DWG，从 analysis.cad_object_key 读原文件
       # 重跑 Parser（multipart 附带 targetId），产生新 Analysis Revision
       # （latest+1，PROCESSING，trigger=TARGET_SCENE_SWITCH，parent=base，
       # target_scene_id=targetId）；旧 Revision 不删不改
       # 校验：baseAnalysisRevision==latest（409 VERSION_CONFLICT）；targetId 属于 base
       #   Revision 候选列表（400 TARGET_SCENE_INVALID）；cad_object_key 非空
       #   （视觉通道 400 TARGET_SCENE_UNSUPPORTED）
       # Request: { baseAnalysisRevision*, targetId* }
       # Response: 202 { analysisId, analysisRevision, taskId, status: "PROCESSING" }
       # 完成后经 GET /{analysisId}?analysisRevision=n 轮询 READY/FAILED（§8.6）

POST   /api/v1/floor-plan/{analysisId}/scheme  [scheme:create]
       # 基于 confirmed 空间生成搭配方案（P0-B）：FloorPlanMatchingService 编排
       # 尺寸硬规则 R1~R5（rsdp.floor-plan.rules 配置）→ LLM 终审（prompt 注入空间尺寸
       # 上下文）→ LLM 空返回规则兜底。落 scheme + scheme_item（价格快照语义沿用
       # SchemeService.createScheme，方案项均为 LIVING 场景产品），scheme.analysis_id
       # 回填溯源，方案名自动生成「客厅方案-yyyyMMdd-HHmmss」。
       # 预算口径（批次 2 起）：终审 prompt 候选价格为参考售价（销售价口径），
       # 预算上限指客户应付的销售价总额；规则兜底分支同走 buildResponse，口径一致
       # sofaWall（P1）：沙发墙朝向，width=开间方向墙（默认，缺省按 width）、
       # depth=进深方向墙；影响 R2 沙发/电视柜长度上限的墙长取值与 R3 链式校验方向
       # （depth 时 R2 按进深墙长、R3 沿开间方向核算）；非法值 400 中文提示
       # roomIds（P2 多空间批量搭配）：非空时忽略 roomId，逐空间按各自模板规则
       # （客厅 LIVING：SF+TB/FC/FS；餐厅 DINING_ROOM：DT 必选+FS≤4；卧室 BEDROOM：
       # BD 必选+FC≤2；其余空间类型 400）生成候选与 LLM 终审（每空间独立调用，
       # 候选各自 ≤30；单空间 LLM 异常该空间规则兜底，全部无结果才报错），
       # 合并落一个 scheme（名称「多空间搭配方案-yyyyMMdd-HHmmss」，跨空间按 rspuId
       # 去重）+ scheme_item；官网 public 链路不开放多空间
       # Request: { roomId?, roomIds?(string[],≤9), stylePreference?, budgetLimit?(≥0),
       #            projectId?, sofaWall?("width"|"depth") } —— roomId 与 roomIds 至少填一个
       # Response: { schemeId }

POST   /api/v1/floor-plan/{analysisId}/retry   [登录 + 归属校验]
       # 失败重试（P1）：仅 failed 状态可重试（其他状态 400 中文提示；状态判定前先以
       # task 状态同步校正，JVM 崩溃卡在 analyzing 的场景也可重试）。重置 analysis 状态为
       # pending + 清 errorMessage + 新建异步任务（沿用原图与原
       # hint；双文件通道沿用任务 input_data 中的 cadObjectKey + codeNameMode）重新触发
       # processFloorPlanAnalysis
       # V20：重试创建新 Scene Revision（latest+1，trigger=REPARSE），
       # 旧 Revision 含残留明细不删不改（Invariant 11）
       # Response: { taskId }

DELETE /api/v1/floor-plan/{analysisId}     [登录 + 归属校验]
       # 软删分析批次（@TableLogic），级联软删其下空间明细
       # Response: null

POST   /api/v1/floor-plan/batch-delete     [登录 + 逐条归属校验]
       # 批量软删分析批次，Request: { analysisIds: string[] }（1~100 条）
       # ID 去重后逐条使用独立事务复用单删逻辑；单条失败不影响其他记录，失败项可重试
       # Response: { deletedCount, failedCount, failures: [{ analysisId, reason }] }

GET    /api/v1/projects/{projectId}/floor-plans   [登录，V14]
       # 项目下户型图分析批次列表：未软删全部批次（created_at DESC），
       # 列表项结构与 GET /api/v1/floor-plan 一致；项目可见性复用
       # ProjectService.getAccessibleProject（归属人或 ADMIN）
       # Response: [ 同户型图历史列表项 ]
```

### 管理端工作台统计带（GET 限 ADMIN/EDITOR）

```
GET    /api/v1/dashboard/summary
       # 统计带聚合：RSPU 总数 / RSKU 总数 / AI 识别通过率（done/(done+failed)×100，无记录为 null）
       # / 本月订单额（到手价合计，不含已取消订单；加密列 Java 内存求和）/ 今日留资数
       # Response: { rspuTotal, rskuTotal, aiPassRate, monthOrderAmount, todayLeadCount }
```

### 留资线索管理（管理端，限 ADMIN/EDITOR）

```
GET    /api/v1/leads
       # 线索分页列表（手机号脱敏 phoneMasked）
       # Query: status?（pending/contacted/done）&source?（ai_match/site_form/design_booking）&page=1&size=10（上限 100）
       # Response: PageResult<{ leadId, name, phoneMasked, source, intent, budget,
       #            status, assignee, designerId?, designerName?（V9 归属设计师联查昵称）,
       #            followLogCount, createdAt }>

GET    /api/v1/leads/source-stats
       # 来源分布统计（导航「留资线索」角标同用 pending 字段）
       # Response: { aiMatch, siteForm, designBooking, pending }

GET    /api/v1/leads/assignees
       # 跟进人候选：平台运营角色（ADMIN/EDITOR）的启用用户
       # Response: [{ username, nickname }]

PUT    /api/v1/leads/{leadId}/assign
       # 分配跟进人（须为存在的启用用户，否则 400）
       # Request: { assignee* }   # Response: 更新后的列表项

POST   /api/v1/leads/{leadId}/follow-logs
       # 追加跟进记录（follow_log JSONB 数组追加 {time, operator, content}）
       # Request: { content*（≤500）}   # Response: 更新后的列表项

PUT    /api/v1/leads/{leadId}/status
       # 状态流转（仅允许向前 pending → contacted → done，倒退/越级 400）
       # Request: { status*（pending/contacted/done）}   # Response: 更新后的列表项
```

### 设计师画像

```
GET    /api/v1/designer-profiles/me
       # 查询当前登录用户的设计师画像（需 designer:profile:read）
       # Response: DesignerProfileResponse

GET    /api/v1/designer-profiles
       # 查询公开的的设计师画像列表（需 designer:profile:read）
       # Response: [DesignerProfileResponse...]

GET    /api/v1/designer-profiles/{userId}
       # 根据用户 ID 查询设计师画像（需 designer:profile:read）
       # Response: DesignerProfileResponse

POST   /api/v1/designer-profiles/me
PUT    /api/v1/designer-profiles/me
       # 保存/更新当前登录用户的设计师画像（需 designer:profile:update）
       # Request: { realName?, avatarUrl?, specialties?: string[],
       #            preferredStyles?: string[], preferredCategories?: string[],
       #            priceSensitivity?, location?, companyName?, contactPhone?,
       #            bio?, defaultBudgetMin?, defaultBudgetMax?, isPublic? }
       # Response: DesignerProfileResponse
```

### 推荐打分配置

```
GET    /api/v1/recommendation-score-configs
       # 查询所有配置（需 recommendation:score:config:read）
       # Response: [RecommendationScoreConfigResponse...]

GET    /api/v1/recommendation-score-configs/default
       # 查询默认配置（需 recommendation:score:config:read）
       # Response: RecommendationScoreConfigResponse

GET    /api/v1/recommendation-score-configs/{configId}
       # 查询配置详情（需 recommendation:score:config:read）
       # Response: RecommendationScoreConfigResponse

POST   /api/v1/recommendation-score-configs
       # 创建配置（需 recommendation:score:config:update）
       # Request: { configKey, name, description?, weights: Map<string, number>,
       #            isDefault?: boolean, isActive?: boolean }
       # Response: RecommendationScoreConfigResponse

PUT    /api/v1/recommendation-score-configs/{configId}
       # 更新配置（需 recommendation:score:config:update）
       # Request: { name?, description?, weights?, isDefault?, isActive? }
       # Response: RecommendationScoreConfigResponse

DELETE /api/v1/recommendation-score-configs/{configId}
       # 删除配置（需 recommendation:score:config:update）
       # Response: void
```

### AI 推荐候选清单

```
GET    /api/v1/scheme-candidates
       # 根据推荐请求 ID 查询候选清单（需 scheme:candidate:read）
       # Query: recommendRequestId (UUID)
       # Response: [SchemeCandidateResponse...]

GET    /api/v1/scheme-candidates/mine
       # 查询当前用户的候选清单（需 scheme:candidate:read）
       # Response: [SchemeCandidateResponse...]

GET    /api/v1/scheme-candidates/{candidateId}
       # 查询候选详情（需 scheme:candidate:read）
       # Response: SchemeCandidateResponse

POST   /api/v1/scheme-candidates
       # 创建单个候选（需 scheme:candidate:create）
       # Request: { recommendRequestId, rspuId, rskuId?, score, aiReason?, matchFactors? }
       # Response: SchemeCandidateResponse

POST   /api/v1/scheme-candidates/batch
       # 批量创建候选（需 scheme:candidate:create）
       # Request: { recommendRequestId, candidates: [SchemeCandidateCreateRequest...] }
       # Response: [SchemeCandidateResponse...]

PUT    /api/v1/scheme-candidates/{candidateId}
       # 更新候选（需 scheme:candidate:update）
       # Request: { rskuId?, score?, aiReason?, matchFactors?, status? (pending|accepted|rejected) }
       # Response: SchemeCandidateResponse

DELETE /api/v1/scheme-candidates/{candidateId}
       # 删除候选（需 scheme:candidate:delete）
       # Response: void
```


## 营销选品 Agent（MVP）

统一前缀 `/api/v1/agent`，全部接口要求 `agent:use` 权限。平台员工可查看全部会话，其他用户仅可访问自己创建或归属自己的会话；返回的产品信息不含出厂价。

| 方法 | 路径（相对统一前缀） | 请求 | 响应 data / 行为 |
|:---|:---|:---|:---|
| POST | `/sessions` | 可选 `{ customerName, floorPlanAnalysisId }` | 新会话 |
| GET | `/sessions` | 无 | 可访问的会话列表 |
| GET | `/sessions/{sessionId}` | 无 | 会话、消息、需求档案、已确认清单（绑定户型时含 `rooms` 房间事实列表） |
| POST | `/sessions/{sessionId}/messages/stream` | `{ clientMessageId, content }` | SSE 对话流 |
| POST | `/sessions/{sessionId}/confirm` | `{ recommendItemId, quantity, idempotencyKey }` | 已确认条目，重复幂等键返回已有记录 |
| POST | `/sessions/{sessionId}/rooms/{roomId}/activate` | 无 | 切换当前选品房间后的会话 |
| POST | `/sessions/{sessionId}/close` | 无 | 结束后的会话；运行中拒绝关闭 |

`clientMessageId` 必填且最长 64 字符，`content` 必填且最长 4000 字符；确认数量至少为 1，`idempotencyKey` 必填且最长 128 字符。

户型绑定（W2，V19）：`floorPlanAnalysisId` 可空，传入时校验该户型分析为已确认（confirmed）且归属当前用户，会话默认选中首个房间；会话响应含 `floorPlanAnalysisId` / `activeRoomId`，详情 `rooms` 为只读空间事实（roomId/label/roomType/displayName/widthMm/depthMm/areaM2/active，空间事实不可经 Agent 修改）。需求按作用域拆分：风格/预算/备注为会话级全局，品类/材质/颜色/尺寸等按房间独立版本；`requirement` 事件与需求档案为合并后的有效视图并带 `roomId`/`roomName`，有效约束 = 空间硬约束（开间/进深预留 600mm 过道，只收紧不放宽）> 用户更严约束 > 偏好。推荐批次、已确认条目（`roomId`）、报价行（`roomId`）均可追溯房间；导出方案条目带 `floorPlanRoomId`。未绑定户型的会话行为与口头描述完全一致（场景 A 降级铁律）。

普通接口使用 `{ code, message, data }`。流式接口同步校验失败返回真实 HTTP 错误状态和统一错误响应（会话忙为 HTTP 409、`SESSION_BUSY`）；校验通过后返回 `text/event-stream`，事件包括 `meta/node/token/requirement/cards/done/error`，数据带 `runId/seq`，心跳采用 SSE 注释。异步运行失败通过 `error` 事件通知。

数据库迁移为 `V10__marketing_agent.sql`（MVP）+ `V19__agent_floor_plan_binding.sql`（W2 户型绑定）；基线、重置脚本和 deploy 整理留待后续。实现边界见 [营销 Agent 架构设计](10-营销Agent架构设计-方案C落地与Argus借鉴.md)。

---

## 修订记录

- 2026-09-22（增补目标契约，不改现状契约语义）：落实 A 类门禁 01 报告 G-1 关闭条件——Excel 导入 v3.3 目标契约补 `categoryMode / categoryHint / candidateCategoryCodes / rowCategorySelections` 字段、Preview Edit / Confirm / Issue 目标端点及 `409 preview_revision_conflict` / `410 snapshot_expired` 错误码（均标注为目标契约，尚未实施）。

### 单品录入与编辑

单品表单新增可选的 `form.description`。读取已有商品时返回原说明，编辑时保留已有说明，复制为新商品时仅带入材质原文。标准材质标签使用有效字典码。新建时，旧草稿中无法匹配字典的材质文字归入说明，避免重复追加。

管理端 /api/v1/products/single-entry。GET 根路径列本人未完成任务，GET /original/{target} 按维护权限加载原始版本，工厂附 factory。POST 根路径传 task、revision、target、version、factory 和 form，首存 task 为空。GET /{id} 返回原始快照 original、现值 form、revision 和已成功的 result。POST /{id}/discard?revision=… 放弃本人未确认版本。单品草稿和临时图片有效期为最后保存后 30 天。正式数据不随草稿删除。

#### 单品清洗、确认与图片（04-C 至 04-E）

以下接口相对上述单品根路径。需要平台管理员、编辑员或工厂管理员身份。新增按 product:create，编辑按 product:update 及已核实的维护归属校验；供应按 rsku:read/create/update 和工厂范围另行检查。工厂账号必须携带已授权的归属工厂，不能用平台身份代填。

| 方法 | 路径 | 契约 |
| --- | --- | --- |
| POST | /{id}/preview?revision=… | 按整款预检，返回 token、sizes、warnings 和 salePrices。确认有效期 20 分钟。平台只读试算有效含税报价，工厂和历史目录价返回空映射 |
| POST | /{id}/confirm | 请求 token、requestId 均为 UUID。同凭据同键可重放成功结果。成功 data 是 RSPU 主键。断线先 GET 任务检查 result |
| POST | /media | multipart 的 file，10 MB 内。返回临时 id、width、height。仅上传者读取 |
| GET | /media/{id} | 临时像素流，禁止缓存 |
| POST | /media/{id}/crop | 传左上角归一化 x、y、width、height，生成新临时 JPEG 并保存来源与选框 |
| POST | /media/{id}/suggest | 可选 category、type，按需调用视觉识别，返回风格、类型、六维、置信度和主色建议。同账号相同图片和上下文复用 |

表单结构见 [SingleEntry](../../server/src/main/java/com/rsdp/dto/request/SingleEntry.java) 和 [前端契约](../../web/src/types/singleEntry.ts)。保存完整表单快照，编辑从 original.form 复制，清空文字用空串、标签用空数组。服务端与冻结基线逐字段比较。新规格和报价使用 new- 前缀的临时 ID，已有对象保留原 ID。已有报价只支持合规的含税出厂价变更，不以遗漏表达删价。图片列表为期望绑定全集，移除既有条目表示解绑，targets 为空表示整款。已有绑定使用服务端返回的不透明 id，新图用临时 UUID。报价和图片互不覆盖。冲突返回业务码 409，请保留当前输入并重载最新资料；未完成草稿过期为 410。成功后只按明确勾选的 vectorize 补封面向量。


#### 单品草稿摘要和连续录入（04-F）

GET /api/v1/products/single-entry 返回当前账号可续办的草稿。每项含 task、revision、saved、name、editing、cover、variants、ready。cover 为可空的图片标识，ready 只统计有名称和主材质的规格，不代表通过清洗。复制使用原始资料接口读取，经客户端移除正式标识、供应、组合和图片后以新增模式提交。

#### 规格维护（04-G）

单品 variants[].status 可选 active、inactive、delete。删除需 product:delete，保留至少一个启用规格。停用或删除前检查关联供应、组合和该款历史订单、方案、候选、报价快照，删除另检查图片。原商品的上下架状态不变。bundles[] 含 id、factory、supply 和 parts[{quote,quantity}]，前三项不可改，修改明细需 rsku:update 和对应工厂范围，仅允许本款同厂模块。版本校验包含组合头和行。价格历史复用 GET /api/v1/rsku/{id}/price-history。冲突重新加载原始资料比较，不自动覆盖。

#### 图片与检索（04-H）

POST /api/v1/products/single-entry/media 和 POST /api/v1/products/single-entry/media/{id}/crop 返回 id、width、height、hash。上传和裁剪仅写本人临时素材。pictures 数组中的首次出现顺序决定图片资源的显示次序。单纯排序不重建绑定，不改主图。编辑器保留本次打开后最近 20 次图片操作，刷新后以暂存版本为准。还原原图按原始快照恢复。

主动查相似商品通过 POST /api/v1/products/image-search 和 GET /api/v1/products?imageSearchId=… 完成。结果按目录可见范围返回。进程内按模型与实际输入哈希复用最近成功的图搜向量，限 256 项、30 分钟。不会缓存失败结果或图片字节，强制重建与历史回填保留独立执行路径。

#### 回归入口（04-I）

scripts/test_product_entry.sh 默认使用临时 pgvector 和 WireMock。可设置 RSDP_ENTRY_SAMPLES 指向本地报价册根目录，启用约定文件的三个附加只读用例。扫描首表并核对符合条件的各行，仅在隔离库使用测试工厂，事务回滚，不向模型发送样本。逐行结果输出到 server/target/entry-review/。

#### 单品素材、公开目录与方案报价补充（04-I）

- 单品素材上传每次接收一个文件，最大 10 MiB、3200 万像素。多选时客户端依次上传，失败项仅保留在当前页面。超限需更换文件，单张失败可重试，401 或 403 停止队列。草稿保存时将所引用且仍有效的本人临时素材续期 30 天，过期确认凭据须重新预检。
- GET /api/v1/public/products 与 GET /api/v1/public/products/{rspuId} 只统计或展示未删除且启用的规格，兼容历史空状态。详情 images 按主图优先、display_order、创建时间和图片 ID 排序。每个图片资源返回一次。variantIds 为空表示整款，否则为生效规格集合。primaryVariantIds 表示绑定中选为规格主图的范围。兼容字段 variantId 仅在专属单一规格时赋值。仅关联已失效规格的图不进入详情画廊。
- 方案报价按选定的 RSKU 计价。工厂有明确的能力等级时以声明列表为准，未声明时沿用历史主等级。倍率商品目录展示可用报价中的最低售价，历史手填售价沿用原规则，已有订单快照保持不变。

#### 单品复核修正（04-J 至 04-M）

沿用 /api/v1/products/single-entry 的草稿、preview 和 confirm 接口。请求和响应结构保持兼容。

- 工厂账号建档和更改商品等级时校验归属工厂能力，未填写报价也要校验。未声明能力时沿用主等级。平台可以先建无报价商品。新增报价、改价和调整实际组合时，预检及确认都要核实相关工厂仍有效。确认失败回滚，保留草稿。未改动的历史供应不参与本次工厂有效性检查。
- 只录入座高、部件、包装等辅助参数时，已有规格保留正式主体尺寸，清洗摘要列出实际保留值。要移除主体尺寸，明确清空 size。Excel 一行共价展开多规格时，original 返回各规格自己的毫米值，来源原文仍在 plan_evidence。
- 变体判重同时考虑原有规格和本次增改，按尺寸、颜色、材质、类型、结构、方向核对。停用且未删除的规格仍占用组合。单品完整快照中，warrantyYears 从有值改为 null 表示明确清除。旧商品局部更新接口仍忽略 null。
- 公开列表与场景封面以有效绑定为准，仅无绑定时读取旧 variant_id。整款从回收站恢复时只恢复同期级联删除的图片，保留先前单独移除的图片状态。
- 已有商品可仅勾选 vectorize。预检要求存在款式封面，返回空的 sizes 和 salePrices 并提示操作范围。确认只补缺失向量，不改商品、图片或报价。当前封面及模型版本已就绪或有在途任务时跳过重复调度。确认成功表示已处理补齐请求，异步任务仍需单独核对执行结果。

### 阶段 05 · PDF 画册录入

前缀 `/api/v1/products/pdf-entry`。仅限 ADMIN / EDITOR 且有 product:import 和 product:create。GET 同时遵守商品读取权限。校验本人、有效账号、权限水位、30 天有效期及供应数据权限。除 PNG 外均为标准 Result。

管理端「画册录入与草稿」和 Excel 联合核对使用同一画册上传接口。旧页面 `/products/document-import` 跳转到 `/products/pdf-entry`。原批次与画册任务独立，旧版后端自动建档接口仍限 100 MiB。画册单文件上限由 `rsdp.pdf-entry.max-file-size-mb` 控制。Spring 和管理端 Nginx 为 200 MiB 文件预留 1 MiB 表单开销。每个后端实例最多同时上传或解析两份画册，繁忙时可稍后重试。

| 方法及相对路径 | 请求与结果 |
| --- | --- |
| POST 根路径 | multipart 的 file，默认 200 MiB、100 页，签名及页数验证后返回 Task，不发起识别 |
| GET 根路径 | 本人画册 task、name、pages、saved、done、total |
| GET /{id} | Task 含 task、revision、book、drafts、running。book.pages 仅含处理过的页。drafts 含 id、item、state、note、target、attempts |
| POST /{id}/pages/{page} | 查询参数 revision、correction（0/90/180/270）、retry（默认 false）。返回 1 起算的页、text、preview、thumbnail、images、sampled、hints、failure。成功响应含已记录的失败页均使 revision 加一。失败可逐页重试，重解析不重写已编辑候选 |
| GET /{id}/images/{source} | 当前任务的 PNG，禁止缓存。可选 `thumbnail=true` 返回长边不超过 256 像素的等比缩略图，用于浏览器比图。权限同原图，不能读取 PDF 文件 |
| POST /{id}/images/{source}/detect | 明确选择单图后定位。返回 model、width、height、subjects，含 box、label、category、occlusion、reason、confidence。空集合允许手工添加，失败可单独重试 |
| POST /{id}/crop?revision=… | JSON 包含 page、source、version、box。box 的 x、y、width、height 均相对已定向图片，范围 0–1。左上向下取整，右下向上取整。返回 id、width、height、hash，不改变任务修订号。重新裁剪从原图发起 |
| POST /{id}/save | revision、items 和 workspace。items 为全部未完成组，含正整数 key、model、verified、pages、form、excluded。form 沿用单品表单。取消填写原因，不能遗漏旧组。workspace 保存当前页、选框、跳过及已生成页、原图线索等。返回新版 Task |
| POST /{id}/preview | revision、ids（明确勾选的未完成 UUID 数组）。返回 20 分钟有效的 token 及 lines，每款含 id、sizes、warnings、salePrices。缺图和缺价仅提示，未核实型号归属拒绝 |
| POST /{id}/confirm | token、requestId 均为 UUID。同键同清单幂等，逐组复核价格和权限，返回累计 Task。断线先 GET，running 非空时按原凭据恢复，失败组修复后另行预检 |
| POST /{id}/discard?revision=… | 关闭任务，不回滚已成功商品 |

修订冲突返回业务码 409，过期或关闭返回 410。单图建议、手动上传、相似检索沿用单品接口。画册裁剪图只能在原画册内重裁与保存。模型建议不修改正式商品。

### 2026-12-21 Excel 与 PDF 联合录入（阶段 06）

继续使用 `/api/v1/products/entry-tasks` 与 `/api/v1/products/pdf-entry`。先在画册保存候选，再用 `POST /entry-tasks/drafts`（相对于 `/api/v1/products`）保存工作簿及可选的 `book`。不传 book 表示独立 Excel，保存时会释放旧的未完成关联。原有确认接口和凭据不变。

| 字段 | 约定 |
|---|---|
| book.task、book.revision | 本人画册 ID 及当前修订号。沿用画册权限、账号水位与 30 天期限。首次保存按工作簿工厂绑定画册哈希 |
| book.rows | 正键为工作表物理行号，负键为当前 Excel 任务中分配的拆款编号。新拆款应避开已有草稿与当前编辑使用的编号。sourceRow 始终是实际正行号 |
| rows[key].candidate、sourceRow、checked | 已保存的画册候选 UUID、来源行、采纳状态。自动匹配并勾选的图片保存时记为已采纳，未核实组保留草稿并阻止入库。已排除行与复用引用行不能关联 |
| rows[key].photosOnly | 可选，默认 false。true 表示只采纳画册图片，正行号且 pictures 非空。同一工作表批次内不同商品可共用同一候选及图片，各自保留 Excel 型号、规格与报价。同一候选不能混用整款关联或拆款。入库证据 `plan_evidence[].book.photosOnly` 记录该选择 |
| rows[key].depthPage、depthMm | 可选，旧草稿可同时省略。仅限关联中的工作表正行。手填时两者同时提交，页码从 1 开始，须属于该候选，深度为 1 至 100000 的整数毫米。更改后界面撤销该行的核实，预检和写入校验候选来源页。正式入库在 `plan_evidence[].book` 保留 `depthPage` 与 `manualDepthMm`，不改 Excel 规格、报价或编码。解除关联即移除本次草稿中的手填值 |
| rows[key].pictures | 以候选内裁剪临时 UUID 为键，值为 role、targets、primary。style 绑定整款且 targets 为空。variant、module、bundle、scene、dimension、detail 绑定同组参与行。只有 style 和 variant 可明确设为主图 |
| 拆款 | pictures 为空，使用画册已核实表单及其图片。画册候选须关闭独立向量任务且无报价、组合明细。新拆款关联本批工厂，不设为主供，不复制报价。识别、向量与打标统一按 Excel 批次设置执行。原行默认停用报价，specifications[sourceRow].omitQuote 为 true |
| rows[负键].originalQuoteVerified | 可选，默认 false。拆款后如保留原行报价，必须在该行每个拆款项明确传 true，否则阻断原行。独立拆款仍不带价 |

拆款按画册任务 ID 和候选 UUID 校验来源。重开草稿沿用已保存的负键。换册后即使画册组号相同，也应分配新的拆款编号，复用其他候选的已保存编号返回 409。旧版草稿按原候选占用、组号和入库目标校验。

画册 workspace.variantHints 可按规格 ID 保存来源页 page、从零开始的页内提示序号 index 和原文前 240 字符 raw。联合核对时先校验原文，旧草稿按来源页和原文唯一匹配。颜色、材质优先使用已编辑的规格字典值。

清洗页优先比对 Excel 商品图与已读页的原图缩略图。图片相似度达到 88 分可跨型号预选，若不同候选的不同图片均达标且相差不足 2 分则待核对。同图跨页对应多款时按完整厂号或系列号定位，仍不明确则手工核对。未命中时保留原有文字与版式规则。逐行取消后保留其余勾选，整行取消记录在画册 workspace.declinedPhotos 对应批次中。仅采纳图片且未手动指定画册主图时，优先保留 Excel 封面，缺图时才从可用画册图中补选。

字段采纳沿用 settings.previewEdits，只提交人工编辑。画册报价及组合引用不参与联合确认。未关联的画册候选不会进入工作簿清单。已关联候选在 PDF 独立预检、确认和放弃时受保护。工作簿预检及确认复核来源修订，冲突需刷新画册、核实并重新保存。整款关联成功后两边指向同一正式商品。仅采纳图片时，最后一个引用该候选的商品成功后释放占用，画册候选保留独立草稿。确认结果和重放凭据以工作簿为准。

联合页“错图 · 不入库”沿用 specifications[原行].pictures[内容哈希]，role 为 variant、targets 为空、primary 为 false，仅保留来源。画册选图默认用 scene 并绑定当前原行。原表同文件哈希、同工作表、同物理行在其他批次已成功或已拆款成功时，联合草稿标为 blocked。预检复核历史记录，逐款写入前再次加锁核对，已准备的旧清单也不能绕过。

### 2026-12-21 阶段 06.5 商品主图识别与复核

Excel 草稿的 `reviewMode` 支持 `smart` 和 `manual`。管理端新建默认 `smart`，未传模式或旧草稿传 `suggest` 时按 `manual` 处理。勾选识别后，智能模式要求每维给出最接近的合法首选，允许推测、有备选及中低置信结果。按匹配顺序保留可共存的主选，主选缺失时先尝试有效备选。能确定类型时使用专属词表，未返回有效二级类型时按一级品类校验。已有值、人工清空及抽检判错项受保护。风格仍须高置信。主色、面料、场景默认独立补空，无需六维缺项或高置信。主色名称和 HSV 均为空时才补有效名称。面料和场景只采用当前有效的字典码，已有场景关联时跳过。向量失败不阻塞视觉结果。可关联原智能批次的补识别和重试也会自动补空。仅补向量不重写标签。

Excel 的 `analysis` 在可尝试补齐的智能任务上返回 `canComplete=true`。六维已齐（`saved=true`）但主色、面料或场景有可用建议时，仍可补齐。同版主图最近一次有效识别可用，较新识别失败时的历史建议不能自动写入。商品详情通过单款 `ai-review/preview` 取得 `alternatives`，例如 `{"D":["FC-箱式落地"]}`。每维最多两个已归一的备选，排除已选项、停用项与类型范围外的词。老任务按需从原识别记录解析，读请求不写入。详情仅展示当前主图版本仍适用的备选。

智能采纳期间 `autoPending=true`，暂不开放人工采纳，最长 120 秒。超时、失权或保存失败时保留建议。配置说明见[智能模式启用边界](../05-status/阶段06.5识别复核.md#智能模式启用边界)。

| 接口 | 参数和行为 |
|---|---|
| GET `/api/v1/products` 和 `/status-counts` 子路径 | `aiStatus` 可选 noImage、unrecognized、missing、pending、failed、running，表示缺少主图、有主图未识别、六维不完整、有建议待核、失败步骤、在途。沿用原目录和所有权规则，需商品更新权限。`entryBatch` 限本人有导入权限的已入库批次，仍按销售页签分页 |
| POST `/api/v1/products/ai-review/preview` | `ids` 为 1 至 500 个 RSPU 主键。仅返回可维护商品当前主图、任务版本与建议。`taskId` 为最新任务，`suggestionTaskId` 为同商品、同主图版本和同品类的最近有效建议任务。`historical` 表示建议来自更早的任务，须显式选择。`retryable` 表示有可重试步骤。Excel 图片任务复用这些字段。字段 `saved` 表示 A–F 完整，`canAdopt` 表示可整款确认，`automatic` 表示发生过智能采纳，部分采纳时 `saved` 仍为 false。`automaticDimensions` 仅列出当前值与自动保存记录一致且未被人工改动的维度，`pendingDimensions` 为未受保护的空维度，`ambiguousDimensions` 为存在备选的维度 |
| POST `/api/v1/products/ai-review/execute` | `action` 为 adopt、missing、retry 或单款 recognize。`items` 为预览的 rspuId、taskId、imageId、revision，最多 500 款，不可重复。adopt 的 taskId 取 suggestionTaskId，其余动作取最新 taskId，首次补识别允许为空。adopt 可用 `extras` 明确同意一并补齐主色、面料和场景。返回 processed 和 skipped，逐项列出未处理的 rspuId 和 reason |

两个 POST 同时要求 product:read、product:update，执行时重新判断归属、最新任务、主图版本和在途状态。客户端不上传标签值。商品与主图加锁，逐款独立事务，沿用主档字典校验、人工修订保护和审计。已存在部分标签时仅允许按字段补空。识别、向量可调用外部服务，预览和采纳不会调用模型。识别失败不影响已入库商品。

### 2026-12-22 阶段 07 第一批 · AI 识别管理

统一前缀 `/api/v1/products/ai-review`。下列操作均为 POST，必须同时拥有 product:read 和 product:update。平台运营人员可维护全库，工厂范围只看已核实且归属本厂的主档。商品数据以当前维护权为准。指定批次还要求 product:import 和本人录入任务。服务端不向产品复核页返回工作簿、价格、存储键和模型原文。

| 路径 | 请求与返回 |
| --- | --- |
| /report | 必填 page（从 1 起）和 size（1–500）。factory、category 为代码，batch 为录入任务 ID，keyword 搜名称、编码或主键。state 可选 all、recognized、unrecognized、noImage、running、failed、pending、missing、vector、type、style、color、material、fabric、scene。仅限制 products 分页主键。summary 和 categories 为范围内总计和分品类快照。model、from、to 仅筛选 usage 和 quality，日期格式 YYYY-MM-DD，按北京时间含首尾。dailyBudget 和 today 仅平台可见 |
| /preview | 仍为 ids 数组，1–500 款。新增 missingFields（可补字段白名单）、material（材质代码）、unknownDimensions、verdicts、adopted、visionTaskId 和 chatEstimate、vectorEstimate（每次请求估价，空表示未知）。历史可追溯建议要同版主图、同品类和兼容二级类型。缺少可信版本的旧结果不能直接采纳 |
| /execute | 保留 adopt、missing、retry、recognize。vector 仅补当前版本及配置缺少的向量，用最新 taskId。fill 按商品传 suggestionTaskId 作为 taskId，另传 fields 非空子集，范围为 type、style、A–F、color、material、fabric、scene。示例 `{"action":"fill","items":[{"rspuId":"RSPU-…","taskId":"TASK-…","imageId":"IMG-…","revision":1,"fields":["material"]}]}`。只传字段名，服务端锁后重取建议、保护位、分类和原值。缺二级类型时须一并确认建议类型，无类型建议时先手选。人工确认或清空按 `/sixDimTags/A` 至 `/sixDimTags/F` 分别保护，历史 `/sixDimTags` 仍保护整组。仅投递任务的 processed 表示已提交，fill 和 adopt 表示已保存 |
| /feedback | item 使用与 fill 相同的版本标识，verdicts 为 1–12 个有建议的字段（type、style、color、material、fabric、scene、A–F）到 correct、incorrect、corrected 的映射。示例 `{"item":{"rspuId":"RSPU-…","taskId":"TASK-…","imageId":"IMG-…","revision":1},"verdicts":{"B":"incorrect"}}`。最后一次评价生效，判错或已修正项禁止再次采纳。成功返回 true，不编辑商品 |

复核与补跑约定如下。

- 预览和 Excel 清单中的 `status`、`taskId` 表示最近任务。`failed` 按当前主图及版本分别取最后一次视觉和向量尝试。最新任务为 done 时仍可能有其他失败步骤。用 `retryable`、`retryVision`、`retryVector` 判断重试范围。已有可复用建议时不因后续视觉失败重复发起识别。
- 向量任务不复制视觉建议。`suggestionTaskId`、`visionTaskId` 指向原视觉任务。较新的视觉尝试失败后，同版有效建议保留 `historical=true`，须人工选择。按批次查询 quality 只统计原视觉任务明确关联本人该批次已完成草稿的评价。仅复用商品、不具备任务来源证据的批次不计入该评价。
- 模拟模式禁止生成可用的商品识别建议。已有建议返回 `reviewBlocked=true` 时不可采纳或抽检。识别原文中有旧模拟标记的结果不会作为有效建议或已识别依据。
- 画册裁图使用单品图片建议接口时，后端从校验过的临时素材读取 `pdfTask`，按 pdf_entry 计入画册批次。单品建议只返回有 clear 或 inferred 依据的六维值，未知主色不返回。模型版本相同的旧 v2 临时建议无法区分模拟来源，不参与 v3 缓存命中。用户再次主动请求可能产生费用。

指标口径见[阶段 07 记录](../05-status/阶段07识别管理与验收.md)。尚无抽检时正确率未定义。按日、模型、来源、任务展示的费用分别汇总实报、未实报部分的估算和未知次数。预算拦截单列。

### 2026-12-22 阶段 07 第二批 · 画册、文字对照与字段反馈

**画册**　沿用 /api/v1/products/pdf-entry。定位只接受当前解析页面引用的原图或页图，不接受缩略图或旧素材。定位标识升级为 pdf-subject-v2，用户主动重新定位时旧缓存可能需要重算。返回的 subjects 保留标签、遮挡说明、理由与置信度，box 为经清洗和边缘恢复后的归一化选框。原图 matrix 前四项是 PDF 绘制矩阵的线性部分。非正交排版保留原始像素，按版面裁剪需选择页图。手调框不做二次扩张。相同页面、来源、旋转修正及整数像素框复用未过期的临时裁图，沿用首次裁剪版本。

**文字对照**　POST /api/v1/products/entry-tasks/{id}/book-text。需要平台人员同时具备 product:import 与 product:create，并通过账号、本人两份草稿、Excel 预览、PDF 授权版本、同厂及占用检查。先保存联合草稿。提交 `{"revision":3,"pdfRevision":2,"row":44,"candidates":["候选草稿UUID"]}`，原表行号为正整数，候选 1–12 个且不得重复。不可传客户资料、价格、提示词或候选正文。返回统一 Result，data 包含以下内容。

| 字段 | 含义 |
| --- | --- |
| status | review 表示待人工复核，none 表示有效响应明确无匹配，fallback 表示试点关闭、证据不足、预算或模型失败 |
| model、reason、cached | 配置的模型 ID、说明、是否复用本进程已校验结果 |
| matches | 每项含 candidate（输入名单内 UUID）、confidence（0–1）、reason、conflicts 字符串数组。名单外、重复或非法结果整次降级 |

画册任务的 drafts[].joined 表示候选是否已由某份工作表占用，不返回占用者标识。前端结合本批已保存的关联，排除其他工作表占用的候选、含报价或组合引用的候选及不可用草稿，再从规则排序中取前 12 项。手工核对仍展示原候选。服务端再次检查权限、版本和占用，冲突时返回业务错误，不发起模型调用。

Excel 仅取明确映射到允许字段的商品列，表头相符但未映射的列不会发出。工作表和画册均过滤分段联系方式、带单位的报价等敏感内容。所有状态均需人工决定是否关联。启用配置、费用与限制见[阶段 07 记录](../05-status/阶段07识别管理与验收.md)。

**AI 识别管理**　原 /api/v1/products/ai-review 权限、版本校验和字段保护继续有效。

- preview 新增 fieldSuggestions（字段到建议值数组）、fieldSaves（value、mode、at）、fieldEdits（value、kind、at）。mode 为 manual 或 automatic，kind 为 edited 或 cleared。仅显示有记录的字段。已有主档值不影响查看原建议。人工反馈可重评，禁止评价未知维度或没有建议的字段。
- feedback 最新评价为 incorrect 或 corrected 的项不可补全，整组采纳转人工。缺失且判错的二级类型也阻止补六维。评价不改主档。
- report.quality 统计有维护权限的商品在当前主图版本、一级品类下的各次原识别任务。更正二级类型后仍保留原评价，补跑副本和模拟结果不计入。当前建议及采纳资格仍校验二级类型。日期限定建议生成时间，北京时间含首尾。按模型、一级品类、字段汇总，可指定本人原批次。suggested、adopted、automatic、edited、cleared 分别为有建议快照、已保存、智能保存、后续修改、后续清空数。reviewed、correct、corrected 取最新明确评价。没有分母显示横线。
