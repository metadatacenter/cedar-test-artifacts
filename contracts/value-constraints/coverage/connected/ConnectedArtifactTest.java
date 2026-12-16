package org.metadatacenter.cedar.artifact.resources.rest;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

@Tag("integration")
class ConnectedArtifactTest extends AbstractRestTest {
  @Test void holdEmbeddedStore() throws Exception {
    var dir = Path.of(System.getProperty("vc.smoke"));
    Files.writeString(dir.resolve("port"), Integer.toString(serverApplication.getLocalPort()));
    for (int i = 0; i < 1200; i++) {
      if (Files.isRegularFile(dir.resolve("stop"))) return;
      Thread.sleep(250);
    }
    throw new AssertionError("Timed out waiting for Resource Server");
  }
}
