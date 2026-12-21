package org.metadatacenter.cedar.terminology.resources;

import io.dropwizard.testing.DropwizardTestSupport;
import io.dropwizard.testing.ResourceHelpers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.metadatacenter.cedar.terminology.LocalStoreTestProperties;
import org.metadatacenter.cedar.terminology.TerminologyServerApplication;
import org.metadatacenter.cedar.terminology.TerminologyServerConfiguration;
import org.metadatacenter.config.environment.CedarEnvironmentSource;
import org.metadatacenter.terms.store.CatalogStore;
import org.metadatacenter.terms.store.SnapshotStore;

/** The generated domains enumerate their own members. No live ontology is needed. */
@Tag("integration")
class ConnectedTerminologyTest {
  @Test void holdEvaluator() throws Exception {
    Path dir = Path.of(System.getProperty("vc.smoke"));
    var environment = new HashMap<>(CedarEnvironmentSource.getAll());
    environment.put("CEDAR_TERMINOLOGY_HTTP_PORT", "0");
    environment.put("CEDAR_TERMINOLOGY_ADMIN_PORT", "0");
    environment.put("CEDAR_BIOPORTAL_REST_BASE", "http://127.0.0.1:1/");
    CedarEnvironmentSource.setOverride(environment);
    Path catalog = dir.resolve("catalog.sqlite");
    Path file = dir.resolve("local.sqlite");
    String version;
    try (var snapshot = SnapshotStore.openFile(file.toString())) {
      snapshot.initSchema();
      for (int i = 0; i < 11; i++) snapshot.addConcept("https://example.org/codes/" + i, "Code " + i);
      snapshot.materialize();
      version = snapshot.normalizedContentHash(true);
    }
    try (var store = CatalogStore.openFile(catalog.toString())) {
      store.initSchema();
      store.upsertOntology(new CatalogStore.OntologyInfo("LOCAL", "Generated codes", null, "OWL"));
      store.addSnapshot(new CatalogStore.SnapshotInfo(version, "LOCAL", "1", "2025-01-01",
          "2025-01-02T00:00:00Z", "OWL", "subsumption", 11, 0, file.toString(), "local", "open"));
      store.setTag("LOCAL", CatalogStore.TAG_LATEST, version);
    }
    System.setProperty("terminologyStore.catalogPath", catalog.toString());
    System.setProperty("terminologyStore.localOntologies", "LOCAL");
    var server = new DropwizardTestSupport<>(TerminologyServerApplication.class,
        ResourceHelpers.resourceFilePath("test-config.yml"));
    try {
      server.before();
      Files.writeString(dir.resolve("terminology-port"), Integer.toString(server.getLocalPort()));
      for (int i = 0; i < 1800; i++) {
        if (Files.isRegularFile(dir.resolve("stop"))) return;
        Thread.sleep(250);
      }
      throw new AssertionError("Timed out waiting for Resource Server");
    } finally {
      server.after();
      LocalStoreTestProperties.clear();
    }
  }
}
