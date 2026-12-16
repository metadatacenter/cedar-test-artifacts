# Connected value constraint checks

Run this check from the contract's `coverage` directory with Java 17, Python 3 and a warm local Maven cache. The argument is a directory containing the **candidate** repositories side by side. Use the assembled candidate source tree when changes span several worktrees.

```bash
python3 connected/check.py "$CEDAR_HOME"
```

The runner uses the Maven wrapper in the copied microservice libraries with offline dependency resolution and the `test` goal. It needs `cedar-model-library`, `cedar-core-library`, `cedar-config-library`, `cedar-model-validation-library`, `cedar-artifact-library`, `cedar-microservice-libraries`, `cedar-resource-server` and `cedar-artifact-server`. It creates private temporary source copies and a disposable Maven aggregator per server. It installs no artifacts and leaves the supplied sources alone.

The two Dropwizard applications run in separate JVMs. The resource server uses the normal test identities, embedded Neo4j and the test index service. The artifact server uses embedded MongoDB. The resource server reaches the artifact server over HTTP on an operating-system-assigned loopback port. Only the test JVMs enable `cedar.config.valueConstraints.definitionWrites` and `cedar.config.valueConstraints.bindingWrites`. A loopback terminology stub serves the current and historical Cell Ontology releases and simulates an outage. The runner exits unsuccessfully if either application test fails or is skipped.

## What the exchanges establish

- A minimal YAML draft gets its own identity and version. JSON, full and compact YAML, file downloads and a subsequent YAML edit exercise the real serialization paths.
- The owner and a second user take different paths through the same routes. Private reads, wrong-kind selectors, grants, viewer rights, stale permission revisions and revocation are checked. An old cache tag gives no access after revocation.
- A stale update, publication by ordinary replacement and premature deletion are rejected. A later read confirms the stored state.
- The owner publishes a definition, creates a successor and publishes it. The consuming field keeps its earlier revision and rules.
- The second user binds a readable revision, loses source access, then edits the consuming field in JSON and YAML. New uses, altered rule snapshots, silent detachment, mismatched versions and inaccessible references must fail.
- A failed terminology lookup leaves both the draft and ETag intact. Retrying pins a floating branch or verifies a historical pin.
- A repeated element exercises two text fields bound to the same revision, a repeated decimal field, a controlled-term branch and an inline field. The test checks the stored rules and refuses a tampered nested update.

This check uses synthetic fixtures. It does not test a running deployment, Keycloak, live search indexing, a release upgrade, browser interactions or cross-language snapshot agreement.
