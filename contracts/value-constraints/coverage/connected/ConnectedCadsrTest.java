package org.metadatacenter.cedar.resource.resources;

import org.junit.jupiter.api.Test;
import org.metadatacenter.cadsr.ingestor.direct.apply.Applier;
import org.metadatacenter.cadsr.ingestor.direct.apply.Reconciler;
import org.metadatacenter.cadsr.ingestor.direct.cedar.HttpCedarClient;
import org.metadatacenter.cadsr.ingestor.direct.mapping.ImportOptions;
import org.metadatacenter.cadsr.ingestor.direct.plan.ImportPlan;
import org.metadatacenter.cadsr.ingestor.direct.plan.Inventory;
import org.metadatacenter.cadsr.ingestor.direct.plan.Planner;
import org.metadatacenter.cadsr.ingestor.direct.source.CadsrXmlReader;
import org.metadatacenter.cadsr.ingestor.direct.state.Ledger;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Optional extension of the ordinary lifecycle check using only disposable, synthetic CDEs. */
class ConnectedCadsrTest extends ConnectedResourceTest {
  @Override
  @Test void lifecycleAndBindings() throws Exception {
    super.lifecycleAndBindings();
    String definitions = createTestFolder("caDSR definitions");
    String fields = createTestFolder("caDSR fields");
    var api = new HttpCedarClient("http://127.0.0.1:" + SERVER.getLocalPort(),
        authHeader.substring(authHeader.indexOf(" ") + 1), Duration.ofSeconds(20));
    var source = CadsrXmlReader.readXml("synthetic.xml", xml());
    var planner = new Planner(ImportOptions.defaults());
    var work = Path.of(System.getProperty("vc.smoke"));
    var releases = Map.of("NCIT", "b8d0c740da33ea43983d9d3e8787136d21fe784659e94ad8eef40514564f6afb",
        "NCBITAXON", "0075bf9505ffab5467144b98f37694fcf17873a30ce0cc48b02b7546ea709fc7",
        "HGNC", "e7426f881819a5409d5b273de9387e8a3b58a153491e35005d671b121371ee11");
    // A deployment can hold a snapshot on disk without serving it. The exact lookup then returns [].
    String taxonRoute = "/bioportal/ontologies/NCBITAXON/versions?version_id=" + releases.get("NCBITAXON");
    extraReleaseRoutes.put(taxonRoute, "");
    var unavailable = CadsrXmlReader.readXml("taxon.xml", "<DataElementsList>" + taxonomy() + "</DataElementsList>");
    var firstLedger = Ledger.open(work.resolve("original.json"));
    var attempt = planner.plan(unavailable, Inventory.load(api, definitions, fields, firstLedger), firstLedger);
    var refused = new Applier(api, firstLedger, definitions, fields, work, 30).apply(attempt);
    assertEquals(1, refused.failures(), refused.report()::toString);
    assertEquals(Set.of(taxonRoute), new HashSet<>(extraReleaseChecks));
    assertTrue(api.listFolder(fields, "field").isEmpty());
    var drafts = api.listFolder(definitions, "value-constraint");
    assertEquals(1, drafts.size());
    assertEquals("bibo:draft", api.getValueConstraint(drafts.get(0)).body().path("bibo:status").asText());
    extraReleaseChecks.clear();
    int before = terminologyCalls.get();
    releases.forEach((acronym, hash) -> extraReleaseRoutes.put(
            "/bioportal/ontologies/" + acronym + "/versions?version_id=" + hash, hash));
    int afterPublication = -1;
    Set<String> constraints = new HashSet<>();
    Set<String> consumers = new HashSet<>();
    String initialDefinition = null;
    for (int pass = 0; pass < 3; pass++) {
      var ledger = Ledger.open(work.resolve(pass == 2 ? "fresh.json" : "original.json"));
      var inventory = Inventory.load(api, definitions, fields, ledger);
      var plan = planner.plan(source, inventory, ledger);
      assertEquals(Map.of("97", List.of("sole-current"), "98", List.of("shared-display"),
          "99", List.of("different-current-labels")), collisions(plan));
      assertTrue(plan.findings.stream().noneMatch(f -> "ambiguous-code".equals(f.code())), plan.findings::toString);
      assertEquals(pass == 0 ? ImportPlan.FieldAction.CREATE_BOUND : ImportPlan.FieldAction.ALREADY_BOUND,
          plan.field("1012", "1.0").action);
      assertEquals("unsupported-workflow-status", plan.field("1015", "1.0").reasonCode);
      assertEquals("unsupported-domain-workflow-status", plan.field("1016", "1.0").reasonCode);
      if (pass > 0) {
        assertEquals(0, plan.pendingWrites(), plan.statistics::toString);
        var result = Reconciler.reconcile(plan, inventory, ledger);
        assertTrue(result.path("reconciled").asBoolean(), result::toString);
        assertEquals(2, result.at("/counts/domainsUnsupported").asInt(), result::toString);
      }
      var applied = new Applier(api, ledger, definitions, fields, work, 30).apply(plan);
      assertFalse(applied.aborted(), applied.report()::toString);
      assertEquals(0, applied.failures(), () -> {
        var failures = new ArrayList<String>();
        for (var outcome : applied.report().path("outcomes")) {
          if ("failed".equals(outcome.path("outcome").asText())) failures.add(outcome.toString());
        }
        return failures.toString();
      });
      if (pass > 0) assertEquals(0, applied.writes(), applied.report()::toString);
      var ids = api.listFolder(definitions, "value-constraint");
      var bound = api.listFolder(fields, "field");
      assertEquals(15, ids.size());
      assertTrue(ids.contains(drafts.get(0)), "Publishing after the pin is available must resume the original draft");
      assertEquals(18, bound.size());
      if (pass == 0) {
        constraints.addAll(ids);
        consumers.addAll(bound);
      }
      assertEquals(constraints, Set.copyOf(ids));
      assertEquals(consumers, Set.copyOf(bound));
      var codedRefs = new HashSet<String>();
      var dateRefs = new HashSet<String>();
      var diseaseRefs = new HashSet<String>();
      var seen = new HashSet<String>();
      for (var field : bound) {
        var stored = api.getField(field).body();
        String ref = stored.at("/_valueConstraintRef/id").asText();
        assertTrue(constraints.contains(ref));
        assertEquals("bibo:published", stored.path("bibo:status").asText());
        String cde = stored.path("schema:identifier").asText();
        seen.add(cde);
        switch (cde) {
          case "14905532", "15997557" -> {
            diseaseRefs.add(ref);
            checkBranches(api, stored, "NCIT", "descendant-of", List.of("#C2991"), 3);
          }
          case "14913015" -> checkBranches(api, stored, "NCIT", "descendant-of", List.of("#C1909", "#C1913"), 3);
          case "10543100" -> checkBranches(api, stored, "NCBITAXON", "is-a", List.of("/NCBITaxon_1"), 0);
          case "12461467" -> checkBranches(api, stored, "HGNC", "descendant-of", List.of("/SHGNC_00001"), 0);
          case "1006", "1007" -> {
            dateRefs.add(ref);
            checkTemporal(api, stored, "xsd:date", "year");
          }
          case "1008" -> checkTemporal(api, stored, "xsd:time", "minute");
          case "1009" -> checkTemporal(api, stored, "xsd:dateTime", "second");
          case "1010" -> checkCodes(api, stored, "97", Map.of("721/code=A", "Current meaning", "722/code=B", "Other meaning"));
          case "1011" -> checkCodes(api, stored, "98", Map.of("730/code=C", "Shared meaning", "732/code=D", "Distinct meaning"));
          case "1012" -> checkCodes(api, stored, "99", Map.of("740/code=E", "Left meaning",
              "741/code=E", "Right meaning", "742/code=F", "Fine meaning"));
          case "1013", "1014" -> {
            String type = cde.equals("1013") ? "xsd:float" : "xsd:decimal";
            String unit = cde.equals("1013") ? "ml" : "min";
            var rules = api.getValueConstraint(ref).body().required("_valueConstraints");
            assertEquals(type, rules.required("datatype").asText());
            assertEquals(unit, rules.required("unit").asText());
            assertEquals(type, stored.at("/_valueConstraints/numberType").asText());
            assertEquals(unit, stored.at("/_valueConstraints/unitOfMeasure").asText());
            assertFalse(stored.path("_valueConstraints").has("temporalType"));
            assertFalse(stored.path("_valueConstraints").has("maxLength"));
          }
        }
        if (cde.equals("1001") || cde.equals("1002")) {
          codedRefs.add(ref);
          var values = stored.at("/_valueConstraints/classes");
          assertEquals(2, values.size(), stored::toString);
          assertNotEquals(values.get(0).get("uri"), values.get(1).get("uri"));
        }
      }
      assertEquals(Set.of("1001", "1002", "1003", "1004", "1006", "1007", "1008", "1009", "1010", "1011", "1012",
          "1013", "1014", "14905532", "15997557", "14913015", "10543100", "12461467"), seen);
      assertEquals(1, diseaseRefs.size());
      assertEquals(1, dateRefs.size());
      assertEquals(1, codedRefs.size());
      initialDefinition = codedRefs.iterator().next();
      assertEquals(extraReleaseRoutes.keySet(), new HashSet<>(extraReleaseChecks));
      assertEquals(before + extraReleaseChecks.size(), terminologyCalls.get(), "Only exact release checks are expected");
      if (pass == 0) afterPublication = terminologyCalls.get();
      else assertEquals(afterPublication, terminologyCalls.get(), "Replays should reuse the published rules");
      System.out.printf("caDSR import pass %d made %d writes%n", pass, applied.writes());
    }
    var revision = record("1001", "90", "Enumerated", codes().replace("</PermissibleValues>", """
        <PermissibleValues_ITEM><VALIDVALUE>03</VALIDVALUE><VALUEMEANING>New</VALUEMEANING>
          <VMPUBLICID>711</VMPUBLICID><VMVERSION>1.0</VMVERSION></PermissibleValues_ITEM>
        </PermissibleValues>"""))
        .replace("<VERSION>1.0", "<VERSION>2.0").replace("<Version>1.0", "<Version>2.0");
    var changed = CadsrXmlReader.readXml("revision.xml", xml().replace("</DataElementsList>",
        revision + "</DataElementsList>"));
    var ledger = Ledger.open(work.resolve("original.json"));
    var next = planner.plan(changed, Inventory.load(api, definitions, fields, ledger), ledger);
    var applied = new Applier(api, ledger, definitions, fields, work, 30).apply(next);
    assertEquals(0, applied.failures(), applied.report()::toString);
    assertTrue(applied.writes() > 0, applied.report()::toString);
    var after = planner.plan(changed, Inventory.load(api, definitions, fields, ledger), ledger);
    assertEquals(0, after.pendingWrites(), after.statistics::toString);
    String successor = after.fields.stream().filter(f -> "1001".equals(f.cdePublicId)
        && "2.0".equals(f.cdeVersion)).findFirst().orElseThrow().existingId;
    assertNotNull(successor);
    var updated = api.getField(successor).body();
    assertEquals(3, updated.at("/_valueConstraints/classes").size());
    String currentDefinition = updated.at("/_valueConstraintRef/id").asText();
    assertNotEquals(initialDefinition, currentDefinition);
    assertEquals(initialDefinition, api.getValueConstraint(currentDefinition).body().path("pav:previousVersion").asText());
    for (String id : consumers) {
      var original = api.getField(id).body();
      if (original.path("schema:identifier").asText().matches("100[12]")) {
        assertEquals(initialDefinition, original.at("/_valueConstraintRef/id").asText());
        assertEquals(2, original.at("/_valueConstraints/classes").size());
      }
    }
    assertEquals(afterPublication, terminologyCalls.get(), "An explicit list successor needs no release lookup");
  }

