

package com.strangequark.fileservice;

import com.microsoft.playwright.APIRequestContext;
import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.options.FormData;
import com.microsoft.playwright.options.RequestOptions;
import com.strangequark.authservice.AuthFunctions;
import com.strangequark.utility.AuthUtility;
import com.strangequark.utility.EnvUtility;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashSet;

public class FileFunctions {
    APIRequestContext apiRequestContext;
    AuthFunctions authFunctions;
    AuthUtility authUtility;
    private final Set<String> createdResources = new LinkedHashSet<>();

    public String testUsername;
    public String testEmail;
    public String testPassword;

    public static final String FILE_BASE_URL = EnvUtility.getEnvVar("FILE_BASE_URL");
    public static final String GATEWAY_BASE_URL = EnvUtility.isIntegrationEnabled("GATEWAY") ? EnvUtility.getEnvVar("GATEWAY_BASE_URL") : "";

    public FileFunctions(APIRequestContext apiRequestContext) {
        this.apiRequestContext = apiRequestContext;
        this.authUtility = new AuthUtility(apiRequestContext);
    }

    public FileFunctions(APIRequestContext apiRequestContext, AuthFunctions authFunctions) {
        this(apiRequestContext);
        this.authFunctions = authFunctions;
        this.authUtility = new AuthUtility(apiRequestContext);
    }

    public APIResponse healthcheck() {
        return apiRequestContext.get(FILE_BASE_URL + "/health");
    }

    public APIResponse createCollection(String testCollectionName) {
        Map<String, String> requestBody = new HashMap<>();
        requestBody.put("collectionName", testCollectionName);

        APIResponse response = apiRequestContext.post(FILE_BASE_URL + "/new-collection", authUtility.authorize(RequestOptions.create().setData(requestBody))
        );

        if(response.ok())
            createdResources.add(testCollectionName);

        return response;
    }

    public APIResponse getAllCollections() {
        return getAllCollections(authUtility.authenticateServiceAccount());
    }

    public APIResponse getAllCollections(String accessToken) {
        return apiRequestContext.get(FILE_BASE_URL + "/get-all-collections", RequestOptions.create()
                .setHeader("Authorization", "Bearer " + accessToken)
        );
    }

    public APIResponse getAllCollectionsWithoutAccess() {
        return apiRequestContext.get(FILE_BASE_URL + "/get-all-collections");
    }

    public APIResponse deleteCollection(String testCollectionName) {
        Map<String, String> requestBody = new HashMap<>();
        requestBody.put("collectionName", testCollectionName);

        APIResponse response = apiRequestContext.delete(FILE_BASE_URL + "/delete-collection", authUtility.authorize(RequestOptions.create().setData(requestBody))
        );

        if(response.ok())
            createdResources.remove(testCollectionName);

        return response;
    }

    public APIResponse upload(String testCollectionName, String uploadFileName) {
        try {
            Path filePath = Paths.get(getClass().getClassLoader().getResource("fileserviceTestFiles/" + uploadFileName).toURI());
            FormData formData = FormData.create().set("file", filePath).set("collectionName", testCollectionName);

            return apiRequestContext.post(FILE_BASE_URL + "/upload", authUtility.authorize(RequestOptions.create().setMultipart(formData))
            );
        } catch (URISyntaxException ex) {
            throw new RuntimeException("Failed to load test file from resources", ex);
        }
    }

    public APIResponse folderOperation(String collectionName, String folderPath, String operation) {
        RequestOptions options = authUtility.authorize(RequestOptions.create().setData(
                Map.of("collectionName", collectionName, "folderPath", folderPath)));
        return operation.equals("delete-folder")
                ? apiRequestContext.delete(FILE_BASE_URL + "/" + operation, options)
                : apiRequestContext.post(FILE_BASE_URL + "/" + operation, options);
    }

    public APIResponse uploadNested(String collectionName, String relativePath) throws Exception {
        Path file = Paths.get(getClass().getClassLoader().getResource("fileserviceTestFiles/testUploadFile.txt").toURI());
        return apiRequestContext.post(FILE_BASE_URL + "/upload", authUtility.authorize(RequestOptions.create()
                .setMultipart(FormData.create().set("file", file).set("collectionName", collectionName)
                        .set("relativePath", relativePath))));
    }

    public APIResponse delete(String testCollectionName) {
        Map<String, String> requestBody = new HashMap<>();
        requestBody.put("collectionName", testCollectionName);
        requestBody.put("fileName", "testUploadFile.txt");

        return apiRequestContext.delete(FILE_BASE_URL + "/delete", authUtility.authorize(RequestOptions.create().setData(requestBody))
        );
    }

