# 中危缺陷修复（2026-08-21）

用户决定：`and(Where)`/`or(Where)` 不加括号是设计如此，不改。以下 8 条中危问题全部修复。

- [x] M1 `AbstractCriteria.limit(offset, size)` 参数校验：`limit(10, 0)` 现在生成 `LIMIT ?/[10]`（语义变成"取前 10 行"），`limit(-1, 10)` 生成 `LIMIT ?/[10]`。两参版本要求 `offset >= 0 && size > 0`，否则抛 `GyjdbcException` 并提示改用单参 `limit(n)`。
- [x] M2 `EntityDaoImpl.countWithCriteria` 前置校验：`groupBy`/`having` 会让 `queryForObject` 抛 `IncorrectResultSizeDataAccessException`，`limit` 带 offset 会让结果集为空抛 `EmptyResultDataAccessException`。三者一律 fail fast；`orderBy` 改为**静默忽略**（见 Review 补充）。
- [x] M3 分页把 `ORDER BY` 留在派生表内、`LIMIT` 放外层（`EntityDaoImpl.pageQueryWithCriteria`/`pageQueryWithSql`、`Result.pageQuery`）。MySQL 合并派生表时会丢弃其中无 LIMIT 的 `ORDER BY` → 翻页顺序不稳定。改为数据查询不再包派生表，直接在基础 SQL 末尾追加 `LIMIT ?,?`；`COUNT(*)` 仍包派生表。
- [x] M4 `Where.exists/notExists` 忽略 key，`or("b").exists(sub)` 输出 `AND EXISTS(...)`，OR 丢失且无法表达 `OR EXISTS`。给 `AbstractCriteria` 补 `orExists/orNotExists`，`Where.exists/notExists` 识别 key 上的 OR 前缀，并补显式 `Where.orExists/orNotExists`。
- [x] M5 `MixUtils.getSqlType` 未覆盖 `BigInteger`/枚举/`byte[]`/`UUID`/`OffsetDateTime` 等，统一落 `Types.OTHER`（Connector/J 会序列化写 BLOB 或直接报错）。补全映射分支。
- [x] M6 `EntityDaoImpl.createWithSql` 内 `insertWithSql(sql)` 是自调用，`@Transactional` 代理不生效 → 建表后的分批插入无事务保护。给 `createWithSql` 加 `@Transactional`。
- [x] M7 `ResultSetExractorFactory.getColumVal`：`Date.class.isAssignableFrom` 走 `rs.getDate()` 丢时分秒；包装类型遇 SQL NULL 返回 `0`/`false` 而非 null。按 `java.sql.Date`/`Time`/`Timestamp`/`java.util.Date` 分别取值，包装类型用 `rs.wasNull()` 回 null。
- [x] M8 `pom.xml`：删除完全未被引用的 `commons-beanutils 1.9.4`（CVE-2025-48734）；`aspectjweaver` 改 `optional`（只有 `@BindPoint` 需要，不应强制传递给使用者）。

## 验证

每组改动后 `mvn -o -B -fn -Dmaven.test.failure.ignore=true clean test`，看 `target/surefire-reports/*.txt` 计数。基线 503 全绿。

最终：**524 全绿**（CSqlTest 420、CriteriaTest 14、EntityDaoImplIT 86、JdbcRoutingDataSourceIT 4，无 failure/error）。新增 21 个测试。

## Review

- M2 的实施与计划有一处偏差：原计划"`orderBy` 无害，保留"是错的。写集成测试时 H2 直接报
  `Column "age" must be in the GROUP BY list`，MySQL 5.7+ 默认开 `ONLY_FULL_GROUP_BY` 同样会拒绝
  `SELECT COUNT(*) ... ORDER BY age`。而"同一个 Criteria 既查分页又统计总数"是最常见用法，
  抛异常会把正常代码打断，因此改为静默忽略排序：`SqlMakeTools.doCriteria` 新增
  `doCriteria(criteria, sql, withSort)` 重载（旧两参签名委托 `withSort=true`，不破坏兼容），
  `countWithCriteria` 传 `false`。
- 唯一的行为破坏点是 M1：原先 `limit(10, 0)`/`limit(-1, 10)` 会静默生成语义不同的 SQL，现在抛
  `GyjdbcException`。仓库内无任何测试依赖旧行为，但属于 public API 行为变化，发版需写进 release note。
