package com.strangequark.fileservice;

import com.google.gson.JsonParser;
import com.microsoft.playwright.APIRequestContext;
import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.FilePayload;
import com.microsoft.playwright.options.FormData;
import com.microsoft.playwright.options.RequestOptions;
import com.strangequark.authservice.AuthFunctions;
import com.strangequark.utility.AuthUtility;
import com.strangequark.utility.ExtentTestWatcher;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(ExtentTestWatcher.class)
@Tag("phase-two")
public abstract class FileContentTestsBase {
    protected static Playwright playwright;
    protected APIRequestContext request;
    protected AuthFunctions authFunctions;
    protected AuthUtility authUtility;
    protected String collectionName;
    private boolean collectionCreated;

    protected abstract String fileBaseUrl();

    protected boolean throughGateway() {
        return false;
    }

    @BeforeAll
    public static void beforeAll() {
        playwright = Playwright.create();
    }

    @BeforeEach
    public void beforeEach() {
        request = playwright.request().newContext();
        authFunctions = new AuthFunctions(request);
        authUtility = new AuthUtility(request);
        collectionName = "phase_two_" + UUID.randomUUID();
        collectionCreated = false;
        APIResponse response = post("/new-collection", Map.of("collectionName", collectionName));
        collectionCreated = response.ok();
        assertStatus(200, response);
    }

