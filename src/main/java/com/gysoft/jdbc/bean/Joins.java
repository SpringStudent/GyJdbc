package com.gysoft.jdbc.bean;

import com.gysoft.jdbc.tools.EntityTools;
import com.gysoft.jdbc.tools.SqlMakeTools;
import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * @author 周宁
 */
public class Joins {

    private StringBuilder joinSql;

    private List<CriteriaProxy> criteriaProxys;

    private boolean hasOnCondition;

    private JoinType joinType;

    /**
     * 是否为子查询派生表（with(SQL) 构造），派生表必须有别名
     */
    private boolean derivedTable;

    /**
     * 是否已通过 as(alias) 追加别名
     */
    private boolean hasAlias;

    /**
     * 子 SQL 自带的派生表别名（来自 asTable），用于 as(alias) 冲突校验
     */
    private String embeddedAlias;

    public abstract class BaseJoin {

        public void setJoinType(JoinType joinType) {
            if (joinType == JoinType.NatureJoin && hasOnCondition) {
                throw new GyjdbcException(COMMA_JOIN_ON_ERROR);
            }
            if (derivedTable && !hasAlias) {
                throw new GyjdbcException(DERIVED_TABLE_ALIAS_ERROR);
            }
            String joinTypeSql = joinType == JoinType.NatureJoin ? joinType.getType() : " " + joinType.getType();
            if (joinSql.indexOf("%s") == 0) {
                joinSql.replace(0, "%s".length(), joinTypeSql);
            } else if (Joins.this.joinType != null) {
                int prefixLength = Joins.this.joinType.getType().length()
                        + (Joins.this.joinType == JoinType.NatureJoin ? 0 : 1);
                joinSql.replace(0, prefixLength, joinTypeSql);
            } else {
                joinSql.insert(0, joinTypeSql);
            }
            Joins.this.joinType = joinType;
        }

        /** 每条 SQL 保存独立的连接状态，后续追加条件不影响其他查询。 */
        BaseJoin copy() {
            Joins copy = new Joins();
            copy.joinSql = new StringBuilder(joinSql);
            copy.hasOnCondition = hasOnCondition;
            copy.joinType = joinType;
            copy.derivedTable = derivedTable;
            copy.hasAlias = hasAlias;
            copy.embeddedAlias = embeddedAlias;
            for (CriteriaProxy proxy : criteriaProxys) {
                CriteriaProxy copiedProxy = new CriteriaProxy();
                copiedProxy.setWhereParamsIndex(proxy.getWhereParamsIndex());
                copiedProxy.setConnectorType(proxy.getConnectorType());
                copiedProxy.setSql(proxy.getSql() == null ? null : new StringBuilder(proxy.getSql()));
                copiedProxy.setParams(proxy.getParams() == null ? null : proxy.getParams().clone());
                copy.criteriaProxys.add(copiedProxy);
            }
            if (this instanceof With) {
                return copy.getWith();
            }
            if (this instanceof As) {
                return copy.getAs();
            }
            return copy.getOn();
        }

        public StringBuilder getJoinSql() {
            return new StringBuilder(joinSql);
        }

        public List<CriteriaProxy> getCriteriaProxys() {
            return criteriaProxys;
        }
    }

    public class With extends BaseJoin {
        public As as(String aliasName) {
            if (!StringUtils.isEmpty(aliasName)) {
                // 子 SQL 已通过 asTable 自带别名时，本次不能再追加别名：
                // 同名幂等跳过；异名属于误用（已渲染进 SQL 的别名无法安全剥离），抛错并提示替代方案
                if (StringUtils.isNotEmpty(embeddedAlias)) {
                    if (embeddedAlias.equals(aliasName)) {
                        return getAs();
                    }
                    throw new GyjdbcException(String.format(
                            DERIVED_TABLE_ALIAS_CONFLICT, embeddedAlias, aliasName));
                }
                joinSql.append(" ").append(aliasName);
                hasAlias = true;
            }
            return getAs();
        }

        public On on(String field, String field2) {
            appendOn(field, field2);
            return getOn();
        }
    }

    public class As extends BaseJoin {
        public On on(String field, String field2) {
            appendOn(field, field2);
            return getOn();
        }

        public <T, R, M, P> On on(TypeFunction<T, R> function, TypeFunction<M, P> function2) {
            return this.on(TypeFunction.getLambdaColumnName(function), TypeFunction.getLambdaColumnName(function2));
        }

        On on() {
            return getOn();
        }
    }

    public class On extends BaseJoin {
        public On on(String field, String field2) {
            appendOn(field, field2);
            return this;
        }

        public <T, R, M, P> On on(TypeFunction<T, R> function, TypeFunction<M, P> function2) {
            return this.on(TypeFunction.getLambdaColumnName(function), TypeFunction.getLambdaColumnName(function2));
        }

        public <T, R> On and(TypeFunction<T, R> function, Object value) {
            return this.and(TypeFunction.getLambdaColumnName(function), "=", value);
        }

