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
    int before = terminologyCalls.get();
    Set<String> constraints = new HashSet<>();
    Set<String> consumers = new HashSet<>();
    String initialDefinition = null;
    for (int pass = 0; pass < 3; pass++) {
      var ledger = Ledger.open(work.resolve(pass == 2 ? "fresh.json" : "original.json"));
      var inventory = Inventory.load(api, definitions, fields, ledger);
      var plan = planner.plan(source, inventory, ledger);
      assertEquals(Map.of("97", List.of("sole-current"), "98", List.of("shared-display"),
          "99", List.of("different-current-labels")), collisions(plan));
      assertEquals(1, plan.findings.stream().filter(f -> "ambiguous-code".equals(f.code())).count(),
          plan.findings::toString);
      var ambiguous = plan.domains.stream().filter(d -> "ambiguous-code".equals(d.reasonCode)).toList();
      assertEquals(1, ambiguous.size());
      assertEquals("99", ambiguous.get(0).key.publicId());
      assertEquals(ImportPlan.DomainState.UNSUPPORTED, ambiguous.get(0).state);
      var refused = plan.field("1012", "1.0");
      assertEquals(ImportPlan.FieldAction.UNCONVERTED, refused.action);
      assertEquals("domain-not-published:ambiguous-code", refused.reasonCode);
      if (pass > 0) {
        assertEquals(0, plan.pendingWrites(), plan.statistics::toString);
        var result = Reconciler.reconcile(plan, inventory, ledger);
        assertTrue(result.path("reconciled").asBoolean(), result::toString);
        assertEquals(2, result.at("/counts/domainsUnsupported").asInt(), result::toString);
      }
      var applied = new Applier(api, ledger, definitions, fields, work, 30).apply(plan);
      assertFalse(applied.aborted(), applied.report()::toString);
      assertEquals(0, applied.failures(), applied.report()::toString);
      if (pass > 0) assertEquals(0, applied.writes(), applied.report()::toString);
      var ids = api.listFolder(definitions, "value-constraint");
      var bound = api.listFolder(fields, "field");
      assertEquals(8, ids.size());
      assertEquals(10, bound.size());
      if (pass == 0) {
        constraints.addAll(ids);
        consumers.addAll(bound);
      }
      assertEquals(constraints, Set.copyOf(ids));
      assertEquals(consumers, Set.copyOf(bound));
      var codedRefs = new HashSet<String>();
      var dateRefs = new HashSet<String>();
      var seen = new HashSet<String>();
      for (var field : bound) {
        var stored = api.getField(field).body();
        String ref = stored.at("/_valueConstraintRef/id").asText();
        assertTrue(constraints.contains(ref));
        assertEquals("bibo:published", stored.path("bibo:status").asText());
        String cde = stored.path("schema:identifier").asText();
        seen.add(cde);
        switch (cde) {
          case "1006", "1007" -> {
            dateRefs.add(ref);
            checkTemporal(api, stored, "xsd:date", "year");
          }
          case "1008" -> checkTemporal(api, stored, "xsd:time", "minute");
          case "1009" -> checkTemporal(api, stored, "xsd:dateTime", "second");
          case "1010" -> checkCodes(api, stored, "97", Map.of("A", "Current meaning", "B", "Other meaning"));
          case "1011" -> checkCodes(api, stored, "98", Map.of("C", "Shared meaning", "D", "Distinct meaning"));
        }
        if (cde.equals("1001") || cde.equals("1002")) {
          codedRefs.add(ref);
          var values = stored.at("/_valueConstraints/classes");
          assertEquals(2, values.size(), stored::toString);
          assertNotEquals(values.get(0).get("uri"), values.get(1).get("uri"));
        }
      }
      assertEquals(Set.of("1001", "1002", "1003", "1004", "1006", "1007", "1008", "1009", "1010", "1011"), seen);
      assertEquals(1, dateRefs.size());
      assertEquals(1, codedRefs.size());
      initialDefinition = codedRefs.iterator().next();
      assertEquals(before, terminologyCalls.get(), "Direct codes must not require terminology lookups");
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
    assertEquals(before, terminologyCalls.get());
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
        +"</DataElementsList>";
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
                                 Map<String, String> labelsByCode) throws Exception {
    var expected = new HashMap<String, String>();
    labelsByCode.forEach((code, label) ->
        expected.put(ImportOptions.DEFAULT_CODE_NAMESPACE + domain + "/codes/" + code, label));
    var actual = new HashMap<String, String>();
    for (var value : field.at("/_valueConstraints/classes")) {
      assertNull(actual.put(value.path("uri").asText(), value.path("label").asText()), field::toString);
    }
    assertEquals(expected, actual, field::toString);
    var definition = api.getValueConstraint(field.at("/_valueConstraintRef/id").asText()).body();
    assertEquals("bibo:published", definition.path("bibo:status").asText());
    assertEquals(definition.required("pav:version"), field.at("/_valueConstraintRef/version"));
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
