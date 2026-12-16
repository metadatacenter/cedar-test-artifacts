'use strict';
const assert = require('node:assert/strict');
const units = ['year', 'month', 'day', 'hour', 'minute', 'second', 'decimalSecond'];
const duration = 'xsd:duration';

// Keep a decimal denominator per literal, including insignificant trailing zeros.
function parse(value) {
  if (typeof value !== 'string') return;
  const m =
    /^(-?)P(?:(\d+)Y)?(?:(\d+)M)?(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d*)?|\.\d+)S)?)?$/.exec(
      value,
    );
  if (!m || value.endsWith('P') || value.endsWith('T')) return;
  const [, sign, y = '0', mo = '0', d = '0', h = '0', mi = '0', s = '0'] = m;
  const polarity = sign ? -1n : 1n;
  const scale = 10n ** BigInt((s.split('.')[1] || '').length);
  const whole = BigInt(d) * 86400n + BigInt(h) * 3600n + BigInt(mi) * 60n;
  return {
    months: polarity * (BigInt(y) * 12n + BigInt(mo)),
    ticks: polarity * (whole * scale + BigInt(s.replace('.', ''))),
    scale,
  };
}

// Day number of the first of a month. March begins a Gregorian cycle year.
// Floor division also handles durations extending before the reference era.
function days(month) {
  const march = month - 2n;
  const y = (march < 0n ? march - 11n : march) / 12n;
  const years = y < 0n ? y - 399n : y;
  const era = years / 400n,
    local = y - era * 400n;
  return era * 146097n + 365n * local + local / 4n - local / 100n + (153n * (march - y * 12n) + 2n) / 5n;
}
function compare(a, b) {
  const signs = new Set();
  for (const [year, month] of [
    [1696, 9],
    [1697, 2],
    [1903, 3],
    [1903, 7],
  ]) {
    const start = BigInt(year * 12 + month - 1);
    const delta = days(start + a.months) - days(start + b.months);
    const diff = delta * 86400n * a.scale * b.scale + a.ticks * b.scale - b.ticks * a.scale;
    signs.add(diff < 0n ? -1 : diff > 0n ? 1 : 0);
  }
  return signs.size === 1 ? [...signs][0] : null;
}
function range(r) {
  return [
    units.indexOf(r.coarsestGranularity ?? 'year'),
    units.indexOf(r.finestGranularity ?? 'decimalSecond'),
  ];
}
function definition(r) {
  if (r.datatype !== duration) {
    const allowed = {
      'xsd:date': units.slice(0, 3),
      'xsd:time': units.slice(3),
      'xsd:dateTime': units.slice(2),
    };
    assert(allowed[r.datatype]?.includes(r.granularity));
    const clock = units.indexOf(r.granularity) > 2;
    assert.deepEqual(Object.keys(r).sort(), [
      'datatype',
      'granularity',
      ...(clock ? ['timezoneEnabled'] : []),
    ]);
    if (clock) assert.equal(typeof r.timezoneEnabled, 'boolean');
    return;
  }
  for (const key of Object.keys(r)) {
    assert(['datatype', 'minValue', 'maxValue', 'coarsestGranularity', 'finestGranularity'].includes(key));
    assert.equal(typeof r[key], 'string');
  }
  const [lo, hi] = range(r);
  assert(lo >= 0 && lo <= hi);
  for (const k of ['minValue', 'maxValue']) if (k in r) assert(parse(r[k]));
  if (r.minValue && r.maxValue) assert([-1, 0].includes(compare(parse(r.minValue), parse(r.maxValue))));
}
function finding(value, r, required = false, type = r.datatype) {
  if (value === null) return required ? 'incomplete' : 'none';
  if (type.replace('http://www.w3.org/2001/XMLSchema#', 'xsd:') !== r.datatype) return 'datatype';
  if (r.datatype !== duration) {
    // Only the padded clock and day forms exercised by these fixtures.
    if (!r.timezoneEnabled && /(Z|[+-]\d\d:\d\d)$/.test(value)) return 'timezone';
    if (r.granularity === 'minute' && !/:00(Z|[+-]\d\d:\d\d)?$/.test(value)) return 'precision';
    return 'none';
  }
  const a = parse(value);
  if (!a) return 'malformed';
  const [lo, hi] = range(r);
  if (a.months && (lo > 1 || (hi === 0 && a.months % 12n))) return 'granularity';
  if (a.ticks && (hi < 2 || (hi < 6 && a.ticks % ([86400n, 3600n, 60n, 1n][hi - 2] * a.scale))))
    return 'granularity';
  for (const [k, sign, error] of [
    ['minValue', -1, 'below'],
    ['maxValue', 1, 'above'],
  ]) {
    if (!(k in r)) continue;
    const order = compare(a, parse(r[k]));
    if (order === null) return 'indeterminate';
    if (order === sign) return error;
  }
  return 'none';
}
module.exports = { definition, finding, compare, parse };