  private static void checkTemporal(HttpCedarClient api, com.fasterxml.jackson.databind.JsonNode field,
                                    String datatype, String granularity) throws Exception {
    var definition = api.getValueConstraint(field.at("/_valueConstraintRef/id").asText()).body();
    assertEquals("bibo:published", definition.path("bibo:status").asText());
    assertEquals(definition.required("pav:version"), field.at("/_valueConstraintRef/version"));
    assertEquals(1, definition.required("_valueConstraints").size());
    assertEquals(datatype, definition.at("/_valueConstraints/datatype").asText());
    assertEquals(datatype, field.at("/_valueConstraints/temporalType").asText());
    assertEquals("temporal", field.at("/_ui/inputType").asText());
    assertEquals(granularity, field.at("/_ui/temporalGranularity").asText());
    if (!"xsd:date".equals(datatype)) assertEquals("24h", field.at("/_ui/inputTimeFormat").asText());
  }

  private static String record(String id, String domain, String type, String details) {
    return """
        <DataElement><PUBLICID>%s</PUBLICID><VERSION>1.0</VERSION><WORKFLOWSTATUS>RELEASED</WORKFLOWSTATUS>
          <LONGNAME>Sample %s</LONGNAME><PREFERREDNAME>SAMPLE_%s</PREFERREDNAME>
          <PREFERREDDEFINITION>Record sample.</PREFERREDDEFINITION>
          <VALUEDOMAIN><PublicId>%s</PublicId><Version>1.0</Version><LongName>Choice %s</LongName>
            <PreferredDefinition>Values.</PreferredDefinition><WorkflowStatus>RELEASED</WorkflowStatus>
            <ValueDomainType>%s</ValueDomainType>%s</VALUEDOMAIN>
        </DataElement>
        """.formatted(id,id,id,domain,domain,type,details);
  }
  private static String codes() {
    return """
       <Datatype>CHARACTER</Datatype><PermissibleValues>
       <PermissibleValues_ITEM><VALIDVALUE>01</VALIDVALUE><VALUEMEANING>Shared</VALUEMEANING><VMPUBLICID>710</VMPUBLICID><VMVERSION>1.0</VMVERSION></PermissibleValues_ITEM>
       <PermissibleValues_ITEM><VALIDVALUE>02</VALIDVALUE><VALUEMEANING>Shared</VALUEMEANING><VMPUBLICID>710</VMPUBLICID><VMVERSION>1.0</VMVERSION></PermissibleValues_ITEM>
       </PermissibleValues>
       """;
  }