    @AfterEach
    public void afterEach() {
        try {
            assertAll("File content test cleanup",
                    () -> {
                        if(collectionCreated)
                            assertStatus(200, request.delete(fileBaseUrl() + "/delete-collection",
                                    options(Map.of("collectionName", collectionName))));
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
    public void binaryDownloadsMatchUploadedBytesTest() {
        for(int size : new int[]{0, 4097, 2 * 1024 * 1024 + 123}) {
            byte[] contents = binaryContents(size);
            String fileName = "binary_" + size + ".bin";
            assertStatus(200, upload(fileName, contents));

            APIResponse response = post("/download", file(fileName));

            assertStatus(200, response);
            assertArrayEquals(contents, response.body());
            assertEquals(Integer.toString(contents.length), response.headers().get("content-length"));
            assertTrue(response.headers().get("content-type").startsWith("application/octet-stream"));
            assertTrue(response.headers().get("content-disposition").contains(fileName));
        }
    }

    @Test
    public void zipContainsExactFileNamesAndContentsTest() throws Exception {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("first.bin", binaryContents(8193));
        files.put("résumé report.txt", "Unicode contents: π\n".getBytes(StandardCharsets.UTF_8));
        files.put("empty.dat", new byte[0]);
        for(var entry : files.entrySet())
            assertStatus(200, upload(entry.getKey(), entry.getValue()));

        APIResponse response = post("/downloadAll", Map.of("collectionName", collectionName));

        assertStatus(200, response);
        assertTrue(response.headers().get("content-type").startsWith("application/zip"));
        assertTrue(response.headers().get("content-disposition").contains(collectionName + ".zip"));
        Set<String> names = new HashSet<>();
        try(ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(response.body()), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while((entry = zip.getNextEntry()) != null) {
                assertFalse(entry.isDirectory());
                assertTrue(files.containsKey(entry.getName()), "Unexpected ZIP entry: " + entry.getName());
                assertTrue(names.add(entry.getName()), "Duplicate ZIP entry: " + entry.getName());
                assertArrayEquals(files.get(entry.getName()), zip.readAllBytes(), entry.getName());
                zip.closeEntry();
            }
        }
        assertEquals(files.keySet(), names);
    }

    @Test
    public void streamingRangesReturnExactBytesAndHeadersTest() {
        byte[] contents = binaryContents(2 * 1024 * 1024 + 37);
        String fileName = "ranges.bin";
        assertStatus(200, upload(fileName, contents));
        long[][] regions = {{0, 31}, {1024 * 1024 - 19, 1024 * 1024 + 24}, {contents.length - 29, contents.length - 1}};

        for(long[] region : regions) {
            APIResponse response = stream(fileName, "bytes=" + region[0] + "-" + region[1]);
            assertRegion(response, contents, (int) region[0], (int) region[1]);
        }

        assertRegion(stream(fileName, "bytes=-23"), contents, contents.length - 23, contents.length - 1);
        assertRegion(stream(fileName, "bytes=" + (contents.length - 29) + "-"), contents,
                contents.length - 29, contents.length - 1);
    }

    @Test
    public void streamedChunksReassembleOriginalFileTest() throws Exception {
        byte[] contents = binaryContents(2 * 1024 * 1024 + 123);
        String fileName = "chunks.bin";
        assertStatus(200, upload(fileName, contents));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        Pattern contentRange = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");
        int start = 0;
        int requests = 0;

        while(start < contents.length) {
            APIResponse response = stream(fileName, "bytes=" + start + "-");
            assertStatus(206, response);
            var range = contentRange.matcher(response.headers().get("content-range"));
            assertTrue(range.matches());
            int end = Integer.parseInt(range.group(2));
            assertEquals(start, Integer.parseInt(range.group(1)));
            assertEquals(contents.length, Integer.parseInt(range.group(3)));
            assertTrue(end >= start && end < contents.length);
            assertRegion(response, contents, start, end);
            output.write(response.body());
            start = end + 1;
            requests++;
        }

        assertTrue(requests > 1, "The payload must exercise multiple encrypted chunks");
        assertArrayEquals(contents, output.toByteArray());
    }

    @Test
    public void invalidRangesKeepRangeErrorHeadersTest() {
        byte[] contents = binaryContents(4097);
        String fileName = "invalid-range.bin";
        assertStatus(200, upload(fileName, contents));

        for(String range : List.of("bytes=" + contents.length + "-", "bytes=0-1,4-5", "bytes=-")) {
            APIResponse response = stream(fileName, range);

            assertEquals(416, response.status());
            assertEquals("bytes", response.headers().get("accept-ranges"));
            assertEquals("bytes */" + contents.length, response.headers().get("content-range"));
            assertEquals(0, response.body().length);
        }
    }

    @Test
    public void deletingFileRemovesMetadataAndDownloadAccessTest() {
        String fileName = "deleted.bin";
        assertStatus(200, upload(fileName, binaryContents(4097)));
        APIResponse listing = post("/get-all", Map.of("collectionName", collectionName));
        assertStatus(200, listing);
        assertTrue(JsonParser.parseString(listing.text()).getAsJsonArray().asList().stream()
                .anyMatch(value -> fileName.equals(value.getAsString())));

        assertStatus(200, request.delete(fileBaseUrl() + "/delete", options(file(fileName))));
        listing = post("/get-all", Map.of("collectionName", collectionName));
        assertStatus(200, listing);
        assertTrue(JsonParser.parseString(listing.text()).getAsJsonArray().isEmpty());
        assertEquals(404, post("/download", file(fileName)).status());
    }

    protected APIResponse upload(String fileName, byte[] contents) {
        return request.post(fileBaseUrl() + "/upload", authUtility.authorize(RequestOptions.create().setMultipart(
                FormData.create().set("collectionName", collectionName)
                        .set("file", new FilePayload(fileName, "application/octet-stream", contents)))));
    }

    protected APIResponse post(String path, Object body) {
        return request.post(fileBaseUrl() + path, options(body));
    }

    protected RequestOptions options(Object body) {
        return authUtility.authorize(RequestOptions.create().setData(body));
    }

    protected Map<String, String> file(String fileName) {
        return Map.of("collectionName", collectionName, "fileName", fileName);
    }

    protected byte[] binaryContents(int size) {
        byte[] contents = new byte[size];
        new Random(71).nextBytes(contents);
        return contents;
    }

    private APIResponse stream(String fileName, String range) {
        return request.get(fileBaseUrl() + "/stream", authUtility.authorize(RequestOptions.create()
                .setQueryParam("collectionName", collectionName).setQueryParam("fileName", fileName).setHeader("Range", range)));
    }

    private void assertRegion(APIResponse response, byte[] contents, int start, int end) {
        assertStatus(206, response);
        assertEquals("bytes", response.headers().get("accept-ranges"));
        assertEquals("bytes " + start + "-" + end + "/" + contents.length, response.headers().get("content-range"));
        assertEquals(Integer.toString(end - start + 1), response.headers().get("content-length"));
        assertArrayEquals(Arrays.copyOfRange(contents, start, end + 1), response.body());
    }

    private void assertStatus(int status, APIResponse response) {
        assertEquals(status, response.status(), "File request failed: " + response.url());
        if(throughGateway())
            assertEquals("Gateway Service", response.headers().get("x-powered-by"));
    }
}
