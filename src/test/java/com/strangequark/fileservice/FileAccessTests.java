package com.strangequark.fileservice;

import com.google.gson.JsonParser;
import com.microsoft.playwright.APIRequestContext;
import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.FilePayload;
import com.microsoft.playwright.options.FormData;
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
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(ExtentTestWatcher.class)
@EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
@EnabledIfEnvironmentVariable(named = "FILESERVICE_INTEGRATION", matches = "true")
@Tag("phase-two")
public class FileAccessTests {
    private static Playwright playwright;
    private APIRequestContext request;
    private AuthFunctions authFunctions;
    private TestUser owner;
    private String collectionName;
    private boolean collectionCreated;

    @BeforeAll
    public static void beforeAll() {
        playwright = Playwright.create();
    }

    @BeforeEach
    public void beforeEach() {
        request = playwright.request().newContext();
        authFunctions = new AuthFunctions(request);
        collectionName = "phase_two_" + UUID.randomUUID();
        collectionCreated = false;
        owner = createUser();

        APIResponse response = post("/new-collection", Map.of("collectionName", collectionName), owner.accessToken());
        collectionCreated = response.ok();
        assertEquals(200, response.status(), "Unable to create the test collection");
        assertRole(owner, "OWNER");
    }

    @AfterEach
    public void afterEach() {
        try {
            assertAll("File permission test cleanup",
                    () -> {
                        if(collectionCreated) {
                            APIResponse response = request.delete(FileFunctions.FILE_BASE_URL + "/delete-collection",
                                    options(Map.of("collectionName", collectionName), owner.accessToken()));
                            assertEquals(200, response.status(), "Unable to delete the test collection");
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
    public void managerCannotGrantOwnershipWhenAddingUserTest() {
        TestUser manager = createUser();
        TestUser newMember = createUser();
        addMember(manager, "MANAGER");
        assertRole(manager, "MANAGER");

        APIResponse response = post("/add-user-to-collection", membership(newMember, "OWNER"), manager.accessToken());
        String assignedRole = response.ok()
                ? post("/get-current-user-role", Map.of("collectionName", collectionName), newMember.accessToken()).text()
                : "not assigned";

        assertEquals(403, response.status(),
                "A MANAGER must not grant OWNER through add-user-to-collection. Status: "
                        + response.status() + "; new member role: " + assignedRole);
    }

    @Test
    public void managerCannotPromoteExistingMemberToOwnerTest() {
        TestUser manager = createUser();
        TestUser member = createUser();
        addMember(manager, "MANAGER");
        addMember(member, "READ");

        APIResponse response = post("/update-user-role", membership(member, "OWNER"), manager.accessToken());

        assertEquals(403, response.status(),
                "A MANAGER must not promote an existing member to OWNER");
        assertRole(member, "READ");
    }

    @Test
    public void lastOwnerCannotDemoteOrRemoveSelfTest() {
        APIResponse response = post("/update-user-role", membership(owner, "READ"), owner.accessToken());
        assertEquals(400, response.status(),
                "The last OWNER must not demote itself");
        assertRole(owner, "OWNER");

        response = post("/delete-user-from-collection", Map.of(
                "collectionName", collectionName,
                "username", owner.username()
        ), owner.accessToken());
        assertEquals(400, response.status(),
                "The last OWNER must not remove itself");
        assertRole(owner, "OWNER");
    }

    @Test
    public void removedMemberLosesCollectionAccessTest() {
        TestUser member = createUser();
        addMember(member, "READ");
        assertEquals(200, post("/get-all", Map.of("collectionName", collectionName), member.accessToken()).status());

        APIResponse response = post("/delete-user-from-collection", Map.of(
                "collectionName", collectionName,
                "username", member.username()
        ), owner.accessToken());
        assertEquals(200, response.status(), "Unable to remove the test member");

        response = post("/get-all", Map.of("collectionName", collectionName), member.accessToken());
        assertEquals(403, response.status(), "A removed member must lose collection access");

        response = request.get(FileFunctions.FILE_BASE_URL + "/get-all-collections",
                RequestOptions.create().setHeader("Authorization", "Bearer " + member.accessToken()));
        assertEquals(200, response.status());
        assertFalse(JsonParser.parseString(response.text()).getAsJsonArray().asList().stream()
                .anyMatch(collection -> collectionName.equals(collection.getAsString())),
                "The removed collection must no longer be listed for this member");
    }

    @Test
    public void writerCanModifyFilesButCannotDeleteCollectionTest() {
        TestUser writer = createUser();
        addMember(writer, "READ_WRITE");
        byte[] contents = "File written by a READ_WRITE member".getBytes(StandardCharsets.UTF_8);

        assertEquals(200, upload(writer, "writer.txt", contents).status());
        APIResponse response = post("/download", file("writer.txt"), owner.accessToken());
        assertEquals(200, response.status());
        assertArrayEquals(contents, response.body(), "The owner must receive the writer's exact file bytes");

        response = request.delete(FileFunctions.FILE_BASE_URL + "/delete-collection",
                options(Map.of("collectionName", collectionName), writer.accessToken()));
        assertEquals(403, response.status(), "A READ_WRITE member must not delete the collection");
        assertRole(owner, "OWNER");

        response = request.delete(FileFunctions.FILE_BASE_URL + "/delete", options(file("writer.txt"), writer.accessToken()));
        assertEquals(200, response.status(), "A READ_WRITE member must be able to delete files");
        response = post("/get-all", Map.of("collectionName", collectionName), owner.accessToken());
        assertEquals(200, response.status());
        assertTrue(JsonParser.parseString(response.text()).getAsJsonArray().isEmpty());
    }

    @Test
    public void outsiderCannotDiscoverCollectionTest() {
        TestUser outsider = createUser();

        APIResponse response = request.get(FileFunctions.FILE_BASE_URL + "/get-all-collections",
                RequestOptions.create().setHeader("Authorization", "Bearer " + outsider.accessToken()));
        assertEquals(200, response.status());
        assertFalse(JsonParser.parseString(response.text()).getAsJsonArray().asList().stream()
                .anyMatch(collection -> collectionName.equals(collection.getAsString())),
                "A non-member must not see the owner's collection in its list");

        response = post("/get-all", Map.of("collectionName", collectionName), outsider.accessToken());
        assertEquals(403, response.status(), "A non-member must not list files in the owner's collection");
        assertEquals(200, post("/get-all", Map.of("collectionName", collectionName), owner.accessToken()).status());
    }

    @Test
    public void readerCanDownloadButCannotUploadOrDeleteFilesTest() {
        TestUser reader = createUser();
        addMember(reader, "READ");
        byte[] contents = "File visible to a READ member".getBytes(StandardCharsets.UTF_8);
        assertEquals(200, upload(owner, "owner.txt", contents).status());

        APIResponse response = post("/download", file("owner.txt"), reader.accessToken());
        assertEquals(200, response.status());
        assertArrayEquals(contents, response.body(), "A READ member must receive the original file bytes");

        response = upload(reader, "reader.txt", contents);
        assertEquals(403, response.status(), "A READ member's upload must be denied with a client error");

        response = request.delete(FileFunctions.FILE_BASE_URL + "/delete", options(file("owner.txt"), reader.accessToken()));
        assertEquals(403, response.status(), "A READ member must not delete the owner's file");
        response = post("/download", file("owner.txt"), owner.accessToken());
        assertEquals(200, response.status());
        assertArrayEquals(contents, response.body(), "Denied writes must leave the original file unchanged");
    }

    @Test
    public void outsiderCannotDownloadFileTest() {
        TestUser outsider = createUser();
        byte[] contents = "Private collection contents".getBytes(StandardCharsets.UTF_8);
        assertEquals(200, upload(owner, "private.txt", contents).status());

        APIResponse response = post("/download", file("private.txt"), outsider.accessToken());
        assertEquals(403, response.status(), "A non-member's download must be denied with a client error");
        assertFalse(response.text().contains(new String(contents, StandardCharsets.UTF_8)),
                "A denied download must not reveal file contents");
    }

    @Test
    public void outsiderCannotStreamFileTest() {
        TestUser outsider = createUser();
        byte[] contents = "Private streaming contents".getBytes(StandardCharsets.UTF_8);
        assertEquals(200, upload(owner, "private.txt", contents).status());

        APIResponse response = request.get(FileFunctions.FILE_BASE_URL + "/stream",
                RequestOptions.create().setQueryParam("collectionName", collectionName).setQueryParam("fileName", "private.txt")
                        .setHeader("Authorization", "Bearer " + outsider.accessToken()).setHeader("Range", "bytes=0-6"));
        assertEquals(403, response.status(), "A non-member's stream request must be denied with a client error");
        assertEquals(0, response.body().length, "A denied stream must not reveal file bytes");
    }

    private Map<String, String> file(String fileName) {
        return Map.of("collectionName", collectionName, "fileName", fileName);
    }

    private APIResponse upload(TestUser user, String fileName, byte[] contents) {
        FormData form = FormData.create().set("collectionName", collectionName)
                .set("file", new FilePayload(fileName, "text/plain", contents));
        return request.post(FileFunctions.FILE_BASE_URL + "/upload", RequestOptions.create().setMultipart(form)
                .setHeader("Authorization", "Bearer " + user.accessToken()));
    }

    private TestUser createUser() {
        String username = "test_" + UUID.randomUUID();
        String token = authFunctions.registerEnableAuthenticateAccess(username, username + "@test.invalid", "testPassword123!");
        return new TestUser(username, token);
    }

    private Map<String, String> membership(TestUser user, String role) {
        return Map.of("collectionName", collectionName, "username", user.username(), "role", role);
    }

    private void addMember(TestUser member, String role) {
        APIResponse response = post("/add-user-to-collection", membership(member, role), owner.accessToken());
        assertEquals(200, response.status(), "Unable to add the test member");
    }

    private void assertRole(TestUser user, String role) {
        APIResponse response = post("/get-current-user-role", Map.of("collectionName", collectionName), user.accessToken());
        assertEquals(200, response.status(), "Unable to inspect the test member's role");
        assertEquals(role, JsonParser.parseString(response.text()).getAsString());
    }

    private APIResponse post(String path, Map<String, String> body, String token) {
        return request.post(FileFunctions.FILE_BASE_URL + path, options(body, token));
    }

    private RequestOptions options(Map<String, String> body, String token) {
        return RequestOptions.create().setData(body).setHeader("Authorization", "Bearer " + token);
    }

    private record TestUser(String username, String accessToken) {
    }
}
