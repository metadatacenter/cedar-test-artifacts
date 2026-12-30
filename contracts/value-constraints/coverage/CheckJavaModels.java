import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import org.metadatacenter.artifacts.model.reader.*;
import org.metadatacenter.artifacts.model.renderer.*;
import org.metadatacenter.artifacts.model.valueconstraint.*;

/** Compare candidate Java readers and writers with hand-authored JSON and YAML bodies offline. */
class CheckJavaModels {
  private final Path root;
  private final ObjectMapper mapper = new ObjectMapper();
  private final JsonArtifactRenderer jsonWriter = new JsonArtifactRenderer();
  private final YamlArtifactRenderer full = new YamlArtifactRenderer(false);
  private final YamlArtifactRenderer compact = new YamlArtifactRenderer(true);
  private int checks;

  CheckJavaModels(Path root) { this.root = root; }

  private JsonNode read(String file) throws IOException {
    return mapper.readTree(root.resolve(file).toFile());
  }

  private LinkedHashMap<String, Object> yaml(String file) throws IOException {
    return ArtifactSourceParser.yaml(Files.readString(root.resolve(file)));
  }

  private void same(String name, Object expected, Object actual) {
    JsonNode a = mapper.valueToTree(expected);
    JsonNode b = mapper.valueToTree(actual);
    if (!a.equals(b)) {
      throw new AssertionError(name + " expected " + a + ", got " + b);
    }
    ++checks;
  }

  private ValueConstraintArtifact definition(String stem) throws IOException {
    ObjectNode expected = (ObjectNode) read(stem + ".json");
    var source = yaml(stem + ".yaml");
    var value = new YamlValueConstraintReader().readValueConstraintArtifact(source);
    var renderer = new JsonValueConstraintRenderer();
    same(stem + " YAML to JSON", expected, renderer.renderValueConstraintArtifact(value));
    var persisted = new JsonValueConstraintReader().readValueConstraintArtifact(expected.deepCopy());
    same(stem + " JSON to YAML", source,
        new YamlValueConstraintRenderer(false).renderValueConstraintArtifact(persisted));
    for (String form : List.of("compact", "minimal")) {
      var shortBody = yaml(stem + "." + form + ".yaml");
      same(stem + " " + form, shortBody, form.equals("minimal")
          ? YamlValueConstraintRenderer.renderMinimal(persisted)
          : new YamlValueConstraintRenderer(true).renderValueConstraintArtifact(persisted));
      var restored = new YamlValueConstraintReader(true).readValueConstraintArtifact(shortBody);
      same(stem + " " + form + " rules", YamlValueConstraintRenderer.renderMinimal(persisted),
          YamlValueConstraintRenderer.renderMinimal(restored));
    }
    return value;
  }

  private void field(String stem, MapValueConstraintResolver resolver) throws IOException {
    var expected = (ObjectNode) read(stem + ".json");
    if (stem.endsWith("/branch"))
      ((ObjectNode) expected.required("properties")).setAll((ObjectNode) read("coverage/operands.json").required("provenanceProperties"));
    var source = yaml(stem + ".yaml");
    var parsed = new YamlArtifactReader().readFieldSchemaArtifact(source);
    var resolved = ValueConstraintProjection.resolve(parsed, resolver);
    // Inline YAML puts temporal precision on the rules even when the JSON input uses the UI.
    ObjectNode fromYaml = expected.deepCopy();
    if (stem.startsWith("inline/") && fromYaml.at("/_ui/inputType").asText().equals("temporal")) {
      ObjectNode ui = (ObjectNode) fromYaml.required("_ui");
      ObjectNode rules = (ObjectNode) fromYaml.required("_valueConstraints");
      for (String key : List.of("temporalGranularity", "timezoneEnabled"))
        if (ui.has(key)) rules.set(key, ui.remove(key));
    }
    same(stem + " YAML to JSON", fromYaml, jsonWriter.renderFieldSchemaArtifact(resolved));
    var persisted = new JsonArtifactReader().readFieldSchemaArtifact(expected.deepCopy());
    same(stem + " JSON to YAML", source, full.renderFieldSchemaArtifact(persisted));
    same(stem + " verified snapshot", expected, jsonWriter.renderFieldSchemaArtifact(
        ValueConstraintProjection.resolve(persisted, resolver)));
    same(stem + " compact", yaml(stem + ".compact.yaml"), compact.renderFieldSchemaArtifact(persisted));
    for (String form : List.of("compact", "minimal")) {
      var shortBody = yaml(stem + "." + form + ".yaml");
      var restored = new YamlArtifactReader(true).readFieldSchemaArtifact(shortBody);
      var rendered = compact.renderFieldSchemaArtifact(ValueConstraintProjection.resolve(restored, resolver));
      if (!shortBody.containsKey("id")) rendered.remove("id");
      same(stem + " " + form + " read", shortBody, rendered);
    }
  }

