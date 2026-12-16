# CEDAR value constraint fixtures

**Contract v1 for the first implementation round.** These synthetic fixtures live outside `artifacts/` until the model, validation and client gates can consume them together. Treat them as shared inputs. Case IDs and paths in [manifest.json](manifest.json) are the interface between packages. The golden documents are target representations. No claim of reader or server support is implied.

## Wire contract

| Concern | Expected behavior |
|---|---|
| Type | Resource and YAML type `value-constraint`, collection and URI path `value-constraints`, JSON-LD type `https://schema.metadatacenter.org/core/ValueConstraint`. A versioned schema artifact with its own typed ID, lifecycle and ACL. No widget, instance properties or DOI |
| Definition | `_valueConstraints` contains `datatype` together with its own rules. JSON uses the YAML rule keys within this block. No default, cardinality, requiredness, multipleChoice, recommendedValue or UI on the standalone artifact. Reuse the field metadata and context vocabulary. No field schema boilerplate required on a definition |
| Temporal | A definition supplies only `datatype` (`xsd:date`, `xsd:time` or `xsd:dateTime`). A field keeps its own granularity, time format, time-zone setting and default. The stored field uses `temporalType` in its ordinary rule snapshot. A bound YAML field names the exact reference and omits the inline datatype. |
| Field | Author with `constraint: {id: …, version: 1.2.2}` or today's flat inline grammar. Do not mix. Store the exact pair as `_valueConstraintRef` and the effective ordinary field rules in `_valueConstraints`. Preserve local flags, default, name and description. No metadata inheritance. Snapshot content must agree with the source when binding |
| Identity | Resolve by exact published revision IRI and scalar version. Do not substitute latest. No implicit network I/O in readers. Keep an unresolved reference explicit. Refuse a conversion requiring materialization until the exact dependency is provided |
| Versions | New draft 0.0.1. New versioned artifact or feature requires model 1.7.0, including affected ancestors. Ordinary inline fields and unaffected siblings remain 1.6.0. A source release uses its independent structured pin. Preserve quoted dates |
| Service | Private definitions may supply public templates, without granting source access. Freeze all unresolved terminology releases on standalone publication or refuse atomically. Reject deletion of a referenced revision. Return authorized constraints by default in general listings. No creation UI |
| Composition | Later gated increment. Use `values` and `exclude` directly inside `_valueConstraints` for inline and standalone expressions. Verify support on the existing terminology endpoints. Never silently omit a negative operand or degrade to a union |

## Reading the fixtures

- `definitions/` contains published resources. `inline/` contains existing 1.6.0 controls. `bound/` contains matching 1.7.0 fields. The receipt field reuses the text definition with independent wording and a default. IDs and the ontology digest are synthetic.
- A stem has full `.json` and `.yaml`, minimal authoring `.minimal.yaml` and read-only `.compact.yaml`. Compare parsed mappings, preserving sequences, scalar types, case, flags and every meaningful rule. Preserve the nested version even when the outer version is absent. Minimal authoring has no root identity or lifecycle. A server create mints a new draft and never adopts the published fixture identity.
- Compare the inline controls with the corresponding field projection. The standalone text datatype is implicit on its field. Numeric `unit`, `decimalPlaces` and `datatype` become `unitOfMeasure`, `decimalPlace` and `numberType` on the field. The branch uses the legacy grouped arrays on the field. Complete release pins, depth zero and the four arrays must survive. All six controls were cross-checked using the existing Java and TypeScript YAML bridges. The shared definitions and new references were specified independently of the implementations under development.
- [Negative cases](negative.json) use a single RFC 6902 operation applied to a **fresh parsed copy** of the specified input. `add` sets or replaces an object member. The pointer identifies the mutation, not an exact error message. Every row must fail by the named stage. Schema and rules mean structural or semantic model validation. Resolve requires the supplied registry. Compare means checking the submitted projection against a published source. Update means comparing a changed document with the trusted prior document. A standalone parser cannot establish write history or permissions.
- [Acceptance cases](cases.json) specify the VC01–VC17 outcomes. Cross-system rows are targets for integration. [Composition](composition/) includes the draft input, a JSON fragment and independent membership vectors. This draft is **not** a positive first-round execution fixture. Its referenced datasets are hypothetical. Reject unsupported expressions explicitly in the first round.

### Temporal example

Compare the [definition](definitions/date.yaml), [bound field](bound/date.yaml) and [inline control](inline/date.yaml). The collection date field supplies its own leap-day default. Changing this field’s default leaves the shared definition untouched. The [time](bound/time.yaml) and [date-time](bound/date-time.yaml) fields exercise distinct precision settings. No temporal definition expresses a date range, duration or display mask.

## Integration rules

Run `node contracts/value-constraints/check.cjs` from the corpus repository with the existing `cedar-model-typescript-library` dependencies installed alongside it or under `$CEDAR_HOME`. The checker inspects fixture integrity only. It does not exercise the code under development. For actual acceptance run both production readers, renderers and validators and compare independently with the fixtures.

Keep CI tests independent of a user's checkout. Use isolated copies of test inputs in repository tests where necessary. Record fixture identities and coordinate any change to these examples with the integration owner. Do not edit shared locks, generated baselines or automatic corpus inventories during this round. Tests for legacy 1.6.0 must stay green. Promotion into the regular corpus, cross-language sync, private snapshot replay and all stack tests are separate gates.
