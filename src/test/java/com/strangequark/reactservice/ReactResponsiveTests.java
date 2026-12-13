package com.strangequark.reactservice;

import com.microsoft.playwright.*;
import com.microsoft.playwright.options.AriaRole;
import com.strangequark.utility.EnvUtility;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

@Tag("responsive")
@EnabledIfEnvironmentVariable(named = "REACTSERVICE_INTEGRATION", matches = "true")
public class ReactResponsiveTests extends ReactTestsBase {
    private final String layoutUsername = "mobile-review-super-user-with-a-long-name";
    private final String layoutEmail = "mobile-review-super-user-with-a-long-name@example.test";
    private boolean signedIn;
    private String token;
    private byte[] image;

    @BeforeEach
    public void prepareLayoutFixtures() throws Exception {
        signedIn = true;
        JSONObject claims = new JSONObject().put("sub", layoutUsername).put("exp", System.currentTimeMillis() / 1000 + 3600)
                .put("authorizations", new JSONArray(List.of("VPN_API_ACCESS", "VPN_MANAGEMENT", "INVITATION_MANAGEMENT",
                        "USER_MANAGEMENT", "AUTHORIZATION_MANAGEMENT", "EMAIL_TEMPLATE_MANAGEMENT")));
        token = "eyJhbGciOiJIUzI1NiJ9." + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(claims.toString().getBytes(StandardCharsets.UTF_8)) + ".layout-fixture";
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2048, 1536, BufferedImage.TYPE_INT_RGB), "png", output);
        image = output.toByteArray();

        // Layout fixtures stay inside this browser context; no application data is changed.
        context.route("**/api/**", route -> {
            String path = URI.create(route.request().url()).getPath();
            if(path.endsWith("/access") && !signedIn) {
                route.fulfill(new Route.FulfillOptions().setStatus(401).setContentType("application/json").setBody("{}"));
                return;
            }
            if(path.endsWith("/stream")) {
                if(route.request().url().contains(".png"))
                    route.fulfill(new Route.FulfillOptions().setContentType("image/png").setBodyBytes(image));
                else
                    route.fulfill(new Route.FulfillOptions().setPath(route.request().url().contains(".mp3") ? audioFilePath : videoFilePath));
                return;
            }
            route.fulfill(new Route.FulfillOptions().setContentType("application/json")
                    .setBody(JSONObject.valueToString(getLayoutResponse(path))));
        });
        page.navigate(ReactFunctions.REACT_BASE_URL);
    }

    private Object getLayoutResponse(String path) {
        if(path.endsWith("/access"))
            return new JSONObject().put("jwtToken", token);
        if(path.endsWith("/invite-only"))
            return new JSONObject().put("inviteOnly", true);
        if(path.endsWith("/get-all-collections"))
            return new JSONArray(List.of(new JSONObject().put("name", "Project Alpha"),
                    new JSONObject().put("name", "ProjectDocumentsWithoutAnySpacesInTheCollectionName")));
        if(path.endsWith("/get-current-user-role"))
            return "OWNER";
        if(path.endsWith("/get-folder"))
            return new JSONObject().put("folders", new JSONArray(List.of("ProjectDocumentsWithoutAnySpacesInTheFolderName")))
                    .put("files", new JSONArray(List.of("An_example_video_with_a_long_filename.webm", "Project_architecture_diagram.png", "Background_music.mp3")));
        if(path.endsWith("/get-users-by-collection") || path.endsWith("/get-users-by-service"))
            return new JSONArray().put(new JSONObject().put("userId", "layout-user").put("role", "OWNER"));
        if(path.endsWith("/get-all-roles"))
            return new JSONArray(path.contains("role-authorization") ? List.of("SUPER", "ADMIN", "DEVELOPER", "USER") : List.of("OWNER", "MANAGER", "WRITE", "READ"));
        if(path.endsWith("/get-user-id"))
            return "layout-user";
        if(path.endsWith("/get-user-details-by-ids"))
            return new JSONArray().put(new JSONObject().put("userId", "layout-user").put("username", layoutUsername).put("email", layoutEmail));
        if(path.endsWith("/get-admin-user"))
            return new JSONObject().put("username", layoutUsername).put("email", layoutEmail).put("enabled", true).put("role", "SUPER")
                    .put("authorizations", new JSONArray()).put("directAuthorizations", new JSONArray()).put("roleAuthorizations", new JSONArray());
        if(path.endsWith("/authorization/get-all"))
            return new JSONArray().put(new JSONObject().put("name", "EMAIL_TEMPLATE_MANAGEMENT"));
        if(path.endsWith("/get-all-services"))
            return new JSONArray(List.of("authservice", "fileservice"));
        if(path.endsWith("/get-environments-by-service"))
            return new JSONArray(List.of("development", "production"));
        if(path.endsWith("/get-variables-by-environment"))
            return new JSONArray().put(new JSONObject().put("key", "EXAMPLE_CONFIGURATION_VARIABLE").put("value", "sample-value"));
        if(path.endsWith("/get-devices") || path.endsWith("/get-all-devices"))
            return new JSONArray().put(new JSONObject().put("id", "layout-device").put("deviceName", "My work laptop for local development")
                    .put("userId", "layout-user").put("vpnAddress", "10.8.0.2").put("createdAt", "2026-12-04T12:00:00Z"));
        if(path.endsWith("/create-device"))
            return new JSONObject().put("deviceName", "My work laptop for local development").put("configuration", "[Interface]\nAddress = 10.8.0.2/32")
                    .put("qrCode", "data:image/png;base64," + Base64.getEncoder().encodeToString(image));
        if(path.endsWith("/get-all-template-emails"))
            return new JSONArray().put(new JSONObject().put("id", "layout-template").put("name", "USER_REGISTER")
                    .put("subject", "Activate your account").put("type", "REGISTRATION").put("body", "<html><body>Sample template</body></html>"));
        return new JSONArray();
    }

    private void checkLayouts(Consumer<Integer> check) {
        int[][] sizes = {{320, 640}, {390, 844}, {640, 800}, {768, 1024}, {844, 390}, {1440, 900}};
        for(String theme : new String[]{"light", "dark"}) {
            page.evaluate("theme => localStorage.setItem('reactservice-theme', theme)", theme);
            for(int[] size : sizes) {
                page.setViewportSize(size[0], size[1]);
                check.accept(size[0]);
            }
        }
    }

    private void navigate(String path, String selector) {
        page.navigate(ReactFunctions.REACT_BASE_URL + path);
        assertThat(page.locator(selector).first()).isVisible();
    }

    private void click(String text) {
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(text).setExact(true)).click();
    }

    private void assertPageFits() {
        assertTrue((Boolean) page.evaluate("document.documentElement.scrollWidth <= innerWidth + 1"),
                "The page must not require horizontal scrolling at " + page.viewportSize());
    }

    private void assertWithinScreen(Locator locator) {
        assertThat(locator).isVisible();
        locator.scrollIntoViewIfNeeded();
        assertTrue((Boolean) locator.evaluate("""
                el => {
                    const r = el.getBoundingClientRect();
                    if(r.left < -1 || r.right > innerWidth + 1 || r.top < -1 || r.bottom > innerHeight + 1)
                        return false;
                    for(let parent = el.parentElement; parent; parent = parent.parentElement) {
                        const style = getComputedStyle(parent), bounds = parent.getBoundingClientRect();
                        if(['hidden', 'auto', 'scroll'].includes(style.overflowX) && (r.left < bounds.left - 1 || r.right > bounds.right + 1))
                            return false;
                        if(['hidden', 'auto', 'scroll'].includes(style.overflowY) && (r.top < bounds.top - 1 || r.bottom > bounds.bottom + 1))
                            return false;
                    }
                    return true;
                }
                """), "Control must be reachable without clipping: " + locator);
    }

    private void assertDialogFits(String selector) {
        assertPageFits();
        assertWithinScreen(page.locator(selector));
        for(Locator button : page.locator(selector + " button").all())
            assertWithinScreen(button);
    }

    private void openCollection() {
        navigate("/files", ".collection-card");
        assertPageFits();
        page.getByText("Project Alpha", new Page.GetByTextOptions().setExact(true)).click();
        assertThat(page.locator(".file-item")).hasCount(4);
        assertPageFits();
    }

    @Test
    public void toolbarNavigationFitsWithoutOverlappingTest() {
        checkLayouts(width -> {
            navigate("/", ".toolbar");
            assertPageFits();
            assertTrue((Boolean) page.locator(".toolbar").evaluate("""
                    el => {
                        const parts = [...el.querySelectorAll('.left-div,.center-div,.right-div')].map(child => child.getBoundingClientRect());
                        return parts[0].right <= parts[1].left + 1 && parts[1].right <= parts[2].left + 1;
                    }
                    """), "Toolbar sections must not overlap");
            if(width <= 900) {
                click("Menu");
                assertThat(page.locator(".center-dropdown-button")).hasAttribute("aria-expanded", "true");
                assertWithinScreen(page.locator("#mobile-navigation"));
                click("Menu");
            } else
                assertThat(page.getByTestId("home-nav-link")).isVisible();
            if(page.locator("#userButton").count() > 0) {
                page.locator("#userButton").click();
                assertWithinScreen(page.locator("#center-popout-container"));
                page.locator("#userButton").click();
            }
        });
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
    public void authenticationFormsRemainReachableTest() {
        signedIn = false;
        checkLayouts(width -> {
            String[] paths = EnvUtility.isIntegrationEnabled("EMAIL") ?
                    new String[]{"/login", "/register", "/password-reset", "/new-password"} : new String[]{"/login", "/register"};
            for(String path : paths) {
                navigate(path, "#submit-button");
                assertPageFits();
                page.locator("#submit-button").click();
                assertWithinScreen(page.locator("#submit-button"));
                for(Locator input : page.locator(".auth-div input").all())
                    assertWithinScreen(input);
                assertPageFits();
            }
        });
        page.setViewportSize(360, 400);
        navigate("/register", "#invite-token");
        page.locator("#invite-token").focus();
        assertWithinScreen(page.locator("#submit-button"));
        assertPageFits();
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "FILESERVICE_INTEGRATION", matches = "true")
    public void filesAndUploadDialogsFitTest() {
        checkLayouts(width -> {
            openCollection();
            assertThat(page.locator(".files-list-right-div .file-icon-button")).hasCount(4);
            assertTrue((Boolean) page.locator(".files-list-header").evaluate("""
                    el => {
                        const back = el.querySelector('.back-button').getBoundingClientRect();
                        return [...el.querySelectorAll('.file-icon-button')].every(button => {
                            const r = button.getBoundingClientRect();
                            return Math.abs(r.top - back.top) <= 1 && r.width >= 44 && r.height >= 44;
                        });
                    }
                    """), "File toolbar actions must share the Back button's row and retain touch targets");
            for(Locator button : page.locator(".file-item button").all())
                assertWithinScreen(button);
            click("Create folder");
            assertDialogFits(".popup-content");
            click("Cancel");
            click("Upload");
            assertDialogFits(".file-upload-popup");
            click("Close");
        });
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "FILESERVICE_INTEGRATION", matches = "true")
    @EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
    public void membershipActionsRemainReachableTest() {
        checkLayouts(width -> {
            openCollection();
            page.getByTestId("cog-icon").click();
            click("Manage Users");
            assertThat(page.locator(".user-row")).hasCount(1);
            page.getByTestId("edit-user-role-button").click();
            assertThat(page.getByTestId("role-select")).isVisible();
            assertDialogFits(".user-manager-popup");
            click("Cancel");
            assertWithinScreen(page.getByTestId("close-button"));
        });
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
    public void settingsAndPasswordDialogFitTest() {
        checkLayouts(width -> {
            navigate("/settings", ".account-settings");
            assertThat(page.getByTestId("email")).containsText(layoutEmail);
            assertPageFits();
            page.getByTestId("update-password").click();
            assertDialogFits(".popup-content");
            assertWithinScreen(page.locator(".popup-content input").last());
            click("Cancel");
        });
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "VAULTSERVICE_INTEGRATION", matches = "true")
    public void vaultVariablesAndDialogFitTest() {
        checkLayouts(width -> {
            navigate("/vault", "#service-select");
            page.locator("#service-select").selectOption("authservice");
            page.locator("#environment-select").selectOption("development");
            assertThat(page.locator(".vault-row")).hasCount(1);
            assertPageFits();
            for(Locator icon : page.locator(".vault-row-actions svg").all())
                assertWithinScreen(icon);
            click("Create service");
            assertDialogFits(".popup-content");
            click("Cancel");
        });
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
    public void administrationAndTemplateDialogFitTest() {
        checkLayouts(width -> {
            navigate("/admin", ".admin-navigation");
            click("Users");
            page.getByLabel("User search").fill(layoutUsername);
            click("Find user");
            assertThat(page.locator(".admin-user-summary")).containsText(layoutEmail);
            assertPageFits();
            assertWithinScreen(page.locator(".admin-select-label select"));
            if(page.locator(".admin-navigation").getByText("Email Templates", new Locator.GetByTextOptions().setExact(true)).count() > 0) {
                click("Email Templates");
                click("Create template");
                assertDialogFits(".admin-modal");
                assertTrue((Boolean) page.locator(".admin-modal-header h2").evaluate("el => el.clientWidth > el.clientHeight"),
                        "Template title must have room to wrap as words");
                click("Cancel");
            }
        });
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "VPNSERVICE_INTEGRATION", matches = "true")
    public void vpnConfigurationDialogFitsTest() {
        checkLayouts(width -> {
            navigate("/vpn", ".vpn-device-list-item");
            assertPageFits();
            page.getByLabel("Device name").fill("Layout fixture laptop");
            click("Create device");
            assertThat(page.getByAltText("WireGuard configuration QR code")).isVisible();
            assertDialogFits(".vpn-device-modal");
            assertWithinScreen(page.getByAltText("WireGuard configuration QR code"));
            click("Close");
        });
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "FILESERVICE_INTEGRATION", matches = "true")
    public void mediaViewersFitAndCanBeClosedTest() {
        checkLayouts(width -> {
            openCollection();
            for(String action : new String[]{"View", "Listen", "Stream"}) {
                click(action);
                assertThat(page.locator(".media-content")).isVisible();
                if(action.equals("View")) {
                    assertThat(page.getByTestId("image")).hasAttribute("src", Pattern.compile("blob:.*"));
                    page.getByTestId("image").evaluate("el => el.decode()");
                }
                assertDialogFits(".media-popup");
                assertWithinScreen(page.locator(".media-content > *"));
                page.locator(".media-popup button").click();
                assertThat(page.locator(".media-popup")).hasCount(0);
            }
        });
    }
}
