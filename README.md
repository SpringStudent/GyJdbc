[**English**](README.md) | [中文](README_zh.md)

# GyJdbc

<p align="center">
  <a href="https://central.sonatype.com/artifact/io.github.springstudent/GyJdbc"><img src="https://img.shields.io/badge/Maven%20Central-14.0.0.RELEASE-blue" alt="Maven Central" /></a>
  <img src="https://img.shields.io/badge/Java-8%2B-orange" alt="Java 8+" />
  <img src="https://img.shields.io/badge/Spring%20JDBC-5.3.x-brightgreen" alt="Spring JDBC 5.3.x" />
  <img src="https://img.shields.io/badge/License-Apache%202.0-blue" alt="Apache 2.0" />
</p>

> A lightweight persistence framework based on Spring JdbcTemplate: preserves SQL expressiveness while reducing DAO boilerplate, helping Java projects write clean, maintainable data access logic faster.

GyJdbc is for projects that don't want a heavy ORM but are tired of writing DAO classes and SQL concatenation by hand. Built on top of JdbcTemplate, it provides JPA-like entity DAOs, a fluent SQL builder, Lambda field references, Criteria-based condition assembly, and multi-data-source binding with load balancing.

## Table of Contents

- [Why GyJdbc](#why-gyjdbc)
- [When to Use GyJdbc](#when-to-use-gyjdbc)
- [Installation](#installation)
- [Quick Start](#quick-start)
- [EntityDao Common Capabilities](#entitydao-common-capabilities)
- [Criteria: Build Dynamic Conditions More Comfortably](#criteria-build-dynamic-conditions-more-comfortably)
- [SQL: Compose Complex Statements Like Writing SQL](#sql-compose-complex-statements-like-writing-sql)
- [Multi-DataSource Support](#multi-datasource-support)
- [Testing](#testing)
- [Important Notes](#important-notes)
- [More Examples](#more-examples)
- [License](#license)

## Why GyJdbc

- **Lighter DAO layer**: Generic CRUD, pagination, batch operations, and SQL queries are provided by `EntityDao` — no more repetitive code in business DAOs.
- **SQL stays under control**: SQL isn't hidden; it's written more safely and clearly via a fluent API.
- **Near-native SQL expressiveness**: Supports `select`, `insert`, `update`, `delete`, `join`, `union`, subqueries, grouping, sorting, pagination, aggregate functions, and most other SQL scenarios.
- **Stabler field references**: Use Lambda references like `TbUser::getName` to avoid typos in string field names.
- **Dynamic conditions made easy**: `Criteria` supports `where`, `and`, `or`, `in`, `like`, `between`, nested conditions, `xxxIfAbsent`, and other common condition assembly patterns.
- **Built-in multi-data-source support**: Bind data sources via annotations or DAO methods, and use load-balancing strategies within data-source groups.
- **Low learning curve**: The API follows SQL semantics, so developers familiar with SQL and Spring JdbcTemplate can pick it up quickly.

## When to Use GyJdbc

GyJdbc is a great fit for:

- Spring / Spring Boot projects that need a quick data access layer;
- SQL-centric business logic that shouldn't be constrained by complex ORM mapping rules;
- Scenarios requiring dynamic query conditions, pagination, or batch operations;
- Switching between primary/replica, read/write, or multi-tenant databases;
- Keeping JdbcTemplate's simplicity while cutting down repetitive DAO code.

If your project needs full object-relational management, complex entity state tracking, first-level caching, or automatic dirty checking, Hibernate / JPA may be a better choice. GyJdbc's philosophy is more direct: write less code, produce clearer SQL, and build a maintainable data access layer.

## Installation

```xml
<dependency>
    <groupId>io.github.springstudent</groupId>
    <artifactId>GyJdbc</artifactId>
    <version>14.0.0.RELEASE</version>
</dependency>
```

Current version is based on Java 8+ and Spring JDBC 5.3.x.

## Quick Start

### 1. Define an Entity

Use `@Table` to declare the entity-to-table mapping, and `pk` to specify the primary key field.

```java
import com.gysoft.jdbc.annotation.Table;

import java.util.Date;

@Table(name = "tb_user", pk = "id")
public class TbUser {
    private String id;
    private String name;
    private String realName;
    private String pwd;
    private String email;
    private String mobile;
    private Date birth;
    private Integer age;
    private String career;
    private Integer isActive = 0;
    private Integer roleId;

    // getter / setter
}
```

### 2. Define a DAO

Business DAOs extend `EntityDao`, and their implementations extend `EntityDaoImpl`.

```java
import com.gysoft.jdbc.dao.EntityDao;
import com.gysoft.jdbc.dao.EntityDaoImpl;
import org.springframework.stereotype.Repository;

public interface TbUserDao extends EntityDao<TbUser, String> {
}

@Repository
public class TbUserDaoImpl extends EntityDaoImpl<TbUser, String> implements TbUserDao {
}
```

### 3. Use in a Service

```java
import com.gysoft.jdbc.bean.Criteria;
import com.gysoft.jdbc.bean.Page;
import com.gysoft.jdbc.bean.PageResult;
import com.gysoft.jdbc.bean.SQL;

import java.util.Arrays;
import java.util.List;

public class UserService {

    private TbUserDao tbUserDao;

    public int createUser(TbUser user) throws Exception {
        return tbUserDao.save(user);
    }

    public List<TbUser> queryActiveUsers() throws Exception {
        return tbUserDao.queryWithCriteria(
                new Criteria()
                        .where(TbUser::getIsActive, 1)
                        .in(TbUser::getName, Arrays.asList("zhouning", "yinhw"))
        );
    }

    public PageResult<TbUser> pageUsers(int pageNo, int pageSize) throws Exception {
        return tbUserDao.pageQueryWithCriteria(
                new Page(pageNo, pageSize),
                new Criteria().where(TbUser::getIsActive, 1)
        );
    }

    public int updateEmail(String name, String email) throws Exception {
        return tbUserDao.updateWithSql(
                new SQL()
                        .update(TbUser.class)
                        .set(TbUser::getEmail, email)
                        .where(TbUser::getName, name)
        );
    }
}
```

## EntityDao Common Capabilities

`EntityDao<T, Id>` covers most common data-access operations:

```java
// Insert / Update / Delete
int save(T entity);
void batchSave(List<T> list);
void saveOrUpdate(T entity);
int saveAll(List<T> list);
int update(T entity);
void batchUpdate(List<T> list);
int updateWithSql(SQL sql);
int delete(Id id);
int batchDelete(List<Id> ids);
int deleteWithCriteria(Criteria criteria);
int deleteWithSql(SQL sql);

// Query by primary key
T queryOne(Id id);
Optional<T> queryOneOpt(Id id);

// Query with Criteria
List<T> queryAll();
List<T> queryWithCriteria(Criteria criteria);
T queryOne(Criteria criteria);
Optional<T> queryOneOpt(Criteria criteria);
PageResult<T> pageQuery(Page page);
PageResult<T> pageQueryWithCriteria(Page page, Criteria criteria);
long countWithCriteria(Criteria criteria);
boolean existsWithCriteria(Criteria criteria);
List<Id> queryIds(Criteria criteria);

// Query with SQL
<E> Result<E> queryWithSql(Class<E> type, SQL sql);
<E> List<E> queryListWithSql(Class<E> type, SQL sql);
<E> E queryOneWithSql(Class<E> type, SQL sql);
<E> Optional<E> queryOneWithSqlOpt(Class<E> type, SQL sql);
<E> PageResult<E> pageQueryWithSql(Page page, Class<E> type, SQL sql);
List<Map<String, Object>> queryMapsWithSql(SQL sql);
<K, V> Map<K, V> queryMapWithSql(SQL sql, ResultSetExtractor<Map<K, V>> extractor);
Integer queryIntegerWithSql(SQL sql);
long countWithSql(SQL sql);
boolean existsWithSql(SQL sql);

// DDL & special operations
int insertWithSql(SQL sql);
String createWithSql(SQL sql);
void drop();
void truncate();
void drunk(SQL sql);
```

## Criteria: Build Dynamic Conditions More Comfortably

`Criteria` is ideal when query conditions come from page filters, API parameters, permission rules, or other dynamic sources.

```java
// WHERE name = ?
new Criteria().where(TbUser::getName, "zhouning");

// WHERE name IN (?,?)
new Criteria().in(TbUser::getName, Arrays.asList("zhouning", "yinhw"));

// WHERE age < ? ORDER BY age DESC
new Criteria()
        .lt(TbUser::getAge, 28)
        .orderBy(new Sort(TbUser::getAge));

// WHERE age < ? AND (name LIKE ? OR realName LIKE ?)
new Criteria()
        .lt(TbUser::getAge, 20)
        .andCriteria(
                new Criteria()
                        .like(TbUser::getName, "zhou")
                        .orLike(TbUser::getRealName, "周")
        );

// Automatically skip the condition when the parameter is null — great for search forms
new Criteria()
        .where(TbUser::getIsActive, 1)
        .likeIfAbsent(TbUser::getName, keyword);
```

### Lambda Conditions and Nested Conditions

When fields come from entity getters, use Lambda references directly to avoid string field name typos. `andCriteria` / `orCriteria` are for grouping a set of conditions inside parentheses.

```java
// WHERE is_active = ? AND age >= ? AND (name LIKE ? OR real_name LIKE ?)
new Criteria()
        .where(TbUser::getIsActive, 1)
        .gte(TbUser::getAge, 18)
        .andCriteria(c -> c
                .like(TbUser::getName, "zhou")
                .orLike(TbUser::getRealName, "周"));

// WHERE role_id IN(?,?,?) OR (email IS NULL AND mobile IS NOT NULL)
new Criteria()
        .in(TbUser::getRoleId, Arrays.asList(1, 2, 3))
        .orCriteria(c -> c
                .isNull(TbUser::getEmail)
                .isNotNull(TbUser::getMobile));
```

### Where and WhereParam

`Where` lets you combine a set of local conditions in one chained expression. `WhereParam` is for passing arrays or lists of conditions to `Opt.AND` / `Opt.OR` for bulk assembly.

```java
import com.gysoft.jdbc.bean.Opt;
import com.gysoft.jdbc.bean.Where;
import com.gysoft.jdbc.bean.WhereParam;

// WHERE name LIKE ? OR email LIKE ?
new Criteria()
        .and(
                Where.where(TbUser::getName).like("zhou")
                                .or(TbUser::getEmail).like("@example.com")
        );

// WHERE is_active = ? AND (name LIKE ? OR email LIKE ?)
new Criteria()
        .where(TbUser::getIsActive, 1)
        .andWhere(
                Where.where(TbUser::getName).like("zhou")
                        .or(TbUser::getEmail).like("@example.com")
        );

// WHERE role_id IN(?,?,?) AND age >= ? AND mobile IS NOT NULL
new Criteria()
        .and(
                Opt.AND,
                WhereParam.where(TbUser::getRoleId).in(Arrays.asList(1, 2, 3)),
                WhereParam.where(TbUser::getAge).gte(18),
                WhereParam.where(TbUser::getMobile).isNotNull()
        );

// WHERE is_active = ? AND (role_id IN(?,?,?) OR age >= ? OR mobile IS NOT NULL)
new Criteria()
        .where(TbUser::getIsActive, 1)
        .andWhere(
                Opt.OR,
                WhereParam.where(TbUser::getRoleId).in(Arrays.asList(1, 2, 3)),
                WhereParam.where(TbUser::getAge).gte(18),
                WhereParam.where(TbUser::getMobile).isNotNull()
        );

// WHERE is_active = ? AND (EXISTS(SELECT ...) AND age BETWEEN ? AND ?)
new Criteria()
        .where(TbUser::getIsActive, 1)
        .andWhere(
                Where.where("ignored").exists(
                        new SQL().select("*").from("tb_role").where("tb_role.id", 1)
                ).and(TbUser::getAge).betweenAnd(18, 35)
        );
```

## SQL: Compose Complex Statements Like Writing SQL

The `SQL` builder is for scenarios where you need explicit control over query fields, table joins, aggregations, subqueries, and update/insert/delete statements.

### Select

```java
new SQL()
        .select(TbUser::getName, TbUser::getEmail, TbUser::getMobile)
        .from(TbUser.class)
        .where(TbUser::getIsActive, 1);
```

### Aggregate, Group, Order

```java
import static com.gysoft.jdbc.bean.FuncBuilder.count;

new SQL()
        .select("age", count("age").as("num"))
        .from(TbUser.class)
        .groupBy(TbUser::getAge)
        .orderBy(new Sort(TbUser::getAge));
```

### Update

```java
new SQL()
        .update(TbUser.class)
        .set(TbUser::getRealName, "Yuanlin")
        .set(TbUser::getEmail, "13888888888@163.com")
        .where(TbUser::getName, "Smith");
```

### Insert

```java
new SQL()
        .insertInto(TbAccount.class, "userName", "realName")
        .values("test", "TestUser1")
        .values("test2", "TestUser2");
```

### Delete

```java
new SQL()
        .delete()
        .from(TbUser.class)
        .gt(TbUser::getAge, 20);
```

### JOIN

```java
new SQL()
        .select("u.name", "r.role_name")
        .from("tb_user", "u")
        .leftJoin("tb_role", "r")
        .on("u.role_id", "r.id")
        .where("u.is_active", 1);
```

Join conditions can also be expressed via a callback, which supports Lambda field references and dynamic conditions.

```java
// SELECT u.name, r.role_name, d.dept_name FROM tb_user u
// INNER JOIN tb_role r  ON u.role_id = r.id  AND r.status = ?
// LEFT JOIN tb_department d  ON u.dept_id = d.id  AND d.type = ?
// WHERE u.is_active = ? AND (u.name LIKE ? OR u.real_name like ?)
new SQL()
        .select("u.name", "r.role_name", "d.dept_name")
        .from("tb_user", "u")
        .innerJoin("tb_role", "r", on -> on
                .on("u.role_id", "r.id")
                .and("r.status", "=", 1))
        .leftJoin("tb_department", "d", on -> on
                .on("u.dept_id", "d.id")
                .andIfAbsent("d.type", "=", deptType))
        .where("u.is_active", 1)
        .andCriteria(c -> c
                .like("u.name", keyword)
                .orLike("u.real_name", keyword));

new SQL()
        .select(Role::getName, Token::getTk)
        .from(Role.class, "r")
        .leftJoin(Token.class, "t", on -> on
                .on(Role::getName, Token::getTk)
                .and("t.status", "=", "active"));
```

`crossJoin` emits a standard `CROSS JOIN` (cartesian product; syntactically equivalent to `INNER JOIN`, so an ON clause is allowed):

```java
// SELECT * FROM a CROSS JOIN b bb
new SQL().select("*").from("a").crossJoin("b", "bb");
```

`natureJoin` is deprecated: it produces a comma join `FROM a, b` (not SQL `NATURAL JOIN`). The comma operator binds less tightly than an explicit JOIN, and `a, b ON ...` is a syntax error in MySQL — attaching ON to a comma join throws `GyjdbcException` at build time. Use `innerJoin` when you need join conditions, `crossJoin` when you need a cartesian product.

### Where / WhereParam with SQL

Complex filter conditions can be attached directly to the `SQL` builder — useful for report queries, list filtering, permission conditions, and similar scenarios.

```java
new SQL()
        .select("*")
        .from("tb_user")
        .and(
                Where.where("is_active").equal(1)
                        .and("age").gte(18)
                        .or("name").like("zhou")
        );

new SQL()
        .select("*")
        .from("tb_user")
        .where("tenant_id", tenantId)
        .andWhere(
                Opt.OR,
                WhereParam.where("role_id").in(Arrays.asList(1, 2, 3)),
                WhereParam.where("email").like("@example.com"),
                WhereParam.where("mobile").isNotNull()
        );
```

### UNION / UNION ALL

```java
new SQL()
        .select("*")
        .from("tb_a")
        .where("status", 1)
        .unionAll()
        .select("*")
        .from("tb_b")
        .where("status", 1);
```

### Subquery in Conditions

```java
new SQL()
        .select("*")
        .from("BOOK")
        .notIn(
                "id",
                new SQL()
                        .select("id")
                        .from("author")
                        .where("status", 1)
        );
```

### Nested Subqueries

Every `from` subquery (derived table) must carry an alias — use `from(sql, "x")`, `.as("x")` or `sql.asTable("x")`. A missing alias throws `GyjdbcException` at render time (MySQL reports 1248 `Every derived table must have its own alias`, while H2 silently accepts it, which is easy to miss in local tests).

```java
// complex nest select sql is ok — alias each derived table via asTable
new SQL().select("*").from(
        new SQL().select("a.*").from(
                new SQL().select("b.*").from(
                        new SQL().select("c.*").from(
                                new SQL().select("d.*").from(
                                        new SQL().select("e.*").from("nestTable").asTable("e")
                                ).where("key", "k1").asTable("d")
                        ).asTable("c")
                ).like("keyLike","Lie").asTable("b")
                        .unionAll().select("f.*").from("f").isNotNull("notNull")
        ).where("condition", "1").asTable("a")
);
```

### SQL Functions via FuncBuilder

`FuncBuilder` builds SQL function expressions as immutable, nestable `FuncExpr` objects with chained aliases (`.as(alias)`). The **parameter convention** is the key to using it correctly:

- `String` → **raw SQL** (column name / expression / variable), concatenated as-is, **never quoted**;
- `TypeFunction` (e.g. `TbUser::getAge`) → resolved to the mapped column name (respects `@Column`);
- `FuncExpr` → an already-composed expression (result of `col()` / `lit()` / another function);
- value parameters (`Object`) → **literals**: `String` is auto-quoted and escaped (`'` → `''`, `\` → `\\`, plus NUL / LF / CR / Ctrl-Z), `Number` / `Boolean` are output as-is, `null` becomes `NULL`.

Columns and literals are therefore distinguished at the type level — use `col("...")` / a bare `String` for columns, `lit("...")` for literal strings, and a plain value for numbers, so you never hand-write quotes. Note that `String` column / expression parameters are concatenated verbatim by design: their content is the caller's responsibility, so never pass untrusted input as a column name.

```java
import static com.gysoft.jdbc.bean.FuncBuilder.*;

// Aggregate + alias: SELECT COUNT(id) AS total, MAX(age) AS maxAge FROM tb_user
new SQL().select(count("id").as("total"), max("age").as("maxAge"))
        .from("tb_user");

// Lambda references + lit() literal: CONCAT(realName, ', ', name) AS display
new SQL().select(concat(TbUser::getRealName, lit(", "), TbUser::getName).as("display"))
        .from(TbUser.class);

// String = raw column, Object value = literal (auto-quoted & escaped): IFNULL(remark, 'no remark')
new SQL().select(ifNull("remark", "no remark").as("remark"))
        .from("tb_order");

// Conditional + date functions
new SQL().select(
                caseWhen("salary > 10000", "high", "normal").as("level"),
                dateFormat("create_time", "%Y-%m-%d").as("day"),
                year(now()).as("current_year")
        ).from("tb_user");
```

Available function groups: aggregates (`count`, `countDistinct`, `sum`, `avg`, `max`, `min`, `groupConcat`, `groupConcatDistinct`); string (`concat`, `concat_ws`, `length`, `charLength`, `substring`, `upper`, `lower`, `ltrim`, `rtrim`, `trim`, `left`, `right`, `replace`, `findInSet`, `locate`, `position`, `instr`, `elt`, `insert`); numeric (`abs`, `ceil`, `floor`, `round`, `truncate`, `mod`, `rand`); date/time (`now`, `curdate`, `curtime`, `dateFormat`, `format`, `dateAdd`, `dateSub`, `strToDate`, `month`, `monthname`, `week`, `year`, `hour`, `minute`, `weekday`, `dayname`, `date`); conditional (`ifNull`, `_if`, `caseWhen`); JSON (`jsonExtract`, `jsonUnquote`, `jsonContains`, `jsonSet`, `jsonRemove`, `jsonObject`, `jsonArray`); misc (`distinct`, `convertUsingGbk`, `unixTimeStamp`, `fromUnixTime`).

### Complex UPDATE

`SQL` supports updating aliased tables, join updates, field-reference assignments, and subquery assignments. Use `FieldReference` when the right-hand side should be treated as a column or expression rather than a parameter value.

```java
import com.gysoft.jdbc.bean.FieldReference;

// UPDATE tb_user u SET u.email = ?, u.real_name = ? WHERE u.name = ?
new SQL()
        .update("tb_user", "u")
        .set("u.email", "13888888888@163.com")
        .set("u.real_name", "Yuanlin")
        .where("u.name", "Smith");

// UPDATE tb_user u INNER JOIN tb_account a ON u.id = a.user_id
// SET u.email = a.email, u.mobile = a.mobile WHERE a.status = ?
new SQL()
        .update("tb_user", "u")
        .innerJoin("tb_account", "a")
        .on("u.id", "a.user_id")
        .set("u.email", new FieldReference("a.email"))
        .set("u.mobile", new FieldReference("a.mobile"))
        .where("a.status", 1);

// UPDATE tb_score SET (avg_score,max_score) = (SELECT ...)
new SQL()
        .update("tb_score")
        .set(
                "(avg_score,max_score)",
                new SQL()
                        .select("AVG(score)", "MAX(score)")
                        .from("tb_score_detail")
                        .where("student_id", studentId)
        )
        .where("student_id", studentId);
```

### Complex DELETE

Delete statements also support aliases, multi-table deletes, delete with joins, field-reference comparisons, and subquery conditions.

```java
import com.gysoft.jdbc.bean.FieldReference;

// DELETE FROM tb_user WHERE age > ?
new SQL()
        .delete()
        .from("tb_user")
        .gt("age", 60);

// DELETE u FROM tb_user u INNER JOIN tb_account a ON u.id = a.user_id
// WHERE a.status = ? AND u.is_active = ?
new SQL()
        .delete("u")
        .from("tb_user")
        .as("u")
        .innerJoin("tb_account", "a")
        .on("u.id", "a.user_id")
        .where("a.status", 0)
        .and("u.is_active", 0);

// DELETE orders,items FROM orders,items
// WHERE orders.userid = items.userid AND orders.orderid = items.orderid AND orders.date <= ?
new SQL()
        .delete("orders,items")
        .from("orders,items")
        .where("orders.userid", new FieldReference("items.userid"))
        .and("orders.orderid", new FieldReference("items.orderid"))
        .let("orders.date", "2000/03/01");

// DELETE FROM tb_user WHERE id NOT IN(SELECT ...)
new SQL()
        .delete()
        .from("tb_user")
        .notIn(
                "id",
                new SQL()
                        .select("user_id")
                        .from("tb_order")
                        .where("status", "PAID")
        );
```

## Multi-DataSource Support

GyJdbc provides `JdbcRoutingDataSource`, which selects a data source by key or group. Groups support load-balancing strategies — useful for read/write splitting, multiple replicas, tenant databases, etc.

### Spring Boot Configuration Example

```java
import com.gysoft.jdbc.multi.JdbcRoutingDataSource;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.HashMap;
import java.util.Map;

@Configuration
public class DatasourceConf {

    @Bean(name = "primary")
    @Primary
    @ConfigurationProperties(prefix = "spring.datasource.primary")
    public HikariDataSource primary() {
        return new HikariDataSource();
    }

    @Bean(name = "secondary")
    @ConfigurationProperties(prefix = "spring.datasource.secondary")
    public HikariDataSource secondary() {
        return new HikariDataSource();
    }

    @Bean(name = "third")
    @ConfigurationProperties(prefix = "spring.datasource.third")
    public HikariDataSource third() {
        return new HikariDataSource();
    }

    @Bean(name = "dataSource")
    public DataSource dataSource(
            @Qualifier("primary") DataSource primary,
            @Qualifier("secondary") DataSource secondary,
            @Qualifier("third") DataSource third) {

        JdbcRoutingDataSource routingDataSource = new JdbcRoutingDataSource();
        routingDataSource.setDefaultLookUpKey("primary");

        Map<Object, Object> targetDataSources = new HashMap<>();
        targetDataSources.put("primary", primary);
        targetDataSources.put("secondary", secondary);
        targetDataSources.put("third", third);
        routingDataSource.setTargetDataSources(targetDataSources);

        Map<String, String> dataSourceKeysGroup = new HashMap<>();
        dataSourceKeysGroup.put("master", "primary");
        dataSourceKeysGroup.put("slave", "secondary,third");
        routingDataSource.setDataSourceKeysGroup(dataSourceKeysGroup);

        return routingDataSource;
    }

    @Bean(name = "jdbcTemplate")
    public JdbcTemplate jdbcTemplate(@Qualifier("dataSource") DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }
}
```

### Enable Annotation Binding

```java
import com.gysoft.jdbc.multi.BindPointAspectRegistar;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.EnableAspectJAutoProxy;

@SpringBootApplication
@EnableAspectJAutoProxy(proxyTargetClass = true)
@Import(BindPointAspectRegistar.class)
public class SystemApp {

    public static void main(String[] args) {
        SpringApplication.run(SystemApp.class, args);
    }
}
```

### Using `@BindPoint`

```java
import com.gysoft.jdbc.multi.BindPoint;
import com.gysoft.jdbc.multi.balance.RandomLoadBalance;

// Randomly select a data source from the slave group
@BindPoint(group = "slave", loadBalance = RandomLoadBalance.class)
public List<TbUser> queryFromSlave() throws Exception {
    return tbUserDao.queryAll();
}

// Bind to a specific data source
@BindPoint(key = "secondary")
public int updateSecondary(TbUser user) throws Exception {
    return tbUserDao.update(user);
}
```

### Binding at the DAO Call Level

```java

use the scoped API so the complete operation stays on one data source:

```java
import com.gysoft.jdbc.multi.DataSourceContext;

PageResult<TbUser> result = DataSourceContext.withDataSource(
        "secondary",
        () -> tbUserDao.pageQuery(page)
);

DataSourceContext.withDataSourceGroup(
        "slave",
        RoundRobinLoadBalance.class,
        () -> tbUserDao.batchSave(users)
);
```

Scopes may be nested. Leaving an inner scope restores the outer data source, and an exception still clears the binding.

When Spring transactions are used, the scope must wrap the transactional entry point so routing is established before the transaction obtains a connection:

```java
DataSourceContext.withDataSource("secondary", transactionalService::execute);
```

A transaction cannot change its physical data source after it has obtained a connection. `@BindPoint` runs before transaction advice, while atomic work across multiple data sources still requires a dedicated distributed transaction solution.

> **Note: bindings apply only to the current thread.** Bindings from `@BindPoint` / `DataSourceContext.withDataSource` are stored in a thread-local variable and are **not propagated to child threads**. In asynchronous scenarios (`@Async`, `CompletableFuture`, thread-pool tasks), a child thread cannot see the outer binding, and its database operations fall back to the default data source (`defaultLookUpKey`). To target a data source inside an async task, bind explicitly within the child thread — pass the key/group as an argument and call `DataSourceContext.withDataSource(...)` inside the child thread.

Data source resolution priority:

```text
ThreadLocal binding stack top (last pushed wins, from @BindPoint or DataSourceContext) > JdbcRoutingDataSource.defaultLookUpKey
```

Within `@BindPoint`: method annotation > class annotation.

## Testing

GyJdbc ships with two layers of tests. Both run with plain `mvn test` — no Docker or external database is required.

### SQL-Generation Unit Tests (no database)

Verify that the builders produce the expected SQL string and parameters.

- [`CSqlTest.java`](https://github.com/SpringStudent/GyJdbc/blob/master/src/test/java/com/gysoft/jdbc/sqltest/CSqlTest.java) — SQL builder syntax and dynamic `Criteria` condition assembly: select/insert/update/delete, join, union, subqueries, aggregate functions, create/truncate/drop, and more.

### H2 Integration Tests (in-memory, MySQL mode)

Run the DAO against a real in-memory H2 database in MySQL compatibility mode, covering behaviors that only surface against a real database.

- [`AbstractJdbcIT.java`](https://github.com/SpringStudent/GyJdbc/blob/master/src/test/java/com/gysoft/jdbc/jdbctest/AbstractJdbcIT.java) — base class: H2 connection (`MODE=MySQL`), table DDL, reflective `jdbcTemplate` injection.
- [`EntityDaoImplIT.java`](https://github.com/SpringStudent/GyJdbc/blob/master/src/test/java/com/gysoft/jdbc/jdbctest/EntityDaoImplIT.java) — full DAO behavior: entity mapping, CRUD, batch operations, pagination, criteria queries, join/union/subquery, `xxxIfAbsent`, and DDL operations.
- [`JdbcRoutingDataSourceIT.java`](https://github.com/SpringStudent/GyJdbc/blob/master/src/test/java/com/gysoft/jdbc/jdbctest/JdbcRoutingDataSourceIT.java) — programmatic multi-data-source routing and master/slave data isolation.

### Running the Tests

```bash
mvn test                        # run everything, including the *IT integration tests
mvn -Dtest=CSqlTest test        # SQL-generation unit tests only
mvn -Dtest=EntityDaoImplIT test # H2 integration tests only
```

## Important Notes

### like Does Not Escape Wildcards

`like` / `likeR` / `likeL` / `startsWith` / `endsWith` (and their `or*` / `not*` variants) only add the surrounding `%`; `%`, `_` and `\` in the value are **not** escaped. Escape them yourself when you need a literal match (backslash is the escape character under MySQL's default `sql_mode`):

```java
new Criteria().like("name", "50\\%\\_off");   // bound value: %50\%\_off%
```

Values are always bound as `?` parameters — this is about LIKE semantics only, not SQL injection.

### INSERT ... SELECT Renders in One Pass

`insertInto(...).select(...).from(...)` is rendered as a single `INSERT INTO t (..) SELECT .. FROM ..`; the builder no longer flips `sqlType` behind the scenes, so the same `SQL` object can be rendered repeatedly and shared across threads. Note that the SELECT part of `INSERT ... SELECT` does not support `union` in the same pipeline — wrap it in a derived table instead: `from(unionSql, "u")`.

### Data-Source Binding Is Thread-Local

Bindings from `@BindPoint` / `DataSourceContext.withDataSource` are stored in a `ThreadLocal` and are **not propagated to child threads**. In async scenarios (`@Async`, thread pools), a child thread cannot see the outer binding and its DB operations fall back to the default data source. To target a data source inside an async task, bind explicitly within the child thread.

## More Examples

- SQL-generation tests: [CSqlTest.java](https://github.com/SpringStudent/GyJdbc/blob/master/src/test/java/com/gysoft/jdbc/sqltest/CSqlTest.java)
- H2 integration tests: [EntityDaoImplIT.java](https://github.com/SpringStudent/GyJdbc/blob/master/src/test/java/com/gysoft/jdbc/jdbctest/EntityDaoImplIT.java), [JdbcRoutingDataSourceIT.java](https://github.com/SpringStudent/GyJdbc/blob/master/src/test/java/com/gysoft/jdbc/jdbctest/JdbcRoutingDataSourceIT.java)
- Sample projects:
  - [remote-desktop-control](https://github.com/SpringStudent/remote-desktop-control)
  - [webrtc-meetings](https://github.com/SpringStudent/webrtc-meetings)

## License

GyJdbc is open source under the Apache License 2.0.
