# M2 内容模块 · 接口文档

> 模块负责人：王楚（M2 内容/文章）　最后更新：2026-11-18
> 代码位置：`agent-boot/src/main/java/com/ylf/cms/content/`
> 本文只写已实现并跑过测试的接口。错误码、权限码一律照 `ResultCode`、`Perm` 常量抄，未新增枚举值。

## 一、通用约定

- 前缀统一 `/api/articles`，全部为 JSON 接口；写操作要求已登录（Session 中的 `LoginUser`）。
- 返回统一包 `Result<T>`：

| 字段 | 含义 |
|---|---|
| `code` | 0 成功，其余为业务错误码 |
| `message` | 提示文案，可直接给用户看 |
| `data` | 业务数据，可能为 `null` |

- 分页返回 `Result<PageResult<T>>`，其中 `PageResult` 含 `total` / `pageNum` / `pageSize` / `pages` / `records`。
- 分页入参来自 `PageQuery`：`pageNum`（默认 1，≥1）、`pageSize`（默认 10，1~200）。
- 接口级权限由 `@RequirePermission` 切面校验：注解里多个权限码之间是 **Any** 关系（持有其一即可）。越权返回 `40300`；数据级"不是本人"由 Service 判，返回 `40301`。

## 二、文章状态机

| 状态码 | 中文 | 允许的下一步 |
|---|---|---|
| `DRAFT` | 草稿 | 编辑、删除、提交审核 |
| `PENDING` | 待审核 | 审核通过 → `PUBLISHED`；审核驳回 → `REJECTED` |
| `PUBLISHED` | 已发布 | 下架 → `OFFLINE`（不可编辑、不可删除） |
| `REJECTED` | 已驳回 | 编辑、删除、重新提交 |
| `OFFLINE` | 已下架 | 不可编辑、不可删除、不可再发布 |

两条硬规则：

1. **草稿不能直接审核通过**，必须走"提交审核"再审；跳级返回 `40901`。
2. **驳回必须带意见、下架必须带原因**，缺了返回 `40000`（参数缺失），与"状态不允许"的 `40901` 区分开。

## 三、接口清单

### 1. 新建草稿

`POST /api/articles`　权限：`article:create`

请求体（`ArticleSaveDTO`）：

| 字段 | 类型 | 必填 | 约束 |
|---|---|---|---|
| `title` | string | 是 | 非空，≤200 字 |
| `summary` | string | 否 | ≤500 字 |
| `content` | string | 是 | 非空 |
| `categoryId` | long | 是 | 必须存在且启用 |

返回 `Result<Long>`：新文章 id。

说明：状态、作者、version 全部服务端决定——新建一定是 `DRAFT`、`version=0`、`authorId` 取当前登录人。DTO 里没有 status 字段，客户端无法"自己发布"。

主要错误：`40000` 分类不存在/已停用（M3 `requireEnabled` 抛出）、`40100` 未登录。

### 2. 文章详情

`GET /api/articles/{id}`　权限：`article:read`

返回 `Result<ArticleVO>`。

说明：未发布（草稿/待审/驳回/下架）的稿子，非作者本人访问按"不存在"处理，返回 `40400`，不泄露"该 id 有稿子"。

### 3. 分页列表

`GET /api/articles`　权限：`article:read`

查询参数（`ArticleQueryDTO`，继承分页参数）：

| 参数 | 类型 | 说明 |
|---|---|---|
| `pageNum` / `pageSize` | long | 见通用约定 |
| `title` | string | 标题模糊匹配 |
| `status` | string | `DRAFT`/`PENDING`/`PUBLISHED`/`REJECTED`/`OFFLINE`，不传为全部 |
| `categoryId` | long | 分类筛选，服务端自动展开"本分类 + 所有子孙分类" |
| `authorId` | long | 只看某作者（"我的文章"入口） |

返回 `Result<PageResult<ArticleVO>>`。

说明：`authorName`、`categoryName` 由一条 SQL 联查 `sys_user`、`cms_category` 得出，不逐行回查；总数由分页插件按同一 WHERE 自动 count，一次翻页最多 2 条 SQL（验收④）。
`categoryIds` 是服务端内部字段（`@JsonIgnore`），前端传不进来，避免绕开分类树约束。

### 4. 编辑

`PUT /api/articles/{id}`　权限：`article:update:own` 或 `article:update:any`

请求体（`ArticleUpdateDTO` = `ArticleSaveDTO` + 下列两字段）：

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `id` | long | 是 | 必须与路径 id 一致，否则 `40000` |
| `version` | int | 是 | 详情里拿到的版本号，用于乐观锁 CAS |

返回 `Result<Void>`。

主要错误：

