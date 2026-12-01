package com.strangequark.reactservice;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.microsoft.playwright.*;
import com.microsoft.playwright.options.AriaRole;
import com.strangequark.utility.EnvUtility;
import com.strangequark.vpnservice.VpnFunctions;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.file.Files;
import java.util.Map;
import java.util.UUID;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

@Tag("phase-three")
@EnabledIfEnvironmentVariable(named = "REACTSERVICE_INTEGRATION", matches = "true")
@EnabledIfEnvironmentVariable(named = "VPNSERVICE_INTEGRATION", matches = "true")
public class ReactVpnTests extends ReactTestsBase {
    private VpnFunctions vpn;
    private String token;
    private String deviceName;

    @BeforeEach
    public void prepareVpnUser() {
        vpn = new VpnFunctions(apiRequestContext);
        deviceName = "phase_three_" + UUID.randomUUID();
        token = null;
        if(EnvUtility.isIntegrationEnabled("AUTH")) {
            authFunctions.registerEnableAuthenticateAccess(username, email, password);
            assertEquals(200, authFunctions.updateRole("DEVELOPER", username, authFunctions.authenticateInitialSuperUser()).status());
            assertEquals(200, authFunctions.authenticate(username, password).status());
            token = authFunctions.extractJwt(authFunctions.serveAccessToken());
            reactFunctions.navigateToLogin(page);
            reactFunctions.fillAndSubmitLoginForm(page, username, password);
        }
    }

    @AfterEach
    public void cleanupVpnDevices() {
        if(vpn != null)
            vpn.cleanupCreatedResources();
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
    public void newUserHasEmptyStateWithoutDeviceListTest() {
        page.navigate(ReactFunctions.REACT_BASE_URL + "/vpn");
        assertThat(page.locator(".vpn-device-empty-state")).hasText("No VPN devices have been created.");
        assertThat(page.locator(".vpn-device-list")).hasCount(0);
    }

    @Test
    public void createQrDownloadRotateAndRevokeDeviceTest() throws Exception {
        page.navigate(ReactFunctions.REACT_BASE_URL + "/vpn");
        page.getByLabel("Device name").fill(deviceName);
        Response response = page.waitForResponse(value -> value.url().endsWith("/create-device") && value.request().method().equals("POST"),
                () -> page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Create device").setExact(true)).click());
        assertEquals(200, response.status());
        JsonObject device = JsonParser.parseString(response.text()).getAsJsonObject();
        vpn.trackDevice(device, token);
        VpnFunctions.assertConfiguration(device);
        String configuration = device.get("configuration").getAsString();
        assertTrue(configuration.equals(page.getByLabel("WireGuard configuration").inputValue()), "Modal must show the returned configuration");
        VpnFunctions.assertQrCode(page.getByAltText("WireGuard configuration QR code").getAttribute("src"), configuration);
        Download download = page.waitForDownload(() -> page.getByText("Download .conf", new Page.GetByTextOptions().setExact(true)).click());
        assertEquals(deviceName + ".conf", download.suggestedFilename());
        assertTrue(configuration.equals(Files.readString(download.path())), "Downloaded configuration must match the API response");
        page.getByText("Close", new Page.GetByTextOptions().setExact(true)).click();
        Locator row = page.locator(".vpn-device-list-item").filter(new Locator.FilterOptions().setHasText(deviceName));
        Response rotation = page.waitForResponse(value -> value.url().endsWith("/rotate-device"), () -> row.getByText("Rotate").click());
        assertEquals(200, rotation.status());
        var rotated = JsonParser.parseString(rotation.text()).getAsJsonObject();
        VpnFunctions.assertConfiguration(rotated);
        assertTrue(!VpnFunctions.privateKey(configuration).equals(VpnFunctions.privateKey(rotated.get("configuration").getAsString())), "Rotation must replace the key");
        page.getByText("Close", new Page.GetByTextOptions().setExact(true)).click();
        reactFunctions.handleNextAlert(page, true);
        Response revocation = page.waitForResponse(value -> value.url().endsWith("/revoke-device"), () -> row.getByText("Revoke").click());
        assertEquals(200, revocation.status());
        assertThat(row).hasCount(0);
        assertFalse(vpn.containsDevice(device.get("id").getAsString(), token));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
    public void adminSearchesByDeviceUsernameAndEmailThenRevokesTest() {
        JsonObject device = vpn.createDevice(deviceName, token);
        reactFunctions.navigateToLogin(page);
        reactFunctions.fillAndSubmitLoginForm(page, authUtility.getInitialSuperUsername(), authUtility.getInitialSuperPassword());
        page.navigate(ReactFunctions.REACT_BASE_URL + "/admin");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("VPN Devices").setExact(true)).click();
        Locator search = page.getByPlaceholder("Username, email, or device name");
        Locator row = page.locator(".admin-list-item").filter(new Locator.FilterOptions().setHasText(deviceName));
        for(String query : new String[]{deviceName, username, email}) {
            search.fill(query);
            assertThat(row).isVisible();
        }
        search.fill("unmatched_" + UUID.randomUUID());
        assertThat(row).hasCount(0);
        assertThat(page.getByText("No VPN devices match your search.")).isVisible();
        search.fill(deviceName);
        reactFunctions.handleNextAlert(page, true);
        Response revoked = page.waitForResponse(value -> value.url().endsWith("/admin/revoke-device"),
                () -> row.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Revoke device").setExact(true)).click());
        assertEquals(200, revoked.status());
        assertThat(row).hasCount(0);
        assertFalse(vpn.containsDevice(device.get("id").getAsString(), token));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
    public void adminCanRevokeOnlyTheTestUsersDevicesTest() {
        JsonObject first = vpn.createDevice(deviceName, token);
        JsonObject second = vpn.createDevice(deviceName + "_second", token);
        reactFunctions.navigateToLogin(page);
        reactFunctions.fillAndSubmitLoginForm(page, authUtility.getInitialSuperUsername(), authUtility.getInitialSuperPassword());
        page.navigate(ReactFunctions.REACT_BASE_URL + "/admin");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("VPN Devices").setExact(true)).click();
        page.getByPlaceholder("Username, email, or device name").fill(username);
        Locator row = page.locator(".admin-list-item").filter(new Locator.FilterOptions().setHasText(deviceName)).first();
        reactFunctions.handleNextAlert(page, true);
        Response response = page.waitForResponse(value -> value.url().endsWith("/revoke-user-devices"),
                () -> row.getByText("Revoke user devices", new Locator.GetByTextOptions().setExact(true)).click());
        assertEquals(200, response.status());
        assertThat(page.locator(".admin-list-item").filter(new Locator.FilterOptions().setHasText(deviceName))).hasCount(0);
        assertFalse(vpn.containsDevice(first.get("id").getAsString(), token));
        assertFalse(vpn.containsDevice(second.get("id").getAsString(), token));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
    public void normalUserHasNoVpnNavigationTest() {
        assertEquals(200, authFunctions.updateRole("USER", username, authFunctions.authenticateInitialSuperUser()).status());
        // Use a fresh browser session and fresh JWT claims after the role change.
        context.clearCookies();
        reactFunctions.navigateToLogin(page);
        reactFunctions.fillAndSubmitLoginForm(page, username, password);
        assertThat(page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("VPN").setExact(true))).hasCount(0);
    }
}
