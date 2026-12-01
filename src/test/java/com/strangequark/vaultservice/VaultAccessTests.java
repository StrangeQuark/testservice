package com.strangequark.vaultservice;

import com.google.gson.JsonParser;
import com.microsoft.playwright.APIRequestContext;
import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.RequestOptions;
import com.strangequark.authservice.AuthFunctions;
import com.strangequark.utility.ExtentTestWatcher;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(ExtentTestWatcher.class)
@EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
@EnabledIfEnvironmentVariable(named = "VAULTSERVICE_INTEGRATION", matches = "true")
@Tag("phase-two")
public class VaultAccessTests {
    private static Playwright playwright;
    private APIRequestContext request;
    private AuthFunctions authFunctions;
    private TestUser owner;
    private String serviceName;
    private String secretValue;
    private boolean serviceCreated;

    @BeforeAll
    public static void beforeAll() {
        playwright = Playwright.create();
    }

    @BeforeEach
    public void beforeEach() {
        request = playwright.request().newContext();
        authFunctions = new AuthFunctions(request);
        serviceName = "phase_two_" + UUID.randomUUID();
        secretValue = UUID.randomUUID().toString();
        serviceCreated = false;
        owner = createUser();
        APIResponse response = post("/create-service", Map.of("serviceName", serviceName), owner.accessToken());
        serviceCreated = response.ok();
        assertEquals(200, response.status(), "Unable to create test Vault service");
        assertEquals(200, post("/create-environment", environment(), owner.accessToken()).status());
        assertEquals(200, post("/add-variable", variable("SECRET", secretValue), owner.accessToken()).status());
        assertRole(owner, "OWNER");
    }

    @AfterEach
    public void afterEach() {
        try {
            assertAll("Vault permission test cleanup",
                    () -> {
                        if(serviceCreated) {
                            APIResponse response = request.delete(VaultFunctions.VAULT_BASE_URL + "/delete-service",
                                    options(Map.of("serviceName", serviceName), owner.accessToken()));
                            assertEquals(200, response.status(), "Unable to delete test Vault service");
                        }
                    },
                    () -> authFunctions.cleanupCreatedResources());
        } finally {
            request.dispose();
        }
    }

    @AfterAll
    public static void afterAll() {
        playwright.close();
    }

    @Test
    public void maintainerCanManageVariablesButCannotDeleteServiceTest() {
        TestUser maintainer = createUser();
        addMember(maintainer, "MAINTAINER");
        assertEquals(200, post("/add-variable", variable("MAINTAINER_VALUE", "first"), maintainer.accessToken()).status());
        assertEquals(200, post("/update-variable", variable("MAINTAINER_VALUE", "updated"), maintainer.accessToken()).status());
        APIResponse response = post("/get-variable-by-name", variableName("MAINTAINER_VALUE"), owner.accessToken());
        assertEquals(200, response.status());
        assertTrue(response.text().contains("updated"));

        response = request.delete(VaultFunctions.VAULT_BASE_URL + "/delete-service",
                options(Map.of("serviceName", serviceName), maintainer.accessToken()));
        assertEquals(403, response.status(), "A MAINTAINER must not delete the service");
        assertEquals(200, post("/get-service", Map.of("serviceName", serviceName), owner.accessToken()).status());
    }

    @Test
    public void maintainerCannotCreateOrDeleteEnvironmentsTest() {
        TestUser maintainer = createUser();
        addMember(maintainer, "MAINTAINER");

        APIResponse response = post("/create-environment", Map.of("serviceName", serviceName, "environmentName", "forbidden"),
                maintainer.accessToken());
        assertEquals(403, response.status());
        response = request.delete(VaultFunctions.VAULT_BASE_URL + "/delete-environment", options(environment(), maintainer.accessToken()));
        assertEquals(403, response.status());
        assertEquals(200, post("/get-environment", environment(), owner.accessToken()).status());
    }

    @Test
    public void managerCanManageEnvironmentsButCannotAddMembersTest() {
        TestUser manager = createUser();
        TestUser member = createUser();
        addMember(manager, "MANAGER");
        Map<String, String> managedEnvironment = Map.of("serviceName", serviceName, "environmentName", "managed");
        assertEquals(200, post("/create-environment", managedEnvironment, manager.accessToken()).status());
        assertEquals(200, request.delete(VaultFunctions.VAULT_BASE_URL + "/delete-environment",
                options(managedEnvironment, manager.accessToken())).status());

        assertEquals(403, post("/add-user-to-service", membership(member, "MAINTAINER"), manager.accessToken()).status());
        APIResponse users = post("/get-users-by-service", Map.of("serviceName", serviceName), owner.accessToken());
        assertEquals(200, users.status());
        assertEquals(2, JsonParser.parseString(users.text()).getAsJsonArray().size(), "A rejected add must not change membership");
    }

