// Compare a compiled CommonJS build with the shared bodies, independently of the Java model.
'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const dist = path.resolve(process.argv[2]);
const lib = require(path.join(dist, 'index.js'));
const { SchemaArtifactValidator } = require(path.join(dist, 'schema.js'));
const root = path.resolve(process.argv[3] || path.join(__dirname, '..'));
const read = file => fs.readFileSync(path.join(root, file), 'utf8');
const json = file => JSON.parse(read(file));
const yaml = file => lib.YamlSourcePolicy.parse(read(file));
const manifest = json('manifest.json');
const jr = lib.CedarReaders.json().getStrict();
const yr = lib.CedarReaders.yaml().getStrict();
const cr = lib.CedarReaders.yaml().getStrictForCompact();
const jw = lib.CedarWriters.json().getStrict();
const yw = lib.CedarWriters.yaml().getStrict();
let checks = 0;
function same(label, actual, expected) {
  try {
    assert.deepStrictEqual(JSON.parse(JSON.stringify(actual)), JSON.parse(JSON.stringify(expected)));
    checks++;
  } catch (e) {
    e.message = label + '\n' + e.message;
    throw e;
  }
}
function valid(label, doc, kind) {
  const report = SchemaArtifactValidator.structure(doc, kind);
  same(label + ' structure', report.canSave ? [] : report.findings, []);
}
const definitions = manifest.definitions.map(({stem}) => {
  const body = json(stem + '.json');
  valid(stem, body, 'value-constraint');
  const model = yr.getValueConstraintReader().readFromString(read(stem + '.yaml')).valueConstraint;
  const stored = jr.getValueConstraintReader().readFromObject(body).valueConstraint;
  same(stem + ' JSON', JSON.parse(jw.getValueConstraintWriter().getAsJsonString(model)), body);
  const writer = yw.getValueConstraintWriter();
  same(stem + ' YAML', writer.getYamlAsJsonNode(stored), yaml(stem + '.yaml'));
  const minimal = yaml(stem + '.minimal.yaml');
  same(stem + ' compact', writer.getYamlAsJsonNode(stored, true), yaml(stem + '.compact.yaml'));
  same(stem + ' minimal', writer.getMinimalYamlAsJsonNode(stored), minimal);
  for (const form of ['compact','minimal']) {
    const short = cr.getValueConstraintReader().readFromString(read(stem + '.' + form + '.yaml')).valueConstraint;
    same(stem + ' read ' + form, writer.getMinimalYamlAsJsonNode(short), minimal);
  }
  return model;
});
const resolver = lib.ValueConstraintResolver.registryFrom(definitions);
const resolve = field => lib.ValueConstraintResolver.resolveField(field, resolver);
const fieldJson = field => JSON.parse(jw.getFieldWriterForField(field).getAsJsonString(field));
for (const stem of new Set(manifest.fields.flatMap(f => [f.stem, f.control]))) {
  const body = json(stem + '.json');
  if (stem.endsWith('/branch')) Object.assign(body.properties, json('coverage/operands.json').provenanceProperties);
  valid(stem, body, 'field');
  const field = resolve(yr.getTemplateFieldReader().readFromString(read(stem + '.yaml')).field);
  // Inline YAML places precision on the rules. JSON with the same settings on the UI still reads verbatim.
  const fromYaml = structuredClone(body);
  if (stem.startsWith('inline/') && body._ui.inputType === 'temporal') {
    for (const key of ['temporalGranularity', 'timezoneEnabled']) {
      if (key in fromYaml._ui) {
        fromYaml._valueConstraints[key] = fromYaml._ui[key];
        delete fromYaml._ui[key];
      }
    }
  }
  same(stem + ' JSON', fieldJson(field), fromYaml);
  const stored = jr.getTemplateFieldReader().readFromObject(body).field;
  same(stem + ' stored', fieldJson(resolve(stored)), body);
  const writer = yw.getFieldWriterForField(stored);
  same(stem + ' YAML', lib.YamlSourcePolicy.parse(writer.getAsYamlString(stored)), yaml(stem + '.yaml'));
  same(stem + ' compact', lib.YamlSourcePolicy.parse(writer.getAsYamlString(stored, true)), yaml(stem + '.compact.yaml'));
  for (const form of ['compact','minimal']) {
    const short = resolve(cr.getTemplateFieldReader().readFromString(read(stem + '.' + form + '.yaml')).field);
    same(stem + ' ' + form + ' rules', fieldJson(short)._valueConstraints, fromYaml._valueConstraints);
  }
}
// Probe the direct projection of each independently authored pair. No candidate writer supplies the expected snapshot.
const matrix = json('coverage/operands.json');
function projection(name, keys, exclusions) {
  const body = json('definitions/branch.json');
  const field = json('bound/branch.json');
  field._valueConstraints.branches = [];
  body._valueConstraints.values = keys.map(key => {
    const {group, value, entry} = structuredClone(matrix.operands[key]);
    if (exclusions && exclusions.group === group) {
      entry.exclusions = value.exclusions = exclusions.excluded;
    }
    field._valueConstraints[group].push(entry);
    return value;
  });
  if (exclusions) {
    // Source-scoped exclusions are forbidden on standalone rules.
    assert.throws(() => jr.getValueConstraintReader().readFromObject(structuredClone(body)));
    assert.equal(SchemaArtifactValidator.structure(body, 'value-constraint').canSave, false);
    return;
  }
  valid(name, body, 'value-constraint');
  valid(name, field, 'field');
  const def = jr.getValueConstraintReader().readFromObject(structuredClone(body)).valueConstraint;
  const registry = lib.ValueConstraintResolver.registryFrom([def]);
  const model = yr.getTemplateFieldReader().readFromString(read('bound/branch.yaml')).field;
  const actual = lib.ValueConstraintResolver.resolveField(model, registry);
  same(name + ' effective rules', fieldJson(actual)._valueConstraints, field._valueConstraints);
  same(name + ' standalone JSON', JSON.parse(jw.getValueConstraintWriter().getAsJsonString(def)), body);
  const text = yw.getValueConstraintWriter().getAsYamlString(def);
  const restored = yr.getValueConstraintReader().readFromString(text).valueConstraint;
  same(name + ' standalone YAML', JSON.parse(jw.getValueConstraintWriter().getAsJsonString(restored)), body);
}
for (const [name, keys] of Object.entries(matrix.controls)) projection(name, keys);
for (const test of json('coverage/exclusions.json')) projection(test.id, matrix.controls[test.base], test);

