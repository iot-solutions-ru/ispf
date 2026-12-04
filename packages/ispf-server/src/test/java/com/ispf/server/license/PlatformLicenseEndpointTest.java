package com.ispf.server.license;

import com.ispf.server.config.CommercialLicenseProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PlatformLicenseEndpointTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CommercialLicenseProperties licenseProperties;

    @Test
    void licenseReportsSigningFlagsAndDoesNotReturnTheKey() throws Exception {
        mockMvc.perform(get("/api/v1/platform/license"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requireSignedBundles").value(false))
                .andExpect(jsonPath("$.publicKeyConfigured").value(false))
                .andExpect(jsonPath("$.publicKeyPem").doesNotExist());

        licenseProperties.setRequireSignedBundles(true);
        licenseProperties.setPublicKeyPem("-----BEGIN PUBLIC KEY----- secret -----END PUBLIC KEY-----");
        try {
            mockMvc.perform(get("/api/v1/platform/license"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.requireSignedBundles").value(true))
                    .andExpect(jsonPath("$.publicKeyConfigured").value(true))
                    .andExpect(content().string(not(containsString("BEGIN PUBLIC KEY"))))
                    .andExpect(content().string(not(containsString("secret"))));
        } finally {
            licenseProperties.setRequireSignedBundles(false);
            licenseProperties.setPublicKeyPem("");
        }
    }

    @Test
    void blankPemIsNotConfigured(@TempDir java.nio.file.Path tempDir) {
        CommercialLicenseProperties properties = new CommercialLicenseProperties();
        properties.setDataDir(tempDir.toString());
        properties.setRequireSignedBundles(true);
        properties.setPublicKeyPem(" \n ");
        InstallationIdService installationIdService = new InstallationIdService(properties);
        PlatformLicenseInfo info = PlatformLicenseInfo.from(
                installationIdService,
                properties,
                new PlatformLicenseStatus("community", null, null, true, "ok")
        );
        org.junit.jupiter.api.Assertions.assertTrue(info.requireSignedBundles());
        org.junit.jupiter.api.Assertions.assertFalse(info.publicKeyConfigured());
    }
}
