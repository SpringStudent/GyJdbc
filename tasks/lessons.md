# Lessons（GyJdbc）

## L1 不要把"设计选择"当缺陷改掉（2026-08-21）

- 现象：我把 `and(Where)`/`or(Where)` 不给内层条件加括号列为高危缺陷并准备修复。
- 用户纠正："and(Where)是我设计如此"。`ConnectorType.WHERE_AND/WHERE_OR` 的 `wrapInParens=false` 是刻意的。
- 规则：审计报告里对**语义可辩护**的行为，先标为"待确认设计意图"，不要直接归类为 bug；只有明确违背 SQL 语义或会静默产生错数据的才算缺陷。

## L2 语义相近的 API 不要共用底层枚举（2026-08-21）

- 现象：`crossJoin` 复用 `JoinType.NatureJoin`，生成的是逗号连接而不是 `CROSS JOIN`。
- 用户要求："cross join 生成的 sql 就是 cross join"。
- 规则：只要用户能从方法名读出具体 SQL 关键字，生成的 SQL 就必须包含那个关键字，不能靠"MySQL 里等价"来省一个枚举值。补枚举值时追加在末尾，避免 ordinal 位移破坏兼容。

## L3 H2 不等于 MySQL，写集成测试前先想方言差异（2026-08-21）

- 现象：`countWithCriteria(criteria.orderBy(...))` 在 H2 报 `Column "age" must be in the GROUP BY list`，
  暴露出"COUNT(\*) 里拼 ORDER BY"这个原计划判定为"无害"的行为其实在 MySQL 5.7+（`ONLY_FULL_GROUP_BY`）也会报错。
- 规则：H2(MODE=MySQL) 能验证的是"SQL 能不能跑"，验证不了 MySQL 特有的优化器行为
  （派生表 `ORDER BY` 消除、反斜杠转义）。这类测试要在注释里写明是回归护栏而非等价证明。
- 附带规则：计划里写"某条件无害、保留"之前，先真跑一次带该条件的 SQL。

## L4 锁分页修复遵循用户最终选定的简单方案（2026-12-05）

- 现象：修复锁查询分页时，通过已生成 SQL 的字符串后缀识别锁子句。
- 用户先要求使用 lockClause 元数据，比较实现后最终选择恢复第一个版本：截取并判断 SQL 末尾锁子句，保持修复简单。
- 规则：本次修复按末尾锁子句方案维护，不自行重新引入元数据渲染改造；保留对直接 limit、子查询、UNION 分支及对象复用的验证。

## L5 DAO 集成测试合并到现有测试类（2026-12-05）

- 用户纠正：锁分页测试应放入 EntityDaoImplIT，不另建 PagingLockIT。
- 规则：本项目新增 DAO 集成测试优先扩展 EntityDaoImplIT，相关辅助代码一并放入，避免为单个功能另建测试类。

## L6 语句类型守卫必须给多阶段渲染流程留白名单（2026-12-10）

- 现象：A1 修复最初的设想是「非 SELECT 且 subSqls 非空一律 fail fast」，但 CREATE + select + from(SQL)
  是合法两阶段流程（createWithSql 先渲染 CREATE，再转 INSERT 渲染 select 部分），一刀切会误杀
  `useSqlShouldBuildComplexCreateSql` 等既有用例。
- 规则：给 doSql/useSql 加语句类型守卫前，先枚举该类型的所有合法渲染路径（尤其 CREATE→INSERT 这类
  延迟渲染），守卫只拦「确无合法语法对应」的组合（UPDATE/DELETE + from(SQL)），并跑全量测试验证白名单。
- 附带：渲染期守卫优于调用期守卫——与 from()/update() 的调用顺序无关，先 from(SQL) 后 update() 也能拦住。