    public APIResponse getAllFiles(String testCollectionName) {
        Map<String, String> requestBody = new HashMap<>();
        requestBody.put("collectionName", testCollectionName);

        return apiRequestContext.post(FILE_BASE_URL + "/get-all", authUtility.authorize(RequestOptions.create().setData(requestBody))
        );
    }

    public APIResponse downloadFile(String testCollectionName, String fileName) {
        Map<String, String> requestBody = new HashMap<>();
        requestBody.put("collectionName", testCollectionName);
        requestBody.put("fileName", fileName);

        return apiRequestContext.post(FILE_BASE_URL + "/download", authUtility.authorize(RequestOptions.create().setData(requestBody))
        );
    }

    public APIResponse streamFile(String testCollectionName, String fileName, String range) {
        return apiRequestContext.get(FILE_BASE_URL + "/stream?collectionName=" + testCollectionName + "&fileName=" + fileName, authUtility.authorize(RequestOptions.create())
                .setHeader("Range", range)
        );
    }

    public APIResponse streamFileThroughGateway(String testCollectionName, String fileName, String range) {
        return apiRequestContext.get(GATEWAY_BASE_URL + "/api/file/stream?collectionName=" + testCollectionName + "&fileName=" + fileName, authUtility.authorize(RequestOptions.create())
                .setHeader("Origin", "http://localhost:6080")
                .setHeader("Range", range)
        );
    }

    public APIResponse preflightThroughGateway(String testCollectionName, String fileName, String origin) {
        return apiRequestContext.fetch(GATEWAY_BASE_URL + "/api/file/stream?collectionName=" + testCollectionName + "&fileName=" + fileName, RequestOptions.create()
                .setMethod("OPTIONS")
                .setHeader("Origin", origin)
                .setHeader("Access-Control-Request-Method", "GET")
                .setHeader("Access-Control-Request-Headers", "authorization,range")
        );
    }


    public APIResponse getCurrentUserRole(String testCollectionName) {
        Map<String, String> requestBody = new HashMap<>();
        requestBody.put("collectionName", testCollectionName);

        return apiRequestContext.post(FILE_BASE_URL + "/get-current-user-role", authUtility.authorize(RequestOptions.create().setData(requestBody))
        );
    }

    public APIResponse getUsersByCollection(String testCollectionName) {
        Map<String, String> requestBody = new HashMap<>();
        requestBody.put("collectionName", testCollectionName);

        return apiRequestContext.post(FILE_BASE_URL + "/get-users-by-collection", authUtility.authorize(RequestOptions.create().setData(requestBody))
        );
    }

    public APIResponse getAllRoles() {
        return apiRequestContext.get(FILE_BASE_URL + "/get-all-roles", authUtility.authorize(RequestOptions.create())
        );
    }

    public APIResponse addUserToCollection(String testCollectionName) {
        Map<String, String> requestBody = new HashMap<>();
        requestBody.put("collectionName", testCollectionName);
        requestBody.put("username", testUsername);
        requestBody.put("role", "READ_WRITE");

        return apiRequestContext.post(FILE_BASE_URL + "/add-user-to-collection", authUtility.authorize(RequestOptions.create().setData(requestBody))
        );
    }

    public APIResponse updateUserRole(String testCollectionName, String newRole) {
        Map<String, String> requestBody = new HashMap<>();
        requestBody.put("collectionName", testCollectionName);
        requestBody.put("username", testUsername);
        requestBody.put("role", newRole);

        return apiRequestContext.post(FILE_BASE_URL + "/update-user-role", authUtility.authorize(RequestOptions.create().setData(requestBody))
        );
    }

    public APIResponse deleteUserFromCollection(String testCollectionName) {
        Map<String, String> requestBody = new HashMap<>();
        requestBody.put("collectionName", testCollectionName);
        requestBody.put("username", testUsername);

        return apiRequestContext.post(FILE_BASE_URL + "/delete-user-from-collection", authUtility.authorize(RequestOptions.create().setData(requestBody))
        );
    }

    public APIResponse deleteUserFromAllCollections() {
        Map<String, String> requestBody = new HashMap<>();
        requestBody.put("username", testUsername);

        return apiRequestContext.post(FILE_BASE_URL + "/delete-user-from-all-collections", authUtility.authorize(RequestOptions.create().setData(requestBody))
        );
    }
    public void cleanupCreatedResources() {
        java.util.List<org.junit.jupiter.api.function.Executable> cleanup = new java.util.ArrayList<>();

        for(String name : java.util.List.copyOf(createdResources))
            cleanup.add(() -> org.junit.jupiter.api.Assertions.assertTrue(deleteCollection(name).ok(),
                    "Cleanup failed for test file resource: " + name));

        org.junit.jupiter.api.Assertions.assertAll("Test file resource cleanup", cleanup);
    }

}
