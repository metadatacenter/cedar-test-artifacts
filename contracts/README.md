# Staged CEDAR contracts

## First-class value constraints

- [Wire contract and fixture guide](value-constraints/README.md) · [manifest](value-constraints/manifest.json) · [acceptance matrix](value-constraints/cases.json)
- [Standalone text definition](value-constraints/definitions/text.yaml) · [field binding](value-constraints/bound/text.yaml) · [stored field](value-constraints/bound/text.json) · [ordinary inline field](value-constraints/inline/text.yaml)
- [Expected refusals by processing stage](value-constraints/negative.json) · [offline compatibility and exclusion checks](value-constraints/coverage/README.md)

These synthetic examples stay outside the discovered `artifacts/` corpus while the consumer libraries gain support. A passing integrity check means the fixtures agree internally. Use the real readers, writers, validator and service checks to decide when to promote them.
