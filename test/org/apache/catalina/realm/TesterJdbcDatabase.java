/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.catalina.realm;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.ietf.jgss.GSSName;

/**
 * Minimal in-memory stand-in for a JDBC database so the JDBC based Realms can be tested without a real database. Only
 * the subset of the JDBC API used by {@link DataSourceRealm} and {@link JDBCRealm} is implemented. Queries are expected
 * to be of the form <code>SELECT &lt;column&gt; FROM &lt;table&gt; WHERE &lt;column&gt; = ?</code>. Queries against
 * any table or column other than those defined by the constants in this class fail with an {@link SQLException} as
 * they would with a real database.
 */
public class TesterJdbcDatabase {

    public static final String USER_TABLE = "users";
    public static final String USER_NAME_COL = "user_name";
    public static final String USER_CRED_COL = "user_pass";
    public static final String USER_ROLE_TABLE = "user_roles";
    public static final String ROLE_NAME_COL = "role_name";

    private final Map<String,String> users = new HashMap<>();
    private final Map<String,List<String>> userRoles = new HashMap<>();

    private volatile boolean available = true;
    private volatile boolean failUserLookup = false;
    private volatile boolean failRoleLookup = false;


    public void addUser(String username, String password, String... roles) {
        users.put(username, password);
        userRoles.put(username, new ArrayList<>(Arrays.asList(roles)));
    }


    public void setAvailable(boolean available) {
        this.available = available;
    }


    public void setFailUserLookup(boolean failUserLookup) {
        this.failUserLookup = failUserLookup;
    }


    public void setFailRoleLookup(boolean failRoleLookup) {
        this.failRoleLookup = failRoleLookup;
    }


    public Connection getConnection() throws SQLException {
        if (!available) {
            throw new SQLException("Simulated failure: database unavailable");
        }
        return (Connection) Proxy.newProxyInstance(TesterJdbcDatabase.class.getClassLoader(),
                new Class<?>[] { Connection.class }, new ConnectionHandler());
    }


    /**
     * Creates a {@link GSSName} that represents the given name. Used to drive the SPNEGO entry point of
     * {@link RealmBase}.
     *
     * @param name The name
     *
     * @return the GSS name
     */
    public static GSSName createGssName(final String name) {
        return (GSSName) Proxy.newProxyInstance(TesterJdbcDatabase.class.getClassLoader(),
                new Class<?>[] { GSSName.class }, new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                        if ("toString".equals(method.getName())) {
                            return name;
                        }
                        return handleObjectMethod(proxy, method, args);
                    }
                });
    }


    private List<String> executeQuery(String sql, String parameter) throws SQLException {
        if (!available) {
            // Connections obtained before the database became unavailable fail too
            throw new SQLException("Simulated failure: database unavailable");
        }
        String[] tokens = sql.trim().split("\\s+");
        if (tokens.length != 8 || !"SELECT".equals(tokens[0]) || !"FROM".equals(tokens[2]) ||
                !"WHERE".equals(tokens[4]) || !"=".equals(tokens[6]) || !"?".equals(tokens[7])) {
            throw new SQLException("Unsupported SQL [" + sql + "]");
        }
        String column = tokens[1];
        String table = tokens[3];
        String whereColumn = tokens[5];

        if (USER_TABLE.equals(table) && USER_CRED_COL.equals(column) && USER_NAME_COL.equals(whereColumn)) {
            if (failUserLookup) {
                throw new SQLException("Simulated failure looking up user [" + parameter + "]");
            }
            String password = users.get(parameter);
            if (password == null) {
                return Collections.emptyList();
            }
            return Collections.singletonList(password);
        }

        if (USER_ROLE_TABLE.equals(table) && ROLE_NAME_COL.equals(column) && USER_NAME_COL.equals(whereColumn)) {
            if (failRoleLookup) {
                throw new SQLException("Simulated failure looking up roles for [" + parameter + "]");
            }
            List<String> roles = userRoles.get(parameter);
            if (roles == null) {
                return Collections.emptyList();
            }
            return roles;
        }

        throw new SQLException("Unknown table or column in [" + sql + "]");
    }


    private static Object handleObjectMethod(Object proxy, Method method, Object[] args) throws SQLException {
        String name = method.getName();
        if ("equals".equals(name) && args != null && args.length == 1) {
            return Boolean.valueOf(proxy == args[0]);
        }
        if ("hashCode".equals(name) && args == null) {
            return Integer.valueOf(System.identityHashCode(proxy));
        }
        if ("toString".equals(name) && args == null) {
            return proxy.getClass().getName();
        }
        throw new SQLFeatureNotSupportedException(name);
    }


    private class ConnectionHandler implements InvocationHandler {

        private boolean autoCommit = true;
        private boolean closed = false;

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            if ("prepareStatement".equals(name) && args != null && args.length == 1) {
                return Proxy.newProxyInstance(TesterJdbcDatabase.class.getClassLoader(),
                        new Class<?>[] { PreparedStatement.class }, new StatementHandler((String) args[0]));
            } else if ("getAutoCommit".equals(name)) {
                return Boolean.valueOf(autoCommit);
            } else if ("setAutoCommit".equals(name)) {
                autoCommit = ((Boolean) args[0]).booleanValue();
                return null;
            } else if ("commit".equals(name) || "rollback".equals(name)) {
                return null;
            } else if ("close".equals(name)) {
                closed = true;
                return null;
            } else if ("isClosed".equals(name)) {
                return Boolean.valueOf(closed);
            }
            return handleObjectMethod(proxy, method, args);
        }
    }


    private class StatementHandler implements InvocationHandler {

        private final String sql;
        private String parameter = null;

        StatementHandler(String sql) {
            this.sql = sql;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            if ("setString".equals(name)) {
                parameter = (String) args[1];
                return null;
            } else if ("setNull".equals(name)) {
                parameter = null;
                return null;
            } else if ("executeQuery".equals(name) && args == null) {
                List<String> rows = executeQuery(sql, parameter);
                return Proxy.newProxyInstance(TesterJdbcDatabase.class.getClassLoader(),
                        new Class<?>[] { ResultSet.class }, new ResultSetHandler(rows));
            } else if ("close".equals(name)) {
                return null;
            }
            return handleObjectMethod(proxy, method, args);
        }
    }


    private static class ResultSetHandler implements InvocationHandler {

        private final List<String> rows;
        private int index = -1;

        ResultSetHandler(List<String> rows) {
            this.rows = new ArrayList<>(rows);
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            if ("next".equals(name)) {
                index++;
                return Boolean.valueOf(index < rows.size());
            } else if ("getString".equals(name) && args != null && args.length == 1 &&
                    Integer.valueOf(1).equals(args[0])) {
                return rows.get(index);
            } else if ("close".equals(name)) {
                return null;
            }
            return handleObjectMethod(proxy, method, args);
        }
    }
}
