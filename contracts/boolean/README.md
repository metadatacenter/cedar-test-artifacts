# Boolean Field Contract

A Boolean field records one answer per occurrence. A scientist who chooses **No** stores `false`. A scientist who leaves the question unanswered stores a completed blank, which asserts no fact. These synthetic fixtures fix that distinction for every reader, writer and validator before the libraries implement it. They stay outside the automatic corpus, and a passing check means only that the fixtures agree with each other and with the rules written here.

The fixtures follow the [Duration contract](../duration/README.md). Run the check from the repository root with Node and the `yaml` package of a sibling or `$CEDAR_HOME` TypeScript model checkout:

```sh
node contracts/boolean/check.cjs
node --test contracts/boolean/rules.test.cjs
```

The check reads only these files, [rules.cjs](rules.cjs) and the YAML parser. It never loads a CEDAR model library, so its expectations cannot inherit a defect from the code under test. Each run also corrupts fresh in-memory copies, for example by changing one stored `false` to `"false"`, and fails unless both the hash check and the semantic check detect the change.

## The Wire Contract

A Boolean field uses `boolean-field` in YAML and `boolean` as its `_ui.inputType`. Its stored rules carry `booleanType: xsd:boolean` and the field's own `requiredValue` and optional `defaultValue`. A reusable definition carries `datatype: xsd:boolean` and no other rule. The instance schema admits `@type` and an `@value` of type `["boolean", "null"]`, and requires both keys.

| Concern | Expected behavior |
| --- | --- |
| Answers | Native `true` and `false` in JSON and YAML, typed `xsd:boolean`. Emit lowercase. Accept the expanded datatype IRI on input and compact it on output |
| Blank | `{"@type": "xsd:boolean", "@value": null}`, or `value: null` in YAML. Optional blanks are valid. Required blanks are incomplete but savable |
| Refusals | Quoted strings, numbers, labels, codes, conflicting datatypes, type lists, language tags and IRI objects block the write |
| Structure | After instance completion, an absent child, a bare `null`, an empty object or a missing `@type` or `@value` blocks the write. Completion never synthesizes `false` |
| Defaults | An absent key means no default. `false` and `true` are explicit defaults. A default applies once, to a new occurrence. A saved blank reopens as a blank |
| Versions | Inline fields and unbound trees stay at `1.6.0`. Definitions, bound fields and every tree containing a bound field use `1.7.0` |
| Binding | `constraint: {id, version}` in YAML and `_valueConstraintRef` in JSON name an exact published revision. A draft or absent revision does not resolve |

Requiredness concerns completeness only. Either answer satisfies a required question, so `required` never means "must be true".

## Finding Inputs

[manifest.json](manifest.json) lists stable stems relative to this directory. Append `.json`, `.yaml`, `.minimal.yaml` or `.compact.yaml`. Instances have full JSON and full and compact YAML only. Compare parsed documents by value, preserving sequence order and scalar type, as the [Duration contract](../duration/README.md#finding-inputs) describes. [hashes.json](hashes.json) records the SHA-256 of every JSON and YAML file here, so a consumer that vendors the corpus can verify its copy.

| Stems | What they exercise |
| --- | --- |
| `definitions/binary` | The published definition from the design, revision `1.2.2` |
| `definitions/binary-draft` | A valid draft with the same wording. It cannot be bound |
| `definitions/attestation` | A second published definition with the same value space and its own identity. Nothing deduplicates them |
| `inline/` and `bound/` with `frozen`, `include-drafts`, `consent` | No default, an explicit `false` default and an explicit `true` default, inline and bound |
| `bound/attested` | A field bound to the second definition |
| `controls/note`, `controls/setting` | A text field and a numeric field. Their answers `"false"` and `"0"` stay strings beside the Boolean answers |
| `trees/{inline,bound}-element` | A repeated Boolean, a required Boolean with a `false` default and an optional one with a `true` default |
| `trees/{inline,bound}-template` | The element repeated inside a template, with mixed siblings. The bound template binds both definitions |
| `instances/inline` | The three specimens of the design: Yes, No and unanswered |
| `instances/bound` | Repeated answers `false`, blank, `false` after clearing the middle occurrence |
| `instances/incomplete` | A required answer cleared after its `false` default applied. It is invalid and still savable |

Each instance entry in the manifest lists its expected findings, the answer counts per field and the Boolean facts an RDF export emits. Counts describe occurrences, not records. A blank contributes to no fact and to no count of `true` or `false`.

## Executing the Vectors

[matrix.json](matrix.json) crosses both definition styles, required and optional fields, the three default states and the three answer states. Start from the field the `profiles` map selects for the default state, set `requiredValue` from the row and place the answer in `@value`. Its scenario rows give the value of a new occurrence, a reopened saved blank and an answer after Clear.

[cases.json](cases.json) groups literal nodes by expected finding. Apply each node to the `frozen` field in both modes and at each listed requiredness. A group marked `absent` also covers a missing child. The `controls` entries are answers from checkbox, controlled-term, text, numeric, temporal and duration fields. Each is refused by a Boolean field and, where the entry gives `ownFinding`, keeps its meaning in its own field. The `yaml` entries are child mappings parsed with the YAML 1.2 core schema. Plain `True` and `FALSE` are Booleans there. `yes`, `no`, `on` and `off` are strings and therefore refused, although a YAML 1.1 loader reads them as Booleans, which the `yaml11` column records.

[negative.json](negative.json) applies one RFC 6902 change to a fresh copy of a named input. The stage identifies the check that must refuse it:

- `schema` covers structure and rule shape, including irrelevant rules such as bounds, patterns, units, precision and choices.
- `resolve` covers a missing or unpublished revision.
- `compare` covers a projection or tree that disagrees with its source, including a dropped or altered `false` default.
- `update` covers a reference changed without an explicit rebind.
- `instance` rows give the finding for the changed instance. Only `required` leaves the instance savable.
- `normalize` rows are positive controls. The expanded datatype IRI produces the same canonical document.

[transitions.json](transitions.json) holds four groups. The answer transitions cover every action from blank, `true` and `false`, with the resulting value, dirty flag and finding. The repeat transitions clear, delete, answer and append occurrences and keep the remaining answers in place. The default transitions set, change and remove a field default in Designer and keep JSON and YAML in step. The rebind transitions rebind explicitly and leave the stored field unchanged when the target is a draft or another datatype.

Each row records `valid`, `canSave` and `serverWrite` independently. These are expectations for an authorized write with its dependencies available, not observations of a server.
