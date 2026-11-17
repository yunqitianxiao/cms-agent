package com.ylf.cms.content;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.ylf.cms.catalog.category.service.CategoryService;
import com.ylf.cms.common.result.PageResult;
import com.ylf.cms.content.dto.ArticleQueryDTO;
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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 验收 ④：分页列表无 N+1。
 *
 * 判据不是"跑得快"，而是"调用次数"：一次分页只允许一次 selectPageVO
 * （联查作者与分类）+ 插件自动生成的 count，Service 不得对每条记录再查一次作者/分类。
 * 所以这里直接数 Mapper 的调用次数，比看 SQL 日志更硬。
 */
@ExtendWith(MockitoExtension.class)
class ArticlePageQueryTest {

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

    private ArticleVO vo(long id, ArticleStatusEnum status) {
        ArticleVO vo = new ArticleVO();
        vo.setId(id);
        vo.setAuthorId(7L);
        vo.setCategoryId(10L);
        vo.setStatus(status.getCode());
        vo.setAuthorName("用户7");
        vo.setCategoryName("后端");
        return vo;
    }

    /** 模拟 MP 分页插件：把 records 回填到入参 page，并返回同一个 list */
    private void stubPage(List<ArticleVO> rows, long total) {
        when(articleMapper.selectPageVO(any(), any())).thenAnswer(invocation -> {
            Page<ArticleVO> page = invocation.getArgument(0);
            page.setRecords(rows);
            page.setTotal(total);
            return rows;
        });
    }

    @Test
    @DisplayName("验收④-1 一页 20 条只查一次联表，不对每条再查作者/分类")
    void oneJoinPerPage() {
        List<ArticleVO> rows = new ArrayList<>();
        for (long i = 1; i <= 20; i++) {
            rows.add(vo(i, ArticleStatusEnum.PUBLISHED));
        }
        stubPage(rows, 57L);

        PageResult<ArticleVO> result = articleService.page(new ArticleQueryDTO());

        // 一次分页 = 一次 selectPageVO（count 由 MP 插件内部发出，不经本 Mapper 接口）
        verify(articleMapper, times(1)).selectPageVO(any(), any());
        verify(articleMapper, never()).selectVOById(any());
        assertThat(result.getRecords()).hasSize(20);
        assertThat(result.getTotal()).isEqualTo(57);
    }

    @Test
    @DisplayName("验收④-2 联查 SQL 带出的作者名/分类名直接透出，状态中文描述在内存里补")
    void joinColumnsAndStatusDesc() {
        stubPage(Arrays.asList(vo(1L, ArticleStatusEnum.PUBLISHED)), 1L);

        PageResult<ArticleVO> result = articleService.page(new ArticleQueryDTO());

        ArticleVO row = result.getRecords().get(0);
        assertThat(row.getAuthorName()).isEqualTo("用户7");
        assertThat(row.getCategoryName()).isEqualTo("后端");
        assertThat(row.getStatusDesc()).isEqualTo("已发布");
    }

    @Test
    @DisplayName("按分类筛选时展开子分类：把 分类+子孙 的 id 列表交给 SQL 的 IN")
    void categoryFilterExpandsDescendants() {
        when(categoryService.descendantIds(10L)).thenReturn(Arrays.asList(10L, 11L, 12L));
        stubPage(Arrays.asList(vo(1L, ArticleStatusEnum.PUBLISHED)), 1L);

        ArticleQueryDTO query = new ArticleQueryDTO();
        query.setCategoryId(10L);
        articleService.page(query);

        ArgumentCaptor<ArticleQueryDTO> captor = ArgumentCaptor.forClass(ArticleQueryDTO.class);
        verify(articleMapper).selectPageVO(any(), captor.capture());
        assertThat(captor.getValue().getCategoryIds()).containsExactly(10L, 11L, 12L);
    }

    @Test
    @DisplayName("不传分类时不去查分类树，避免无谓的一次往返")
    void noCategoryNoTreeLookup() {
        stubPage(Arrays.asList(vo(1L, ArticleStatusEnum.DRAFT)), 1L);

        articleService.page(new ArticleQueryDTO());

        verifyNoInteractions(categoryService);
    }
}
