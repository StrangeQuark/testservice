package com.strangequark.resilience;

import com.google.gson.JsonParser;
import com.microsoft.playwright.*;
import com.microsoft.playwright.options.RequestOptions;
import com.strangequark.authservice.AuthFunctions;
import com.strangequark.fileservice.FileFunctions;
import com.strangequark.vaultservice.VaultFunctions;
import com.strangequark.vpnservice.VpnFunctions;
import com.strangequark.utility.EnvUtility;
import com.strangequark.utility.ExtentTestWatcher;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

@Tag("resilience")
@ExtendWith(ExtentTestWatcher.class)
@Execution(ExecutionMode.SAME_THREAD)
public class ResilienceTests {
    @RegisterExtension
    static final ResilienceFailureGuard failureGuard = new ResilienceFailureGuard();

    private Playwright playwright;
    private APIRequestContext request;
    private AuthFunctions auth;
    private FileFunctions files;
    private VaultFunctions vault;
    private VpnFunctions vpn;
    private ResilienceControl control;

    @BeforeEach
    public void beforeEach() {
        control = new ResilienceControl();
        playwright = Playwright.create();
        request = playwright.request().newContext(new APIRequest.NewContextOptions().setTimeout(15000));
        auth = EnvUtility.isIntegrationEnabled("AUTH") ? new AuthFunctions(request) : null;
    }

