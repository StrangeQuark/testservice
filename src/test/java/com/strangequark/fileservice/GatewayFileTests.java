package com.strangequark.fileservice;

import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.options.RequestOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "FILESERVICE_INTEGRATION", matches = "true")
@EnabledIfEnvironmentVariable(named = "GATEWAYSERVICE_INTEGRATION", matches = "true")
public class GatewayFileTests extends FileContentTestsBase {
    @Override
    protected String fileBaseUrl() {
        return FileFunctions.GATEWAY_BASE_URL + "/api/file";
    }

    @Override
    protected boolean throughGateway() {
        return true;
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
    public void gatewayRejectsMissingAndInvalidAuthenticationTest() {
        APIResponse missing = request.post(fileBaseUrl() + "/get-all", RequestOptions.create()
                .setData(Map.of("collectionName", collectionName)));
        APIResponse invalid = request.post(fileBaseUrl() + "/get-all", RequestOptions.create()
                .setData(Map.of("collectionName", collectionName)).setHeader("Authorization", "Bearer invalid-token"));

        assertEquals(401, missing.status());
        assertEquals(401, invalid.status());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
    public void gatewayPreservesCollectionPermissionDenialsTest() {
        String fileName = "private.bin";
        byte[] contents = binaryContents(8193);
        assertEquals(200, upload(fileName, contents).status());
        String username = "phase_two_" + UUID.randomUUID();
        String accessToken = authFunctions.registerEnableAuthenticateAccess(username, username + "@test.invalid", "testPassword123!");

        for(String path : new String[]{"/get-all", "/download", "/downloadAll"}) {
            RequestOptions options = RequestOptions.create().setData(file(fileName)).setHeader("Authorization", "Bearer " + accessToken);
            APIResponse response = request.post(fileBaseUrl() + path, options);

            assertEquals(403, response.status(), "Gateway must preserve FileService's permission denial for " + path);
            if(!path.equals("/get-all"))
                assertEquals(0, response.body().length);
        }

        APIResponse direct = request.post(FileFunctions.FILE_BASE_URL + "/download", RequestOptions.create()
                .setData(file(fileName)).setHeader("Authorization", "Bearer " + accessToken));
        assertEquals(403, direct.status());
        assertArrayEquals(contents, post("/download", file(fileName)).body(), "Denied requests must not alter the owner's file");
    }
}
