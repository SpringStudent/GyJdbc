package com.gysoft.jdbc.bean;


import java.util.List;

/**
 * 查询条件节点抽象
 *
 * @author 周宁
 */
public class SQLTree {
    /**
     * 该criteria节点对应的sql
     */
    private String sql;
    /**
     * 该criteria节点对应的参数
     */
    private Object[] params;
    /**
     * 主FROM关键字在sql中的位置
     */
    private int fromIndex = -1;
    /**
     * 主FROM子句之前的参数数量
     */
    private int paramsBeforeFrom;
    /**
     * 子sql
     */
    private List<SQLTree> childs;
    /**
     * 树节点的id
     */
    private String id;
    /**
     * 连接类型
     */
    private String unionType;
    /**
     * 将sql作为表的别名
     */
    private String asTable;
    /**
     * 将整条sql作为表别名
     */
    private String fromAsTable;
    /**
     * 该节点是否为 INSERT ... SELECT 的插入头。
     * <p>插入头作为根节点的第一个分支时不能加括号——{@code (INSERT ...) UNION (...)} 不是合法语法，
     * 而 MySQL 的 {@code INSERT ... SELECT} 允许 SELECT 部分直接跟 UNION 分支。</p>
     */
    private boolean insertHead;

    public boolean isInsertHead() {
        return insertHead;
    }

    public void setInsertHead(boolean insertHead) {
        this.insertHead = insertHead;
    }

    public String getSql() {
        return sql;
    }

    public void setSql(String sql) {
        this.sql = sql;
    }

    public Object[] getParams() {
        return params;
    }

    public void setParams(Object[] params) {
        this.params = params;
    }

    public int getFromIndex() {
        return fromIndex;
    }

    public void setFromIndex(int fromIndex) {
        this.fromIndex = fromIndex;
    }

    public int getParamsBeforeFrom() {
        return paramsBeforeFrom;
    }

    public void setParamsBeforeFrom(int paramsBeforeFrom) {
        this.paramsBeforeFrom = paramsBeforeFrom;
    }

    public List<SQLTree> getChilds() {
        return childs;
    }

    public void setChilds(List<SQLTree> childs) {
        this.childs = childs;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getUnionType() {
        return unionType;
    }

    public String getAsTable() {
        return asTable;
    }

    public String getFromAsTable() {
        return fromAsTable;
    }

    public void setFromAsTable(String fromAsTable) {
        this.fromAsTable = fromAsTable;
    }

    public void setAsTable(String asTable) {
        this.asTable = asTable;
    }

    public void setUnionType(String unionType) {
        this.unionType = unionType;
    }

    public SQLTree(String sql, Object[] params, List<SQLTree> childs, String id, String unionType, String asTable, String fromAsTable) {
        this.sql = sql;
        this.params = params;
        this.childs = childs;
        this.id = id;
        this.unionType = unionType;
        this.asTable = asTable;
        this.fromAsTable = fromAsTable;
    }

    public SQLTree() {
    }
}
