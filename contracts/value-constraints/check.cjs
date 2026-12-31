// Offline integrity checks for the staged cross-library fixtures. No code generation.
'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const roots = [path.resolve(__dirname, '../../..'), process.env.CEDAR_HOME].filter(Boolean);
const yaml = require(require.resolve('yaml', {paths: roots.map(p => path.join(p, 'cedar-model-typescript-library'))}));
const text = name => fs.readFileSync(path.join(__dirname, name), 'utf8');
const load = name => name.endsWith('.json') ? JSON.parse(text(name)) : yaml.parse(text(name), {uniqueKeys:true});
const manifest = load('manifest.json');
const {deepStrictEqual: same} = assert;
const expected = {
  text: {datatype:'xsd:string', minLength:6, maxLength:16, regex:'^SP-[A-Z0-9]+$'},
  numeric: {datatype:'xsd:decimal', unit:'%', minValue:0, maxValue:100, decimalPlaces:1},
  branch: {datatype:'iri', values:[{type:'branch',sourceAcronym:'CL',sourceName:'Cell Ontology',
    sourceSystem:'bioportal', termBaseIri:'http://purl.obolibrary.org/obo/CL_0000066',
    termBaseLabel:'epithelial cell',termMaxDepth:0,version:{id:'a'.repeat(64),
      effectiveDate:'2026-07-01', declaredVersion:'2026-07-01'}}]},
  date: {datatype:'xsd:date'},
  time: {datatype:'xsd:time'},
  'date-time': {datatype:'xsd:dateTime'}
};
const fieldSettings = {
  date: {granularity:'day'},
  time: {granularity:'minute',inputTimeFormat:'24h',timezoneEnabled:true},
  'date-time': {granularity:'second',inputTimeFormat:'24h',timezoneEnabled:true}
};
function yamlRules(rules) {
  if (!rules.values) return rules;
  function operand({type, termType, version, sourceAcronym, sourceName, sourceIri, sourceUri, sourceSystem, ...keys}) {
    if (type === 'intersection') return {type, of: keys.of.map(operand)};
    if (type === 'reference') return {type, version, ...keys};
    if (termType === 'value') return {type: 'term', ...keys, ...(sourceAcronym === 'CEDAR' ? {} : {source: sourceAcronym})};
    const vocabulary = {acronym: sourceAcronym, ...(sourceName && {name: sourceName}), ...(sourceIri && {iri: sourceIri}),
      ...(sourceUri && {serviceUri: sourceUri}), system: sourceSystem ?? 'bioportal', ...(version && {version})};
    return {type: type === 'class' ? 'term' : type, vocabulary, ...keys};
  }
  return {...rules, values: rules.values.map(operand), ...(rules.exclude && {exclude: rules.exclude.map(operand)})};
}
function profiles(stem, schema) {
  const json=load(stem+'.json'), full=load(stem+'.yaml');
  const {id,status,modelVersion,version,...minimal}=full;
  same(modelVersion,schema,stem);
  same(load(stem+'.minimal.yaml'),minimal,stem);
  same(load(stem+'.compact.yaml'),{...minimal,id},stem);
  for (const [key,want] of Object.entries({'@id':id,'schema:name':full.name,'schema:description':full.description,
      'schema:schemaVersion':schema,'pav:version':version,'bibo:status':'bibo:'+status})) same(json[key],want,stem+' '+key);
  for (const suffix of ['.yaml','.minimal.yaml','.compact.yaml'])
    assert(!/^\s*(effectiveDate|declaredVersion):\s*\d{4}-/m.test(text(stem+suffix)),stem+' unquoted date');
  const {type,name,description,...rules}=minimal;
  return {json,rules,type};
}
same(manifest.definitions.map(d=>d.key),Object.keys(expected));
same(manifest.fields.map(f=>f.key),['text','receipt','numeric','branch','date','time','date-time']);
const sources=new Map();
for (const d of manifest.definitions) {
  const {json,rules,type}=profiles(d.stem,'1.7.0');
  same(type,'value-constraint');same(json['@type'],manifest.atType);
  same(json['@id'],d.id);same(json['pav:version'],d.version);same(json['bibo:status'],'bibo:published');
  same(rules,yamlRules(expected[d.key]));same(json._valueConstraints,expected[d.key]);
  for (const key of ['_ui','properties','_definition','_valueConstraintRef']) assert(!Object.hasOwn(json,key));
  assert(!sources.has(d.key));sources.set(d.key,{id:d.id,version:d.version});
}
for (const f of manifest.fields) {
  const bound=profiles(f.stem,'1.7.0'), inline=profiles(f.control,'1.6.0');
  const {datatype,...rest}=expected[f.source];
  const settings=fieldSettings[f.source] ?? {};
  same(inline.rules, f.source==='text'?rest:{...yamlRules(expected[f.source]),...settings});
  if (fieldSettings[f.source]) {
    same(bound.type,'temporal-field');
    same(inline.json._valueConstraints.temporalType,datatype);
    same(inline.json._ui.temporalGranularity,settings.granularity);
  }
  same(bound.type,inline.type);same(bound.json._ui,inline.json._ui);
  assert(!Object.hasOwn(inline.json,'_valueConstraintRef'));
  const ref=sources.get(f.source);
  same(bound.rules,{constraint:ref,...settings,...(f.defaultValue?{default:f.defaultValue}:{})});
  same(bound.json._valueConstraintRef,ref);
  const projection={...inline.json._valueConstraints};
  if(f.defaultValue) projection.defaultValue=f.defaultValue;
  same(bound.json._valueConstraints,projection);
  same(bound.json.properties,inline.json.properties);
  same(bound.json.required,inline.json.required);
}
const {type,name,description,...expression}=load('composition/draft.minimal.yaml');
same(expression,yamlRules(load('composition/draft.fragment.json')._valueConstraints));
const {approved,control,cases}=load(manifest.composition);
for(const c of cases){
  if(c.withdrawn===null) {same(c.expected,'unresolved');continue;}
  const union=new Set([...c.branch.filter(x=>approved.includes(x)),...control]);
  same([...union].filter(x=>!c.withdrawn.includes(x)),c.expected);
}
const neg=load(manifest.negativeCases);
same(new Set(neg.map(n=>n.id)).size,neg.length);same(neg.length,35);
for(const n of neg) {
  const {op,path:pointer,value}=n.change;
  const obj=load(n.input), keys=pointer.slice(1).split('/'), last=keys.pop();
  const parent=keys.reduce((a,k)=>a[k],obj);
  assert(parent && typeof parent==='object', n.id);
  if(op==='remove') assert(Object.hasOwn(parent,last),n.id);
  else {same(op,'add');assert.notDeepStrictEqual(parent[last],value,n.id);}
  same(n.expected,'reject');
}
same(load(manifest.caseMatrix).map(c=>c.id),Array.from({length:17},(_,i)=>'VC'+String(i+1).padStart(2,'0')));
console.log('OK: 6 definitions, 6 controls, 7 bindings, 35 negative mutations, 4 set vectors, 17 acceptance cases.');
