package com.javanix.rwx;

import static org.assertj.core.api.Assertions.assertThat;

import tools.jackson.databind.json.JsonMapper;
import com.javanix.rwx.testkit.TestInfra;
import com.javanix.rwx.testkit.TestPostgres;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/** The chart's setup: actuator on its own port (a random one here), structured JSON logs on stdout. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.server.port=0", "logging.structured.format.console=ecs"})
@AutoConfigureMockMvc // TestInfra's Api needs a MockMvc bean
@Import({TestInfra.class, TestPostgres.class})
@ExtendWith(OutputCaptureExtension.class)
class ManagementPortTests {

    private final HttpClient http = HttpClient.newHttpClient();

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
        get(appPort, "/api/v1/auth/github/callback?code=x&state=y");

        var lines = output.getOut().lines().filter(line -> !line.isBlank()).toList();
        assertThat(lines).anyMatch(line -> line.contains("Login failed"));
        var mapper = JsonMapper.builder().build();
        for (var line : lines) {
            assertThat(mapper.readTree(line).isObject()).as(line).isTrue();
        }
    }
}