- `40000` 路径 id 与请求体 id 不一致 / 缺 version；
- `40301` 改他人稿件（无 `update:any`）；
- `40901` 当前状态不可编辑（`PENDING` / `PUBLISHED` / `OFFLINE`）；
- `40900` 版本冲突——两个人同时打开编辑页，后提交的那个失败，前端应提示"内容已被他人修改，请刷新"。

### 5. 删除

`DELETE /api/articles/{id}`　权限：`article:delete:own` 或 `article:delete:any`

返回 `Result<Void>`。

说明：只有 `DRAFT` / `REJECTED` 可删；`PUBLISHED` 只能下架（有阅读量的稿子不该被一条 DELETE 抹掉）。逻辑删除，库里置 `deleted=1`。

主要错误：`40301` 删他人稿件、`40901` 状态不允许、`40400` 不存在。

### 6. 提交审核

`POST /api/articles/{id}/submit`　权限：`article:submit`

返回 `Result<Void>`。`DRAFT` / `REJECTED` → `PENDING`，同时记录 `submitTime`。

主要错误：`40301` 提交他人稿件、`40901` 当前状态不能提交（已在待审 / 已发布 / 已下架）。

### 7. 审核

`POST /api/articles/{id}/audit?pass={true|false}&opinion={意见}`　权限：`article:audit`

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `pass` | boolean | 是 | true 通过、false 驳回 |
| `opinion` | string | 驳回时必填 | 审核意见 |

返回 `Result<Void>`。通过 → `PUBLISHED` 并记 `publishTime`；驳回 → `REJECTED` 并落意见。

主要错误：`40000` 驳回未填意见、`40901` 稿件不在待审状态（含"草稿直接审核"）。

### 8. 下架

`POST /api/articles/{id}/offline?reason={原因}`　权限：`article:publish`

返回 `Result<Void>`。`PUBLISHED` → `OFFLINE`。

主要错误：`40000` 未填原因、`40901` 非已发布状态。

### 9. 作者稿件计数（给 M1 用）

`GET /api/articles/count?authorId={id}`　权限：`article:read`

返回 `Result<Long>`：该账号名下 **未删除且未被驳回** 的稿件数。

说明：这是 M1 删除账号前的守卫口径。返回 >0 时 M1 应拒绝删除并返回 `40903`（`IN_USE`）。口径排除 `REJECTED`，是为了让"作者自己不要了的稿子"不把账号永久钉住。

### 10. 工作台统计

`GET /api/articles/workbench`　权限：`article:read`

返回 `Result<ArticleWorkbenchVO>`：

| 字段 | 类型 | 说明 |
|---|---|---|
| `total` | long | 当前作者名下未删除稿件总数 |
| `statusCounts` | map | key 为全部 5 个状态码，库里没出现的补 0 |

说明：一条 `GROUP BY status` 出全部分组，不在 Java 里按状态循环查库；作者取当前登录人，不能查别人。

## 四、ArticleVO 字段

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | long | 主键 |
| `title` / `summary` / `content` | string | 内容 |
| `authorId` | long | 作者 id |
| `authorName` | string | 作者昵称（联查得出，不返回登录账号） |
| `categoryId` / `categoryName` | long / string | 分类 |
| `status` / `statusDesc` | string | 状态码 / 中文描述 |
| `version` | int | 乐观锁版本，编辑时回传 |
| `viewCount` | int | 阅读量 |
| `submitTime` / `publishTime` / `createTime` / `updateTime` | datetime | 时间戳 |

## 五、错误码（仅列 M2 会返回的）

| 码 | 常量 | 场景 |
|---|---|---|
| 0 | `SUCCESS` | 成功 |
| 40000 | `BAD_REQUEST` | 参数缺失/非法、分类停用、路径与体 id 不一致、驳回缺意见、下架缺原因 |
| 40100 | `UNAUTHORIZED` | 未登录 |
| 40300 | `FORBIDDEN` | 没有该接口的权限码 |
| 40301 | `NOT_OWNER` | 不是本人稿件且无 `any` 权限 |
| 40400 | `NOT_FOUND` | 稿件不存在，或未发布稿对非作者隐藏 |
| 40900 | `CONFLICT` | 乐观锁版本冲突 |
| 40901 | `INVALID_STATE` | 当前状态不允许该动作（含草稿直接审核） |
| 40903 | `IN_USE` | 由 M1 在删除账号时返回，M2 提供 `count` 作为判断依据 |
| 50000 | `INTERNAL` | 未预期异常 |

## 六、与其他模块的边界

- **M1（用户/权限）**：M2 只读 `sys_user` 取昵称；账号删除前调用 `GET /api/articles/count` 判断是否 `IN_USE`。M2 不实现账号删除。
- **M3（分类）**：M2 不直连 `cms_category` 写数据，分类存在性/启用状态/子孙展开全部走 `CategoryService`，口径只维护一处。
- **M4（智能体）**：可直接调用上述只读接口（详情、列表、工作台）做卡片数据源，写操作仍受权限切面约束。
