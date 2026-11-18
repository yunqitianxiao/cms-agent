# M2 AI 使用日志

按天记录：做了什么、为什么这么做、卡在哪里、怎么解决的。

## D1 · 2026-11-12 · 内容模块骨架与数据层

**做了什么**：
- 读 main 现状：单模块 `cms-agent`、`schema.sql` 已含 `cms_article`/`cms_category`、`MybatisPlusConfig` 已配分页+乐观锁、`AuditMetaObjectHandler` 已配审计字段填充；
- 落地 M2 数据层：`content/entity/CmsArticle`、`content/enums/ArticleStatusEnum`、`content/vo/ArticleVO`、`content/mapper/CmsArticleMapper`（`@Mapper`）、`resources/mapper/CmsArticleMapper.xml`（详情联查）；
- 补 `docs/M2-计划.md`（7 天安排）与本日志。

**为什么**：
- M2 原先自建的是 Maven 多模块工程（自包含伪 M1/M3 便于独立跑），但小组共享的 main 是**单模块 + 包结构**，且 M1（登录/用户/权限）已由 M4 实现。为不覆盖他人 pom/README、不让伪 M1 与真 M1 打架，M2 改为**只交 content 包**、复用 main 的公共层与登录态；
- 状态字段以表为准：表是 `VARCHAR(16)` 且含 `REJECTED`，M2 原设计的 `Integer` 数字码（0/1/2/3）必须改成字符串枚举，否则与 M1 建的表对不上、与 M3 前台联调时口径也不一致；
- 联查 SQL 放 XML 并从第一版就用 LEFT JOIN 带出作者昵称/分类名，后面分页直接复用同一套列，不返工。

**卡点**：
- 结构冲突：M2 多模块 vs main 单模块，`pom.xml`/`README.md` 同名会互相覆盖 → 决定 M2 只在 main 上新增 `content` 包与 `resources/mapper`，不动根文件；
- 字段差异：main 表有 `summary/auditor_id/audit_opinion/audit_time/submit_time/publish_time/offline_reason/view_count/create_by/update_by`，M2 原实体没有 → 按表补齐 10 个字段，`status` 从 `Integer` 改为 `String`；
- Mapper 注册方式：main 用 `@Mapper` 注解而非启动类 `@MapperScan`（根包扫描会把 Service 接口误注册成 Mapper，启动期报 Invalid bound statement）→ M2 Mapper 同样只标 `@Mapper`；
- XML 必须放 `src/main/resources/mapper`（`mapper-locations: classpath*:/mapper/**/*.xml`），放在 java 目录下打包不会进 classes，运行期"Invalid bound statement"。

## D2 · 2026-11-13 · 文章 DTO 与 Service 契约

**做了什么**：
- `content/dto`：`ArticleSaveDTO`（标题/摘要/正文/分类，**不含 status**）、`ArticleUpdateDTO`（继承前者 + id + version 必填）、`ArticleQueryDTO`（继承 common 的 `PageQuery`，含 title/status/categoryId/authorId + 内部 `categoryIds`）；
- `content/service/ArticleService`：9 个方法的接口契约（创建/详情/分页/编辑/删除/提交审核/审核/下架/按作者计数）；
- 编译（JDK11）通过后提交，日期按 7 天计划记为 11-13。

**为什么**：
- 分页参数直接继承 main 的 `PageQuery`，pageSize≤200 的校验只维护一处，不各模块各写一套；
- 状态字段不进 DTO：状态只能由服务端按动作推导，客户端能传状态就等于能自己发布；
- `version` 在契约层强制必填，缺了直接 400——不传 version 等于放弃并发保护，不能静默放过；
- `categoryIds` 标 `@JsonIgnore`：前端只传 categoryId，子分类展开由服务端做，防止传一个跨父分类的任意 id 集合绕开分类树约束。

**卡点**：
- `ArticleUpdateDTO` 继承 `ArticleSaveDTO` 时 Lombok 的 `@Data` 不会自动带上父类字段的 equals/hashCode → 加 `@EqualsAndHashCode(callSuper = true)`，否则比较两个 DTO 会漏掉父类字段；
- 校验注解用 `javax.validation`（main 是 Spring Boot 2.x + JDK11，不是 jakarta），依赖走 main 已有的 spring-boot-starter-validation。

