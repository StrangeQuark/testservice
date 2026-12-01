package com.strangequark.vpnservice;

import com.google.gson.JsonParser;
import com.microsoft.playwright.APIRequestContext;
import com.microsoft.playwright.Playwright;
import com.strangequark.authservice.AuthFunctions;
import com.strangequark.utility.EnvUtility;
import com.strangequark.utility.ExtentTestWatcher;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(ExtentTestWatcher.class)
@Tag("phase-three")
public class VpnTestsBase {
    protected static Playwright playwright;
    protected APIRequestContext request;
    protected AuthFunctions auth;
    protected VpnFunctions vpn;

    @BeforeAll
    public static void beforeAll() {
        playwright = Playwright.create();
    }

    @BeforeEach
    public void beforeEach() {
        request = playwright.request().newContext();
        vpn = new VpnFunctions(request);
        auth = EnvUtility.isIntegrationEnabled("AUTH") ? new AuthFunctions(request) : null;
    }

    @AfterEach
    public void afterEach() {
        try {
            assertAll("Phase-three cleanup",
                    () -> vpn.cleanupCreatedResources(),
                    () -> { if(auth != null) auth.cleanupCreatedResources(); });
        } finally {
            request.dispose();
        }
    }

    @AfterAll
    public static void afterAll() {
        playwright.close();
    }

    protected TestUser createUser(String role) {
        String username = "phase_three_" + UUID.randomUUID();
        String password = "testPassword123!";
        auth.registerEnableAuthenticateAccess(username, username + "@test.invalid", password);
        String superToken = auth.authenticateInitialSuperUser();
        assertEquals(200, auth.updateRole(role, username, superToken).status());
        String id = JsonParser.parseString(auth.getUserId(username, superToken).text()).getAsString();
        assertEquals(200, auth.authenticate(username, password).status());
        return new TestUser(id, username, auth.extractJwt(auth.serveAccessToken()));
    }

    protected record TestUser(String id, String username, String token) {
    }
}
