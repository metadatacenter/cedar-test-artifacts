# Staged CEDAR contracts

## FHIR interoperability

- [Corpus guide](fhir/README.md) · [pinned packages](fhir/packages.json) · [selected ValueSet cases](fhir/value-sets/cases.json)

## First-class value constraints

- [Wire contract and fixture guide](value-constraints/README.md) · [manifest](value-constraints/manifest.json) · [acceptance matrix](value-constraints/cases.json)
- [Standalone text definition](value-constraints/definitions/text.yaml) · [field binding](value-constraints/bound/text.yaml) · [stored field](value-constraints/bound/text.json) · [ordinary inline field](value-constraints/inline/text.yaml)
- [Expected refusals by processing stage](value-constraints/negative.json) · [offline compatibility and exclusion checks](value-constraints/coverage/README.md)

## Boolean Field

- [Wire contract and fixture guide](boolean/README.md) · [manifest](boolean/manifest.json) · [answer matrix](boolean/matrix.json) · [fixture hashes](boolean/hashes.json)
- [Published definition](boolean/definitions/binary.yaml) · [field binding](boolean/bound/frozen.yaml) · [stored field](boolean/bound/frozen.json) · [ordinary inline field](boolean/inline/frozen.yaml) · [three specimens](boolean/instances/inline.json)
- [Expected refusals by processing stage](boolean/negative.json) · [literal and YAML vectors](boolean/cases.json) · [transitions](boolean/transitions.json)

These synthetic examples stay outside the discovered `artifacts/` corpus while the consumer libraries gain support. A passing integrity check means the fixtures agree internally. Use the real readers, writers, validator and service checks to decide when to promote them.
