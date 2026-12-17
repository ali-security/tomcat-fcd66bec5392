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

import java.security.Principal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import org.apache.catalina.LifecycleException;
import org.apache.tomcat.unittest.TesterContext;

public class TestJDBCRealm {

    private TesterJdbcDatabase database;
    private TesterJDBCRealm db;


    @Before
    public void setUp() {
        database = new TesterJdbcDatabase();
        database.addUser("tomcat", "password", "admin", "manager");
        database.addUser("random", "password");
    }


    @After
    public void tearDown() throws LifecycleException {
        if (db != null) {
            db.stop();
            db = null;
        }
    }


    @Test
    public void testRealm() throws Exception {
        db = createRealm(true);

        // First test, the user doesn't exist
        Principal p = db.authenticate("foo", "bar");
        Assert.assertNull(p);

        // Second test, the password is incorrect
        p = db.authenticate("tomcat", "bar");
        Assert.assertNull(p);

        // Third test, the password is correct
        p = db.authenticate("tomcat", "password");
        Assert.assertTrue(p instanceof GenericPrincipal);
        GenericPrincipal gp = (GenericPrincipal) p;
        Assert.assertTrue(gp.hasRole("admin"));
        Assert.assertTrue(gp.hasRole("manager"));
        Assert.assertFalse(gp.hasRole("foo"));

        p = db.getPrincipal("tomcat");
        Assert.assertTrue(p instanceof GenericPrincipal);
        gp = (GenericPrincipal) p;
        Assert.assertEquals(2, gp.getRoles().length);

        List<String> roles = db.getRoles("tomcat");
        Assert.assertEquals(2, roles.size());

        p = db.getPrincipal("blabla");
        Assert.assertNull(p);

        p = db.getPrincipal("random");
        Assert.assertTrue(p instanceof GenericPrincipal);
        gp = (GenericPrincipal) p;
        Assert.assertEquals(0, gp.getRoles().length);
    }


    @Test
    public void testRealmWithoutRoleStore() throws Exception {
        db = createRealm(false);

        // Default strict mode with no role store. Authentication of a valid
        // user must succeed with an empty role list rather than fail.
        Principal p = db.authenticate("tomcat", "bar");
        Assert.assertNull(p);

        p = db.authenticate("tomcat", "password");
        Assert.assertTrue(p instanceof GenericPrincipal);
        GenericPrincipal gp = (GenericPrincipal) p;
        Assert.assertEquals(0, gp.getRoles().length);

        p = db.getPrincipal("tomcat");
        Assert.assertTrue(p instanceof GenericPrincipal);
        gp = (GenericPrincipal) p;
        Assert.assertEquals(0, gp.getRoles().length);

        List<String> roles = db.getRoles("tomcat");
        Assert.assertNotNull(roles);
        Assert.assertEquals(0, roles.size());

        // The user must still exist
        p = db.getPrincipal("blabla");
        Assert.assertNull(p);
    }


    /*
     * SPNEGO (and CLIENT-CERT) rely on getPrincipal(String) to confirm that the already authenticated user exists in
     * the Realm. A user that does not exist must not be authenticated.
     */
    @Test
    public void testSpnegoUnknownUser() throws Exception {
        db = createRealm(true);

        Principal p = db.authenticate(TesterJdbcDatabase.createGssName("blabla@EXAMPLE.COM"), null);
        Assert.assertNull(p);

        p = db.authenticate(TesterJdbcDatabase.createGssName("tomcat@EXAMPLE.COM"), null);
        Assert.assertTrue(p instanceof GenericPrincipal);
        Assert.assertEquals("tomcat", p.getName());
        Assert.assertTrue(((GenericPrincipal) p).hasRole("admin"));

        // Username only authentication uses the same lookup
        p = db.authenticate("blabla");
        Assert.assertNull(p);

        p = db.authenticate("tomcat");
        Assert.assertTrue(p instanceof GenericPrincipal);
    }


    @Test
    public void testGetPrincipalDatabaseUnavailable() throws Exception {
        db = createRealm(true);
        database.setAvailable(false);

        Principal p = db.getPrincipal("tomcat");
        Assert.assertNull(p);

        p = db.authenticate(TesterJdbcDatabase.createGssName("tomcat"), null);
        Assert.assertNull(p);

        p = db.authenticate("tomcat", "password");
        Assert.assertNull(p);
    }


    @Test
    public void testGetPrincipalUserLookupFailure() throws Exception {
        db = createRealm(true);
        database.setFailUserLookup(true);

        Principal p = db.getPrincipal("tomcat");
        Assert.assertNull(p);

        p = db.authenticate(TesterJdbcDatabase.createGssName("tomcat"), null);
        Assert.assertNull(p);
    }


    @Test
    public void testRoleLookupFailure() throws Exception {
        db = createRealm(true);
        database.setFailRoleLookup(true);

        Principal p = db.authenticate("tomcat", "password");
        Assert.assertNull(p);

        p = db.getPrincipal("tomcat");
        Assert.assertNull(p);

        p = db.authenticate(TesterJdbcDatabase.createGssName("tomcat"), null);
        Assert.assertNull(p);

        Assert.assertNull(db.getRoles("tomcat"));
    }


    private TesterJDBCRealm createRealm(boolean roleStore) throws LifecycleException {
        TesterJDBCRealm realm = new TesterJDBCRealm(database);
        realm.setContainer(new TesterContext());
        realm.setUserTable(TesterJdbcDatabase.USER_TABLE);
        realm.setUserNameCol(TesterJdbcDatabase.USER_NAME_COL);
        realm.setUserCredCol(TesterJdbcDatabase.USER_CRED_COL);
        if (roleStore) {
            realm.setUserRoleTable(TesterJdbcDatabase.USER_ROLE_TABLE);
            realm.setRoleNameCol(TesterJdbcDatabase.ROLE_NAME_COL);
        }
        realm.start();
        return realm;
    }


    private static class TesterJDBCRealm extends JDBCRealm {

        private final TesterJdbcDatabase database;

        TesterJDBCRealm(TesterJdbcDatabase database) {
            this.database = database;
        }

        @Override
        protected Connection open() throws SQLException {
            // Do nothing if there is a database connection already open
            if (dbConnection != null) {
                return dbConnection;
            }
            dbConnection = database.getConnection();
            dbConnection.setAutoCommit(false);
            return dbConnection;
        }
    }
}
