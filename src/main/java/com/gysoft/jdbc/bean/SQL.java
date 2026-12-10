package com.gysoft.jdbc.bean;

import com.gysoft.jdbc.dao.EntityDao;
import com.gysoft.jdbc.tools.EntityTools;
import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * @author 周宁
 */
public class SQL extends AbstractCriteria<SQL> {
    /**
     * sql类型
     */
    private String sqlType;
    /**
     * 表名称
     */
    private String tbName;
    /**
     * 表的别名
     */
    private String aliasName;
    /**
     * 将sql作为表的别名
     */
    private String asTable;
    /**
     * 标识从from(SQL c,String fromAsTable)
     */
    private String fromAsTable;
    /**
     * 删除语句中表的别名
     */
    private String deleteAliasName;
    /**
     * 连接
     */
    private List<Joins.BaseJoin> joins;
    /**
     * 子查询条件
     */
    private List<SQL> subSqls;
    /**
     * sql管道拼接
     */
    private SQLPiepline sqlPiepline;
    /**
     * 表元数据
     */
    private TableMeta tableMeta;
    /**
     * 被查询的字段
     */
    private List<Object> selectFields;
    /**
     * 插入数据
     */
    private List<Object[]> insertValues;

    /**
     * 插入sql
     */
    private Pair<String, List<String>> insert;

    /**
     * 待更新的字段和相应的值
     */
    private List<Pair> kvs;
    /**
     * 连接类型
     */
    private String unionType;

    /**
     * 喝醉了的，代表人很糊涂删除表或者清楚数据
     */
    private Drunk drunk;

    /**
     * MySQL查询锁语句
     */
    private String lockClause;

    /**
     * SELECT DISTINCT 标记
     */
    private boolean distinctSelect;

    private String id;

    public SQL() {
        this(null);
    }

    public SQL(String id) {
        sqlPiepline = new SQLPiepline(this);
        selectFields = new ArrayList<>();
        kvs = new ArrayList<>();
        joins = new ArrayList<>();
        subSqls = new ArrayList<>();
        insertValues = new ArrayList<>();
        insert = new Pair<>();
        this.id = id;
    }

    public static SQL newSQL() {
        return new SQL();
    }

    public static SQL newSQL(String id) {
        return new SQL(id);
    }

    /**
     * 将子查询作为派生表嵌入 FROM，仅 SELECT / INSERT ... SELECT 支持渲染。
     * <p>与 from(table) 互斥：同一 SQL 混用两种 FROM 来源会在渲染时抛 {@link GyjdbcException}；
     * UPDATE/DELETE 携带 from(SQL) 同样在渲染时抛错（MySQL 不支持该语法，静默丢弃会改变语句语义）。</p>
     */
    public SQL from(SQL... cc) {
        for (SQL c : cc) {
            c.getSqlPiepline().getSqlNexts().forEach(sqlNext -> {
                SQL s = sqlNext.getSql();
                if (sqlNext.getUnionType() != null) {
                    s.setUnionType(sqlNext.getUnionType());
                } else {
                    s.setUnionType(",");
                }
                subSqls.add(s);
            });
        }
        return this;
    }

    public SQL from(SQL c, String fromAsTable) {
        this.fromAsTable = fromAsTable;
        c.getSqlPiepline().getSqlNexts().forEach(sqlNext -> {
            SQL s = sqlNext.getSql();
            if (sqlNext.getUnionType() != null) {
                s.setUnionType(sqlNext.getUnionType());
            } else {
                s.setUnionType(",");
            }
            subSqls.add(s);
        });
        return this;
    }

    public SQL union() {
        SQL next = new SQL();
        sqlPiepline.add(next, "UNION");
        next.setSqlPiepline(sqlPiepline);
        return next;
    }

    public SQL unionAll() {
        SQL next = new SQL();
        sqlPiepline.add(next, "UNION ALL");
        next.setSqlPiepline(sqlPiepline);
        return next;
    }

