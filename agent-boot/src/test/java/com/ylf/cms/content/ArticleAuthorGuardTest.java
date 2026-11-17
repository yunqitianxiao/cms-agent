package com.ylf.cms.content;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.ylf.cms.catalog.category.service.CategoryService;
import com.ylf.cms.common.constant.Perm;
import com.ylf.cms.common.result.ResultCode;
import com.ylf.cms.content.entity.CmsArticle;
import com.ylf.cms.content.mapper.ArticleStatusCountRow;
import com.ylf.cms.content.mapper.CmsArticleMapper;
import com.ylf.cms.content.service.impl.ArticleServiceImpl;
import com.ylf.cms.content.vo.ArticleWorkbenchVO;
import com.ylf.cms.security.UserContext;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.Collections;

import static com.ylf.cms.content.ContentFixtures.assertCode;
import static com.ylf.cms.content.ContentFixtures.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验收 ③：删除账号前的内容守卫（M1 -> M2 契约）+ 工作台统计。
 *
 * 账号删除本身在 M1（security/user），M2 的职责是给出可信的"该账号还有几篇稿件"，
 * 计数口径必须是"未删除且未被驳回"——否则作者把稿子全删/全被驳回后账号仍注销不掉。
 */
@ExtendWith(MockitoExtension.class)
class ArticleAuthorGuardTest {

    @Mock
    private CmsArticleMapper articleMapper;

    @Mock
    private CategoryService categoryService;

    @InjectMocks
    private ArticleServiceImpl articleService;

    @BeforeAll
    static void initTableInfo() {
        // 纯单元测试没有 SqlSessionFactory，Lambda 列名缓存不会自动建，
        // 这里手动把实体的表信息登记进 MyBatis-Plus，之后 wrapper 才能解析出列名
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, CmsArticle.class);
    }

    @AfterEach
    void clearContext() {
        UserContext.clear();
    }

    @Test
    @DisplayName("验收③-1 账号下有稿件时计数 > 0（M1 据此返回 40903 拒绝删除）")
    void countByAuthorReportsPositive() {
        when(articleMapper.selectCount(any())).thenReturn(3L);

        assertThat(articleService.countByAuthor(2L)).isEqualTo(3L);
    }

    @Test
    @DisplayName("验收③-2 计数口径排除已驳回：作者不想要的稿子不占着账号")
    void countByAuthorExcludesRejected() {
        when(articleMapper.selectCount(any())).thenReturn(0L);

        assertThat(articleService.countByAuthor(2L)).isZero();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<CmsArticle>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(articleMapper).selectCount(captor.capture());
        AbstractWrapper<CmsArticle, ?, ?> wrapper = (AbstractWrapper<CmsArticle, ?, ?>) captor.getValue();
        // 条件里必须同时出现作者与"状态 <> REJECTED"，参数值能直接核对
        assertThat(wrapper.getSqlSegment()).contains("author_id").contains("status <>");
        assertThat(wrapper.getParamNameValuePairs().values()).contains(2L, "REJECTED");
    }

    @Test
    @DisplayName("验收③-3 库里返回 null（无行）时按 0 处理，不抛 NPE")
    void nullCountTreatedAsZero() {
        when(articleMapper.selectCount(any())).thenReturn(null);

        assertThat(articleService.countByAuthor(2L)).isZero();
    }

    @Test
    @DisplayName("工作台：枚举里的每个状态都有键，库里没有的补 0，总数是各组之和")
    void workbenchFillsZeroForMissingStatus() {
        UserContext.set(user(7L, Perm.ARTICLE_READ));
        ArticleStatusCountRow draft = new ArticleStatusCountRow();
        draft.setStatus("DRAFT");
        draft.setTotal(2L);
        ArticleStatusCountRow published = new ArticleStatusCountRow();
        published.setStatus("PUBLISHED");
        published.setTotal(1L);
        when(articleMapper.countGroupByAuthor(7L)).thenReturn(Arrays.asList(draft, published));

        ArticleWorkbenchVO vo = articleService.workbench();

        assertThat(vo.getTotal()).isEqualTo(3L);
        assertThat(vo.getStatusCounts()).containsOnlyKeys("DRAFT", "PENDING", "PUBLISHED", "REJECTED", "OFFLINE");
        assertThat(vo.getStatusCounts()).containsEntry("DRAFT", 2L).containsEntry("PUBLISHED", 1L);
        assertThat(vo.getStatusCounts().get("PENDING")).isZero();
        assertThat(vo.getStatusCounts().get("OFFLINE")).isZero();
    }

    @Test
    @DisplayName("工作台只统计当前登录作者，不能看别人的")
    void workbenchScopedToCurrentUser() {
        UserContext.set(user(8L, Perm.ARTICLE_READ));
        when(articleMapper.countGroupByAuthor(8L)).thenReturn(Collections.emptyList());

        ArticleWorkbenchVO vo = articleService.workbench();

        assertThat(vo.getTotal()).isZero();
        verify(articleMapper).countGroupByAuthor(8L);
    }

    @Test
    @DisplayName("未登录访问工作台 -> 40100")
    void workbenchRequiresLogin() {
        assertCode(() -> articleService.workbench(), ResultCode.UNAUTHORIZED);
    }
}
