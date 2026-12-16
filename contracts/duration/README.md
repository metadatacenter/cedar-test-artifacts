# Duration and temporal field contract

These synthetic fixtures are independent targets for readers, writers and validators. They stay outside the automatic corpus. Run from the repository root with Node and the existing `yaml` package in the sibling TypeScript model checkout or under `$CEDAR_HOME`.

```sh
node contracts/value-constraints/check.cjs
node contracts/duration/check.cjs
node --test contracts/duration/rules.test.cjs
```

The checker compares parsed projections, resolves local pins, checks defaults and executes the vectors. Its temporal answer checks cover the padded examples here. It does not implement a full temporal parser, run either production model or contact a server. All server outcomes are expectations for an authorized write with dependencies available except where explicitly withheld. The tests impose no new product input limit.

## Finding inputs

[manifest.json](manifest.json) lists stable stems relative to this directory. Append `.json`, `.yaml`, `.minimal.yaml` or `.compact.yaml`. Instances have full JSON and full and compact YAML only. Minimal schema examples omit identity and lifecycle. Compact output retains root identity and nested constraint pins. Compare mappings by value, keeping sequence order and scalar types. A source is a definition for a binding, ordered child stems for a tree, or a template for an instance.

Full instance YAML pairs the root `id` with the synthetic `createdOn` value `2026-12-16T00:00:00Z`, matching JSON `pav:createdOn`. The server treats an instance ID without system properties as a read-only compact export and rejects it on write, even when nested IDs are present. Compact YAML keeps the root ID and omits provenance and nested instance IDs.

| Stems | What to verify |
| --- | --- |
| `definitions/`, `inline/`, `bound/` with `duration`, `offset`, `minutes`, `calendar`, `window` | Nonnegative hours through minutes, unrestricted offsets, whole minutes, one calendar month maximum, inclusive one to two hours |
| Same directories with `date`, `time`, `date-time`, `date-time-day` | Day, minute with optional offset, second without offset, day without a zone property |
| `bound/time-clock` and `bound/time` | Same new pin with 12h and 24h displays |
| `bound/time-legacy` and [original time](../value-constraints/bound/time.yaml) | Same datatype-only pin with different field precision and explicit false versus true |
| `trees/{inline,bound}-{element,template}`, `instances/{inline,bound}` | Two visits with independent repeated answers. Verify the second visit survives editing the first. Six weeks and 42 days both travel as P42D |

Inline fields and unbound trees stay at 1.6.0. Standalone definitions, bound fields and containing trees use 1.7.0. Detect ownership by shape. Standalone rules use datatype and temporal granularity uses granularity. Stored fields project these as durationType or temporalType and temporalGranularity. A new binding carries its exact published ID and version plus a verified JSON snapshot. Only the pin and local settings travel in bound YAML.

Inline temporal YAML uses `granularity` in both profiles. Preserve legacy UI rules and `inputTimeZone`. For precision stored in `_valueConstraints`, write `timezoneEnabled` on clocks and `temporalRules: true` on dates and day-precision timestamps. A bare `granularity` keeps the legacy UI location. Never infer timezone permission from a clock display.

The [legacy controls](../value-constraints/README.md) remain the baseline for datatype-only definitions. The sole baseline correction changes temporal-precision to hour because [date with day](definitions/date.json) is now valid. The original case ID and schema stage remain unchanged.

## Executing the vectors

- [cases.json](cases.json) groups independent answers by expected verdict. Expand every value across both modes. Start from the named field profile with its default removed. Apply rules to a fresh inline rule set or a fresh copy of the definition before binding and projecting it. Never mutate a published resource. Set requiredness from required (otherwise false). Use the profile datatype unless overridden and put the value in the literal @value slot. Null clears that slot. If previous is given, save it first. Preserve untouched lexical strings including zeros and decimal tails. Compact expanded XSD names on output.
- [negative.json](negative.json) uses one RFC 6902 change per fresh input. Schema and rules denote structural and semantic checks. Compare uses the trusted projection or checks duplicate paths. Update uses the prior document to detect loss. Resolve permits offline transport of the unchanged pin and rejects materialization without the exact revision. Normalize and preserve are positive controls. Equal copies collapse to one representation. Conflicts should identify both locations. The checker verifies outcomes, not implementation-specific diagnostic text or pipeline order.
- [transitions.json](transitions.json) sets a valid local default on the starting field then explicitly requests a new pin. Recheck the default before replacing the snapshot. On failure retain the previous field. Keep other fields and both definitions unchanged.
- Each row records valid, canSave and serverWrite independently. Invalid amounts outside the permitted range, indeterminate comparisons and incomplete required answers remain savable. Malformed populated literals, wrong types, invalid definitions and bad defaults block writes.

[rules.cjs](rules.cjs) uses signed integer months and scaled decimal seconds. It compares all four XSD reference dates without machine clocks or floating point. Calendar months never convert to a fixed day count. The endpoint tests include equivalent spellings, negative zero, zero-valued excluded components, and whole multiples of the finest available unit on each axis.
