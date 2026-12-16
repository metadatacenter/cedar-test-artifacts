'use strict';
const assert = require('node:assert/strict');
const { deepStrictEqual: same } = assert;
const fs = require('node:fs'),
  path = require('node:path');
const { definition, finding } = require('./rules.cjs');
const roots = [path.resolve(__dirname, '../../..'), process.env.CEDAR_HOME].filter(Boolean);
const yaml = require(
  require.resolve('yaml', { paths: roots.map((p) => path.join(p, 'cedar-model-typescript-library')) }),
);
function load(file) {
  const s = fs.readFileSync(path.join(__dirname, file), 'utf8');
  return file.endsWith('.json') ? JSON.parse(s) : yaml.parse(s, { uniqueKeys: true });
}
const manifest = load('manifest.json'),
  json = (stem) => load(stem + '.json');
const entries = new Map(manifest.artifacts.map((a) => [a.stem, a]));
const registry = [...entries.keys(), ...manifest.legacy].filter((k) => k.includes('definitions/')).map(json);
function resolve(ref) {
  const d = registry.find((x) => x['@id'] === ref.id && x['pav:version'] === ref.version);
  assert(d, 'missing exact revision');
  same(ref, { id: d['@id'], version: d['pav:version'] });
  same(d['bibo:status'], 'bibo:published');
  return d._valueConstraints;
}
function verdict(c, valid, canSave) {
  same([c.valid, c.canSave, c.serverWrite], [valid, canSave, canSave ? 'accept' : 'reject'], c.id || c.stem);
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
function field(j) {
  const { requiredValue, defaultValue, temporalType, durationType, temporalGranularity, ...rest } =
    j._valueConstraints;
  const { inputType, inputTimeFormat, ...ui } = j._ui;
  const ref = j._valueConstraintRef,
    source = ref && resolve(ref);
  const datatype = durationType ?? temporalType;
  assert.equal(typeof requiredValue, 'boolean');
  same(inputType, datatype === 'xsd:duration' ? 'duration' : 'temporal');
  same(durationType !== undefined, inputType === 'duration');
  same(temporalType !== undefined, inputType === 'temporal');
  assert(!('datatype' in rest || 'granularity' in rest));
  const r = { datatype, ...rest };
  if (temporalGranularity !== undefined) r.granularity = temporalGranularity;
  const legacy = source
    ? source.datatype !== 'xsd:duration' && !('granularity' in source)
    : temporalGranularity === undefined && 'temporalGranularity' in ui && !('timezoneEnabled' in rest);
  if (legacy && source) same(r, source);
  for (const [k, v] of Object.entries(ui)) {
    assert(['temporalGranularity', 'timezoneEnabled'].includes(k));
    const key = k === 'temporalGranularity' ? 'granularity' : k;
    if (key in r) same(r[key], v);
    else {
      assert(legacy || !source);
      r[key] = v;
    }
  }
  // Legacy clock settings may be absent. Keep absence when exporting.
  const absent = legacy && r.datatype !== 'xsd:date' && r.granularity !== 'day' && !('timezoneEnabled' in r);
  definition(absent ? { ...r, timezoneEnabled: false } : r);
  if (source && !legacy) same(r, source);
  if (defaultValue !== undefined) {
    assert.equal(typeof defaultValue, 'string');
    same(finding(defaultValue, r), 'none');
  }
  const y = { type: inputType + '-field', ...metadata(j) };
  if (ref) y.constraint = ref;
  else Object.assign(y, r);
  if (legacy) {
    y.granularity = r.granularity;
    delete y.timezoneEnabled;
    if ('timezoneEnabled' in r) y.inputTimeZone = r.timezoneEnabled;
  } else if (!ref && inputType === 'temporal' && !('timezoneEnabled' in r)) {
    y.temporalRules = true;
  }
  if (inputTimeFormat !== undefined) {
    assert((absent || 'timezoneEnabled' in r) && ['12h', '24h'].includes(inputTimeFormat));
    y.inputTimeFormat = inputTimeFormat;
  }
  if (defaultValue !== undefined) y.default = defaultValue;
  same(y.modelVersion, ref ? '1.7.0' : '1.6.0');
  return { y, r };
}
function tree(j, sources) {
  const type = j['@type'].endsWith('TemplateElement') ? 'element' : 'template';
  const y = { type, ...metadata(j), children: [] };
  const ctx = j.properties['@context'];
  same(
    j._ui.order,
    sources.map((s) => json(s)['schema:name']),
  );
  same(
    Object.keys(ctx.properties).filter((k) => j._ui.order.includes(k)),
    j._ui.order,
  );
  for (const stem of sources) {
    const child = json(stem),
      key = child['schema:name'],
      prop = j.properties[key];
    const config = { propertyIri: ctx.properties[key].enum[0] };
    assert(ctx.required.includes(key) && j.required.includes(key));
    if (key === 'Procedure duration') config.required = child._valueConstraints.requiredValue = true;
    if (key !== 'Treatment offset') {
      same(prop, { type: 'array', minItems: 1, maxItems: 4, items: child });
      Object.assign(config, { multiple: true, minItems: 1, maxItems: 4 });
    } else same(prop, child);
    y.children.push({ key, ...load(stem + '.yaml'), configuration: config });
  }
  same(y.modelVersion, sources.some((s) => json(s)['schema:schemaVersion'] === '1.7.0') ? '1.7.0' : '1.6.0');
  return y;
}
function answers(j, t, compact) {
  const children = {};
  for (const key of t._ui.order) {
    same(j['@context'][key], t.properties['@context'].properties[key].enum[0]);
    const prop = t.properties[key],
      schema = prop.items || prop;
    function project(a) {
      if (schema._ui.order)
        return { ...(compact ? {} : { id: a['@id'] }), children: answers(a, schema, compact) };
      const { r } = field(schema);
      same(a, { '@type': r.datatype, '@value': a['@value'] });
      same(finding(a['@value'], r, schema._valueConstraints.requiredValue), 'none');
      return { datatype: r.datatype, value: a['@value'] };
    }
    if (prop.items) {
      assert(j[key].length >= prop.minItems && j[key].length <= prop.maxItems);
      children[key] = j[key].map(project);
    } else children[key] = project(j[key]);
  }
  return children;
}
function simplify(y, compact, root = true) {
  const { version, status, modelVersion, id, children, configuration, ...out } = y;
  if (compact && root) out.id = id;
  if (children) out.children = children.map((c) => simplify(c, compact, false));
  if (configuration) {
    const { propertyIri, ...flags } = configuration;
    if (!compact || Object.keys(flags).length) out.configuration = compact ? flags : configuration;
  }
  return out;
}
function checkProvenance(j, full, compact) {
  same(j['pav:createdOn'], '2026-12-16T00:00:00Z');
  same(full.createdOn, j['pav:createdOn'], 'full instance requires matching createdOn');
  assert(!Object.hasOwn(compact, 'createdOn'), 'compact instance must omit createdOn');
}
function checkArtifact({ stem, source }) {
  const j = json(stem),
    y = load(stem + '.yaml'),
    compact = load(stem + '.compact.yaml');
  if (stem.startsWith('instances/')) {
    const t = json(source);
    same(j['schema:isBasedOn'], t['@id']);
    checkProvenance(j, y, compact);
    const { createdOn, ...withoutProvenance } = y;
    assert.throws(() => checkProvenance(j, withoutProvenance, compact), /requires matching createdOn/);
    assert.throws(() => checkProvenance(j, y, { ...compact, createdOn }), /must omit createdOn/);
    const { id, name, description } = {
      id: j['@id'],
      name: j['schema:name'],
      description: j['schema:description'],
    };
    for (const small of [true, false])
      same(
        small ? compact : y,
        {
          type: 'instance',
          id,
          name,
          description,
          ...(small ? {} : { createdOn }),
          isBasedOn: t['@id'],
          children: answers(j, t, small),
        },
        stem,
      );
    return;
  }
  if (stem.startsWith('definitions/')) {
    same(j['@type'], 'https://schema.metadatacenter.org/core/ValueConstraint');
    same(y.modelVersion, '1.7.0');
    same(y.status, 'published');
    assert(!j._ui && !j._valueConstraintRef);
    definition(j._valueConstraints);
    same(y, { type: 'value-constraint', ...metadata(j), ...j._valueConstraints }, stem);
  } else if (stem.startsWith('trees/')) same(tree(j, source), y, stem);
  else {
    same(j['@type'], 'https://schema.metadatacenter.org/core/TemplateField');
    same(field(j).y, y, stem);
    if (source) same(resolve(y.constraint), json(source)._valueConstraints);
  }
  same(load(stem + '.minimal.yaml'), simplify(y, false), stem);
  same(compact, simplify(y, true), stem);
}
function patch(doc, { op, path, value }) {
  const keys = path.slice(1).split('/'),
    key = keys.pop();
  const obj = keys.reduce((o, k) => o[k], doc);
  if (op === 'remove') {
    assert(Object.hasOwn(obj, key));
    delete obj[key];
  } else {
    same(op, 'add');
    obj[key] = value;
  }
}
function checkMutation(c) {
  const doc = load(c.input);
  patch(doc, c.change);
  if (c.stage === 'resolve') same(yaml.parse(yaml.stringify(doc)), doc);
  if (c.stage === 'preserve') {
    const expected = load(c.input.replace('.json', '.yaml'));
    delete expected.inputTimeZone;
    same(field(doc).y, expected);
    verdict(c, true, true);
    return;
  }
  function verify() {
    if (c.input.endsWith('.yaml')) {
      if (doc.constraint) {
        const rules = resolve(doc.constraint);
        for (const k of ['datatype', ...Object.keys(rules), 'inputTimeZone']) assert(!(k in doc));
      } else if ('inputTimeZone' in doc) {
        same(doc.inputTimeZone, doc.timezoneEnabled);
        delete doc.inputTimeZone;
        same(doc, load(c.input));
      }
    } else if (c.input.startsWith('definitions/')) definition(doc._valueConstraints);
    else if (c.input.startsWith('trees/')) tree(doc, entries.get(c.input.slice(0, -5)).source);
    else {
      if (c.stage === 'update') same(doc._valueConstraintRef, load(c.input)._valueConstraintRef);
      const { y } = field(doc);
      if (c.stage === 'normalize') same(y, load(c.input.replace('.json', '.yaml')));
    }
  }
  if (c.stage === 'normalize') {
    verify();
    verdict(c, true, true);
  } else {
    assert.throws(verify, c.stage === 'resolve' ? /missing exact revision/ : assert.AssertionError, c.id);
    verdict(c, false, false);
  }
}
function rebind(c) {
  const before = json(c.field),
    target = json(c.target);
  const original = field(before).r;
  const rules = resolve({ id: target['@id'], version: target['pav:version'] });
  same(original.datatype, rules.datatype);
  same(finding(c.default, original), 'none');
  const valid = finding(c.default, rules) === 'none';
  verdict(c, valid, valid);
  const { datatype, granularity, ...rest } = rules;
  const next = structuredClone(before);
  delete next._ui.temporalGranularity;
  delete next._ui.timezoneEnabled;
  next._valueConstraintRef = { id: target['@id'], version: target['pav:version'] };
  next._valueConstraints = {
    requiredValue: before._valueConstraints.requiredValue,
    defaultValue: c.default,
    ...rest,
    ...(datatype === 'xsd:duration'
      ? { durationType: datatype }
      : { temporalType: datatype, temporalGranularity: granularity }),
  };
  if (valid) {
    const result = field(next);
    same(result.r, rules);
    same(result.y.name, before['schema:name']);
    same(result.y.inputTimeFormat, before._ui.inputTimeFormat);
  } else assert.throws(() => field(next), assert.AssertionError);
  same(before, json(c.field));
}
const transitions = load(manifest.transitions);
const cases = load(manifest.cases),
  mutations = load(manifest.negativeCases);
same(entries.size, manifest.artifacts.length);
same(
  new Set([...cases, ...mutations, ...transitions].map((c) => c.id)).size,
  cases.length + mutations.length + transitions.length,
);
for (const a of manifest.artifacts) {
  verdict(a, true, true);
  checkArtifact(a);
}
for (const stem of manifest.legacy) {
  const j = json(stem);
  same(metadata(j).id, load(stem + '.yaml').id);
  if (j._ui?.inputType === 'temporal') same(field(j).y, load(stem + '.yaml'));
  if (stem.includes('/definitions/') && /\/(date|time|date-time)$/.test(stem))
    same(Object.keys(j._valueConstraints), ['datatype']);
}
let count = 0;
for (const c of cases) {
  same(c.modes, ['inline', 'bound']);
  assert(c.values.length);
  for (const mode of c.modes) {
    const j = json(mode + '/' + c.profile);
    const { r } = field(j);
    const base = mode === 'bound' ? resolve(j._valueConstraintRef) : r;
    const rules = { ...base, ...c.rules };
    definition(rules);
    if (c.previous) same(finding(c.previous, rules), 'none');
    for (const value of c.values) {
      const result = finding(value, rules, c.required, c.datatype);
      same(result, c.finding, c.id + ' ' + JSON.stringify(value));
      verdict(c, result === 'none', !['datatype', 'malformed'].includes(result));
      count++;
    }
  }
}
for (const c of mutations) checkMutation(c);
const oldTime = json('../value-constraints/bound/time');
const other = json('bound/time-legacy');
same(oldTime._valueConstraintRef, other._valueConstraintRef);
same(field(oldTime).r, { datatype: 'xsd:time', granularity: 'minute', timezoneEnabled: true });
same(field(other).r, { datatype: 'xsd:time', granularity: 'second', timezoneEnabled: false });
for (const c of transitions) rebind(c);
same(field(oldTime).y, load('../value-constraints/bound/time.yaml'));
same(field(json('bound/time-clock')).r, field(json('bound/time')).r);
for (const c of cases.filter((c) => c.profile === 'time')) {
  for (const value of c.values) same(finding(value, field(json('bound/time-clock')).r), c.finding);
}
console.log(
  'OK',
  entries.size,
  'artifacts,',
  count,
  'answers,',
  mutations.length,
  'mutations,',
  transitions.length,
  'transitions,',
  manifest.legacy.length,
  'legacy controls',
);