  private void sourceVersions() throws IOException {
    for (var test : read("coverage/source-versions.json")) {
      String name = test.required("name").asText();
      boolean valid = test.required("valid").asBoolean();
      for (boolean json : List.of(true, false)) {
        ObjectNode body = json ? (ObjectNode) read("definitions/branch.json")
            : mapper.valueToTree(yaml("definitions/branch.yaml"));
        var entry = (ObjectNode) body.at(json ? "/_valueConstraints/values/0" : "/values/0");
        String versionKey = json ? "version" : "sourceVersion";
        if (test.has("version")) entry.set(versionKey, test.get("version"));
        else entry.remove(versionKey);
        String label = name + (json ? " JSON" : " YAML");
        ValueConstraintArtifact artifact;
        try {
          artifact = json ? new JsonValueConstraintReader().readValueConstraintArtifact(body)
              : new YamlValueConstraintReader().readValueConstraintArtifact(
                  mapper.convertValue(body, new TypeReference<LinkedHashMap<String, Object>>() {}));
        } catch (ValueConstraintException | ArtifactParseException refused) {
          if (valid) throw refused;
          ++checks;
          continue;
        }
        if (!valid) throw new AssertionError("Accepted " + label);
        var rendered = new JsonValueConstraintRenderer().renderValueConstraintArtifact(artifact);
        var stored = rendered.at("/_valueConstraints/values/0").get("version");
        same(label, test.path("version").isObject() ? test.get("version") : null, stored);
      }
    }
  }

  private void negatives(MapValueConstraintResolver resolver) throws IOException {
    for (var test : read("negative.json")) {
      String file = test.required("input").asText();
      if (!file.endsWith(".yaml")) continue;
      var change = test.required("change");
      String path = change.required("path").asText();
      int slash = path.lastIndexOf('/');
      ObjectNode changed = mapper.valueToTree(yaml(file));
      ObjectNode parent = (ObjectNode) changed.at(path.substring(0, slash));
      String key = path.substring(slash + 1);
      switch (change.required("op").asText()) {
        case "remove" -> { parent.required(key); parent.remove(key); }
        case "add" -> parent.set(key, change.required("value"));
        default -> throw new IllegalArgumentException(change.toString());
      }
      var body = mapper.convertValue(changed, new TypeReference<LinkedHashMap<String, Object>>() {});
      String stage = "schema";
      try {
        var field = new YamlArtifactReader().readFieldSchemaArtifact(body);
        stage = "resolve";
        ValueConstraintProjection.resolve(field, resolver);
      } catch (ValueConstraintException | ArtifactParseException refused) {
        same(test.required("id").asText(), test.required("stage").asText(), stage);
        continue;
      }
      throw new AssertionError("Accepted " + test.required("id"));
    }
  }

  private void run() throws IOException {
    var manifest = read("manifest.json");
    var definitions = new ArrayList<ValueConstraintArtifact>();
    for (var entry : manifest.required("definitions")) definitions.add(definition(entry.required("stem").asText()));
    var resolver = MapValueConstraintResolver.of(definitions);
    var controls = new java.util.LinkedHashSet<String>();
    for (var entry : manifest.required("fields")) {
      field(entry.required("stem").asText(), resolver);
      controls.add(entry.required("control").asText());
    }
    for (String control : controls) field(control, resolver);
    sourceVersions();
    negatives(resolver);
    System.out.println(checks + " Java model checks passed");
  }

  public static void main(String[] args) throws IOException {
    new CheckJavaModels(Path.of(args[0])).run();
  }
}
