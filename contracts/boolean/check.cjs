'use strict';
// Independent integrity check for the Boolean field contract.
// It uses only Node, the yaml parser and rules.cjs. It never loads either CEDAR model library.
const assert = require('node:assert/strict');
const { isDeepStrictEqual: equal } = require('node:util');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const R = require('./rules.cjs');

const roots = [path.resolve(__dirname, '../../..'), process.env.CEDAR_HOME].filter(Boolean);
const yaml = require(
  require.resolve('yaml', { paths: roots.map((p) => path.join(p, 'cedar-model-typescript-library')) }),
);

const CORE = 'https://schema.metadatacenter.org/core/';
const PROP = 'https://schema.metadatacenter.org/properties/50000000-0000-4000-8000-000000000';
const XSD_BOOLEAN = 'http://www.w3.org/2001/XMLSchema#boolean';
const BOOLEAN_PROPERTIES = {
  '@type': { type: 'string', format: 'uri' },
  '@value': { type: ['boolean', 'null'] },
};
const STRING_PROPERTIES = {
  '@type': { type: 'string', format: 'uri' },
  'rdfs:label': { type: ['string', 'null'] },
  '@value': { type: ['string', 'null'] },
  '@language': { type: ['string', 'null'], minLength: 1 },
};
const isMap = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);
const compact = (t) => (t === XSD_BOOLEAN ? R.BOOLEAN : t);

// A failure tagged with the processing stage that must refuse the input.
class Finding extends Error {
  constructor(stage, message) {
    super(stage + ': ' + message);
    this.stage = stage;
  }
}
function need(stage, condition, message) {
  if (!condition) throw new Finding(stage, message);
}
function under(stage, fn) {
  try {
    return fn();
  } catch (e) {
    if (e instanceof Finding) throw e;
    throw new Finding(stage, e.message);
  }
}
function verdict(c, valid, canSave) {
  assert.deepEqual(
    [c.valid, c.canSave, c.serverWrite],
    [valid, canSave, canSave ? 'accept' : 'reject'],
    'verdict of ' + (c.id || c.stem),
  );
}
const zip = (columns, row) => Object.fromEntries(columns.map((k, i) => [k, row[i]]));

// Fixture files covered by hashes.json: every JSON and YAML document except the hash list.
function fixtureFiles(dir = __dirname, prefix = '') {
  const out = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const rel = prefix + entry.name;
    if (entry.isDirectory()) out.push(...fixtureFiles(path.join(dir, entry.name), rel + '/'));
    else if (/\.(json|yaml)$/.test(entry.name) && rel !== 'hashes.json') out.push(rel);
  }
  return out.sort();
}