    @Test
    public void managerCannotPromoteMemberToOwnerTest() {
        TestUser manager = createUser();
        TestUser member = createUser();
        addMember(manager, "MANAGER");
        addMember(member, "MAINTAINER");

        assertEquals(403, post("/update-user-role", membership(member, "OWNER"), manager.accessToken()).status());
        assertRole(member, "MAINTAINER");
        assertRole(owner, "OWNER");
    }

    @Test
    public void managerCannotDemoteAnOwnerTest() {
        TestUser manager = createUser();
        addMember(manager, "MANAGER");

        assertEquals(403, post("/update-user-role", membership(owner, "MAINTAINER"), manager.accessToken()).status());
        assertRole(owner, "OWNER");
    }

    @Test
    public void lastOwnerCannotDemoteOrRemoveSelfTest() {
        assertEquals(400, post("/update-user-role", membership(owner, "MAINTAINER"), owner.accessToken()).status());
        assertRole(owner, "OWNER");

        assertEquals(400, post("/delete-user-from-service", membership(owner, "OWNER"), owner.accessToken()).status());
        assertRole(owner, "OWNER");
    }

    @Test
    public void removedMemberCannotReadSecretsOrDownloadEnvironmentTest() {
        TestUser member = createUser();
        addMember(member, "MAINTAINER");
        assertEquals(200, post("/get-variable-by-name", variableName("SECRET"), member.accessToken()).status());
        assertEquals(200, post("/delete-user-from-service", membership(member, "MAINTAINER"), owner.accessToken()).status());

        APIResponse variable = post("/get-variable-by-name", variableName("SECRET"), member.accessToken());
        APIResponse download = post("/download-env-file", environment(), member.accessToken());
        assertEquals(403, variable.status());
        assertEquals(403, download.status());
        assertFalse(variable.text().contains(secretValue));
        assertFalse(download.text().contains(secretValue));
    }

    @Test
    public void outsiderCannotDiscoverServiceOrReadSecretsTest() {
        TestUser outsider = createUser();
        APIResponse services = request.get(VaultFunctions.VAULT_BASE_URL + "/get-all-services",
                options(null, outsider.accessToken()));
        assertEquals(200, services.status());
        assertFalse(services.text().contains(serviceName));

        APIResponse service = post("/get-service", Map.of("serviceName", serviceName), outsider.accessToken());
        APIResponse variables = post("/get-variables-by-environment", environment(), outsider.accessToken());
        APIResponse download = post("/download-env-file", environment(), outsider.accessToken());
        assertEquals(403, service.status());
        assertEquals(403, variables.status());
        assertEquals(403, download.status());
        assertFalse(variables.text().contains(secretValue));
        assertFalse(download.text().contains(secretValue));
    }

    private TestUser createUser() {
        String username = "phase_two_" + UUID.randomUUID();
        String password = "testPassword123!";
        authFunctions.registerEnableAuthenticateAccess(username, username + "@test.invalid", password);
        assertEquals(200, authFunctions.updateRole("DEVELOPER", username, authFunctions.authenticateInitialSuperUser()).status());
        assertEquals(200, authFunctions.authenticate(username, password).status());
        return new TestUser(username, authFunctions.extractJwt(authFunctions.serveAccessToken()));
    }

    private void addMember(TestUser member, String role) {
        assertEquals(200, post("/add-user-to-service", membership(member, role), owner.accessToken()).status());
        assertRole(member, role);
    }

    private void assertRole(TestUser user, String role) {
        APIResponse response = post("/get-current-user-role", Map.of("serviceName", serviceName), user.accessToken());
        assertEquals(200, response.status());
        assertEquals(role, JsonParser.parseString(response.text()).getAsString());
    }

    private Map<String, String> environment() {
        return Map.of("serviceName", serviceName, "environmentName", "test");
    }

    private Map<String, Object> variable(String key, String value) {
        return Map.of("serviceName", serviceName, "environmentName", "test", "variable", Map.of("key", key, "value", value));
    }

    private Map<String, String> variableName(String key) {
        return Map.of("serviceName", serviceName, "environmentName", "test", "variableName", key);
    }

    private Map<String, String> membership(TestUser user, String role) {
        return Map.of("serviceName", serviceName, "username", user.username(), "role", role);
    }

    private APIResponse post(String path, Object body, String accessToken) {
        return request.post(VaultFunctions.VAULT_BASE_URL + path, options(body, accessToken));
    }

    private RequestOptions options(Object body, String accessToken) {
        RequestOptions options = RequestOptions.create().setHeader("Authorization", "Bearer " + accessToken);
        if(body != null)
            options.setData(body);
        return options;
    }

    private record TestUser(String username, String accessToken) {
    }
}
