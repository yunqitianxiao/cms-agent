package com.ylf.cms.content;

import com.ylf.cms.catalog.category.service.CategoryService;
import com.ylf.cms.common.constant.Perm;
import com.ylf.cms.common.result.ResultCode;
import com.ylf.cms.content.entity.CmsArticle;
import com.ylf.cms.content.enums.ArticleStatusEnum;
import com.ylf.cms.content.mapper.CmsArticleMapper;
import com.ylf.cms.content.service.impl.ArticleServiceImpl;
import com.ylf.cms.content.vo.ArticleVO;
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
 * 验收 ①：状态机。草稿直接审核通过必须被拒（40901），合法流转才放行。
 *
 * 用 Mockito 打桩 Mapper，不起 Spring 容器、不连 MySQL：
 * 这两条验收点考的是 Service 的判断分支，与数据库无关。
 */
@ExtendWith(MockitoExtension.class)
class ArticleStateMachineTest {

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

    @Test
    @DisplayName("验收①-1 草稿直接审核通过 -> 40901，且不产生任何更新")
    void auditDraftDirectlyIsRejected() {
        UserContext.set(user(1L, Perm.ARTICLE_AUDIT));
        when(articleMapper.selectById(1L)).thenReturn(article(1L, 7L, ArticleStatusEnum.DRAFT, 1));

        assertCode(() -> articleService.audit(1L, true, "看着不错"), ResultCode.INVALID_STATE);
        verify(articleMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("验收①-2 待审核 -> 审核通过 -> 已发布，写入审核人、审核意见、发布时间")
    void auditPendingPass() {
        UserContext.set(user(9L, Perm.ARTICLE_AUDIT));
        when(articleMapper.selectById(2L)).thenReturn(article(2L, 7L, ArticleStatusEnum.PENDING, 3));
        when(articleMapper.updateById(any())).thenReturn(1);

        articleService.audit(2L, true, "内容合规");

        ArgumentCaptor<CmsArticle> captor = ArgumentCaptor.forClass(CmsArticle.class);
        verify(articleMapper).updateById(captor.capture());
        CmsArticle update = captor.getValue();
        assertThat(update.getStatus()).isEqualTo(ArticleStatusEnum.PUBLISHED.getCode());
        assertThat(update.getVersion()).isEqualTo(3);
        assertThat(update.getAuditorId()).isEqualTo(9L);
        assertThat(update.getAuditOpinion()).isEqualTo("内容合规");
        assertThat(update.getPublishTime()).isNotNull();
    }

    @Test
    @DisplayName("验收①-3 驳回不填意见 -> 40000（参数缺失，不是状态非法）")
    void rejectWithoutOpinionIsBadRequest() {
        UserContext.set(user(9L, Perm.ARTICLE_AUDIT));
        when(articleMapper.selectById(3L)).thenReturn(article(3L, 7L, ArticleStatusEnum.PENDING, 1));

        assertCode(() -> articleService.audit(3L, false, "  "), ResultCode.BAD_REQUEST);
        verify(articleMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("验收①-4 已驳回 -> 可重新提交审核")
    void rejectedCanResubmit() {
        UserContext.set(user(7L, Perm.ARTICLE_SUBMIT));
        when(articleMapper.selectById(4L)).thenReturn(article(4L, 7L, ArticleStatusEnum.REJECTED, 2));
        when(articleMapper.updateById(any())).thenReturn(1);

        articleService.submit(4L);

        ArgumentCaptor<CmsArticle> captor = ArgumentCaptor.forClass(CmsArticle.class);
        verify(articleMapper).updateById(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ArticleStatusEnum.PENDING.getCode());
        assertThat(captor.getValue().getSubmitTime()).isNotNull();
    }

    @Test
    @DisplayName("验收①-5 待审核再提交 -> 40901（不能重复提交）")
    void submitPendingIsInvalid() {
        UserContext.set(user(7L, Perm.ARTICLE_SUBMIT));
        when(articleMapper.selectById(5L)).thenReturn(article(5L, 7L, ArticleStatusEnum.PENDING, 1));

        assertCode(() -> articleService.submit(5L), ResultCode.INVALID_STATE);
    }

    @Test
    @DisplayName("验收①-6 下架不填原因 -> 40000")
    void offlineWithoutReasonIsBadRequest() {
        UserContext.set(user(1L, Perm.ARTICLE_PUBLISH));

        assertCode(() -> articleService.offline(6L, ""), ResultCode.BAD_REQUEST);
        verify(articleMapper, never()).selectById(any());
    }

    @Test
    @DisplayName("验收①-7 已发布 -> 下架 -> 已下架，保留原因")
    void offlinePublished() {
        UserContext.set(user(1L, Perm.ARTICLE_PUBLISH));
        when(articleMapper.selectById(6L)).thenReturn(article(6L, 7L, ArticleStatusEnum.PUBLISHED, 4));
        when(articleMapper.updateById(any())).thenReturn(1);

        articleService.offline(6L, "涉嫌广告");

        ArgumentCaptor<CmsArticle> captor = ArgumentCaptor.forClass(CmsArticle.class);
        verify(articleMapper).updateById(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ArticleStatusEnum.OFFLINE.getCode());
        assertThat(captor.getValue().getOfflineReason()).isEqualTo("涉嫌广告");
    }

    @Test
    @DisplayName("验收①-8 已发布不允许编辑，已发布不允许删除（只能下架）")
    void publishedIsNotEditableNorDeletable() {
        UserContext.set(user(7L, Perm.ARTICLE_UPDATE_OWN, Perm.ARTICLE_DELETE_OWN));
        when(articleMapper.selectById(8L)).thenReturn(article(8L, 7L, ArticleStatusEnum.PUBLISHED, 1));

        com.ylf.cms.content.dto.ArticleUpdateDTO update = new com.ylf.cms.content.dto.ArticleUpdateDTO();
        update.setId(8L);
        update.setVersion(1);
        update.setTitle("改标题");
        update.setContent("改正文");
        update.setCategoryId(10L);

        assertCode(() -> articleService.update(update), ResultCode.INVALID_STATE);
        assertCode(() -> articleService.delete(8L), ResultCode.INVALID_STATE);
        verify(articleMapper, never()).deleteById(anyLong());
    }

    @Test
    @DisplayName("未发布的稿子对非作者按不存在处理（不泄露稿件存在）")
    void unpublishedDetailIsHiddenFromOthers() {
        ArticleVO draft = new ArticleVO();
        draft.setId(10L);
        draft.setAuthorId(7L);
        draft.setStatus(ArticleStatusEnum.DRAFT.getCode());
        when(articleMapper.selectVOById(10L)).thenReturn(draft);

        UserContext.set(user(1L, Perm.ARTICLE_READ));
        assertCode(() -> articleService.getById(10L), ResultCode.NOT_FOUND);

        // 作者本人能看到自己的草稿
        UserContext.set(user(7L, Perm.ARTICLE_READ));
        assertThat(articleService.getById(10L).getStatusDesc()).isEqualTo("草稿");
    }

    @Test
    @DisplayName("不存在的文章 -> 40400")
    void missingArticleIsNotFound() {
        UserContext.set(user(9L, Perm.ARTICLE_AUDIT));
        when(articleMapper.selectById(99L)).thenReturn(null);

        assertCode(() -> articleService.audit(99L, true, null), ResultCode.NOT_FOUND);
    }
}