for (const test of json('coverage/source-versions.json')) {
  for (const format of ['json', 'yaml']) {
    const body = format === 'json' ? json('definitions/branch.json') : yaml('definitions/branch.yaml');
    const entry = (body._valueConstraints ?? body).values[0];
    const versionKey = format === 'json' ? 'version' : 'sourceVersion';
    if (Object.hasOwn(test, 'version')) entry[versionKey] = test.version;
    else delete entry[versionKey];
    const label = test.name + ' ' + format;
    if (format === 'json') {
      same(label + ' structure', SchemaArtifactValidator.structure(body, 'value-constraint').canSave, test.valid);
    }
    const reader = (format === 'json' ? jr : yr).getValueConstraintReader();
    const parse = () => reader.readFromObject(body).valueConstraint;
    if (!test.valid) {
      assert.throws(parse, Error, label);
      checks++;
      continue;
    }
    const rendered = JSON.parse(jw.getValueConstraintWriter().getAsJsonString(parse()));
    const stored = rendered._valueConstraints.values[0];
    if (test.version?.id) same(label, stored.version, test.version);
    else same(label, Object.hasOwn(stored, 'version'), false);
  }
}

for (const {id, input, change, stage} of json('negative.json')) {
  const isYaml = input.endsWith('.yaml');
  const body = isYaml ? yaml(input) : json(input);
  const changed = structuredClone(body);
  const segments = change.path.slice(1).split('/');
  const key = segments.pop();
  const parent = segments.reduce((obj, k) => obj[k], changed);
  if (change.op === 'remove') {
    assert.ok(Object.hasOwn(parent, key));
    delete parent[key];
  } else {
    assert.equal(change.op, 'add');
    parent[key] = change.value;
  }
  if (isYaml) {
    const readField = () => yr.getTemplateFieldReader().readFromString(JSON.stringify(changed)).field;
    if (stage === 'resolve') {
      const field = readField();
      assert.throws(() => resolve(field), Error, id);
    } else assert.throws(readField, Error, id);
  } else if (stage === 'update') {
    const old = jr.getTemplateFieldReader().readFromObject(body).field;
    // Simulate an old writer that also downgraded the version.
    changed['schema:schemaVersion'] = '1.6.0';
    const next = jr.getTemplateFieldReader().readFromObject(changed).field;
    assert.throws(() => lib.ValueConstraintResolver.assertBindingsPreserved(old, next), Error, id);
  } else if (stage === 'compare') {
    const field = jr.getTemplateFieldReader().readFromObject(changed).field;
    assert.throws(() => lib.ValueConstraintResolver.verifyFieldProjection(field, resolver), Error, id);
  } else if (id === 'bad-regex') {
    // Synchronous validation reports pending. The worker-based suite checks the subsequent rejection.
    assert.ok(SchemaArtifactValidator.validate(changed).findings.some(f => f.code === 'regexPending'), id);
  } else {
    assert.equal(SchemaArtifactValidator.validate(changed).canSave, false, id);
  }
  checks++;
}
console.log(checks + ' TypeScript model and schema checks passed');
