

package com.strangequark.telemetryservice;

import com.microsoft.playwright.APIRequestContext;
import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.options.RequestOptions;
import com.strangequark.utility.EnvUtility;
import com.strangequark.utility.AuthUtility;

import java.util.HashMap;
import java.util.Map;

public class TelemetryFunctions {
    public static final String TELEMETRY_BASE_URL = EnvUtility.getEnvVar("TELEMETRY_BASE_URL");

    private final APIRequestContext apiRequestContext;

    public TelemetryFunctions(APIRequestContext apiRequestContext) {
        this.apiRequestContext = apiRequestContext;
    }

    public APIResponse healthcheck() {
        return apiRequestContext.get(TELEMETRY_BASE_URL + "/health");
    }

    public APIResponse getEventsWithoutAccess() {
        return apiRequestContext.get(TELEMETRY_BASE_URL + "/get-events?eventType=test");
    }

    public APIResponse getEvents(String accessToken) {
        return getEvents("test", accessToken);
    }

    public APIResponse getEvents(String eventType, String accessToken) {
        return apiRequestContext.get(TELEMETRY_BASE_URL + "/get-events?eventType=" + eventType, new AuthUtility(apiRequestContext).authorize(RequestOptions.create(), accessToken)
        );
    }

    public APIResponse createEvent(String serviceName, String eventType, String id, String timestamp, String accessToken) {
        Map<String, String> requestBody = new HashMap<>();
        requestBody.put("serviceName", serviceName);
        requestBody.put("eventType", eventType);
        requestBody.put("id", id);
        requestBody.put("timestamp", timestamp);

        return apiRequestContext.post(TELEMETRY_BASE_URL + "/create-event", new AuthUtility(apiRequestContext).authorize(RequestOptions.create()
                .setData(requestBody), accessToken)
        );
    }
}
