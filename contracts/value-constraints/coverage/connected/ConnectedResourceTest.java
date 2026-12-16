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
  static {
    String port;
    try {
      port = Files.readString(Path.of(System.getProperty("vc.smoke"), "port")).trim();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    EmbeddedCedarNeo4j.startAndRedirectEnvironment(Map.of(
        "CEDAR_RESOURCE_HTTP_PORT", "0",
        "CEDAR_RESOURCE_ADMIN_PORT", "0",
        "CEDAR_REDIS_PERSISTENT_PORT", "1",
        "CEDAR_ARTIFACT_SERVER_HOST", "127.0.0.1",
        "CEDAR_ARTIFACT_HTTP_PORT", port,
        "CEDAR_OPENSEARCH_HOST", "127.0.0.1",
        "CEDAR_OPENSEARCH_REST_PORT", "1"));
  }

  private static final DropwizardTestSupport<ResourceServerConfiguration> SERVER =
      new DropwizardTestSupport<>(ResourceServerApplication.class,
          ResourceHelpers.resourceFilePath("test-config.yml"));

  private static CedarConfig cedarConfig;
  private static String authHeader;

  @BeforeAll
  public static void oneTimeSetUp() throws Exception {
    SERVER.before();
    cedarConfig = CedarConfig.getInstance(CedarEnvironmentVariableProvider.getFor(SystemComponent.SERVER_RESOURCE));
    TestAuthUtil.installInMemoryUserService(cedarConfig);
    authHeader = TestAuthUtil.getTestUser1AuthHeader(cedarConfig);
    EmbeddedCedarNeo4j.seed(cedarConfig);

    AbstractResourceServerResource.injectServices(
        new NoOpNodeIndexingService(cedarConfig),
        new IndexUtils(cedarConfig).getNodeSearchingService(),
        ClassScopedSearchPermissionServices.open(cedarConfig));

  }

  @AfterAll
  public static void oneTimeTearDown() {
    SERVER.after();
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

  private static String grants(boolean viewer) throws Exception {
    var permissions = new ResourcePermissionsRequest();
    permissions.setOwner(new ResourcePermissionUser(TestAuthUtil.getTestUser1(cedarConfig).getId()));
    if (viewer) {
      permissions.getUserPermissions().add(new ResourcePermissionUserPermissionPair(
          new ResourcePermissionUser(TestAuthUtil.getTestUser2(cedarConfig).getId()), ResourceRole.VIEWER));
    }
    return JsonMapper.STRICT_MAPPER.writeValueAsString(permissions);
  }

  @Test void drafts() throws Exception {
    String body = Files.readString(Path.of(System.getProperty("vc.smoke"), "text.minimal.yaml"));
    String other = TestAuthUtil.getTestUser2AuthHeader(cedarConfig);
    Assertions.assertNotEquals(other, authHeader);
    request("POST", ROOT, null, YAML, body, JSON, null, 401);
    request("POST", ROOT, authHeader, JSON, "{}", JSON, null, 400, 422);
    var bound = (ObjectNode) JsonMapper.STRICT_MAPPER.readTree(Files.readString(
        Path.of(System.getProperty("vc.smoke"), "bound-text.json")));
    bound.putNull("@id");
    var refused = request("POST", "/template-fields", authHeader, JSON, bound.toString(), JSON, null, 403);
    Assertions.assertEquals("bindingWritesDisabled",
        JsonMapper.STRICT_MAPPER.readTree(refused.body()).at("/parameters/reason").asText());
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
    request("DELETE", path, authHeader, JSON, null, JSON, next, 409);
    var saved = request("GET", path, authHeader, JSON, null, JSON, null, 200);
    Assertions.assertEquals("New description", JsonMapper.STRICT_MAPPER.readTree(saved.body()).path("schema:description").asText());
    for (String suffix : List.of("", "?compact=true", "/download", "?format=yaml")) {
      var yaml = request("GET", path + suffix, authHeader, JSON, null, YAML, null, 200);
      Assertions.assertTrue(yaml.body().contains("type: \"value-constraint\""), yaml::body);
    }
    var full = request("GET", path, authHeader, JSON, null, YAML, null, 200);
    String fullTag = full.headers().firstValue("ETag").orElseThrow();
    request("GET", path, authHeader, JSON, null, YAML, fullTag, 304);
    request("GET", path, authHeader, JSON, null, JSON, fullTag, 200);
    request("GET", path + "?compact=true", authHeader, JSON, null, YAML, fullTag, 200);
    request("PUT", path, authHeader, YAML, full.body().replace("New description", "From YAML"), JSON, fullTag, 200);
    var again = request("GET", path, authHeader, JSON, null, JSON, null, 200);
    Assertions.assertEquals("From YAML", JsonMapper.STRICT_MAPPER.readTree(again.body()).path("schema:description").asText());
    var json = ArtifactYamlTranscoder.yamlToJsonString(body.replace("Specimen identifier","Second constraint"),
        CedarResourceType.VALUE_CONSTRAINT);
    request("POST", ROOT, authHeader, JSON, json, YAML, null, 201);
  }
}
