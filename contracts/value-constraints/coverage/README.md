# Compatibility and offline resolution checks

These supplemental checks use the [frozen contract](../README.md). They run outside automatic corpus discovery. All inputs are synthetic. The offline checks below use no CEDAR service. A separate [connected check](connected/README.md) starts two disposable servers and exercises the public API.

## What the checks exercise

- **Inline** compares the complete JSON for the six inline fields and seven coded examples against independent expected documents. [operands.json](operands.json) pairs each input with its expected legacy array and entry. The matrix covers single classes, fragments, display labels, links, a whole ontology, an external value set, two systems sharing an acronym, conflicting releases for separate operands, finite branch depths and a mixed field. The ordinary branch fixture covers unlimited depth. Each writer also renders the six inline controls as both full and compact YAML for comparison with the checked-in fixtures. The Java validator also checks these thirteen documents and two more with scoped exclusions.
- **Old reader** sends all seven bound fields as full, compact and minimal YAML and as full JSON to pre-feature readers. Each must fail at read time without executable output. Minimal inputs use the existing full-document API. That API can refuse a missing model version before inspecting the binding. This check characterizes the old paths only. Use the new reader suites for authoring and resolution.
- **Exclusions** adds the per-source lists in [exclusions.json](exclusions.json) to the ordinary ontology and external value-set examples. Both writers feed both readers, giving eight JSON → YAML → JSON conversions. Each must preserve source scope and every effective rule. This deliberately strict check fails on data loss. A precise refusal can protect a user during rollout but does not pass a lossless round trip.
- **Offline** resolves the seven field references by exact ID and scalar version using the published bodies from the manifest. [dependencies.json](dependencies.json) supplies the positive and negative dependency snapshots for the later [draft expression](../composition/draft.fragment.json). Each entry projects the trusted identity, lifecycle and rule body needed by the evaluator. The enclosing file is a test harness input. It adds no new wire keys. A reader can build this index from verified snapshots and replay both branch pins without fetching a definition. Symbols in the branch are synthetic. The checker maps E to the explicit control and the other letters to synthetic IRIs. Missing withdrawals or a different version block evaluation. These checks prove fixture consistency only.

## Run locally

Run from the corpus repository. Use a Java 17 artifact-library JAR with dependencies, the matching validator classes, a TypeScript CommonJS build with both `index.js` and `schema.js`, and the existing conversion bridges. Supply absolute paths when the libraries are in isolated checkouts. Adjust `jar` to the version built locally. Put the candidate validator classes first on the classpath because the combined JAR can carry an earlier validator.

```bash
coverage=contracts/value-constraints/coverage
jar="$CEDAR_HOME/cedar-artifact-library/target/cedar-artifact-library-3.0.10-SNAPSHOT-jar-with-dependencies.jar"
entry="$CEDAR_HOME/cedar-model-typescript-library/dist/index.js"
bridges="$CEDAR_HOME/cedar-development/ops/artifacts/bridges"
node "$coverage/../check.cjs"
node "$coverage/offline.cjs"
validator="$CEDAR_HOME/cedar-model-validation-library/target/classes"
java -cp "$jar" "$coverage/CheckJavaModels.java" "$coverage/.."
java -cp "$validator:$jar" "$coverage/CheckValidation.java" "$coverage/.."
node "$coverage/check-typescript.cjs" "$(dirname "$entry")"
node "$coverage/controls.cjs" inline "$jar" "$entry" "$bridges"
node "$coverage/controls.cjs" exclusions "$jar" "$entry" "$bridges"
```

The candidate checks cover standalone constraints, inline fields, exact bindings, negative examples and projection into effective field rules. The model programs read the supplied JSON and YAML. The Java validation program checks the JSON inputs. Keep the old-reader check separate. Supply the pre-feature libraries as `old_jar` and `old_entry` in the same shell.

```bash
node "$coverage/controls.cjs" old-reader "$old_jar" "$old_entry" "$bridges"
```

## Pre-feature baseline on 15 December 2026

Before the temporal extension, both installed converters matched all ten inline JSON documents and six parsed YAML forms. The validator accepted all twelve inputs. Both readers refused the sixteen bound inputs each, including the four JSON documents. All eight exclusion conversions lost their per-source list. The exclusions check requires all eight combinations to preserve the list. These checks used local development binaries. Repeat the compatibility checks on the previous release binaries before rollout.

| Input | SHA-256 |
|---|---|
| Java dependency JAR | `3b3b9b40621efeb3745c6bca576005cf2896f09cd6b3916d08a688201e38ad53` |
| TypeScript entry | `7a7a2cce0daf26a66cad74e3675962a2c060280499bff9ffcff6b19d887aa34d` |
| Java bridge | `f7f192fe827515dc6bd0bea7db9baf5ba964c734f1d6d3935f293f746608f171` |
| TypeScript bridge | `fe3792090efaae5ef6d0f7849609dce7e87e99762bc9a1b4a55e888a41ff16ac` |

## Terminology versions in standalone definitions

[Source versions](source-versions.json) exercises a single change to the branch in the full definition. The model readers consume both parsed JSON and parsed YAML. Both validators check the JSON form. An omitted source version and the exact string `latest` round-trip without a pin. A version object retains its identifier and supplied metadata. Malformed values must never silently switch to the active release. The definition's own version and the exact revision referenced by a field remain unchanged.
