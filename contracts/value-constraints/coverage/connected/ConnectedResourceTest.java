package org.metadatacenter.cedar.resource.resources;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.dropwizard.testing.DropwizardTestSupport;
import io.dropwizard.testing.ResourceHelpers;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.metadatacenter.cedar.resource.ClassScopedSearchPermissionServices;
import org.metadatacenter.cedar.resource.ResourceServerApplication;
import org.metadatacenter.cedar.resource.ResourceServerConfiguration;
import org.metadatacenter.config.CedarConfig;
import org.metadatacenter.config.environment.CedarEnvironmentVariableProvider;
import org.metadatacenter.model.CedarResourceType;
import org.metadatacenter.model.SystemComponent;
import org.metadatacenter.server.search.elasticsearch.service.NoOpNodeIndexingService;
import org.metadatacenter.server.search.util.IndexUtils;
import org.metadatacenter.server.security.model.permission.resource.ResourcePermissionUser;
import org.metadatacenter.server.security.model.permission.resource.ResourcePermissionUserPermissionPair;
import org.metadatacenter.server.security.model.permission.resource.ResourcePermissionsRequest;
import org.metadatacenter.server.security.model.permission.resource.ResourceRole;
import org.metadatacenter.util.artifact.ArtifactYamlTranscoder;
import org.metadatacenter.util.json.JsonMapper;
import org.metadatacenter.util.test.EmbeddedCedarNeo4j;
import org.metadatacenter.util.test.TestAuthUtil;
import org.metadatacenter.util.test.TestHttpClient;

