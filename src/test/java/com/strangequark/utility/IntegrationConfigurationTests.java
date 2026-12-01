package com.strangequark.utility;

import com.microsoft.playwright.APIRequestContext;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.RequestOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.net.URI;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(ExtentTestWatcher.class)
public class IntegrationConfigurationTests {
    @Test
    public void selectedServicesAreReachableTest() {
        Map<String, String> services = Map.of(
                "AUTH", "AUTH_BASE_URL",
                "EMAIL", "EMAIL_BASE_URL",
                "FILE", "FILE_BASE_URL",
                "VAULT", "VAULT_BASE_URL",
                "TELEMETRY", "TELEMETRY_BASE_URL",
                "GATEWAY", "GATEWAY_BASE_URL",
                "REACT", "REACT_BASE_URL",
                "VPN", "VPN_BASE_URL",
                "LOGGER", "LOGGER_BASE_URL"
        );

        boolean selected = false;

        try(Playwright playwright = Playwright.create()) {
            APIRequestContext request = playwright.request().newContext();

            try {
                for(var service : services.entrySet()) {
                    boolean enabled = EnvUtility.isIntegrationEnabled(service.getKey());
                    ExtentTestWatcher.getCurrentTest().info(service.getKey() + " integration: " + enabled);

                    if(!enabled)
                        continue;

                    selected = true;
                    String url = EnvUtility.getEnvVar(service.getValue());
                    URI uri = URI.create(url);
                    assertTrue("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()),
                            service.getValue() + " must use HTTP or HTTPS");
                    assertNotNull(uri.getHost(), service.getValue() + " must contain a host");

                    String health = service.getKey().equals("REACT") ? url
                            : service.getKey().equals("GATEWAY") ? url + "/api/gateway/health" : url + "/health";
                    var response = request.get(health, RequestOptions.create().setTimeout(5000));
                    assertEquals(200, response.status(), service.getKey() + " is enabled but not healthy");
                }

                if(EnvUtility.isIntegrationEnabled("AUTH")) {
                    EnvUtility.getEnvVar("SERVICE_SECRET_TEST");
                    EnvUtility.getEnvVar("INITIAL_SUPER_USERNAME");
                    EnvUtility.getEnvVar("INITIAL_SUPER_PASSWORD");
                }

                if(!selected)
                    ExtentTestWatcher.getCurrentTest().info("No integrations selected; no service functionality is exercised.");
            } finally {
                request.dispose();
            }
        }
    }
}