    @AfterEach
    public void afterEach() {
        try {
            // Never attempt application cleanup while a dependency is still interrupted.
            if(control != null)
                control.restore();
            assertAll("Resilience test resource cleanup",
                    () -> { if(vpn != null) vpn.cleanupCreatedResources(); },
                    () -> { if(files != null) files.cleanupCreatedResources(); },
                    () -> { if(vault != null) vault.cleanupCreatedResources(); },
                    () -> { if(auth != null) auth.cleanupCreatedResources(); });
        } finally {
            if(request != null)
                request.dispose();
            if(playwright != null)
                playwright.close();
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
    @EnabledIfEnvironmentVariable(named = "EMAILSERVICE_INTEGRATION", matches = "true")
    public void registrationCanRetryAfterEmailOutageTest() throws Exception {
        String username = "resilience_" + UUID.randomUUID();
        String email = username + "@test.invalid";
        String password = "testPassword123!";
        String superToken = auth.authenticateInitialSuperUser();
        String invitation = auth.createInvitationToken(email, superToken);
        try {
            control.stop("email");
            assertEquals(503, auth.register(username, email, password, invitation).status());
            assertEquals(404, auth.searchUsers(username, superToken).status(), "Failed registration must not leave an account");
        } finally {
            control.start("email");
        }
        awaitStatus(() -> request.get(EnvUtility.getEnvVar("EMAIL_BASE_URL") + "/health"), 200);
        assertEquals(200, auth.register(username, email, password, invitation).status(), "Retry must reuse the unconsumed invitation");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
    @EnabledIfEnvironmentVariable(named = "FILESERVICE_INTEGRATION", matches = "true")
    public void userDeletionCanRetryAfterFileOutageTest() throws Exception {
        deletionOutage("file", "FILE_BASE_URL");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
    @EnabledIfEnvironmentVariable(named = "VAULTSERVICE_INTEGRATION", matches = "true")
    public void userDeletionCanRetryAfterVaultOutageTest() throws Exception {
        deletionOutage("vault", "VAULT_BASE_URL");
    }

    private void deletionOutage(String component, String baseUrl) throws Exception {
        String username = "resilience_" + UUID.randomUUID();
        String email = username + "@test.invalid";
        String password = "testPassword123!";
        auth.registerEnableAuthenticateAccess(username, email, password);
        try {
            control.stop(component);
            assertEquals(503, auth.deleteUser(username, email, password).status());
            assertEquals(200, auth.authenticate(username, password).status(), "Failed cleanup must not delete or disable the account");
        } finally {
            control.start(component);
        }
        awaitStatus(() -> request.get(EnvUtility.getEnvVar(baseUrl) + "/health"), 200);
        assertEquals(200, auth.deleteUser(username, email, password).status());
        assertEquals(404, auth.searchUsers(username, auth.authenticateInitialSuperUser()).status());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "VPNSERVICE_INTEGRATION", matches = "true")
    public void vpnOperationsFailSafelyAndRecoverAfterControlOutageTest() throws Exception {
        vpn = new VpnFunctions(request);
        String token = vpnToken();
        String id = vpn.createDevice("resilience_" + UUID.randomUUID(), token).get("id").getAsString();
        String secondName = "resilience_" + UUID.randomUUID();
        try {
            control.stop("control");
            assertEquals(502, vpn.request("/create-device", "POST", Map.of("deviceName", secondName), token).status());
            assertEquals(502, vpn.request("/revoke-device", "DELETE", Map.of("deviceId", id), token).status());
            assertTrue(vpn.containsDevice(id, token), "Failed revocation must retain the device record");
            var response = vpn.request("/get-devices", "GET", null, token);
            assertEquals(200, response.status());
            assertFalse(JsonParser.parseString(response.text()).getAsJsonArray().asList().stream()
                    .anyMatch(value -> value.getAsJsonObject().get("deviceName").getAsString().equals(secondName)),
                    "Failed creation must not leave a device record");
        } finally {
            control.start("control");
        }
        vpn.createDevice(secondName, token);
        assertEquals(200, vpn.request("/revoke-device", "DELETE", Map.of("deviceId", id), token).status());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "FILESERVICE_INTEGRATION", matches = "true")
    public void fileContentsSurviveFileServiceRestartTest() throws Exception {
        filePersistence("file");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "FILESERVICE_INTEGRATION", matches = "true")
    public void fileContentsSurviveStorageRestartTest() throws Exception {
        filePersistence("storage");
    }

    private void filePersistence(String component) throws Exception {
        files = new FileFunctions(request);
        String collection = "resilience_" + UUID.randomUUID();
        String filename = "testImageFile.png";
        assertEquals(200, files.createCollection(collection).status());
        assertEquals(200, files.upload(collection, filename).status());
        APIResponse before = files.downloadFile(collection, filename);
        assertEquals(200, before.status());
        byte[] expected = before.body();
        assertTrue(expected.length > 0);
        control.restart(component);
        APIResponse after = awaitStatus(() -> files.downloadFile(collection, filename), 200);
        assertArrayEquals(expected, after.body(), "Restart must preserve the exact stored bytes");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "VAULTSERVICE_INTEGRATION", matches = "true")
    public void vaultVariableSurvivesRestartTest() throws Exception {
        vault = new VaultFunctions(request);
        String service = "resilience_" + UUID.randomUUID();
        String value = UUID.randomUUID().toString();
        assertEquals(200, vault.createService(service).status());
        assertEquals(200, vault.createEnvironment(service, "test").status());
        assertEquals(200, vault.addVariable(service, "test", "RESILIENCE_VALUE", value).status());
        APIResponse before = vault.getVariableByName(service, "test", "RESILIENCE_VALUE");
        assertEquals(200, before.status());
        control.restart("vault");
        APIResponse after = awaitStatus(() -> vault.getVariableByName(service, "test", "RESILIENCE_VALUE"), 200);
        assertTrue(JsonParser.parseString(before.text()).equals(JsonParser.parseString(after.text())),
                "Restart must preserve the stored variable");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
    public void revokedRefreshTokenStaysRevokedAfterAuthRestartTest() throws Exception {
        String username = "resilience_" + UUID.randomUUID();
        auth.registerEnableAuthenticateAccess(username, username + "@test.invalid", "testPassword123!");
        String refresh = JsonParser.parseString(request.storageState()).getAsJsonObject().getAsJsonArray("cookies")
                .asList().stream().map(value -> value.getAsJsonObject())
                .filter(cookie -> cookie.get("name").getAsString().equals("refresh_token"))
                .findFirst().orElseThrow().get("value").getAsString();
        assertEquals(200, auth.logout().status());
        control.restart("auth");
        awaitStatus(auth::healthcheck, 200);
        APIRequestContext replay = playwright.request().newContext();
        try {
            assertEquals(401, replay.post(AuthFunctions.AUTH_BASE_URL + "/access",
                    RequestOptions.create().setHeader("Cookie", "refresh_token=" + refresh)).status());
        } finally {
            replay.dispose();
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "VPNSERVICE_INTEGRATION", matches = "true")
    public void wireguardPeersSurviveRestartAndRevocationTest() throws Exception {
        vpn = new VpnFunctions(request);
        String token = vpnToken();
        var device = vpn.createDevice("resilience_" + UUID.randomUUID(), token);
        String key = control.publicKey(VpnFunctions.privateKey(device.get("configuration").getAsString()));
        assertTrue(control.peers().lines().anyMatch(key::equals), "Created peer must exist in the running interface");
        control.restart("wireguard");
        assertTrue(control.peers().lines().anyMatch(key::equals), "Peer must survive interface restart");
        assertEquals(200, vpn.request("/revoke-device", "DELETE", Map.of("deviceId", device.get("id").getAsString()), token).status());
        control.restart("wireguard");
        assertFalse(control.peers().lines().anyMatch(key::equals), "Revoked peer must not return after restart");
    }

    private String vpnToken() {
        if(auth == null)
            return null;
        String username = "resilience_" + UUID.randomUUID();
        String password = "testPassword123!";
        auth.registerEnableAuthenticateAccess(username, username + "@test.invalid", password);
        assertEquals(200, auth.updateRole("DEVELOPER", username, auth.authenticateInitialSuperUser()).status());
        assertEquals(200, auth.authenticate(username, password).status());
        return auth.extractJwt(auth.serveAccessToken());
    }

    private APIResponse awaitStatus(Supplier<APIResponse> operation, int expected) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        int lastStatus = 0;
        while(System.nanoTime() < deadline) {
            try {
                APIResponse response = operation.get();
                lastStatus = response.status();
                if(lastStatus == expected)
                    return response;
                assertTrue(lastStatus >= 500, "Unexpected non-transient recovery response: " + lastStatus);
            } catch(PlaywrightException ex) {
                // A replaced pod/container may not have a listening socket yet.
            }
            Thread.sleep(500);
        }
        throw new AssertionError("Service did not recover; last HTTP status: " + lastStatus);
    }
}
