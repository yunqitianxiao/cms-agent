#!/usr/bin/env bash
# M2 内容模块 四项验收 自动化校验。
# 用法：scripts/verify-content.sh
#   需要环境变量 JAVA_HOME 指向 JDK 11（项目 target 是 11，高版本 JDK 下 Lombok 注解处理器会失效）。
#   可用 MVN 指定 maven 可执行文件，默认取 PATH 里的 mvn。
#   可用 MVN_SETTINGS 指定 settings.xml（例如配了国内镜像的文件），可选。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
MVN="${MVN:-mvn}"
MVN_ARGS=()
if [ -n "${MVN_SETTINGS:-}" ]; then
    MVN_ARGS+=("-s" "$MVN_SETTINGS")
fi

if [ -z "${JAVA_HOME:-}" ]; then
    echo "[FAIL] 请先 export JAVA_HOME=/path/to/jdk-11" >&2
    exit 1
fi

echo "== M2 内容模块验收 =="
echo "项目根：$ROOT"
echo "JDK   ：$("$JAVA_HOME/bin/java" -version 2>&1 | head -n 1)"
echo

cd "$ROOT"

# 四项验收全部由单元测试承担：纯 Mockito，不起 Spring、不连库，任何机器上都能复现。
#   ① 草稿直接审核 -> 40901    ArticleStateMachineTest
#   ② 并发编辑第二次 -> 40900  ArticleOptimisticLockTest
#   ③ 删除有稿件账号 -> 40903  ArticleAuthorGuardTest（M2 只负责计数，删除动作在 M1）
#   ④ 分页只有 2 条 SQL       ArticlePageQueryTest（断言一次查询只调一次 Mapper 联查）
"$MVN" -B "${MVN_ARGS[@]}" test -Dtest='com.ylf.cms.content.*Test'

echo
echo "== 验收映射 =="
echo "① 草稿直接审核被拒(40901)        -> ArticleStateMachineTest#auditDraftDirectlyIsRejected"
echo "② 同 version 二次提交被拒(40900) -> ArticleOptimisticLockTest#secondWriterWithSameVersionConflicts"
echo "③ 作者仍有稿件时计数>0(M1 返回 40903) -> ArticleAuthorGuardTest#countByAuthorReportsPositive"
echo "④ 分页仅一次联查、无 N+1        -> ArticlePageQueryTest#oneJoinPerPage"
echo
echo "[OK] M2 内容模块验收通过"
