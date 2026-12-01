

package com.strangequark.utility;

import com.microsoft.playwright.APIRequestContext;
import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.options.RequestOptions;
import com.strangequark.authservice.AuthFunctions;

import java.util.HashMap;
import java.util.Map;

public class AuthUtility {
    private final APIRequestContext apiRequestContext;

    public AuthUtility(APIRequestContext apiRequestContext) {
        this.apiRequestContext = apiRequestContext;
    }

    public String authenticateServiceAccount() {
        return authenticateServiceAccount("test");
    }

    public String authenticateServiceAccount(String clientId) {
        if(!EnvUtility.isIntegrationEnabled("AUTH"))
            throw new IllegalStateException("Auth integration is disabled; authentication should not be requested");

        Map<String, String> requestBody = new HashMap<>();
        requestBody.put("clientId", clientId);
        requestBody.put("clientPassword", getServiceSecret(clientId));

        APIResponse response = apiRequestContext.post(AuthFunctions.AUTH_BASE_URL + "/service-account/authenticate",
                RequestOptions.create().setData(requestBody));

        return new AuthFunctions(apiRequestContext).extractJwt(response);
    }

    public RequestOptions authorize(RequestOptions options) {
        if(EnvUtility.isIntegrationEnabled("AUTH"))
            options.setHeader("Authorization", "Bearer " + authenticateServiceAccount());

        return options;
    }

    public RequestOptions authorize(RequestOptions options, String accessToken) {
        if(accessToken != null)
            options.setHeader("Authorization", "Bearer " + accessToken);

        return options;
    }

    public String getInitialSuperUsername() {
        return EnvUtility.getEnvVar("INITIAL_SUPER_USERNAME");
    }

    public String getInitialSuperPassword() {
        return EnvUtility.getEnvVar("INITIAL_SUPER_PASSWORD");
    }

    public String getServiceSecret(String clientId) {
        if(clientId.equals("auth"))
            return EnvUtility.getEnvVar("SERVICE_SECRET_AUTH");

        if(clientId.equals("email"))
            return EnvUtility.getEnvVar("SERVICE_SECRET_EMAIL");

        return EnvUtility.getEnvVar("SERVICE_SECRET_TEST");
    }
}
