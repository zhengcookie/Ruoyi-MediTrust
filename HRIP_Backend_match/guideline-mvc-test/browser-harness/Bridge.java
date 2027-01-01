package com.ruoyi.test;

import com.sun.net.httpserver.HttpServer;
import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import java.net.InetSocketAddress;
import java.util.Collections;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;

public class Bridge {
  public static void main(String[] args) throws Exception {
    AnnotationConfigWebApplicationContext context = new AnnotationConfigWebApplicationContext();
    context.setServletContext(new MockServletContext());
    context.register(GuidelineMvcTest.TestContext.class);
    context.refresh();
    MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", Integer.parseInt(args[0])), 0);
    server.createContext("/medical/guidelines", exchange -> {
      try {
        String roleKey = exchange.getRequestHeaders().getFirst("X-Test-Role");
        if (!"admin".equals(roleKey) && !"doctor".equals(roleKey) && !"patient".equals(roleKey)) {
          exchange.sendResponseHeaders(400, -1); return;
        }
        SysRole role = new SysRole(); role.setRoleKey(roleKey); role.setStatus("0");
        SysUser user = new SysUser(); user.setRoles(Collections.singletonList(role));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(new LoginUser(user, Collections.emptySet()), null, Collections.emptyList()));
        byte[] content = exchange.getRequestBody().readAllBytes();
        org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request = MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(exchange.getRequestMethod()), exchange.getRequestURI().getPath()).contentType("application/json").content(content);
        org.springframework.mock.web.MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
        byte[] body = response.getContentAsByteArray();
        if (response.getContentType() != null) exchange.getResponseHeaders().set("Content-Type", response.getContentType());
        exchange.sendResponseHeaders(response.getStatus(), body.length == 0 ? -1 : body.length);
        if (body.length != 0) exchange.getResponseBody().write(body);
      } catch (Exception e) { e.printStackTrace(); exchange.sendResponseHeaders(500, -1); }
      finally { SecurityContextHolder.clearContext(); exchange.close(); }
    });
    Runtime.getRuntime().addShutdownHook(new Thread(() -> { server.stop(0); context.close(); }));
    server.start();
    System.out.println("TEST ONLY; NO REAL AUTHENTICATION; port=" + server.getAddress().getPort());
  }
}