## D3 · 2026-11-14 · 状态机与乐观锁

**做了什么**：
- `content/service/impl/ArticleServiceImpl`：实现全部 9 个方法；
- 状态流转统一走 `transition(existing, target, extraFields)`：带 version 做 CAS，受影响行数为 0 抛 40900；
- 越权判断：作者本人可编辑/删除/提交自己的稿子，管理级操作校验 `Perm.ARTICLE_UPDATE_ANY/DELETE_ANY/SUBMIT/AUDIT/PUBLISH`，越权 40301；
- 未发布详情对外按"不存在"处理（40400），不泄露"该 id 有稿子"；
- 提交时将计划日期记为 11-14。

**为什么**：
- 状态机、乐观锁、越权三件事都收在 Service：Controller 只接收参数与权限注解，以后加定时任务/工具调用也走同一套规则；
- 所有"读-改-写"都经 `transition` 或显式带 version 的 `updateById`，避免某处漏 setVersion 让乐观锁形同虚设；
- 草稿/驳回才允许编辑与删除，已发布只能下架——这是验收用例 ①（草稿直接审核通过 → 40901）的实现依据。

**卡点**：
- 分页在 D3 先做单表分页（`selectPage + toVO`），作者昵称/分类名暂空：一开始想直接在 D3 里逐条补名字，但那正是 N+1，决定留到 D4 用联查一次解决，D3 只保证"分页+count 两条 SQL"的骨架；
- `selectCount` 在 MP 3.5.x 返回 `Long` 而非 `int`，`countByAuthor` 返回类型定为 `long`，注意 null 兜底；
- 审核驳回必须带意见、下架必须带原因，缺了给 40000 而不是 40901——这两者是"参数缺失"而非"状态不允许"，错误码区分开便于前端提示。

## D4 · 2026-11-15 · 分页联查与分类校验

**做了什么**：
- 接入 M3 的 `CategoryService`：`create`/`update` 走 `requireEnabled` 校验分类存在且启用；`page` 用 `descendantIds` 把所选分类连同子孙展开成 `categoryIds`；
- 分页改为一条 LEFT JOIN 联查 `sys_user` + `cms_category`（`selectPageVO`），作者昵称/分类名随数据一次带出；总数由 MP 分页插件按同一 WHERE 自动 count，整条链路最多 2 条 SQL；
- Mapper 声明 `selectPageVO`（Page 参数 + List 返回），XML 动态条件：title LIKE、status eq、categoryIds IN、authorId eq。

**为什么**：
- 分类树口径（停用/层级/子孙）只由 M3 维护一处，M2 不直连 `cms_category` 表，避免两边各写一套父子展开；
- 不逐行补作者/分类名——那是 N+1，列表翻页 SQL 数会随行数增长；联查一次出全；
- `categoryIds` 在 Service 内部生成并标 `@JsonIgnore`，前端只传 categoryId，传不进跨父分类的任意 id 集合。

**卡点**：
- Mapper 分页方法返回 List 而非 Page：records 回填到 Page 参数对象上，Service 里把 List 直接赋给 Page 编译报错；改为先 new Page、调方法、再取 `page.getRecords()`；
- 远程 main 在 D3 之后被 M3 推了 catalog 包（`5459378`），worktree 先 ff-only 同步再改代码，避免覆盖他人分类实现；
- 分类停用/不存在的错误码复用 M3 `requireEnabled` 抛的 BAD_REQUEST(40000)，M2 不另造错误码，`ResultCode` 表不扩展。

## D5 · 2026-11-16 · 接口层与权限

**做了什么**：
- 新增 `content/controller/ArticleController`：`@RestController` + `@RequestMapping("/api/articles")`，对应 Service 全部 9 个能力，外加工作台统计接口；统一包 `Result<T>`，分页返回 `Result<PageResult<ArticleVO>>`；
- 工作台 `GET /api/articles/workbench`：取 `UserContext.require()` 当前登录作者，返回各状态条数 + 稿件总数；
- 数据层补一条分组统计：Mapper 新增 `countGroupByAuthor(authorId)`，XML 按 `status` 分组 `COUNT(*)`；Service 新增 `workbench()`；配套 `ArticleStatusCountRow`（Mapper 返回形状）与 `ArticleWorkbenchVO`（对外契约）。

