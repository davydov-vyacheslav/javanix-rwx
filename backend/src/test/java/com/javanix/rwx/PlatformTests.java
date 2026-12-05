package com.javanix.rwx;

import static org.assertj.core.api.Assertions.assertThat;

import com.javanix.portal.testkit.Api;
import com.javanix.rwx.testkit.IntegrationTest;
import com.javanix.rwx.testkit.TestUsers;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.flywaydb.core.Flyway;

import org.springframework.modulith.core.ApplicationModules;

/** Schema, static assets, probes and module boundaries. SPA fixture: src/test/resources/static/index.html. */
@IntegrationTest
class PlatformTests {

    @Autowired Api api;
    @Autowired TestUsers users;
    @Autowired Flyway flyway;
    @Autowired DataSource dataSource;

    @Test
    void modulesAreWellFormed() {
        ApplicationModules.of(RwxApplication.class).verify();
    }

    // a loaded context also means ddl-auto=validate passed
    @Test
    void baselineMigrationAndSessionTablesExist() throws Exception {
        var current = flyway.info().current();
        assertThat(current.getVersion().getVersion()).isEqualTo("001");
        assertThat(current.getState().isApplied()).isTrue();
        assertThat(current.getState().isFailed()).isFalse();

        try (var connection = dataSource.getConnection()) {
            for (var table : new String[] {"spring_session", "spring_session_attributes"}) {
                try (var found = connection.getMetaData().getTables(connection.getCatalog(), connection.getSchema(), table, null)) {
                    assertThat(found.next()).as(table).isTrue();
                }
            }
        }
    }

    // an idle app holds one connection (the Hikari default would keep the whole pool open)
    @Test
    void idleConnectionsShrinkToOne(@Autowired com.zaxxer.hikari.HikariDataSource hikari) {
        assertThat(hikari.getMinimumIdle()).isEqualTo(1);
    }

    @Test
    void v001SessionDdlMatchesSpringSessionJdbc() throws Exception {
        var v001 = normalize(read("db/migration/V001__initial_schema.sql"));
        for (var statement : normalize(read("org/springframework/session/jdbc/schema-postgresql.sql")).split(";")) {
            assertThat(v001).contains(statement.strip());
        }
    }

    @Test
    void unknownApiPathIsProblem404() {
        api.as(users.create()).get("/api/v1/nope").expectProblem(404, null);
    }

    @Test
    void spaFallbackServesIndexHtml() {
        var deepLink = api.get("/media/42").expect(200);
        assertThat(deepLink.header("Cache-Control")).isEqualTo("no-cache");
        assertThat(deepLink.body()).contains("rwx test");
        assertThat(api.get("/index.html").expect(200).body()).contains("rwx test");
        // Boot forwards "/" to index.html; MockMvc does not follow forwards
        assertThat(api.get("/").expect(200).raw().getForwardedUrl()).isEqualTo("index.html");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/sw.js", "/manifest.webmanifest", "/icon.svg"})
    void pwaFilesAreServedUnauthenticatedAndRevalidated(String path) {
        var response = api.get(path).expect(200);
        assertThat(response.header("Cache-Control")).isEqualTo("no-cache");
        assertThat(response.body()).doesNotContain("rwx test");
    }

    @Test
    void oauthPathsAreNotTheSpaFallback() {
        // answered by Spring Security (redirect to the IdP), never index.html
        assertThat(api.get("/oauth2/authorization/idp").raw().getStatus()).isEqualTo(302);
    }

    @Test
    void contentSecurityPolicyIsOnPagesApiAndNotFound() {
        var user = api.as(users.create());
        // the library writes the sources of a directive in its own order: compare directives and source sets
        var covers = Set.of("https://covers.openlibrary.org", "https://archive.org", "https://*.archive.org",
                "https://image.tmdb.org");
        var portal = "https://auth.example.com";
        var expected = Map.ofEntries(
                Map.entry("default-src", Set.of("'self'")),
                Map.entry("script-src", Set.of("'self'")),
                Map.entry("style-src", Set.of("'self'", "'unsafe-inline'")),
                Map.entry("img-src", union(Set.of("'self'", "data:", "https://avatars.githubusercontent.com", portal), covers)),
                Map.entry("font-src", Set.of("'self'", "data:")),
                // the service worker fetches the covers: fetch() is checked against connect-src, not img-src
                Map.entry("connect-src", union(Set.of("'self'", portal), covers)),
                Map.entry("worker-src", Set.of("'self'")),
                Map.entry("manifest-src", Set.of("'self'")),
                Map.entry("object-src", Set.of("'none'")),
                Map.entry("base-uri", Set.of("'self'")),
                Map.entry("form-action", Set.of("'self'")),
                Map.entry("frame-ancestors", Set.of("'none'")));
        for (var response : new Api.Res[] {api.get("/media/42"), user.get("/api/v1/me"), user.get("/api/v1/nope")}) {
            assertThat(directives(response.header("Content-Security-Policy"))).isEqualTo(expected);
            assertThat(response.header("Referrer-Policy")).isEqualTo("no-referrer");
        }
    }

    private static Map<String, Set<String>> directives(String policy) {
        var result = new java.util.HashMap<String, Set<String>>();
        for (var directive : policy.split(";")) {
            var parts = directive.strip().split("\\s+");
            result.put(parts[0], new java.util.HashSet<>(java.util.Arrays.asList(parts).subList(1, parts.length)));
        }
        return result;
    }

    private static Set<String> union(Set<String> a, Set<String> b) {
        var all = new java.util.HashSet<>(a);
        all.addAll(b);
        return all;
    }

    @Test
    void thePolicyAllowsNoInlineOrRemoteScripts() {
        var directives = java.util.Arrays.stream(api.get("/").header("Content-Security-Policy").split(";"))
                .map(String::strip).toList();
        assertThat(directives).contains("script-src 'self'");
        assertThat(directives).noneMatch(d -> d.startsWith("script-src") && !d.equals("script-src 'self'"));
        assertThat(String.join(";", directives)).doesNotContain("unsafe-eval");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/liveness", "/readiness"})
    void healthProbesArePublicAndUp(String probe) {
        assertThat(api.get("/actuator/health" + probe).expect(200).<String>json("$.status")).isEqualTo("UP");
    }

    // no management port in this context: the rest of the actuator stays on the app port, behind the session
    @ParameterizedTest
    @ValueSource(strings = {"/actuator/info", "/actuator/prometheus"})
    void otherActuatorEndpointsNeedASessionWithoutManagementPort(String path) {
        api.get(path).expectProblem(401, "unauthorized");
        api.as(users.create()).get(path).expect(200);
    }

    @Test
    void csrfCookieIsReadableByScript() {
        var cookie = api.get("/").cookie("XSRF-TOKEN");
        assertThat(cookie).isNotNull();
        assertThat(cookie.isHttpOnly()).isFalse();
    }

    private static String read(String path) throws Exception {
        return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
    }

    private static String normalize(String sql) {
        return Pattern.compile("--[^\\n]*").matcher(sql).replaceAll("").replaceAll("\\s+", " ")
                .replace("( ", "(").replace(" )", ")").toLowerCase();
    }
}