    public SQL select(Object... fields) {
        if (fields == null) {
            throw new GyjdbcException("select fields cannot contain null");
        }
        selectFields.addAll(Arrays.stream(fields).collect(Collectors.toList()));
        //复合查询insert/create select语法BUG修复
        if (this.sqlType == null) {
            this.sqlType = EntityDao.SQL_SELECT;
        }
        return this;
    }

    public <T, R> SQL select(TypeFunction<T, R>... functions) {
        if (functions == null) {
            throw new GyjdbcException("select fields cannot contain null");
        }
        selectFields.addAll(Arrays.stream(functions).map(function -> TypeFunction.getLambdaColumnName(function)).collect(Collectors.toList()));
        //复合查询insert/create select语法BUG修复
        if (this.sqlType == null) {
            this.sqlType = EntityDao.SQL_SELECT;
        }
        return this;
    }

    public SQL selectDistinct(Object... fields) {
        this.distinctSelect = true;
        return select(fields);
    }

    public <T, R> SQL selectDistinct(TypeFunction<T, R>... functions) {
        this.distinctSelect = true;
        return select(functions);
    }

    public SQL forUpdate() {
        this.lockClause = "FOR UPDATE";
        return this;
    }

    public SQL lockInShareMode() {
        this.lockClause = "LOCK IN SHARE MODE";
        return this;
    }

    public SQL update(String table) {
        this.tbName = table;
        this.sqlType = EntityDao.SQL_UPDATE;
        return this;
    }

    public SQL update(String table, String aliasName) {
        this.aliasName = aliasName;
        return update(table);
    }

    public SQL update(Class clss) {
        this.tbName = EntityTools.getTableName(clss);
        this.sqlType = EntityDao.SQL_UPDATE;
        return this;
    }

    public SQL update(Class clss, String aliasName) {
        this.aliasName = aliasName;
        return update(EntityTools.getTableName(clss));
    }

    public SQL delete(String deleteAliasName) {
        this.deleteAliasName = deleteAliasName;
        this.sqlType = EntityDao.SQL_DELETE;
        return this;
    }

    public SQL delete(String... deleteAliasNames) {
        this.deleteAliasName = Arrays.stream(deleteAliasNames).collect(Collectors.joining(","));
        this.sqlType = EntityDao.SQL_DELETE;
        return this;
    }

    public SQL delete() {
        this.sqlType = EntityDao.SQL_DELETE;
        return this;
    }

    public SQL insertInto(String table, String... fields) {
        insert.setFirst(table);
        insert.setSecond(Arrays.stream(fields).collect(Collectors.toList()));
        this.sqlType = EntityDao.SQL_INSERT;
        return this;
    }

    public SQL replaceInto(String table, String... fields) {
        insert.setFirst(table);
        insert.setSecond(Arrays.stream(fields).collect(Collectors.toList()));
        this.sqlType = EntityDao.SQL_REPLACE;
        return this;
    }

    public SQL insertIgnoreInto(String table, String... fields) {
        insert.setFirst(table);
        insert.setSecond(Arrays.stream(fields).collect(Collectors.toList()));
        this.sqlType = EntityDao.SQL_INSERTIGNORE;
        return this;
    }


    public <T, R> SQL insertInto(String table, TypeFunction<T, R>... functions) {
        insert.setFirst(table);
        insert.setSecond(Arrays.stream(functions).map(f -> TypeFunction.getLambdaColumnName(f)).collect(Collectors.toList()));
        this.sqlType = EntityDao.SQL_INSERT;

        return this;
    }

    public <T, R> SQL replaceInto(String table, TypeFunction<T, R>... functions) {
        insert.setFirst(table);
        insert.setSecond(Arrays.stream(functions).map(f -> TypeFunction.getLambdaColumnName(f)).collect(Collectors.toList()));
        this.sqlType = EntityDao.SQL_REPLACE;
        return this;
    }


    public <T, R> SQL insertIgnoreInto(String table, TypeFunction<T, R>... functions) {
        insert.setFirst(table);
        insert.setSecond(Arrays.stream(functions).map(f -> TypeFunction.getLambdaColumnName(f)).collect(Collectors.toList()));
        this.sqlType = EntityDao.SQL_INSERTIGNORE;
        return this;
    }


