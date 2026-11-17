package com.ylf.cms.content;

import com.ylf.cms.catalog.category.service.CategoryService;
import com.ylf.cms.common.constant.Perm;
import com.ylf.cms.common.result.ResultCode;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验收 ②：乐观锁并发冲突。
 *
 * 数据库层面 version 自增由 MP 的 OptimisticLockerInnerInterceptor 生成
 * {@code UPDATE ... WHERE id = ? AND version = ?}；这里模拟"第二个请求拿到 0 行"，
 * 验证 Service 必须把它翻译成 40900，而不是静默当成成功。
 */
@ExtendWith(MockitoExtension.class)
class ArticleOptimisticLockTest {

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
        dto.setTitle("新标题");
        dto.setContent("新正文");
        dto.setCategoryId(10L);
        return dto;
    }

    @Test
    @DisplayName("验收②-1 两个请求用同一 version 编辑：先到的成功，后到的 40900")
    void secondWriterWithSameVersionConflicts() {
        UserContext.set(user(7L, Perm.ARTICLE_UPDATE_OWN));
        when(articleMapper.selectById(1L)).thenReturn(article(1L, 7L, ArticleStatusEnum.DRAFT, 1));
        // 同一个 version 的第一次更新命中 1 行，第二次命中 0 行
        when(articleMapper.updateById(any())).thenReturn(1, 0);

        articleService.update(updateDto(1L, 1));

        assertCode(() -> articleService.update(updateDto(1L, 1)), ResultCode.CONFLICT);

        ArgumentCaptor<CmsArticle> captor = ArgumentCaptor.forClass(CmsArticle.class);
        verify(articleMapper, org.mockito.Mockito.times(2)).updateById(captor.capture());
        // 两次下发的 version 都是调用方拿到的旧值 1，CAS 条件由实体 version 产生
        assertThat(captor.getAllValues()).allMatch(a -> Integer.valueOf(1).equals(a.getVersion()));
    }

    @Test
    @DisplayName("验收②-2 状态流转同样走 CAS：受影响 0 行 -> 40900")
    void transitionConflict() {
        UserContext.set(user(7L, Perm.ARTICLE_SUBMIT));
        when(articleMapper.selectById(2L)).thenReturn(article(2L, 7L, ArticleStatusEnum.DRAFT, 5));
        when(articleMapper.updateById(any())).thenReturn(0);

        assertCode(() -> articleService.submit(2L), ResultCode.CONFLICT);
    }

    @Test
    @DisplayName("验收②-3 提交审核时下发的 version 取自库里读到的值，不是客户端传入")
    void transitionUsesVersionFromDb() {
        UserContext.set(user(7L, Perm.ARTICLE_SUBMIT));
        when(articleMapper.selectById(3L)).thenReturn(article(3L, 7L, ArticleStatusEnum.DRAFT, 6));
        when(articleMapper.updateById(any())).thenReturn(1);

        articleService.submit(3L);

        ArgumentCaptor<CmsArticle> captor = ArgumentCaptor.forClass(CmsArticle.class);
        verify(articleMapper).updateById(captor.capture());
        assertThat(captor.getValue().getVersion()).isEqualTo(6);
    }
}
