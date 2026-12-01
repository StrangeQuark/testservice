package com.strangequark.vpnservice;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.microsoft.playwright.APIRequestContext;
import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.options.RequestOptions;
import com.strangequark.utility.EnvUtility;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class VpnFunctions {
    private final APIRequestContext request;
    private final String baseUrl;
    private final Map<String, String> createdDevices = new LinkedHashMap<>();

    public VpnFunctions(APIRequestContext request) {
        this.request = request;
        baseUrl = EnvUtility.getEnvVar("VPN_BASE_URL");
    }

    public APIResponse request(String path, String method, Object body, String token) {
        RequestOptions options = RequestOptions.create().setMethod(method);
        if(body != null)
            options.setData(body);
        if(token != null)
            options.setHeader("Authorization", "Bearer " + token);
        return request.fetch(baseUrl + path, options);
    }

    public JsonObject createDevice(String name, String token) {
        APIResponse response = request("/create-device", "POST", Map.of("deviceName", name), token);
        assertEquals(200, response.status(), "VPN device creation failed");
        JsonObject device = JsonParser.parseString(response.text()).getAsJsonObject();
        trackDevice(device, token);
        return device;
    }

    public void trackDevice(JsonObject device, String token) {
        createdDevices.put(device.get("id").getAsString(), token);
    }

    public boolean containsDevice(String id, String token) {
        APIResponse response = request("/get-devices", "GET", null, token);
        assertEquals(200, response.status(), "Unable to list VPN devices");
        return JsonParser.parseString(response.text()).getAsJsonArray().asList().stream()
                .anyMatch(device -> device.getAsJsonObject().get("id").getAsString().equals(id));
    }

    public void cleanupCreatedResources() {
        assertAll("VPN device cleanup", createdDevices.entrySet().stream().map(device ->
                (org.junit.jupiter.api.function.Executable) () -> {
                    APIResponse response = request("/revoke-device", "DELETE", Map.of("deviceId", device.getKey()), device.getValue());
                    assertTrue(response.status() == 200 || response.status() == 404, "Unable to clean up a test VPN device");
                }));
        createdDevices.clear();
    }

    public static void assertConfiguration(JsonObject device) throws Exception {
        String configuration = device.get("configuration").getAsString();
        assertTrue(configuration.startsWith("[Interface]\n"));
        assertTrue(configuration.contains("\n[Peer]\n"));
        assertTrue(configuration.contains("Address = " + device.get("vpnAddress").getAsString() + "/32\n"));
        assertTrue(configuration.contains("\nEndpoint = "));
        assertTrue(configuration.contains("\nAllowedIPs = "));
        assertEquals(32, Base64.getDecoder().decode(privateKey(configuration)).length);
        assertQrCode(device.get("qrCode").getAsString(), configuration);
    }

    public static void assertQrCode(String qrCode, String configuration) throws Exception {
        assertTrue(qrCode.startsWith("data:image/png;base64,"));
        byte[] png = Base64.getDecoder().decode(qrCode.substring("data:image/png;base64,".length()));
        var image = ImageIO.read(new ByteArrayInputStream(png));
        assertNotNull(image, "QR response must contain a PNG image");
        var bitmap = new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(image)));
        String decoded = new MultiFormatReader().decode(bitmap).getText();
        assertTrue(configuration.equals(decoded), "QR code must encode the exact WireGuard configuration");
    }

    public static String privateKey(String configuration) {
        return configuration.lines().filter(line -> line.startsWith("PrivateKey = "))
                .findFirst().orElseThrow().substring("PrivateKey = ".length());
    }
}