    public SQL insertInto(String table) {
        insert.setFirst(table);
        this.sqlType = EntityDao.SQL_INSERT;
        return this;
    }

    public SQL replaceInto(String table) {
        insert.setFirst(table);
        this.sqlType = EntityDao.SQL_REPLACE;
        return this;
    }


    public SQL insertIgnoreInto(String table) {
        insert.setFirst(table);
        this.sqlType = EntityDao.SQL_INSERTIGNORE;
        return this;
    }

    public SQL insertInto(Class clss, String... fields) {
        return insertInto(EntityTools.getTableName(clss), fields);
    }

    public SQL replaceInto(Class clss, String... fields) {
        return replaceInto(EntityTools.getTableName(clss), fields);
    }

    public <T, R> SQL insertInto(Class clss, TypeFunction<T, R>... functions) {
        return insertInto(EntityTools.getTableName(clss), functions);
    }

    public <T, R> SQL replaceInto(Class clss, TypeFunction<T, R>... functions) {
        return replaceInto(EntityTools.getTableName(clss), functions);
    }

    public SQL insertInto(Class clss) {
        return insertInto(EntityTools.getTableName(clss));
    }

    public SQL replaceInto(Class clss) {
        return replaceInto(EntityTools.getTableName(clss));
    }

    public SQL insertIgnoreInto(Class clss, String... fields) {
        return insertIgnoreInto(EntityTools.getTableName(clss), fields);
    }

    public <T, R> SQL insertIgnoreInto(Class clss, TypeFunction<T, R>... functions) {
        return insertIgnoreInto(EntityTools.getTableName(clss), functions);
    }

    public SQL insertIgnoreInto(Class clss) {
        return insertIgnoreInto(EntityTools.getTableName(clss));
    }

    public SQL truncate() {
        sqlType = EntityDao.SQL_TRUNCATE;
        drunk = new Drunk();
        return this;
    }

    public SQL table(String... tables) {
        drunk.setTables(Arrays.stream(tables).collect(Collectors.toSet()));
        return this;
    }

    public SQL table(Class... clss) {
        drunk.setTables(Arrays.stream(clss).map(EntityTools::getTableName).collect(Collectors.toSet()));
        return this;
    }

    public SQL drop() {
        sqlType = EntityDao.SQL_DROP;
        drunk = new Drunk();
        return this;
    }

    public SQL ifExists() {
        drunk.setIfExists(true);
        return this;
    }

    public SQL set(String key, Object value) {
        kvs.add(new Pair(key, value));
        return this;
    }

    public <T, R> SQL set(TypeFunction<T, R> function, Object value) {
        kvs.add(new Pair(TypeFunction.getLambdaColumnName(function), value));
        return this;
    }

    public SQL as(String aliasName) {
        this.aliasName = aliasName;
        return this;
    }

    /**
     * 为该 SQL 作为派生表/子查询时指定默认别名。
     * <p>别名优先级：本次嵌入处显式指定的别名（如 {@link #from(SQL, String)}）高于
     * 对象自带的 asTable；两者并存时 asTable 让位，不会产生双别名。
     * 注意别名保存在对象上，同一 SQL 对象以不同别名嵌入多处时，请使用 from(SQL, alias)。</p>
     *
     * @param aliasName 别名
     * @return this
     */
    public SQL asTable(String aliasName) {
        this.asTable = aliasName;
        return this;
    }

    public SQL from(Class clss) {
        tbName = EntityTools.getTableName(clss);
        return this;
    }

    public SQL from(String tbName) {
        this.tbName = tbName;
        return this;
    }

    public SQL from(String tbName, String aliasName) {
        this.tbName = tbName;
        return as(aliasName);
    }

    public SQL from(Class clss, String aliasName) {
        tbName = EntityTools.getTableName(clss);
        return as(aliasName);
    }

    public SQL leftJoin(Joins.On on) {
        return join(on, JoinType.LeftJoin);
    }

    public SQL leftJoin(Object table, Consumer<Joins.On> joinConsumer) {
        return join(table, null, joinConsumer, JoinType.LeftJoin);
    }