- 测试覆盖：M1/M4/M5 用 `CSqlTest` 纯 SQL 断言（11 个）；M2/M3/M7 用 H2 集成测试（10 个）。
  M6 只是加注解，靠既有 `createWithSql` 集成测试保证不回归。M8 靠编译期 + 全量测试保证无引用。
- 两处 H2 无法证伪的限制：H2 不复现 MySQL 派生表 `ORDER BY` 消除，所以 M3 的测试是回归护栏而非
  「改前失败、改后通过」的证明；H2 也不复现 MySQL 反斜杠转义语义。

---

# 复杂 SQL 拼接专项审计（2026-12-10，仅分析未改码）

方法：通读 SqlMakeTools/SQL/AbstractCriteria/Joins/EntityDaoImpl + 临时探针测试实际渲染/H2 执行
（探针已删除），全量 566 测试基线全绿。按 L1 规则，设计选择不再列为缺陷。

## 确认缺陷（按严重度）

- [x] A1【高·静默丢条件】UPDATE/DELETE 上调用 `from(SQL)` 子查询被静默丢弃（useSql 非 SELECT 不走
  SQLTree，doSql 不渲染 subSqls）。DELETE 场景子查询里的 WHERE 一并丢失 → 无条件全表删除。
  **已修复（2026-12-10，用户确认）**：doSql 入口对 UPDATE/DELETE 且 subSqls 非空抛 GyjdbcException。
  守卫只拦 UPDATE/DELETE——CREATE + from(SQL) 是合法两阶段流程（createWithSql 转 INSERT 渲染），不能拦。
- [x] A2【高·静默查错表】`from(String)` 与 `from(SQL)` 混用：渲染成
  `SELECT * FROM(子查询) 物理表名`，物理表名降级为派生表别名，查询目标被静默替换。
  **已修复（2026-12-10）**：appendSelectPart 中 tbName 与 subSqls 并存时抛 GyjdbcException。
  SELECT 与 INSERT ... SELECT 共用该方法，两条路径一并拦截；渲染期守卫与 from() 调用顺序无关。
- [ ] A3【中·非法 SQL 无守卫】UPDATE/DELETE + `limit(offset,size)` 生成 `LIMIT ?,?`：MySQL 的
  UPDATE/DELETE 只支持单参 LIMIT row_count（多表语法连 ORDER BY/LIMIT 都不支持）。
  deleteWithCriteria 拦了 orderBy/group/having 却没拦 limit；updateWithSql/deleteWithSql 无守卫。
  H2 实测 DELETE LIMIT ?,? 直接语法错误。
- [ ] A4【中·运行时错误】insertWithSql 的 ON DUPLICATE KEY UPDATE 值只处理 FieldReference，
  FuncExpr/SQL 值被当绑定参数 → NotSerializableException（H2 实测）。与 UPDATE SET/WHERE 的
  FuncExpr/SQL 处理不一致。
- [ ] A5【中·非法 DELETE】`.delete()` 不指定 deleteAlias 却带 join/逗号多表 → `DELETE FROM a,b WHERE...`
  /`DELETE FROM tb m INNER JOIN...` 均为 MySQL 非法语法（需 `DELETE t1,t2 FROM...` 或 USING）。
  CSqlTest.fieldReferenceArithmeticExpressionShouldBuildCorrectSql(≈L5966) 把该非法形态断言为正确。
- [ ] A6【低·Locale】doCriteria 的 `opt.toUpperCase()` 未用 Locale.ROOT：土耳其语 JVM 下用户传小写
  "in"/"is" 渲染成 `id in ?`（整集合作单参数）。框架自身大写常量不受影响（I→I 不变）。
- [ ] A7【低·误拒】tupleColumnCount 按裸逗号 split：元组 key 含函数逗号（如 `(IFNULL(a,0),b)`）
  列数算错 → 合法行值 IN 被误抛 arity mismatch。
- [ ] A8【低·不一致】makeSql DELETE 无主键时静默回退 `WHERE id=?`（UPDATE 是 fail fast）。
- [ ] A9【低】EntityTools.transferColumnName 的 `!startsWith && !endsWith` 应为 `||`：
  半截反引号名（"`abc"）原样返回。
