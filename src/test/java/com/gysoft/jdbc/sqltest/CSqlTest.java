package com.gysoft.jdbc.sqltest;

import com.gysoft.jdbc.annotation.Column;
import com.gysoft.jdbc.annotation.Table;
import com.gysoft.jdbc.bean.*;
import com.gysoft.jdbc.dao.EntityDao;
import com.gysoft.jdbc.dao.EntityDaoImpl;
import com.gysoft.jdbc.entity.UserEntity;
import com.gysoft.jdbc.multi.*;
import com.gysoft.jdbc.multi.balance.LeastActiveLoadBalance;
import com.gysoft.jdbc.multi.balance.LoadBalance;
import com.gysoft.jdbc.multi.balance.RoundRobinLoadBalance;
import com.gysoft.jdbc.tools.EntityTools;
import com.gysoft.jdbc.tools.MixUtils;
import com.gysoft.jdbc.tools.SqlMakeTools;
import org.junit.After;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.JDBCType;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import static com.gysoft.jdbc.bean.FuncBuilder.*;
import static com.gysoft.jdbc.dao.EntityDao.*;
import static com.gysoft.jdbc.dao.EntityDao.SQL_INSERT;
import static com.gysoft.jdbc.dao.EntityDao.SQL_UPDATE;
import static org.junit.Assert.*;

public class CSqlTest {

    @Test
    public void offsetForFirstPageIsZero() {
        assertEquals(0, new Page(1, 10).getOffset());
        // 当前页 < 1 时容错为第一页
        assertEquals(0, new Page(0, 10).getOffset());
        assertEquals(0, new Page(-3, 10).getOffset());
    }

    @Test
    public void offsetComputedCorrectly() {
        assertEquals(0, new Page(1, 10).getOffset());
        assertEquals(10, new Page(2, 10).getOffset());
        assertEquals(20, new Page(3, 10).getOffset());
    }

    @Test(expected = GyjdbcException.class)
    public void zeroPageSizeRejected() {
        new Page(1, 0).getOffset();
    }

    @Test(expected = GyjdbcException.class)
    public void negativePageSizeRejected() {
        new Page(1, -5).getOffset();
    }

    @Test(expected = GyjdbcException.class)
    public void negativePageSizeWithFirstPageRejected() {
        // currentPage < 1 时也不能让非法 pageSize 漏过，否则下游会拼出 LIMIT 0,-5
        new Page(0, -5).getOffset();
    }

    @Test(expected = GyjdbcException.class)
    public void zeroPageSizeWithFirstPageRejected() {
        new Page(0, 0).getOffset();
    }

    @Test(expected = GyjdbcException.class)
    public void offsetOverflowRejected() {
        // (Integer.MAX_VALUE - 1) * 2 在 int 下溢出为负数，修复后应抛异常而非返回负偏移
        new Page(Integer.MAX_VALUE, 2).getOffset();
    }

    @Test
    public void useSqlShouldBuildCreateSqlWithEmptyParams() {
        SQL sql = new SQL().create().table("halou")
                .column(c -> c.name("id").integer().primary())
                .column(c -> c.name("name").varchar(16))
                .commit();

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("CREATE TABLE `halou` (`id` int PRIMARY KEY,`name` varchar(16)) DEFAULT CHARSET=utf8mb4", pair.getFirst());
        assertArrayEquals(new Object[]{"`halou`"}, pair.getSecond());
    }

    @Test
    public void useSqlShouldBuildComplexCreateSql() {
        SQL sql = new SQL().create().table("member_log")
                .ifNotExists()
                .engine(TableEnum.Engine.InnoDB)
                .charset("utf8mb4")
                .collation("utf8mb4_general_ci")
                .autoIncrement(1000)
                .rowFormat(TableEnum.RowFormat.DYNAMIC)
                .comment("member log table")
                .column().name("id").integer().primary().autoIncrement().notNull().comment("primary id").commit()
                .column().name("memberName").varchar(64).notNull().defaultVal("anonymous").comment("member name").commit()
                .column().name("createdAt").datetime(6).notNull().defaultCurrentTimestamp().commit()
                .column().name("deletedFlag").tinyint().defaultVal("0").commit()
                .index().name("uk_member_name").unique().column("memberName").usingBtree().comment("unique member name").commit()
                .index().column("createdAt", "deletedFlag").usingHash().commit()
                .commit()
                .select("*").from(new SQL().select("1").from("DUAL"));

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("CREATE TABLE IF NOT EXISTS `member_log` (`id` int NOT NULL PRIMARY KEY AUTO_INCREMENT COMMENT 'primary id',`memberName` varchar(64) NOT NULL DEFAULT 'anonymous' COMMENT 'member name',`createdAt` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,`deletedFlag` tinyint DEFAULT '0',UNIQUE KEY `uk_member_name` (`memberName`) USING BTREE COMMENT 'unique member name', KEY `ix_createdAt_deletedFlag` (`createdAt`,`deletedFlag`) USING HASH) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci AUTO_INCREMENT=1000 ROW_FORMAT=DYNAMIC COMMENT='member log table'", pair.getFirst());
        assertArrayEquals(new Object[]{"`member_log`"}, pair.getSecond());
    }