**为什么**：
- Controller 只做接收入参、挂接口级权限注解、包统一返回；状态机、乐观锁、越权判断仍全部收在 Service，HTTP 之外的调用（定时任务、迁移工具）走同一套规则；
- 工作台每个数字都追到一条真实 SQL（`countGroupByAuthor`），按作者过滤未删除稿件，不返回写死常量；枚举里有、库里没出现的状态由 Service 补 0，前端拿到的 map 键是确定的；
- 校验沿用 main 已有的 `spring-boot-starter-validation`，`@Valid` + DTO 上的校验注解，不新增依赖、不新增错误码。

**卡点**：
- own/any 权限划分：编辑、删除两类接口同时放行 `ARTICLE_UPDATE_OWN/ANY`、`ARTICLE_DELETE_OWN/ANY`；切面只管"能不能碰这类接口"，"是不是本人数据"由 Service 再判一次（`checkWritableBy`/`delete`/`submit` 内的 owner 判断）。提交审核用 `ARTICLE_SUBMIT`、审核用 `ARTICLE_AUDIT`、下架用 `ARTICLE_PUBLISH`；权限码全部取自 `Perm` 常量，不自造；
- workbench 统计 SQL：一条 `GROUP BY status` 出全部分组，不在 Java 里按状态循环 count，避免 N 次查库；总数为各分组合计，口径与列表/详情一致（未删除）；
- CRLF 噪声排查：工作区 12 个 `M` 文件经 HEAD blob / 索引 / 工作区三向哈希比对完全一致、`git diff --stat` 为空，属行尾导致的假修改；`core.autocrlf=true`，若对它们 `git add` 会触发 CRLF→LF 重归一化成整文件全增全删。因此提交时禁用 `git add -A` / `git add .`，只对真实新增/改动文件逐个显式 `add`，提交前用 `git diff --cached --stat` 自检没有整文件噪声；
- 网络：本次直连与本地代理（7897）到 GitHub 均 SSL/TLS 握手失败，远程 main 的 ff-only 同步与最终推送受阻，本地代码与编译结果已落盘，待网络恢复后再 fetch/ff 与 push（不 force）。

## D6 · 2026-11-17 · 测试与四项验收

**做了什么**：
- 新增 `src/test/java/com/ylf/cms/content` 6 个测试类共 36 个用例，全部纯 Mockito 单测（不起 Spring、不连库）：
  - `ContentFixtures`：统一造 `LoginUser`/`CmsArticle`，`catchBiz` + `assertCode` 断言业务错误码；
  - `ArticleStateMachineTest`（10）：草稿直接审核→40901、待审通过→发布、驳回缺意见→40000、驳回后重提、重复提交→40901、下架缺原因→40000、下架成功、已发布不可编辑/删除、未发布对外按不存在、404；
  - `ArticleOptimisticLockTest`（3）：同 version 第二次提交→40900（验②）、状态流转 CAS 失败→40900、流转 version 取自库而非入参；
  - `ArticlePageQueryTest`（4）：一页 20 条只触发一次 `selectPageVO`（验④，无 N+1）、作者/分类名与 `statusDesc` 直出、分类过滤展开子孙、无分类不查树；
  - `ArticleAuthorGuardTest`（6）：`countByAuthor` 正常计数与 null→0、计数口径排除 `REJECTED`（验③的 M2 侧）、工作台缺失状态补 0、按当前登录作者过滤、未登录→40100；
  - `ArticlePermissionTest`（8）：改/删他人稿件→40301、`ANY` 权限放行、审核/下架缺权限→40300、创建到停用分类→40000 且不落库、创建强制草稿 + version=0 + 作者取登录态、未登录→40100；
  - `ArticleControllerTest`（5）：路径 id 与请求体 id 不一致→40000 且不进 Service、一致则透传、反射断言 10 个入口全部挂 `@RequirePermission`、根路径 `/api/articles`、审核/下架/增删改的权限码与 `Perm` 常量对齐。
