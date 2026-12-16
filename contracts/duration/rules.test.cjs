'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const { parse, compare, definition, finding } = require('./rules.cjs');
const r = { datatype: 'xsd:duration' };
const order = (a, b) => compare(parse(a), parse(b));

test('positive, negative and zero equivalents stay equal', () => {
  for (const sign of ['', '-'])
    for (let i = 0; i <= 100; i++) {
      const p = sign + 'P';
      assert.equal(order(p + i + 'Y', p + 12 * i + 'M'), 0);
      assert.equal(order(p + i + 'D', p + 'T' + 1440 * i + 'M'), 0);
      assert.equal(order(p + 'T' + i + 'M', p + 'T' + 60 * i + '.000S'), 0);
    }
  assert.equal(order('-PT0.000S', 'P0M'), 0);
  assert.equal(order('-P1Y1DT0.1S', '-P12MT86400S'), -1);
});
test('calendar order requires agreement including equality at all four dates', () => {
  for (const sign of ['', '-'])
    for (let i = 27; i <= 32; i++) {
      const result = i === 27 ? 1 : i === 32 ? -1 : null;
      const month = sign + 'P1M',
        days = sign + 'P' + i + 'D';
      assert.equal(order(month, days), sign && result ? -result : result);
    }
  assert.equal(order('P400Y', 'P146097D'), 0);
  assert.equal(order('-P4000Y', '-P1460970D'), 0);
  assert.equal(order('P1M', 'PT1M'), 1);
});
test('long decimal tails and large calendar counts remain exact', () => {
  const a = 'PT1.' + '0'.repeat(128) + '1S';
  assert.equal(order(a, 'PT1S'), 1);
  assert.equal(finding(a, { ...r, finestGranularity: 'second' }), 'granularity');
  assert.equal(order('P9007199254740993M', 'P9007199254740992M'), 1);
});
test('only permitted whole components, one global sign, no week literals', () => {
  for (const unit of ['Y', 'M', 'W', 'D', 'TH', 'TM']) {
    const prefix = unit.startsWith('T') ? 'PT' : 'P',
      suffix = unit.at(-1);
    for (const count of ['1.5', '+1', '-1', '1e3', '1,0'])
      assert.equal(parse(prefix + count + suffix), undefined);
  }
  for (const weeks of [0, 1, 6, 52]) assert.equal(order('P' + 7 * weeks + 'D', 'PT' + 168 * weeks + 'H'), 0);
});
test('all 49 endpoint pairs, both axes and zero', () => {
  const units = ['year', 'month', 'day', 'hour', 'minute', 'second', 'decimalSecond'];
  const literals = ['P1Y', 'P1M', 'P1D', 'PT1H', 'PT1M', 'PT1S', 'PT.1S'];
  for (const [i, coarsestGranularity] of units.entries())
    for (const [j, finestGranularity] of units.entries()) {
      const rules = { ...r, coarsestGranularity, finestGranularity };
      if (i > j) {
        assert.throws(() => definition(rules));
        continue;
      }
      definition(rules);
      assert.equal(finding('-P0Y0DT0S', rules), 'none');
      for (const [k, v] of literals.entries()) {
        const exact = k <= j && (k < 2 ? i < 2 : j >= 2);
        assert.equal(finding(v, rules), exact ? 'none' : 'granularity');
      }
    }
});
test('new temporal vocabulary and timezone presence', () => {
  for (const datatype of ['xsd:date', 'xsd:time', 'xsd:dateTime']) {
    for (const granularity of ['year', 'month', 'day', 'hour', 'minute', 'second', 'decimalSecond']) {
      const clock = !['year', 'month', 'day'].includes(granularity);
      const allowed =
        datatype === 'xsd:date' ? !clock : clock || (datatype === 'xsd:dateTime' && granularity === 'day');
      for (const zone of [
        {},
        { timezoneEnabled: true },
        { timezoneEnabled: false },
        { timezoneEnabled: 'false' },
      ]) {
        const rules = { datatype, granularity, ...zone };
        if (allowed && (clock ? typeof zone.timezoneEnabled === 'boolean' : !('timezoneEnabled' in zone)))
          definition(rules);
        else assert.throws(() => definition(rules));
      }
    }
  }
});