  private static String xml() {
    return "<DataElementsList>" + record("1001", "90", "Enumerated", codes()) + record("1002", "90", "Enumerated", codes())
        +record("1003","91","NonEnumerated","<Datatype>CHARACTER</Datatype><MinimumLength>1</MinimumLength><MaximumLength>17</MaximumLength>")
        +record("1004","92","NonEnumerated","<Datatype>NUMBER</Datatype><MinimumValue>1</MinimumValue><MaximumValue>12</MaximumValue>")
        +record("1005","93","NonEnumerated","<Datatype>UNKNOWN</Datatype>")
        +record("1006","94","NonEnumerated","<Datatype>DATE</Datatype><DisplayFormat>YYYY</DisplayFormat>")
        +record("1007","94","NonEnumerated","<Datatype>DATE</Datatype><DisplayFormat>YYYY</DisplayFormat>")
        +record("1008","95","NonEnumerated","<Datatype>TIME</Datatype><DisplayFormat>hh:mm</DisplayFormat>")
        +record("1009","96","NonEnumerated","<Datatype>DATE/TIME</Datatype>")
        +record("1010","97","Enumerated",repeated(
            pv("A", "Retired meaning", "720", "1.0", null, null, "2001-01-01", "2010-01-01")
            + pv("A", "Current meaning", "721", "1.0", null, null, "2010-01-02", null)
            + pv("B", "Other meaning", "722", "1.0", null, null, null, null)))
        +record("1011","98","Enumerated",repeated(
            pv("C", "Shared meaning", "730", "1.0", "C25326", "NCI", null, null)
            + pv("C", "Shared meaning", "731", "1.0", "C25326", "NCI", null, null)
            + pv("D", "Distinct meaning", "732", "1.0", null, null, null, null)))
        +record("1012","99","Enumerated",repeated(
            pv("E", "Left meaning", "740", "1.0", "C25326", "NCI", null, null)
            + pv("E", "Right meaning", "741", "1.0", "C25326", "NCI", null, null)
            + pv("F", "Fine meaning", "742", "1.0", null, null, null, null)))
        +record("1013","100","Non-enumerated","<Datatype>Floating-point</Datatype>"
            + "<MaximumLength>25</MaximumLength><UnitOfMeasure>ml</UnitOfMeasure>")
        +record("1014","101","Non-enumerated","<Datatype>TIME</Datatype>"
            + "<MaximumLength>8</MaximumLength><UnitOfMeasure>min</UnitOfMeasure>")
        +record("1015","102","Enumerated",codes()).replace("<WORKFLOWSTATUS>RELEASED", "<WORKFLOWSTATUS>DRAFT NEW")
        +record("1016","103","Enumerated",codes()).replace("<WorkflowStatus>RELEASED", "<WorkflowStatus>RETIRED ARCHIVED")
        +externalFields()
        +"</DataElementsList>";
  }

