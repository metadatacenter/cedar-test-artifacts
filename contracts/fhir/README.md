# FHIR ValueSet test corpus

[packages.json](packages.json) pins eight public CC0 HL7 archives by URL, package name, release,
FHIR version, SHA-256 and expected counts. Include only direct `package/ValueSet-*.json`
resources. The core packages include teaching examples. Index each definition by canonical
URL and business version, retaining its source package and resource ID for retrieval.

| Package | Release | ValueSets |
| --- | --- | ---: |
| FHIR R4 Core | 4.0.1 | 1,316 |
| FHIR R5 Core | 5.0.0 | 788 |
| HL7 Terminology (THO) | 7.5.0 | 2,540 |
| FHIR Extensions Pack | 5.4.1 | 80 |
| US Core | 7.0.0 | 29 |
| International Patient Summary | 2.0.0 | 36 |
| Genomics Reporting | 3.0.0 | 19 |
| mCODE | 4.0.0 | 103 |

## Test inputs

* **Offline CI.** Pair each [synthetic R5 resource](value-sets/synthetic/) with its
  [expected structural description](value-sets/expected/) by filename. The two versions
  share a canonical URL. One enumerates codes and carries an expansion. The other references
  the first version, combines filters and excludes descendants.
* **Published packages.** [cases.json](value-sets/cases.json) selects 12 package resources.
  Each `expect` checks specific properties of the source. The `goal` describes what a CEDAR
  interoperability test should eventually demonstrate. Passing these checks establishes the
  inputs, leaving conversion fidelity and expansion equivalence to separate tests.

`listed_codes` counts explicit entries in include groups before deduplication or exclusions.
`operators`, `system_versions` and `references` cover includes followed by excludes, in source
order. `fields` lists populated metadata and expansion fields tracked by the inventory.
An embedded expansion may be partial. Never use a missing expansion as evidence of an empty set.

Run the [corpus tool](https://github.com/metadatacenter/cedar-development/blob/develop/ops/TERMINOLOGY-RUNBOOK.md#fhir-valueset-corpus)
from the CEDAR workspace. Keep downloaded packages, real resource bodies, generated indexes
and external expansions outside Git. Keep the test fixtures here separate from the automatic
CEDAR reader corpus under `artifacts/`.

## Bidirectional exchange contract

- [Exchange contract guide](exchange/README.md) · [resolver fixtures](exchange/resolver-fixtures.json) · [golden exchange cases](exchange/cases.json)
