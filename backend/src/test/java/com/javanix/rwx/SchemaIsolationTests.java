package com.javanix.rwx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.javanix.rwx.media.common.MediaUrls;
import com.javanix.portal.testkit.Api;
import com.javanix.portal.testkit.PortalTestInfra;
import com.javanix.rwx.testkit.Items;
import com.javanix.rwx.testkit.TestInfra;
import com.javanix.rwx.testkit.TestUsers;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The app as a plain role in a schema other than public, the way an external Postgres is provisioned (docs/infra-contract.md 2.2): the database is owned by a separate admin role.
 * Own container and context: it must not share the superuser database of the other tests.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({PortalTestInfra.class, TestInfra.class})
class SchemaIsolationTests {

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static {
        POSTGRES.start();
        provision("create role rwx_app login password 'rwx_pw' nosuperuser nocreatedb nocreaterole",
                "create database rwx");
        // the database belongs to the admin role (the container's superuser); rwx_app owns only the schema rwx
        provisionInRwx("revoke all on schema public from public",
                "create schema rwx authorization rwx_app",
                "alter role rwx_app in database rwx set search_path = rwx");
    }

    private static String rwxUrl() {
        return POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/rwx");
    }

    private static void provision(String... statements) {
        run(POSTGRES.getJdbcUrl(), statements);
    }

    private static void provisionInRwx(String... statements) {
        run(rwxUrl(), statements);
    }

    private static void run(String url, String... statements) {
        try (var connection = DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
                var statement = connection.createStatement()) {
            for (var sql : statements) {
                statement.execute(sql);
            }
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", SchemaIsolationTests::rwxUrl);
        registry.add("spring.datasource.username", () -> "rwx_app");
        registry.add("spring.datasource.password", () -> "rwx_pw");
        registry.add("rwx.db.schema", () -> "rwx");
    }

    @Autowired Api api;
    @Autowired TestUsers users;
    @Autowired JdbcClient jdbc;

    private List<String> relationsIn(String schema) {
        return jdbc.sql("select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace "
                + "where n.nspname = ? and c.relkind in ('r', 'p', 'v', 'm', 'S', 'f') order by 1")
                .param(schema).query(String.class).list();
    }

    @Test
    void everythingLivesInTheConfiguredSchemaAndNothingInPublic() {
        assertThat(relationsIn("rwx")).containsExactly("books", "credentials", "flyway_schema_history", "licenses",
                "movies", "spring_session", "spring_session_attributes", "subscriptions", "user_default_sources",
                "user_settings", "user_source_keys", "users");
        assertThat(relationsIn("public")).isEmpty();
        assertThatThrownBy(() -> jdbc.sql("create table public.intruder (id int)").update())
                .rootCause().hasMessageContaining("permission denied for schema public");
        assertThat(jdbc.sql("select rolsuper from pg_roles where rolname = current_user").query(Boolean.class).single())
                .isFalse();
    }

    @Test
    void aSignInAndAWritePerModuleReachTheSchema() {
        var user = users.create();
        var body = "{\"id\":\"%s\",\"name\":\"Netflix\",\"renewalPattern\":\"monthly\",\"remindDays\":3,"
                + "\"expiryDate\":\"2026-03-15\"}";

        api.as(user).get("/api/v1/me").expect(200);
        Items.post(api.as(user), "/api/v1/books", UUID.randomUUID(), MediaUrls.draft("Dune")).expect(201);
        Items.post(api.as(user), "/api/v1/movies", UUID.randomUUID(), MediaUrls.draft("Solaris")).expect(201);
        api.as(user).send(HttpMethod.POST, "/api/v1/subscriptions", body.formatted(UUID.randomUUID())).expect(201);
        api.as(user).send(HttpMethod.POST, "/api/v1/licenses", body.formatted(UUID.randomUUID())).expect(201);

        for (var table : List.of("books", "movies", "subscriptions", "licenses")) {
            assertThat(jdbc.sql("select count(*) from rwx." + table + " where user_id = ?").param(user.id())
                    .query(Integer.class).single()).isEqualTo(1);
        }
        assertThat(relationsIn("public")).isEmpty();
    }

    @Test
    void aMissingSchemaFailsStartupInsteadOfCreatingObjectsInPublic() {
        // command-line arguments: default properties would lose against application.yaml
        var app = new SpringApplicationBuilder(RwxApplication.class).web(WebApplicationType.SERVLET);

        assertThatThrownBy(() -> app.run("--server.port=0", "--spring.datasource.url=" + rwxUrl(),
                "--spring.datasource.username=rwx_app", "--spring.datasource.password=rwx_pw", "--rwx.db.schema=absent"))
                .rootCause().hasMessageContaining("schema \"absent\" does not exist");
        assertThat(relationsIn("public")).isEmpty();
        assertThat(jdbc.sql("select count(*) from pg_namespace where nspname = 'absent'").query(Integer.class).single())
                .isZero();
    }
}
