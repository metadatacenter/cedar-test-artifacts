// Exercise exact pairs and the independent synthetic set vectors without a service.
'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const json = name => JSON.parse(fs.readFileSync(path.join(__dirname, '..', name), 'utf8'));
const manifest = json('manifest.json');
const index = manifest.definitions.map(d => json(d.stem + '.json'));
function resolve(ref, records) {
  const exact = records.filter(record =>
    record['@id'] === ref.id && record['pav:version'] === ref.version);
  if (exact.length !== 1 || exact[0]['bibo:status'] !== 'bibo:published') throw Error('unresolved');
  return exact[0]._valueConstraints;
}
const datatype = {text: 'xsd:string', numeric: 'xsd:decimal', branch: 'iri', date: 'xsd:date', time: 'xsd:time', 'date-time': 'xsd:dateTime'};
for (const f of manifest.fields) {
  const field = json(f.stem + '.json');
  const ref = field._valueConstraintRef;
  assert.equal(resolve(ref, index).datatype, datatype[f.source]);
  const draft = index.map(d => ({...d, 'bibo:status': 'bibo:draft'}));
  assert.throws(() => resolve(ref, draft), /unresolved/);
  assert.throws(() => resolve({...ref, version: '0.0.1'}, index), /unresolved/);
  assert.throws(() => resolve({...ref, id: field['@id']}, index), /unresolved/);
  assert.throws(() => resolve(ref, [...index, ...index]), /unresolved/);
}
const snapshot = json('coverage/dependencies.json');
const draft = json('composition/draft.fragment.json')._valueConstraints;
const {cases} = json(manifest.composition);
const controlIri = draft.values[1].termIri;
const iri = key => key === snapshot.control ? controlIri : 'https://example.org/cell#' + key;
function evaluate(pin, dependencies) {
  const release = snapshot.branches.find(r => r.version.id === pin.id);
  if (!release) throw Error('unresolved');
  const approved = resolve(draft.values[0].of[1], dependencies);
  const withdrawn = resolve(draft.exclude[0], dependencies);
  const members = new Set(approved.values.map(term => term.termIri));
  const result = new Set(release.members.map(iri).filter(id => members.has(id)));
  result.add(controlIri);
  withdrawn.values.forEach(term => result.delete(term.termIri));
  return result;
}
assert.equal(draft.values[0].type, 'intersection');
assert.equal(draft.values[0].of[0].type, 'branch');
assert.equal(draft.values[0].of[1].type, 'reference');
assert.equal(draft.exclude[0].type, 'reference');
assert.equal(snapshot.branches.length, 2);
snapshot.branches.forEach((r, i) => {
  assert.deepEqual(r.expected, cases[i].expected);
  assert.deepEqual(r.members, cases[i].branch);
  assert.deepEqual(evaluate(r.version, snapshot.dependencies), new Set(r.expected.map(iri)));
});
const [approved, withdrawn] = snapshot.dependencies;
const pin = snapshot.branches[0].version;
assert.throws(() => evaluate(pin, [approved]), /unresolved/);
assert.throws(() => evaluate(pin, [withdrawn]), /unresolved/);
assert.throws(() => evaluate(pin, [approved, {...withdrawn, 'pav:version':'1.1.1'}]), /unresolved/);
assert.throws(() => evaluate({id: 'f'.repeat(64)}, snapshot.dependencies), /unresolved/);
console.log('Exact binding pairs and both offline release vectors verified. Incomplete inputs refused.');
