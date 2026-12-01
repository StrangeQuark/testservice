package com.strangequark.utility;

import com.microsoft.playwright.APIRequestContext;
import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.Playwright;
import com.strangequark.emailservice.EmailFunctions;
import com.strangequark.fileservice.FileFunctions;
import com.strangequark.telemetryservice.TelemetryFunctions;
import com.strangequark.vaultservice.VaultFunctions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(ExtentTestWatcher.class)
@EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "false")
public class StandaloneServiceTests {
    private static Playwright playwright;
    private static APIRequestContext request;

    @BeforeAll
    public static void beforeAll() {
        playwright = Playwright.create();
        request = playwright.request().newContext();
    }

    @AfterAll
    public static void afterAll() {
        request.dispose();
        playwright.close();
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "FILESERVICE_INTEGRATION", matches = "true")
    public void fileRoundTripWithoutAuthTest() throws Exception {
        FileFunctions files = new FileFunctions(request);
        String collection = "standalone_" + UUID.randomUUID();
        String fileName = "testUploadFile.txt";

        try {
            assertEquals(200, files.createCollection(collection).status());
            assertEquals(200, files.upload(collection, fileName).status());
            APIResponse response = files.downloadFile(collection, fileName);
            assertEquals(200, response.status());
            byte[] expected = Files.readAllBytes(Paths.get(getClass().getClassLoader()
                    .getResource("fileserviceTestFiles/" + fileName).toURI()));
            assertArrayEquals(expected, response.body());
            assertEquals(200, files.delete(collection).status());
            assertEquals(200, files.deleteCollection(collection).status());
        } finally {
            files.cleanupCreatedResources();
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "VAULTSERVICE_INTEGRATION", matches = "true")
    public void vaultRoundTripWithoutAuthTest() {
        VaultFunctions vault = new VaultFunctions(request);
        String service = "standalone_" + UUID.randomUUID();
        String environment = "test";
        String value = UUID.randomUUID().toString();

        try {
            assertEquals(200, vault.createService(service).status());
            assertEquals(200, vault.createEnvironment(service, environment).status());
            assertEquals(200, vault.addVariable(service, environment, "TEST_VALUE", value).status());
            APIResponse response = vault.getVariableByName(service, environment, "TEST_VALUE");
            assertEquals(200, response.status());
            assertTrue(response.text().contains(value), "The stored value must be returned");
            assertEquals(200, vault.deleteService(service).status());
        } finally {
            vault.cleanupCreatedResources();
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "EMAILSERVICE_INTEGRATION", matches = "true")
    public void emailSendAndTemplateWithoutAuthTest() {
        EmailFunctions email = new EmailFunctions(request);
        String template = "STANDALONE_" + UUID.randomUUID();

        try {
            assertEquals(200, email.sendEmail("standalone@test.invalid", "sender@test.invalid", "Test body", template).status());
            assertEquals(200, email.createTemplateEmail("Test body", template, template, "INVITATION").status());
            APIResponse response = email.getTemplateEmail(template);
            assertEquals(200, response.status());
            assertTrue(response.text().contains(template));
            assertEquals(200, email.deleteTemplateEmail(template).status());
        } finally {
            email.cleanupCreatedResources();
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "TELEMETRYSERVICE_INTEGRATION", matches = "true")
    public void telemetryRoundTripWithoutAuthTest() {
        TelemetryFunctions telemetry = new TelemetryFunctions(request);
        String eventType = "standalone-" + UUID.randomUUID();
        APIResponse response = telemetry.createEvent("testservice", eventType,
                UUID.randomUUID().toString(), LocalDateTime.now().toString(), null);
        assertEquals(200, response.status());
        response = telemetry.getEvents(eventType, null);
        assertEquals(200, response.status());
        assertTrue(response.text().contains(eventType), "The newly created event must be returned");
    }
}