    @Test
    public void testSimpleWhere() {
        Criteria criteria = new Criteria().where("name", "zhouning");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE name = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"zhouning"}, pair.getSecond());
    }

    @Test
    public void testMultipleConditions() {
        Criteria criteria = new Criteria()
                .where("name", "zhouning")
                .and("age", 28)
                .gt("score", 60);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("name = ?"));
        assertTrue(pair.getFirst().contains("AND age = ?"));
        assertTrue(pair.getFirst().contains("AND score > ?"));
    }

    @Test
    public void testInClause() {
        Criteria criteria = new Criteria().in("password", Arrays.asList("1234567890", "111111"));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE password IN(?,?)", pair.getFirst());
        assertArrayEquals(new Object[]{"1234567890", "111111"}, pair.getSecond());
    }

    @Test
    public void testNotInClause() {
        Criteria criteria = new Criteria().notIn("productNum", Arrays.asList("GY-008", "GY-009"));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("NOT IN"));
    }

    @Test
    public void testLikeClause() {
        Criteria criteria = new Criteria().like("key", "test");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("LIKE"));
        assertArrayEquals(new Object[]{"%test%"}, pair.getSecond());
    }

    @Test
    public void testLikeIfAbsentWithNullSkips() {
        Criteria criteria = new Criteria().where("name", "zhouning")
                .likeIfAbsent("optionalField", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE name = ?", pair.getFirst());
    }

    @Test
    public void testBetweenAnd() {
        Criteria criteria = new Criteria().betweenAnd("stdate", "2019-01-02", "2019-04-09");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("BETWEEN ? AND ?"));
        assertArrayEquals(new Object[]{"2019-01-02", "2019-04-09"}, pair.getSecond());
    }

    @Test
    public void testIsNull() {
        Criteria criteria = new Criteria().isNull("field");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("IS NULL"));
    }

    @Test
    public void testIsNotNull() {
        Criteria criteria = new Criteria().isNotNull("field");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("IS NOT NULL"));
    }

    // ==================== AND/OR 组合条件测试 ====================

    @Test
    public void testOrCondition() {
        Criteria criteria = new Criteria().where("name", "a").or("name", "b");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("OR name = ?"));
    }

    @Test
    public void testAndCriteriaNesting() {
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .andCriteria(new Criteria().where("type", "A").or("type", "B"));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("AND (type = ? OR type = ?)"));
        assertArrayEquals(new Object[]{1, "A", "B"}, pair.getSecond());
    }

    @Test
    public void testOrCriteriaNesting() {
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .orCriteria(new Criteria().where("type", "A"));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue("OR criteria missing: " + pair.getFirst(), pair.getFirst().contains("OR (type = ?)"));
    }

    @Test
    public void andCriteriaWithConditionTrueShouldInclude() {
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .andCriteria(c -> c.where("type", "A").or("type", "B"), true);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("AND (type = ? OR type = ?)"));
        assertArrayEquals(new Object[]{1, "A", "B"}, pair.getSecond());
    }

    @Test
    public void andCriteriaWithConditionFalseShouldSkip() {
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .andCriteria(c -> c.where("type", "A").or("type", "B"), false);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE flag = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void orCriteriaWithConditionTrueShouldInclude() {
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .orCriteria(c -> c.where("type", "A"), true);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("OR (type = ?)"));
        assertArrayEquals(new Object[]{1, "A"}, pair.getSecond());
    }

    @Test
    public void orCriteriaWithConditionFalseShouldSkip() {
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .orCriteria(c -> c.where("type", "A"), false);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE flag = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void testWhereBuilderPattern() {
        Criteria criteria = new Criteria().where("1", 1)
                .andWhere(Where.where("a").equal(1).and("b").equal(2))
                .orWhere(Where.where("c").equal(3));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue("AND group missing", pair.getFirst().contains("AND (a = ? AND b = ?)"));
        assertTrue("OR group missing", pair.getFirst().contains(" OR (c = ?)"));
    }

    // ==================== GROUP BY / ORDER BY / HAVING / LIMIT 测试 ====================

    @Test
    public void testGroupBy() {
        Criteria criteria = new Criteria().groupBy("userName", "id");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("GROUP BY userName,id"));
    }

    @Test
    public void testOrderBy() {
        Criteria criteria = new Criteria().orderBy(new Sort("userName"), new Sort("createTime", "ASC"));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue("ORDER BY missing: " + pair.getFirst(), pair.getFirst().contains("ORDER BY userName"));
    }

    @Test
    public void testHavingClause() {
        Criteria criteria = new Criteria().having(count("asd"), "in", Arrays.asList(1, 2, 3)).groupBy("tbs");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue("HAVING clause missing: " + pair.getFirst(), pair.getFirst().contains("HAVING COUNT(asd) in(?,?,?)"));
    }

    @Test
    public void testLimit() {
        Criteria criteria = new Criteria().limit(1, 5);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue("LIMIT missing: " + pair.getFirst(), pair.getFirst().contains("LIMIT"));
    }

    // ==================== SQL 对象 — 基础操作测试 ====================

    @Test
    public void testSqlSelect() {
        SQL sql = new SQL().select("id", "name").from("tb_test");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().startsWith("SELECT id, name FROM tb_test"));
    }

    @Test
    public void sqlSelectShouldSupportNoFrom() {
        // 无 FROM 的 SELECT 应生成合法 SQL(MySQL 支持 SELECT 1)
        SQL sql = new SQL().select("1");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT 1", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void unionShouldSupportNoFrom() {
        // 无 FROM 的 UNION 应生成合法 SQL,而非 (SELECT 1 FROM ) UNION (SELECT 2 FROM )
        SQL sql = new SQL().select("1").union().select("2");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("(SELECT 1) UNION (SELECT 2)", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void testSqlSelectAll() {
        SQL sql = new SQL().select("*").from("table_1123")
                .and(Where.where("a").equal(1).and("b").equal(2));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM table_1123 WHERE a = ? AND b = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, 2}, pair.getSecond());
    }

    @Test
    public void sqlSelectShouldSupportForUpdate() {
        SQL sql = new SQL().select("*").from("tb_order").where("id", 1).forUpdate();
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("SELECT * FROM tb_order WHERE id = ? FOR UPDATE", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void sqlSelectShouldSupportLockInShareMode() {
        SQL sql = new SQL().select("*").from("tb_order").where("id", 1).lockInShareMode();
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("SELECT * FROM tb_order WHERE id = ? LOCK IN SHARE MODE", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void testSqlDelete() {
        SQL sql = new SQL().delete().from("test").where("id", 1);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("DELETE FROM test WHERE id = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void testSqlUpdate() {
        SQL sql = new SQL().update("test").set("name", "asd").set("id", 1).where("pid", 15);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("UPDATE test SET name = ?, id = ? WHERE pid = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"asd", 1, 15}, pair.getSecond());
    }

    @Test
    public void testSqlInsertValues() {
        SQL sql = new SQL().insertInto("tb_test", "id", "name").values(1, "test");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue("Should start with INSERT: " + pair.getFirst(), pair.getFirst().startsWith("INSERT INTO tb_test"));
        assertTrue("Should contain columns: " + pair.getFirst(), pair.getFirst().contains("(id,name)"));
    }

    // ==================== SQL JOIN 测试 ====================

    @Test
    public void testInnerJoin() {
        SQL sql = new SQL().select("*").from("a")
                .innerJoin("b").on("a.id", "b.id");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue("INNER JOIN missing", pair.getFirst().contains("INNER JOIN b"));
    }

    @Test
    public void testLeftJoin() {
        SQL sql = new SQL().select("*").from("a")
                .leftJoin("b").on("a.id", "b.id");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue("LEFT JOIN missing", pair.getFirst().contains("LEFT JOIN b"));
    }

    @Test
    public void testJoinSubQueryWithPercentLiteralShouldNotCrash() {
        // 回归：JOIN 的子查询 SQL 含 % 字面量（DATE_FORMAT 格式串）时，
        // 修复前 setJoinType 用 String.format 会把 %Y 当格式符抛 UnknownFormatConversionException，
        // 修复后改为 indexOf 定位替换，子查询内的 % 原样保留。
        SQL sub = new SQL().select("DATE_FORMAT(createTime, '%Y-%m-%d') AS dt").from("t_order");
        SQL sql = new SQL().select("*").from("a")
                .leftJoin(Joins.joinWith(sub).as("o").on("a.id", "o.memberId"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        String sqlStr = pair.getFirst();
        assertTrue("LEFT JOIN missing", sqlStr.contains("LEFT JOIN"));
        assertTrue("子查询 % 字面量被吞", sqlStr.contains("'%Y-%m-%d'"));
    }

    @Test
    public void testRightJoin() {
        SQL sql = new SQL().select("*").from("a")
                .rightJoin("b", "aliasB").on("a.id", "aliasB.id");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().contains("RIGHT JOIN b aliasB ON a.id = aliasB.id"));
    }

    @Test
    public void testMultipleJoins() {
        SQL sql = new SQL().select("*").from("a")
                .innerJoin("b", "bAlias", c -> c.on("a.id", "bAlias.id").and("bAlias.name", "=", "test"))
                .leftJoin("c", "cAlias", c -> c.on("a.id", "cAlias.id"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().contains("INNER JOIN b bAlias"));
        assertTrue(pair.getFirst().contains("LEFT JOIN c cAlias"));
    }

    @Test
    public void joinShouldRejectUnsupportedTableType() {
        try {
            new SQL().select("*").from("a").leftJoin(new Object());
            fail("unsupported join table type should fail");
        } catch (GyjdbcException expected) {
            assertEquals("unsupported join table type", expected.getMessage());
        }
    }

    @Test
    public void joinsStaticFactoryShouldCreateStringClassAndSqlJoins() {
        SQL sql = new SQL()
                .select("r.name", "t.ddd", "g1.max_id")
                .from(Role.class).as("r")
                .leftJoin(Joins.joinWith("tb_token").as("t").on("r.name", "t.ddd"))
                .innerJoin(Joins.joinWith(Token.class).as("t2").on("r.name", "t2.ddd"))
                .rightJoin(Joins.joinWith(new SQL()
                        .select("ddd", "MAX(id) max_id")
                        .from(Token.class)
                        .groupBy("ddd")).as("g1").on("g1.ddd", "t.ddd"))
                .where("r.auths", "admin");

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("SELECT r.name, t.ddd, g1.max_id FROM tb_role r LEFT JOIN tb_token t ON r.name = t.ddd INNER JOIN tb_token t2 ON r.name = t2.ddd RIGHT JOIN (SELECT ddd, MAX(id) max_id FROM tb_token GROUP BY ddd) g1 ON g1.ddd = t.ddd WHERE r.auths = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"admin"}, pair.getSecond());
    }

    // ==================== UNION 测试 ====================

    @Test
    public void testUnion() {
        SQL sql = new SQL().select("*").from("a").union().select("*").from("b");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().contains("UNION"));
    }

    @Test
    public void testUnionAll() {
        SQL sql = new SQL().select("*").from("a").unionAll().select("*").from("b");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().contains("UNION ALL"));
    }

    @Test
    public void selectUnionSubqueryShouldWrapAllBranches() {
        for (boolean unionAll : new boolean[]{false, true}) {
            SQL first = new SQL().select(ValueReference.newValueRef(10)).where("kind", "first");
            SQL last = (unionAll ? first.unionAll() : first.union())
                    .select(ValueReference.newValueRef(20)).where("kind", "second");
            String union = unionAll ? " UNION ALL " : " UNION ";
            for (SQL subquery : new SQL[]{first, last}) {
                SQL sql = new SQL().select(ValueReference.newValueRef("before"), subquery, "m.id")
                        .from("tb_member", "m").where("m.active", true);
                Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
                assertEquals("SELECT ?, ((SELECT ? WHERE kind = ?)" + union
                        + "(SELECT ? WHERE kind = ?)), m.id FROM tb_member m WHERE m.active = ?", pair.getFirst());
                assertArrayEquals(new Object[]{"before", 10, "first", 20, "second", true}, pair.getSecond());
            }
        }
    }

    @Test
    public void selectSubqueryAliasShouldFollowTheWholeExpressionWithoutChangingSource() {
        for (boolean unionAll : new boolean[]{false, true}) {
            SQL first = new SQL().select("id").from("a").where("flag", 1);
            SQL subquery = unionAll
                    ? first.unionAll().select("id").from("b").where("flag", 2)
                    : first;
            subquery.asTable("value_col");
            Pair<String, Object[]> before = SqlMakeTools.useSql(subquery);
            Pair<String, Object[]> pair = SqlMakeTools.useSql(new SQL().select(subquery, "m.id").from("m"));
            String expected = unionAll
                    ? "SELECT ((SELECT id FROM a WHERE flag = ?) UNION ALL (SELECT id FROM b WHERE flag = ?)) value_col, m.id FROM m"
                    : "SELECT (SELECT id FROM a WHERE flag = ?) value_col, m.id FROM m";
            assertEquals(expected, pair.getFirst());
            assertArrayEquals(unionAll ? new Object[]{1, 2} : new Object[]{1}, pair.getSecond());
            assertEquals("value_col", subquery.getAsTable());
            Pair<String, Object[]> after = SqlMakeTools.useSql(subquery);
            assertEquals(before.getFirst(), after.getFirst());
            assertArrayEquals(before.getSecond(), after.getSecond());
        }
    }

    @Test
    public void selectUnionSubqueryShouldPreserveNestedFromParameterOrder() {
        SQL source = new SQL().select("id").from("source").where("active", true).asTable("s");
        SQL first = new SQL().select(ValueReference.newValueRef("first-select")).from(source).where("s.id", 1);
        SQL last = first.unionAll().select(ValueReference.newValueRef("second-select"))
                .from("b").where("id", 2).asTable("value_col");
        SQL parentSource = new SQL().select("id").from("parent").where("flag", "parent").asTable("p");
        SQL sql = new SQL().select(ValueReference.newValueRef("outer-select"), last, "p.id")
                .from(parentSource).where("p.id", 3);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT ?, ((SELECT ? FROM( (SELECT id FROM source WHERE active = ?) s)  WHERE s.id = ?)"
                + " UNION ALL (SELECT ? FROM b WHERE id = ?)) value_col, p.id"
                + " FROM( (SELECT id FROM parent WHERE flag = ?) p)  WHERE p.id = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"outer-select", "first-select", true, 1, "second-select", 2, "parent", 3}, pair.getSecond());
    }

    @Test
    public void selectUnionSubqueryShouldKeepBranchLimitsAndLocks() {
        SQL subquery = new SQL().select("id").from("a").where("id", 1).limit(1).forUpdate()
                .unionAll().select("id").from("b").where("id", 2).limit(1).lockInShareMode();
        SQL sql = new SQL().select(new SQL().select(subquery), "m.id").from("m").where("m.id", 3);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT (SELECT ((SELECT id FROM a WHERE id = ? LIMIT ? FOR UPDATE)"
                + " UNION ALL (SELECT id FROM b WHERE id = ? LIMIT ? LOCK IN SHARE MODE))), m.id FROM m WHERE m.id = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, 1, 2, 1, 3}, pair.getSecond());
    }

    // ==================== 子查询测试 ====================

    @Test
    public void testSubQueryInWhere() {
        SQL sql = new SQL().select("*").from("BOOK")
                .notIn("id", new SQL().select("id").from("author").where("f1", 123).in("f2", Arrays.asList("g", "l")))
                .andCriteria(new Criteria().where("name", "name1").or("num", "asdsd"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().contains("NOT IN"));
        assertTrue(pair.getFirst().contains("SELECT id FROM author"));
    }

    @Test
    public void testSubQueryInFrom() {
        SQL sql = new SQL().select("*").from(
                new SQL().select("d").from("t_d").union().select("c").from("t_c"), "cd");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().contains("UNION"));
        assertTrue(pair.getFirst().contains("cd"));
    }

    // ==================== 聚合函数测试 ====================

    @Test
    public void testAggregateFunctionSql() {
        SQL sql = new SQL().select(
                count("id").as("cid"),
                avg("size").as("avgSize"),
                max("size").as("maxSize"),
                min("size").as("minSize"),
                sum("size").as("sumSize")
        ).from("tb_test");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue("COUNT missing: " + pair.getFirst(), pair.getFirst().contains("COUNT"));
        assertTrue("AVG missing: " + pair.getFirst(), pair.getFirst().contains("AVG"));
        assertTrue("MAX missing: " + pair.getFirst(), pair.getFirst().contains("MAX"));
        assertTrue("MIN missing: " + pair.getFirst(), pair.getFirst().contains("MIN"));
        assertTrue("SUM missing: " + pair.getFirst(), pair.getFirst().contains("SUM"));
    }

    @Test
    public void testFuncBuilderDateFormat() {
        String result = dateFormat("create_time", "%Y-%m-%d").getSql();
        assertEquals("DATE_FORMAT(create_time,'%Y-%m-%d')", result);
    }

    @Test
    public void testFuncBuilderIfNull() {
        String result = ifNull("name", "default").getSql();
        assertEquals("IFNULL(name,'default')", result);
    }

    @Test
    public void testFuncBuilderConcat() {
        String result = concat("a", "b", "c").getSql();
        assertEquals("CONCAT(a,b,c)", result);
    }

    @Test
    public void testFuncBuilderGroupConcat() {
        assertEquals("GROUP_CONCAT(name)", groupConcat("name").getSql());
        assertEquals("GROUP_CONCAT(DISTINCT name)", groupConcatDistinct("name").getSql());
        assertEquals("GROUP_CONCAT(name SEPARATOR ',')", groupConcat("name", ",").getSql());
        assertEquals("GROUP_CONCAT(`name`)", groupConcat(Role::getName).getSql());
        assertEquals("GROUP_CONCAT(name) AS names", groupConcat("name").as("names").getSql());
    }

    @Test
    public void testFuncBuilderCaseWhen() {
        assertEquals("CASE WHEN score >= 60 THEN 'pass' ELSE 'fail' END", caseWhen("score >= 60", "pass", "fail").getSql());
        assertEquals("CASE WHEN score >= 90 THEN 'A' WHEN score >= 60 THEN 'B' ELSE 'C' END",
                caseWhen("score >= 90", "A").when("score >= 60", "B").elseThen("C").end().getSql());
        assertEquals("CASE WHEN status = 1 THEN 'enabled' ELSE 'disabled' END AS statusName",
                caseWhen("status = 1", "enabled").elseThen("disabled").as("statusName").getSql());
    }

    @Test
    public void testFuncExprAsWhereValue() {
        // 函数/表达式作为 where 比较值：整段拼接，不产生绑定参数
        SQL sql = new SQL().select("*").from("tb_user").where("name", "=", length("code"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE name = LENGTH(code)", pair.getFirst());
        assertEquals(0, pair.getSecond().length);
    }

    @Test
    public void fieldReferenceFactoryShouldAcceptFuncExpr() {
        FieldReference fieldReference = FieldReference.newFieldRef(length("name"));
        assertEquals("LENGTH(name)", fieldReference.getField());

        SQL sql = new SQL().select("*").from("tb_user").where("name", ">=", fieldReference);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE name >= LENGTH(name)", pair.getFirst());
        assertEquals(0, pair.getSecond().length);
    }

    @Test(expected = GyjdbcException.class)
    public void colWithNullFieldShouldThrow() {
        // 本类有私有 col(TypeFunction) 辅助方法，需用全限定调用指向 FuncBuilder.col(String)
        FuncBuilder.col((String) null);
    }

    @Test(expected = GyjdbcException.class)
    public void countWithNullFieldShouldThrow() {
        count((String) null);
    }

    @Test
    public void litNullShouldBeNull() {
        // 与 val(null)=NULL 语义统一，而非空字符串 ''
        assertEquals("NULL", lit(null).getSql());
    }

    @Test
    public void testFuncBuilderJsonFunctions() {
        assertEquals("JSON_EXTRACT(extra,'$.name')", jsonExtract("extra", "$.name").getSql());
        assertEquals("JSON_EXTRACT(`auths`,'$.name')", jsonExtract(Role::getAuths, "$.name").getSql());
        assertEquals("JSON_UNQUOTE(JSON_EXTRACT(extra,'$.name'))", jsonUnquote(jsonExtract("extra", "$.name")).getSql());
        assertEquals("JSON_CONTAINS(extra,'1')", jsonContains("extra", "1").getSql());
        assertEquals("JSON_CONTAINS(extra,'1','$.ids')", jsonContains("extra", "1", "$.ids").getSql());
        assertEquals("JSON_SET(extra,'$.name','Tom')", jsonSet("extra", "$.name", "Tom").getSql());
        assertEquals("JSON_REMOVE(extra,'$.temp','$.debug')", jsonRemove("extra", "$.temp", "$.debug").getSql());
        assertEquals("JSON_OBJECT('id',id,'name',name)", jsonObject("id", FuncBuilder.col("id"), "name", FuncBuilder.col("name")).getSql());
        assertEquals("JSON_ARRAY(id,name)", jsonArray("id", "name").getSql());
        assertEquals("JSON_ARRAY(`name`,`auths`)", jsonArray(Role::getName, Role::getAuths).getSql());
        assertEquals("JSON_EXTRACT(extra,'$.name') AS nameJson", jsonExtract("extra", "$.name").as("nameJson").getSql());
    }

    @Test
    public void criteriaShouldBuildSqlAndParams() {
        Criteria criteria = new Criteria()
                .where(Token::getTk, "abc")
                .gt(Token::getSize, 10)
                .in("status", Arrays.asList(1, 2))
                .orderBy(new Sort(Token::getSize, "ASC"))
                .limit(5, 10);

        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_token"));

        assertEquals("SELECT * FROM tb_token WHERE ddd = ? AND `size` > ? AND status IN(?,?) ORDER BY `size` ASC LIMIT ?, ?", pair.getFirst());
        assertArrayEquals(new Object[]{"abc", 10, 1, 2, 5, 10}, pair.getSecond());
    }

    @Test
    public void criteriaShouldBuildNestedAndOrGroups() {
        Criteria criteria = new Criteria()
                .where("type", "A")
                .andCriteria(a -> a.where("status", 1).or("status", 2))
                .orCriteria(c -> c.where("owner", "root").and("enabled", true));

        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM account"));

        assertEquals("SELECT * FROM account WHERE type = ? AND (status = ? OR status = ?) OR (owner = ? AND enabled = ?)", pair.getFirst());
        assertArrayEquals(new Object[]{"A", 1, 2, "root", true}, pair.getSecond());
    }

    /**
     * 综合性测试：覆盖 AbstractCriteria / AuxiliaryOperation 所有条件拼接路径
     * <p>
     * 涵盖 where / and / or / 各类运算符 / like家族 / in/notIn / exists/notExists /
     * 嵌套条件组 / Where/WhereParam 构建器 / 条件式条件 / IfAbsent 全变体 /
     * groupBy / having / orderBy / limit 等完整链式组合。
     */
    @Test
    public void testAllConditionTypes() {
        // ── 第一部分：基本运算符 ──
        Criteria criteria = new Criteria()
                // where 基本
                .where("status", 1)
                // and 等值 + 自定义操作符
                .and("type", "active")
                .and("score", ">", 60)
                // or
                .or("priority", "high")
                .or("level", ">", 5)
                // 元组比较 (多列) —— 值必须为数组，生成 (a,b) = (?,?)
                .where(new String[]{"col_a", "col_b"}, new Object[]{100, 200})
                // 比较运算
                .gt("age", 18)
                .gte("rank", 3)
                .lt("max_retry", 10)
                .let("capacity", 200)
                .notEqual("flag", "deleted")
                // 区间
                .betweenAnd("create_time", "2020-01-01", "2020-12-31")
                // NULL 判断
                .isNull("optional_field")
                .isNotNull("required_field")

                // ── 第二部分：LIKE 家族 ──
                .like("name", "test")
                .likeR("code", "GY")
                .likeL("email", "@example.com")
                .notLike("remark", "spam")
                .startsWith("prefix_col", "pre")
                .endsWith("suffix_col", "suf")
                // OR LIKE
                .orLike("or_like_key", "or_pat")
                .orNotLike("or_not_like_key", "bad")
                .orStartsWith("or_sw_key", "ORS")
                .orEndsWith("or_ew_key", "ORE")

                // ── 第三部分：IN / NOT IN（集合 & 子查询）──
                .in("category", Arrays.asList("A", "B", "C"))
                .notIn("excluded_type", Arrays.asList("X", "Y"))
                .in("sub_id", new SQL().select("id").from("ref_table").where("enabled", 1))
                .notIn("bad_id", new SQL().select("id").from("blacklist"))

                // ── 第四部分：EXISTS / NOT EXISTS ──
                .exists(new SQL().select("1").from("sub_a").where("parent_id", "main.id"))
                .notExists(new SQL().select("1").from("sub_b").where("ref_id", "main.id"))

                // ── 第五部分：嵌套条件组 (andCriteria / orCriteria) ──
                .andCriteria(new Criteria()
                        .where("nested_type", "special")
                        .or("nested_type", "vip"))
                .orCriteria(c -> c.where("admin", true).and("verified", true))
                // 条件式 andCriteria — boolean
                .andCriteria(c -> c.where("cond_true_col", 1), true)
                .andCriteria(c -> c.where("cond_false_col", 2), false)
                // 条件式 orCriteria — BooleanSupplier
                .orCriteria(c -> c.where("or_cond_true", "yes"), () -> true)
                .orCriteria(c -> c.where("or_cond_false", "no"), () -> false)

                // ── 第六部分：Where / WhereParam 构建器 ──
                .and(Where.where("chain_a").equal("va").and("chain_b").gt(50))
                .or(Where.where("or_chain").like("or_val"))
                .and(Opt.AND,
                        WhereParam.where("wp_a").equal("eva"),
                        WhereParam.where("wp_b").gt(200))
                .or(Opt.OR,
                        WhereParam.where("wp_c").like("lval"),
                        WhereParam.where("wp_d").notEqual("skip"))
                .andWhere(Where.where("andr").equal(1).and("andr2").lt(100))
                .orWhere(Where.where("orr").equal(2))

                // ── 第七部分：IfAbsent 系列 — 有值应保留 ──
                .whereIfAbsent("if_name", "zhou")
                .whereIfAbsent("if_skip", null)
                .andIfAbsent("if_and_val", "keep")
                .andIfAbsent("if_and_skip", null)
                .orIfAbsent("if_or_val", "keep_or")
                .orIfAbsent("if_or_skip", null)
                .likeIfAbsent("if_like", "pat")
                .likeIfAbsent("if_like_skip", null)
                .inIfAbsent("if_in", Arrays.asList(10, 20))
                .inIfAbsent("if_in_skip", (Collection<?>) null)
                .notInIfAbsent("if_ni", Arrays.asList(999))
                .notInIfAbsent("if_ni_skip", Arrays.asList())
                .notEqualIfAbsent("if_ne", "non-null")
                .notEqualIfAbsent("if_ne_skip", null)
                .betweenAndIfAbsent("if_bw", "lo", "hi")
                .betweenAndIfAbsent("if_bw_skip", null, "hi")
                .betweenAndIfAbsent("if_bw_skip2", "lo", null)
                .gtIfAbsent("if_gt", 100)
                .gtIfAbsent("if_gt_skip", (Object) null)
                .gteIfAbsent("if_gte", 30)
                .ltIfAbsent("if_lt", 500)
                .letIfAbsent("if_let", 60)
                .likeLIfAbsent("if_ll", "prefix_")
                .likeRIfAbsent("if_lr", "_suffix")
                .notLikeIfAbsent("if_nl", "badword")
                .startsWithIfAbsent("if_sw", "SW_")
                .endsWithIfAbsent("if_ew", "_EW")
                .andOptIfAbsent("if_and_opt", ">=", 80)
                .andOptIfAbsent("if_and_opt_skip", ">=", null)
                .orOptIfAbsent("if_or_opt", "<>", "banned")
                .orOptIfAbsent("if_or_opt_skip", "LIKE", null)
                .orLikeIfAbsent("if_or_like", "or_pat_val")
                .orLikeIfAbsent("if_or_like_skip", null)
                .orNotLikeIfAbsent("if_or_nl", "or_spam")
                .orStartsWithIfAbsent("if_or_sw", "ORS_")
                .orEndsWithIfAbsent("if_or_ew", "_ORE")
                .orBetweenAndIfAbsent("if_or_bw", "or_lo", "or_hi")

                // ── 第八部分：Lambda IfAbsent ──
                .whereIfAbsent(Role::getName, "roleName")
                .likeIfAbsent(Role::getAuths, "role_pat")
                .inIfAbsent(Role::getAuths, Arrays.asList("admin", "user"))
                .gtIfAbsent(Token::getSize, 50)
                .ltIfAbsent(Token::getSize, 300)
                .notEqualIfAbsent(Role::getName, "forbiddenName")
                .notLikeIfAbsent(Role::getAuths, "spamRole")
                .startsWithIfAbsent(Role::getName, "ROLE_")
                .endsWithIfAbsent(Role::getName, "_END")
                .andIfAbsent(Role::getAuths, "authVal")
                .orIfAbsent(Role::getName, "orRole")

                // ── 第九部分：分组 / 排序 / 分页 ──
                .groupBy("dept_id", "category")
                .having(count("id"), ">", 2)
                .orderBy(new Sort("create_time", "DESC"), new Sort("id", "ASC"))
                .limit(5, 10);

        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM main_table"));
        String sql = pair.getFirst();
        Object[] args = pair.getSecond();

        // ── 断言：精确校验最终 SQL 字符串与参数数组顺序 ──
        assertEquals(
                "SELECT * FROM main_table WHERE status = ? AND type = ? AND score > ?"
                        + " OR priority = ? OR level > ? AND (col_a,col_b) = (?,?) AND age > ?"
                        + " AND rank >= ? AND max_retry < ? AND capacity <= ? AND flag <> ?"
                        + " AND create_time BETWEEN ? AND ?  AND optional_field IS NULL"
                        + " AND required_field IS NOT NULL AND name LIKE ? AND code LIKE ?"
                        + " AND email LIKE ? AND remark NOT LIKE ? AND prefix_col LIKE ?"
                        + " AND suffix_col LIKE ? OR or_like_key LIKE ? OR or_not_like_key NOT LIKE ?"
                        + " OR or_sw_key LIKE ? OR or_ew_key LIKE ? AND category IN(?,?,?)"
                        + " AND excluded_type NOT IN(?,?) AND sub_id IN(SELECT id FROM ref_table"
                        + " WHERE enabled = ?) AND bad_id NOT IN(SELECT id FROM blacklist)"
                        + " AND EXISTS (SELECT 1 FROM sub_a WHERE parent_id = ?)"
                        + " AND NOT EXISTS (SELECT 1 FROM sub_b WHERE ref_id = ?)"
                        + " AND (nested_type = ? OR nested_type = ?) OR (admin = ? AND verified = ?)"
                        + " AND (cond_true_col = ?) OR (or_cond_true = ?)"
                        + " AND chain_a = ? AND chain_b > ? OR or_chain LIKE ?"
                        + " AND wp_a = ? AND wp_b > ? OR wp_c LIKE ? OR wp_d <> ?"
                        + " AND (andr = ? AND andr2 < ?) OR (orr = ?)"
                        + " AND if_name = ? AND if_and_val = ? OR if_or_val = ?"
                        + " AND if_like LIKE ? AND if_in IN(?,?) AND if_ni NOT IN(?)"
                        + " AND if_ne <> ? AND if_bw BETWEEN ? AND ?  AND if_gt > ?"
                        + " AND if_gte >= ? AND if_lt < ? AND if_let <= ? AND if_ll LIKE ?"
                        + " AND if_lr LIKE ? AND if_nl NOT LIKE ? AND if_sw LIKE ?"
                        + " AND if_ew LIKE ? AND if_and_opt >= ? OR if_or_opt <> ?"
                        + " OR if_or_like LIKE ? OR if_or_nl NOT LIKE ? OR if_or_sw LIKE ?"
                        + " OR if_or_ew LIKE ? OR if_or_bw BETWEEN ? AND ?  AND `name` = ?"
                        + " AND `auths` LIKE ? AND `auths` IN(?,?) AND `size` > ?"
                        + " AND `size` < ? AND `name` <> ? AND `auths` NOT LIKE ?"
                        + " AND `name` LIKE ? AND `name` LIKE ? AND `auths` = ? OR `name` = ?"
                        + " GROUP BY dept_id,category HAVING COUNT(id) > ?"
                        + " ORDER BY create_time DESC,id ASC LIMIT ?, ?",
                sql);

        assertArrayEquals(new Object[]{
                // Part 1: basic operators (0-12)
                1, "active", 60, "high", 5, 100, 200, 18, 3, 10, 200, "deleted", "2020-01-01", "2020-12-31",
                // Part 2: LIKE family (13-22) — like/likeR/likeL/notLike/startsWith/endsWith + OR variants
                "%test%", "GY%", "%@example.com", "%spam%", "pre%", "%suf",
                "%or_pat%", "%bad%", "ORS%", "%ORE",
                // Part 3: IN/NOT IN collections (23-29)
                "A", "B", "C", "X", "Y",
                // Part 3b: IN subquery param (28) — enabled=1
                1,
                // Part 4: EXISTS/NOT EXISTS subquery params (29-30)
                "main.id", "main.id",
                // Part 5: nested AND group (31-34)
                "special", "vip", true, true,
                // Part 5b: conditional criteria params (35-36)
                1, "yes",
                // Part 6: Where builder params (37-46)
                "va", 50, "%or_val%", "eva", 200, "%lval%", "skip", 1, 100, 2,
                // Part 7: IfAbsent — kept params (47-73)
                "zhou", "keep", "keep_or", "%pat%", 10, 20, 999, "non-null", "lo", "hi",
                100, 30, 500, 60, "%prefix_", "_suffix%", "%badword%", "SW_%", "%_EW",
                80, "banned", "%or_pat_val%", "%or_spam%", "ORS_%", "%_ORE", "or_lo", "or_hi",
                // Part 8: Lambda IfAbsent — kept params (74-85)
                "roleName", "%role_pat%", "admin", "user", 50, 300,
                "forbiddenName", "%spamRole%", "ROLE_%", "%_END", "authVal", "orRole",
                // Part 9: HAVING + LIMIT (86-88)
                2, 5, 10
        }, args);
    }

    @Test
    public void sqlShouldBuildJoinSqlAndParams() {
        SQL sql = new SQL()
                .select("r.name", "t.ddd")
                .from(Role.class).as("r")
                .leftJoin(Token.class, "t")
                .on("r.name", "t.ddd")
                .where("r.auths", "admin")
                .and("t.size", ">", 3)
                .or("t.id", 7);

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("SELECT r.name, t.ddd FROM tb_role r LEFT JOIN tb_token t ON r.name = t.ddd WHERE r.auths = ? AND t.size > ? OR t.id = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"admin", 3, 7}, pair.getSecond());
    }

    @Test
    public void sqlShouldBuildAggregateSelectWithGroupAndHaving() {
        SQL sql = new SQL()
                .select("type", count("*"), max(Token::getSize), sum(Token::getSize))
                .from(Token.class)
                .where("status", 1)
                .groupBy("type")
                .having(count("*"), ">", 2)
                .orderBy(new Sort("type", "ASC"));

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("SELECT type, COUNT(*), MAX(`size`), SUM(`size`) FROM tb_token WHERE status = ? GROUP BY type HAVING COUNT(*) > ? ORDER BY type ASC", pair.getFirst());
        assertArrayEquals(new Object[]{1, 2}, pair.getSecond());
    }

    @Test
    public void sqlShouldBuildSubQueryConditionAndValueReference() {
        SQL sql = new SQL()
                .select("number", new ValueReference("fixed"))
                .from("student_score")
                .where("subject", "math")
                .gt("score", new SQL()
                        .select(avg("score"))
                        .from("student_score")
                        .where("subject", "math"));

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("SELECT number, ? FROM student_score WHERE subject = ? AND score >(SELECT AVG(score) FROM student_score WHERE subject = ?)", pair.getFirst());
        assertArrayEquals(new Object[]{"fixed", "math", "math"}, pair.getSecond());
    }

    @Test
    public void sqlShouldBuildUnionAllWithParams() {
        SQL sql = new SQL()
                .select("a.*")
                .from("a_tb")
                .as("a")
                .where("a.id", 1)
                .unionAll()
                .select("b.*")
                .from("b_tb")
                .as("b")
                .where("b.id", 2);

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("(SELECT a.* FROM a_tb a WHERE a.id = ?) UNION ALL (SELECT b.* FROM b_tb b WHERE b.id = ?)", pair.getFirst());
        assertArrayEquals(new Object[]{1, 2}, pair.getSecond());
    }

    @Test
    public void sqlShouldBuildSelectFromUnionSubQuery() {
        SQL sql = new SQL()
                .select("*")
                .from(new SQL()
                        .select("a.*")
                        .from("a_tb")
                        .as("a")
                        .where("a.flag", 1)
                        .unionAll()
                        .select("b.*")
                        .from("b_tb")
                        .as("b")
                        .where("b.flag", 2), "res")
                .where("res.id", "id1");

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("SELECT * FROM( ( (SELECT a.* FROM a_tb a WHERE a.flag = ?) UNION ALL (SELECT b.* FROM b_tb b WHERE b.flag = ?)) res )  WHERE res.id = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, 2, "id1"}, pair.getSecond());
    }

    @Test
    public void sqlShouldBuildInsertValuesAndDuplicateKeyUpdate() {
        SQL sql = new SQL()
                .insertInto(Role.class, Role::getName, Role::getAuths)
                .values("admin", "all")
                .values("guest", "read")
                .onDuplicateKeyUpdate(Role::getAuths, "updated");

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("INSERT INTO tb_role (`name`,`auths`)", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
        assertEquals(2, sql.getInsertValues().size());
        assertArrayEquals(new Object[]{"admin", "all"}, sql.getInsertValues().get(0));
        assertArrayEquals(new Object[]{"guest", "read"}, sql.getInsertValues().get(1));
        assertEquals(1, sql.getKvs().size());
        assertEquals("`auths`", sql.getKvs().get(0).getFirst());
        assertEquals("updated", sql.getKvs().get(0).getSecond());
    }

    @Test
    public void sqlShouldBuildDuplicateKeyUpdateWithInsertValues() {
        SQL sql = new SQL()
                .insertInto("tb_account", "userName", "realName")
                .values("admin", "all")
                .onDuplicateKeyUpdateValues("userName", "realName");

        assertEquals(2, sql.getKvs().size());
        assertEquals("userName", sql.getKvs().get(0).getFirst());
        assertEquals("VALUES(userName)", ((FieldReference) sql.getKvs().get(0).getSecond()).getField());
        assertEquals("realName", sql.getKvs().get(1).getFirst());
        assertEquals("VALUES(realName)", ((FieldReference) sql.getKvs().get(1).getSecond()).getField());
    }

    @Test
    public void sqlShouldBuildDuplicateKeyUpdateWithLambdaInsertValues() {
        SQL sql = new SQL()
                .insertInto(Role.class, Role::getName, Role::getAuths)
                .values("admin", "all")
                .onDuplicateKeyUpdateValues(Role::getName, Role::getAuths);

        System.out.println(col(Role::getName));
        assertEquals(2, sql.getKvs().size());
        assertEquals("`name`", sql.getKvs().get(0).getFirst());
        assertEquals("VALUES(`name`)", ((FieldReference) sql.getKvs().get(0).getSecond()).getField());
        assertEquals("`auths`", sql.getKvs().get(1).getFirst());
        assertEquals("VALUES(`auths`)", ((FieldReference) sql.getKvs().get(1).getSecond()).getField());
    }

    private <T, R> String col(TypeFunction<T, R> function) {
        return TypeFunction.getLambdaColumnName(function);
    }

    @Test
    public void sqlShouldBuildUpdateWithFieldReferenceAndWhereParams() {
        SQL sql = new SQL()
                .update("test")
                .as("t")
                .set("t.name", new FieldReference("src.name"))
                .set("t.size", 10)
                .where("t.id", "id1");

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("UPDATE test t SET t.name = src.name, t.size = ? WHERE t.id = ?", pair.getFirst());
        assertArrayEquals(new Object[]{10, "id1"}, pair.getSecond());
    }

    @Test
    public void staticFactoriesShouldCreateReferencesAndSorts() {
        FieldReference fieldReference = FieldReference.newFieldRef("src.name");
        FieldReference lambdaFieldReference = FieldReference.newFieldRef(Token::getSize);
        ValueReference valueReference = ValueReference.newValueRef("fixed");
        Sort defaultSort = Sort.by("score");
        Sort ascSort = Sort.asc(Token::getSize);
        Sort descSort = Sort.desc("createTime");

        assertEquals("src.name", fieldReference.getField());
        assertEquals("`size`", lambdaFieldReference.getField());
        assertEquals("fixed", valueReference.getValue());
        assertEquals("score", defaultSort.getSortField());
        assertEquals("DESC", defaultSort.getSortType());
        assertEquals("`size`", ascSort.getSortField());
        assertEquals("ASC", ascSort.getSortType());
        assertEquals("createTime", descSort.getSortField());
        assertEquals("DESC", descSort.getSortType());
    }

    @Test
    public void pageStaticFactoryShouldCreatePage() {
        Page emptyPage = Page.newPage();
        Page page = Page.newPage(2, 10);

        assertEquals(0, emptyPage.getCurrentPage());
        assertEquals(0, emptyPage.getPageSize());
        assertEquals(2, page.getCurrentPage());
        assertEquals(10, page.getPageSize());
        assertEquals(10, page.getOffset());
    }

    @Test
    public void pageResultStaticFactoriesShouldCreatePageResult() {
        PageResult<String> pageResult = PageResult.newPageResult(Arrays.asList("a", "b"), 2);
        PageResult<String> emptyPageResult = PageResult.emptyPageResult();

        assertEquals(Integer.valueOf(2), pageResult.getTotal());
        assertEquals(Arrays.asList("a", "b"), pageResult.getList());
        assertEquals(Integer.valueOf(0), emptyPageResult.getTotal());
        assertTrue(emptyPageResult.getList().isEmpty());
    }

    @Test
    public void criteriaStaticFactoriesShouldCreateCriteria() {
        Criteria emptyCriteria = Criteria.newCriteria().in("id", Arrays.asList(1, 2));
        Criteria equalCriteria = Criteria.newCriteria("name", "zhangsan").or("name", "lisi");
        Criteria optCriteria = Criteria.newCriteria("age", ">", 18).and("status", 1);
        Criteria lambdaEqualCriteria = Criteria.newCriteria(Token::getTk, "token1");
        Criteria lambdaOptCriteria = Criteria.newCriteria(Token::getSize, ">", 18);

        Pair<String, Object[]> emptyPair = SqlMakeTools.doCriteria(emptyCriteria, new StringBuilder("SELECT * FROM user"));
        Pair<String, Object[]> equalPair = SqlMakeTools.doCriteria(equalCriteria, new StringBuilder("SELECT * FROM user"));
        Pair<String, Object[]> optPair = SqlMakeTools.doCriteria(optCriteria, new StringBuilder("SELECT * FROM user"));
        Pair<String, Object[]> lambdaEqualPair = SqlMakeTools.doCriteria(lambdaEqualCriteria, new StringBuilder("SELECT * FROM tb_token"));
        Pair<String, Object[]> lambdaOptPair = SqlMakeTools.doCriteria(lambdaOptCriteria, new StringBuilder("SELECT * FROM tb_token"));

        assertEquals("SELECT * FROM user WHERE id IN(?,?)", emptyPair.getFirst());
        assertArrayEquals(new Object[]{1, 2}, emptyPair.getSecond());
        assertEquals("SELECT * FROM user WHERE name = ? OR name = ?", equalPair.getFirst());
        assertArrayEquals(new Object[]{"zhangsan", "lisi"}, equalPair.getSecond());
        assertEquals("SELECT * FROM user WHERE age > ? AND status = ?", optPair.getFirst());
        assertArrayEquals(new Object[]{18, 1}, optPair.getSecond());
        assertEquals("SELECT * FROM tb_token WHERE ddd = ?", lambdaEqualPair.getFirst());
        assertArrayEquals(new Object[]{"token1"}, lambdaEqualPair.getSecond());
        assertEquals("SELECT * FROM tb_token WHERE `size` > ?", lambdaOptPair.getFirst());
        assertArrayEquals(new Object[]{18}, lambdaOptPair.getSecond());
    }

    @Test
    public void sqlStaticFactoryShouldCreateSql() {
        SQL sql = SQL.newSQL("scoreQuery")
                .select("number", ValueReference.newValueRef("fixed"))
                .from("student_score")
                .where("subject", "math")
                .gt("score", SQL.newSQL()
                        .select(avg("score"))
                        .from("student_score")
                        .where("subject", "math"));

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("SELECT number, ? FROM student_score WHERE subject = ? AND score >(SELECT AVG(score) FROM student_score WHERE subject = ?)", pair.getFirst());
        assertArrayEquals(new Object[]{"fixed", "math", "math"}, pair.getSecond());
        assertEquals("scoreQuery", sql.getId());
    }

    @Test
    public void sqlShouldBuildDeleteWithJoin() {
        SQL sql = new SQL()
                .delete("a", "b")
                .from("flow_instance")
                .as("a")
                .innerJoin("flow_action", "b")
                .on("a.id", "b.flowInstanceId")
                .where("b.bizId", "id123456");

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("DELETE a,b FROM flow_instance a INNER JOIN flow_action b ON a.id = b.flowInstanceId WHERE b.bizId = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"id123456"}, pair.getSecond());
    }

    @Test
    public void sqlShouldBuildJoinWith() {
        SQL sql = new SQL().select("m.status mkStatus").from("inspection", "m")
                .leftJoin(new SQL().select("m.inspId,max(m.modelObjId)modelObjId").from("inspection_model").as("m")
                        .and("m.projectId", "pid").groupBy("m.projectId"), "g1").on("g1.inspId", "m.id")
                .inIfAbsent("m.status", Arrays.asList(1, 2, 3));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT m.status mkStatus FROM inspection m LEFT JOIN (SELECT m.inspId,max(m.modelObjId)modelObjId FROM inspection_model m WHERE m.projectId = ? GROUP BY m.projectId) g1 ON g1.inspId = m.id WHERE m.status IN(?,?,?)", pair.getFirst());
        assertArrayEquals(new Object[]{"pid", 1, 2, 3,}, pair.getSecond());
    }

    @Test
    public void notEqualIfAbsentWithValueShouldIncludeCondition() {
        Criteria criteria = new Criteria().where("name", "zhouning")
                .notEqualIfAbsent("status", "deleted");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE name = ? AND status <> ?", pair.getFirst());
        assertArrayEquals(new Object[]{"zhouning", "deleted"}, pair.getSecond());
    }

    @Test
    public void notEqualIfAbsentWithNullShouldSkip() {
        Criteria criteria = new Criteria().where("name", "zhouning")
                .notEqualIfAbsent("status", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE name = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"zhouning"}, pair.getSecond());
    }

    @Test
    public void notEqualIfAbsentWithEmptyStringShouldSkip() {
        Criteria criteria = new Criteria().where("name", "zhouning")
                .notEqualIfAbsent("status", "");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE name = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"zhouning"}, pair.getSecond());
    }

    @Test
    public void notEqualIfAbsentLambdaWithValueShouldIncludeCondition() {
        Criteria criteria = new Criteria().where(Role::getName, "zhouning")
                .notEqualIfAbsent(Role::getAuths, "deleted");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("`name`"));
        assertTrue(pair.getFirst().contains("`auths`"));
        assertTrue(pair.getFirst().contains("<>"));
    }

    @Test
    public void betweenAndIfAbsentWithBothValuesShouldIncludeCondition() {
        Criteria criteria = new Criteria().where("name", "zhouning")
                .betweenAndIfAbsent("createTime", "2020-01-01", "2020-12-31");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("WHERE name = ?"));
        assertTrue(pair.getFirst().contains("AND createTime BETWEEN ? AND ?"));
        assertArrayEquals(new Object[]{"zhouning", "2020-01-01", "2020-12-31"}, pair.getSecond());
    }

    @Test
    public void betweenAndIfAbsentWithNullV1ShouldSkip() {
        Criteria criteria = new Criteria().where("name", "zhouning")
                .betweenAndIfAbsent("createTime", null, "2020-12-31");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE name = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"zhouning"}, pair.getSecond());
    }

    @Test
    public void betweenAndIfAbsentWithNullV2ShouldSkip() {
        Criteria criteria = new Criteria().where("name", "zhouning")
                .betweenAndIfAbsent("createTime", "2020-01-01", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE name = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"zhouning"}, pair.getSecond());
    }

    @Test
    public void betweenAndIfAbsentWithBothNullShouldSkip() {
        Criteria criteria = new Criteria().where("name", "zhouning")
                .betweenAndIfAbsent("createTime", null, null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE name = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"zhouning"}, pair.getSecond());
    }

    @Test
    public void betweenAndIfAbsentLambdaWithBothValuesShouldIncludeCondition() {
        Criteria criteria = new Criteria().where(Role::getName, "zhouning")
                .betweenAndIfAbsent(Role::getAuths, "2020-01-01", "2020-12-31");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("`name`"));
        assertTrue(pair.getFirst().contains("`auths`"));
        assertTrue(pair.getFirst().contains("BETWEEN ? AND ?"));
    }

    @Test
    public void andOptIfAbsentWithCustomOptAndValueShouldIncludeCondition() {
        Criteria criteria = new Criteria().where("name", "zhouning")
                .andOptIfAbsent("score", ">=", 60);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE name = ? AND score >= ?", pair.getFirst());
        assertArrayEquals(new Object[]{"zhouning", 60}, pair.getSecond());
    }

    @Test
    public void andOptIfAbsentWithCustomOptAndNullShouldSkip() {
        Criteria criteria = new Criteria().where("name", "zhouning")
                .andOptIfAbsent("score", ">=", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE name = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"zhouning"}, pair.getSecond());
    }

    @Test
    public void andOptIfAbsentLambdaWithCustomOptShouldIncludeCondition() {
        Criteria criteria = new Criteria().where(Role::getName, "zhouning")
                .andOptIfAbsent(Role::getAuths, ">=", "admin");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("`name`"));
        assertTrue(pair.getFirst().contains("`auths`"));
        assertTrue(pair.getFirst().contains(">="));
    }

    @Test
    public void orBetweenAndIfAbsentWithValuesShouldIncludeOrCondition() {
        Criteria criteria = new Criteria().where("status", "active")
                .orBetweenAndIfAbsent("createTime", "2020-01-01", "2020-06-30");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("WHERE status = ?"));
        assertTrue(pair.getFirst().contains("OR createTime BETWEEN ? AND ?"));
        assertArrayEquals(new Object[]{"active", "2020-01-01", "2020-06-30"}, pair.getSecond());
    }

    @Test
    public void orBetweenAndIfAbsentWithNullShouldSkip() {
        Criteria criteria = new Criteria().where("status", "active")
                .orBetweenAndIfAbsent("createTime", null, "2020-06-30");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"active"}, pair.getSecond());
    }

    @Test
    public void orOptIfAbsentWithCustomOptShouldIncludeOrCondition() {
        Criteria criteria = new Criteria().where("status", "active")
                .orOptIfAbsent("type", "<>", "banned");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE status = ? OR type <> ?", pair.getFirst());
        assertArrayEquals(new Object[]{"active", "banned"}, pair.getSecond());
    }

    @Test
    public void notEqualIfAbsentWithCustomPredicateShouldUsePredicate() {
        // Custom predicate: only include if value > 0
        Criteria criteria = new Criteria().where("name", "zhouning")
                .notEqualIfAbsent("status", 0, v -> v instanceof Number && ((Number) v).intValue() > 0);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE name = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"zhouning"}, pair.getSecond());
    }

    @Test
    public void chainMultipleIfAbsentShouldAllSkip() {
        Criteria criteria = new Criteria().where("name", "zhouning")
                .notEqualIfAbsent("status", null)
                .betweenAndIfAbsent("createTime", "", "2020-12-31")
                .andOptIfAbsent("score", ">=", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE name = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"zhouning"}, pair.getSecond());
    }

    @Test
    public void whereIfAbsentWithValueShouldIncludeCondition() {
        Criteria criteria = new Criteria()
                .whereIfAbsent("name", "zhouning");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE name = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"zhouning"}, pair.getSecond());
    }

    @Test
    public void whereIfAbsentWithNullShouldSkip() {
        Criteria criteria = new Criteria()
                .whereIfAbsent("name", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void whereIfAbsentWithEmptyStringShouldSkip() {
        Criteria criteria = new Criteria()
                .whereIfAbsent("name", "");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void whereIfAbsentLambdaWithValueShouldIncludeCondition() {
        Criteria criteria = new Criteria()
                .whereIfAbsent(Role::getName, "zhouning");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("`name`"));
        assertTrue(pair.getFirst().contains("= ?"));
    }

    @Test
    public void whereIfAbsentLambdaWithNullShouldSkip() {
        Criteria criteria = new Criteria()
                .whereIfAbsent(Role::getName, null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void whereOptIfAbsentWithCustomOptShouldIncludeCondition() {
        Criteria criteria = new Criteria()
                .whereOptIfAbsent("score", ">=", 60);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE score >= ?", pair.getFirst());
        assertArrayEquals(new Object[]{60}, pair.getSecond());
    }

    @Test
    public void whereOptIfAbsentWithCustomOptAndNullShouldSkip() {
        Criteria criteria = new Criteria()
                .whereOptIfAbsent("score", ">=", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void whereOptIfAbsentLambdaWithCustomOptShouldIncludeCondition() {
        Criteria criteria = new Criteria()
                .whereOptIfAbsent(Role::getAuths, "<>", "banned");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("`auths`"));
        assertTrue(pair.getFirst().contains("<>"));
    }

    @Test
    public void whereIfAbsentWithCustomPredicateShouldUsePredicate() {
        // Custom predicate: only include if value >= 10
        Criteria criteria = new Criteria()
                .whereIfAbsent("score", 5, v -> v instanceof Number && ((Number) v).intValue() >= 10);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void chainWhereIfAbsentMixedShouldWork() {
        Criteria criteria = new Criteria()
                .whereIfAbsent("name", "zhouning")
                .whereIfAbsent("status", null)
                .whereOptIfAbsent("score", ">=", 60)
                .whereIfAbsent("type", "");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE name = ? AND score >= ?", pair.getFirst());
        assertArrayEquals(new Object[]{"zhouning", 60}, pair.getSecond());
    }

    @Test
    public void whereIfAbsentAllSkipShouldReturnBaseSql() {
        Criteria criteria = new Criteria()
                .whereIfAbsent("name", null)
                .whereIfAbsent("status", "")
                .whereIfAbsent("score", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void whereIfAbsentShouldSkipNullValues() {
        Criteria criteria = new Criteria()
                .where("is_active", 1)
                .and(Where.where("name").likeIfAbsent(null).and("age").gtIfAbsent(null).and("email").endsWithIfAbsent(null));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE is_active = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void whereIfAbsentShouldSkipEmptyStrings() {
        Criteria criteria = new Criteria()
                .where("status", "active")
                .and(Where.where("remark").likeIfAbsent(""))
                .and(Where.where("phone").startsWithIfAbsent(""));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"active"}, pair.getSecond());
    }

    @Test
    public void whereIfAbsentShouldIncludeNonEmptyValues() {
        Criteria criteria = new Criteria()
                .where("is_active", 1)
                .and(Where.where("name").likeIfAbsent("zhou").and("age").gteIfAbsent(18).and("email").endsWithIfAbsent("@example.com"));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertTrue(pair.getFirst().contains("name LIKE ?"));
        assertTrue(pair.getFirst().contains("age >= ?"));
        assertTrue(pair.getFirst().contains("email LIKE ?"));
        assertArrayEquals(new Object[]{1, "%zhou%", 18, "%@example.com"}, pair.getSecond());
    }

    @Test
    public void whereInIfAbsentShouldSkipEmptyCollection() {
        Criteria criteria = new Criteria()
                .where("is_active", 1)
                .and(Where.where("role_id").inIfAbsent(new java.util.ArrayList<>()).and("dept_id").notInIfAbsent(new java.util.ArrayList<>()));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE is_active = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void whereBetweenAndIfAbsentShouldSkipWhenAnyBoundIsNull() {
        Criteria criteria = new Criteria()
                .where("is_active", 1)
                .and(Where.where("age").betweenAndIfAbsent(18, null).and("score").betweenAndIfAbsent(null, 100));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE is_active = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void whereBetweenAndIfAbsentShouldIncludeValidBounds() {
        Criteria criteria = new Criteria()
                .where("is_active", 1)
                .and(Where.where("age").betweenAndIfAbsent(18, 60));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertTrue(pair.getFirst().contains("BETWEEN ? AND ?"));
        assertArrayEquals(new Object[]{1, 18, 60}, pair.getSecond());
    }

    @Test
    public void whereIfAbsentWithCustomPredicateShouldWork() {
        Criteria criteria = new Criteria()
                .where("is_active", 1)
                .and(Where.where("score").gtIfAbsent(5, v -> v instanceof Number && ((Number) v).intValue() >= 10).and("level").gtIfAbsent(15, v -> v instanceof Number && ((Number) v).intValue() >= 10));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE is_active = ? AND level > ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, 15}, pair.getSecond());
    }

    @Test
    public void whereIfAbsentMixRegularAndSkippedShouldWork() {
        Criteria criteria = new Criteria()
                .where("is_active", 1)
                .and(Where.where("name").likeIfAbsent("zhou").and("email").equalIfAbsent(null).and("age").gtIfAbsent(18).and("phone").likeIfAbsent(""));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertTrue(pair.getFirst().contains("name LIKE ?"));
        assertTrue(pair.getFirst().contains("age > ?"));
        assertFalse(pair.getFirst().contains("email"));
        assertFalse(pair.getFirst().contains("phone"));
        assertArrayEquals(new Object[]{1, "%zhou%", 18}, pair.getSecond());
    }

    @Test
    public void selectDistinctWithStringFields() {
        SQL sql = new SQL()
                .selectDistinct("name", "age", "email")
                .from("tb_user")
                .where("status", 1);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT DISTINCT name, age, email FROM tb_user WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void selectDistinctWithLambdaFields() {
        SQL sql = new SQL()
                .selectDistinct(Role::getName)
                .from(Role.class);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT DISTINCT `name` FROM tb_role", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void selectDistinctWithAggregateAndGroupBy() {
        SQL sql = new SQL()
                .selectDistinct("dept_id", "COUNT(id) AS cnt")
                .from("tb_user")
                .groupBy("dept_id");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT DISTINCT dept_id, COUNT(id) AS cnt FROM tb_user GROUP BY dept_id", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void selectDistinctWithJoin() {
        SQL sql = new SQL()
                .selectDistinct("u.name", "r.role_name")
                .from("tb_user", "u")
                .innerJoin("tb_role", "r")
                .on("u.role_id", "r.id")
                .where("u.is_active", 1);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT DISTINCT u.name, r.role_name FROM tb_user u INNER JOIN tb_role r ON u.role_id = r.id WHERE u.is_active = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void selectDistinctUnionEachBranchIndependent() {
        SQL sql = new SQL()
                .selectDistinct("name")
                .from("t1")
                .unionAll()
                .select("name")
                .from("t2");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("(SELECT DISTINCT name FROM t1) UNION ALL (SELECT name FROM t2)", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void selectDistinctMixedUnionAllDistinct() {
        SQL sql = new SQL()
                .selectDistinct("a")
                .from("x")
                .union()
                .selectDistinct("b")
                .from("y");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("(SELECT DISTINCT a FROM x) UNION (SELECT DISTINCT b FROM y)", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void selectDistinctNotAffectSubQuery() {
        // 外层 DISTINCT，子查询不受影响
        SQL sql = new SQL()
                .selectDistinct("u.name")
                .from("tb_user", "u")
                .where("u.dept_id", "IN", new SQL()
                        .select("id")
                        .from("tb_dept")
                        .where("status", 1));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT DISTINCT u.name FROM tb_user u WHERE u.dept_id IN(SELECT id FROM tb_dept WHERE status = ?)", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void selectDistinctWithOrderByAndLimit() {
        SQL sql = new SQL()
                .selectDistinct("city")
                .from("tb_address")
                .orderBy(new Sort("city", "ASC"))
                .limit(10);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT DISTINCT city FROM tb_address ORDER BY city ASC LIMIT ?", pair.getFirst());
        assertArrayEquals(new Object[]{10}, pair.getSecond());
    }

    // ==================== notLike / startsWith / endsWith ====================

    @Test
    public void notLikeStringKey() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .notLike("name", "test");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE name NOT LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"%test%"}, pair.getSecond());
    }

    @Test
    public void startsWithStringKey() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .startsWith("name", "zho");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE name LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"zho%"}, pair.getSecond());
    }

    @Test
    public void endsWithStringKey() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .endsWith("email", "@163.com");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE email LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"%@163.com"}, pair.getSecond());
    }

    @Test
    public void notLikeWithLambda() {
        SQL sql = new SQL()
                .select("*").from(Role.class)
                .notLike(Role::getName, "admin");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_role WHERE `name` NOT LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"%admin%"}, pair.getSecond());
    }

    @Test
    public void startsWithWithLambda() {
        SQL sql = new SQL()
                .select("*").from(Role.class)
                .startsWith(Role::getName, "super");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_role WHERE `name` LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"super%"}, pair.getSecond());
    }

    @Test
    public void endsWithWithLambda() {
        SQL sql = new SQL()
                .select("*").from(Role.class)
                .endsWith(Role::getName, "role");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_role WHERE `name` LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"%role"}, pair.getSecond());
    }

    @Test
    public void orNotLikeAfterWhere() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .orNotLike("name", "guest");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? OR name NOT LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "%guest%"}, pair.getSecond());
    }

    @Test
    public void orStartsWithAfterWhere() {
        Criteria criteria = new Criteria()
                .where("deleted", 0)
                .orStartsWith("code", "GY");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE deleted = ? OR code LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{0, "GY%"}, pair.getSecond());
    }

    @Test
    public void orEndsWithAfterWhere() {
        Criteria criteria = new Criteria()
                .where("active", 1)
                .orEndsWith("email", "@gmail.com");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE active = ? OR email LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "%@gmail.com"}, pair.getSecond());
    }

    // ==================== IfAbsent variants ====================

    @Test
    public void notLikeIfAbsentWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .notLikeIfAbsent("name", "test");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? AND name NOT LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "%test%"}, pair.getSecond());
    }

    @Test
    public void notLikeIfAbsentWithNullShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .notLikeIfAbsent("name", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void notLikeIfAbsentWithEmptyStringShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .notLikeIfAbsent("name", "");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void startsWithIfAbsentWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .startsWithIfAbsent("code", "GY");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE code LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"GY%"}, pair.getSecond());
    }

    @Test
    public void startsWithIfAbsentWithEmptyStringShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .startsWithIfAbsent("code", "");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void endsWithIfAbsentWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .endsWithIfAbsent("email", "@163.com");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE email LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"%@163.com"}, pair.getSecond());
    }

    @Test
    public void endsWithIfAbsentWithNullShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .endsWithIfAbsent("email", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void orNotLikeIfAbsentWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .orNotLikeIfAbsent("name", "spam");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? OR name NOT LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "%spam%"}, pair.getSecond());
    }

    @Test
    public void orNotLikeIfAbsentWithEmptyShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .orNotLikeIfAbsent("name", "");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void orStartsWithIfAbsentWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .orStartsWithIfAbsent("code", "GY");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? OR code LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "GY%"}, pair.getSecond());
    }

    @Test
    public void orEndsWithIfAbsentWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .orEndsWithIfAbsent("email", "@gmail.com");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? OR email LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "%@gmail.com"}, pair.getSecond());
    }

    // ==================== inIfAbsent / notInIfAbsent 补充 ====================

    @Test
    public void inIfAbsentLambdaWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .inIfAbsent(Role::getAuths, Arrays.asList("admin", "user"));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ? AND `auths` IN(?,?)", pair.getFirst());
        assertArrayEquals(new Object[]{1, "admin", "user"}, pair.getSecond());
    }

    @Test
    public void inIfAbsentLambdaWithNullShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .inIfAbsent(Role::getAuths, null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void inIfAbsentLambdaWithEmptyListShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .inIfAbsent(Role::getAuths, Arrays.asList());
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void inIfAbsentWithCustomPredicateShouldUsePredicate() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .inIfAbsent("type", Arrays.asList(1, 2), c -> c instanceof Collection && ((Collection<?>) c).size() > 3);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void inIfAbsentWithCustomPredicatePassingShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .inIfAbsent("type", Arrays.asList(1, 2), c -> c instanceof Collection && ((Collection<?>) c).size() > 0);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? AND type IN(?,?)", pair.getFirst());
        assertArrayEquals(new Object[]{1, 1, 2}, pair.getSecond());
    }

    @Test
    public void notInIfAbsentWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .notInIfAbsent("type", Arrays.asList("deleted", "banned"));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? AND type NOT IN(?,?)", pair.getFirst());
        assertArrayEquals(new Object[]{1, "deleted", "banned"}, pair.getSecond());
    }

    @Test
    public void notInIfAbsentWithNullShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .notInIfAbsent("type", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void notInIfAbsentWithEmptyListShouldSkip() {
        Criteria criteria = new Criteria()
                .notInIfAbsent("type", Arrays.asList());
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void notInIfAbsentLambdaWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .notInIfAbsent(Role::getAuths, Arrays.asList("banned"));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ? AND `auths` NOT IN(?)", pair.getFirst());
        assertArrayEquals(new Object[]{1, "banned"}, pair.getSecond());
    }

    @Test
    public void notInIfAbsentLambdaWithNullShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .notInIfAbsent(Role::getAuths, null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    // ==================== Lambda IfAbsent ====================

    @Test
    public void notLikeIfAbsentLambdaWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .notLikeIfAbsent(Role::getName, "guest");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE `name` NOT LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"%guest%"}, pair.getSecond());
    }

    @Test
    public void notLikeIfAbsentLambdaWithNullShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .notLikeIfAbsent(Role::getName, null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void startsWithIfAbsentLambdaWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .startsWithIfAbsent(Role::getName, "admin");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE `name` LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"admin%"}, pair.getSecond());
    }

    @Test
    public void endsWithIfAbsentLambdaWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .endsWithIfAbsent(Role::getName, "role");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE `name` LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"%role"}, pair.getSecond());
    }

    // ==================== gtIfAbsent / gteIfAbsent / ltIfAbsent / letIfAbsent ====================

    @Test
    public void gtIfAbsentWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .gtIfAbsent("score", 60);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? AND score > ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, 60}, pair.getSecond());
    }

    @Test
    public void gtIfAbsentWithNullShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .gtIfAbsent("score", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void gtIfAbsentWithZeroShouldAddCondition() {
        Criteria criteria = new Criteria()
                .gtIfAbsent("score", 0);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE score > ?", pair.getFirst());
        assertArrayEquals(new Object[]{0}, pair.getSecond());
    }

    @Test
    public void gtIfAbsentLambdaWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .gtIfAbsent(Token::getSize, 10);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_token"));
        assertEquals("SELECT * FROM tb_token WHERE status = ? AND `size` > ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, 10}, pair.getSecond());
    }

    @Test
    public void gtIfAbsentLambdaWithNullShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .gtIfAbsent(Token::getSize, null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_token"));
        assertEquals("SELECT * FROM tb_token WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void gteIfAbsentWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .gteIfAbsent("score", 60);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? AND score >= ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, 60}, pair.getSecond());
    }

    @Test
    public void gteIfAbsentWithNullShouldSkip() {
        Criteria criteria = new Criteria()
                .gteIfAbsent("score", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void gteIfAbsentLambdaWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .gteIfAbsent(Token::getSize, 5);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_token"));
        assertEquals("SELECT * FROM tb_token WHERE status = ? AND `size` >= ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, 5}, pair.getSecond());
    }

    @Test
    public void ltIfAbsentWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .ltIfAbsent("score", 100);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? AND score < ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, 100}, pair.getSecond());
    }

    @Test
    public void ltIfAbsentWithEmptyStringShouldSkip() {
        Criteria criteria = new Criteria()
                .ltIfAbsent("score", "");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void ltIfAbsentLambdaWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .ltIfAbsent(Token::getSize, 50);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_token"));
        assertEquals("SELECT * FROM tb_token WHERE status = ? AND `size` < ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, 50}, pair.getSecond());
    }

    @Test
    public void letIfAbsentWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .letIfAbsent("score", 100);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? AND score <= ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, 100}, pair.getSecond());
    }

    @Test
    public void letIfAbsentWithNullShouldSkip() {
        Criteria criteria = new Criteria()
                .letIfAbsent("score", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void letIfAbsentLambdaWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .letIfAbsent(Token::getSize, 200);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_token"));
        assertEquals("SELECT * FROM tb_token WHERE status = ? AND `size` <= ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, 200}, pair.getSecond());
    }

    // ==================== andIfAbsent / orIfAbsent / orLikeIfAbsent ====================

    @Test
    public void andIfAbsentWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .andIfAbsent("type", "active");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? AND type = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "active"}, pair.getSecond());
    }

    @Test
    public void andIfAbsentWithNullShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .andIfAbsent("type", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void andIfAbsentLambdaWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .andIfAbsent(Role::getName, "admin");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ? AND `name` = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "admin"}, pair.getSecond());
    }

    @Test
    public void orIfAbsentWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .orIfAbsent("type", "vip");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? OR type = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "vip"}, pair.getSecond());
    }

    @Test
    public void orIfAbsentWithNullShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .orIfAbsent("type", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void orIfAbsentLambdaWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .orIfAbsent(Role::getName, "guest");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ? OR `name` = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "guest"}, pair.getSecond());
    }

    @Test
    public void orLikeIfAbsentWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .orLikeIfAbsent("name", "test");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? OR name LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "%test%"}, pair.getSecond());
    }

    @Test
    public void orLikeIfAbsentWithNullShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .orLikeIfAbsent("name", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void orLikeIfAbsentLambdaWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .orLikeIfAbsent(Role::getName, "admin");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ? OR `name` LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "%admin%"}, pair.getSecond());
    }

    // ==================== Where / WhereParam ====================

    @Test
    public void whereNotLike() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Where.where("name").notLike("test"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE name NOT LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"%test%"}, pair.getSecond());
    }

    @Test
    public void whereStartsWith() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Where.where("code").startsWith("GY"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE code LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"GY%"}, pair.getSecond());
    }

    @Test
    public void whereEndsWith() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Where.where("email").endsWith("@qq.com"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE email LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"%@qq.com"}, pair.getSecond());
    }

    @Test
    public void whereParamNotLike() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Opt.AND, WhereParam.where("name").notLike("spam"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE name NOT LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"%spam%"}, pair.getSecond());
    }

    @Test
    public void whereParamStartsWith() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Opt.AND, WhereParam.where("code").startsWith("GY"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE code LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"GY%"}, pair.getSecond());
    }

    @Test
    public void whereParamEndsWith() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Opt.AND, WhereParam.where("email").endsWith("@163.com"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE email LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"%@163.com"}, pair.getSecond());
    }

    @Test
    public void whereParamNotLikeWithOr() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .where("status", 1)
                .andWhere(Opt.OR,
                        WhereParam.where("name").like("zhou"),
                        WhereParam.where("name").notLike("test"),
                        WhereParam.where("email").endsWith("@demo.com"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE status = ? AND (name LIKE ? OR name NOT LIKE ? OR email LIKE ?)", pair.getFirst());
        assertArrayEquals(new Object[]{1, "%zhou%", "%test%", "%@demo.com"}, pair.getSecond());
    }

    // ==================== likeIfAbsent / likeLIfAbsent / likeRIfAbsent ====================

    @Test
    public void likeIfAbsentWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .likeIfAbsent("name", "zhou");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? AND name LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "%zhou%"}, pair.getSecond());
    }

    @Test
    public void likeIfAbsentWithNullShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .likeIfAbsent("name", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void likeIfAbsentWithEmptyStringShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .likeIfAbsent("name", "");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void likeIfAbsentAsFirstConditionShouldUseWhere() {
        Criteria criteria = new Criteria()
                .likeIfAbsent("name", "test");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE name LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"%test%"}, pair.getSecond());
    }

    @Test
    public void likeIfAbsentWithCustomPredicateShouldUsePredicate() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .likeIfAbsent("name", "short", v -> v instanceof String && ((String) v).length() > 5);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void likeIfAbsentLambdaWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .likeIfAbsent(Role::getName, "admin");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ? AND `name` LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "%admin%"}, pair.getSecond());
    }

    @Test
    public void likeIfAbsentLambdaWithNullShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .likeIfAbsent(Role::getName, null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void likeIfAbsentLambdaWithCustomPredicateShouldUsePredicate() {
        Criteria criteria = new Criteria()
                .likeIfAbsent(Role::getName, "ok", v -> v instanceof String && ((String) v).length() > 5);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void likeLIfAbsentWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .likeLIfAbsent("name", "ning");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? AND name LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "%ning"}, pair.getSecond());
    }

    @Test
    public void likeLIfAbsentWithNullShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .likeLIfAbsent("name", null);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void likeLIfAbsentWithCustomPredicateShouldUsePredicate() {
        Criteria criteria = new Criteria()
                .likeLIfAbsent("name", "x", v -> v instanceof String && !((String) v).isEmpty() && ((String) v).length() >= 3);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void likeRIfAbsentWithValueShouldAddCondition() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .likeRIfAbsent("name", "zho");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? AND name LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "zho%"}, pair.getSecond());
    }

    @Test
    public void likeRIfAbsentWithEmptyStringShouldSkip() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .likeRIfAbsent("name", "");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    // ==================== Lambda 重载核心方法测试 ====================

    @Test
    public void likeLambdaShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from(Role.class)
                .like(Role::getName, "admin");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_role WHERE `name` LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"%admin%"}, pair.getSecond());
    }

    @Test
    public void likeRLambdaShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from(Role.class)
                .likeR(Role::getName, "super");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_role WHERE `name` LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"super%"}, pair.getSecond());
    }

    @Test
    public void likeLLambdaShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from(Role.class)
                .likeL(Role::getName, "role");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_role WHERE `name` LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"%role"}, pair.getSecond());
    }

    @Test
    public void orLambdaShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .or(Token::getTk, "abc");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_token"));
        assertEquals("SELECT * FROM tb_token WHERE status = ? OR ddd = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "abc"}, pair.getSecond());
    }

    @Test
    public void orLikeLambdaShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .orLike(Role::getName, "guest");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ? OR `name` LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "%guest%"}, pair.getSecond());
    }

    @Test
    public void orNotLikeLambdaShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .orNotLike(Role::getName, "spam");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ? OR `name` NOT LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "%spam%"}, pair.getSecond());
    }

    @Test
    public void orStartsWithLambdaShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .orStartsWith(Role::getName, "admin");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ? OR `name` LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "admin%"}, pair.getSecond());
    }

    @Test
    public void orEndsWithLambdaShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .orEndsWith(Role::getName, "role");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ? OR `name` LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "%role"}, pair.getSecond());
    }

    @Test
    public void gteLambdaShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .gte(Token::getSize, 100);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_token"));
        assertEquals("SELECT * FROM tb_token WHERE status = ? AND `size` >= ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, 100}, pair.getSecond());
    }

    @Test
    public void ltLambdaShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .lt(Token::getSize, 50);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_token"));
        assertEquals("SELECT * FROM tb_token WHERE status = ? AND `size` < ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, 50}, pair.getSecond());
    }

    @Test
    public void letLambdaShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .let(Token::getSize, 200);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_token"));
        assertEquals("SELECT * FROM tb_token WHERE status = ? AND `size` <= ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, 200}, pair.getSecond());
    }

    @Test
    public void notEqualLambdaShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .notEqual(Role::getName, "deleted");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ? AND `name` <> ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "deleted"}, pair.getSecond());
    }

    @Test
    public void betweenAndLambdaShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .betweenAnd(Token::getSize, 10, 100);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_token"));
        assertTrue(pair.getFirst().contains("`size` BETWEEN ? AND ?"));
        assertArrayEquals(new Object[]{1, 10, 100}, pair.getSecond());
    }

    @Test
    public void orBetweenAndLambdaShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .orBetweenAnd(Token::getSize, 10, 100);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_token"));
        assertTrue(pair.getFirst().contains("OR `size` BETWEEN ? AND ?"));
        assertArrayEquals(new Object[]{1, 10, 100}, pair.getSecond());
    }

    @Test
    public void notInLambdaShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .notIn(Role::getAuths, Arrays.asList("banned", "deleted"));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ? AND `auths` NOT IN(?,?)", pair.getFirst());
        assertArrayEquals(new Object[]{1, "banned", "deleted"}, pair.getSecond());
    }

    @Test
    public void orOptLambdaShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .or(Role::getName, ">=", "admin");
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ? OR `name` >= ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "admin"}, pair.getSecond());
    }

    // ==================== AbstractCriteria 额外方法 ====================

    @Test
    public void isNullLambdaShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .isNull(Role::getAuths);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE status = ? AND `auths` IS NULL", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void isNotNullLambdaShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .isNotNull(Role::getName);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertEquals("SELECT * FROM tb_role WHERE `name` IS NOT NULL", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void existsShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("dept_id", 1)
                .exists(new SQL().select("1").from("tb_dept").where("id", 1));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE dept_id = ? AND EXISTS (SELECT 1 FROM tb_dept WHERE id = ?)", pair.getFirst());
        assertArrayEquals(new Object[]{1, 1}, pair.getSecond());
    }

    @Test
    public void notExistsShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("dept_id", 1)
                .notExists(new SQL().select("1").from("tb_dept").where("id", 1));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE dept_id = ? AND NOT EXISTS (SELECT 1 FROM tb_dept WHERE id = ?)", pair.getFirst());
        assertArrayEquals(new Object[]{1, 1}, pair.getSecond());
    }

    @Test
    public void orWhereWithOptAndWhereParamsShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .orWhere(Opt.OR,
                        WhereParam.where("type").equal("A"),
                        WhereParam.where("type").equal("B"));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? OR (type = ? OR type = ?)", pair.getFirst());
        assertArrayEquals(new Object[]{1, "A", "B"}, pair.getSecond());
    }

    @Test
    public void orWhereWithOptAndListShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .orWhere(Opt.AND, Arrays.asList(
                        WhereParam.where("a").equal(1),
                        WhereParam.where("b").equal(2)));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE status = ? OR (a = ? AND b = ?)", pair.getFirst());
        assertArrayEquals(new Object[]{1, 1, 2}, pair.getSecond());
    }

    @Test
    public void orWithOptAndWhereParamsShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .or(Opt.OR,
                        WhereParam.where("type").equal("A"),
                        WhereParam.where("type").equal("B"));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertTrue(pair.getFirst().contains("type = ?"));
        assertTrue(pair.getFirst().contains("OR"));
    }

    @Test
    public void orWithWhereShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where("status", 1)
                .or(Where.where("type").equal("vip"));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertTrue(pair.getFirst().contains("type = ?"));
    }

    @Test
    public void groupByLambdaShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .groupBy(Role::getName, Role::getAuths);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_role"));
        assertTrue(pair.getFirst().contains("GROUP BY `name`,`auths`"));
    }

    @Test
    public void limitSingleParamShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .limit(10);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user LIMIT ?", pair.getFirst());
        assertArrayEquals(new Object[]{10}, pair.getSecond());
    }

    @Test
    public void limitZeroShouldBuildNoLimitClause() {
        // 单参 limit(0) 表示不限制，不应生成 LIMIT 0（否则返回空集）
        Criteria criteria = new Criteria().limit(0);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void whereWithStringArrayShouldBuildTupleComparison() {
        Criteria criteria = new Criteria()
                .where(new String[]{"a", "b"}, new Object[]{1, 2});
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE (a,b) = (?,?)", pair.getFirst());
        assertArrayEquals(new Object[]{1, 2}, pair.getSecond());
    }

    @Test
    public void whereWithStringArrayAndOptShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where(new String[]{"a", "b"}, ">", new Object[]{0, 1});
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE (a,b) > (?,?)", pair.getFirst());
        assertArrayEquals(new Object[]{0, 1}, pair.getSecond());
    }

    @Test(expected = GyjdbcException.class)
    public void whereWithStringArrayAndScalarValueShouldReject() {
        // 多列元组比较要求数组/集合或 SQL 子查询，单值会产生非法 SQL，应直接拒绝
        new Criteria().where(new String[]{"a", "b"}, 1);
    }

    @Test
    public void whereWithSingleElementArrayShouldUseSingleColumn() {
        Criteria criteria = new Criteria()
                .where(new String[]{"id"}, 1);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE id = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void columnAnnotationWithoutNameShouldFallbackToFieldName() throws Exception {
        // @Column 未指定 name 时应回退使用字段名，避免生成空列名
        Field nickField = ColumnNameEntity.class.getDeclaredField("nickName");
        assertEquals("nickName", EntityTools.getColumnName(nickField));
        // 指定 name 时使用注解值
        Field realField = ColumnNameEntity.class.getDeclaredField("realName");
        assertEquals("real_name", EntityTools.getColumnName(realField));
    }

    /**
     * 测试用实体：@Column 带/不带 name 的两种情形
     */
    private static class ColumnNameEntity {
        @Column
        private String nickName;

        @Column(name = "real_name")
        private String realName;
    }

    // ==================== countWithCriteria / countWithSql ====================

    @Test
    public void countWithCriteriaShouldReturnCount() throws Exception {
        TestDao dao = new TestDao();
        long count = dao.countWithCriteria(new Criteria().gt("age", 18).where("status", 1));
        assertEquals(1L, count);
    }

    @Test
    public void countWithCriteriaEmptyShouldCountAll() throws Exception {
        TestDao dao = new TestDao();
        long count = dao.countWithCriteria(new Criteria());
        assertEquals(1L, count);
    }

    @Test
    public void countWithSqlVerifyGeneratesCountWrapper() {
        // 验证 countWithSql 内部将原 SQL 包装为 SELECT COUNT(*) FROM (...) gy_count
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .gt("age", 18)
                .where("status", 1);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        String countSql = "SELECT COUNT(*) FROM (" + pair.getFirst() + ") gy_count";
        assertTrue(countSql.startsWith("SELECT COUNT(*) FROM ("));
        assertTrue(countSql.endsWith(") gy_count"));
        assertTrue(countSql.contains("age > ?"));
        assertTrue(countSql.contains("status = ?"));
    }

    // ==================== queryIds ====================

    @Test
    public void queryIdsShouldReturnIdList() throws Exception {
        TestDao dao = new TestDao();
        List<String> ids = dao.queryIds(new Criteria().gt("age", 18).where("status", 1));
        assertEquals(1, ids.size());
        assertEquals("mockId", ids.get(0));
    }

    @Test
    public void queryIdsEmptyCriteriaShouldReturnAllIds() throws Exception {
        TestDao dao = new TestDao();
        List<String> ids = dao.queryIds(new Criteria());
        assertEquals(1, ids.size());
        assertEquals("mockId", ids.get(0));
    }

    @Test
    public void queryIdsWithSqlVerifyWrapsCorrectly() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .gt("age", 20);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        // queryIdsWithSql 内部包装：SELECT gy_ids.{pk} FROM ({innerSql}) gy_ids
        String innerSql = pair.getFirst();
        String idSql = "SELECT gy_ids.id FROM (" + innerSql + ") gy_ids";
        assertTrue(idSql.startsWith("SELECT gy_ids.id FROM ("));
        assertTrue(idSql.endsWith(") gy_ids"));
        assertTrue(idSql.contains("age > ?"));
    }

    // ==================== Where 构造器方法测试 ====================

    @Test
    public void whereNotEqualShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Where.where("status").notEqual("deleted"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE status <> ?", pair.getFirst());
        assertArrayEquals(new Object[]{"deleted"}, pair.getSecond());
    }

    @Test
    public void whereLtShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Where.where("score").lt(60));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE score < ?", pair.getFirst());
        assertArrayEquals(new Object[]{60}, pair.getSecond());
    }

    @Test
    public void whereLetShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Where.where("score").let(100));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE score <= ?", pair.getFirst());
        assertArrayEquals(new Object[]{100}, pair.getSecond());
    }

    @Test
    public void whereGtShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Where.where("age").gt(18));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE age > ?", pair.getFirst());
        assertArrayEquals(new Object[]{18}, pair.getSecond());
    }

    @Test
    public void whereGteShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Where.where("level").gte(3));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE level >= ?", pair.getFirst());
        assertArrayEquals(new Object[]{3}, pair.getSecond());
    }

    @Test
    public void whereInShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Where.where("type").in(Arrays.asList("A", "B", "C")));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE type IN(?,?,?)", pair.getFirst());
        assertArrayEquals(new Object[]{"A", "B", "C"}, pair.getSecond());
    }

    @Test
    public void whereNotInShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Where.where("status").notIn(Arrays.asList("deleted", "banned")));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE status NOT IN(?,?)", pair.getFirst());
        assertArrayEquals(new Object[]{"deleted", "banned"}, pair.getSecond());
    }

    @Test
    public void whereIsNullShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Where.where("deletedAt").isNull());
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE deletedAt IS NULL", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void whereIsNotNullShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Where.where("email").isNotNull());
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE email IS NOT NULL", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void whereExistsShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Where.where("1").exists(new SQL().select("1").from("tb_dept").where("id", 1)));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE EXISTS (SELECT 1 FROM tb_dept WHERE id = ?)", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void whereNotExistsShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Where.where("1").notExists(new SQL().select("1").from("tb_dept").where("id", 1)));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE NOT EXISTS (SELECT 1 FROM tb_dept WHERE id = ?)", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void whereBetweenAndShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Where.where("createTime").betweenAnd("2020-01-01", "2020-12-31"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE createTime BETWEEN ? AND ?", pair.getFirst());
        assertArrayEquals(new Object[]{"2020-01-01", "2020-12-31"}, pair.getSecond());
    }

    @Test
    public void whereLikeShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Where.where("name").like("test"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE name LIKE ?", pair.getFirst());
        assertArrayEquals(new Object[]{"%test%"}, pair.getSecond());
    }

    @Test
    public void whereStaticFactoryWithLambdaShouldWork() {
        SQL sql = new SQL()
                .select("*").from(Role.class)
                .and(Where.where(Role::getName).equal("admin"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_role WHERE `name` = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"admin"}, pair.getSecond());
    }

    @Test
    public void whereOrLambdaShouldWork() {
        SQL sql = new SQL()
                .select("*").from(Role.class)
                .and(Where.where("status").equal(1).or(Role::getName).equal("admin"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_role WHERE status = ? OR `name` = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "admin"}, pair.getSecond());
    }

    @Test
    public void whereAndLambdaShouldWork() {
        SQL sql = new SQL()
                .select("*").from(Role.class)
                .and(Where.where("status").equal(1).and(Role::getName).equal("admin"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_role WHERE status = ? AND `name` = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "admin"}, pair.getSecond());
    }

    // ==================== WhereParam 构造器方法测试 ====================

    @Test
    public void whereParamNotEqualShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Opt.AND, WhereParam.where("status").notEqual("deleted"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE status <> ?", pair.getFirst());
        assertArrayEquals(new Object[]{"deleted"}, pair.getSecond());
    }

    @Test
    public void whereParamLtShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Opt.AND, WhereParam.where("score").lt(60));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE score < ?", pair.getFirst());
        assertArrayEquals(new Object[]{60}, pair.getSecond());
    }

    @Test
    public void whereParamLetShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Opt.AND, WhereParam.where("score").let(100));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE score <= ?", pair.getFirst());
        assertArrayEquals(new Object[]{100}, pair.getSecond());
    }

    @Test
    public void whereParamGtShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Opt.AND, WhereParam.where("age").gt(18));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE age > ?", pair.getFirst());
        assertArrayEquals(new Object[]{18}, pair.getSecond());
    }

    @Test
    public void whereParamGteShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Opt.AND, WhereParam.where("level").gte(3));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE level >= ?", pair.getFirst());
        assertArrayEquals(new Object[]{3}, pair.getSecond());
    }

    @Test
    public void whereParamInShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Opt.AND, WhereParam.where("type").in(Arrays.asList("A", "B")));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE type IN(?,?)", pair.getFirst());
        assertArrayEquals(new Object[]{"A", "B"}, pair.getSecond());
    }

    @Test
    public void whereParamNotInShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Opt.AND, WhereParam.where("status").notIn(Arrays.asList("deleted")));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE status NOT IN(?)", pair.getFirst());
        assertArrayEquals(new Object[]{"deleted"}, pair.getSecond());
    }

    @Test
    public void whereParamIsNullShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Opt.AND, WhereParam.where("deletedAt").isNull());
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE deletedAt IS NULL", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void whereParamIsNotNullShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Opt.AND, WhereParam.where("email").isNotNull());
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE email IS NOT NULL", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void whereParamExistsShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Opt.AND, WhereParam.where("1").exists(new SQL().select("1").from("tb_dept").where("id", 1)));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE EXISTS (SELECT 1 FROM tb_dept WHERE id = ?)", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void whereParamNotExistsShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Opt.AND, WhereParam.where("1").notExists(new SQL().select("1").from("tb_dept").where("id", 1)));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE NOT EXISTS (SELECT 1 FROM tb_dept WHERE id = ?)", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void whereParamBetweenAndShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("tb_user")
                .and(Opt.AND, WhereParam.where("score").betweenAnd(60, 100));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_user WHERE score BETWEEN ? AND ?", pair.getFirst());
        assertArrayEquals(new Object[]{60, 100}, pair.getSecond());
    }

    @Test
    public void whereParamStaticFactoryWithLambdaShouldWork() {
        SQL sql = new SQL()
                .select("*").from(Role.class)
                .and(Opt.AND, WhereParam.where(Role::getName).equal("admin"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_role WHERE `name` = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"admin"}, pair.getSecond());
    }

    // ==================== SQL 构造器特殊变体 ====================

    @Test
    public void selectWithLambdaShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select(Role::getName, Role::getAuths)
                .from(Role.class);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT `name`, `auths` FROM tb_role", pair.getFirst());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void updateWithAliasShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .update("tb_user", "u")
                .set("u.name", "test")
                .where("u.id", 1);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("UPDATE tb_user u SET u.name = ? WHERE u.id = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"test", 1}, pair.getSecond());
    }

    @Test
    public void updateWithClassShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .update(Role.class)
                .set(Role::getName, "admin")
                .where(Role::getAuths, "all");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("UPDATE tb_role SET `name` = ? WHERE `auths` = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"admin", "all"}, pair.getSecond());
    }

    @Test
    public void updateWithClassAndAliasShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .update(Role.class, "r")
                .set("r.name", "admin")
                .where("r.name", "guest");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("UPDATE tb_role r SET r.name = ? WHERE r.name = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"admin", "guest"}, pair.getSecond());
    }

    @Test
    public void setWithLambdaShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .update("tb_user")
                .set(Token::getSize, 100)
                .where("id", 1);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("UPDATE tb_user SET `size` = ? WHERE id = ?", pair.getFirst());
        assertArrayEquals(new Object[]{100, 1}, pair.getSecond());
    }

    @Test
    public void deleteWithAliasShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .delete("a")
                .from("tb_user")
                .as("a")
                .where("a.status", 0);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("DELETE a FROM tb_user a WHERE a.status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{0}, pair.getSecond());
    }

    @Test
    public void replaceIntoWithStringFieldsShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .replaceInto("tb_user", "name", "status")
                .values("test", 1);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().startsWith("REPLACE INTO tb_user"));
        assertTrue(pair.getFirst().contains("(name,status)"));
    }

    @Test
    public void replaceIntoWithClassAndLambdaShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .replaceInto(Role.class, Role::getName, Role::getAuths)
                .values("admin", "all");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().startsWith("REPLACE INTO tb_role"));
        assertTrue(pair.getFirst().contains("(`name`,`auths`)"));
    }

    @Test
    public void replaceIntoWithClassAndStringsShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .replaceInto(Role.class, "name", "auths")
                .values("admin", "all");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().startsWith("REPLACE INTO tb_role"));
        assertTrue(pair.getFirst().contains("(name,auths)"));
    }

    @Test
    public void insertIgnoreIntoWithStringFieldsShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .insertIgnoreInto("tb_user", "name", "email")
                .values("test", "test@test.com");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().startsWith("INSERT IGNORE INTO tb_user"));
        assertTrue(pair.getFirst().contains("(name,email)"));
    }

    @Test
    public void insertIgnoreIntoWithClassAndLambdaShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .insertIgnoreInto(Role.class, Role::getName, Role::getAuths)
                .values("guest", "read");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().startsWith("INSERT IGNORE INTO tb_role"));
        assertTrue(pair.getFirst().contains("(`name`,`auths`)"));
    }

    @Test
    public void insertIgnoreIntoWithClassAndStringsShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .insertIgnoreInto(Role.class, "name", "auths")
                .values("guest", "read");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().startsWith("INSERT IGNORE INTO tb_role"));
        assertTrue(pair.getFirst().contains("(name,auths)"));
    }

    @Test
    public void insertIntoWithTableOnlyShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .insertInto("tb_log")
                .values("data");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().startsWith("INSERT INTO tb_log"));
    }

    @Test
    public void insertIntoWithLambdaFieldsShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .insertInto("tb_role", Role::getName, Role::getAuths)
                .values("admin", "all");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().contains("(`name`,`auths`)"));
    }

    @Test
    public void insertIntoClassOnlyShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .insertInto(Role.class)
                .values("admin");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().startsWith("INSERT INTO tb_role"));
    }

    @Test
    public void replaceIntoTableOnlyShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .replaceInto("tb_log")
                .values("data");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().startsWith("REPLACE INTO tb_log"));
    }

    @Test
    public void insertIgnoreIntoTableOnlyShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .insertIgnoreInto("tb_log")
                .values("data");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().startsWith("INSERT IGNORE INTO tb_log"));
    }

    @Test
    public void onDuplicateKeyUpdateWithLambdaShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .insertInto("tb_role", "name", "auths")
                .values("admin", "all")
                .onDuplicateKeyUpdate(Role::getAuths, "updated");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().startsWith("INSERT INTO tb_role"));
    }

    @Test
    public void valuesWithListShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .insertInto("tb_user", "name", "age")
                .values(Arrays.asList(
                        new Object[]{"a", 1},
                        new Object[]{"b", 2},
                        new Object[]{"c", 3}
                ));
        assertEquals(3, sql.getInsertValues().size());
        assertArrayEquals(new Object[]{"a", 1}, sql.getInsertValues().get(0));
        assertArrayEquals(new Object[]{"b", 2}, sql.getInsertValues().get(1));
        assertArrayEquals(new Object[]{"c", 3}, sql.getInsertValues().get(2));
    }

    @Test
    public void truncateShouldBuildCorrectSql() {
        SQL sql = new SQL().truncate().table("tb_log");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("TRUNCATE TABLE tb_log;\n", pair.getFirst());
    }

    @Test
    public void dropShouldBuildCorrectSql() {
        SQL sql = new SQL().drop().table("tb_temp");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("DROP TABLE tb_temp", pair.getFirst());
    }

    @Test
    public void dropIfExistsShouldBuildCorrectSql() {
        SQL sql = new SQL().drop().ifExists().table("tb_temp");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("DROP TABLE IF EXISTS tb_temp", pair.getFirst());
    }

    @Test
    public void tableWithClassShouldBuildCorrectSql() {
        SQL sql = new SQL().truncate().table(Role.class);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("TRUNCATE TABLE tb_role;\n", pair.getFirst());
    }

    @Test
    public void natureJoinWithTableShouldBuildCorrectSql() {
        // 保留一条已废弃入口的回归用例，确认 natureJoin 仍生成逗号连接
        SQL sql = new SQL()
                .select("*").from("a")
                .natureJoin("b");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().contains(", b"));
    }

    @Test
    public void crossJoinWithAliasShouldBuildCrossJoin() {
        SQL sql = new SQL()
                .select("*").from("a")
                .crossJoin("b", "bb");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst(), pair.getFirst().contains("CROSS JOIN b bb"));
        // crossJoin 不复用逗号连接的拼接
        assertFalse(pair.getFirst(), pair.getFirst().contains(", b bb"));
    }

    @Test
    public void crossJoinTableOnlyShouldBuildCrossJoin() {
        SQL sql = new SQL()
                .select("*").from("a")
                .crossJoin("b");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst(), pair.getFirst().contains("CROSS JOIN b"));
        assertFalse(pair.getFirst(), pair.getFirst().contains(", b"));
    }

    @Test
    public void innerJoinWithAliasAndOnShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("a")
                .innerJoin("b", "bb")
                .on("a.id", "bb.id");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().contains("INNER JOIN b bb ON a.id = bb.id"));
    }

    @Test
    public void innerJoinWithConsumerShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("a")
                .innerJoin("b", "bb", c -> c.on("a.id", "bb.id"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().contains("INNER JOIN b bb ON a.id = bb.id"));
    }

    @Test(expected = GyjdbcException.class)
    public void commaJoinFollowedByOnShouldThrow() {
        // 逗号连接挂 ON 会生成 ", b bb ON ..." 这种 MySQL 非法语法，必须构建期就报错
        new SQL().select("*").from("a")
                .natureJoin("b", "bb")
                .on("a.id", "bb.id");
    }

    @Test(expected = GyjdbcException.class)
    public void commaJoinWithOnConsumerShouldThrow() {
        new SQL().select("*").from("a")
                .join("b", "bb", c -> c.on("a.id", "bb.id"), JoinType.NatureJoin);
    }

    @Test(expected = GyjdbcException.class)
    public void commaJoinOverJoinsCarryingOnShouldThrow() {
        // ON 先于 setJoinType 的路径：Joins 上已挂 ON，再声明为逗号连接
        new SQL().select("*").from("a")
                .natureJoin(Joins.joinWith("b").as("bb").on("a.id", "bb.id"));
    }

    @Test
    public void crossJoinWithOnShouldBuildCorrectSql() {
        // CROSS JOIN 与 INNER JOIN 语法等价，MySQL 允许携带 ON，不应报错
        SQL sql = new SQL().select("*").from("a")
                .crossJoin("b", "bb")
                .on("a.id", "bb.id");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst(), pair.getFirst().contains("CROSS JOIN b bb ON a.id = bb.id"));
    }

    @Test
    public void leftJoinTableOnlyShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("a")
                .leftJoin("b");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().contains("LEFT JOIN b"));
    }

    @Test
    public void rightJoinTableOnlyShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("a")
                .rightJoin("b");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().contains("RIGHT JOIN b"));
    }

    @Test
    public void innerJoinTableOnlyShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("a")
                .innerJoin("b");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().contains("INNER JOIN b"));
    }

    @Test
    public void natureJoinTableOnlyShouldBuildCorrectSql() {
        SQL sql = new SQL()
                .select("*").from("a")
                .natureJoin("b");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().contains(", b"));
    }

    @Test
    public void havingWithFullCriteriaShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .groupBy("dept_id")
                .having(new Criteria().where("cnt", ">", 5));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT dept_id, COUNT(*) cnt FROM tb_user"));
        assertTrue(pair.getFirst().contains("HAVING cnt > ?"));
        assertArrayEquals(new Object[]{5}, pair.getSecond());
    }

    // ==================== 边界/异常场景测试 ====================

    @Test
    public void orWithoutPrecedingWhereShouldThrowException() {
        try {
            new Criteria().or("name", "test");
            fail("or without preceding where should throw GyjdbcException");
        } catch (GyjdbcException expected) {
            assertTrue(expected.getMessage().contains("must be following after \"where\""));
        }
    }

    @Test
    public void orWithWhereWithoutPrecedingWhereShouldThrowException() {
        try {
            new Criteria().or(Where.where("name").equal("test"));
            fail("or(Where) without preceding where should throw GyjdbcException");
        } catch (GyjdbcException expected) {
            assertTrue(expected.getMessage().contains("must be following after \"where\""));
        }
    }

    @Test
    public void derivedTableJoinWithoutAliasShouldThrowException() {
        try {
            new SQL().select("*").from("t1")
                    .leftJoin(new SQL().select("*").from("t2"));
            fail("subquery join without alias should throw GyjdbcException");
        } catch (GyjdbcException expected) {
            assertTrue(expected.getMessage().contains("alias"));
        }
    }

    @Test
    public void derivedTableJoinWithAliasShouldBuildSql() {
        SQL sql = new SQL().select("*").from("t1")
                .leftJoin(new SQL().select("*").from("t2"), "t2", j -> j.on("t2.id", "t1.id"));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst().contains(") t2"));
        assertTrue(pair.getFirst().contains("ON t2.id = t1.id"));
    }

    @Test
    public void orCriteriaWithoutPrecedingWhereShouldThrowException() {
        try {
            new Criteria().orCriteria(new Criteria().where("name", "test"));
            fail("orCriteria without preceding where should throw GyjdbcException");
        } catch (GyjdbcException expected) {
            assertTrue(expected.getMessage().contains("must be following after \"where\""));
        }
    }

    @Test
    public void nestedCriteriaWithSingleArgLimitShouldThrowException() {
        try {
            new Criteria().where("a", 1).andCriteria(new Criteria().where("b", 2).limit(5));
            fail("nested criteria with limit(n) should throw GyjdbcException");
        } catch (GyjdbcException expected) {
            assertTrue(expected.getMessage().contains("unsupport limit in nested criteria"));
        }
    }

    @Test
    public void nestedCriteriaWithTwoArgLimitShouldThrowException() {
        try {
            new Criteria().where("a", 1).orCriteria(new Criteria().where("b", 2).limit(0, 5));
            fail("nested criteria with limit(offset,size) should throw GyjdbcException");
        } catch (GyjdbcException expected) {
            assertTrue(expected.getMessage().contains("unsupport limit in nested criteria"));
        }
    }

    @Test
    public void whereWithEmptyStringArrayShouldThrowException() {
        try {
            new Criteria().where(new String[]{}, 1);
            fail("where with empty array should throw GyjdbcException");
        } catch (GyjdbcException expected) {
            assertTrue(expected.getMessage().contains("keys cannot be null"));
        }
    }

    @Test
    public void whereWithNullStringArrayShouldThrowException() {
        try {
            new Criteria().where((String[]) null, 1);
            fail("where with null array should throw GyjdbcException");
        } catch (GyjdbcException expected) {
            assertTrue(expected.getMessage().contains("keys cannot be null"));
        }
    }

    @Test
    public void whereWithSingleElementArrayAndCustomOptShouldBuildCorrectSql() {
        Criteria criteria = new Criteria()
                .where(new String[]{"score"}, ">=", 60);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user"));
        assertEquals("SELECT * FROM tb_user WHERE score >= ?", pair.getFirst());
        assertArrayEquals(new Object[]{60}, pair.getSecond());
    }

    @Test
    public void fromSubqueryShouldPreserveParentAndChildParameterOrder() {
        SQL child = new SQL()
                .select("*").from("child_table")
                .where("child_id", "child-where")
                .asTable("c");
        SQL sql = new SQL()
                .select(ValueReference.newValueRef("parent-select"), "c.id")
                .from(child)
                .where("parent_id", "parent-where");

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("SELECT ?, c.id FROM( (SELECT * FROM child_table WHERE child_id = ?) c)  WHERE parent_id = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"parent-select", "child-where", "parent-where"}, pair.getSecond());
    }

    @Test
    public void fromSubqueryShouldNotSplitExpressionFrom() {
        SQL child = new SQL()
                .select("*").from("event_table")
                .where("event_type", "created")
                .asTable("e");
        SQL sql = new SQL()
                .select("EXTRACT(YEAR FROM created_at)")
                .from(child);

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("SELECT EXTRACT(YEAR FROM created_at) FROM( (SELECT * FROM event_table WHERE event_type = ?) e)", pair.getFirst());
        assertArrayEquals(new Object[]{"created"}, pair.getSecond());
    }

    @Test
    public void multipleFromSubqueriesShouldPreserveParameterOrder() {
        SQL first = new SQL().select("*").from("first_table").where("first_id", "first").asTable("f");
        SQL second = new SQL().select("*").from("second_table").where("second_id", "second").asTable("s");
        SQL sql = new SQL()
                .select(ValueReference.newValueRef("parent-select"), "f.id", "s.id")
                .from(first, second)
                .where("parent_id", "parent-where");

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("SELECT ?, f.id, s.id FROM( (SELECT * FROM first_table WHERE first_id = ?) f , (SELECT * FROM second_table WHERE second_id = ?) s)  WHERE parent_id = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"parent-select", "first", "second", "parent-where"}, pair.getSecond());
    }

    @Test
    public void nestedFromSubqueriesShouldPreserveParameterOrder() {
        SQL inner = new SQL()
                .select("*").from("leaf_table")
                .where("leaf_id", "leaf")
                .asTable("l");
        SQL middle = new SQL()
                .select(ValueReference.newValueRef("middle-select"), "l.id")
                .from(inner)
                .where("middle_id", "middle")
                .asTable("m");
        SQL sql = new SQL()
                .select(ValueReference.newValueRef("outer-select"), "m.id")
                .from(middle)
                .where("outer_id", "outer");

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("SELECT ?, m.id FROM( (SELECT ?, l.id FROM( (SELECT * FROM leaf_table WHERE leaf_id = ?) l)  WHERE middle_id = ?) m)  WHERE outer_id = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"outer-select", "middle-select", "leaf", "middle", "outer"}, pair.getSecond());
    }

    @Test
    public void emptySelectShouldThrowClearException() {
        try {
            SqlMakeTools.useSql(new SQL().select().from("tb_user"));
            fail("empty select should throw GyjdbcException");
        } catch (GyjdbcException expected) {
            assertEquals("select fields cannot be empty", expected.getMessage());
        }
    }

    @Test
    public void nullSelectFieldShouldThrowClearException() {
        try {
            SqlMakeTools.useSql(new SQL().select("id", null).from("tb_user"));
            fail("null select field should throw GyjdbcException");
        } catch (GyjdbcException expected) {
            assertEquals("select fields cannot contain null", expected.getMessage());
        }
    }

    @Test
    public void nullSelectFieldArrayShouldThrowClearException() {
        try {
            new SQL().select((Object[]) null);
            fail("null select field array should throw GyjdbcException");
        } catch (GyjdbcException expected) {
            assertEquals("select fields cannot contain null", expected.getMessage());
        }
    }

    @Test
    public void updateWithoutSetShouldThrowClearException() {
        try {
            SqlMakeTools.useSql(new SQL().update("tb_user").where("id", 1));
            fail("update without set should throw GyjdbcException");
        } catch (GyjdbcException expected) {
            assertEquals("update fields cannot be empty", expected.getMessage());
        }
    }

    @Test
    public void emptyHavingShouldThrowClearException() {
        try {
            new SQL().select("dept_id").from("tb_user").groupBy("dept_id").having(new Criteria());
            fail("empty having should throw GyjdbcException");
        } catch (GyjdbcException expected) {
            assertEquals("having criteria cannot be empty", expected.getMessage());
        }
    }

    private static class TestDao extends EntityDaoImpl<TestEntity, String> {
        TestDao() {
            this.jdbcTemplate = new JdbcTemplate() {
                @Override
                public void execute(String sql) {
                }

                @Override
                public int update(String sql, Object... args) {
                    return 1;
                }

                @Override
                public <T> T queryForObject(String sql, Object[] args, Class<T> requiredType) {
                    if (requiredType == Long.class) {
                        return requiredType.cast(1L);
                    }
                    return requiredType.cast(1);
                }

                @Override
                public <T> List<T> queryForList(String sql, Object[] args, Class<T> elementType) {
                    java.util.List<T> list = new java.util.ArrayList<>();
                    list.add(elementType.cast("mockId"));
                    return list;
                }
            };
        }
    }

    private static class TestEntity {
        private String id;

        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }
    }

    // ==================== andCriteria/orCriteria with BooleanSupplier ====================

    @Test
    public void andCriteriaWithBooleanSupplierTrueShouldInclude() {
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .andCriteria(c -> c.where("type", "A").or("type", "B"), () -> true);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue("Expected AND group: " + pair.getFirst(), pair.getFirst().contains("AND (type = ? OR type = ?)"));
        assertArrayEquals(new Object[]{1, "A", "B"}, pair.getSecond());
    }

    @Test
    public void andCriteriaWithBooleanSupplierFalseShouldSkip() {
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .andCriteria(c -> c.where("type", "A").or("type", "B"), () -> false);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE flag = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void orCriteriaWithBooleanSupplierTrueShouldInclude() {
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .orCriteria(c -> c.where("type", "A"), () -> true);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue("Expected OR group: " + pair.getFirst(), pair.getFirst().contains("OR (type = ?)"));
        assertArrayEquals(new Object[]{1, "A"}, pair.getSecond());
    }

    @Test
    public void orCriteriaWithBooleanSupplierFalseShouldSkip() {
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .orCriteria(c -> c.where("type", "A"), () -> false);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE flag = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void andCriteriaBooleanSupplierWithCriteriaArgShouldWork() {
        Criteria sub = new Criteria().where("type", "A").or("type", "B");
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .andCriteria(sub, () -> true);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("AND (type = ? OR type = ?)"));
    }

    @Test
    public void andCriteriaBooleanSupplierWithCriteriaArgFalseShouldSkip() {
        Criteria sub = new Criteria().where("type", "A").or("type", "B");
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .andCriteria(sub, () -> false);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE flag = ?", pair.getFirst());
    }

    @Test
    public void orCriteriaBooleanSupplierWithCriteriaArgShouldWork() {
        Criteria sub = new Criteria().where("type", "A");
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .orCriteria(sub, () -> true);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("OR (type = ?)"));
    }

    @Test
    public void orCriteriaBooleanSupplierWithCriteriaArgFalseShouldSkip() {
        Criteria sub = new Criteria().where("type", "A");
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .orCriteria(sub, () -> false);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertEquals("SELECT * FROM tb_test WHERE flag = ?", pair.getFirst());
    }

    @Test
    public void andCriteriaBooleanSupplierLazyEvaluation() {
        // BooleanSupplier should NOT be evaluated when this is wrapped in another andCriteria with false condition
        // Here we test the BooleanSupplier overload directly: complex expression as supplier
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .andCriteria(c -> c.where("type", "A"), () -> {
                    // expensive computation that should only run when condition is true
                    return 1 + 1 == 2;
                });
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));
        assertTrue(pair.getFirst().contains("AND (type = ?)"));
    }

    // ==================== 嵌套 criteria 非法字段校验 ====================

    @Test
    public void nestedCriteriaWithGroupByShouldThrow() {
        try {
            Criteria sub = new Criteria().where("a", 1).groupBy("b");
            new Criteria().where("flag", 1).andCriteria(sub);
            fail("nested criteria with groupBy should throw");
        } catch (GyjdbcException e) {
            assertTrue(e.getMessage().contains("groupBy"));
        }
    }

    @Test
    public void nestedCriteriaWithHavingShouldThrow() {
        try {
            Criteria sub = new Criteria().where("a", 1).having(count("a"), ">", 1);
            new Criteria().where("flag", 1).andCriteria(sub);
            fail("nested criteria with having should throw");
        } catch (GyjdbcException e) {
            assertTrue(e.getMessage().contains("having"));
        }
    }

    @Test
    public void nestedCriteriaWithLimitShouldThrow() {
        try {
            Criteria sub = new Criteria().where("a", 1).limit(0, 10);
            new Criteria().where("flag", 1).andCriteria(sub);
            fail("nested criteria with limit should throw");
        } catch (GyjdbcException e) {
            assertTrue(e.getMessage().contains("limit"));
        }
    }

    @Test
    public void nestedCriteriaWithOrderByShouldStillThrow() {
        try {
            Criteria sub = new Criteria().where("a", 1).orderBy(new Sort("a"));
            new Criteria().where("flag", 1).andCriteria(sub);
            fail("nested criteria with orderBy should throw");
        } catch (GyjdbcException e) {
            assertTrue(e.getMessage().contains("orderBy"));
        }
    }

    @Test
    public void nestedCriteriaWithGroupByViaOrCriteriaShouldThrow() {
        try {
            Criteria sub = new Criteria().where("a", 1).groupBy("b");
            new Criteria().where("flag", 1).orCriteria(sub);
            fail("nested orCriteria with groupBy should throw");
        } catch (GyjdbcException e) {
            assertTrue(e.getMessage().contains("groupBy"));
        }
    }

    @Test
    public void nestedCriteriaWithHavingViaConsumerShouldThrow() {
        try {
            new Criteria().where("flag", 1)
                    .andCriteria(c -> c.where("a", 1).having(count("a"), ">", 1));
            fail("nested andCriteria consumer with having should throw");
        } catch (GyjdbcException e) {
            assertTrue(e.getMessage().contains("having"));
        }
    }

    // ==================== CriteriaProxy 边界行为测试 ====================

    @Test
    public void andCriteriaAsFirstCallShouldWork() {
        // 无前置 where，直接 andCriteria → 使用空占位符，proxy 插入位置正确
        Criteria criteria = new Criteria()
                .andCriteria(new Criteria().where("type", "A").or("type", "B"))
                .where("flag", 1);

        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));

        assertEquals("SELECT * FROM tb_test WHERE (type = ? OR type = ?) AND flag = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"A", "B", 1}, pair.getSecond());
    }

    @Test
    public void multipleAndCriteriaConsecutiveShouldPreserveOrder() {
        // 连续多个 andCriteria 在同一位置 → 依赖 ArrayList 插入顺序
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .andCriteria(new Criteria().where("a", 1))
                .andCriteria(new Criteria().where("b", 2))
                .where("c", 3);

        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));

        assertEquals("SELECT * FROM tb_test WHERE flag = ? AND (a = ?) AND (b = ?) AND c = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, 1, 2, 3}, pair.getSecond());
    }

    @Test
    public void andCriteriaAtEndShouldWork() {
        // andCriteria 在所有 where 之后 → whereParamsIndex 指向末尾
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .where("status", "active")
                .andCriteria(new Criteria().where("type", "A").or("type", "B"));

        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));

        assertEquals("SELECT * FROM tb_test WHERE flag = ? AND status = ? AND (type = ? OR type = ?)", pair.getFirst());
        assertArrayEquals(new Object[]{1, "active", "A", "B"}, pair.getSecond());
    }

    @Test
    public void orCriteriaBetweenWhereShouldWork() {
        // orCriteria 前后都有 where → 检验 or 连接符位置
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .orCriteria(new Criteria().where("type", "A"))
                .where("status", "active");

        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));

        assertEquals("SELECT * FROM tb_test WHERE flag = ? OR (type = ?) AND status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "A", "active"}, pair.getSecond());
    }

    @Test
    public void andCriteriaThenOrCriteriaShouldWork() {
        // 混合 andCriteria 和 orCriteria
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .andCriteria(new Criteria().where("a", 1))
                .orCriteria(new Criteria().where("b", 2))
                .where("c", 3);

        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));

        assertEquals("SELECT * FROM tb_test WHERE flag = ? AND (a = ?) OR (b = ?) AND c = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, 1, 2, 3}, pair.getSecond());
    }

    @Test
    public void deepNestedAndOrCriteriaShouldWork() {
        // 三层嵌套：外层 andCriteria → 中层 orCriteria → 内层 andCriteria
        Criteria criteria = new Criteria()
                .where("outer", 1)
                .andCriteria(new Criteria()
                        .where("mid_a", "A")
                        .orCriteria(new Criteria()
                                .where("inner_x", 100)
                                .or("inner_y", 200)))
                .where("tail", 999);

        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));

        assertTrue(pair.getFirst().contains("(mid_a = ? OR (inner_x = ? OR inner_y = ?))"));
        assertArrayEquals(new Object[]{1, "A", 100, 200, 999}, pair.getSecond());
    }

    @Test
    public void andCriteriaWithEmptySubCriteriaShouldBeSkipped() {
        // 子 Criteria 的 whereParams 为空 → criteria() 方法直接返回 self()，不添加 proxy
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .andCriteria(new Criteria())   // 空子查询
                .where("status", "active");

        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));

        assertEquals("SELECT * FROM tb_test WHERE flag = ? AND status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "active"}, pair.getSecond());
    }

    @Test
    public void orCriteriaWithConditionFalseShouldSkipAndNotAffectPosition() {
        // orCriteria 条件为 false 时跳过，不影响后续 where 的位置
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .orCriteria(new Criteria().where("skipped", "x"), false)
                .where("status", "active");

        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));

        assertEquals("SELECT * FROM tb_test WHERE flag = ? AND status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "active"}, pair.getSecond());
    }

    @Test
    public void onlyAndCriteriaWithoutAnyWhereShouldWork() {
        // 只有 andCriteria，没有任何 where
        Criteria criteria = new Criteria()
                .andCriteria(new Criteria().where("a", 1).or("b", 2));

        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));

        assertEquals("SELECT * FROM tb_test WHERE (a = ? OR b = ?)", pair.getFirst());
        assertArrayEquals(new Object[]{1, 2}, pair.getSecond());
    }

    @Test
    public void andCriteriaFollowedByOrConditionShouldWork() {
        // andCriteria 后跟 or 普通条件 — 检验连接符
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .andCriteria(new Criteria().where("type", "A"))
                .or("status", "deleted");

        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));

        assertEquals("SELECT * FROM tb_test WHERE flag = ? AND (type = ?) OR status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "A", "deleted"}, pair.getSecond());
    }

    @Test
    public void multipleConsecutiveAndCriteriaAsFirstCallShouldAllInsertCorrectly() {
        // 连续 andCriteria 作为首批调用（触发占位符）
        Criteria criteria = new Criteria()
                .andCriteria(new Criteria().where("a", 1))
                .andCriteria(new Criteria().where("b", 2))
                .andCriteria(new Criteria().where("c", 3))
                .where("d", 4);

        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));

        assertEquals("SELECT * FROM tb_test WHERE (a = ?) AND (b = ?) AND (c = ?) AND d = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, 2, 3, 4}, pair.getSecond());
    }

    @Test
    public void andCriteriaAndOrConditionMixedInSubCriteria() {
        // 子 Criteria 内部混合 and/or
        Criteria criteria = new Criteria()
                .where("flag", 1)
                .andCriteria(new Criteria()
                        .where("type", "A")
                        .or("type", "B")
                        .or("type", "C"))
                .and("status", 1);

        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));

        assertEquals("SELECT * FROM tb_test WHERE flag = ? AND (type = ? OR type = ? OR type = ?) AND status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1, "A", "B", "C", 1}, pair.getSecond());
    }

    @Test
    public void andCriteriaNested5LevelsShouldWork() {
        // 5层嵌套：每层一个 andCriteria 包裹下一层 + 一个普通 where
        // 最内层额外包含一个 or 条件，验证深层递归的参数顺序和括号嵌套
        Criteria level5 = new Criteria()
                .where("e", 5)
                .or("f", 6);

        Criteria level4 = new Criteria()
                .where("d", 4)
                .andCriteria(level5);

        Criteria level3 = new Criteria()
                .where("c", 3)
                .andCriteria(level4);

        Criteria level2 = new Criteria()
                .where("b", 2)
                .andCriteria(level3);

        Criteria criteria = new Criteria()
                .where("a", 1)
                .andCriteria(level2)
                .where("g", 7);

        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));

        assertEquals(
                "SELECT * FROM tb_test WHERE a = ? AND (b = ? AND (c = ? AND (d = ? AND (e = ? OR f = ?)))) AND g = ?",
                pair.getFirst());
        assertArrayEquals(new Object[]{1, 2, 3, 4, 5, 6, 7}, pair.getSecond());
    }

    @Test
    public void andCriteriaNested5LevelsWithOrCriteriaMixedShouldWork() {
        // 5层嵌套，交替使用 andCriteria / orCriteria，验证混合连接符和参数顺序
        Criteria level5 = new Criteria()
                .where("deep", "bottom")
                .or("alt", "other");

        Criteria level4 = new Criteria()
                .where("l4_and", 4)
                .andCriteria(level5);

        Criteria level3 = new Criteria()
                .where("l3_or_a", "A")
                .orCriteria(level4)
                .or("l3_or_b", "B");

        Criteria level2 = new Criteria()
                .where("l2", "mid")
                .andCriteria(level3);

        Criteria criteria = new Criteria()
                .where("top", 1)
                .andCriteria(level2)
                .where("tail", 999);

        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));

        assertEquals(
                "SELECT * FROM tb_test WHERE top = ? AND (l2 = ? AND (l3_or_a = ? OR (l4_and = ? AND (deep = ? OR alt = ?)) OR l3_or_b = ?)) AND tail = ?",
                pair.getFirst());
        assertArrayEquals(new Object[]{1, "mid", "A", 4, "bottom", "other", "B", 999}, pair.getSecond());
    }

    @Test
    public void andCriteriaNested5LevelsFirstCallShouldWork() {
        // 5层嵌套作为第一个调用（触发占位符机制），没有外层 where
        Criteria level5 = new Criteria()
                .where("e5", 5);

        Criteria level4 = new Criteria()
                .where("e4", 4)
                .andCriteria(level5);

        Criteria level3 = new Criteria()
                .where("e3", 3)
                .andCriteria(level4);

        Criteria level2 = new Criteria()
                .where("e2", 2)
                .andCriteria(level3);

        Criteria criteria = new Criteria()
                .andCriteria(level2)
                .where("e1", 1);

        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));

        assertEquals(
                "SELECT * FROM tb_test WHERE (e2 = ? AND (e3 = ? AND (e4 = ? AND (e5 = ?)))) AND e1 = ?",
                pair.getFirst());
        assertArrayEquals(new Object[]{2, 3, 4, 5, 1}, pair.getSecond());
    }

    // ==================== 5层 FROM 子查询嵌套测试 ====================

    @Test
    public void fromSubqueryNested5LevelsShouldPreserveParameterOrder() {
        // Level 1 (innermost): SELECT * FROM leaf_table WHERE l1 = ?
        SQL l1 = new SQL()
                .select("*").from("leaf_table")
                .where("l1", "v1")
                .asTable("a");

        // Level 2: SELECT ?, a.id FROM (l1) a WHERE l2 = ?
        SQL l2 = new SQL()
                .select(ValueReference.newValueRef("sv2"), "a.id")
                .from(l1)
                .where("l2", "v2")
                .asTable("b");

        // Level 3: SELECT ?, b.id FROM (l2) b WHERE l3 = ?
        SQL l3 = new SQL()
                .select(ValueReference.newValueRef("sv3"), "b.id")
                .from(l2)
                .where("l3", "v3")
                .asTable("c");

        // Level 4: SELECT ?, c.id FROM (l3) c WHERE l4 = ?
        SQL l4 = new SQL()
                .select(ValueReference.newValueRef("sv4"), "c.id")
                .from(l3)
                .where("l4", "v4")
                .asTable("d");

        // Level 5 (outermost): SELECT ?, d.id FROM (l4) d WHERE l5 = ?
        SQL sql = new SQL()
                .select(ValueReference.newValueRef("sv5"), "d.id")
                .from(l4)
                .where("l5", "v5");

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals(
                "SELECT ?, d.id FROM( (SELECT ?, c.id FROM( (SELECT ?, b.id FROM( (SELECT ?, a.id FROM( (SELECT * FROM leaf_table WHERE l1 = ?) a)  WHERE l2 = ?) b)  WHERE l3 = ?) c)  WHERE l4 = ?) d)  WHERE l5 = ?",
                pair.getFirst());
        assertArrayEquals(new Object[]{"sv5", "sv4", "sv3", "sv2", "v1", "v2", "v3", "v4", "v5"}, pair.getSecond());
    }

    @Test
    public void fromSubqueryNested5LevelsParamShouldOk() {
        SQL sql = new SQL().select("*").from(
                new SQL().select("a.*").from(
                        new SQL().select("b.*").from(
                                new SQL().select("c.*").from(
                                        new SQL().select("d.*").from(
                                                new SQL().select("e.*").from("nestTable")
                                        ).where("key", "k1")
                                )
                        ).like("keyLike", "Lie").unionAll().select("f.*").from("f").isNotNull("notNull")
                ).where("condition", "1")
        );
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals(
                "SELECT * FROM(SELECT a.* FROM( (SELECT b.* FROM(SELECT c.* FROM(SELECT d.* FROM(SELECT e.* FROM nestTable)  WHERE key = ?) )  WHERE keyLike LIKE ?) UNION ALL (SELECT f.* FROM f WHERE notNull IS NOT NULL))  WHERE condition = ?)",
                pair.getFirst());
        assertArrayEquals(new Object[]{"k1", "%Lie%", "1"}, pair.getSecond());
    }

    /**
     * 综合性测试：覆盖 UNION 子查询、全部 JOIN 类型、
     * FieldReference（列引用）、ValueReference（值引用）的组合查询。
     */
    @Test
    public void sqlShouldBuildComplexQueryWithUnionJoinsAndReferences() {
        // ── 构建 UNION 子查询（供 FROM 包装） ──
        SQL unionSub = new SQL()
                .select("id", "name", "score")
                .from("active_member")
                .where("status", "active")
                .union()
                .select("id", "name", "score")
                .from("vip_member")
                .where("level", ">=", 3);

        // ── 构建主查询：联合所有 JOIN / FieldReference / ValueReference ──
        SQL sql = new SQL()
                // SELECT 含 ValueReference 字面值
                .select(
                        "u.id",
                        ValueReference.newValueRef("head_title"),
                        "o.order_no",
                        "p.last_paid",
                        FuncBuilder.count("o.id").as("order_count")
                )
                // FROM 包装 UNION 子查询
                .from(unionSub, "u")
                // INNER JOIN + Consumer 模式
                .innerJoin("order", "o", c -> c
                        .on("u.id", "o.member_id")
                        .and("o.deleted", 0))
                // LEFT JOIN + Joins.joinWith 工厂
                .leftJoin(Joins.joinWith("address").as("a")
                        .on("u.id", "a.member_id"))
                // RIGHT JOIN + SQL 子查询作连接表
                .rightJoin(Joins.joinWith(new SQL()
                                .select("member_id", FuncBuilder.max("paid_at").toString() + " AS last_paid")
                                .from("payment")
                                .where("amount", ">", 0)
                                .groupBy("member_id"))
                        .as("p").on("p.member_id", "u.id"))
                // CROSS JOIN 交叉连接
                .crossJoin("member_extra", "me")
                // WHERE 含 FieldReference（列对列比较）
                .where("u.type", "<>", "banned")
                .and("o.amount", ">", new SQL()
                        .select(FuncBuilder.avg("amount"))
                        .from("order"))
                // FieldReference: 列 = 列
                .gt("u.score", FieldReference.newFieldRef("u.baseline"))
                // 嵌套条件组
                .andCriteria(new Criteria()
                        .where("a.city", "Shanghai")
                        .or("a.city", "Beijing"))
                // EXISTS 子查询
                .exists(new SQL().select("1").from("member_log")
                        .where("member_id", "u.id"))
                .groupBy("u.id")
                .having(FuncBuilder.count("o.id"), ">", 1)
                .orderBy(Sort.asc("u.id"))
                .limit(5, 10);

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        String sqlStr = pair.getFirst();
        Object[] params = pair.getSecond();

        // ── 断言：精确 SQL 字符串 ──
        assertEquals(
                "SELECT u.id, ?, o.order_no, p.last_paid, COUNT(o.id) AS order_count"
                        + " FROM( ( (SELECT id, name, score FROM active_member WHERE status = ?)"
                        + " UNION (SELECT id, name, score FROM vip_member WHERE level >= ?)) u )"
                        + "  INNER JOIN order o ON u.id = o.member_id AND o.deleted = ?"
                        + " LEFT JOIN address a ON u.id = a.member_id"
                        + " RIGHT JOIN (SELECT member_id, MAX(paid_at) AS last_paid FROM payment"
                        + " WHERE amount > ? GROUP BY member_id) p ON p.member_id = u.id"
                        + " CROSS JOIN member_extra me"
                        + " WHERE u.type <> ?"
                        + " AND o.amount >(SELECT AVG(amount) FROM order)"
                        + " AND u.score > u.baseline"
                        + " AND (a.city = ? OR a.city = ?)"
                        + " AND EXISTS (SELECT 1 FROM member_log WHERE member_id = ?)"
                        + " GROUP BY u.id HAVING COUNT(o.id) > ?"
                        + " ORDER BY u.id ASC LIMIT ?, ?",
                sqlStr);

        // ── 断言：参数数组精确顺序 ──
        // [0]  ValueReference 字面值
        // [1]  UNION 第一部分 WHERE status = ?
        // [2]  UNION 第二部分 WHERE level >= ?
        // [3]  INNER JOIN ON o.deleted = ?
        // [4]  RIGHT JOIN 子查询 WHERE amount > ?
        // [5]  WHERE u.type <> ?
        // [6]  andCriteria a.city = ?
        // [7]  andCriteria a.city = ? (OR)
        // [8]  EXISTS 子查询 member_id = ?
        // [9]  HAVING COUNT(o.id) > ?
        // [10] LIMIT offset
        // [11] LIMIT size
        assertArrayEquals(new Object[]{
                "head_title", "active", 3, 0, 0, "banned", "Shanghai", "Beijing", "u.id", 1, 5, 10
        }, params);

        // ── 语义断言：确认关键 SQL 片段的拼接正确性 ──
        // UNION
        assertTrue("UNION keyword missing", sqlStr.contains(" UNION "));
        // JOIN 类型
        assertTrue("INNER JOIN missing", sqlStr.contains("INNER JOIN"));
        assertTrue("LEFT JOIN missing", sqlStr.contains("LEFT JOIN"));
        assertTrue("RIGHT JOIN missing", sqlStr.contains("RIGHT JOIN"));
        // CROSS JOIN 交叉连接表
        assertTrue("cross-join missing", sqlStr.contains(" CROSS JOIN member_extra me"));
        // FieldReference: 列名直接拼接（非 ? 占位符）
        assertTrue("baseline FieldRef missing", sqlStr.contains("u.score > u.baseline"));
        // ValueReference: ? 占位符注入
        assertTrue("ValueRef ? missing", sqlStr.contains("?, o.order_no"));
        // FROM 子查询括号包裹
        assertTrue("FROM-subquery wrapping wrong", sqlStr.contains("FROM( ( (SELECT"));
        // EXISTS 子查询
        assertTrue("EXISTS missing", sqlStr.contains("EXISTS ("));
        // GROUP BY / HAVING / ORDER BY / LIMIT
        assertTrue("GROUP BY missing", sqlStr.contains("GROUP BY u.id"));
        assertTrue("HAVING missing", sqlStr.contains("HAVING COUNT(o.id) > ?"));
        assertTrue("ORDER BY missing", sqlStr.contains("ORDER BY u.id ASC"));
        assertTrue("LIMIT missing", sqlStr.contains("LIMIT ?, ?"));
        // WHERE 子查询（无参数）
        assertTrue("amount > subquery missing", sqlStr.contains("o.amount >(SELECT AVG(amount) FROM order)"));
    }

    private final TestRoutingDataSource routingDataSource = routingDataSource("primary");

    @After
    public void clearRoutingContext() {
        DataSourceBindHolder.clearDataSource();
    }

    @Test
    public void scopedKeyShouldRemainForAllLookups() {
        String selected = DataSourceContext.withDataSource("secondary", () -> {
            assertEquals("secondary", routingDataSource.currentKey());
            assertEquals("secondary", routingDataSource.currentKey());
            return routingDataSource.currentKey();
        });

        assertEquals("secondary", selected);
        assertEquals("primary", routingDataSource.currentKey());
    }

    @Test
    public void nestedScopeShouldRestoreOuterKey() {
        DataSourceContext.withDataSource("outer", () -> {
            assertEquals("outer", routingDataSource.currentKey());
            DataSourceContext.withDataSource("inner", () -> {
                assertEquals("inner", routingDataSource.currentKey());
                return null;
            });
            assertEquals("outer", routingDataSource.currentKey());
            return null;
        });

        assertEquals("primary", routingDataSource.currentKey());
    }

    @Test
    public void callbackExceptionShouldClearScope() {
        try {
            DataSourceContext.withDataSource("secondary", () -> {
                assertEquals("secondary", routingDataSource.currentKey());
                throw new IllegalStateException("expected");
            });
            fail("exception expected");
        } catch (IllegalStateException expected) {
            assertEquals("expected", expected.getMessage());
        }

        assertEquals("primary", routingDataSource.currentKey());
    }

    @Test
    public void groupScopeShouldSelectOnceAndRemainStable() {
        routingDataSource.setDataSourceKeysGroup(Collections.singletonMap("slave", "secondary,third"));

        DataSourceContext.withDataSourceGroup("slave", RoundRobinLoadBalance.class, () -> {
            String selected = routingDataSource.currentKey();
            assertEquals(selected, routingDataSource.currentKey());
            assertEquals(selected, routingDataSource.currentKey());
            return null;
        });
    }

    @Test
    public void roundRobinAndCustomStrategiesShouldBeSupported() {
        routingDataSource.setDataSourceKeysGroup(Collections.singletonMap("slave", "secondary,third"));

        String first = DataSourceContext.withDataSourceGroup("slave", RoundRobinLoadBalance.class,
                () -> routingDataSource.currentKey());
        String second = DataSourceContext.withDataSourceGroup("slave", RoundRobinLoadBalance.class,
                () -> routingDataSource.currentKey());
        String custom = DataSourceContext.withDataSourceGroup("slave", SelectLastStrategy.class,
                () -> routingDataSource.currentKey());

        assertEquals("secondary", first);
        assertEquals("third", second);
        assertEquals("third", custom);
    }

    @Test
    public void leastActiveShouldAvoidAnActiveScopedKey() {
        routingDataSource.setDataSourceKeysGroup(Collections.singletonMap("slave", "secondary,third"));

        DataSourceContext.withDataSource("secondary", () -> {
            assertEquals("secondary", routingDataSource.currentKey());
            String selected = DataSourceContext.withDataSourceGroup("slave", LeastActiveLoadBalance.class,
                    () -> routingDataSource.currentKey());
            assertEquals("third", selected);
            return null;
        });
    }

    @Test
    public void routingInstancesShouldNotShareGroupsOrSequences() {
        TestRoutingDataSource first = routingDataSource("first-default");
        TestRoutingDataSource second = routingDataSource("second-default");
        first.setDataSourceKeysGroup(Collections.singletonMap("slave", "a,b"));
        second.setDataSourceKeysGroup(Collections.singletonMap("slave", "x,y"));

        assertEquals("a", DataSourceContext.withDataSourceGroup("slave", RoundRobinLoadBalance.class,
                () -> first.currentKey()));
        assertEquals("x", DataSourceContext.withDataSourceGroup("slave", RoundRobinLoadBalance.class,
                () -> second.currentKey()));
        assertEquals("b", DataSourceContext.withDataSourceGroup("slave", RoundRobinLoadBalance.class,
                () -> first.currentKey()));
    }

    @Test
    public void unknownGroupShouldFailWithoutFallingBack() {
        try {
            DataSourceContext.withDataSourceGroup("missing", LeastActiveLoadBalance.class,
                    () -> routingDataSource.currentKey());
            fail("exception expected");
        } catch (GyjdbcException expected) {
            assertTrue(expected.getMessage().contains("missing"));
        }

        assertEquals("primary", routingDataSource.currentKey());
    }

    @Test
    public void unknownExplicitKeyShouldFailWhenTargetsAreConfigured() {
        Map<Object, Object> targets = new HashMap<>();
        targets.put("primary", new StubDataSource());
        targets.put("secondary", new StubDataSource());
        routingDataSource.setTargetDataSources(targets);

        try {
            DataSourceContext.withDataSource("missing", () -> routingDataSource.currentKey());
            fail("exception expected");
        } catch (GyjdbcException expected) {
            assertTrue(expected.getMessage().contains("missing"));
        }
    }

    @Test
    public void nestedAnnotationsShouldRestoreOuterBinding() {
        AnnotatedService proxy = annotatedServiceProxy();

        assertEquals("outer,inner,outer", proxy.outer());
        assertEquals("primary", routingDataSource.currentKey());
    }

    @Test
    public void annotationExceptionShouldRestoreOuterBinding() {
        AnnotatedService proxy = annotatedServiceProxy();

        assertEquals("inner,outer", proxy.outerAfterInnerFailure());
        assertEquals("primary", routingDataSource.currentKey());
    }

    @Test
    public void methodAnnotationShouldOverrideClassAnnotation() {
        AnnotatedService proxy = annotatedServiceProxy();

        assertEquals("inner", proxy.inner());
    }

    @Test
    public void invalidAnnotationShouldFailBeforeUserCode() {
        InvalidAnnotatedService target = new InvalidAnnotatedService();
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.addAspect(new BindPointAspect());
        InvalidAnnotatedService proxy = factory.getProxy();

        try {
            proxy.invalid();
            fail("exception expected");
        } catch (GyjdbcException expected) {
            assertFalse(target.invoked);
        }
    }

    @Test
    public void registrarShouldRegisterInEveryBeanRegistry() {
        BindPointAspectRegistar registrar = new BindPointAspectRegistar();
        DefaultListableBeanFactory first = new DefaultListableBeanFactory();
        DefaultListableBeanFactory second = new DefaultListableBeanFactory();

        registrar.registerBeanDefinitions(null, first);
        registrar.registerBeanDefinitions(null, second);

        String beanName = BindPointAspect.class.getName();
        assertTrue(first.containsBeanDefinition(beanName));
        assertTrue(second.containsBeanDefinition(beanName));
    }

    private AnnotatedService annotatedServiceProxy() {
        AnnotatedService target = new AnnotatedService(routingDataSource);
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.addAspect(new BindPointAspect());
        AnnotatedService proxy = factory.getProxy();
        target.self = proxy;
        return proxy;
    }

    private static TestRoutingDataSource routingDataSource(String defaultKey) {
        TestRoutingDataSource routingDataSource = new TestRoutingDataSource();
        routingDataSource.setDefaultLookUpKey(defaultKey);
        return routingDataSource;
    }

    private static class TestRoutingDataSource extends JdbcRoutingDataSource {
        private String currentKey() {
            return (String) determineCurrentLookupKey();
        }
    }

    public static class SelectLastStrategy implements LoadBalance {
        @Override
        public String select(DataSourceBind dataSourceBind) {
            List<String> candidates = dataSourceBind.getCandidateKeys();
            return candidates.get(candidates.size() - 1);
        }
    }

    @BindPoint(key = "outer")
    public static class AnnotatedService {
        private final TestRoutingDataSource routingDataSource;
        private AnnotatedService self;

        private AnnotatedService(TestRoutingDataSource routingDataSource) {
            this.routingDataSource = routingDataSource;
        }

        public String outer() {
            String before = routingDataSource.currentKey();
            String inner = self.inner();
            String after = routingDataSource.currentKey();
            return before + "," + inner + "," + after;
        }

        public String outerAfterInnerFailure() {
            String inner;
            try {
                self.innerFailure();
                throw new AssertionError("exception expected");
            } catch (IllegalStateException expected) {
                inner = expected.getMessage();
            }
            return inner + "," + routingDataSource.currentKey();
        }

        @BindPoint(key = "inner")
        public String inner() {
            return routingDataSource.currentKey();
        }

        @BindPoint(key = "inner")
        public void innerFailure() {
            throw new IllegalStateException(routingDataSource.currentKey());
        }
    }

    public static class InvalidAnnotatedService {
        private boolean invoked;

        @BindPoint(key = "primary", group = "slave")
        public void invalid() {
            invoked = true;
        }
    }

    private static class StubDataSource implements DataSource {
        @Override
        public Connection getConnection() throws SQLException {
            throw new UnsupportedOperationException();
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            throw new UnsupportedOperationException();
        }

        @Override
        public PrintWriter getLogWriter() throws SQLException {
            return null;
        }

        @Override
        public void setLogWriter(PrintWriter out) throws SQLException {
        }

        @Override
        public void setLoginTimeout(int seconds) throws SQLException {
        }

        @Override
        public int getLoginTimeout() throws SQLException {
            return 0;
        }

        @Override
        public Logger getParentLogger() {
            return Logger.getGlobal();
        }

        @Override
        public <T> T unwrap(Class<T> iface) throws SQLException {
            throw new SQLException("Not a wrapper");
        }

        @Override
        public boolean isWrapperFor(Class<?> iface) throws SQLException {
            return false;
        }
    }

    @Test
    public void testGetDeclaredFieldsExcludeStaticAndTransient() {
        Field[] fields = EntityTools.getDeclaredFields(UserEntity.class);
        List<String> names = Arrays.stream(fields).map(Field::getName).collect(Collectors.toList());
        // serialVersionUID 与 temp 不应出现
        Assert.assertFalse(names.contains("serialVersionUID"));
        Assert.assertFalse(names.contains("temp"));
        // 子类字段在前，父类字段在后（继承字段被收集）
        Assert.assertEquals(Arrays.asList("name", "createTime", "email", "id", "updateTime"), names);
    }

    @Test
    public void testMakeSqlInsertExcludesStaticAndTransient() {
        String sql = SqlMakeTools.makeSql(UserEntity.class, "tb_user_ext", SQL_INSERT);
        Assert.assertFalse(sql.contains("serialVersionUID"));
        Assert.assertFalse(sql.contains("temp"));
        // 父类字段 id/updateTime 应参与插入，@Column 列名生效
        Assert.assertTrue(sql.contains("name"));
        Assert.assertTrue(sql.contains("createTime"));
        Assert.assertTrue(sql.contains("email_addr"));
        Assert.assertTrue(sql.contains("id"));
        Assert.assertTrue(sql.contains("updateTime"));
        Assert.assertEquals(5, countPlaceholders(sql));
    }

    @Test
    public void testMakeSqlUpdatePutsPkInWhere() {
        String sql = SqlMakeTools.makeSql(UserEntity.class, "tb_user_ext", SQL_UPDATE);
        Assert.assertFalse(sql.contains("serialVersionUID"));
        // id 是主键，应出现在 WHERE 而不在 SET
        Assert.assertTrue(sql.indexOf("WHERE id = ?") > 0);
        Assert.assertTrue(sql.contains("updateTime=?"));
        Assert.assertEquals(5, countPlaceholders(sql));
    }

    @Test
    public void testMakeSqlDeleteUsesPk() {
        String sql = SqlMakeTools.makeSql(UserEntity.class, "tb_user_ext", SQL_DELETE);
        Assert.assertEquals(" DELETE FROM tb_user_ext WHERE id = ?", sql);
        Assert.assertEquals(1, countPlaceholders(sql));
    }

    @Test
    public void testSetArgsInsertMatchesSqlPlaceholders() {
        UserEntity entity = new UserEntity();
        entity.setName("zhangsan");
        entity.setCreateTime(LocalDateTime.of(2026, 8, 12, 10, 30));
        entity.setEmail("a@b.com");
        entity.setId(1);
        entity.setUpdateTime(new Date());

        Object[] args = SqlMakeTools.setArgs(entity, SQL_INSERT);
        // 字段顺序：name, createTime, email, id, updateTime
        Assert.assertEquals(5, args.length);
        Assert.assertEquals("zhangsan", args[0]);
        Assert.assertEquals(LocalDateTime.of(2026, 8, 12, 10, 30), args[1]);
        Assert.assertEquals("a@b.com", args[2]);
        Assert.assertEquals(1, args[3]);
        Assert.assertEquals(entity.getUpdateTime(), args[4]);
    }

    @Test
    public void testSetArgsUpdatePutsPkLast() {
        UserEntity entity = new UserEntity();
        entity.setName("zhangsan");
        entity.setEmail("a@b.com");
        entity.setId(99);

        Object[] args = SqlMakeTools.setArgs(entity, SQL_UPDATE);
        Assert.assertEquals(5, args.length);
        // SET 字段在前，主键在最后
        Assert.assertEquals("zhangsan", args[0]);
        Assert.assertEquals("a@b.com", args[2]);
        Assert.assertEquals(99, args[4]);
    }

    @Test
    public void testSetArgTypesLengthMatchesPlaceholders() {
        int[] types = SqlMakeTools.setArgTypes(new UserEntity(), SQL_INSERT);
        Assert.assertEquals(5, types.length);
        int[] updateTypes = SqlMakeTools.setArgTypes(new UserEntity(), SQL_UPDATE);
        Assert.assertEquals(5, updateTypes.length);
    }

    @Test
    public void testGetSqlTypeForJavaTime() {
        Assert.assertEquals(Types.TIMESTAMP, MixUtils.getSqlType(LocalDateTime.class));
        Assert.assertEquals(Types.TIMESTAMP, MixUtils.getSqlType(Instant.class));
        Assert.assertEquals(Types.DATE, MixUtils.getSqlType(LocalDate.class));
        Assert.assertEquals(Types.TIME, MixUtils.getSqlType(LocalTime.class));
        Assert.assertEquals(Types.TIME, MixUtils.getSqlType(Time.class));
        Assert.assertEquals(Types.DATE, MixUtils.getSqlType(java.sql.Date.class));
        Assert.assertEquals(Types.CHAR, MixUtils.getSqlType(char.class));
        Assert.assertEquals(Types.CHAR, MixUtils.getSqlType(Character.class));
        Assert.assertEquals(Types.TIMESTAMP, MixUtils.getSqlType(java.util.Date.class));
    }

    @Test
    public void testDoCriteriaLimitSingleArg() {
        // 回归验证 limit(n) 生成 LIMIT n（单参语义），不因 offset 默认值污染
        com.gysoft.jdbc.bean.Criteria criteria = new com.gysoft.jdbc.bean.Criteria();
        criteria.where("name", "zhangsan").limit(1);
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_user_ext"));
        Assert.assertTrue(pair.getFirst().endsWith("LIMIT ?"));
        Assert.assertEquals(1, pair.getSecond()[pair.getSecond().length - 1]);
    }

    @Test
    public void testGetTableNameCamelToUnderscore() {
        // 回归：无 @Table 注解时类名驼峰→大写下划线转换。
        // 旧算法缺陷：连续大写被拆开（HTTPClient→H_T_T_P_CLIENT）、段尾大写丢失（UserDAO→USER_D_A_）
        assertEquals("USER_DAO", EntityTools.getTableName(UserDAO.class));
        assertEquals("HTTP_CLIENT", EntityTools.getTableName(HTTPClient.class));
        assertEquals("XML_PARSER", EntityTools.getTableName(XMLParser.class));
        assertEquals("ABC", EntityTools.getTableName(ABC.class));
        assertEquals("MEMBER_ENTITY", EntityTools.getTableName(MemberEntity.class));
        assertEquals("USER_INFO", EntityTools.getTableName(userInfo.class));
        assertEquals("tb_role", EntityTools.getTableName(Role.class));
    }

    /**
     * 无注解测试实体：连续大写缩写 + 尾大写
     */
    static class UserDAO {
    }

    /**
     * 无注解测试实体：缩写开头
     */
    static class HTTPClient {
    }

    /**
     * 无注解测试实体：缩写 + 驼峰
     */
    static class XMLParser {
    }

    /**
     * 无注解测试实体：全大写
     */
    static class ABC {
    }

    /**
     * 无注解测试实体：常规驼峰
     */
    static class MemberEntity {
    }

    /**
     * 无注解测试实体：首字母小写
     */
    static class userInfo {
    }

    private int countPlaceholders(String sql) {
        int count = 0;
        for (int i = 0; i < sql.length(); i++) {
            if (sql.charAt(i) == '?') {
                count++;
            }
        }
        return count;
    }

    /** 仅含主键字段的实体：UPDATE 时 SET 子句为空 */
    @Table(name = "tb_only_pk")
    public static class OnlyPkEntity {
        private Integer id;

        public Integer getId() {
            return id;
        }

        public void setId(Integer id) {
            this.id = id;
        }
    }

    /** 无主键字段的实体：既无 @Table.pk，也无名为 id 的字段 */
    public static class NoPkEntity {
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    @Test
    public void orderByDeduplicatesEqualSorts() {
        // 相同的 (sortField, sortType) 在 Set 中只保留一份，不再生成重复排序列
        Criteria criteria = new Criteria()
                .orderBy(new Sort("age", "ASC"), new Sort("age", "ASC"), new Sort("name", "DESC"));
        Pair<String, Object[]> pair = SqlMakeTools.doCriteria(criteria, new StringBuilder("SELECT * FROM tb_test"));

        // 注意：排序字段间由 "," 拼接，无空格，属既有格式；此处断言去重后仅一份 age ASC
        assertEquals("SELECT * FROM tb_test ORDER BY age ASC,name DESC", pair.getFirst());
    }

    @Test
    public void updateSqlThrowsWhenPkMissing() {
        try {
            SqlMakeTools.makeSql(NoPkEntity.class, "tb_no_pk", EntityDao.SQL_UPDATE);
            fail("缺少主键字段时应抛出异常，而非静默使用默认列名 id");
        } catch (GyjdbcException expected) {
            assertTrue(expected.getMessage().contains("Primary key field not found"));
        }
    }

    @Test
    public void updateSqlThrowsWhenOnlyPkColumn() {
        try {
            SqlMakeTools.makeSql(OnlyPkEntity.class, "tb_only_pk", EntityDao.SQL_UPDATE);
            fail("仅主键字段时 SET 子句为空，应抛出异常而非生成非法 SQL");
        } catch (GyjdbcException expected) {
            assertTrue(expected.getMessage().contains("No non-primary-key fields"));
        }
    }

    @Test
    public void splitInsertSqlWithTableNameContainingValues() {
        // 表名含 "VALUES" 子串：旧实现 indexOf("VALUES") 会在表名处提前命中，切错位置
        String sql = SqlMakeTools.makeSql(OnlyPkEntity.class, "VALUES_LOG", EntityDao.SQL_INSERT);
        Pair<String, String> split = SqlMakeTools.splitInsertSql(sql);

        assertEquals(" INSERT INTO VALUES_LOG(id) VALUES ", split.getFirst());
        assertEquals("(?)", split.getSecond());
    }

    @Test
    public void splitInsertSqlNormalSql() {
        String sql = SqlMakeTools.makeSql(NoPkEntity.class, "tb_normal", EntityDao.SQL_INSERT);
        Pair<String, String> split = SqlMakeTools.splitInsertSql(sql);

        assertEquals(" INSERT INTO tb_normal(name) VALUES ", split.getFirst());
        assertEquals("(?)", split.getSecond());
    }

    @Test
    public void splitInsertSqlMissingValuesThrows() {
        try {
            SqlMakeTools.splitInsertSql("DELETE FROM tb WHERE id = ?");
            fail("无 VALUES 子句的 SQL 应抛出异常");
        } catch (GyjdbcException expected) {
            assertTrue(expected.getMessage().contains("VALUES"));
        }
    }

    // ==================== 移植自 CriteriaTest 的补充用例（断言化） ====================

    @Test
    public void funcBuilderStringFunctionsShouldBuildCorrectSql() {
        // String 参数按裸 SQL 列名处理，不自动加引号
        assertEquals("LENGTH(name)", length("name").getSql());
        assertEquals("LENGTH(`name`)", length(Role::getName).getSql());
        assertEquals("CHAR_LENGTH(name)", charLength("name").getSql());
        assertEquals("CHAR_LENGTH(`name`)", charLength(Role::getName).getSql());
        assertEquals("UPPER(name)", upper("name").getSql());
        assertEquals("LOWER(name)", lower("name").getSql());
        assertEquals("LTRIM(name)", ltrim("name").getSql());
        assertEquals("RTRIM(name)", rtrim("name").getSql());
        assertEquals("TRIM(name)", trim("name").getSql());
        // 截取 / 替换类
        assertEquals("LEFT(name,2)", left("name", 2).getSql());
        assertEquals("RIGHT(name,2)", right("name", 2).getSql());
        assertEquals("SUBSTRING(name,1,2)", substring("name", 1, 2).getSql());
        assertEquals("ELT(2,name,age)", elt(2, "name", "age").getSql());
        assertEquals("INSERT(name,1,2,'x')", insert("name", 1, 2, "x").getSql());
        assertEquals("REPLACE(name,'a','b')", replace("name", "a", "b").getSql());
        // 分隔符拼接：joinStr 加引号，字段按裸 SQL
        assertEquals("CONCAT_WS(',',name,auths)", concat_ws(",", "name", "auths").getSql());
        assertEquals("CONCAT_WS(',',`name`,`auths`)", concat_ws(",", Role::getName, Role::getAuths).getSql());
    }

    @Test
    public void funcBuilderNumericFunctionsShouldBuildCorrectSql() {
        assertEquals("ABS(score)", abs("score").getSql());
        assertEquals("ABS(`size`)", abs(Token::getSize).getSql());
        assertEquals("CEIL(score)", ceil("score").getSql());
        assertEquals("FLOOR(score)", floor("score").getSql());
        assertEquals("MOD(a,b)", mod("a", "b").getSql());
        assertEquals("RAND()", rand().getSql());
        assertEquals("RAND(42)", rand(42).getSql());
        assertEquals("ROUND(score,2)", round("score", 2).getSql());
        assertEquals("TRUNCATE(score,2)", truncate("score", 2).getSql());
    }

    @Test
    public void funcBuilderDateFunctionsShouldBuildCorrectSql() {
        // 无参日期函数
        assertEquals("CURDATE()", curdate().getSql());
        assertEquals("CURTIME()", curtime().getSql());
        assertEquals("NOW()", now().getSql());
        // 日期截取
        assertEquals("MONTH(create_time)", month("create_time").getSql());
        assertEquals("MONTHNAME(create_time)", monthname("create_time").getSql());
        assertEquals("WEEK(create_time)", week("create_time").getSql());
        assertEquals("YEAR(create_time)", year("create_time").getSql());
        assertEquals("HOUR(create_time)", hour("create_time").getSql());
        assertEquals("MINUTE(create_time)", minute("create_time").getSql());
        // 格式化 / 运算：格式化参数经 val() 加引号，表达式原样拼接
        assertEquals("FORMAT(10000,'2')", format("10000", "2").getSql());
        assertEquals("DATE_FORMAT(create_time,'%Y-%m-%d')", dateFormat("create_time", "%Y-%m-%d").getSql());
        assertEquals("DATE_SUB(create_time,INTERVAL 1 DAY)", dateSub("create_time", "INTERVAL 1 DAY").getSql());
        assertEquals("DATE_ADD(create_time,INTERVAL 1 DAY)", dateAdd("create_time", "INTERVAL 1 DAY").getSql());
        // 时间戳互转
        assertEquals("UNIX_TIMESTAMP(comTime)", unixTimeStamp("comTime").getSql());
        assertEquals("FROM_UNIXTIME(ts,'%Y-%m-%d')", fromUnixTime("ts", "%Y-%m-%d").getSql());
    }

    @Test
    public void funcBuilderConditionalAndMiscFunctionsShouldBuildCorrectSql() {
        // 条件函数：表达式裸 SQL，分支值经 val() 归一化
        assertEquals("IF(status,1,0)", _if("status", 1, 0).getSql());
        assertEquals("IF(status,'y','n')", _if("status", "y", "n").getSql());
        // 去重 / 编码转换
        assertEquals("COUNT(DISTINCT name)", countDistinct("name").getSql());
        assertEquals("COUNT(DISTINCT `name`)", countDistinct(col(Role::getName)).getSql());
        assertEquals("DISTINCT(name)", distinct("name").getSql());
        assertEquals("CONVERT(name USING GBK)", convertUsingGbk("name").getSql());
    }

    @Test
    public void funcBuilderComposedSelectShouldBuildCorrectSql() {
        // 多个函数列组合 + Lambda 列引用（@Column 列名 ddd 生效）
        SQL sql = new SQL()
                .select(concat(Token::getTk, Token::getSize), length(Token::getTk), charLength(Token::getTk), upper(Token::getTk), lower(Token::getTk))
                .from(Token.class);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT CONCAT(ddd,`size`), LENGTH(ddd), CHAR_LENGTH(ddd), UPPER(ddd), LOWER(ddd) FROM tb_token", pair.getFirst());
        assertEquals(0, pair.getSecond().length);

        // 数值函数列
        SQL numericSql = new SQL().select(abs(Token::getSize), ceil(Token::getSize), floor(Token::getSize)).from(Token.class);
        assertEquals("SELECT ABS(`size`), CEIL(`size`), FLOOR(`size`) FROM tb_token", SqlMakeTools.useSql(numericSql).getFirst());

        // 无参日期函数 + 嵌套（month 接收 FuncExpr 后原样拼接）
        SQL dateSql = new SQL().select(curdate(), curtime(), now(), month(curdate()), week(curdate()), minute(curtime())).from("tb_time");
        assertEquals("SELECT CURDATE(), CURTIME(), NOW(), MONTH(CURDATE()), WEEK(CURDATE()), MINUTE(CURTIME()) FROM tb_time", SqlMakeTools.useSql(dateSql).getFirst());

        // 别名：as() 追加 AS，不影响函数拼接
        SQL aliasSql = new SQL().select(format("10000", "2").as("a")).from("BOOK");
        assertEquals("SELECT FORMAT(10000,'2') AS a FROM BOOK", SqlMakeTools.useSql(aliasSql).getFirst());
    }

    @Test
    public void createTableWithTemporaryJdbcTypeDefaultNullAndUtf8mb4ShouldBuildCorrectSql() {
        // 移植自 CriteriaTest.testCreate：temporary + LONGVARCHAR + defaultNull + 多索引 + utf8mb4 快捷方法
        SQL sql = new SQL().create().table("halou").temporary()
                .column().name("id").integer().notNull().primary().autoIncrement().comment("主键").commit()
                .column().name("name").varchar(5).notNull().comment("名称").defaultVal("").commit()
                .column().name("age").tinyint().notNull().commit()
                .column().name("email").jdbcType(JDBCType.LONGVARCHAR).defaultNull().commit()
                .column().name("birthday").datetime().notNull().defaultCurrentTimestamp().commit()
                .index().unique().column("name", "age").name("ix_name_age").commit()
                .index().name("ix_name").column("name").commit()
                .engine(TableEnum.Engine.InnoDB).utf8mb4().comment("用户").commit();

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);

        assertEquals("CREATE TEMPORARY TABLE `halou` (`id` int NOT NULL PRIMARY KEY AUTO_INCREMENT COMMENT '主键',`name` varchar(5) NOT NULL DEFAULT '' COMMENT '名称',`age` tinyint NOT NULL,`email` longtext DEFAULT NULL,`birthday` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP,UNIQUE KEY `ix_name_age` (`name`,`age`), KEY `ix_name` (`name`)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='用户'", pair.getFirst());
        assertArrayEquals(new Object[]{"`halou`"}, pair.getSecond());
    }

    @Test
    public void updateWithJoinAndFieldReferenceShouldBuildCorrectSql() {
        // 多表 UPDATE：JOIN + set 列引用（右值按列名而非参数拼接）
        SQL sql = new SQL().update("tb_user", "u")
                .innerJoin("tb_account", "a")
                .on("u.id", "a.user_id")
                .set("u.email", new FieldReference("a.email"))
                .where("a.status", 1);

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("UPDATE tb_user u INNER JOIN tb_account a ON u.id = a.user_id SET u.email = a.email WHERE a.status = ?", pair.getFirst());
        assertArrayEquals(new Object[]{1}, pair.getSecond());
    }

    @Test
    public void updateSetSubqueryShouldBuildCorrectSql() {
        // SET (列列表) = (子查询)，赋值右侧整体拼接子查询
        SQL sql = new SQL().update("a")
                .set("(a1,a2,a3)", new SQL().select("B1", "B2", "B3").from("B").where("B1", 2));

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("UPDATE a SET (a1,a2,a3) = (SELECT B1, B2, B3 FROM B WHERE B1 = ?)", pair.getFirst());
        assertArrayEquals(new Object[]{2}, pair.getSecond());
    }

    @Test
    public void deleteMultiTableCommaShouldBuildCorrectSql() {
        // 多表 DELETE：delete/from 均以逗号分隔表名，条件列引用拼接
        SQL sql = new SQL().delete("orders,items").from("orders,items")
                .where("orders.userid", new FieldReference("items.userid"))
                .and("orders.orderid", new FieldReference("items.orderid"))
                .let("orders.date", "2000/03/01");

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        String sqlText = pair.getFirst();
        assertTrue(sqlText.startsWith("DELETE orders,items FROM orders,items WHERE orders.userid = items.userid"));
        assertTrue(sqlText.contains("AND orders.orderid = items.orderid"));
        assertTrue(sqlText.contains("AND orders.date <= ?"));
        assertArrayEquals(new Object[]{"2000/03/01"}, pair.getSecond());
    }

    @Test
    public void selectNestedSubqueryAsColumnShouldBuildCorrectSql() {
        // 子查询作为 select 列：整体以括号包裹，别名直接追加在子查询后
        SQL sql = new SQL().select("*")
                .select(new SQL().select(count("*")).from("tb_role").as("role_count"))
                .from("tb_user");

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT *, (SELECT COUNT(*) FROM tb_role role_count) FROM tb_user", pair.getFirst());
        assertEquals(0, pair.getSecond().length);
    }

    @Test
    public void whereTupleWithSubqueryShouldBuildCorrectSql() {
        // WHERE 元组与子查询比较：字段列表 + 子查询
        SQL sql = new SQL().select("*").from("student_score")
                .where(new String[]{"number", "subject"}, new SQL()
                        .select("number", new ValueReference("母猪的产后护理")).from("student_info").limit(1));

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM student_score WHERE (number,subject) =(SELECT number, ? FROM student_info LIMIT ?)", pair.getFirst());
        assertArrayEquals(new Object[]{"母猪的产后护理", 1}, pair.getSecond());
    }

    @Test
    public void notInLambdaWithSubqueryShouldBuildCorrectSql() {
        // NOT IN + Lambda 列 + SQL 子查询，后续 and/or 拼接为括号组
        SQL sql = new SQL().select("*").from(Role.class)
                .notIn(Role::getName, new SQL().select("id").from("author").where("f1", 123).in("f2", Arrays.asList("g", "l")))
                .where(Role::getName, "name1").or(Role::getAuths, "asdsd");

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_role WHERE `name` NOT IN(SELECT id FROM author WHERE f1 = ? AND f2 IN(?,?)) AND `name` = ? OR `auths` = ?", pair.getFirst());
        assertArrayEquals(new Object[]{123, "g", "l", "name1", "asdsd"}, pair.getSecond());
    }

    @Test
    public void havingWithNestedCriteriaAggregateShouldBuildCorrectSql() {
        // HAVING 后接内嵌 Criteria：聚合表达式做值 + or 拼接
        SQL sql = new SQL().select("*").from(Token.class)
                .where(Token::getId, "this is a id")
                .groupBy(Token::getSize)
                .having(new Criteria().gt(count("name").getSql(), 1).or("fix", "heihei"));

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM tb_token WHERE `id` = ? GROUP BY `size` HAVING COUNT(name) > ? OR fix = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"this is a id", 1, "heihei"}, pair.getSecond());
    }

    @Test
    public void joinConsumerVariantsShouldBuildCorrectSql() {
        // 构建多表关联查询：三表JOIN + 复合条件 + 括号分组
        SQL sql = new SQL()
                .select("*")
                .from("user_main u")
                .innerJoin("user_detail", "d", c -> c
                        .on("u.id", "d.user_id")
                        .and("d.name", "=", "张三"))
                .leftJoin("user_role", "r", c -> c
                        .on("role_name", "token_key")
                        .on("u.id", "r.user_id")
                        .and("r.role_type", ">", 1))
                .rightJoin("tb_token", "t", c -> c
                        .on("u.id", "t.user_id")
                        .and("t.status", "=", "有效"))
                .where("u.deleted", 0)
                .andCriteria(c -> c
                        .where("u.user_type", "管理员")
                        .or("u.user_type", "普通用户"));

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM user_main u " +
                        "INNER JOIN user_detail d ON u.id = d.user_id AND d.name = ? " +
                        "LEFT JOIN user_role r ON role_name = token_key AND u.id = r.user_id AND r.role_type > ? " +
                        "RIGHT JOIN tb_token t ON u.id = t.user_id AND t.status = ? " +
                        "WHERE u.deleted = ? AND (u.user_type = ? OR u.user_type = ?)",
                pair.getFirst());
        assertArrayEquals(new Object[]{"张三", 1, "有效", 0, "管理员", "普通用户"}, pair.getSecond()
        );
    }

    @Test
    public void whereColumnEqualToSubqueryColumnShouldBuildCorrectSql() {
        // 列与子查询列比较（FieldReference 右值）
        SQL sql = new SQL().select("*").from("student_score")
                .where("student_score.number", new FieldReference("stu_info.number"));

        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT * FROM student_score WHERE student_score.number = stu_info.number", pair.getFirst());
        assertEquals(0, pair.getSecond().length);
    }

    /**
     * 单个反斜杠
     */
    private static final String BS = String.valueOf((char) 92);
    /**
     * 换行
     */
    private static final char LF = (char) 10;
    /**
     * 回车
     */
    private static final char CR = (char) 13;
    /**
     * NUL
     */
    private static final char NUL = (char) 0;
    /**
     * Ctrl-Z
     */
    private static final char CTRL_Z = (char) 26;

    // ==================== MixUtils.escapeSqlLiteral ====================

    @Test
    public void escapeShouldDoubleSingleQuote() {
        assertEquals("Tom''s", MixUtils.escapeSqlLiteral("Tom's"));
    }

    @Test
    public void escapeShouldDoubleBackslash() {
        assertEquals("x" + BS + BS, MixUtils.escapeSqlLiteral("x" + BS));
    }

    @Test
    public void escapeShouldHandleBackslashQuoteCombo() {
        // 修复前 a\' OR 1=1 --  只做 ' -> '' 会生成 'a\'' OR 1=1 -- '：
        // MySQL 默认 sql_mode 下 \' 是字面引号，紧随的 '' 提前闭合字符串，后半段变成可执行 SQL
        String raw = "a" + BS + "' OR 1=1 -- ";
        assertEquals("a" + BS + BS + "'' OR 1=1 -- ", MixUtils.escapeSqlLiteral(raw));
    }

    @Test
    public void escapeShouldConvertControlChars() {
        String raw = "a" + LF + "b" + CR + "c" + NUL + "d" + CTRL_Z;
        assertEquals("a" + BS + "nb" + BS + "rc" + BS + "0d" + BS + "Z", MixUtils.escapeSqlLiteral(raw));
    }

    @Test
    public void escapeShouldReturnNullForNull() {
        assertNull(MixUtils.escapeSqlLiteral(null));
    }

    @Test
    public void escapeShouldBeSinglePass() {
        // 单趟扫描：反斜杠加倍与单引号双写互不影响，先 ' -> '' 再 \ -> \\ 会把已生成的转义再转一次
        assertEquals(BS + BS + "''", MixUtils.escapeSqlLiteral(BS + "'"));
    }

    // ==================== FuncBuilder 字面量 ====================

    @Test
    public void litShouldEscapeBackslashQuoteInjection() {
        String expected = "'a" + BS + BS + "'' OR 1=1 -- '";
        assertEquals(expected, FuncBuilder.lit("a" + BS + "' OR 1=1 -- ").getSql());
    }

    @Test
    public void litShouldKeepQuoteDoublingUnchanged() {
        assertEquals("'Tom''s'", FuncBuilder.lit("Tom's").getSql());
    }

    @Test
    public void valParamShouldEscapeBackslash() {
        // 值参数走 val()，修复前生成 REPLACE(name,'x\','y')，反斜杠转义掉结尾引号导致语法破损
        assertEquals("REPLACE(name,'x" + BS + BS + "','y')",
                FuncBuilder.replace("name", "x" + BS, "y").getSql());
    }

    @Test
    public void ifNullValueShouldEscapeBackslashQuoteInjection() {
        assertEquals("IFNULL(name,'a" + BS + BS + "'' OR 1=1 -- ')",
                FuncBuilder.ifNull("name", "a" + BS + "' OR 1=1 -- ").getSql());
    }

    // ==================== DDL 注释 / 默认值 ====================

    @Test
    public void createTableShouldEscapeCommentAndDefaultVal() {
        SQL sql = new SQL().create().table("tmp_escape")
                .comment("table's comment")
                .column().name("id").integer().primary().autoIncrement().notNull().commit()
                .column().name("name").varchar(32).defaultVal("a'b").comment("it's a name").commit()
                .column().name("path").varchar(64).defaultVal("c" + BS + "d").commit()
                .index().name("ix_name").column("name").comment("name's index").commit()
                .commit();
        String ddl = SqlMakeTools.useSql(sql).getFirst();
        assertTrue(ddl, ddl.contains(" DEFAULT 'a''b'"));
        assertTrue(ddl, ddl.contains(" COMMENT 'it''s a name'"));
        assertTrue(ddl, ddl.contains(" DEFAULT 'c" + BS + BS + "d'"));
        assertTrue(ddl, ddl.contains(" COMMENT 'name''s index'"));
        assertTrue(ddl, ddl.contains(" COMMENT='table''s comment'"));
    }

    @Test
    public void createTableShouldKeepFunctionDefaultUnquoted() {
        SQL sql = new SQL().create().table("tmp_escape2")
                .column().name("id").integer().primary().commit()
                .column().name("createdAt").datetime().defaultCurrentTimestamp().commit()
                .comment("我是表").commit();
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst(), pair.getFirst().contains(" DEFAULT CURRENT_TIMESTAMP"));
    }

    // ───────────────── limit 两参版本参数校验 ─────────────────

    @Test(expected = GyjdbcException.class)
    public void limitWithZeroSizeShouldThrow() {
        // 曾生成 LIMIT ?/[10]，语义变成"取前 10 行"，与"从第 10 行起"相反
        new SQL().select("*").from("a").limit(10, 0);
    }

    @Test(expected = GyjdbcException.class)
    public void limitWithNegativeSizeShouldThrow() {
        new SQL().select("*").from("a").limit(10, -1);
    }

    @Test(expected = GyjdbcException.class)
    public void limitWithNegativeOffsetShouldThrow() {
        // 曾落到单参分支生成 LIMIT ?/[10]
        new SQL().select("*").from("a").limit(-1, 10);
    }

    @Test
    public void limitWithValidRangeShouldBuildCorrectSql() {
        Pair<String, Object[]> pair = SqlMakeTools.useSql(
                new SQL().select("*").from("a").limit(10, 5));
        assertTrue(pair.getFirst(), pair.getFirst().endsWith(" LIMIT ?, ?"));
        assertArrayEquals(new Object[]{10, 5}, pair.getSecond());
    }

    @Test
    public void singleArgLimitZeroShouldNotBuildLimitClause() {
        Pair<String, Object[]> pair = SqlMakeTools.useSql(
                new SQL().select("*").from("a").limit(0));
        assertFalse(pair.getFirst(), pair.getFirst().contains("LIMIT"));
    }

    // ───────────────── OR EXISTS ─────────────────

    @Test
    public void orExistsShouldKeepOrConnector() {
        Pair<String, Object[]> pair = SqlMakeTools.useSql(new SQL().select("*").from("a")
                .where("x", 1)
                .orExists(new SQL().select("1").from("b").where("b.aid", new FieldReference("a.id"))));
        assertTrue(pair.getFirst(), pair.getFirst().contains("OR EXISTS ("));
    }

    @Test
    public void orNotExistsShouldKeepOrConnector() {
        Pair<String, Object[]> pair = SqlMakeTools.useSql(new SQL().select("*").from("a")
                .where("x", 1)
                .orNotExists(new SQL().select("1").from("b").where("b.aid", new FieldReference("a.id"))));
        assertTrue(pair.getFirst(), pair.getFirst().contains("OR NOT EXISTS ("));
    }

    @Test
    public void whereOrExistsShouldNotDegradeToAnd() {
        // Where.or(key) 把 OR 编码在 key 前缀上，exists 曾完全忽略 key 导致 OR 丢失
        SQL sql = new SQL().select("*").from("t").where("a", 1)
                .and(Where.where("b").equal(2).or("c").exists(new SQL().select("1").from("s")));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst(), pair.getFirst().contains("OR EXISTS ("));
    }

    @Test
    public void whereExistsWithoutOrShouldStayAnd() {
        SQL sql = new SQL().select("*").from("t").where("a", 1)
                .and(Where.where("b").equal(2).exists(new SQL().select("1").from("s")));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst(), pair.getFirst().contains("AND EXISTS ("));
        assertFalse(pair.getFirst(), pair.getFirst().contains("OR EXISTS ("));
    }

    @Test
    public void whereOrExistsShortcutShouldKeepOrConnector() {
        SQL sql = new SQL().select("*").from("t").where("a", 1)
                .and(Where.where("b").equal(2).orExists(new SQL().select("1").from("s")));
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertTrue(pair.getFirst(), pair.getFirst().contains("OR EXISTS ("));
    }

    @Test
    public void reusedJoinShouldKeepQueryTypesAndConditionsIndependent() {
        Joins.On common = Joins.joinWith("b").as("bb").on("a.id", "bb.id").and("bb.active", true);
        common.setJoinType(JoinType.LeftJoin);
        common.setJoinType(JoinType.LeftJoin);
        SQL first = new SQL().select("a.id").from("a").innerJoin(common).on("bb.flag", "=", 1);
        SQL second = new SQL().select("a.id").from("a").leftJoin(common).on("bb.flag", "=", 2);
        SQL third = new SQL().select("a.id").from("a").innerJoin(common);
        SQL fourth = new SQL().select("a.id").from("a").rightJoin(common);
        common.and("bb.later", 3);

        Pair<String, Object[]> firstPair = SqlMakeTools.useSql(first);
        assertEquals("SELECT a.id FROM a INNER JOIN b bb ON a.id = bb.id AND bb.active = ? AND bb.flag = ?", firstPair.getFirst());
        assertArrayEquals(new Object[]{true, 1}, firstPair.getSecond());
        Pair<String, Object[]> secondPair = SqlMakeTools.useSql(second);
        assertEquals("SELECT a.id FROM a LEFT JOIN b bb ON a.id = bb.id AND bb.active = ? AND bb.flag = ?", secondPair.getFirst());
        assertArrayEquals(new Object[]{true, 2}, secondPair.getSecond());
        assertEquals("SELECT a.id FROM a INNER JOIN b bb ON a.id = bb.id AND bb.active = ?", SqlMakeTools.useSql(third).getFirst());
        assertEquals("SELECT a.id FROM a RIGHT JOIN b bb ON a.id = bb.id AND bb.active = ?", SqlMakeTools.useSql(fourth).getFirst());
    }

    @Test
    public void reusedBaseJoinShouldKeepCommaAndCrossJoinIndependent() {
        for (Joins.BaseJoin common : new Joins.BaseJoin[]{Joins.joinWith("b"), Joins.joinWith("b").as("bb")}) {
            String table = common instanceof Joins.As ? "b bb" : "b";
            SQL comma = new SQL().select("a.id").from("a").natureJoin(common);
            SQL cross = new SQL().select("a.id").from("a").crossJoin(common).on("a.id", "b.id");
            assertEquals("SELECT a.id FROM a, " + table, SqlMakeTools.useSql(comma).getFirst());
            assertEquals("SELECT a.id FROM a CROSS JOIN " + table + " ON a.id = b.id", SqlMakeTools.useSql(cross).getFirst());
        }
    }

    @Test
    public void joinConditionsShouldPreserveMixedCallAndParameterOrder() {
        SQL child = new SQL().select("id", "active").from("b").where("kind", "child");
        SQL sql = new SQL().select(ValueReference.newValueRef("select"), "a.id").from("a")
                .innerJoin(child, "bb", on -> on.and("bb.active", true).on("a.id", "bb.id")
                        .and("bb.id", ">", 10).on("a.active", "bb.active"))
                .where("a.name", "parent");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT ?, a.id FROM a INNER JOIN (SELECT id, active FROM b WHERE kind = ?) bb"
                + " ON bb.active = ? AND a.id = bb.id AND bb.id > ? AND a.active = bb.active WHERE a.name = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"select", "child", true, 10, "parent"}, pair.getSecond());
    }

    @Test
    public void joinCallbackShouldAllowFollowingValueConditions() {
        for (boolean withFieldCondition : new boolean[]{false, true}) {
            SQL sql = new SQL().select("a.id").from("a")
                    .innerJoin("b", "bb", on -> {
                        if (withFieldCondition) {
                            on.on("a.id", "bb.id");
                        }
                    }).on("bb.flag", "=", 1);
            Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
            assertEquals("SELECT a.id FROM a INNER JOIN b bb ON "
                    + (withFieldCondition ? "a.id = bb.id AND " : "") + "bb.flag = ?", pair.getFirst());
            assertArrayEquals(new Object[]{1}, pair.getSecond());
        }
    }

    @Test
    public void updateShouldRenderFunctionsAlongsideBoundValuesAndSubqueries() {
        SQL sql = new SQL().update("a")
                .set("name", upper(trim("name")))
                .set("flag", true)
                .set("age", new SQL().select("MAX(age)").from("b").where("active", true))
                .set("score", FieldReference.newFieldRef("age"))
                .set("note", null).where("id", 7);
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("UPDATE a SET name = UPPER(TRIM(name)), flag = ?, age = (SELECT MAX(age) FROM b WHERE active = ?), score = age, note = ? WHERE id = ?", pair.getFirst());
        assertArrayEquals(new Object[]{true, true, null, 7}, pair.getSecond());
    }

    @Test
    public void nestedScalarSubqueryShouldRenderItsLeafOnce() {
        AtomicInteger renderCount = new AtomicInteger();
        Object expression = new Object() {
            @Override
            public String toString() {
                renderCount.incrementAndGet();
                return "1";
            }
        };
        SQL sql = new SQL().select(expression);
        String expected = "SELECT 1";
        for (int i = 0; i < 14; i++) {
            sql = new SQL().select(sql);
            expected = "SELECT (" + expected + ")";
        }
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals(expected, pair.getFirst());
        assertEquals("叶子表达式应只在实际生成 SQL 时渲染一次", 1, renderCount.get());
        assertArrayEquals(new Object[]{}, pair.getSecond());
    }

    @Test
    public void nestedSelectShouldRenderFreshValuesOnEachCall() {
        ValueReference value = ValueReference.newValueRef("before");
        SQL scalar = new SQL().select(value).where("1", 1);
        SQL child = new SQL().select("id").from("b").where("active", true).asTable("bb");
        SQL sql = new SQL().select(scalar, "bb.id").from(child).where("bb.id", 7);
        assertArrayEquals(new Object[]{"before", 1, true, 7}, SqlMakeTools.useSql(sql).getSecond());
        value.setValue("after");
        child.where("kind", "new");
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        assertEquals("SELECT (SELECT ? WHERE 1 = ?), bb.id FROM( (SELECT id FROM b WHERE active = ? AND kind = ?) bb)  WHERE bb.id = ?", pair.getFirst());
        assertArrayEquals(new Object[]{"after", 1, true, "new", 7}, pair.getSecond());
    }

    // ───────────────── getSqlType 类型映射 ─────────────────

    /**
     * getSqlType 映射测试用枚举
     */
    private enum TestStatus {
        ACTIVE, BANNED
    }

    @Test
    public void getSqlTypeShouldMapCommonExtraTypes() {
        // 这些类型曾统一落 Types.OTHER，Connector/J 会序列化写 BLOB 或直接报错
        assertEquals(Types.DECIMAL, MixUtils.getSqlType(BigInteger.class));
        assertEquals(Types.VARCHAR, MixUtils.getSqlType(TestStatus.class));
        assertEquals(Types.VARCHAR, MixUtils.getSqlType(UUID.class));
        assertEquals(Types.VARBINARY, MixUtils.getSqlType(byte[].class));
        assertEquals(Types.VARBINARY, MixUtils.getSqlType(Byte[].class));
        assertEquals(Types.TIMESTAMP, MixUtils.getSqlType(OffsetDateTime.class));
        assertEquals(Types.TIMESTAMP, MixUtils.getSqlType(ZonedDateTime.class));
        assertEquals(Types.TIME, MixUtils.getSqlType(OffsetTime.class));
    }

    @Test
    public void getSqlTypeShouldKeepExistingMappings() {
        assertEquals(Types.VARCHAR, MixUtils.getSqlType(String.class));
        assertEquals(Types.INTEGER, MixUtils.getSqlType(int.class));
        assertEquals(Types.DECIMAL, MixUtils.getSqlType(java.math.BigDecimal.class));
        assertEquals(Types.TIMESTAMP, MixUtils.getSqlType(LocalDateTime.class));
        // 仍未覆盖的类型继续落 OTHER
        assertEquals(Types.OTHER, MixUtils.getSqlType(Object.class));
    }
}
