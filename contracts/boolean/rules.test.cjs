'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const R = require('./rules.cjs');
const { run } = require('./check.cjs');

const node = (value, type = 'xsd:boolean') => ({ '@type': type, '@value': value });
const read = (rel) => fs.readFileSync(path.join(__dirname, rel), 'utf8');

test('the input table: native answers, blanks and refusals', () => {
  for (const required of [false, true]) {
    assert.equal(R.finding(node(true), required), 'none');
    assert.equal(R.finding(node(false), required), 'none');
    for (const s of ['true', 'false', '1', '0', '', 'yes', 'no', 'unknown'])
      assert.equal(R.finding(node(s), required), 'malformed', s);
    for (const n of [0, 1]) assert.equal(R.finding(node(n), required), 'malformed');
    assert.equal(R.finding(node(false, 'xsd:string'), required), 'datatype');
    assert.equal(R.finding({ ...node(false), '@language': 'en' }, required), 'datatype');
    for (const bad of [undefined, null, {}, { '@value': false }, { '@type': 'xsd:boolean' }])
      assert.equal(R.finding(bad, required), 'structure');
  }
  assert.equal(R.finding(node(null), false), 'none');
  assert.equal(R.finding(node(null), true), 'required');
});

test('either answer satisfies a required question', () => {
  assert.deepEqual(R.verdict(R.finding(node(false), true)), { valid: true, canSave: true, serverWrite: 'accept' });
  assert.deepEqual(R.verdict(R.finding(node(true), true)), { valid: true, canSave: true, serverWrite: 'accept' });
  assert.deepEqual(R.verdict(R.finding(node(null), true)), { valid: false, canSave: true, serverWrite: 'accept' });
  assert.deepEqual(R.verdict('malformed'), { valid: false, canSave: false, serverWrite: 'reject' });
});

test('false is an answer and a fact. Blank is neither', () => {
  assert.equal(R.answered(node(false)), true);
  assert.equal(R.answered(node(null)), false);
  assert.equal(R.answered(node('false')), false);
  assert.deepEqual(R.triples(node(false)), [{ datatype: 'http://www.w3.org/2001/XMLSchema#boolean', lexical: 'false' }]);
  assert.deepEqual(R.triples(node(null)), []);
});

test('an absent default differs from an explicit false default', () => {
  assert.equal(R.defaultState({}, 'defaultValue'), 'absent');
  assert.equal(R.defaultState({ defaultValue: false }, 'defaultValue'), false);
  assert.equal(R.newOccurrence('absent'), null);
  assert.equal(R.newOccurrence(false), false);
  for (const bad of [null, 'false', 0, '', 'No']) assert.throws(() => R.defaultState({ defaultValue: bad }, 'defaultValue'));
});

test('definitions take the datatype alone', () => {
  R.definition({ datatype: 'xsd:boolean' });
  R.definition({ datatype: 'http://www.w3.org/2001/XMLSchema#boolean' });
  for (const bad of [{}, { datatype: 'xsd:Boolean' }, { datatype: 'xsd:boolean', defaultValue: false }])
    assert.throws(() => R.definition(bad));
});

test('the fixtures pass with their hashes', () => {
  const r = run();
  assert(r.artifacts > 0 && r.mutations > 0 && r.transitions > 0);
});

test('changing false to "false" in the cohort instance fails the hash check and the semantic check', () => {
  const rel = 'instances/inline.json';
  const doc = JSON.parse(read(rel));
  assert.equal(doc.Specimen[1]['Frozen before extraction'][0]['@value'], false);
  doc.Specimen[1]['Frozen before extraction'][0]['@value'] = 'false';
  const overrides = { [rel]: JSON.stringify(doc, null, 2) + '\n' };
  assert.throws(() => run({ overrides }), /fixture hashes differ/);
  assert.throws(() => run({ overrides, hashes: false }), /findings/);
});

test('quoting false in the YAML instance fails the semantic check', () => {
  const rel = 'instances/inline.yaml';
  const s = read(rel);
  const corrupted = s.replace('          - datatype: xsd:boolean\n            value: false', '          - datatype: xsd:boolean\n            value: "false"');
  assert.notEqual(corrupted, s);
  assert.throws(() => run({ overrides: { [rel]: corrupted }, hashes: false }));
});

test('dropping or quoting an explicit false default fails', () => {
  const rel = 'inline/include-drafts.json';
  const doc = JSON.parse(read(rel));
  delete doc._valueConstraints.defaultValue;
  assert.throws(() => run({ overrides: { [rel]: JSON.stringify(doc) }, hashes: false }));
  doc._valueConstraints.defaultValue = 'false';
  assert.throws(() => run({ overrides: { [rel]: JSON.stringify(doc) }, hashes: false }));
  const yrel = 'inline/include-drafts.yaml';
  assert.throws(() => run({ overrides: { [yrel]: read(yrel).replace('default: false', 'default: "false"') }, hashes: false }));
});

test('a non-canonical Boolean spelling in a fixture fails even though YAML 1.2 reads it as true', () => {
  const rel = 'instances/bound.compact.yaml';
  const s = read(rel);
  assert.throws(() => run({ overrides: { [rel]: s.replace('value: true', 'value: True') }, hashes: false }), /non-canonical/);
});
