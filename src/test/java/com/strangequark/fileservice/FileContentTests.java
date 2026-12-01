package com.strangequark.fileservice;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "FILESERVICE_INTEGRATION", matches = "true")
public class FileContentTests extends FileContentTestsBase {
    @Override
    protected String fileBaseUrl() {
        return FileFunctions.FILE_BASE_URL;
    }
}
