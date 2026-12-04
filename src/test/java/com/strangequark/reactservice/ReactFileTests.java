


package com.strangequark.reactservice;

import com.microsoft.playwright.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "FILESERVICE_INTEGRATION", matches = "true")
@EnabledIfEnvironmentVariable(named = "REACTSERVICE_INTEGRATION", matches = "true")
@EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
public class ReactFileTests extends ReactTestsBase {

    @Test
    public void ensureToolbarFilesButtonRedirectsToLoginTest() {
        reactFunctions.navigateToLogin(page);

        reactFunctions.clickToolbarFilesButton(page);

        Locator loginDiv = page.locator("id=login-div");

        loginDiv.waitFor(WAIT_FOR_VISIBLE);
        assertTrue(loginDiv.isVisible(), "Login div should be visible after clicking the Files button on the " +
                "toolbar without logging in");
    }

    @Test
    public void userCreateCollectionTest() {
        reactFunctions.registerEnableAndLogin(page, username, email, password);
        reactFunctions.navigateToFiles(page);

        reactFunctions.fillAndSubmitCreateCollectionForm(page, collectionName);

        Locator collectionIcon = page.getByText(collectionName);

        collectionIcon.waitFor(WAIT_FOR_VISIBLE);
        assertTrue(collectionIcon.isVisible(), "Collection icon should be visible after creating new collection");
    }

    @Test
    public void userUploadFileTest() {
        reactFunctions.registerEnableAndLogin(page, username, email, password);
        reactFunctions.navigateToFiles(page);

        reactFunctions.fillAndSubmitCreateCollectionForm(page, collectionName);

        reactFunctions.clickCollectionIcon(page, collectionName);

        reactFunctions.clickAndSelectUploadFile(page, textFilePath);

        Locator uploadedFile = page.getByText(textFileName);

        uploadedFile.waitFor(WAIT_FOR_VISIBLE);
        assertTrue(uploadedFile.isVisible(), "Test file should be visible after uploading");
    }

