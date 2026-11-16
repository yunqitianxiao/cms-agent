package com.ylf.cms.content.mapper;

import lombok.Data;

/**
 * 一条"某作者名下某状态稿件数"的分组行。
 * 只是 Mapper 的返回形状，不是对外契约，所以不放在 vo 包里。
 */
@Data
public class ArticleStatusCountRow {

    /** 状态码：DRAFT/PENDING/PUBLISHED/REJECTED/OFFLINE */
    private String status;

    private Long total;
}