- [ ] A10【低·API 不一致】三参 `on(field,opt,value)` 不能作首个 ON 条件（With/As 直接抛错），
  两参 `on(field,field2)` 却可以。
- [ ] A11【低·缺守卫】`from(SQL)` 派生表不强制别名（MySQL 1248）；`from(SQL,SQL)` 逗号连接渲染
  `FROM( (s1) x,(s2) y)` H2 实测非法、无别名时 MySQL 亦非法。Joins 层有别名校验，from 层没有。
- [ ] A12【低·扩展性】batchDelete 不分批（对比 batchSave 的 BATCH_PAGE_SIZE），超大 ids 列表
  撞占位符/包上限。

## 方言风险（H2 无法证伪，按 L3 标注）

- R1 锁分页：makePageSql 只剥末尾锁，UNION 分支内 FOR UPDATE 保留进 COUNT 派生表；
  MySQL < 8.0.31 外层 LIMIT 会抑制括号内锁子句（Bug #30521098）→ 老版本分页可能静默丢锁；
  COUNT 带锁也有无谓加锁副作用。existsWithSql 包 FOR UPDATE 子查询同理。
- R2 H2 1.4.200 不支持多表 UPDATE...JOIN 执行（实测 expected "SET"），该类语句目前只有字符串断言覆盖。

## 确认为设计/已有测试覆盖（不计缺陷）

- and(Where)/or(Where) 不加括号：用户确认设计如此（L1）。
- REPLACE/INSERT IGNORE 静默忽略 ODKU：已有 IT 明确覆盖（insertWithSqlReplaceIgnoresOnDuplicateKeyUpdate）。
- deleteWithCriteria(空 Criteria) 全表删除：与查询语义一致；可考虑加守卫但非缺陷。

## 验证正确的复杂能力（探针实测）

- 三层嵌套 FROM 子查询 + select 列子查询 + join ON 参数 + WHERE IN 子查询：参数顺序完全正确。
- UPDATE SET 子查询 + join + WHERE 混合参数顺序正确；having/group/order/limit 参数顺序正确。
- UNION 分支包裹、IN(UNION 子查询)、INSERT...SELECT 渲染无入参对象副作用。

## A1/A2 修复 Review（2026-12-10）

- 守卫位置：A1 在 `doSql` 入口（仅 UPDATE/DELETE + subSqls 非空）；A2 在 `appendSelectPart`
  （tbName 与 subSqls 并存）。均为渲染期校验，与 from() 调用顺序无关，先 from(SQL) 后 update() 也能拦住。
- **不能拦 CREATE**：`useSqlShouldBuildComplexCreateSql` 就是 CREATE + select + from(SQL)，
  createWithSql 随后转 INSERT 渲染 select 部分，属合法两阶段流程。A1 守卫若写成"非 SELECT 一律拦"会误杀。
- A1 影响面确认：静默丢弃发生在 useSql 的 doSql 直连路径（UPDATE/DELETE/INSERT-values/TRUNCATE/DROP/CREATE）。
  有实际危害的只有 UPDATE/DELETE（丢条件→全表删/错误更新范围）；INSERT-values 的 from(SQL) 本无意义，
  TRUNCATE/DROP 走 drunk 表名，CREATE 是两阶段合法流程。INSERT-values + from(SQL) 仍静默忽略（无数据丢失风险，未加守卫）。
- INSERT ... SELECT 本身语法无问题：走 SQLTree 路径，插入头不加括号（insertHead 标记）、UNION 分支、
  派生表参数顺序均有专项 IT 覆盖且全绿；唯一缺口是 A2 混用，已随 appendSelectPart 守卫一并拦截。
- 测试：CSqlTest +11（436→447）、EntityDaoImplIT +1（112→113，deleteWithSql 抛错且数据保留的回归）。
  全量 **578 全绿**，surefire 报告无 failure/error。

## 评分：7.4/10

正确性 7.0（权重 30%）｜健壮性 6.5（15%）｜安全 8.0（15%）｜测试 8.0（20%）｜代码质量 7.0（10%）｜文档 8.0（10%）。
核心拼接引擎（参数重排/树形渲染）质量高；失分集中在 from() 混用的静默语义错误与 UPDATE/DELETE 守卫缺口。
修复建议优先级：A1/A2（静默数据错误）> A3/A4/A5 > 其余。