  private static String externalFields() {
    String fallbacks = reference("Unknown", "Unknown", "5682953", "C17998")
        + reference("Not Reported", "Not Reported", "5612322", "C43234")
        + reference("Not Otherwise Specified", "Not Otherwise Specified", "2853071", "C19594");
    String ncit = "https://evsexplore.semantics.cancer.gov/evsexplore/hierarchy/ncit/";
    String disease = reference(ncit + "C2991", "NCI Thesaurus Disease or Disorder", "14913198", "C2991, C43816");
    return external("14905532", "14905524", 100, disease + fallbacks)
        + external("15997557", "14905524", 100, disease + fallbacks)
        + external("14913015", "14912947", 200,
            reference(ncit + "C1913", "NCI Thesaurus Drug or Chemical by Structure", "14905526", "C1913, C43816")
            + fallbacks + reference(ncit + "C1909", "NCI Thesaurus Pharmacologic Substance", "14912951", "C1909, C43816"))
        + taxonomy()
        + external("12461467", "12461466", 25,
            reference("https://www.genenames.org/", "HUGO Gene Nomenclature Database", "12126009", "C207059"))
        + external("14883072", "11365369", 30,
            reference("https://www.ebi.ac.uk/ols4/ontologies/uberon", "Uberon", "123", "C123"));
  }

