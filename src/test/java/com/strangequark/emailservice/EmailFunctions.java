

package com.strangequark.emailservice;

import com.microsoft.playwright.APIRequestContext;
import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.options.RequestOptions;
import com.strangequark.utility.AuthUtility;
import com.strangequark.authservice.AuthFunctions;
import com.strangequark.utility.EnvUtility;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashSet;

public class EmailFunctions {
    APIRequestContext apiRequestContext;
    AuthUtility authUtility;
    private final Set<String> createdTemplates = new LinkedHashSet<>();

    public static final String EMAIL_BASE_URL = EnvUtility.getEnvVar("EMAIL_BASE_URL");

    public EmailFunctions(APIRequestContext apiRequestContext) {
        this.apiRequestContext = apiRequestContext;
        this.authUtility = new AuthUtility(apiRequestContext);
    }

    public APIResponse healthcheck() {
        return apiRequestContext.get(EMAIL_BASE_URL + "/health");
    }

    public APIResponse sendEmail(String recipient, String sender, String body, String subject) {
        return sendEmail(recipient, sender, body, subject, (EnvUtility.isIntegrationEnabled("AUTH") ? authUtility.authenticateServiceAccount("auth") : null));
    }

    public APIResponse sendEmail(String recipient, String sender, String body, String subject, String accessToken) {
        Map<String, String> requestBody = new HashMap<>();
        requestBody.put("recipient", recipient);
        requestBody.put("sender", sender);
        requestBody.put("body", body);
        requestBody.put("subject", subject);

        return apiRequestContext.post(EMAIL_BASE_URL + "/send-email", authUtility.authorize(RequestOptions.create().setData(requestBody), accessToken)
        );
    }

    public APIResponse sendEmailWithoutAccess() {
        Map<String, String> requestBody = new HashMap<>();
        requestBody.put("recipient", "recipient@email.com");
        requestBody.put("sender", "sender@email.com");
        requestBody.put("body", "Test email");
        requestBody.put("subject", "Test subject");

        return apiRequestContext.post(EMAIL_BASE_URL + "/send-email", RequestOptions.create().setData(requestBody));
    }

    public APIResponse getTemplateEmail(String templateName) {
        Map<String, String> requestBody = new HashMap<>();
        requestBody.put("templateName", templateName);

        return apiRequestContext.post(EMAIL_BASE_URL + "/get-template-email", authUtility.authorize(RequestOptions.create().setData(requestBody), getInitialSuperAccessToken())
        );
    }

    public APIResponse getAllTemplateEmails() {
        return apiRequestContext.get(EMAIL_BASE_URL + "/get-all-template-emails", authUtility.authorize(RequestOptions.create(), getInitialSuperAccessToken())
        );
    }

    public APIResponse sendTemplateEmail(String recipient, String sender, boolean includeToken, String templateName,
                                         Map<String, String> templateVariables) {
        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("recipient", recipient);
        requestBody.put("sender", sender);
        requestBody.put("includeToken", includeToken);
        requestBody.put("templateName", templateName);
        requestBody.put("templateVariables", templateVariables);

        return apiRequestContext.post(EMAIL_BASE_URL + "/send-template-email", authUtility.authorize(RequestOptions.create().setData(requestBody), (EnvUtility.isIntegrationEnabled("AUTH") ? authUtility.authenticateServiceAccount("auth") : null))
        );
    }

    public APIResponse createTemplateEmail(String body, String subject, String templateName, String tokenPurpose) {
        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("body", body);
        requestBody.put("subject", subject);
        requestBody.put("templateName", templateName);
        requestBody.put("tokenPurpose", tokenPurpose);

        APIResponse response = apiRequestContext.post(EMAIL_BASE_URL + "/create-template-email", authUtility.authorize(RequestOptions.create().setData(requestBody), getInitialSuperAccessToken())
        );

        if(response.ok())
            createdTemplates.add(templateName);

        return response;
    }

    public APIResponse updateTemplateEmail(String body, String subject, String templateName) {
        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("body", body);
        requestBody.put("subject", subject);
        requestBody.put("templateName", templateName);

        return apiRequestContext.put(EMAIL_BASE_URL + "/update-template-email", authUtility.authorize(RequestOptions.create().setData(requestBody), getInitialSuperAccessToken())
        );
    }

    public APIResponse deleteTemplateEmail(String templateName) {
        Map<String, String> requestBody = new HashMap<>();
        requestBody.put("templateName", templateName);

        APIResponse response = apiRequestContext.delete(EMAIL_BASE_URL + "/delete-template-email", authUtility.authorize(RequestOptions.create().setData(requestBody), getInitialSuperAccessToken())
        );

        if(response.ok())
            createdTemplates.remove(templateName);

        return response;
    }

    public APIResponse sendEmailWithToken(String recipient, String sender, String body, String subject) {
        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("recipient", recipient);
        requestBody.put("sender", sender);
        requestBody.put("body", body);
        requestBody.put("subject", subject);
        requestBody.put("includeToken", true);

        return apiRequestContext.post(EMAIL_BASE_URL + "/send-email", authUtility.authorize(RequestOptions.create().setData(requestBody), (EnvUtility.isIntegrationEnabled("AUTH") ? authUtility.authenticateServiceAccount("auth") : null))
        );
    }

    private String getInitialSuperAccessToken() {
        return EnvUtility.isIntegrationEnabled("AUTH") ? new AuthFunctions(apiRequestContext).authenticateInitialSuperUser() : null;
    }

    public void cleanupCreatedResources() {
        java.util.List<org.junit.jupiter.api.function.Executable> cleanup = new java.util.ArrayList<>();

        for(String name : java.util.List.copyOf(createdTemplates))
            cleanup.add(() -> org.junit.jupiter.api.Assertions.assertTrue(deleteTemplateEmail(name).ok(),
                    "Cleanup failed for test email template: " + name));

        org.junit.jupiter.api.Assertions.assertAll("Test email template cleanup", cleanup);
    }

}
