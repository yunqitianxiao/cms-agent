package com.ylf.cms.content;

import com.ylf.cms.common.annotation.RequirePermission;
import com.ylf.cms.common.constant.Perm;
import com.ylf.cms.common.result.ResultCode;
import com.ylf.cms.content.controller.ArticleController;
import com.ylf.cms.content.dto.ArticleUpdateDTO;
import com.ylf.cms.content.service.ArticleService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.ylf.cms.content.ContentFixtures.assertCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 接口层测试：路径与请求体的一致性、每个入口都挂了权限注解。
 *
 * 权限注解用反射逐个核：漏标一个接口，切面就不会拦，
 * 这类问题跑接口测试时未必暴露（有权限的账号照样能调通），只能靠结构断言兜住。
 */
class ArticleControllerTest {

    private ArticleUpdateDTO dto(long id) {
        ArticleUpdateDTO dto = new ArticleUpdateDTO();
        dto.setId(id);
        dto.setVersion(1);
        dto.setTitle("标题");
        dto.setContent("正文");
        dto.setCategoryId(10L);
        return dto;
    }

    @Test
    @DisplayName("路径 id 与请求体 id 不一致 -> 40000，且不进 Service")
    void pathIdMustMatchBodyId() {
        ArticleService service = mock(ArticleService.class);
        ArticleController controller = new ArticleController(service);

        assertCode(() -> controller.update(1L, dto(2L)), ResultCode.BAD_REQUEST);
        verify(service, never()).update(any());
    }

    @Test
    @DisplayName("路径 id 与请求体 id 一致 -> 正常转给 Service")
    void matchingIdPassesThrough() {
        ArticleService service = mock(ArticleService.class);
        ArticleController controller = new ArticleController(service);

        controller.update(5L, dto(5L));

        verify(service).update(any());
    }

    @Test
    @DisplayName("10 个入口每一个都标了 @RequirePermission，权限码与 Perm 常量一致")
    void everyEndpointDeclaresPermission() {
        List<String> missing = new ArrayList<>();
        List<String> paths = new ArrayList<>();

        int endpoints = 0;
        for (Method method : ArticleController.class.getDeclaredMethods()) {
            if (!isEndpoint(method)) {
                continue;
            }
            endpoints++;
            paths.add("/api/articles" + mappingPath(method));
            RequirePermission permission = method.getAnnotation(RequirePermission.class);
            if (permission == null || permission.value().length == 0) {
                missing.add(method.getName());
            }
        }

        assertThat(endpoints).as("M2 接口数量").isEqualTo(10);
        assertThat(missing).as("漏标权限注解的接口").isEmpty();
        assertThat(paths).contains(
                "/api/articles", "/api/articles/{id}", "/api/articles/{id}/submit",
                "/api/articles/{id}/audit", "/api/articles/{id}/offline",
                "/api/articles/count", "/api/articles/workbench");
    }

    @Test
    @DisplayName("控制器根路径固定为 /api/articles")
    void controllerRootPath() {
        RequestMapping mapping = ArticleController.class.getAnnotation(RequestMapping.class);
        assertThat(mapping).isNotNull();
        assertThat(mapping.value()).containsExactly("/api/articles");
    }

    @Test
    @DisplayName("审核/下架接口的权限码覆盖 ARTICLE_AUDIT 与 ARTICLE_PUBLISH")
    void auditAndOfflineUseDedicatedPermissions() {
        assertThat(permissionOf("audit")).containsExactly(Perm.ARTICLE_AUDIT);
        assertThat(permissionOf("offline")).containsExactly(Perm.ARTICLE_PUBLISH);
        assertThat(permissionOf("create")).containsExactly(Perm.ARTICLE_CREATE);
        assertThat(permissionOf("update")).containsExactlyInAnyOrder(Perm.ARTICLE_UPDATE_OWN, Perm.ARTICLE_UPDATE_ANY);
        assertThat(permissionOf("delete")).containsExactlyInAnyOrder(Perm.ARTICLE_DELETE_OWN, Perm.ARTICLE_DELETE_ANY);
    }

    private String[] permissionOf(String methodName) {
        for (Method method : ArticleController.class.getDeclaredMethods()) {
            if (method.getName().equals(methodName)) {
                RequirePermission permission = method.getAnnotation(RequirePermission.class);
                return permission == null ? new String[0] : permission.value();
            }
        }
        return new String[0];
    }

    private boolean isEndpoint(Method method) {
        return method.getAnnotation(GetMapping.class) != null
                || method.getAnnotation(PostMapping.class) != null
                || method.getAnnotation(PutMapping.class) != null
                || method.getAnnotation(DeleteMapping.class) != null;
    }

    /** 取方法上的子路径；@GetMapping 不写路径时返回空串（如列表页） */
    private String mappingPath(Method method) {
        String[] value = mappingPaths(method);
        return value.length == 0 ? "" : value[0];
    }

    private String[] mappingPaths(Method method) {
        GetMapping get = method.getAnnotation(GetMapping.class);
        if (get != null) {
            return get.value();
        }
        PostMapping post = method.getAnnotation(PostMapping.class);
        if (post != null) {
            return post.value();
        }
        PutMapping put = method.getAnnotation(PutMapping.class);
        if (put != null) {
            return put.value();
        }
        DeleteMapping delete = method.getAnnotation(DeleteMapping.class);
        if (delete != null) {
            return delete.value();
        }
        return new String[0];
    }
}
