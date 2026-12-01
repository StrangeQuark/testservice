package com.strangequark.vpnservice;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "VPNSERVICE_INTEGRATION", matches = "true")
@EnabledIfEnvironmentVariable(named = "AUTHSERVICE_INTEGRATION", matches = "true")
public class VpnAccessTests extends VpnTestsBase {
    @Test
    public void missingAndInvalidCredentialsAreRejectedTest() {
        assertEquals(401, vpn.request("/get-devices", "GET", null, null).status());
        assertEquals(401, vpn.request("/get-devices", "GET", null, "invalid-token").status());
    }

    @Test
    public void normalUserCannotCreateDevicesTest() {
        TestUser user = createUser("USER");
        var response = vpn.request("/create-device", "POST", Map.of("deviceName", "phase_three_" + UUID.randomUUID()), user.token());
        try {
            assertEquals(403, response.status());
        } finally {
            if(response.ok()) {
                String id = JsonParser.parseString(response.text()).getAsJsonObject().get("id").getAsString();
                assertEquals(200, vpn.request("/admin/revoke-device", "DELETE", Map.of("deviceId", id), auth.authenticateInitialSuperUser()).status());
            }
        }
    }

    @Test
    public void serviceAccountCannotCreateDevicesTest() {
        String token = auth.extractJwt(auth.serviceAccountAuthenticate("test"));
        assertEquals(403, vpn.request("/create-device", "POST", Map.of("deviceName", "phase_three_" + UUID.randomUUID()), token).status());
    }

    @Test
    public void developerAndAdminCanCreateTheirOwnDevicesTest() {
        for(String role : new String[]{"DEVELOPER", "ADMIN"}) {
            TestUser user = createUser(role);
            var device = vpn.createDevice("phase_three_" + UUID.randomUUID(), user.token());
            assertEquals(user.id(), device.get("userId").getAsString());
        }
    }

    @Test
    public void usersCannotSeeRotateOrRevokeAnotherUsersDeviceTest() {
        TestUser owner = createUser("DEVELOPER");
        TestUser other = createUser("DEVELOPER");
        String id = vpn.createDevice("phase_three_" + UUID.randomUUID(), owner.token()).get("id").getAsString();
        assertFalse(vpn.containsDevice(id, other.token()));
        assertEquals(403, vpn.request("/rotate-device", "POST", Map.of("deviceId", id), other.token()).status());
        assertEquals(403, vpn.request("/revoke-device", "DELETE", Map.of("deviceId", id), other.token()).status());
        assertTrue(vpn.containsDevice(id, owner.token()));
    }

    @Test
    public void developerCannotUseManagementEndpointsTest() {
        TestUser user = createUser("DEVELOPER");
        String id = vpn.createDevice("phase_three_" + UUID.randomUUID(), user.token()).get("id").getAsString();
        assertEquals(403, vpn.request("/get-all-devices", "GET", null, user.token()).status());
        assertEquals(403, vpn.request("/admin/revoke-device", "DELETE", Map.of("deviceId", id), user.token()).status());
        assertEquals(403, vpn.request("/revoke-user-devices", "POST", Map.of("userId", user.id()), user.token()).status());
        assertTrue(vpn.containsDevice(id, user.token()));
    }

    @Test
    public void managerCanRevokeOneUsersDevicesWithoutAffectingAnotherTest() {
        TestUser owner = createUser("DEVELOPER");
        TestUser other = createUser("DEVELOPER");
        String first = vpn.createDevice("phase_three_" + UUID.randomUUID(), owner.token()).get("id").getAsString();
        String second = vpn.createDevice("phase_three_" + UUID.randomUUID(), owner.token()).get("id").getAsString();
        String retained = vpn.createDevice("phase_three_" + UUID.randomUUID(), other.token()).get("id").getAsString();
        String superToken = auth.authenticateInitialSuperUser();
        assertEquals(200, vpn.request("/revoke-user-devices", "POST", Map.of("userId", owner.id()), superToken).status());
        assertFalse(vpn.containsDevice(first, owner.token()));
        assertFalse(vpn.containsDevice(second, owner.token()));
        assertTrue(vpn.containsDevice(retained, other.token()));
    }

    @Test
    public void managementAuthorizationCanBeGrantedAndRemovedTest() {
        TestUser owner = createUser("DEVELOPER");
        TestUser manager = createUser("ADMIN");
        String id = vpn.createDevice("phase_three_" + UUID.randomUUID(), owner.token()).get("id").getAsString();
        String superToken = auth.authenticateInitialSuperUser();
        assertEquals(200, auth.addAuthorizationsToUser(manager.username(), java.util.List.of("VPN_MANAGEMENT"), superToken).status());
        // Issue a fresh token after authorization changes.
        assertEquals(200, auth.authenticate(manager.username(), "testPassword123!").status());
        String managerToken = auth.extractJwt(auth.serveAccessToken());
        assertEquals(200, vpn.request("/admin/revoke-device", "DELETE", Map.of("deviceId", id), managerToken).status());
        assertFalse(vpn.containsDevice(id, owner.token()));
        assertEquals(200, auth.removeAuthorizations(manager.username(), java.util.List.of("VPN_MANAGEMENT"), superToken).status());
        assertEquals(200, auth.authenticate(manager.username(), "testPassword123!").status());
        managerToken = auth.extractJwt(auth.serveAccessToken());
        assertEquals(403, vpn.request("/get-all-devices", "GET", null, managerToken).status());
    }
}