function run({ overrides = {}, hashes = true } = {}) {
  const text = (rel) =>
    Object.hasOwn(overrides, rel) ? overrides[rel] : fs.readFileSync(path.join(__dirname, rel), 'utf8');
  const load = (rel) => {
    const s = text(rel);
    return rel.endsWith('.json') ? JSON.parse(s) : yaml.parse(s, { uniqueKeys: true });
  };
  const json = (stem) => load(stem + '.json');
  const digest = () =>
    Object.fromEntries(
      fixtureFiles().map((rel) => [rel, crypto.createHash('sha256').update(text(rel), 'utf8').digest('hex')]),
    );

  const manifest = load('manifest.json');
  if (hashes) {
    let recorded;
    try {
      recorded = load(manifest.hashes);
    } catch (e) {
      throw new Error('hashes.json is missing or unreadable. Review the fixtures, then run with --print-hashes');
    }
    assert.equal(recorded.algorithm, 'sha256');
    assert.deepEqual(digest(), recorded.files, 'fixture hashes differ from hashes.json');
  }

  const entries = new Map(manifest.artifacts.map((a) => [a.stem, a]));
  assert.equal(entries.size, manifest.artifacts.length, 'duplicate stem');
  const registry = [...entries.keys()]
    .filter((k) => k.startsWith('definitions/'))
    .concat(manifest.external)
    .map(json);

  function resolve(ref) {
    const d = registry.find((x) => x['@id'] === ref.id && x['pav:version'] === ref.version);
    need('resolve', d, 'missing exact revision');
    need('resolve', d['bibo:status'] === 'bibo:published', 'missing exact revision: target is not published');
    return d;
  }
  function pin(stage, ref) {
    need(
      stage,
      isMap(ref) && equal(Object.keys(ref).sort(), ['id', 'version']) && typeof ref.id === 'string' && typeof ref.version === 'string',
      'a reference is exactly {id, version} with string values',
    );
  }
  function booleanSource(d) {
    need('compare', equal(d._valueConstraints, { datatype: R.BOOLEAN }), 'source is not a Boolean definition');
  }
  function metadata(j) {
    return {
      name: j['schema:name'],
      description: j['schema:description'],
      id: j['@id'],
      modelVersion: j['schema:schemaVersion'],
      version: j['pav:version'],
      status: j['bibo:status'].slice(5),
    };
  }

  // Standalone definitions
  function definitionJson(j) {
    need('schema', j['@type'] === CORE + 'ValueConstraint', 'definition type');
    need('schema', !('_ui' in j) && !('_valueConstraintRef' in j), 'a definition carries no field data');
    need('schema', j['schema:schemaVersion'] === '1.7.0', 'definitions use model 1.7.0');
    under('schema', () => R.definition(j._valueConstraints));
    return { type: 'value-constraint', ...metadata(j), datatype: compact(j._valueConstraints.datatype) };
  }
  function definitionYaml(y) {
    const { type, name, description, datatype, id, modelVersion, version, status, ...rest } = y;
    need('schema', type === 'value-constraint', 'YAML type');
    need('schema', Object.keys(rest).length === 0, 'unexpected keys ' + Object.keys(rest));
    need('schema', R.BOOLEAN_TYPES.includes(datatype), 'datatype must be xsd:boolean');
    if (modelVersion !== undefined) need('schema', modelVersion === '1.7.0', 'model version');
  }

  // Boolean fields: stored JSON to expected full YAML
  function fieldJson(j) {
    need('schema', j['@type'] === CORE + 'TemplateField', 'field type');
    need('schema', equal(j._ui, { inputType: 'boolean' }), 'Boolean fields use _ui.inputType boolean and nothing else');
    const vc = j._valueConstraints;
    const state = under('schema', () => R.projection(vc));
    need('schema', equal(j.properties, BOOLEAN_PROPERTIES), 'instance schema is @type plus a nullable Boolean @value');
    need('schema', equal(j.required, ['@value', '@type']), 'both structural keys are required');
    need('schema', j.additionalProperties === false, 'closed instance schema');
    const ref = j._valueConstraintRef;
    need('schema', j['schema:schemaVersion'] === (ref === undefined ? '1.6.0' : '1.7.0'), 'model version');
    if (ref !== undefined) {
      pin('schema', ref);
      booleanSource(resolve(ref));
    }
    const y = { type: 'boolean-field', ...metadata(j) };
    if (ref !== undefined) y.constraint = { id: ref.id, version: ref.version };
    else y.datatype = R.BOOLEAN;
    if (state !== 'absent') y.default = state;
    return { y, state, required: vc.requiredValue };
  }
  function fieldYaml(y) {
    const { type, name, description, datatype, constraint, default: def, id, modelVersion, version, status, ...rest } =
      y;
    need('schema', type === 'boolean-field', 'YAML type');
    need('schema', Object.keys(rest).length === 0, 'unexpected keys ' + Object.keys(rest));
    need('schema', (constraint === undefined) !== (datatype === undefined), 'exactly one of datatype or constraint');
    if (datatype !== undefined) need('schema', R.BOOLEAN_TYPES.includes(datatype), 'datatype must be xsd:boolean');
    if (Object.hasOwn(y, 'default')) need('schema', typeof def === 'boolean', 'a default is native true or false');
    if (constraint !== undefined) {
      pin('schema', constraint);
      booleanSource(resolve(constraint));
    }
    if (modelVersion !== undefined)
      need('schema', modelVersion === (constraint ? '1.7.0' : '1.6.0'), 'model version');
  }
  // Neighbouring text and numeric controls
  function controlJson(j) {
    need('schema', j['schema:schemaVersion'] === '1.6.0', 'controls stay at 1.6.0');
    need('schema', equal(j.properties, STRING_PROPERTIES), 'string literal slot');
    if (j._ui.inputType === 'textfield') {
      need('schema', equal(j._valueConstraints, { requiredValue: false }), 'text rules');
      need('schema', equal(j.required, ['@value']), 'text structural keys');
      return { type: 'text-field', ...metadata(j) };
    }
    need('schema', j._ui.inputType === 'numeric', 'control kind');
    need('schema', equal(j._valueConstraints, { numberType: 'xsd:decimal', requiredValue: false }), 'numeric rules');
    need('schema', equal(j.required, ['@value', '@type']), 'numeric structural keys');
    return { type: 'numeric-field', ...metadata(j), datatype: j._valueConstraints.numberType };
  }

  function expectedYaml(stem) {
    if (stem.startsWith('trees/')) return tree(json(stem), entries.get(stem).source);
    if (stem.startsWith('controls/')) return controlJson(json(stem));
    return fieldJson(json(stem)).y;
  }

  function tree(j, sources) {
    const kind = { [CORE + 'TemplateElement']: 'element', [CORE + 'Template']: 'template' }[j['@type']];
    need('schema', kind, 'tree type');
    const keys = sources.map((s) => s.key);
    const ctx = j.properties['@context'];
    need('compare', equal(j._ui.order, keys), 'child order');
    need('compare', equal(j._ui.propertyLabels, Object.fromEntries(keys.map((k) => [k, k]))), 'labels');
    need('compare', equal(Object.keys(ctx.properties).filter((k) => keys.includes(k)), keys), 'context order');
    const y = { type: kind, ...metadata(j), children: [] };
    let bound = false;
    for (const s of sources) {
      const child = structuredClone(json(s.stem));
      if (s.required) child._valueConstraints.requiredValue = true;
      bound ||= child['schema:schemaVersion'] === '1.7.0';
      need('compare', equal(ctx.properties[s.key], { enum: [PROP + s.property] }), 'property IRI of ' + s.key);
      need('compare', ctx.required.includes(s.key) && j.required.includes(s.key), 'structural key ' + s.key);
      need('compare', j._ui.propertyDescriptions[s.key] === child['schema:description'], 'description of ' + s.key);
      const expected = s.repeat ? { type: 'array', minItems: 1, maxItems: 4, items: child } : child;
      need('compare', equal(j.properties[s.key], expected), 'embedded child differs: ' + s.key);
      const configuration = { propertyIri: PROP + s.property };
      if (s.required) configuration.required = true;
      if (s.repeat) Object.assign(configuration, { multiple: true, minItems: 1, maxItems: 4 });
      y.children.push({ key: s.key, ...expectedYaml(s.stem), configuration });
    }
    need('schema', y.modelVersion === (bound ? '1.7.0' : '1.6.0'), 'a tree follows its bound descendants');
    return y;
  }
  function simplify(y, small, root = true) {
    const { version, status, modelVersion, id, children, configuration, ...out } = y;
    if (small && root) out.id = id;
    if (children) out.children = children.map((c) => simplify(c, small, false));
    if (configuration) {
      const { propertyIri, ...flags } = configuration;
      if (!small || Object.keys(flags).length) out.configuration = small ? flags : configuration;
    }
    return out;
  }

  // Instances: project answers, collect findings, counts and the Boolean facts an export emits.
  function walk(j, t, ptr, acc, small) {
    const children = {};
    for (const key of t._ui.order) {
      const prop = t.properties[key];
      const schema = prop.items || prop;
      const here = ptr + '/' + key;
      if (!isMap(j['@context']) || j['@context'][key] !== t.properties['@context'].properties[key].enum[0])
        acc.findings.push([here, 'structure']);
      const one = (node, p) => {
        if (schema._ui.order) {
          if (!isMap(node)) {
            acc.findings.push([p, 'structure']);
            return node;
          }
          return { ...(small ? {} : { id: node['@id'] }), children: walk(node, schema, p, acc, small) };
        }
        return leaf(node, schema, p, acc);
      };
      if (!Object.hasOwn(j, key)) {
        acc.findings.push([here, 'structure']);
        continue;
      }
      const value = j[key];
      if (prop.items) {
        if (!Array.isArray(value) || value.length < prop.minItems || value.length > prop.maxItems) {
          acc.findings.push([here, 'structure']);
          continue;
        }
        children[key] = value.map((n, i) => one(n, here + '/' + i));
      } else {
        const projected = one(value, here);
        // Both writers omit a blank numeric control. Boolean null must remain explicit.
        if (prop._ui.inputType !== 'numeric' || value?.['@value'] !== null) children[key] = projected;
      }
    }
    return children;
  }
  function leaf(node, schema, p, acc) {
    const input = schema._ui.inputType;
    let f;
    let out;
    if (input === 'boolean') {
      f = R.finding(node, schema._valueConstraints.requiredValue);
      if (R.SAVABLE.includes(f)) {
        const c = (acc.counts[schema['schema:name']] ||= { true: 0, false: 0, unanswered: 0 });
        c[node['@value'] === null ? 'unanswered' : String(node['@value'])]++;
        for (const t of R.triples(node)) acc.rdf.push([p, t.lexical]);
      }
      out = isMap(node) ? { datatype: compact(node['@type']), value: node['@value'] } : node;
    } else if (input === 'textfield') {
      f = R.textFinding(node);
      out = isMap(node) ? { value: node['@value'] } : node;
    } else {
      assert.equal(input, 'numeric');
      f = R.numericFinding(node, schema._valueConstraints.numberType);
      out = isMap(node) ? { datatype: node['@type'], value: node['@value'] } : node;
    }
    if (f !== 'none') acc.findings.push([p, f]);
    return out;
  }
  function overall(findings) {
    const blocking = findings.filter(([, f]) => !R.SAVABLE.includes(f));
    return blocking.length ? blocking[0][1] : findings.length ? 'required' : 'none';
  }
  function evaluate(j, t, small) {
    const acc = { findings: [], counts: {}, rdf: [] };
    const children = walk(j, t, '', acc, small);
    return { children, ...acc, finding: overall(acc.findings) };
  }
  // Read a YAML instance back into JSON-LD nodes using the template for structure.
  function fromYaml(children, t) {
    const out = { '@context': {} };
    for (const key of t._ui.order) {
      out['@context'][key] = t.properties['@context'].properties[key].enum[0];
      const prop = t.properties[key];
      if (!isMap(children) || !Object.hasOwn(children, key)) {
        if (prop._ui?.inputType === 'numeric') {
          out[key] = { '@type': prop._valueConstraints.numberType, '@value': null };
        }
        continue;
      }
      const schema = prop.items || prop;
      const one = (c) => {
        if (!isMap(c)) return c;
        if (schema._ui.order) {
          const e = fromYaml(c.children, schema);
          if ('id' in c) e['@id'] = c.id;
          return e;
        }
        const n = {};
        for (const [k, v] of Object.entries(c)) n[{ datatype: '@type', value: '@value' }[k] || k] = v;
        return n;
      };
      out[key] = prop.items && Array.isArray(children[key]) ? children[key].map(one) : one(children[key]);
    }
    return out;
  }
  function instanceYaml(j, t, small) {
    const head = {
      type: 'instance',
      id: j['@id'],
      name: j['schema:name'],
      description: j['schema:description'],
      isBasedOn: t['@id'],
    };
    if (!small) head.createdOn = j['pav:createdOn'];
    return { ...head, children: evaluate(j, t, small).children };
  }

  function checkArtifact(a) {
    const { stem, source } = a;
    const j = json(stem);
    const full = load(stem + '.yaml');
    const small = load(stem + '.compact.yaml');
    if (stem.startsWith('instances/')) {
      const t = json(source);
      assert.equal(j['schema:isBasedOn'], t['@id']);
      assert.equal(j['pav:createdOn'], '2026-12-16T00:00:00Z');
      assert(!Object.hasOwn(small, 'createdOn'), 'compact instance omits createdOn');
      const result = evaluate(j, t, false);
      assert.deepEqual(result.findings, a.findings, stem + ' findings');
      assert.deepEqual(result.counts, a.counts, stem + ' counts');
      assert.deepEqual(result.rdf, a.rdf, stem + ' Boolean facts');
      const v = R.verdict(result.finding);
      verdict(a, v.valid, v.canSave);
      assert.deepEqual(full, instanceYaml(j, t, false), stem + ' full YAML');
      assert.deepEqual(small, instanceYaml(j, t, true), stem + ' compact YAML');
      for (const [y, s] of [
        [full, false],
        [small, true],
      ])
        assert.deepEqual(evaluate(fromYaml(y.children, t), t, s).findings, a.findings, stem + ' YAML findings');
      return;
    }
    verdict(a, true, true);
    let y;
    if (stem.startsWith('definitions/')) {
      y = definitionJson(j);
      definitionYaml(full);
      if (a.bindable === false)
        assert.throws(() => resolve({ id: j['@id'], version: j['pav:version'] }), (e) => e.stage === 'resolve');
      else resolve({ id: j['@id'], version: j['pav:version'] });
    } else if (stem.startsWith('trees/')) y = tree(j, source);
    else if (stem.startsWith('controls/')) y = controlJson(j);
    else {
      y = fieldJson(j).y;
      fieldYaml(full);
      if (source) {
        const src = json(source);
        assert.deepEqual(y.constraint, { id: src['@id'], version: src['pav:version'] }, stem + ' binds its source');
      }
    }
    assert.deepEqual(full, y, stem + ' full YAML');
    assert.deepEqual(load(stem + '.minimal.yaml'), simplify(y, false), stem + ' minimal YAML');
    assert.deepEqual(small, simplify(y, true), stem + ' compact YAML');
  }

  function patch(doc, { op, path: pointer, value }) {
    const keys = pointer.slice(1).split('/');
    const key = keys.pop();
    const obj = keys.reduce((o, k) => o[k], doc);
    assert(isMap(obj), 'patches replace object members only');
    if (op === 'remove') {
      assert(Object.hasOwn(obj, key), 'removed member must exist: ' + pointer);
      delete obj[key];
    } else {
      assert.equal(op, 'add');
      obj[key] = value;
    }
  }
  function verifyInput(c, doc) {
    const input = c.input;
    const stem = input.replace(/(\.compact)?\.(json|yaml)$/, '');
    if (stem.startsWith('instances/')) {
      const t = json(entries.get(stem).source);
      const j = input.endsWith('.json') ? doc : fromYaml(doc.children, t);
      const result = evaluate(j, t, input.endsWith('.compact.yaml'));
      if (c.stage === 'normalize') assert.deepEqual(instanceYaml(doc, t, false), load(stem + '.yaml'));
      return result.finding;
    }
    if (stem.startsWith('definitions/')) {
      if (input.endsWith('.yaml')) return definitionYaml(doc);
      const y = definitionJson(doc);
      if (c.stage === 'normalize') assert.deepEqual(y, load(stem + '.yaml'));
      return;
    }
    if (stem.startsWith('trees/')) {
      const sources = entries.get(stem).source;
      if (input.endsWith('.json')) return void tree(doc, sources);
      return need('compare', equal(doc, tree(json(stem), sources)), 'tree YAML differs from its stored tree');
    }
    if (input.endsWith('.yaml')) return fieldYaml(doc);
    const { y } = fieldJson(doc);
    const prior = json(stem);
    need('update', equal(doc._valueConstraintRef, prior._valueConstraintRef), 'reference changed without an explicit rebind');
    if (c.stage === 'normalize') assert.deepEqual(y, load(stem + '.yaml'));
  }
  function mutation(c) {
    const doc = load(c.input);
    patch(doc, c.change);
    if (c.stage === 'instance' || (c.stage === 'normalize' && c.input.startsWith('instances/'))) {
      const result = verifyInput(c, doc);
      assert.equal(result, c.finding, c.id);
      const v = R.verdict(result);
      verdict(c, v.valid, v.canSave);
      return;
    }
    if (c.stage === 'normalize') {
      verifyInput(c, doc);
      verdict(c, true, true);
      return;
    }
    assert.throws(() => verifyInput(c, doc), (e) => e instanceof Finding && e.stage === c.stage, c.id);
    verdict(c, false, false);
  }

  // Shape invariants across fixtures
  function crossChecks() {
    const binary = json('definitions/binary');
    const attestation = json('definitions/attestation');
    const draft = json('definitions/binary-draft');
    assert.deepEqual(binary._valueConstraints, attestation._valueConstraints, 'identical value spaces');
    assert.notEqual(binary['@id'], attestation['@id'], 'separate provenance is kept');
    assert.notEqual(binary['@id'], draft['@id']);
    for (const stem of ['frozen', 'include-drafts', 'consent']) {
      const a = json('inline/' + stem);
      const b = json('bound/' + stem);
      assert.deepEqual(a._valueConstraints, b._valueConstraints, stem + ' inline and bound rules agree');
    }
    const drafts = json('inline/include-drafts');
    assert.equal(drafts._valueConstraints.defaultValue, false, 'explicit false default is stored');
    assert(Object.hasOwn(load('inline/include-drafts.yaml'), 'default'), 'explicit false default is rendered');
    assert(!Object.hasOwn(json('inline/frozen')._valueConstraints, 'defaultValue'), 'absent default stays absent');
    assert(!Object.hasOwn(load('inline/frozen.yaml'), 'default'), 'absent default is not rendered');
  }
  // Every fixture YAML reads the same under YAML 1.1 and 1.2 and spells Booleans in lowercase.
  function yamlPortability() {
    let n = 0;
    for (const rel of fixtureFiles().filter((f) => f.endsWith('.yaml'))) {
      const s = text(rel);
      assert.deepEqual(yaml.parse(s, { version: '1.1' }), yaml.parse(s), rel + ' differs under YAML 1.1');
      assert(!/:\s+(True|TRUE|False|FALSE|yes|no|on|off|Yes|No|YES|NO)\s*$/m.test(s), rel + ' non-canonical Boolean');
      n++;
    }
    return n;
  }

  function matrixRows() {
    const m = load(manifest.matrix);
    const fieldFor = (mode, def, required) => {
      const f = structuredClone(json(mode + '/' + m.profiles[String(def)]));
      f._valueConstraints.requiredValue = required;
      return fieldJson(f);
    };
    const seen = new Set();
    for (const row of m.answers) {
      const r = zip(m.answerColumns, row);
      seen.add([r.mode, r.required, r.default, r.answer].join());
      const { state, required } = fieldFor(r.mode, r.default, r.required);
      assert.equal(state, r.default, r.id);
      if (r.answer !== null) assert.equal(typeof r.answer, 'boolean', r.id);
      const node = { '@type': R.BOOLEAN, '@value': r.answer };
      const f = R.finding(node, required);
      assert.equal(f, r.finding, r.id);
      assert.equal(R.answered(node), r.answered, r.id);
      assert.equal(node['@value'] === false, r.matchesFalse, r.id);
      const v = R.verdict(f);
      verdict(r, v.valid, v.canSave);
    }
    assert.equal(seen.size, 36, 'complete answer matrix');
    const scenarios = new Set();
    for (const row of m.scenarios) {
      const s = zip(m.scenarioColumns, row);
      scenarios.add([s.mode, s.required, s.default].join());
      const { state, required } = fieldFor(s.mode, s.default, s.required);
      const blank = { '@type': R.BOOLEAN, '@value': null };
      const initial = R.newOccurrence(state);
      assert.equal(initial, s.newOccurrence, s.id);
      assert.equal(R.finding({ ...blank, '@value': initial }, required), s.newOccurrenceFinding, s.id);
      // A saved blank reopens as a blank. Defaults apply to new occurrences only.
      assert.equal(blank['@value'], s.reopenSavedBlank, s.id);
      assert.equal(blank['@value'], s.afterClear, s.id);
      assert.equal(R.finding(blank, required), s.afterClearFinding, s.id);
    }
    assert.equal(scenarios.size, 12, 'complete scenario matrix');
    return m.answers.length + m.scenarios.length;
  }

  function vectors() {
    const cases = load(manifest.cases);
    const frozen = (mode, required) => {
      const f = structuredClone(json(mode + '/frozen'));
      f._valueConstraints.requiredValue = required;
      return fieldJson(f).required;
    };
    let n = 0;
    for (const g of cases.nodes) {
      for (const mode of ['inline', 'bound'])
        for (const required of g.required) {
          const req = frozen(mode, required);
          const inputs = g.absent ? [...g.nodes, undefined] : g.nodes;
          for (const node of inputs) {
            const f = R.finding(node, req);
            assert.equal(f, g.finding, g.id + ' ' + JSON.stringify(node));
            const v = R.verdict(f);
            verdict(g, v.valid, v.canSave);
            n++;
          }
        }
    }
    for (const c of cases.controls) {
      const f = R.finding(c.node, false);
      assert.equal(f, c.booleanFinding, c.id);
      assert(!R.SAVABLE.includes(f), c.id + ' must never become a Boolean answer');
      if (c.kind === 'text') assert.equal(R.textFinding(c.node), c.ownFinding, c.id);
      if (c.kind === 'numeric') assert.equal(R.numericFinding(c.node, 'xsd:decimal'), c.ownFinding, c.id);
      n++;
    }
    for (const c of cases.yaml) {
      const parsed = yaml.parse(c.source);
      if (Object.hasOwn(c, 'value')) assert.deepEqual(parsed.value, c.value, c.id + ' parsed type');
      else assert(!Object.hasOwn(parsed, 'value'), c.id);
      if (Object.hasOwn(c, 'yaml11')) assert.equal(yaml.parse(c.source, { version: '1.1' }).value, c.yaml11, c.id);
      const node = {};
      for (const [k, v] of Object.entries(parsed)) node[{ datatype: '@type', value: '@value' }[k] || k] = v;
      assert.equal(R.finding(node, false), c.finding, c.id);
      n++;
    }
    for (const b of [true, false]) {
      assert.equal(yaml.stringify({ value: b }), 'value: ' + b + '\n', 'canonical Boolean emission');
      assert.equal(yaml.parse(yaml.stringify({ value: String(b) })).value, String(b), 'quoted text survives');
    }
    return n;
  }

  function transitions() {
    const t = load(manifest.transitions);
    // Clear stores null, so look the action up by presence rather than by value.
    const ACTIONS = { 'select-yes': true, 'select-no': false, clear: null };
    const apply = (action) => {
      assert(Object.hasOwn(ACTIONS, action), 'unknown action ' + action);
      return ACTIONS[action];
    };
    const ids = new Set();
    for (const row of t.answers) {
      const r = zip(t.answerColumns, row);
      ids.add([r.required, r.from, r.action].join());
      const to = apply(r.action);
      assert.equal(to, r.to, r.id);
      assert.equal(to !== r.from, r.dirty, r.id);
      const f = R.finding({ '@type': R.BOOLEAN, '@value': to }, r.required);
      assert.equal(f, r.finding, r.id);
      assert.equal(R.SAVABLE.includes(f), r.canSave, r.id);
    }
    assert.equal(ids.size, 18, 'every transition among blank, true and false');
    for (const c of t.repeats) {
      const list = [...c.before];
      let ok = true;
      if (c.action === 'delete') {
        if (list.length > 1) list.splice(c.index, 1);
        else ok = false;
      } else if (c.action === 'append') {
        if (list.length < 4) list.push(R.newOccurrence('absent'));
        else ok = false;
      } else list[c.index] = apply(c.action);
      assert.deepEqual(list, c.after, c.id);
      verdict(c, ok, ok);
    }
    const cleared = t.repeats.find((c) => c.id === 'clear-middle').after;
    const stored = json('instances/bound').Specimen[0]['Frozen before extraction'].map((n) => n['@value']);
    assert.deepEqual(stored, cleared, 'bound instance holds the cleared middle occurrence');
    for (const c of t.defaults) {
      const j = structuredClone(json(c.field));
      const y = structuredClone(load(c.field + '.yaml'));
      if (c.to === 'absent') {
        delete j._valueConstraints.defaultValue;
        delete y.default;
      } else {
        j._valueConstraints.defaultValue = c.to;
        y.default = c.to;
      }
      let ok = true;
      try {
        fieldYaml(y);
        assert.deepEqual(fieldJson(j).y, y, c.id);
      } catch (e) {
        if (!(e instanceof Finding)) throw e;
        ok = false;
      }
      verdict(c, ok, ok);
    }
    for (const c of t.rebinds) {
      const before = json(c.field);
      const target = json(c.target);
      const next = structuredClone(before);
      next._valueConstraintRef = { id: target['@id'], version: target['pav:version'] };
      next._valueConstraints.booleanType = compact(target._valueConstraints.datatype);
      if (c.default === 'absent') delete next._valueConstraints.defaultValue;
      else next._valueConstraints.defaultValue = c.default;
      let ok = true;
      try {
        const { y } = fieldJson(next);
        assert.equal(y.name, before['schema:name'], c.id);
        assert.deepEqual(y.constraint, next._valueConstraintRef, c.id);
      } catch (e) {
        if (!(e instanceof Finding)) throw e;
        ok = false;
      }
      verdict(c, ok, ok);
      assert.deepEqual(json(c.field), before, c.id + ' leaves the stored field unchanged');
    }
    return t.answers.length + t.repeats.length + t.defaults.length + t.rebinds.length;
  }

  for (const a of manifest.artifacts) checkArtifact(a);
  crossChecks();
  const yamlFiles = yamlPortability();
  const rows = matrixRows();
  const count = vectors();
  const mutations = load(manifest.negativeCases);
  assert.equal(new Set(mutations.map((c) => c.id)).size, mutations.length, 'unique mutation ids');
  for (const c of mutations) mutation(c);
  const steps = transitions();
  return { artifacts: entries.size, yamlFiles, rows, vectors: count, mutations: mutations.length, transitions: steps };
}

