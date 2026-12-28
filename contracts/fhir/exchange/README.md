# FHIR R4/R5 ValueSet Exchange Contract

Cross-language test vectors consumed by both `cedar-artifact-library` (Java) and
`cedar-model-typescript-library` (TypeScript) to guarantee symmetric FHIR R4 (`4.0.1`)
and R5 (`5.0.0`) ValueSet import, export, fidelity classification, and pin-precision
reporting.

- [`resolver-fixtures.json`](resolver-fixtures.json) — deterministic offline code-system
  and ValueSet-reference catalog (exact notation sources, derived-mapping sources with
  reused publisher versions `ICD10CM` `2026` and `LOINC` `2.81`, no-publisher-version
  `iso-21089-lifecycle`, identical-content R4/R5 `account-status`, Genomics `HP`/`SO`
  aliases, SNOMED editions, and synthetic VSAC OID references).
- [`cases.json`](cases.json) — 18 golden vectors covering exact round-trips,
  `codeMapping`-assisted round-trips, explicit pin-precision loss, R4 vs. R5 operator
  boundaries (`descendent-leaf`), guarded `is-not-a` normalization, synthetic VSAC-shaped
  ValueSets, and every refusal category.
