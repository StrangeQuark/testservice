package com.strangequark.vpnservice;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "VPNSERVICE_INTEGRATION", matches = "true")
public class VpnTests extends VpnTestsBase {
    private String token;

    @BeforeEach
    public void prepareUser() {
        token = auth == null ? null : createUser("DEVELOPER").token();
    }

    @Test
    public void healthcheckTest() {
        assertEquals(200, vpn.request("/health", "GET", null, null).status());
    }

    @Test
    public void createConfigurationAndQrCodeTest() throws Exception {
        var device = vpn.createDevice("phase_three_" + UUID.randomUUID(), token);
        VpnFunctions.assertConfiguration(device);
        assertTrue(vpn.containsDevice(device.get("id").getAsString(), token));
    }

    @Test
    public void deviceListDoesNotExposeConfigurationTest() {
        var device = vpn.createDevice("phase_three_" + UUID.randomUUID(), token);
        var response = vpn.request("/get-devices", "GET", null, token);
        assertEquals(200, response.status());
        var listed = JsonParser.parseString(response.text()).getAsJsonArray().asList().stream()
                .map(value -> value.getAsJsonObject())
                .filter(value -> value.get("id").equals(device.get("id"))).findFirst().orElseThrow();
        assertFalse(listed.has("configuration"));
        assertFalse(listed.has("qrCode"));
        assertFalse(listed.has("privateKey"));
    }

    @Test
    public void rotatePreservesIdentityAndAddressButChangesKeyTest() throws Exception {
        var original = vpn.createDevice("phase_three_" + UUID.randomUUID(), token);
        var response = vpn.request("/rotate-device", "POST", Map.of("deviceId", original.get("id").getAsString()), token);
        assertEquals(200, response.status());
        var rotated = JsonParser.parseString(response.text()).getAsJsonObject();
        assertEquals(original.get("id"), rotated.get("id"));
        assertEquals(original.get("vpnAddress"), rotated.get("vpnAddress"));
        assertTrue(!VpnFunctions.privateKey(original.get("configuration").getAsString())
                .equals(VpnFunctions.privateKey(rotated.get("configuration").getAsString())), "Rotation must replace the private key");
        VpnFunctions.assertConfiguration(rotated);
    }

    @Test
    public void revokeRemovesDeviceAndPreventsRotationTest() {
        var device = vpn.createDevice("phase_three_" + UUID.randomUUID(), token);
        String id = device.get("id").getAsString();
        assertEquals(200, vpn.request("/revoke-device", "DELETE", Map.of("deviceId", id), token).status());
        assertFalse(vpn.containsDevice(id, token));
        assertEquals(404, vpn.request("/rotate-device", "POST", Map.of("deviceId", id), token).status());
    }

    @Test
    public void blankNameAndMissingDeviceAreRejectedTest() {
        assertEquals(400, vpn.request("/create-device", "POST", Map.of("deviceName", " "), token).status());
        assertEquals(400, vpn.request("/rotate-device", "POST", Map.of(), token).status());
        assertEquals(404, vpn.request("/revoke-device", "DELETE", Map.of("deviceId", UUID.randomUUID().toString()), token).status());
    }

    @Test
    public void createdDevicesHaveDistinctAddressesTest() {
        var first = vpn.createDevice("phase_three_" + UUID.randomUUID(), token);
        var second = vpn.createDevice("phase_three_" + UUID.randomUUID(), token);
        assertNotEquals(first.get("id"), second.get("id"));
        assertNotEquals(first.get("vpnAddress"), second.get("vpnAddress"));
    }
}