  private static String taxonomy() {
    return external("10543100", "12136510", 50,
        reference("https://www.ncbi.nlm.nih.gov/taxonomy", "NCBI Taxonomy", "14753627", "C205300"));
  }

  private static String reference(String code, String label, String meaning, String concepts) {
    return pv(code, label, meaning, "1", concepts, "NCI Thesaurus", null, null);
  }

  private static String external(String id, String domain, int width, String rows) {
    return record(id, domain, "Enumerated by Reference",
        "<MaximumLength>" + width + "</MaximumLength>" + repeated(rows)).replace("<Version>1.0", "<Version>1");
  }

  private static void checkBranches(HttpCedarClient api, com.fasterxml.jackson.databind.JsonNode field,
                                    String acronym, String operator, List<String> roots, int choices) throws Exception {
    var definition = api.getValueConstraint(field.at("/_valueConstraintRef/id").asText()).body();
    var operands = definition.at("/_valueConstraints/values");
    var branches = field.at("/_valueConstraints/branches");
    assertEquals(roots.size() + choices, operands.size());
    assertEquals(roots.size(), branches.size());
    for (int index = 0; index < roots.size(); index++) {
      var branch = branches.get(index);
      var operand = operands.get(index);
      assertTrue(branch.required("uri").asText().endsWith(roots.get(index)));
      assertEquals("bioportal", branch.required("sourceSystem").asText());
      assertEquals(acronym, branch.required("acronym").asText());
      assertEquals(operator, branch.required("operator").asText());
      assertEquals(64, branch.at("/version/id").asText().length());
      assertEquals(branch.required("version"), operand.required("version"));
      assertEquals(branch.required("uri"), operand.required("termBaseIri"));
    }
    var classes = field.at("/_valueConstraints/classes");
    assertEquals(choices, classes.size());
    Set<String> labels = new HashSet<>();
    for (var value : classes) {
      assertEquals("Value", value.required("type").asText());
      assertTrue(value.required("uri").asText().contains("/cadsr/value-domains/"));
      labels.add(value.required("label").asText());
    }
    if (choices > 0) assertEquals(Set.of("Unknown", "Not Reported", "Not Otherwise Specified"), labels);
  }