    public SQL leftJoin(Object table, String alias, Consumer<Joins.On> joinConsumer) {
        return join(table, alias, joinConsumer, JoinType.LeftJoin);
    }

    public SQL rightJoin(Joins.On on) {
        return join(on, JoinType.RightJoin);
    }

    public SQL rightJoin(Object table, String alias, Consumer<Joins.On> joinConsumer) {
        return join(table, alias, joinConsumer, JoinType.RightJoin);
    }

    public SQL rightJoin(Object table, Consumer<Joins.On> joinConsumer) {
        return join(table, null, joinConsumer, JoinType.RightJoin);
    }

    public SQL innerJoin(Joins.On on) {
        return join(on, JoinType.InnerJoin);
    }

    public SQL innerJoin(Object table, String alias, Consumer<Joins.On> joinConsumer) {
        return join(table, alias, joinConsumer, JoinType.InnerJoin);
    }

    public SQL innerJoin(Object table, Consumer<Joins.On> joinConsumer) {
        return join(table, null, joinConsumer, JoinType.InnerJoin);
    }

    public SQL crossJoin(Joins.BaseJoin as) {
        return join(as, JoinType.CrossJoin);
    }

    public SQL crossJoin(Object table, String aliasName) {
        return join(JoinType.CrossJoin, table, aliasName);
    }

    public SQL crossJoin(Object table) {
        return join(JoinType.CrossJoin, table);
    }

    public SQL natureJoin(Joins.BaseJoin as) {
        return join(as, JoinType.NatureJoin);
    }


    public SQL natureJoin(Object table, String alias, Consumer<Joins.On> joinConsumer) {
        return join(table, alias, joinConsumer, JoinType.NatureJoin);
    }

    public SQL natureJoin(Object table, Consumer<Joins.On> joinConsumer) {
        return join(table, null, joinConsumer, JoinType.NatureJoin);
    }

    private SQL join(Joins.BaseJoin join, JoinType joinType) {
        Joins.BaseJoin copy = join.copy();
        copy.setJoinType(joinType);
        joins.add(copy);
        return this;
    }

    public SQL join(Object table, String alias, Consumer<Joins.On> joinConsumer, JoinType joinType) {
        Joins.As as = Joins.joinWith(table).as(alias);
        as.setJoinType(joinType);
        Joins.On on = as.on();
        joinConsumer.accept(on);
        joins.add(on);
        return this;
    }

    public SQL join(JoinType joinType, Object table, String aliasName) {
        Joins.As as = Joins.joinWith(table).as(aliasName);
        as.setJoinType(joinType);
        joins.add(as);
        return this;
    }

    public SQL join(JoinType joinType, Object table) {
        Joins.With with = Joins.joinWith(table);
        with.setJoinType(joinType);
        joins.add(with);
        return this;
    }

    public SQL leftJoin(Object table, String aliasName) {
        return join(JoinType.LeftJoin, table, aliasName);
    }

    public SQL leftJoin(Object table) {
        return join(JoinType.LeftJoin, table);
    }

    public SQL rightJoin(Object table, String aliasName) {
        return join(JoinType.RightJoin, table, aliasName);
    }

    public SQL rightJoin(Object table) {
        return join(JoinType.RightJoin, table);
    }

    public SQL innerJoin(Object table, String aliasName) {
        return join(JoinType.InnerJoin, table, aliasName);
    }

    public SQL innerJoin(Object table) {
        return join(JoinType.InnerJoin, table);
    }


    public SQL natureJoin(Object table, String aliasName) {
        return join(JoinType.NatureJoin, table, aliasName);
    }

    public SQL natureJoin(Object table) {
        return join(JoinType.NatureJoin, table);
    }

    public SQL on(String field, String field2) {
        Object obj = joins.get(joins.size() - 1);
        if (obj instanceof Joins.With) {
            joins.remove(obj);
            Joins.On on = ((Joins.With) obj).on(field, field2);
            joins.add(on);
        } else if (obj instanceof Joins.As) {
            joins.remove(obj);
            Joins.On on = ((Joins.As) obj).on(field, field2);
            joins.add(on);
        } else {
            ((Joins.On) obj).on(field, field2);
        }
        return this;
    }

