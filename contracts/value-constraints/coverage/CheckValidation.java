import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import org.metadatacenter.model.validation.CedarValidator;
import org.metadatacenter.model.validation.ValueConstraintBindingValidator;
import org.metadatacenter.model.validation.report.ValidationReport;

/** Offline contract check. Supply the contract directory and put the candidate validator first on the classpath. */
class CheckValidation {
  private final ObjectMapper mapper = new ObjectMapper();
  private final CedarValidator validator = new CedarValidator();
  private final Map<String, ObjectNode> sources = new HashMap<>();
  private final Path root;
  private int checks, failures;

  CheckValidation(Path root) { this.root = root; }

  private JsonNode read(String file) throws IOException {
    return mapper.readTree(root.resolve(file).toFile());
  }

  private ObjectNode body(String stem) throws IOException {
    return (ObjectNode) read(stem + ".json");
  }

  private void check(String name, boolean ok, Object reason) {
    ++checks;
    if (!ok) {
      ++failures;
      String detail = String.valueOf(reason).replaceAll("\\s+", " ");
      System.err.println(name + " failed. " + detail.substring(0, Math.min(330, detail.length())));
    }
  }

  private void accept(String name, ValidationReport result) {
    check(name, result.canSave(), result.getFindings());
  }

  private void binding(String name, ObjectNode field, ObjectNode source) throws IOException {
    accept(name + " field", validator.validateTemplateField(field));
    var findings = ValueConstraintBindingValidator.verifyBindingAgainstSource(field, source, "");
    check(name + " projection", findings.isEmpty(), findings);
  }

  private void documents() throws IOException {
    var manifest = read("manifest.json");
    for (var definition : manifest.required("definitions")) {
      var source = body(definition.required("stem").asText());
      String key = definition.required("key").asText();
      sources.put(key, source);
      accept("definition " + key, validator.validateValueConstraint(source));
    }
    var seen = new HashSet<String>();
    for (var field : manifest.required("fields")) {
      var stem = field.required("stem").asText();
      var control = field.required("control").asText();
      if (seen.add(control)) accept(control, validator.validateTemplateField(body(control)));
      binding(stem, body(stem), sources.get(field.required("source").asText()));
    }
  }

  private void operandCase(String name, JsonNode vectors, JsonNode names, JsonNode exclusions) throws IOException {
    var source = sources.get("branch").deepCopy();
    var field = body("bound/branch");
    var rules = (ObjectNode) field.required("_valueConstraints");
    var values = ((ObjectNode) source.required("_valueConstraints")).putArray("values");
    rules.putArray("branches");
    for (var key : names) {
      var op = vectors.required(key.asText());
      var group = op.required("group").asText();
      ObjectNode value = op.required("value").deepCopy();
      ObjectNode entry = op.required("entry").deepCopy();
      if (exclusions != null && group.equals(exclusions.required("group").asText())) {
        value.set("exclusions", exclusions.required("excluded"));
        entry.set("exclusions", exclusions.required("excluded"));
      }
      values.add(value);
      ((ArrayNode) rules.required(group)).add(entry);
    }
    if (exclusions != null) {
      var report = validator.validateValueConstraint(source);
      check(name + " per-source exclusion in standalone rule", !report.canSave(), report);
      return;
    }
    accept(name + " definition", validator.validateValueConstraint(source));
    binding(name, field, source);
    // Neither side can be used as the oracle for the other. Also exercise one-sided drift.
    ((ObjectNode) values.get(0)).put("sourceSystem", "changed");
    var drift = ValueConstraintBindingValidator.verifyBindingAgainstSource(field, source, "");
    check(name + " source drift", drift.stream().anyMatch(f -> f.code().equals("bindingSnapshotMismatch")), drift);
  }

  private void operands() throws IOException {
    var matrix = read("coverage/operands.json");
    var controls = matrix.required("controls");
    var vectors = matrix.required("operands");
    for (var control : controls.properties()) {
      operandCase(control.getKey(), vectors, control.getValue(), null);
    }
    for (var test : read("coverage/exclusions.json")) {
      operandCase(test.required("id").asText(), vectors, controls.required(test.required("base").asText()), test);
    }
  }

  private void sourceVersions() throws IOException {
    for (var test : read("coverage/source-versions.json")) {
      var body = body("definitions/branch");
      var entry = (ObjectNode) body.at("/_valueConstraints/values/0");
      if (test.has("version")) entry.set("version", test.get("version"));
      else entry.remove("version");
      var result = validator.validateValueConstraint(body);
      check(test.required("name").asText(), result.canSave() == test.required("valid").asBoolean(), result.getFindings());
    }
  }

  private void negatives() throws IOException {
    for (var test : read("negative.json")) {
      String input = test.required("input").asText();
      if (!input.endsWith(".json")) continue; // YAML-only cases belong to the readers.
      ObjectNode original = (ObjectNode) read(input);
      ObjectNode changed = original.deepCopy();
      var change = test.required("change");
      String path = change.required("path").asText();
      int split = path.lastIndexOf('/');
      ObjectNode parent = (ObjectNode) changed.at(path.substring(0, split));
      String key = path.substring(split + 1);
      switch (change.required("op").asText()) {
        case "add" -> parent.set(key, change.required("value"));
        case "remove" -> {
          parent.required(key);
          parent.remove(key);
        }
        default -> throw new IllegalArgumentException(change.toString());
      }
      boolean refused = switch (test.required("stage").asText()) {
        case "schema", "rules" -> !(input.startsWith("definitions/")
            ? validator.validateValueConstraint(changed) : validator.validateTemplateField(changed)).canSave();
        case "compare" -> {
          var source = sources.values().stream().filter(s -> s.required("@id").equals(
              original.at("/_valueConstraintRef/id"))).findFirst().orElseThrow();
          yield ValueConstraintBindingValidator.verifyBindingAgainstSource(changed, source, "")
              .stream().anyMatch(f -> f.code().equals("bindingSnapshotMismatch"));
        }
        case "update" -> ValueConstraintBindingValidator.verifyRetainedBindings(original, changed, "")
            .stream().anyMatch(f -> f.code().equals("bindingDetached"));
        default -> throw new IllegalArgumentException(test.toString());
      };
      check(test.required("id").asText(), refused, "Expected rejection at " + test.required("stage"));
    }
  }

  public static void main(String[] args) throws IOException {
    var run = new CheckValidation(Path.of(args[0]));
    run.documents();
    run.operands();
    run.sourceVersions();
    run.negatives();
    System.out.printf("%d validator checks, %d failures%n", run.checks, run.failures);
    if (run.failures > 0) throw new AssertionError("Contract failures");
  }
}
