package com.ylf.cms.content.controller;

import com.ylf.cms.common.annotation.RequirePermission;
import com.ylf.cms.common.constant.Perm;
import com.ylf.cms.common.exception.BizException;
import com.ylf.cms.common.result.PageResult;
import com.ylf.cms.common.result.Result;
import com.ylf.cms.common.result.ResultCode;
import com.ylf.cms.content.dto.ArticleQueryDTO;
import com.ylf.cms.content.dto.ArticleSaveDTO;
import com.ylf.cms.content.dto.ArticleUpdateDTO;
import com.ylf.cms.content.service.ArticleService;
import com.ylf.cms.content.vo.ArticleVO;
import com.ylf.cms.content.vo.ArticleWorkbenchVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;

/**
 * 文章接口层（M2）。
 *
 * Controller 只做三件事：接收入参、挂接口级权限注解、把结果包成统一 Result。
 * 状态机、乐观锁、越权判断全部收在 Service，HTTP 入口之外的调用（定时任务、
 * 数据迁移工具）走同一套规则，不在 Controller 里另写业务判断。
 */
@RestController
@RequestMapping("/api/articles")
@RequiredArgsConstructor
public class ArticleController {

    private final ArticleService articleService;

    /** 新建草稿，返回新文章 id */
    @PostMapping
    @RequirePermission(Perm.ARTICLE_CREATE)
    public Result<Long> create(@Valid @RequestBody ArticleSaveDTO dto) {
        return Result.ok(articleService.create(dto));
    }

    /** 文章详情（含作者昵称、分类名），未发布稿非本人按不存在处理 */
    @GetMapping("/{id}")
    @RequirePermission(Perm.ARTICLE_READ)
    public Result<ArticleVO> getById(@PathVariable Long id) {
        return Result.ok(articleService.getById(id));
    }

    /** 分页列表：标题/状态/分类/作者筛选，分类自动展开子孙分类 */
    @GetMapping
    @RequirePermission(Perm.ARTICLE_READ)
    public Result<PageResult<ArticleVO>> page(@Valid ArticleQueryDTO query) {
        return Result.ok(articleService.page(query));
    }

    /** 编辑内容：路径 id 与请求体 id 不一致直接 40000；状态可编辑 + 乐观锁 CAS 在 Service 校验 */
    @PutMapping("/{id}")
    @RequirePermission({Perm.ARTICLE_UPDATE_OWN, Perm.ARTICLE_UPDATE_ANY})
    public Result<Void> update(@PathVariable Long id, @Valid @RequestBody ArticleUpdateDTO dto) {
        if (dto.getId() != null && !dto.getId().equals(id)) {
            throw new BizException(ResultCode.BAD_REQUEST, "路径 id 与请求体 id 不一致");
        }
        articleService.update(dto);
        return Result.ok();
    }

    /** 删除：仅作者可删草稿/已驳回；有阅读量的已发布文章只能下架不能删 */
    @DeleteMapping("/{id}")
    @RequirePermission({Perm.ARTICLE_DELETE_OWN, Perm.ARTICLE_DELETE_ANY})
    public Result<Void> delete(@PathVariable Long id) {
        articleService.delete(id);
        return Result.ok();
    }

    /** 提交审核：草稿/已驳回 -> 待审核 */
    @PostMapping("/{id}/submit")
    @RequirePermission(Perm.ARTICLE_SUBMIT)
    public Result<Void> submit(@PathVariable Long id) {
        articleService.submit(id);
        return Result.ok();
    }

    /** 审核：待审核 -> 已发布 / 已驳回；驳回必须填写意见 */
    @PostMapping("/{id}/audit")
    @RequirePermission(Perm.ARTICLE_AUDIT)
    public Result<Void> audit(@PathVariable Long id,
                              @RequestParam("pass") boolean pass,
                              @RequestParam(value = "opinion", required = false) String opinion) {
        articleService.audit(id, pass, opinion);
        return Result.ok();
    }

    /** 下架：已发布 -> 已下架；必须填写原因 */
    @PostMapping("/{id}/offline")
    @RequirePermission(Perm.ARTICLE_PUBLISH)
    public Result<Void> offline(@PathVariable Long id,
                                @RequestParam("reason") String reason) {
        articleService.offline(id, reason);
        return Result.ok();
    }

    /** 统计某作者名下"未删除且未被驳回"的稿件数，供删除账号前做守卫 */
    @GetMapping("/count")
    @RequirePermission(Perm.ARTICLE_READ)
    public Result<Long> countByAuthor(@RequestParam("authorId") Long authorId) {
        return Result.ok(articleService.countByAuthor(authorId));
    }

    /** 工作台：当前登录作者自己名下各状态稿件条数 + 总数，数据库实时分组统计 */
    @GetMapping("/workbench")
    @RequirePermission(Perm.ARTICLE_READ)
    public Result<ArticleWorkbenchVO> workbench() {
        return Result.ok(articleService.workbench());
    }
}