    public SQL on(String field, String opt, Object field2) {
        Object as = joins.get(joins.size() - 1);
        if (as instanceof Joins.On) {
            ((Joins.On) as).and(field, opt, field2);
        } else {
            throw new GyjdbcException("the sql has no join condition");
        }
        return this;
    }

    public SQL values(Object... values) {
        insertValues.add(values);
        return this;
    }

    public SQL values(List<Object[]> values) {
        insertValues.addAll(values);
        return this;
    }

    public Table create() {
        this.sqlType = EntityDao.SQL_CREATE;
        return new Table(this);
    }

    public SQL onDuplicateKeyUpdate(String key, Object value) {
        kvs.add(new Pair(key, value));
        return this;
    }

    public <T, R> SQL onDuplicateKeyUpdate(TypeFunction<T, R> function, Object value) {
        kvs.add(new Pair(TypeFunction.getLambdaColumnName(function), value));
        return this;
    }

    public SQL onDuplicateKeyUpdateValues(String... keys) {
        Arrays.stream(keys).forEach(key -> kvs.add(new Pair(key, new FieldReference("VALUES(" + key + ")"))));
        return this;
    }

    public <T, R> SQL onDuplicateKeyUpdateValues(TypeFunction<T, R>... functions) {
        Arrays.stream(functions)
                .map(TypeFunction::getLambdaColumnName)
                .forEach(key -> kvs.add(new Pair(key, new FieldReference("VALUES(" + key + ")"))));
        return this;
    }

    void setTableMeta(TableMeta tableMeta) {
        this.tableMeta = tableMeta;
    }

    void setInsertValues(List<Object[]> insertValues) {
        this.insertValues = insertValues;
    }

    public void changeTableName(String tableName) {
        if (EntityDao.SQL_CREATE.equals(sqlType)) {
            tableMeta.setName(tableName);
        } else {
            sqlPiepline.getHead().setTbName(tableName);
        }
    }

    public String tableName() {
        if (EntityDao.SQL_CREATE.equals(sqlType)) {
            return tableMeta.getName();
        } else if (EntityDao.SQL_DROP.equals(sqlType) || EntityDao.SQL_TRUNCATE.equals(sqlType)) {
            return drunk.getTables().stream().collect(Collectors.joining(","));
        } else {
            return sqlPiepline.getHead().getTbName();
        }
    }

    void setTbName(String tbName) {
        this.tbName = tbName;
    }

    public void changeSqlType(String sqlType) {
        this.sqlType = sqlType;
    }

    void setSqlPiepline(SQLPiepline sqlPiepline) {
        this.sqlPiepline = sqlPiepline;
    }

    void setUnionType(String unionType) {
        this.unionType = unionType;
    }

    public String getSqlType() {
        return sqlType;
    }

    public String getTbName() {
        return tbName;
    }

    public String getAliasName() {
        return aliasName;
    }

    public String getAsTable() {
        return asTable;
    }

    public String getFromAsTable() {
        return fromAsTable;
    }

    public String getDeleteAliasName() {
        return deleteAliasName;
    }

    public List<Joins.BaseJoin> getJoins() {
        return joins;
    }

    public List<SQL> getSubSqls() {
        return subSqls;
    }

    public SQLPiepline getSqlPiepline() {
        return sqlPiepline;
    }

    public TableMeta getTableMeta() {
        return tableMeta;
    }

    public List<Object> getSelectFields() {
        return selectFields;
    }

    public List<Object[]> getInsertValues() {
        return insertValues;
    }

    public Pair<String, List<String>> getInsert() {
        return insert;
    }

    public List<Pair> getKvs() {
        return kvs;
    }

    public String getUnionType() {
        return unionType;
    }

    public Drunk getDrunk() {
        return drunk;
    }

    public String getLockClause() {
        return lockClause;
    }

    public boolean isDistinctSelect() {
        return distinctSelect;
    }

    public String getId() {
        if (StringUtils.isNotEmpty(id)) {
            return id;
        } else {
            return System.currentTimeMillis() + ":" + getSqlType() + ":" + tableName();
        }
    }

}
