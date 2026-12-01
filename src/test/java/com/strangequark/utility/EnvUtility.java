package com.strangequark.utility;

import io.github.cdimascio.dotenv.Dotenv;

public class EnvUtility {
    public static boolean isIntegrationEnabled(String integrationName) {
        String name = integrationName + "SERVICE_INTEGRATION";
        String value = getEnvVar(name);

        if(!value.equals("true") && !value.equals("false"))
            throw new IllegalStateException(name + " must be true or false");

        return Boolean.parseBoolean(value);
    }

    public static String getEnvVar(String varName) {
        String envVar = System.getenv(varName);
        if(envVar == null || envVar.isEmpty()) {
            Dotenv dotenv = Dotenv.configure().ignoreIfMissing().load();
            envVar = dotenv.get(varName);
        }
        if(envVar == null || envVar.isEmpty()) {
            throw new IllegalStateException(varName + " is not set in environment variables or .env file.");
        }

        return envVar;
    }
}
