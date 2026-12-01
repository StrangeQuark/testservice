package com.strangequark.loggerservice;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import com.microsoft.playwright.*;
import com.microsoft.playwright.options.RequestOptions;
import com.strangequark.authservice.AuthFunctions;
import com.strangequark.utility.EnvUtility;
import com.strangequark.utility.ExtentTestWatcher;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Tag("phase-three")
@ExtendWith(ExtentTestWatcher.class)
@EnabledIfEnvironmentVariable(named = "LOGGERSERVICE_INTEGRATION", matches = "true")
@EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
public class LoggerTraceTests {
    private Playwright playwright;
    private APIRequestContext request;
    private APIRequestContext searchRequest;
    private AuthFunctions auth;
    private String searchUrl;
    private String basicAuthorization;

    @BeforeEach
    public void beforeEach() {
        playwright = Playwright.create();
        request = playwright.request().newContext();
        searchRequest = playwright.request().newContext(new APIRequest.NewContextOptions().setIgnoreHTTPSErrors(true));
        auth = new AuthFunctions(request);
        searchUrl = EnvUtility.getEnvVar("OPENSEARCH_BASE_URL") + "/docker-logs/_search";
        basicAuthorization = "Basic " + Base64.getEncoder().encodeToString((EnvUtility.getEnvVar("OPENSEARCH_USERNAME")
                + ":" + EnvUtility.getEnvVar("OPENSEARCH_PASSWORD")).getBytes(StandardCharsets.UTF_8));
    }

    @AfterEach
    public void afterEach() {
        try {
            auth.cleanupCreatedResources();
        } finally {
            searchRequest.dispose();
            request.dispose();
            playwright.close();
        }
    }

    @Test
    public void authenticationFailureIsIndexedWithItsTraceIdTest() throws Exception {
        String traceId = UUID.randomUUID().toString().replace("-", "");
        APIResponse response = request.post(AuthFunctions.AUTH_BASE_URL + "/authenticate", RequestOptions.create()
                .setHeader("traceparent", "00-" + traceId + "-00f067aa0ba902b7-01")
                .setData(Map.of("username", "missing_" + UUID.randomUUID(), "password", "invalid-password")));
        assertEquals(401, response.status());
        assertEquals(traceId, response.headers().get("x-trace-id"));
        awaitLogs(traceId, Set.of("authservice"));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "GATEWAYSERVICE_INTEGRATION", matches = "true")
    @EnabledIfEnvironmentVariable(named = "TELEMETRYSERVICE_INTEGRATION", matches = "true")
    public void traceFlowsThroughGatewayAuthAndKafkaIntoIndexedLogsTest() throws Exception {
        String username = "phase_three_" + UUID.randomUUID();
        String password = "testPassword123!";
        auth.registerEnableAuthenticateAccess(username, username + "@test.invalid", password);
        String traceId = UUID.randomUUID().toString().replace("-", "");
        APIResponse response = request.post(EnvUtility.getEnvVar("GATEWAY_BASE_URL") + "/api/auth/authenticate",
                RequestOptions.create().setHeader("traceparent", "00-" + traceId + "-00f067aa0ba902b7-01")
                        .setData(Map.of("username", username, "password", password)));
        assertEquals(200, response.status());
        assertEquals(traceId, response.headers().get("x-trace-id"));
        awaitLogs(traceId, Set.of("authservice", "telemetryservice"));
    }

    private void awaitLogs(String traceId, Set<String> expectedServices) throws Exception {
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(30).toNanos();
        Set<String> found = new HashSet<>();
        while(System.nanoTime() < deadline) {
            APIResponse response = searchRequest.post(searchUrl, RequestOptions.create()
                    .setHeader("Authorization", basicAuthorization)
                    .setData(Map.of("size", 100, "query", Map.of("term", Map.of("traceId", traceId)))));
            assertTrue(response.status() == 200 || response.status() == 404, "OpenSearch search failed; verify test connectivity and credentials");
            if(response.status() == 200) {
                JsonArray hits = JsonParser.parseString(response.text()).getAsJsonObject()
                        .getAsJsonObject("hits").getAsJsonArray("hits");
                for(var hit : hits) {
                    var source = hit.getAsJsonObject().getAsJsonObject("_source");
                    assertEquals(traceId, source.get("traceId").getAsString());
                    assertTrue(source.has("spanId") && source.get("spanId").getAsString().matches("[0-9a-f]{16}"), "Indexed structured logs must include a span ID");
                    found.add(source.get("serviceName").getAsString());
                }
                if(found.containsAll(expectedServices))
                    return;
            }
            Thread.sleep(250);
        }
        fail("Timed out waiting for indexed logs from " + expectedServices + "; observed " + found);
    }
}
