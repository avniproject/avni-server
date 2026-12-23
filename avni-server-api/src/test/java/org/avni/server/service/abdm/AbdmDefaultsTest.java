package org.avni.server.service.abdm;

import org.junit.Test;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

// The settings the server ships with, read from the files themselves: a profile's file overrides application.properties,
// and "dev" is the profile of any server that sets no OPENCHS_MODE, so one that turned ABDM's jobs on ran them there.
public class AbdmDefaultsTest {
    private static final Path RESOURCES = Path.of("src/main/resources");

    @Test
    public void noProfileRunsTheBackgroundJobsUnlessTheServerAsksForThem() throws IOException {
        assertEquals("${ABDM_JOBS_ENABLED:false}", properties(RESOURCES.resolve("application.properties")).getProperty("abdm.jobs.enabled"));
        assertEquals(List.of(), profilesSetting("abdm.jobs.enabled"));
    }

    @Test
    public void noProfileAllowsEkasSandboxUnlessTheServerAsksForIt() throws IOException {
        assertEquals("${AVNI_EKA_ALLOWED_ENVIRONMENTS:production}",
                properties(RESOURCES.resolve("application.properties")).getProperty("avni.eka.allowedEnvironments"));
        assertEquals(List.of(), profilesSetting("avni.eka.allowedEnvironments"));
    }

    private static List<String> profilesSetting(String key) throws IOException {
        List<Path> profiles;
        try (Stream<Path> files = Files.list(RESOURCES)) {
            profiles = files.filter(f -> f.getFileName().toString().matches("application-.+\\.(properties|ya?ml)")).sorted().toList();
        }
        assertFalse("no profile file was found, so nothing was checked", profiles.isEmpty());
        List<String> setting = new java.util.ArrayList<>();
        for (Path profile : profiles) if (properties(profile).containsKey(key)) setting.add(profile.getFileName().toString());
        return setting;
    }

    private static Properties properties(Path file) throws IOException {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file)) {
            properties.load(reader);
        }
        return properties;
    }
}
