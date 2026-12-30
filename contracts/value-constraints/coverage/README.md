# Compatibility and offline resolution checks

These checks use the [value constraint fixtures](../README.md). The offline checks use synthetic inputs and require no CEDAR service. A [connected check](connected/README.md) starts two disposable servers and exercises the public API.

## What the checks exercise

- **Inline** compares six fields and six coded examples with independent JSON expectations. [operands.json](operands.json) pairs each YAML input with its standalone JSON operand and its projected field entry. The checks include terminology provenance declarations, links, release pins, same-acronym sources, branch depth limits and a mixed field. Both writers render all six fields in full and compact YAML.
- **Exclusions** uses [exclusions.json](exclusions.json) to restrict one ontology on an inline field. Each library reads the other’s output and its own. A standalone constraint uses the top-level `exclude` list and rejects per-ontology exclusions.
- **Offline** resolves seven field references by exact ID and version. [dependencies.json](dependencies.json) supplies the dependency snapshots for the [composed rule](../composition/draft.fragment.json). The check evaluates both branch pins and verifies that incomplete dependencies prevent evaluation.

## Run locally

Run from the corpus repository. Use a Java 21 artifact-library JAR with dependencies, the matching validator classes, a TypeScript CommonJS build with both `index.js` and `schema.js`, and the existing conversion bridges. Supply absolute paths when the libraries are in isolated checkouts. Adjust `jar` to the version built locally. Put the candidate validator classes first on the classpath because the combined JAR can carry an earlier validator.

```bash
coverage=contracts/value-constraints/coverage
jar="$CEDAR_HOME/cedar-artifact-library/target/cedar-artifact-library-3.0.16-SNAPSHOT-jar-with-dependencies.jar"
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

## Terminology versions in standalone definitions

[Source versions](source-versions.json) exercises a single change to the branch in the full definition. The model readers consume both parsed JSON and parsed YAML. Both validators check the JSON form. An omitted source version and the exact string `latest` round-trip without a pin. A version object retains its identifier and supplied metadata. Malformed values must never silently switch to the active release. The definition's own version and the exact revision referenced by a field remain unchanged.