  private static String repeated(String items) {
    return "<Datatype>CHARACTER</Datatype><PermissibleValues>" + items + "</PermissibleValues>";
  }

  private static String pv(String code, String label, String vm, String vmVersion, String concepts, String origin,
                           String begin, String end) {
    return "<PermissibleValues_ITEM><VALIDVALUE>" + code + "</VALIDVALUE><VALUEMEANING>" + label + "</VALUEMEANING>"
        + "<VMPUBLICID>" + vm + "</VMPUBLICID><VMVERSION>" + vmVersion + "</VMVERSION>"
        + (concepts == null ? "" : "<MEANINGCONCEPTS>" + concepts + "</MEANINGCONCEPTS>")
        + (origin == null ? "" : "<MEANINGCONCEPTORIGIN>" + origin + "</MEANINGCONCEPTORIGIN>")
        + (begin == null ? "" : "<PVBEGINDATE>" + begin + "</PVBEGINDATE>")
        + (end == null ? "" : "<PVENDDATE>" + end + "</PVENDDATE>")
        + "</PermissibleValues_ITEM>";
  }

  /** The stored field and its definition offer exactly the expected code IRIs and labels, never a retired label. */
  private static void checkCodes(HttpCedarClient api, com.fasterxml.jackson.databind.JsonNode field, String domain,
                                 Map<String, String> labelsByIdentity) throws Exception {
    var expected = new HashMap<String, String>();
    labelsByIdentity.forEach((identity, label) ->
        expected.put(ImportOptions.DEFAULT_CODE_NAMESPACE + domain + "/meanings/" + identity, label));
    var actual = new HashMap<String, String>();
    for (var value : field.at("/_valueConstraints/classes")) {
      assertEquals("Value", value.path("type").asText());
      assertEquals("caDSR", value.path("source").asText());
      assertNull(actual.put(value.path("uri").asText(), value.path("label").asText()), field::toString);
    }
    assertEquals(expected, actual, field::toString);
    var definition = api.getValueConstraint(field.at("/_valueConstraintRef/id").asText()).body();
    assertEquals("bibo:published", definition.path("bibo:status").asText());
    assertEquals(definition.required("pav:version"), field.at("/_valueConstraintRef/version"));
    var operands = definition.at("/_valueConstraints/values");
    assertEquals(expected.size(), operands.size());
    for (var operand : operands) {
      assertEquals("class", operand.path("type").asText());
      assertEquals("value", operand.path("termType").asText());
      assertEquals("caDSR", operand.path("sourceAcronym").asText());
      assertFalse(operand.has("version"));
    }
    assertFalse(field.toString().contains("Retired meaning"), field::toString);
    assertFalse(definition.toString().contains("Retired meaning"), definition::toString);
  }

  /** Each domain with a repeated code, with the decision for each such code. */
  private static Map<String, List<String>> collisions(ImportPlan plan) {
    var result = new HashMap<String, List<String>>();
    for (var domain : plan.domains) {
      if (domain.mapping == null || !domain.mapping.hasCodeCollisions()) continue;
      var decisions = new ArrayList<String>();
      domain.mapping.source().required("codeCollisions").forEach(c -> decisions.add(c.path("decision").asText()));
      assertNull(result.put(domain.key.publicId(), decisions));
    }
    return result;
  }
}