    @Test
    public void folderNavigationAndNestedUploadTest() {
        reactFunctions.registerEnableAndLogin(page, username, email, password);
        reactFunctions.navigateToFiles(page);
        reactFunctions.fillAndSubmitCreateCollectionForm(page, collectionName);
        reactFunctions.clickCollectionIcon(page, collectionName);
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
                new Page.GetByRoleOptions().setName("Create folder").setExact(true)).click();
        page.getByLabel("Folder name", new Page.GetByLabelOptions().setExact(true)).fill("Photos");
        page.locator(".popup-content .submit-button").click();
        page.getByText("📁 Photos", new Page.GetByTextOptions().setExact(true)).click();
        reactFunctions.clickAndSelectUploadFile(page, textFilePath);
        page.getByText(textFileName, new Page.GetByTextOptions().setExact(true)).waitFor(WAIT_FOR_VISIBLE);
        Download download = reactFunctions.clickFileDownloadButton(page);
        assertEquals(textFileName, download.suggestedFilename());
        page.getByText("← Back", new Page.GetByTextOptions().setExact(true)).click();
        page.getByText("📁 Photos", new Page.GetByTextOptions().setExact(true)).waitFor(WAIT_FOR_VISIBLE);
        assertTrue(page.getByText("📁 Photos", new Page.GetByTextOptions().setExact(true)).isVisible());
        Download folderDownload = page.waitForDownload(() -> page.locator(".file-item")
                .filter(new Locator.FilterOptions().setHasText("📁 Photos")).locator(".download-btn").click());
        assertEquals("Photos.zip", folderDownload.suggestedFilename());
        try(var zip = new java.util.zip.ZipInputStream(java.nio.file.Files.newInputStream(folderDownload.path()))) {
            java.util.zip.ZipEntry entry;
            java.util.Set<String> names = new java.util.HashSet<>();
            while((entry = zip.getNextEntry()) != null) {
                names.add(entry.getName());
                if(!entry.isDirectory())
                    assertArrayEquals(java.nio.file.Files.readAllBytes(textFilePath), zip.readAllBytes());
            }
            assertEquals(java.util.Set.of("Photos/", "Photos/" + textFileName), names);
        } catch(java.io.IOException ex) {
            throw new RuntimeException("Unable to validate downloaded folder", ex);
        }
    }

    @Test
    public void userDownloadFileTest() {
        reactFunctions.registerEnableAndLogin(page, username, email, password);
        reactFunctions.navigateToFiles(page);

        reactFunctions.fillAndSubmitCreateCollectionForm(page, collectionName);

        reactFunctions.clickCollectionIcon(page, collectionName);

        reactFunctions.clickAndSelectUploadFile(page, textFilePath);

        Download download = reactFunctions.clickFileDownloadButton(page);

        assertEquals(textFileName, download.suggestedFilename(), "Download file name should match textFileName");

        String fileContent = reactFunctions.getFileContent(download.path());

        String expectedContent = "This text file is used for testing the Fileservice\n";

        assertEquals(expectedContent, fileContent, "Downloaded test file contents should match expected");
    }

    @Test
    public void userDeleteFileTest() {
        reactFunctions.registerEnableAndLogin(page, username, email, password);
        reactFunctions.navigateToFiles(page);

        reactFunctions.fillAndSubmitCreateCollectionForm(page, collectionName);

        reactFunctions.clickCollectionIcon(page, collectionName);

        reactFunctions.clickAndSelectUploadFile(page, textFilePath);

        reactFunctions.clickDeleteFile(page);

        Locator deletedFile = page.getByText(textFileName);

        deletedFile.waitFor(WAIT_FOR_DETACHED);
        assertFalse(deletedFile.isVisible(), "Test file should not be visible after deletion");
    }

    @Test
    public void userListenAudioFileTest() {
        reactFunctions.registerEnableAndLogin(page, username, email, password);
        reactFunctions.navigateToFiles(page);

        reactFunctions.fillAndSubmitCreateCollectionForm(page, collectionName);

        reactFunctions.clickCollectionIcon(page, collectionName);

        reactFunctions.clickAndSelectUploadFile(page, audioFilePath);

        reactFunctions.clickListenToFile(page);

        Locator audioPlayer = page.getByTestId("audio-player");
        audioPlayer.waitFor(WAIT_FOR_VISIBLE);
        assertTrue(audioPlayer.isVisible(), "Audio player should be visible after clicking Listen button");

        Locator audioSource = page.getByTestId("audio-source");
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(audioSource)
                .hasAttribute("src", java.util.regex.Pattern.compile("blob:.+"));
        String src = audioSource.getAttribute("src");
        Assertions.assertNotNull(src, "Audio src should not be null");
        Assertions.assertTrue(src.startsWith("blob:"), "Audio src should be a blob URL");

        String type = audioSource.getAttribute("type");
        Assertions.assertEquals("audio/mpeg", type, "Expected correct MIME type");
    }

    @Test
    public void userStreamVideoFileTest() {
        reactFunctions.registerEnableAndLogin(page, username, email, password);
        reactFunctions.navigateToFiles(page);

        reactFunctions.fillAndSubmitCreateCollectionForm(page, collectionName);

        reactFunctions.clickCollectionIcon(page, collectionName);

        reactFunctions.clickAndSelectUploadFile(page, videoFilePath);

        reactFunctions.clickStreamFile(page);

        Locator videoPlayer = page.getByTestId("video-player");
        videoPlayer.waitFor(WAIT_FOR_VISIBLE);
        assertTrue(videoPlayer.isVisible(), "Video player should be visible after clicking Stream button");

        String src = videoPlayer.getAttribute("src");
        assertNotNull(src, "Video src should not be null");
        assertTrue(src.contains("/api/file/stream?"), "Video src should be a stream URL");
    }

    @Test
    public void userViewImageFileTest() {
        reactFunctions.registerEnableAndLogin(page, username, email, password);
        reactFunctions.navigateToFiles(page);

        reactFunctions.fillAndSubmitCreateCollectionForm(page, collectionName);

        reactFunctions.clickCollectionIcon(page, collectionName);

        reactFunctions.clickAndSelectUploadFile(page, imageFilePath);

        reactFunctions.clickViewFile(page);

        Locator imageViewer = page.getByTestId("image");
        imageViewer.waitFor(WAIT_FOR_VISIBLE);
        assertTrue(imageViewer.isVisible(), "Image viewer should be visible after clicking View button");

        String src = imageViewer.getAttribute("src");
        assertNotNull(src, "Image src should not be null");
        assertTrue(src.startsWith("blob:"), "Image src should be a blob URL");
    }

    @Test
    public void userDeleteCollectionTest() {
        reactFunctions.registerEnableAndLogin(page, username, email, password);
        reactFunctions.navigateToFiles(page);

        reactFunctions.fillAndSubmitCreateCollectionForm(page, collectionName);

        reactFunctions.clickCollectionIcon(page, collectionName);

        reactFunctions.clickCollectionManagementIcon(page);

        reactFunctions.handleNextAlert(page, true);
        reactFunctions.clickDeleteCollectionButton(page);

        Locator collectionPageHeader = page.getByText("Select a Collection");

        collectionPageHeader.waitFor(WAIT_FOR_VISIBLE);
        assertTrue(collectionPageHeader.isVisible(), "User should have been navigated to collection selection after deleting a collection");
    }

    @Test
    public void userAddUserToCollectionTest() {
        String testUsername = "test_" + UUID.randomUUID();
        String testEmail = UUID.randomUUID() + "@testEmail.com";
        String testPassword = "testPassword123!";

        authFunctions.registerEnableAuthenticateAccess(testUsername, testEmail, testPassword);
        reactFunctions.registerEnableAndLogin(page, username, email, password);

        reactFunctions.navigateToFiles(page);
        reactFunctions.fillAndSubmitCreateCollectionForm(page, collectionName);
        reactFunctions.clickCollectionIcon(page, collectionName);
        reactFunctions.clickCollectionManagementIcon(page);

        reactFunctions.clickManageUsersButton(page);
        reactFunctions.searchForAndSelectUserInUserManagementPopup(page, testUsername);

        Locator addedUsername = page.getByText(testUsername);
        Locator addedEmail = page.getByText(testEmail);

        addedUsername.waitFor(WAIT_FOR_VISIBLE);
        assertTrue(addedUsername.isVisible(), "Added username should be present in the user management popup");

        addedEmail.waitFor(WAIT_FOR_VISIBLE);
        assertTrue(addedEmail.isVisible(), "Added email should be present in the user management popup");

        authFunctions.deleteUser(testUsername, testEmail, testPassword);
    }

    @Test
    public void userAddUserToCollectionAndChangeRoleTest() {
        String testUsername = "test_" + UUID.randomUUID();
        String testEmail = UUID.randomUUID() + "@testEmail.com";
        String testPassword = "testPassword123!";

        authFunctions.registerEnableAuthenticateAccess(testUsername, testEmail, testPassword);
        reactFunctions.registerEnableAndLogin(page, username, email, password);

        reactFunctions.navigateToFiles(page);
        reactFunctions.fillAndSubmitCreateCollectionForm(page, collectionName);
        reactFunctions.clickCollectionIcon(page, collectionName);
        reactFunctions.clickCollectionManagementIcon(page);

        reactFunctions.clickManageUsersButton(page);
        reactFunctions.searchForAndSelectUserInUserManagementPopup(page, testUsername);

        reactFunctions.changeUserRoleInUserManagementPopup(page, testUsername, "MANAGER");

        Locator newRole = page.locator(".user-row", new Page.LocatorOptions().setHasText(testUsername))
                .getByText("MANAGER");

        newRole.waitFor(WAIT_FOR_VISIBLE);
        assertTrue(newRole.isVisible(), "New role should be present in the user management popup");

        authFunctions.deleteUser(testUsername, testEmail, testPassword);
    }

    @Test
    public void userAddUserToCollectionThenDeleteFromCollectionTest() {
        String testUsername = "test_" + UUID.randomUUID();
        String testEmail = UUID.randomUUID() + "@testEmail.com";
        String testPassword = "testPassword123!";

        authFunctions.registerEnableAuthenticateAccess(testUsername, testEmail, testPassword);
        reactFunctions.registerEnableAndLogin(page, username, email, password);

        reactFunctions.navigateToFiles(page);
        reactFunctions.fillAndSubmitCreateCollectionForm(page, collectionName);
        reactFunctions.clickCollectionIcon(page, collectionName);
        reactFunctions.clickCollectionManagementIcon(page);

        reactFunctions.clickManageUsersButton(page);
        reactFunctions.searchForAndSelectUserInUserManagementPopup(page, testUsername);

        reactFunctions.handleNextAlert(page, true);
        reactFunctions.deleteUserInUserManagementPopup(page, testUsername);

        Locator testUser = page.getByText(testUsername);

        testUser.waitFor(WAIT_FOR_DETACHED);
        assertFalse(testUser.isVisible(), "Test user should not be present in the user management popup after deletion");

        authFunctions.deleteUser(testUsername, testEmail, testPassword);
    }
}
