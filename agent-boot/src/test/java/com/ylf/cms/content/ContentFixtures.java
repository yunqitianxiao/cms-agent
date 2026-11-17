package com.ylf.cms.content;

import com.ylf.cms.common.exception.BizException;
import com.ylf.cms.common.result.ResultCode;
import com.ylf.cms.content.entity.CmsArticle;
import com.ylf.cms.content.enums.ArticleStatusEnum;
import com.ylf.cms.security.LoginUser;

import java.util.Arrays;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * M2 测试公共夹具。
 *
 * 只放"造数据"和"抓异常"两件事，不放断言——断言写在各自用例里，
 * 失败时定位到具体验收点，而不是一堆复用方法里。
 */
final class ContentFixtures {

    private ContentFixtures() {
    }

    @FunctionalInterface
    interface Call {
        void run();
    }

    /** 造一个登录用户，权限按需给，避免用例之间互相影响 */
    static LoginUser user(long id, String... permissions) {
        LoginUser user = new LoginUser();
        user.setId(id);
        user.setUsername("u" + id);
        user.setNickname("用户" + id);
        user.setRoleCodes(new HashSet<>(Arrays.asList("AUTHOR")));
        user.setPermissions(new HashSet<>(Arrays.asList(permissions)));
        return user;
    }

    /** 造一篇文章，只填状态机/乐观锁用得上的字段 */
    static CmsArticle article(long id, long authorId, ArticleStatusEnum status, int version) {
        CmsArticle article = new CmsArticle();
        article.setId(id);
        article.setTitle("标题" + id);
        article.setSummary("摘要" + id);
        article.setContent("正文" + id);
        article.setCategoryId(10L);
        article.setAuthorId(authorId);
        article.setStatus(status.getCode());
        article.setVersion(version);
        article.setViewCount(0);
        return article;
    }

    /**
     * 断言调用抛出指定业务码。
     * 不用 AssertJ 的 catchThrowableOfType：它要 ThrowingCallable，
     * 与 JUnit 的 Executable 不是同一类型，混用会编译不过。
     */
    static BizException catchBiz(Call call) {
        try {
            call.run();
        } catch (BizException e) {
            return e;
        }
        fail("预期抛出 BizException，但调用正常返回");
        return null;
    }

    /** 断言业务码，并在失败信息里带上实际拿到的码，便于排查 */
    static void assertCode(Call call, ResultCode expected) {
        BizException e = catchBiz(call);
        if (e.getResultCode() != expected) {
            fail("预期 " + expected.getCode() + " " + expected.getMessage()
                    + "，实际 " + e.getResultCode().getCode() + " " + e.getMessage());
        }
    }
}
