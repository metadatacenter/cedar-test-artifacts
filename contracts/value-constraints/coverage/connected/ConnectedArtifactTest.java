package org.metadatacenter.cedar.artifact.resources.rest;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import org.metadatacenter.cedar.artifact.resources.utils.TestUtil;
import org.metadatacenter.util.test.CedarTestEnvironment;
import org.metadatacenter.util.test.TestAuthUtil;

@Tag("integration")
class ConnectedArtifactTest extends AbstractRestTest {
  @Test void holdEmbeddedStore() throws Exception {
    // Resource authenticates open reads as the built-in administrator after checking visibility.
    // Artifact does not receive the admin setting. Give its private test store the same synthetic
    // identity that Resource seeds in its graph, as the two services ordinarily share that store.
    var config = TestUtil.getCedarConfig();
    var users = TestAuthUtil.getInMemoryUserService(config);
    var admin = users.findUser(TestAuthUtil.getAdminUser(config).getResourceId());
    admin.getApiKeys().get(0).setKey(CedarTestEnvironment.build().get("CEDAR_ADMIN_USER_API_KEY"));
    users.createUser(admin);
    var dir = Path.of(System.getProperty("vc.smoke"));
    Files.writeString(dir.resolve("port"), Integer.toString(serverApplication.getLocalPort()));
    for (int i = 0; i < 1200; i++) {
      if (Files.isRegularFile(dir.resolve("stop"))) return;
      Thread.sleep(250);
    }
    throw new AssertionError("Timed out waiting for Resource Server");
  }
}
