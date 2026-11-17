package com.ylf.cms.content;

import com.ylf.cms.catalog.category.service.CategoryService;
import com.ylf.cms.common.constant.Perm;
import com.ylf.cms.common.exception.BizException;
import com.ylf.cms.common.result.ResultCode;
import com.ylf.cms.content.dto.ArticleSaveDTO;
import com.ylf.cms.content.dto.ArticleUpdateDTO;
import com.ylf.cms.content.entity.CmsArticle;
import com.ylf.cms.content.enums.ArticleStatusEnum;
import com.ylf.cms.content.mapper.CmsArticleMapper;
import com.ylf.cms.content.service.impl.ArticleServiceImpl;
import com.ylf.cms.security.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static com.ylf.cms.content.ContentFixtures.article;
import static com.ylf.cms.content.ContentFixtures.assertCode;
import static com.ylf.cms.content.ContentFixtures.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 越权与分类校验。
 *
 * 权限分两层：Controller 上的 {@code @RequirePermission} 管"能不能调这类接口"，
 * Service 里的 isOwner 管"能不能动这一条数据"。这里覆盖第二层，
 * 以及"分类停用不允许发布"这条跨模块（M3）校验。
 */
@ExtendWith(MockitoExtension.class)
class ArticlePermissionTest {

    @Mock
    private CmsArticleMapper articleMapper;

    @Mock
    private CategoryService categoryService;

    @InjectMocks
    private ArticleServiceImpl articleService;

    @AfterEach
    void clearContext() {
        UserContext.clear();
    }

    private ArticleUpdateDTO updateDto(long id, int version) {
        ArticleUpdateDTO dto = new ArticleUpdateDTO();
        dto.setId(id);
        dto.setVersion(version);
        dto.setTitle("别人想改我的稿");
        dto.setContent("正文");
        dto.setCategoryId(10L);
        return dto;
    }

    @Test
    @DisplayName("编辑他人稿件 -> 40301（没有 article:update:any）")
    void cannotUpdateOthersArticle() {
        UserContext.set(user(1L, Perm.ARTICLE_UPDATE_OWN));
        when(articleMapper.selectById(5L)).thenReturn(article(5L, 7L, ArticleStatusEnum.DRAFT, 1));

        assertCode(() -> articleService.update(updateDto(5L, 1)), ResultCode.NOT_OWNER);
        verify(articleMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("删除他人稿件 -> 40301")
    void cannotDeleteOthersArticle() {
        UserContext.set(user(1L, Perm.ARTICLE_DELETE_OWN));
        when(articleMapper.selectById(6L)).thenReturn(article(6L, 7L, ArticleStatusEnum.DRAFT, 1));

        assertCode(() -> articleService.delete(6L), ResultCode.NOT_OWNER);
        verify(articleMapper, never()).deleteById(anyLong());
    }

    @Test
    @DisplayName("持有 article:update:any 的管理员可以改他人稿件")
    void adminCanUpdateOthersArticle() {
        UserContext.set(user(1L, Perm.ARTICLE_UPDATE_ANY));
        when(articleMapper.selectById(7L)).thenReturn(article(7L, 7L, ArticleStatusEnum.DRAFT, 2));
        when(articleMapper.updateById(any())).thenReturn(1);

        articleService.update(updateDto(7L, 2));

        verify(articleMapper).updateById(any());
    }

    @Test
    @DisplayName("没有审核权限 -> 40300（不是 40301，先卡接口级权限）")
    void auditRequiresPermission() {
        UserContext.set(user(7L, Perm.ARTICLE_SUBMIT));

        assertCode(() -> articleService.audit(1L, true, null), ResultCode.FORBIDDEN);
        verify(articleMapper, never()).selectById(any());
    }

    @Test
    @DisplayName("没有发布权限不能下架 -> 40300")
    void offlineRequiresPermission() {
        UserContext.set(user(7L, Perm.ARTICLE_SUBMIT));

        assertCode(() -> articleService.offline(1L, "违规"), ResultCode.FORBIDDEN);
    }

    @Test
    @DisplayName("创建到停用/不存在的分类 -> 40000，且不落库")
    void createRequiresEnabledCategory() {
        UserContext.set(user(7L, Perm.ARTICLE_CREATE));
        when(categoryService.requireEnabled(99L))
                .thenThrow(new BizException(ResultCode.BAD_REQUEST, "该分类已停用，不能用于发布"));

        ArticleSaveDTO dto = new ArticleSaveDTO();
        dto.setTitle("新稿");
        dto.setContent("正文");
        dto.setCategoryId(99L);

        assertCode(() -> articleService.create(dto), ResultCode.BAD_REQUEST);
        verify(articleMapper, never()).insert(any());
    }

    @Test
    @DisplayName("正常创建：状态固定草稿、version=0、作者取登录态（客户端传不了状态）")
    void createForcesDraft() {
        UserContext.set(user(7L, Perm.ARTICLE_CREATE));
        when(categoryService.requireEnabled(anyLong())).thenReturn(null);

        ArticleSaveDTO dto = new ArticleSaveDTO();
        dto.setTitle("新稿");
        dto.setContent("正文");
        dto.setCategoryId(10L);

        articleService.create(dto);

        ArgumentCaptor<CmsArticle> captor = ArgumentCaptor.forClass(CmsArticle.class);
        verify(articleMapper).insert(captor.capture());
        CmsArticle saved = captor.getValue();
        assertThat(saved.getStatus()).isEqualTo(ArticleStatusEnum.DRAFT.getCode());
        assertThat(saved.getVersion()).isZero();
        assertThat(saved.getAuthorId()).isEqualTo(7L);
    }

    @Test
    @DisplayName("未登录创建 -> 40100")
    void createRequiresLogin() {
        ArticleSaveDTO dto = new ArticleSaveDTO();
        dto.setTitle("新稿");
        dto.setContent("正文");
        dto.setCategoryId(10L);

        assertCode(() -> articleService.create(dto), ResultCode.UNAUTHORIZED);
    }
}
