# Connected value constraint checks

Run this check from the contract's `coverage` directory with Java 17, Python 3 and a warm local Maven cache. The argument is a directory containing the **candidate** repositories side by side. For changes spanning repositories, use their existing checkouts under the same Mac's `$CEDAR_HOME`.

```bash
python3 connected/check.py "$CEDAR_HOME" --seed 20261220
```

The runner uses the Maven wrapper in the copied microservice libraries with offline dependency resolution and the `test` goal. It needs `cedar-model-library`, `cedar-core-library`, `cedar-config-library`, `cedar-model-validation-library`, `cedar-artifact-library`, `cedar-microservice-libraries`, `cedar-resource-server`, `cedar-terminology-server` and `cedar-artifact-server`. It creates private temporary source copies and a disposable Maven aggregator per server. It installs no artifacts and leaves the supplied sources alone.

The three Dropwizard applications run in separate JVMs. The resource server uses the normal test identities, embedded Neo4j and the test index service. The artifact server uses embedded MongoDB. The resource server reaches the artifact server over HTTP on an operating-system-assigned loopback port. Only the test JVMs enable `cedar.config.valueConstraints.definitionWrites` and `cedar.config.valueConstraints.bindingWrites`. A loopback terminology stub serves the current and historical Cell Ontology releases and simulates an outage. The stub forwards expansion and verification to the real terminology application with a disposable 11-concept SQLite catalog. The runner exits unsuccessfully if any application test fails or is skipped.

The default seed is `20261220`. Use `--seed` with another signed 64-bit integer for a new set of five finite domains. The seed controls membership, label collisions, publication versions and page sizes. Term identities and the expected verdicts come from the generated inputs. The optional caDSR test runs separately with the two services it needs.

## What the exchanges establish

- After access is revoked, adding another use to a repeated element is refused with 403 and `dependency-unavailable` in both JSON and YAML. The original document and ETag must remain unchanged.
- Generated cases publish a revision, refuse a wrong version, bind the correct revision and compare the snapshot, every page of the expansion, and included and excluded term verdicts. A failed binding must leave no reverse use. Deletion stays blocked until the field is gone.

- A minimal YAML draft gets its own identity and version. JSON, full and compact YAML, file downloads and a subsequent YAML edit exercise the real serialization paths.
- The owner and a second user take different paths through the same routes. Private reads, wrong-kind selectors, grants, viewer rights, stale permission revisions and revocation are checked. An old cache tag gives no access after revocation.
- The server rejects stale writes, publication by ordinary replacement and deletion without a current tag. Reads confirm the saved state.
- The public validation and conversion routes handle a standalone definition and a bound field. Revoking access blocks a new validation, conversion or copy that depends on the hidden revision.
- The owner previews deletion of a folder containing a published definition and its bound field. A new outside field invalidates confirmation. Its identity stays private, and the inside field survives. Removing the outside binding lets the owner confirm a fresh inventory and delete the tree.
- A copy starts its own series as a `0.0.1` draft. The check covers server-generated and caller-specified identities. Copying a bound field preserves the exact revision and effective rules while the caller has access.
- The owner publishes a definition, creates a successor and publishes it. The consuming field keeps its earlier revision and rules.
- The second user binds a readable revision, loses source access, then edits the consuming field in JSON and YAML. New uses, altered rule snapshots, silent detachment, mismatched versions and inaccessible references must fail.
- Two differently named fields reuse one explicit coded list. Two codes share a label and retain their separate IRIs. The test counts terminology requests from creation through publication, binding and deletion and requires zero. Deletion returns 409 while either field survives and succeeds after both are removed. A refusal discloses no referring field name or identifier.
- A failed terminology lookup leaves both the draft and ETag intact. Retrying pins a floating branch or verifies a historical pin.
- A repeated element exercises two text fields bound to the same revision, a repeated decimal field, a controlled-term branch and an inline field. The test checks the stored rules and refuses a tampered nested update.

The explicit list is a synthetic prerequisite for direct imports. The check does not run the caDSR importer or test answer entry.

This check uses synthetic fixtures. It does not test a running deployment, Keycloak, live search indexing, a release upgrade, browser interactions or cross-language snapshot agreement.

### Optional direct caDSR import

Pass `--cadsr /path/to/cedar-adapters/cadsr` alongside the normal sources directory. The
check stages the importer classes in the temporary test build. It uses the resource and artifact
loopback services and synthetic credentials. It never reads a real export.

Two coded fields share one definition with distinct codes for the same meaning. A
numeric and a text field each have their own definition. Two dates share a year-only
field presentation and a single published date constraint. A time and a date-time
exercise minute and second precision. Each stored temporal field must retain its
exact reference, datatype and presentation. Three more enumerations use a code with
several source meanings. They exercise a retired meaning, matching labels and concept
evidence, and distinct current meanings. The check compares every projected code IRI
and label with the stored definitions. A floating-point volume and a fractional elapsed
time verify numeric types and units on the definitions and the bound fields.
Five additional fields exercise two NCIT definitions with fallback choices,
the root-inclusive NCBITAXON branch and the HGNC branch excluding its grouping node.
An empty release lookup must leave just a draft and no dependent field. The test
then serves the three exact pins and verifies publication of that same draft.
The fixture accepts only the reviewed release lookups during this import.
Fifteen published definitions support eighteen fields. An unknown datatype, a draft CDE,
a retired domain and an unreviewed reference domain stay out of the repository.
The check repeats the import with the original
ledger and then with a fresh one. Both repeats must issue zero writes, preserve
every identifier and make no terminology requests. The last pass publishes a
new source version with a third code. Both original fields must keep their
two codes and the original reference.

## Compatibility across services

Run the candidate resource and artifact servers together. Internal requests use
`value_constraint_transition`, `resolve_bindings` and `exact_version`. Older
providers can ignore unknown selectors, so update providers before sending the
new parameters and coordinate the switch with callers. Updated providers reject
retired selectors. Listing filters still use `version` and document bindings
still use `id` and `version`.

Read the top-level `errorReasonKey` alongside `errorKey`. Clients relying on
`parameters.reason` need updating. Field locations remain in `parameters.path`.
Count producers must include `valueConstraint` before the new monitor can compare
stores. Missing counts make the comparison unavailable.

Review existing open folder contents before rollout. Definitions inherit public
visibility from their folder, including drafts. Publication and references in
public artifacts confer no access to a private definition.