- 新增 `scripts/verify-content.sh`：设好 `JAVA_HOME` 后一条命令跑完上述 36 个用例并打印四项验收到用例的映射。
- 实测：JDK11 + Maven 3.9.6 下 `mvn test` 全库 86 个用例通过（1 个原有的 DB 用例按设计跳过），`scripts/verify-content.sh` 输出 BUILD SUCCESS。

**为什么**：
- 四项验收本质是"错误码契约"和"SQL 条数"，用 Mockito 直接盯 Service 的入参与 Mapper 调用次数，比起容器连库更稳、任何机器都能复现，CI 里也不会因为没库而跳过；
- 验收③的删除动作在 M1，M2 只交付"该账号还有没有稿件"这个计数。测试只断言 M2 的口径（排除已驳回、null 归零），不假装验证过 M1 的 40903 联动；
- Controller 的权限注解用反射批量断言：漏标一个接口时切面不拦，但拿有权限的账号手工调接口照样通，只有结构断言能拦住这类缺口；
- 分页无 N+1 用"调用次数"断言而不是数 SQL 日志：一次 `selectPageVO` = 一条联查 + MP 插件自动 count，行数再多也不会多查。

**卡点**：
- 首次 `mvn test` 卡在依赖：本机 `~/.m2` 只有编译期依赖，`spring-boot-starter-test`、surefire 2.22.2 全缺，离线模式直接失败；配国内镜像后补齐，之后可离线复跑；
- `LambdaQueryWrapper` 在纯单测里抛 `can not find lambda cache for this entity`——没有 `SqlSessionFactory` 时 MP 不会建列名缓存。处理：`@BeforeAll` 里用 `TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), CmsArticle.class)` 手动登记表信息，wrapper 才能解析出 `author_id` / `status <>`；
- `BaseMapper.deleteById` 在 MP 3.5.x 有两个重载（`Serializable` / `T`），`any()` 匹配不上，改 `anyLong()`；
- `PageResult.of` 只接 `IPage`，测试里用 `thenAnswer` 往入参 `Page` 回填 records 来模拟分页插件，避免为了测试改生产签名。

## D7 · 2026-11-18 · 接口文档与验收记录

**做了什么**：
- `docs/M2-api.md`：10 个接口的入参/出参/错误码/权限码，状态机表与"草稿不能直接审核、驳回要意见、下架要原因"三条硬规则；DTO 字段表照 `ArticleSaveDTO`/`ArticleUpdateDTO` 逐字段列，错误码只列 M2 真会返回的那几个；
- `docs/M2-验收记录.md`：四项验收逐条写"验什么 / 怎么验 / 实测输出 / 结论"，附 `mvn test` 与 `verify-content.sh` 的真实输出，以及未做的部分（M1 侧 40903 联调、`EXPLAIN` 执行计划）；
- `README.md`：补 M2 章节（状态机、乐观锁、联查、权限两层），测试类数量从 11 改为 17，验证脚本清单加 `verify-content.sh`。

**为什么**：
- 文档给前端和 M4 对接用，字段名、错误码一律照代码与 `ResultCode`/`Perm` 常量抄，不另立口径，避免文档和实现对不上；
- 验收记录写"实测到什么程度"，验收③只验了 M2 侧的计数，就明写"40903 待 M1 联调"，不把单测通过写成端到端通过；
- SQL 形状从 `CmsArticleMapper.xml` 原样摘（含 `AS authorName` 这种驼峰别名和两个 `LEFT JOIN` 上的 `deleted = 0`），不凭印象画。

**卡点**：
- 验收③的删除动作在 M1，端到端 `DELETE /api/users/2 → 40903` 需要 M1 接口连库启动，本次没跑，记录里标为遗留；
- 验收④的 `EXPLAIN` 同样需要连库；单测能证明"Mapper 联查只调用一次"，但证明不了执行计划走了索引，两者在记录里分开写；
- 目录结构已在 `5dbae82` 翻转到 `agent-boot/`，本次所有改动都落在这个子工程下，根目录的 Spring MVC 主系统与 `course-report/` 一行未动。