        public On and(String key, Object value) {
            return this.and(key, "=", value);
        }

        public <T, R> On and(TypeFunction<T, R> function, String opt, Object value) {
            return this.and(TypeFunction.getLambdaColumnName(function), opt, value);
        }

        public On and(String key, String opt, Object value) {
            assertOnAllowed();
            Pair<String, Object[]> pair = SqlMakeTools.doCriteria(new Criteria().where(key, opt, value), new StringBuilder());
            String criteriaSql = pair.getFirst().trim();
            if (criteriaSql.startsWith("WHERE ")) {
                criteriaSql = criteriaSql.substring("WHERE ".length());
            }
            appendCondition(criteriaSql, pair.getSecond());
            return this;
        }

        public On andIfAbsent(String key, Object value) {
            return this.andIfAbsent(key, "=", value);
        }

        public On andIfAbsent(String key, String opt, Object value) {
            if (AuxiliaryOperation.getDefaultPredicate().test(value)) {
                return and(key, opt, value);
            }
            return this;
        }

        public On andIfAbsent(String key, Object value, Predicate<Object> predicate) {
            return this.andIfAbsent(key, "=", value, predicate);
        }

        public On andIfAbsent(String key, String opt, Object value, Predicate<Object> predicate) {
            if (predicate.test(value)) {
                return and(key, opt, value);
            }
            return this;
        }
    }

    public Joins() {
        this.joinSql = new StringBuilder();
        this.criteriaProxys = new ArrayList<>();
        this.hasOnCondition = false;
    }

    /**
     * 逗号连接携带 ON 条件时的错误提示
     */
    private static final String COMMA_JOIN_ON_ERROR =
            "comma join (natureJoin) cannot carry ON conditions, use innerJoin or crossJoin instead";

    /**
     * 子查询派生表连接缺少别名时的错误提示
     */
    private static final String DERIVED_TABLE_ALIAS_ERROR =
            "derived table (subquery) join must have an alias, use join(...).as(\"x\") or the overload with an alias parameter";

    /**
     * 子查询已通过 asTable 自带别名，又尝试 as(alias) 追加不同别名时的错误提示
     */
    private static final String DERIVED_TABLE_ALIAS_CONFLICT =
            "derived table (subquery) already has alias '%s' from asTable(...); cannot append a different alias '%s'. "
                    + "Use from(SQL, alias) for a per-embedding alias, or keep the asTable alias as-is";

    /**
     * 校验当前连接类型允许 ON 条件。
     */
    private void assertOnAllowed() {
        if (joinType == JoinType.NatureJoin) {
            throw new GyjdbcException(COMMA_JOIN_ON_ERROR);
        }
    }

    public static With joinWith(Object table) {
        Joins joins = new Joins();
        if (table instanceof Class) {
            return joins.with((Class) table);
        }
        if (table instanceof String) {
            return joins.with((String) table);
        }
        if (table instanceof SQL) {
            return joins.with((SQL) table);
        }
        throw new GyjdbcException("unsupported join table type");
    }

    public With with(Class clss) {
        joinSql.append("%s ").append(EntityTools.getTableName(clss));
        return getWith();
    }

    public With with(String tb) {
        joinSql.append("%s ").append(tb);
        return getWith();
    }

    public With with(SQL sql) {
        Pair<String, Object[]> pair = SqlMakeTools.useSql(sql);
        joinSql.append("%s ").append("(").append(pair.getFirst()).append(")");
        this.derivedTable = true;
        // asTable 已在子查询内提供派生表别名，无需再走 join 层的 as() 追加
        if (StringUtils.isNotEmpty(sql.getAsTable())) {
            this.hasAlias = true;
            this.embeddedAlias = sql.getAsTable();
        }
        CriteriaProxy criteriaProxy = new CriteriaProxy();
        criteriaProxy.setWhereParamsIndex(-1);
        criteriaProxy.setParams(pair.getSecond());
        // WITH 类型仅携带参数，connectorType 保持 null
        criteriaProxys.add(criteriaProxy);
        return getWith();
    }

    public StringBuilder getJoinSql() {
        return joinSql;
    }

    private With getWith() {
        return new With();
    }

    private As getAs() {
        return new As();
    }

    private On getOn() {
        return new On();
    }

    private void appendOn(String field, String field2) {
        assertOnAllowed();
        appendCondition(field + " = " + field2, new Object[]{});
    }

    private void appendCondition(String sql, Object[] params) {
        CriteriaProxy proxy = new CriteriaProxy();
        proxy.setSql(new StringBuilder(sql));
        proxy.setParams(params);
        proxy.setConnectorType(hasOnCondition ? ConnectorType.JOIN_AND : ConnectorType.JOIN_ON);
        proxy.setWhereParamsIndex(-1);
        criteriaProxys.add(proxy);
        hasOnCondition = true;
    }
}
