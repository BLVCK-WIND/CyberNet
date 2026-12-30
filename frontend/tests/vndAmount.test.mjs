import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import ts from 'typescript';

const source = readFileSync(new URL('../src/utils/vndAmount.ts', import.meta.url), 'utf8');
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
});
const {
  parseVnd, parseWholeNumber, formatWholeNumber, vndFromServer, vndAmountError, minutesError,
  VND_FORMAT_MESSAGE, WHOLE_VND_MESSAGE, standardMinutesFor,
} = await import('data:text/javascript,' + encodeURIComponent(outputText));

const accepted = [
  ['10000', 10000],
  ['10.000', 10000],
  ['10,000', 10000],
  ['1.000.000', 1000000],
  ['1,000,000', 1000000],
  ['999', 999],
  ['0', 0],
  ['  30000  ', 30000],
  ['10.000đ', 10000],
  ['10.000 đ', 10000],
  ['10.000₫', 10000],
  ['10.000 VND', 10000],
  ['10.000 vnđ', 10000],
  // What vi-VN Intl prints, with its no-break space, so a copied total pastes back as itself.
  [new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' }).format(10000), 10000],
];

for (const [text, value] of accepted) {
  test(`parseVnd reads ${JSON.stringify(text)} as ${value}`, () => {
    assert.deepEqual(parseVnd(text), { kind: 'number', value });
  });
}

const rejected = [
  ['10.5', 'a decimal point, not a group of three'],
  ['1.00.0', 'groups that are not three digits'],
  ['1.000,50', 'a dot group followed by a comma fraction'],
  ['1.000,000', 'two kinds of separator'],
  ['1,000.000', 'two kinds of separator'],
  ['-10000', 'a negative number'],
  ['-10.000', 'a negative grouped number'],
  ['−10000', 'a negative number with the minus sign character'],
  ['10000.00', 'a typed fraction, even of zero'],
  ['10000.5', 'the fractional amount from the POS test of PR #10'],
  ['10000.50', 'the fractional deposit from the registration test of PR #10'],
  ['10,5', 'a comma fraction'],
  ['1,00', 'a two-digit group'],
  ['.000', 'no leading digits'],
  ['10.', 'a trailing separator'],
  ['1..000', 'a doubled separator'],
  ['10 000', 'spaces between digits'],
  ['1e4', 'exponent notation'],
  ['0x10', 'hexadecimal'],
  ['abc', 'letters'],
  ['đ', 'a currency sign with no number'],
  ['10.000đđ', 'a doubled currency sign'],
  ['9007199254740993', 'more than JavaScript can hold exactly'],
];

for (const [text, why] of rejected) {
  test(`parseVnd rejects ${JSON.stringify(text)}: ${why}`, () => {
    assert.deepEqual(parseVnd(text), { kind: 'invalid' });
  });
}

test('parseVnd tells an empty field apart from a wrong one', () => {
  assert.deepEqual(parseVnd(''), { kind: 'empty' });
  assert.deepEqual(parseVnd('   '), { kind: 'empty' });
  assert.deepEqual(parseVnd('-'), { kind: 'invalid' });
});

test('parseWholeNumber applies the same grouping rules without a currency sign', () => {
  assert.deepEqual(parseWholeNumber('15'), { kind: 'number', value: 15 });
  assert.deepEqual(parseWholeNumber('1.200'), { kind: 'number', value: 1200 });
  assert.deepEqual(parseWholeNumber('15đ'), { kind: 'invalid' });
  assert.deepEqual(parseWholeNumber('1.5'), { kind: 'invalid' });
  assert.deepEqual(parseWholeNumber(''), { kind: 'empty' });
});

test('formatWholeNumber groups thousands with dots', () => {
  assert.equal(formatWholeNumber(0), '0');
  assert.equal(formatWholeNumber(999), '999');
  assert.equal(formatWholeNumber(10000), '10.000');
  assert.equal(formatWholeNumber(1000000), '1.000.000');
  // A fraction stored before the whole-VND rule is shown as it is, not rounded away.
  assert.equal(formatWholeNumber(10000.5), '10.000,5');
});

test('server amounts take their own path and are never read as typed text', () => {
  assert.equal(vndFromServer(10000), 10000);
  assert.equal(vndFromServer('10000.00'), 10000);
  assert.equal(vndFromServer(15000.0), 15000);
  assert.equal(vndFromServer(null), null);
  assert.equal(vndFromServer(undefined), null);
  assert.equal(vndFromServer('abc'), null);
  // parseVnd would refuse "10000.00"; the server path must not depend on it.
  assert.deepEqual(parseVnd('10000.00'), { kind: 'invalid' });
  assert.equal(formatWholeNumber(vndFromServer('10000.00')), '10.000');
  assert.deepEqual(parseVnd(formatWholeNumber(vndFromServer('10000.00'))), { kind: 'number', value: 10000 });
});

test('vndAmountError gives empty, wrong, too small and fractional amounts different messages', () => {
  const empty = vndAmountError(null, { min: 1000 });
  const wrong = vndAmountError(Number.NaN, { min: 1000 });
  assert.match(empty, /Vui lòng nhập số tiền/);
  assert.equal(wrong, VND_FORMAT_MESSAGE);
  assert.notEqual(empty, wrong);
  assert.equal(vndAmountError(undefined, { min: 1000 }), empty);
  assert.match(vndAmountError(500, { min: 1000 }), /tối thiểu là 1\.000đ/);
  assert.equal(vndAmountError(1000, { min: 1000 }), null);
  assert.equal(vndAmountError(12000, { min: 1000 }), null, 'No multiple-of-5.000 rule');
  assert.equal(vndAmountError(0, { min: 0 }), null);
  assert.equal(vndAmountError(10000.5, { min: 0 }), WHOLE_VND_MESSAGE);
  assert.equal(vndAmountError(null, { min: 0, emptyMessage: 'Vui lòng nhập giá bán!' }), 'Vui lòng nhập giá bán!');
  assert.equal(vndAmountError(5000, { min: 10000, minMessage: 'Ít nhất 10.000' }), 'Ít nhất 10.000');
});

test('minutesError keeps the minute limits as messages', () => {
  assert.match(minutesError(null, 15), /Vui lòng nhập số phút/);
  assert.match(minutesError(Number.NaN, 15), /số nguyên/);
  assert.match(minutesError(10, 15), /tối thiểu là 15/);
  assert.equal(minutesError(15, 15), null);
  assert.equal(minutesError(1, 1), null);
  assert.match(minutesError(0, 1), /tối thiểu là 1\b/);
});

test('an amount buys 60 minutes per 10.000đ, rounded half up like the server', () => {
  // [amount, minutes]. The .5 ties are where (amount / 10000) * 60 falls just below the half and loses a minute.
  for (const [amount, minutes] of [
    [10000, 60], [50000, 300], [1333, 8], [1000, 6], [83, 0], [84, 1],
    [10250, 62], [42250, 254], [80750, 485], [83250, 500],
  ]) {
    assert.equal(standardMinutesFor(amount), minutes, `${amount}đ`);
  }
  // Exact integer arithmetic for every amount up to 1.000.000đ: amount * 60 / 10000 = 3 * amount / 500.
  for (let amount = 1; amount <= 1_000_000; amount++) {
    const exact = Math.floor((3 * amount + 250) / 500);
    if (standardMinutesFor(amount) !== exact) assert.fail(`${amount}đ gives ${standardMinutesFor(amount)}, not ${exact}`);
  }
});

test('the amount the POS fills in for typed minutes always buys those minutes', () => {
  for (let minutes = 1; minutes <= 60_000; minutes++) {
    const amount = Math.round((minutes / 60) * 10000);
    if (standardMinutesFor(amount) !== minutes) assert.fail(`${minutes} minutes cost ${amount}đ but would be refused`);
  }
});
