'use strict';
// Independent Boolean rules. Written from the design checklist, not from either model library.
const assert = require('node:assert/strict');

const XSD = 'http://www.w3.org/2001/XMLSchema#';
const BOOLEAN = 'xsd:boolean';
const BOOLEAN_TYPES = [BOOLEAN, XSD + 'boolean'];

// Findings that leave a document savable. Every other finding blocks the write.
const SAVABLE = ['none', 'required'];

const own = (o, k) => Object.prototype.hasOwnProperty.call(o, k);
const isMap = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);

// A standalone Boolean definition carries its datatype and nothing else.
function definition(rules) {
  assert(isMap(rules), 'definition rules must be a mapping');
  assert.deepEqual(Object.keys(rules), ['datatype'], 'a Boolean definition takes no other rule');
  assert(BOOLEAN_TYPES.includes(rules.datatype), 'definition datatype must be xsd:boolean');
}

// The projected rule block on a stored field. Returns the default state.
function projection(vc) {
  assert(isMap(vc), 'field rules must be a mapping');
  for (const k of Object.keys(vc))
    assert(['booleanType', 'requiredValue', 'defaultValue', 'recommendedValue'].includes(k), 'unexpected rule ' + k);
  assert(BOOLEAN_TYPES.includes(vc.booleanType), 'booleanType must be xsd:boolean');
  assert.equal(typeof vc.requiredValue, 'boolean', 'requiredValue must be a Boolean');
  if (own(vc, 'recommendedValue')) assert.equal(typeof vc.recommendedValue, 'boolean');
  return defaultState(vc, 'defaultValue');
}

// Absent key means no default. Any present value must be a native Boolean.
function defaultState(map, key) {
  if (!own(map, key)) return 'absent';
  assert.equal(typeof map[key], 'boolean', 'a Boolean default must be native true or false');
  return map[key];
}

// Classify one occurrence after instance completion.
// undefined stands for an absent child. Returns a finding name.
function finding(node, required = false) {
  if (!isMap(node)) return 'structure';
  for (const k of Object.keys(node)) {
    if (k === '@language' || k === '@id') return 'datatype';
    if (k !== '@type' && k !== '@value') return 'structure';
  }
  if (!own(node, '@type') || !own(node, '@value')) return 'structure';
  if (!BOOLEAN_TYPES.includes(node['@type'])) return 'datatype';
  const v = node['@value'];
  if (v === null) return required ? 'required' : 'none';
  if (typeof v !== 'boolean') return 'malformed';
  return 'none';
}

function verdict(result) {
  const valid = result === 'none';
  const canSave = SAVABLE.includes(result);
  return { valid, canSave, serverWrite: canSave ? 'accept' : 'reject' };
}

// An answer is a fact only when the value is a native Boolean.
const answered = (node) => isMap(node) && typeof node['@value'] === 'boolean';

// Initial value of a new occurrence. A default applies only here.
function newOccurrence(state) {
  return state === 'absent' ? null : state;
}

// Neighbouring field kinds keep their own literal shapes.
function textFinding(node) {
  if (!isMap(node) || !own(node, '@value')) return 'structure';
  for (const k of Object.keys(node)) if (!['@value', '@language', 'rdfs:label'].includes(k)) return 'structure';
  const v = node['@value'];
  return v === null || typeof v === 'string' ? 'none' : 'malformed';
}
function numericFinding(node, numberType) {
  if (!isMap(node) || !own(node, '@value') || !own(node, '@type')) return 'structure';
  if (node['@type'] !== numberType) return 'datatype';
  const v = node['@value'];
  if (v === null) return 'none';
  return typeof v === 'string' && /^-?(\d+(\.\d*)?|\.\d+)$/.test(v) ? 'none' : 'malformed';
}

// Boolean facts an RDF export emits. A blank contributes nothing.
function triples(node) {
  return answered(node) ? [{ datatype: XSD + 'boolean', lexical: String(node['@value']) }] : [];
}

module.exports = {
  BOOLEAN,
  BOOLEAN_TYPES,
  SAVABLE,
  definition,
  projection,
  defaultState,
  finding,
  verdict,
  answered,
  newOccurrence,
  textFinding,
  numericFinding,
  triples,
};
