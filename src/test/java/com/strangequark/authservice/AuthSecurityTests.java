package com.strangequark.authservice;

import com.google.gson.JsonParser;
import com.microsoft.playwright.APIRequestContext;
import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.RequestOptions;
import com.strangequark.utility.ExtentTestWatcher;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(ExtentTestWatcher.class)
@EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
@Tag("phase-two")
public class AuthSecurityTests {
    private static Playwright playwright;
    private APIRequestContext request;
    private AuthFunctions authFunctions;

    @BeforeAll
    public static void beforeAll() {
        playwright = Playwright.create();
    }

    @BeforeEach
    public void beforeEach() {
        request = playwright.request().newContext();
        authFunctions = new AuthFunctions(request);
    }

    @AfterEach
    public void afterEach() {
        try {
            authFunctions.cleanupCreatedResources();
        } finally {
            request.dispose();
        }
    }

    @AfterAll
    public static void afterAll() {
        playwright.close();
    }

    @Test
    public void invalidInvitationCannotRegisterUserTest() {
        String username = "phase_two_" + UUID.randomUUID();

        assertInvitationRejected(authFunctions.register(username, username + "@test.invalid",
                "testPassword123!", UUID.randomUUID().toString()));
        assertUserNotCreated(username);
    }

    @Test
    public void invitationCannotBeUsedForAnotherEmailTest() {
        String username = "phase_two_" + UUID.randomUUID();
        String invitedEmail = username + "@test.invalid";
        String token = authFunctions.createInvitationToken(invitedEmail, authFunctions.authenticateInitialSuperUser());

        assertInvitationRejected(authFunctions.register(username, "other_" + invitedEmail, "testPassword123!", token));
        assertUserNotCreated(username);
        assertEquals(200, authFunctions.register(username, invitedEmail, "testPassword123!", token).status(),
                "A rejected email mismatch must not consume the invitation");
    }

    @Test
    public void deletedInvitationCannotRegisterUserTest() {
        String username = "phase_two_" + UUID.randomUUID();
        String accessToken = authFunctions.authenticateInitialSuperUser();
        APIResponse created = authFunctions.createInvitation(username + "@test.invalid", accessToken);
        assertEquals(200, created.status());
        var invitation = JsonParser.parseString(created.text()).getAsJsonObject();
        assertEquals(200, authFunctions.deleteInvitation(invitation.get("id").getAsString(), accessToken).status());

        assertInvitationRejected(authFunctions.register(username, username + "@test.invalid", "testPassword123!",
                invitation.get("token").getAsString()));
        assertUserNotCreated(username);
    }

    @Test
    public void consumedInvitationCannotBeReusedAfterUserDeletionTest() {
        String username = "phase_two_" + UUID.randomUUID();
        String email = username + "@test.invalid";
        String password = "testPassword123!";
        String token = authFunctions.createInvitationToken(email, authFunctions.authenticateInitialSuperUser());
        assertEquals(200, authFunctions.register(username, email, password, token).status());
        assertEquals(200, authFunctions.deleteUser(username, email, password).status());
        assertUserNotCreated(username);

        String secondUsername = "phase_two_" + UUID.randomUUID();
        assertInvitationRejected(authFunctions.register(secondUsername, email, password, token));
        assertUserNotCreated(secondUsername);
    }

    @Test
    public void logoutDoesNotAffectAnotherUsersSessionTest() {
        TestUser first = createUser();
        TestUser second = createUser();
        APIRequestContext firstSession = playwright.request().newContext();
        APIRequestContext secondSession = playwright.request().newContext();

        try {
            AuthFunctions firstAuth = new AuthFunctions(firstSession);
            AuthFunctions secondAuth = new AuthFunctions(secondSession);
            assertEquals(200, firstAuth.authenticate(first.username(), first.password()).status());
            assertEquals(200, secondAuth.authenticate(second.username(), second.password()).status());
            assertSubject(first.username(), firstAuth.serveAccessToken());
            assertSubject(second.username(), secondAuth.serveAccessToken());

            assertEquals(200, firstAuth.logout().status());
            assertEquals(401, firstAuth.serveAccessToken().status());
            assertSubject(second.username(), secondAuth.serveAccessToken());
        } finally {
            firstSession.dispose();
            secondSession.dispose();
        }
    }

    @Test
    public void loggedOutRefreshTokenCannotBeReplayedTest() {
        TestUser user = createUser();
        APIRequestContext session = playwright.request().newContext();
        APIRequestContext replay = playwright.request().newContext();

        try {
            AuthFunctions sessionAuth = new AuthFunctions(session);
            assertEquals(200, sessionAuth.authenticate(user.username(), user.password()).status());
            String refreshToken = JsonParser.parseString(session.storageState()).getAsJsonObject()
                    .getAsJsonArray("cookies").asList().stream().map(value -> value.getAsJsonObject())
                    .filter(cookie -> "refresh_token".equals(cookie.get("name").getAsString()))
                    .findFirst().orElseThrow().get("value").getAsString();
            assertEquals(200, sessionAuth.logout().status());

            APIResponse response = replay.post(AuthFunctions.AUTH_BASE_URL + "/access", RequestOptions.create()
                    .setHeader("Cookie", "refresh_token=" + refreshToken));

            assertEquals(401, response.status(), "Logout must revoke the saved refresh token, not only clear the cookie");
        } finally {
            session.dispose();
            replay.dispose();
        }
    }

    @Test
    public void incorrectCurrentPasswordCannotChangePasswordTest() {
        TestUser user = createUser();
        APIResponse response = authFunctions.updatePassword("incorrect-password", "newTestPassword123!", user.accessToken());

        assertEquals(401, response.status());
        assertEquals(401, authFunctions.authenticate(user.username(), "newTestPassword123!").status());
        assertEquals(200, authFunctions.authenticate(user.username(), user.password()).status());
        assertSubject(user.username(), authFunctions.serveAccessToken());
    }

    @Test
    public void successfulPasswordChangeRejectsOldCredentialsTest() {
        TestUser user = createUser();
        String newPassword = "newTestPassword123!";

        assertEquals(200, authFunctions.updatePassword(user.password(), newPassword, user.accessToken()).status());
        assertEquals(401, authFunctions.authenticate(user.username(), user.password()).status());
        assertEquals(200, authFunctions.authenticate(user.username(), newPassword).status());
        assertSubject(user.username(), authFunctions.serveAccessToken());
    }

    private TestUser createUser() {
        String username = "phase_two_" + UUID.randomUUID();
        String password = "testPassword123!";
        String token = authFunctions.registerEnableAuthenticateAccess(username, username + "@test.invalid", password);
        return new TestUser(username, password, token);
    }

    private void assertInvitationRejected(APIResponse response) {
        assertEquals(400, response.status());
        assertEquals("Invitation is invalid or expired",
                JsonParser.parseString(response.text()).getAsJsonObject().get("errorMessage").getAsString());
    }

    private void assertUserNotCreated(String username) {
        APIResponse response = authFunctions.searchUsers(username, authFunctions.authenticateInitialSuperUser());
        assertEquals(404, response.status(), "Rejected registration must not leave a user account");
        assertEquals("No user exists with that username or email address",
                JsonParser.parseString(response.text()).getAsJsonObject().get("errorMessage").getAsString());
    }

    private void assertSubject(String username, APIResponse response) {
        assertEquals(200, response.status());
        String token = authFunctions.extractJwt(response);
        String payload = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
        assertEquals(username, JsonParser.parseString(payload).getAsJsonObject().get("sub").getAsString());
    }

    private record TestUser(String username, String password, String accessToken) {
    }
}
