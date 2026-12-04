package com.javanix.rwx;

import static org.assertj.core.api.Assertions.assertThat;

import tools.jackson.databind.json.JsonMapper;
import com.javanix.portal.testkit.OidcStub;
import com.javanix.rwx.testkit.TestInfra;
import com.javanix.portal.testkit.PortalTestInfra;
import com.javanix.portal.testkit.TestPostgres;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

/** The chart's setup: actuator on its own port (a random one here), structured JSON logs on stdout. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.server.port=0", "logging.structured.format.console=ecs"})
@AutoConfigureMockMvc // TestInfra's Api needs a MockMvc bean
@Import({PortalTestInfra.class, TestInfra.class, TestPostgres.class})
@ExtendWith(OutputCaptureExtension.class)
class ManagementPortTests {

    private final HttpClient http = HttpClient.newHttpClient();

    @Autowired OidcStub idp;
    @LocalServerPort int appPort;
    @LocalManagementPort int managementPort;

    private HttpResponse<String> get(int port, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void applicationPortServesNoActuator() throws Exception {
        for (var path : new String[] {"/actuator/health", "/actuator/health/liveness", "/actuator/info",
                "/actuator/prometheus"}) {
            var response = get(appPort, path);
            assertThat(response.statusCode()).as(path).isEqualTo(404);
            assertThat(response.headers().firstValue("Content-Type").orElse("")).as(path).startsWith("application/problem+json");
        }
    }

    @Test
    void managementPortServesProbesInfoAndMetricsWithoutSession() throws Exception {
        for (var probe : new String[] {"", "/liveness", "/readiness"}) {
            var response = get(managementPort, "/actuator/health" + probe);
            assertThat(response.statusCode()).as(probe).isEqualTo(200);
            assertThat(response.body()).contains("\"status\":\"UP\"");
        }
        var info = get(managementPort, "/actuator/info");
        assertThat(info.statusCode()).isEqualTo(200);
        assertThat(info.body()).contains("\"version\":\"" + System.getProperty("expected.version") + "\"",
                "\"commit\":\"" + System.getProperty("expected.commit") + "\"", "\"time\"");

        var metrics = get(managementPort, "/actuator/prometheus");
        assertThat(metrics.statusCode()).isEqualTo(200);
        assertThat(metrics.body()).containsPattern("jvm_memory_used_bytes\\{.*application=\"rwx\".*version=\"[^\"]+\"");
    }

    @Test
    void managementPortDoesNotServeTheApi() throws Exception {
        // the management context has no controllers; the application chain still answers anonymous calls with 401
        assertThat(get(managementPort, "/api/v1/me").statusCode()).isEqualTo(401);
        assertThat(get(managementPort, "/actuator/env").statusCode()).isEqualTo(404);
    }

    @Test
    void everyStdoutLineIsAJsonObject(CapturedOutput output) throws Exception {
        // a failed login callback logs a warning from a request thread
        get(appPort, "/api/v1/auth/oidc/callback?code=x&state=y");

        var lines = output.getOut().lines().filter(line -> !line.isBlank()).toList();
        assertThat(lines).anyMatch(line -> line.contains("Login failed"));
        var mapper = JsonMapper.builder().build();
        for (var line : lines) {
            assertThat(mapper.readTree(line).isObject()).as(line).isTrue();
        }
    }

    @Test
    void redirectUrisFollowTheForwardedHeadersBehindTheProxy() throws Exception {
        var origin = "https://rwx.example.com";
        var start = send("GET", "/oauth2/authorization/idp", null, null);
        // Spring Framework 7.1 (Boot 4.2) answers sendRedirect behind the forwarded-header filter with 303; a browser follows both
        assertThat(start.statusCode()).isIn(302, 303);
        var location = start.headers().firstValue("Location").orElseThrow();
        var query = UriComponentsBuilder.fromUriString(location).build().getQueryParams();
        assertThat(decode(query.getFirst("redirect_uri"))).isEqualTo(origin + "/api/v1/auth/oidc/callback");

        // the stub only accepts the code if the exchange repeats the redirect_uri of the authorization request
        idp.issueCode("fwd", location, c -> c.subject("fwd-sub"));
        var preAuth = cookie(start, "SESSION");
        var callback = send("GET", "/api/v1/auth/oidc/callback?code=fwd&state=" + query.getFirst("state"), preAuth, null);
        // Boot 4.2 sends relative redirects by default (server.tomcat.servlet.use-relative-redirects): the browser resolves
        // the Location against the public origin; an absolute one built from the forwarded headers is equally right
        assertThat(callback.headers().firstValue("Location").orElseThrow()).isIn("/", origin + "/");
        var session = cookie(callback, "SESSION");

        var csrf = cookie(send("GET", "/", null, null), "XSRF-TOKEN");
        var logout = send("POST", "/api/v1/auth/logout", session + "; " + csrf,
                csrf.substring("XSRF-TOKEN=".length()));
        assertThat(logout.statusCode()).isEqualTo(200);
        var redirectUrl = UriComponentsBuilder.fromUriString(JsonMapper.builder().build().readTree(logout.body())
                .get("redirectUrl").asString()).build().getQueryParams();
        assertThat(decode(redirectUrl.getFirst("post_logout_redirect_uri"))).isEqualTo(origin + "/");
    }

    @Test
    void behindAProxyThatTerminatesHttpsTheCookiesAreSecure() throws Exception {
        var start = send("GET", "/oauth2/authorization/idp", null, null);
        var location = start.headers().firstValue("Location").orElseThrow();
        var state = UriComponentsBuilder.fromUriString(location).build().getQueryParams().getFirst("state");
        assertThat(setCookie(start, "SESSION")).contains("Secure", "HttpOnly", "SameSite=Lax");

        idp.issueCode("secure-1", location, c -> c.subject("secure-sub"));
        var callback = send("GET", "/api/v1/auth/oidc/callback?code=secure-1&state=" + state,
                cookie(start, "SESSION"), null);
        assertThat(callback.statusCode()).isIn(302, 303);
        assertThat(setCookie(callback, "SESSION")).contains("Secure", "HttpOnly", "SameSite=Lax", "Max-Age=2592000");

        // a real server renders the SameSite of the CSRF cookie too, and the script must still be able to read it
        var csrf = setCookie(send("GET", "/", null, null), "XSRF-TOKEN");
        assertThat(csrf).contains("Secure", "SameSite=Lax").doesNotContain("HttpOnly");
    }

    private HttpResponse<String> send(String method, String path, String cookies, String csrfToken) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + appPort + path))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .header("X-Forwarded-Proto", "https").header("X-Forwarded-Host", "rwx.example.com");
        if (cookies != null) {
            request.header("Cookie", cookies);
        }
        if (csrfToken != null) {
            request.header("X-XSRF-TOKEN", csrfToken);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** {@code name=value} of the Set-Cookie header for the name. */
    private static String cookie(HttpResponse<?> response, String name) {
        return response.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith(name + "="))
                .map(c -> c.substring(0, c.indexOf(';'))).findFirst().orElseThrow();
    }

    /** The whole Set-Cookie header (attributes included) for the name. */
    private static String setCookie(HttpResponse<?> response, String name) {
        return response.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith(name + "="))
                .findFirst().orElseThrow();
    }

    private static String decode(String value) {
        return UriUtils.decode(value, StandardCharsets.UTF_8);
    }
}
