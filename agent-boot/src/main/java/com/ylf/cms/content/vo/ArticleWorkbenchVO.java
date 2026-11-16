package com.ylf.cms.content.vo;

import lombok.Data;

import java.io.Serializable;
import java.util.Map;

/**
 * 工作台稿件统计（M2 对外数据契约）。
 *
 * 面向"我的工作台"首页：当前登录作者自己名下各状态稿件条数与总数，
 * 全部来自数据库实时分组统计，不返回写死的常量。
 */
@Data
public class ArticleWorkbenchVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 当前作者名下未删除稿件总数 */
    private long total;

    /**
     * 各状态条数：key = 状态码（DRAFT/PENDING/PUBLISHED/REJECTED/OFFLINE），
     * value = 对应条数；枚举里有但库里没出现的状态补 0。
     */
    private Map<String, Long> statusCounts;
}
