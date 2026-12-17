/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.catalina.valves;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.junit.Assert;
import org.junit.Test;

import org.apache.catalina.Context;
import org.apache.catalina.core.StandardHost;
import org.apache.catalina.startup.Tomcat;
import org.apache.catalina.startup.TomcatBaseTest;
import org.apache.tomcat.util.buf.ByteChunk;

public class TestJsonErrorReportValve extends TomcatBaseTest {

    @Test
    public void testMessageIsEscaped() throws Exception {
        // Attempt to inject an additional property into the JSON document
        String message = "x\", \"injected\": \"pwned\\\n";

        ByteChunk res = doRequest(message);
        String body = res.toString();

        Assert.assertNotNull(body);
        Assert.assertFalse(body, body.contains("\"injected\""));
        Assert.assertTrue(body, body.contains(
                "\"message\": \"x\\u0022, \\u0022injected\\u0022: \\u0022pwned\\u005C\\u000A\""));
    }


    @Test
    public void testNoMessage() throws Exception {
        ByteChunk res = doRequest(null);
        String body = res.toString();

        Assert.assertNotNull(body);
        Assert.assertTrue(body, body.contains("\"message\": \"\""));
    }


    private ByteChunk doRequest(String message) throws Exception {
        Tomcat tomcat = getTomcatInstance();
        ((StandardHost) tomcat.getHost()).setErrorReportValveClass(JsonErrorReportValve.class.getName());

        // No file system docBase required
        Context ctx = tomcat.addContext("", null);

        Tomcat.addServlet(ctx, "error", new ErrorServlet(message));
        ctx.addServletMappingDecoded("/", "error");

        tomcat.start();

        ByteChunk res = new ByteChunk();
        res.setCharset(StandardCharsets.UTF_8);
        int rc = getUrl("http://localhost:" + getPort(), res, null);

        Assert.assertEquals(HttpServletResponse.SC_BAD_REQUEST, rc);
        return res;
    }


    private static final class ErrorServlet extends HttpServlet {

        private static final long serialVersionUID = 1L;

        private final String message;

        private ErrorServlet(String message) {
            this.message = message;
        }

        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse resp)
                throws ServletException, IOException {
            if (message == null) {
                resp.sendError(HttpServletResponse.SC_BAD_REQUEST);
            } else {
                resp.sendError(HttpServletResponse.SC_BAD_REQUEST, message);
            }
        }
    }
}