@Tag("integration")
class ConnectedResourceTest {
  private static final com.sun.net.httpserver.HttpServer TERMINOLOGY;
  private static final String HASH = "a".repeat(64);
  private static volatile boolean unavailable = true;
  static final java.util.concurrent.atomic.AtomicInteger terminologyCalls =
      new java.util.concurrent.atomic.AtomicInteger();
  // Tests can install specific (acronym, release) pairs. Unknown and floating lookups still fail.
  static final Map<String, String> extraReleaseRoutes = new java.util.concurrent.ConcurrentHashMap<>();
  static final java.util.Queue<String> extraReleaseChecks = new java.util.concurrent.ConcurrentLinkedQueue<>();
  static {
    String port;
    try {
      TERMINOLOGY = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
      TERMINOLOGY.createContext("/", exchange -> {
        terminologyCalls.incrementAndGet();
        String route = exchange.getRequestURI().toString();
        // Release lookups use the deterministic stub below. Exercise real evaluation for
        // explicit domains in the isolated terminology JVM. No external service is contacted.
        if (route.equals("/value-constraints/expand") || route.equals("/bioportal/validate-term")) {
          String portNumber = Files.readString(Path.of(System.getProperty("vc.smoke"), "terminology-port")).trim();
          var evaluation = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + portNumber + route))
              .header("Content-Type", "application/json")
              .POST(HttpRequest.BodyPublishers.ofByteArray(exchange.getRequestBody().readAllBytes())).build();
          try {
            var response = TestHttpClient.send(evaluation);
            byte[] payload = response.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(response.statusCode(), payload.length);
            try (var out = exchange.getResponseBody()) { out.write(payload); }
          } catch (Exception e) {
            throw new IOException("Isolated evaluation failed", e);
          }
          return;
        }
        boolean floating = route.equals("/versions/current?source_acronym=CL");
        String release = extraReleaseRoutes.get(route);
        if (release != null) extraReleaseChecks.add(route);
        boolean known = floating || route.equals("/bioportal/ontologies/CL/versions?version_id=" + HASH)
            || release != null;
        String result = "".equals(release) ? "[]" : floating ? "{\"id\":\"" + HASH + "\"}" :
            "[{\"versionId\":\"" + (release == null ? HASH : release) + "\",\"latest\":false}]";
        byte[] bytes = result.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(unavailable || !known ? 503 : 200, bytes.length);
        try (var out = exchange.getResponseBody()) { out.write(bytes); }
      });
      TERMINOLOGY.start();
      port = Files.readString(Path.of(System.getProperty("vc.smoke"), "port")).trim();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    EmbeddedCedarNeo4j.startAndRedirectEnvironment(Map.of(
        "CEDAR_TERMINOLOGY_SERVER_HOST", "127.0.0.1",
        "CEDAR_TERMINOLOGY_HTTP_PORT", Integer.toString(TERMINOLOGY.getAddress().getPort()),
        "CEDAR_RESOURCE_HTTP_PORT", "0",
        "CEDAR_RESOURCE_ADMIN_PORT", "0",
        "CEDAR_REDIS_PERSISTENT_PORT", "1",
        "CEDAR_ARTIFACT_SERVER_HOST", "127.0.0.1",
        "CEDAR_ARTIFACT_HTTP_PORT", port,
        "CEDAR_OPENSEARCH_HOST", "127.0.0.1",
        "CEDAR_OPENSEARCH_REST_PORT", "1"));
  }

  static final DropwizardTestSupport<ResourceServerConfiguration> SERVER =
      new DropwizardTestSupport<>(ResourceServerApplication.class,
          ResourceHelpers.resourceFilePath("test-config.yml"));

  private static CedarConfig cedarConfig;
  static String authHeader;

  @BeforeAll
  public static void oneTimeSetUp() throws Exception {
    SERVER.before();
    cedarConfig = CedarConfig.getInstance(CedarEnvironmentVariableProvider.getFor(SystemComponent.SERVER_RESOURCE));
    TestAuthUtil.installInMemoryUserService(cedarConfig);
    authHeader = TestAuthUtil.getTestUser1AuthHeader(cedarConfig);
    EmbeddedCedarNeo4j.seed(cedarConfig);

    AbstractResourceServerResource.injectArtifactDeletionCompletionService(
        new org.metadatacenter.cedar.resource.deletion.ArtifactDeletionCompletionService(cedarConfig,
            org.metadatacenter.bridge.CedarDataServices.getInstance().getNeoUserService(),
            new NoOpNodeIndexingService(cedarConfig)));
    AbstractResourceServerResource.injectServices(
        new NoOpNodeIndexingService(cedarConfig),
        new IndexUtils(cedarConfig).getNodeSearchingService(),
        ClassScopedSearchPermissionServices.open(cedarConfig));

  }

  @AfterAll
  public static void oneTimeTearDown() {
    try { SERVER.after(); } finally { TERMINOLOGY.stop(0); }
  }

  private static final String JSON = "application/json";
  private static final String YAML = "application/yaml";
  private static final String ROOT = "/value-constraints";
  private static HttpResponse<String> request(String method, String path, String auth, String input, String body,
      String accept, String etag, Integer... expected) throws Exception {
    var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + SERVER.getLocalPort() + path))
        .timeout(java.time.Duration.ofSeconds(20)).header("Accept", accept).header("Content-Type", input);
    if (auth != null) b.header("Authorization", auth);
    if (etag != null) b.header(method.equals("GET") ? "If-None-Match" : "If-Match", etag);
    var response = TestHttpClient.send(b.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
        : HttpRequest.BodyPublishers.ofString(body)).build());
    System.out.println("VC HTTP " + method + " " + path.replaceAll("https%[^/?]+", "{id}") + " as " +
        (auth == null ? "anonymous" : auth.equals(authHeader) ? "owner" : "other") +
        " " + accept + " => " + response.statusCode());
    Assertions.assertTrue(java.util.Arrays.asList(expected).contains(response.statusCode()),
        () -> "Expected " + java.util.Arrays.toString(expected) + ", received " + response.statusCode()
            + " : " + response.body().substring(0, Math.min(response.body().length(), 650)));
    return response;
  }

  static String createTestFolder(String name) throws Exception {
    String folder = JsonMapper.STRICT_MAPPER.createObjectNode().put("folderId", TestAuthUtil.getTestUser1(cedarConfig).getHomeFolderId())
        .put("schema:name", name).put("schema:description", "Synthetic").toString();
    var root = request("POST", "/folders", authHeader, JSON, folder, JSON, null, 201);
    return JsonMapper.STRICT_MAPPER.readTree(root.body()).path("@id").asText();
  }

  /** Exercise both services. A new external binding must invalidate a previously safe confirmation. */
  private static void checkRecursiveDeletion(String body, String publish) throws Exception {
    var mapper = JsonMapper.STRICT_MAPPER;
    String folderId = URLEncoder.encode(createTestFolder("Disposable constraint folder"), StandardCharsets.UTF_8);
    String query = "?folder_id=" + folderId;
    String planPath = "/folders/" + folderId + "/deletion";
    var created = request("POST", ROOT + query, authHeader, YAML,
        body.replace("Specimen identifier", "Inside folder"), JSON, null, 201);
    String id = mapper.readTree(created.body()).path("@id").asText();
    String target = ROOT + "/" + URLEncoder.encode(id, StandardCharsets.UTF_8);
    request("PATCH", target + "/publication", authHeader, JSON, publish, JSON,
        created.headers().firstValue("ETag").orElseThrow(), 200);
    String binding = "type: text-field\nname: Inside consumer\ndescription: Synthetic\n"
        + "constraint:\n  id: " + id + "\n  version: 1.2.2\n";
    var inside = request("POST", "/template-fields" + query, authHeader, YAML, binding, JSON, null, 201);
    String insideId = mapper.readTree(inside.body()).path("@id").asText();
    JsonNode safe = mapper.readTree(request("GET", planPath, authHeader, JSON, null, JSON, null, 200).body());
    Assertions.assertTrue(safe.path("allowed").asBoolean(), safe::toString);
    Assertions.assertEquals(1, safe.at("/counts/value-constraint").asInt());
    Assertions.assertEquals(1, safe.at("/counts/field").asInt());
    String confirmation = mapper.createObjectNode().put("token", safe.path("token").asText()).toString();
    var outside = request("POST", "/template-fields", authHeader, YAML, binding.replace("Inside consumer",
        "Private outside consumer"), JSON, null, 201);
    String outsideId = mapper.readTree(outside.body()).path("@id").asText();
    var changed = request("POST", planPath, authHeader, JSON, confirmation, JSON, null, 409);
    Assertions.assertFalse(changed.body().contains(outsideId));
    var blocked = request("GET", planPath, authHeader, JSON, null, JSON, null, 200);
    Assertions.assertFalse(mapper.readTree(blocked.body()).path("allowed").asBoolean(true));
    Assertions.assertFalse(blocked.body().contains(outsideId));
    Assertions.assertFalse(blocked.body().contains("Private outside consumer"));
    request("GET", "/template-fields/" + URLEncoder.encode(insideId, StandardCharsets.UTF_8),
        authHeader, JSON, null, JSON, null, 200);
    request("DELETE", "/template-fields/" + URLEncoder.encode(outsideId, StandardCharsets.UTF_8),
        authHeader, JSON, null, JSON, outside.headers().firstValue("ETag").orElseThrow(), 204);
    var current = mapper.readTree(request("GET", planPath, authHeader, JSON, null, JSON, null, 200).body());
    var done = request("POST", planPath, authHeader, JSON,
        mapper.createObjectNode().put("token", current.path("token").asText()).toString(), JSON, null, 200);
    Assertions.assertEquals("completed", mapper.readTree(done.body()).path("status").asText(), done::body);
    Assertions.assertEquals(1, mapper.readTree(done.body()).at("/deleted/value-constraint").asInt());
    request("GET", target, authHeader, JSON, null, JSON, null, 404, 403);
  }

  private static String grants(boolean viewer) throws Exception {
    var permissions = new ResourcePermissionsRequest();
    permissions.setOwner(new ResourcePermissionUser(TestAuthUtil.getTestUser1(cedarConfig).getId()));
    if (viewer) {
      permissions.getUserPermissions().add(new ResourcePermissionUserPermissionPair(
          new ResourcePermissionUser(TestAuthUtil.getTestUser2(cedarConfig).getId()), ResourceRole.VIEWER));
    }
    return JsonMapper.STRICT_MAPPER.writeValueAsString(permissions);
  }

  @Test void lifecycleAndBindings() throws Exception {
    String body = Files.readString(Path.of(System.getProperty("vc.smoke"), "text.minimal.yaml"));
    String other = TestAuthUtil.getTestUser2AuthHeader(cedarConfig);
    Assertions.assertNotEquals(other, authHeader);
    request("POST", ROOT, null, YAML, body, JSON, null, 401);
    request("POST", ROOT, authHeader, JSON, "{}", JSON, null, 400, 422);
    var bound = (ObjectNode) JsonMapper.STRICT_MAPPER.readTree(Files.readString(
        Path.of(System.getProperty("vc.smoke"), "bound-text.json")));
    bound.putNull("@id");
    var refused = request("POST", "/template-fields", authHeader, JSON, bound.toString(), JSON, null, 403);
    Assertions.assertEquals("dependency-unavailable",
        JsonMapper.STRICT_MAPPER.readTree(refused.body()).at("/errorReasonKey").asText());
    ObjectNode referenceField = bound.deepCopy();
    bound.remove("_valueConstraintRef");
    bound.put("schema:schemaVersion", "1.6.0");
    request("POST", "/template-fields", authHeader, JSON, bound.toString(), JSON, null, 201);
    var created = request("POST", ROOT, authHeader, YAML, body, JSON, null, 201);
    JsonNode node = JsonMapper.STRICT_MAPPER.readTree(created.body());
    String id = node.path("@id").asText();
    Assertions.assertTrue(id.contains("/value-constraints/"), id);
    Assertions.assertEquals("0.0.1", node.path("pav:version").asText());
    String path = ROOT + "/" + URLEncoder.encode(id, StandardCharsets.UTF_8);
    String etag = created.headers().firstValue("ETag").orElseThrow();
    var read = request("GET", path, authHeader, JSON, null, JSON, null, 200);
    String chosen = cedarConfig.getLinkedDataUtil().buildNewLinkedDataId(CedarResourceType.VALUE_CONSTRAINT);
    String at = ROOT + "/" + URLEncoder.encode(chosen, StandardCharsets.UTF_8);
    ObjectNode initial = ((ObjectNode) node).deepCopy();
    initial.put("@id", chosen);
    request("PUT", at, authHeader, JSON, initial.toString(), JSON, etag, 412);
    var inserted = request("PUT", at, authHeader, JSON, initial.toString(), JSON, null, 201);
    String insertedTag = inserted.headers().firstValue("ETag").orElseThrow();
    Assertions.assertEquals(chosen, JsonMapper.STRICT_MAPPER.readTree(inserted.body()).path("@id").asText());
    request("PUT", at, authHeader, JSON, initial.toString(), JSON, null, 428);
    request("GET", at, authHeader, JSON, null, JSON, insertedTag, 304);
    request("DELETE", at, authHeader, JSON, null, JSON, insertedTag, 204);
    String readEtag = read.headers().firstValue("ETag").orElseThrow();
    Assertions.assertEquals(node, JsonMapper.STRICT_MAPPER.readTree(read.body()));
    request("GET", path, null, JSON, null, JSON, null, 401);
    for (String suffix : List.of("", "/permissions", "/details", "/download", "/report", "/versions")) {
      var hidden = request("GET", path + suffix, other, JSON, null, JSON, null, 403, 404);
      Assertions.assertFalse(hidden.body().contains("Specimen identifier"));
    }
    for (String kind : List.of("template-fields", "template-elements", "templates", "template-instances")) {
      request("GET", "/" + kind + path.substring(ROOT.length()) + "/permissions", authHeader, JSON, null, JSON, null, 400, 404);
    }
    var changed = (ObjectNode)node.deepCopy();
    changed.put("schema:description", "New description");
    request("PUT", path, other, JSON, changed.toString(), JSON, etag, 403, 404);
    request("GET", path, authHeader, JSON, null, JSON, readEtag, 304);
    for (String suffix : List.of("/details", "/permissions", "/versions", "/report")) {
      request("GET", path + suffix, authHeader, JSON, null, JSON, null, 200);
    }
    String acl = path + "/permissions";
    var permissions = request("GET", acl, authHeader, JSON, null, JSON, null, 200);
    String oldGrantTag = permissions.headers().firstValue("ETag").orElseThrow();
    var grant = request("PUT", acl, authHeader, JSON, grants(true), JSON, oldGrantTag, 200);
    String grantTag = grant.headers().firstValue("ETag").orElseThrow();
    Assertions.assertNotEquals(oldGrantTag, grantTag);
    request("GET", path, other, JSON, null, JSON, null, 200);
    request("PUT", path, other, JSON, changed.toString(), JSON, etag, 403);
    request("PUT", acl, other, JSON, grants(false), JSON, grantTag, 403);
    request("PUT", acl, authHeader, JSON, grants(false), JSON, oldGrantTag, 412);
    request("GET", path, other, JSON, null, YAML, null, 200);
    request("PUT", acl, authHeader, JSON, grants(false), JSON, grantTag, 200);
    request("GET", path, other, JSON, null, JSON, readEtag, 403);
    var updated = request("PUT", path, authHeader, JSON, changed.toString(), JSON, etag, 200);
    String next = updated.headers().firstValue("ETag").orElseThrow();
    Assertions.assertNotEquals(etag, next);
    request("PUT", path, authHeader, JSON, node.toString(), JSON, etag, 412);
    var spoof = (ObjectNode)changed.deepCopy();
    spoof.put("bibo:status", "bibo:published");
    request("PUT", path, authHeader, JSON, spoof.toString(), JSON, next, 400, 409, 422);
    request("DELETE", path, authHeader, JSON, null, JSON, null, 428);
    request("DELETE", path, authHeader, JSON, null, JSON, etag, 412);
    request("DELETE", path, other, JSON, null, JSON, next, 403, 404);
    var saved = request("GET", path, authHeader, JSON, null, JSON, null, 200);
    Assertions.assertEquals("New description", JsonMapper.STRICT_MAPPER.readTree(saved.body()).path("schema:description").asText());
    for (String suffix : List.of("", "?compact=true", "/download", "?format=yaml")) {
      var yaml = request("GET", path + suffix, authHeader, JSON, null, YAML, null, 200);
      Assertions.assertTrue(yaml.body().lines().findFirst().orElse("").equals("type: value-constraint"), yaml::body);
    }
    checkDownloads(path, other, etag);
    var full = request("GET", path, authHeader, JSON, null, YAML, null, 200);
    String fullTag = full.headers().firstValue("ETag").orElseThrow();
    request("GET", path, authHeader, JSON, null, YAML, fullTag, 304);
    request("GET", path, authHeader, JSON, null, JSON, fullTag, 200);
    request("GET", path + "?compact=true", authHeader, JSON, null, YAML, fullTag, 200);
    request("PUT", path, authHeader, YAML, full.body().replace("New description", "From YAML"), JSON, fullTag, 200);
    var again = request("GET", path, authHeader, JSON, null, JSON, null, 200);
    Assertions.assertEquals("From YAML", JsonMapper.STRICT_MAPPER.readTree(again.body()).path("schema:description").asText());
    request("POST", "/artifact-validations/value-constraint", authHeader, YAML, body, JSON, null, 200);
    var conversion = request("POST", "/artifact-conversions?format=yaml", authHeader, JSON,
        request("GET", path, authHeader, JSON, null, JSON, null, 200).body(), YAML, null, 200);
    Assertions.assertTrue(conversion.body().contains("value-constraint"));
    String publication = path + "/publication";
    String publish = "{\"newVersion\":\"1.2.2\"}";
    String finalTag = again.headers().firstValue("ETag").orElseThrow();
    referenceField.withObject("/_valueConstraintRef").put("id", id);
    String yamlBinding = "type: text-field\nname: Study identifier\ndescription: A local name.\n"
        + "constraint:\n  id: " + id + "\n  version: 1.2.2\n";
    request("POST", "/template-fields", authHeader, YAML, yamlBinding, JSON, null, 400);
    request("PATCH", publication, other, JSON, publish, JSON, finalTag, 403, 404);
    request("PATCH", publication, authHeader, JSON, publish, JSON, etag, 412);
    request("PATCH", publication, authHeader, JSON, publish, JSON, finalTag, 200);
    var published = request("GET", path, authHeader, JSON, null, JSON, null, 200);
    JsonNode revision = JsonMapper.STRICT_MAPPER.readTree(published.body());
    Assertions.assertEquals("bibo:published", revision.path("bibo:status").asText());
    Assertions.assertEquals("1.2.2", revision.path("pav:version").asText());
    request("PUT", path, authHeader, JSON, changed.toString(), JSON,
        published.headers().firstValue("ETag").orElseThrow(), 400, 409);
    request("POST", "/template-fields?resolve_bindings=true", other, YAML, yamlBinding, JSON, null, 400, 403);
    request("POST", "/template-fields", authHeader, YAML, yamlBinding.replace("1.2.2", "1.2.3"), JSON, null, 400);
    ObjectNode forged = referenceField.deepCopy();
    forged.withObject("/_valueConstraints").put("maxLength", 90);
    request("POST", "/template-fields", authHeader, JSON, forged.toString(), JSON, null, 400);
    referenceField.put("schema:name", "Bound JSON field");
    request("POST", "/template-fields", authHeader, JSON, referenceField.toString(), JSON, null, 201);

    // Grant access for binding once. Revocation blocks new uses, while the editing user still
    // owns the consuming field and can continue to read and save its already published rules.
    var beforeGrant = request("GET", acl, authHeader, JSON, null, JSON, null, 200);
    var granted = request("PUT", acl, authHeader, JSON, grants(true), JSON,
        beforeGrant.headers().firstValue("ETag").orElseThrow(), 200);
    var nested = createNested(id, other);
    var field = request("POST", "/template-fields", other, YAML, yamlBinding, JSON, null, 201);
    ObjectNode snapshot = (ObjectNode) JsonMapper.STRICT_MAPPER.readTree(field.body());
    Assertions.assertEquals(id, snapshot.at("/_valueConstraintRef/id").asText());
    Assertions.assertEquals("1.2.2", snapshot.at("/_valueConstraintRef/version").asText());
    Assertions.assertEquals(16, snapshot.at("/_valueConstraints/maxLength").asInt());
    Assertions.assertEquals("Study identifier", snapshot.path("schema:name").asText());
    String fieldPath = "/template-fields/" + URLEncoder.encode(snapshot.path("@id").asText(), StandardCharsets.UTF_8);
    String copyField = JsonMapper.STRICT_MAPPER.createObjectNode().put("@id", snapshot.path("@id").asText())
        .put("targetFolderId", TestAuthUtil.getTestUser2(cedarConfig).getHomeFolderId())
        .put("nameTemplate", "Copy of {{name}}").toString();
    String copyCommand = "/command/copy-artifact-to-folder";
    var clone = request("POST", copyCommand, other, JSON, copyField, JSON, null, 201);
    String cloneId = JsonMapper.STRICT_MAPPER.readTree(clone.body()).path("@id").asText();
    Assertions.assertNotEquals(snapshot.path("@id").asText(), cloneId);
    var cloneGet = request("GET", "/template-fields/" + URLEncoder.encode(cloneId, StandardCharsets.UTF_8),
        other, JSON, null, JSON, null, 200);
    JsonNode clonedField = JsonMapper.STRICT_MAPPER.readTree(cloneGet.body());
    Assertions.assertEquals(snapshot.path("_valueConstraintRef"), clonedField.path("_valueConstraintRef"));
    Assertions.assertEquals(snapshot.path("_valueConstraints"), clonedField.path("_valueConstraints"));
    request("POST", "/artifact-validations/field", other, YAML, yamlBinding, JSON, null, 200);
    String convert = "/artifact-conversions?format=yaml";
    var boundYaml = request("POST", convert, other, JSON, snapshot.toString(), YAML, null, 200);
    Assertions.assertTrue(boundYaml.body().contains("constraint:") && boundYaml.body().contains(id));
    request("PUT", acl, authHeader, JSON, grants(false), JSON,
        granted.headers().firstValue("ETag").orElseThrow(), 200);
    checkNestedUpdate(id, nested, other);
    request("POST", copyCommand, other, JSON, copyField, JSON, null, 403);
    request("POST", "/artifact-validations/field", other, YAML, yamlBinding, JSON, null, 403);
    request("POST", convert, other, JSON, snapshot.toString(), YAML, null, 403);
    request("POST", "/template-fields", other, JSON, snapshot.toString(), JSON, null, 403);
    // Neither publication nor exposing a consuming field grants access to the definition.
    String mergePatch = "application/merge-patch+json";
    request("GET", "/open" + path, null, JSON, null, JSON, null, 401);
    request("PATCH", fieldPath, other, mergePatch, "{\"isOpen\":true}", JSON, "*", 200);
    request("GET", "/open" + fieldPath, null, JSON, null, JSON, null, 200);
    request("GET", "/open" + path + "/download", null, JSON, null, JSON, null, 401);
    request("PATCH", fieldPath, other, mergePatch, "{\"isOpen\":false}", JSON, "*", 200);
    request("PATCH", path, authHeader, mergePatch, "{\"isOpen\":true}", JSON, "*", 200);
    var download = request("GET", "/open" + path + "/download", null, JSON, null, JSON, null, 200);
    Assertions.assertEquals(id, JsonMapper.STRICT_MAPPER.readTree(download.body()).path("@id").asText());
    Assertions.assertTrue(download.headers().firstValue("Content-Disposition").orElseThrow().contains(".json"));
    request("PATCH", path, authHeader, mergePatch, "{\"isOpen\":false}", JSON, "*", 200);
    request("GET", "/open" + path + "/download", null, JSON, null, JSON, null, 401);
    var fieldRead = request("GET", fieldPath, other, JSON, null, JSON, null, 200);
    String fieldTag = fieldRead.headers().firstValue("ETag").orElseThrow();
    ObjectNode detached = snapshot.deepCopy();
    detached.remove("_valueConstraintRef");
    detached.put("schema:schemaVersion", "1.6.0");
    request("PUT", fieldPath, other, JSON, detached.toString(), JSON, fieldTag, 400, 422);
    var tampered = snapshot.deepCopy();
    tampered.withObject("/_valueConstraints").put("minLength", 2);
    request("PUT", fieldPath, other, JSON, tampered.toString(), JSON, fieldTag, 400);
    snapshot.put("schema:description", "Revised local description");
    request("PUT", fieldPath, other, JSON, snapshot.toString(), JSON, fieldTag, 200);
    var asYaml = request("GET", fieldPath, other, JSON, null, YAML, null, 200);
    Assertions.assertTrue(asYaml.body().contains("constraint:") && asYaml.body().contains(id));
    Assertions.assertFalse(asYaml.body().contains("regex:"));
    request("PUT", fieldPath, other, YAML, asYaml.body().replace("Revised local description", "Another edit"),
        JSON, asYaml.headers().firstValue("ETag").orElseThrow(), 200);
    ObjectNode draft = JsonMapper.STRICT_MAPPER.createObjectNode().put("@id", id)
        .put("newVersion", "1.2.3").put("folderId", TestAuthUtil.getTestUser1(cedarConfig).getHomeFolderId())
        .put("propagateSharing", false);
    var successor = request("POST", "/command/create-draft-artifact", authHeader, JSON,
        draft.toString(), JSON, null, 200, 201);
    // The create command returns a folder record. Inspect the persisted definition by identity.
    String nextId = JsonMapper.STRICT_MAPPER.readTree(successor.body()).path("@id").asText();
    Assertions.assertTrue(nextId.contains("/value-constraints/"), successor::body);
    Assertions.assertNotEquals(id, nextId);
    String draftPath = ROOT + "/" + URLEncoder.encode(nextId, StandardCharsets.UTF_8);
    var nextDraft = request("GET", draftPath, authHeader, JSON, null, JSON, null, 200);
    JsonNode draftBody = JsonMapper.STRICT_MAPPER.readTree(nextDraft.body());
    Assertions.assertEquals(id, draftBody.path("pav:previousVersion").asText());
    Assertions.assertEquals("bibo:draft", draftBody.path("bibo:status").asText());
    Assertions.assertEquals("1.2.3", draftBody.path("pav:version").asText());
    request("PATCH", draftPath + "/publication", authHeader, JSON, "{\"newVersion\":\"1.2.3\"}", JSON,
        nextDraft.headers().firstValue("ETag").orElseThrow(), 200);
    JsonNode kept = JsonMapper.STRICT_MAPPER.readTree(request("GET", fieldPath, other, JSON, null, JSON, null, 200).body());
    Assertions.assertEquals(snapshot.path("_valueConstraintRef"), kept.path("_valueConstraintRef"));
    Assertions.assertEquals(snapshot.path("_valueConstraints"), kept.path("_valueConstraints"));
    Assertions.assertEquals("Another edit", kept.path("schema:description").asText());
    var protectedRevision = request("GET", path, authHeader, JSON, null, JSON, null, 200);
    var blocked = request("DELETE", path, authHeader, JSON, null, JSON,
        protectedRevision.headers().firstValue("ETag").orElseThrow(), 409);
    Assertions.assertFalse(blocked.body().contains("Study identifier"));
    Assertions.assertFalse(blocked.body().contains("/template-fields/"));
    request("GET", path, authHeader, JSON, null, JSON, null, 200);
    checkCopy(nextId);
    checkRecursiveDeletion(body, publish);
    testExplicitCodesWithoutTerminology();
    String branchId = testReleasePins(publish);
    testMixedTemplate(id, branchId, other);
    generatedDomains(Long.getLong("vc.seed", 20261220L));
    var json = ArtifactYamlTranscoder.yamlToJsonString(body.replace("Specimen identifier","Second constraint"),
        CedarResourceType.VALUE_CONSTRAINT);
    var unused = request("POST", ROOT, authHeader, JSON, json, JSON, null, 201);
    String unusedId = JsonMapper.STRICT_MAPPER.readTree(unused.body()).path("@id").asText();
    String unusedPath = ROOT + "/" + URLEncoder.encode(unusedId, StandardCharsets.UTF_8);
    request("GET", unusedPath, authHeader, JSON, null, YAML, null, 200);
    request("DELETE", unusedPath, authHeader, JSON, null, JSON,
        unused.headers().firstValue("ETag").orElseThrow(), 204);
    request("GET", unusedPath, authHeader, JSON, null, JSON, null, 404, 403);
  }

  private static String tag(HttpResponse<String> response) {
    return response.headers().firstValue("ETag").orElseThrow();
  }

  private static String createNested(String id, String other) throws Exception {
    String yaml = """
        type: template
        name: Nested use of an identifier
        children:
          - key: sample
            type: element
            name: Sample
            configuration:
              multiple: true
              minItems: 0
              maxItems: 3
            children:
              - key: first
                type: text-field
                name: First identifier
                constraint: {id: "%s", version: 1.2.2}
              - key: receipt
                type: text-field
                name: Receipt identifier
        """.formatted(id);
    var created = request("POST", "/templates", other, YAML, yaml, JSON, null, 201);
    return "/templates/" + URLEncoder.encode(JsonMapper.STRICT_MAPPER.readTree(created.body())
        .required("@id").asText(), StandardCharsets.UTF_8);
  }

  private static void checkNestedUpdate(String id, String path, String other) throws Exception {
    var mapper = JsonMapper.STRICT_MAPPER;
    var prior = request("GET", path, other, JSON, null, JSON, null, 200);
    var snapshot = mapper.readTree(prior.body());
    var changed = snapshot.deepCopy();
    var fields = changed.at("/properties/sample/items/properties");
    ObjectNode receipt = (ObjectNode) fields.required("receipt");
    var first = fields.required("first");
    Assertions.assertEquals(id, first.at("/_valueConstraintRef/id").asText());
    Assertions.assertFalse(receipt.has("_valueConstraintRef"));
    for (String key : List.of("_valueConstraintRef", "_valueConstraints", "schema:schemaVersion"))
      receipt.set(key, first.required(key).deepCopy());
    var yaml = request("GET", path, other, JSON, null, YAML, null, 200).body();
    String added = yaml.replaceFirst("(?m)^( +)name: [^\\n]*Receipt identifier[^\\n]*$",
        "$0\n$1constraint: {id: \"" + id + "\", version: 1.2.2}");
    Assertions.assertNotEquals(yaml, added);
    // As in JSON, opt the newly bound field into the model version that carries a binding.
    added = added.replace("modelVersion: 1.6.0", "modelVersion: 1.7.0");
    for (String format : List.of(JSON, YAML)) {
      var denied = request("PUT", path, other, format, format.equals(JSON) ? changed.toString() : added,
          JSON, tag(prior), 403);
      var error = mapper.readTree(denied.body());
      Assertions.assertEquals("dependency-unavailable", error.path("errorReasonKey").asText());
      Assertions.assertFalse(denied.body().contains(id));
      var reread = request("GET", path, other, JSON, null, JSON, null, 200);
      Assertions.assertEquals(tag(prior), tag(reread));
      Assertions.assertEquals(snapshot, mapper.readTree(reread.body()));
    }
    request("DELETE", path, other, JSON, null, JSON, tag(prior), 204);
  }

  // Generate finite domains so membership can be calculated independently from the published rules.
  private static void generatedDomains(long seed) throws Exception {
    var random = new java.util.Random(seed);
    var mapper = JsonMapper.STRICT_MAPPER;
    for (int trial = 0; trial < 5; trial++) {
      String label = "Generated codes " + trial;
      String prefix = "https://example.org/codes/";
      var codes = new java.util.LinkedHashSet<String>();
      int size = 2 + random.nextInt(5);
      while (codes.size() < size) codes.add(prefix + random.nextInt(10));
      var yaml = new StringBuilder("type: value-constraint\nname: " + label + "\ndatatype: iri\nvalues:\n");
      for (String code : codes)
        yaml.append("  - type: term\n    source: caDSR\n    termIri: ").append(code)
            .append("\n    termLabel: Code ").append(random.nextInt(3)).append("\n");
      var draft = request("POST", ROOT, authHeader, YAML, yaml.toString(), JSON, null, 201);
      String id = mapper.readTree(draft.body()).required("@id").asText();
      String path = ROOT + "/" + URLEncoder.encode(id, StandardCharsets.UTF_8);
      String version = "1.0." + (1 + random.nextInt(20));
      String field = "type: controlled-term-field\nname: " + label + " answer\nconstraint:\n  id: " + id
          + "\n  version: " + version + "\n";
      String publication = mapper.createObjectNode().put("newVersion", version).toString();
      request("PATCH", path + "/publication", authHeader, JSON, publication, JSON, tag(draft), 200);
      var stored = request("GET", path, authHeader, JSON, null, JSON, null, 200);
      Assertions.assertEquals("bibo:published", mapper.readTree(stored.body()).required("bibo:status").asText());
      Assertions.assertEquals(version, mapper.readTree(stored.body()).required("pav:version").asText());
      Assertions.assertNotEquals(tag(draft), tag(stored));
      var wrong = request("POST", "/template-fields", authHeader, YAML, field.replace(version, "2.0.0"), JSON, null, 400);
      Assertions.assertEquals("version-mismatch", mapper.readTree(wrong.body()).required("errorReasonKey").asText());
      var unused = request("GET", path + "/references", authHeader, JSON, null, JSON, null, 200);
      Assertions.assertEquals(0, mapper.readTree(unused.body()).required("totalCount").asInt());
      var bound = request("POST", "/template-fields", authHeader, YAML, field, JSON, null, 201);
      var snapshot = mapper.readTree(bound.body());
      Assertions.assertEquals(id, snapshot.at("/_valueConstraintRef/id").asText());
      Assertions.assertEquals(version, snapshot.at("/_valueConstraintRef/version").asText());
      var references = request("GET", path + "/references", authHeader, JSON, null, JSON, null, 200);
      var uses = mapper.readTree(references.body());
      Assertions.assertEquals(1, uses.required("totalCount").asInt());
      Assertions.assertEquals(snapshot.required("@id"), uses.at("/references/0/@id"));
      var projected = new java.util.HashSet<String>();
      snapshot.at("/_valueConstraints/classes").forEach(term -> projected.add(term.required("uri").asText()));
      Assertions.assertEquals(codes, projected);
      var expanded = new java.util.HashSet<String>();
      int limit = 1 + random.nextInt(size);
      for (int offset = 0; offset < size; offset += limit) {
        var page = request("GET", path + "/expand?offset=" + offset + "&limit=" + limit,
            authHeader, JSON, null, JSON, null, 200);
        var result = mapper.readTree(page.body());
        Assertions.assertEquals("complete", result.required("status").asText(), result.toString());
        Assertions.assertEquals(size, result.required("total").asInt());
        Assertions.assertEquals(Math.min(size - offset, limit), result.required("members").size());
        result.required("members").forEach(term -> Assertions.assertTrue(expanded.add(term.required("iri").asText())));
      }
      Assertions.assertEquals(codes, expanded, "seed " + seed + " trial " + trial);
      for (String probe : List.of(codes.iterator().next(), prefix + "10")) {
        String selector = mapper.createObjectNode().put("termIri", probe).toString();
        var verdict = request("POST", path + "/validate-term", authHeader, JSON, selector, JSON, null, 200);
        Assertions.assertEquals(codes.contains(probe) ? "passed" : "failed",
            mapper.readTree(verdict.body()).required("status").asText());
      }
      var after = request("GET", path, authHeader, JSON, null, JSON, null, 200);
      Assertions.assertEquals(tag(stored), tag(after));
      Assertions.assertEquals(mapper.readTree(stored.body()), mapper.readTree(after.body()));
      request("DELETE", path, authHeader, JSON, null, JSON, tag(after), 409);
      String consumer = "/template-fields/" + URLEncoder.encode(snapshot.required("@id").asText(), StandardCharsets.UTF_8);
      request("DELETE", consumer, authHeader, JSON, null, JSON, tag(bound), 204);
      request("DELETE", path, authHeader, JSON, null, JSON, tag(after), 204);
    }
  }

  // Two distinct permissible values can share a label. Their identities belong to the source domain.
  private static void testExplicitCodesWithoutTerminology() throws Exception {
    int calls = terminologyCalls.get();
    String domain = """
        type: value-constraint
        name: Synthetic coded domain
        description: Two independent codes sharing one label.
        datatype: iri
        values:
          - type: term
            source: caDSR
            termIri: https://example.org/domain/41/code/01
            termLabel: Unknown
          - type: term
            source: Study protocol
            termIri: https://example.org/domain/41/code/02
            termLabel: Unknown
        """;
    var draft = request("POST", ROOT, authHeader, YAML, domain, JSON, null, 201);
    String id = JsonMapper.STRICT_MAPPER.readTree(draft.body()).path("@id").asText();
    String target = ROOT + "/" + URLEncoder.encode(id, StandardCharsets.UTF_8);
    request("PATCH", target + "/publication", authHeader, JSON, "{\"newVersion\":\"1.0.0\"}", JSON,
        draft.headers().firstValue("ETag").orElseThrow(), 200);
    var published = request("GET", target, authHeader, JSON, null, JSON, null, 200);
    String tag = published.headers().firstValue("ETag").orElseThrow();
    JsonNode definition = JsonMapper.STRICT_MAPPER.readTree(published.body());
    var values = definition.at("/_valueConstraints/values");
    Assertions.assertEquals(2, values.size());
    for (JsonNode value : values) Assertions.assertFalse(value.has("version"));
    var consumers = new java.util.LinkedHashMap<String, String>();
    for (String name : List.of("Enrollment response", "Follow-up response")) {
      String field = """
          type: controlled-term-field
          name: %s
          description: An independently named question.
          constraint:
            id: %s
            version: 1.0.0
          """.formatted(name, id);
      var created = request("POST", "/template-fields", authHeader, YAML, field, JSON, null, 201);
      JsonNode bound = JsonMapper.STRICT_MAPPER.readTree(created.body());
      consumers.put("/template-fields/" + URLEncoder.encode(bound.path("@id").asText(), StandardCharsets.UTF_8),
          created.headers().firstValue("ETag").orElseThrow());
      Assertions.assertEquals(name, bound.path("schema:name").asText());
      Assertions.assertEquals(id, bound.at("/_valueConstraintRef/id").asText());
      Assertions.assertEquals("1.0.0", bound.at("/_valueConstraintRef/version").asText());
      var codes = bound.at("/_valueConstraints/classes");
      Assertions.assertEquals(2, codes.size());
      for (int i = 0; i < codes.size(); i++) {
        Assertions.assertEquals("https://example.org/domain/41/code/0" + (i + 1), codes.get(i).path("uri").asText());
        Assertions.assertEquals("Unknown", codes.get(i).path("label").asText());
        Assertions.assertFalse(codes.get(i).has("version"));
      }
    }
    Assertions.assertEquals(2, consumers.size());
    for (var consumer : consumers.entrySet()) {
      request("DELETE", target, authHeader, JSON, null, JSON, tag, 409);
      request("DELETE", consumer.getKey(), authHeader, JSON, null, JSON, consumer.getValue(), 204);
    }
    request("DELETE", target, authHeader, JSON, null, JSON, tag, 204);
    request("GET", target, authHeader, JSON, null, JSON, null, 404);
    Assertions.assertEquals(calls, terminologyCalls.get(), "An explicit list should require no terminology requests");
  }

  private static void checkCopy(String source) throws Exception {
    String command = "/command/copy-artifact-to-folder";
    var copy = JsonMapper.STRICT_MAPPER.createObjectNode().put("@id", source)
        .put("targetFolderId", TestAuthUtil.getTestUser1(cedarConfig).getHomeFolderId())
        .put("nameTemplate", "Independent {{name}}");
    String chosen = cedarConfig.getLinkedDataUtil().buildNewLinkedDataId(CedarResourceType.VALUE_CONSTRAINT);
    for (boolean specifyId : List.of(false, true)) {
      if (specifyId) copy.put("copyId", chosen);
      var result = request("POST", command, authHeader, JSON, copy.toString(), JSON, null, 201);
      String id = JsonMapper.STRICT_MAPPER.readTree(result.body()).path("@id").asText();
      if (specifyId) Assertions.assertEquals(chosen, id);
      Assertions.assertNotEquals(source, id);
      String path = ROOT + "/" + URLEncoder.encode(id, StandardCharsets.UTF_8);
      var get = request("GET", path, authHeader, JSON, null, JSON, null, 200);
      var draft = JsonMapper.STRICT_MAPPER.readTree(get.body());
      Assertions.assertEquals("0.0.1", draft.path("pav:version").asText());
      Assertions.assertEquals("bibo:draft", draft.path("bibo:status").asText());
      Assertions.assertFalse(draft.hasNonNull("pav:previousVersion"));
      Assertions.assertEquals(source, draft.path("pav:derivedFrom").asText());
      if (specifyId) request("POST", command, authHeader, JSON, copy.toString(), JSON, null, 409);
    }
  }

  private static String testReleasePins(String publish) throws Exception {
    String branch = Files.readString(Path.of(System.getProperty("vc.smoke"), "branch.minimal.yaml"));
    // Only remove the nested release. The branch root and label follow the binding.
    String floating = branch.replaceFirst("(?m)^      version:\n(?:        [^\n]*\n)+", "");
    Assertions.assertNotEquals(branch, floating);
    Assertions.assertTrue(floating.contains("termBaseLabel:"));
    String published = null;
    for (String definition : List.of(floating, branch.replace("Epithelial cell types", "Explicit branch release"))) {
      var draft = request("POST", ROOT, authHeader, YAML, definition, JSON, null, 201);
      String id = JsonMapper.STRICT_MAPPER.readTree(draft.body()).path("@id").asText();
      String path = ROOT + "/" + URLEncoder.encode(id, StandardCharsets.UTF_8);
      String tag = draft.headers().firstValue("ETag").orElseThrow();
      unavailable = true;
      request("PATCH", path + "/publication", authHeader, JSON, publish, JSON, tag, 503);
      request("GET", path, authHeader, JSON, null, JSON, tag, 304);
      unavailable = false;
      request("PATCH", path + "/publication", authHeader, JSON, publish, JSON, tag, 200);
      JsonNode pinned = JsonMapper.STRICT_MAPPER.readTree(request("GET", path, authHeader, JSON, null, JSON, null, 200).body());
      Assertions.assertEquals(HASH, pinned.at("/_valueConstraints/values/0/version/id").asText());
      published = id;
    }
    return published;
  }

  private static void testMixedTemplate(String textId, String branchId, String other) throws Exception {
    String numeric = Files.readString(Path.of(System.getProperty("vc.smoke"), "numeric.minimal.yaml"));
    var created = request("POST", ROOT, authHeader, YAML, numeric, JSON, null, 201);
    String numberId = JsonMapper.STRICT_MAPPER.readTree(created.body()).path("@id").asText();
    String target = ROOT + "/" + URLEncoder.encode(numberId, StandardCharsets.UTF_8);
    request("PATCH", target + "/publication", authHeader, JSON, "{\"newVersion\":\"1.3.3\"}", JSON,
        created.headers().firstValue("ETag").orElseThrow(), 200);
    String yaml = """
        type: template
        name: Specimen intake
        description: Repeated specimens with independently defined answer domains.
        children:
          - key: specimen
            type: element
            name: Specimen
            configuration:
              multiple: true
              minItems: 1
              maxItems: 5
            children:
              - key: identifier
                type: text-field
                name: Identifier
                constraint: {id: "%s", version: 1.2.2}
                default: SP-A12
              - key: receipt
                type: text-field
                name: Identifier at receipt
                constraint: {id: "%s", version: 1.2.2}
              - key: viability
                type: numeric-field
                name: Viability
                constraint: {id: "%s", version: 1.3.3}
                configuration:
                  multiple: true
                  minItems: 0
                  maxItems: 3
              - key: cell
                type: controlled-term-field
                name: Cell type
                constraint: {id: "%s", version: 1.2.2}
              - key: note
                type: text-field
                name: Note
                minLength: 2
        """.formatted(textId, textId, numberId, branchId);
    request("POST", "/templates", other, YAML, yaml, JSON, null, 403);
    request("POST", "/templates", authHeader, YAML, yaml.replace("numeric-field", "text-field"), JSON, null, 400);
    var response = request("POST", "/templates", authHeader, YAML, yaml, JSON, null, 201);
    ObjectNode saved = (ObjectNode) JsonMapper.STRICT_MAPPER.readTree(response.body());
    JsonNode fields = saved.at("/properties/specimen/items/properties");
    Assertions.assertEquals(textId, fields.at("/identifier/_valueConstraintRef/id").asText());
    Assertions.assertEquals(textId, fields.at("/receipt/_valueConstraintRef/id").asText());
    Assertions.assertEquals(numberId, fields.at("/viability/items/_valueConstraintRef/id").asText());
    Assertions.assertEquals(100, fields.at("/viability/items/_valueConstraints/maxValue").asInt());
    Assertions.assertEquals(HASH, fields.at("/cell/_valueConstraints/branches/0/version/id").asText());
    Assertions.assertEquals(2, fields.at("/note/_valueConstraints/minLength").asInt());
    String path = "/templates/" + URLEncoder.encode(saved.path("@id").asText(), StandardCharsets.UTF_8);
    checkDownloads(path, other, "\"0\"");
    var full = request("GET", path, authHeader, JSON, null, YAML, null, 200);
    String etag = full.headers().firstValue("ETag").orElseThrow();
    ((ObjectNode) fields.at("/viability/items/_valueConstraints")).put("maxValue", 150);
    request("PUT", path, authHeader, JSON, saved.toString(), JSON, etag, 400, 422);
    request("PUT", path, authHeader, YAML, full.body().replace("Specimen intake", "Revised intake"),
        JSON, etag, 200);
  }

  private static void checkDownloads(String path, String other, String stale) throws Exception {
    String download = path + "/download";
    var canonical = request("GET", download, authHeader, JSON, null, JSON, null, 200);
    String jsonTag = canonical.headers().firstValue("ETag").orElseThrow();
    request("GET", download, other, JSON, null, JSON, jsonTag, 403, 404);
    String fullTag = null;
    for (String suffix : List.of("", "?format=json", "?format=yaml", "?compact=true", "?format=yaml&compact=true")) {
      String accept = suffix.contains("format=") ? JSON : YAML;
      var file = request("GET", download + suffix, authHeader, JSON, null, accept, jsonTag, 200);
      String tag = file.headers().firstValue("ETag").orElseThrow();
      Assertions.assertNotEquals(jsonTag, tag);
      if (suffix.isEmpty()) fullTag = tag;
      if (suffix.contains("compact")) Assertions.assertNotEquals(fullTag, tag);
      Assertions.assertTrue(file.headers().firstValue("Content-Disposition").orElseThrow()
          .contains(suffix.equals("?format=json") ? ".json" : ".yaml"));
      var unchanged = request("GET", download + suffix, authHeader, JSON, null, accept, tag, 304);
      Assertions.assertEquals(tag, unchanged.headers().firstValue("ETag").orElseThrow());
      Assertions.assertTrue(unchanged.body().isEmpty());
      Assertions.assertTrue(unchanged.headers().allValues("Vary").stream().anyMatch(v -> v.contains("Accept")));
    }
    request("GET", download, authHeader, JSON, null, JSON, jsonTag, 304);
    request("GET", download, authHeader, JSON, null, JSON, stale, 200);
  }
}