// Prove on every run that the check detects corrupted types, a dropped false default and a
// non-canonical spelling. Each corruption is applied in memory to a fresh copy.
function selfTest() {
  const read = (rel) => fs.readFileSync(path.join(__dirname, rel), 'utf8');
  const cohort = JSON.parse(read('instances/inline.json'));
  assert.equal(cohort.Specimen[1]['Frozen before extraction'][0]['@value'], false);
  cohort.Specimen[1]['Frozen before extraction'][0]['@value'] = 'false';
  const quoted = { 'instances/inline.json': JSON.stringify(cohort) };
  assert.throws(() => run({ overrides: quoted }), /fixture hashes differ/, 'hash check misses "false"');
  assert.throws(() => run({ overrides: quoted, hashes: false }), /findings/, 'semantic check misses "false"');
  const y = read('instances/inline.yaml');
  const yq = y.replace('          - datatype: xsd:boolean\n            value: false', '          - datatype: xsd:boolean\n            value: "false"');
  assert.notEqual(yq, y);
  assert.throws(() => run({ overrides: { 'instances/inline.yaml': yq }, hashes: false }), assert.AssertionError);
  const drafts = JSON.parse(read('inline/include-drafts.json'));
  delete drafts._valueConstraints.defaultValue;
  assert.throws(() => run({ overrides: { 'inline/include-drafts.json': JSON.stringify(drafts) }, hashes: false }));
  const c = read('instances/bound.compact.yaml');
  assert.throws(
    () => run({ overrides: { 'instances/bound.compact.yaml': c.replace('value: true', 'value: True') }, hashes: false }),
    /non-canonical/,
  );
  return 5;
}

module.exports = { run, selfTest, fixtureFiles, Finding };

if (require.main === module) {
  if (process.argv.includes('--print-hashes')) {
    const files = Object.fromEntries(
      fixtureFiles().map((rel) => [
        rel,
        crypto.createHash('sha256').update(fs.readFileSync(path.join(__dirname, rel), 'utf8'), 'utf8').digest('hex'),
      ]),
    );
    process.stdout.write(JSON.stringify({ algorithm: 'sha256', files }, null, 2) + '\n');
  } else {
    const r = run({ hashes: !process.argv.includes('--skip-hashes') });
    const corruptions = selfTest();
    console.log(
      'OK',
      r.artifacts,
      'artifacts,',
      r.yamlFiles,
      'YAML files,',
      r.rows,
      'matrix rows,',
      r.vectors,
      'vectors,',
      r.mutations,
      'mutations,',
      r.transitions,
      'transitions,',
      corruptions,
      'corruptions detected',
    );
  }
}
