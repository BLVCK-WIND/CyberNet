import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createContext, SourceTextModule, SyntheticModule } from 'node:vm';
import React from 'react';
import * as jsxRuntime from 'react/jsx-runtime';
import ts from 'typescript';

function transpile(path) {
  return ts.transpileModule(readFileSync(new URL(path, import.meta.url), 'utf8'), {
    compilerOptions: { jsx: ts.JsxEmit.ReactJSX, module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
  }).outputText;
}

const vndAmount = await import('data:text/javascript,' + encodeURIComponent(transpile('../src/utils/vndAmount.ts')));

// Renders like React does when a component updates its state during render: again, until it settles.
function hooks() {
  const states = [];
  let cursor = 0;
  let dirty = false;
  return {
    useState(initial) {
      const index = cursor++;
      if (!(index in states)) states[index] = typeof initial === 'function' ? initial() : initial;
      return [states[index], (value) => {
        const next = typeof value === 'function' ? value(states[index]) : value;
        if (!Object.is(next, states[index])) dirty = true;
        states[index] = next;
      }];
    },
    render(component, props) {
      for (let pass = 0; pass < 5; pass++) {
        cursor = 0;
        dirty = false;
        const tree = component(props);
        if (!dirty) return tree;
      }
      assert.fail('The component kept changing its state while rendering');
    },
  };
}

function find(root, predicate) {
  const nodes = [root];
  while (nodes.length) {
    const node = nodes.pop();
    if (Array.isArray(node)) nodes.push(...node);
    else if (React.isValidElement(node)) {
      if (predicate(node)) return node;
      nodes.push(node.props.children);
    }
  }
  return null;
}

async function field(name, initialProps) {
  const react = hooks();
  const Input = function Input() { return null; };
  const context = createContext({});
  const module = new SourceTextModule(transpile('../src/components/common/VndAmountInput.tsx'), { context });
  const mocks = {
    react: { default: React, useState: react.useState },
    'react/jsx-runtime': jsxRuntime,
    antd: { Input },
    '@/utils/vndAmount': vndAmount,
  };
  await module.link(async (dependency) => {
    assert.ok(Object.hasOwn(mocks, dependency), 'Unexpected module dependency: ' + dependency);
    const exports = Object.entries(mocks[dependency]);
    return new SyntheticModule(exports.map(([key]) => key), function () {
      for (const [key, value] of exports) this.setExport(key, value);
    }, { context });
  });
  await module.evaluate();
  const Component = module.namespace[name];
  assert.equal(typeof Component, 'function', name + ' must be exported');

  const emitted = [];
  let blurs = 0;
  // The parent echoes each emitted value back, like useState or Form.Item do.
  let props = {
    ...initialProps,
    onChange: (value) => { emitted.push(value); props = { ...props, value }; },
    onBlur: () => { blurs += 1; },
  };
  const tree = () => react.render(Component, props);
  const input = () => find(tree(), (node) => node.type === Input).props;
  return {
    emitted,
    blurs: () => blurs,
    input,
    alert: () => find(tree(), (node) => node.props.role === 'alert'),
    text: () => input().value,
    type(text) { input().onChange({ target: { value: text } }); },
    blur() { input().onBlur({}); },
    setProps(next) { props = { ...props, ...next }; },
  };
}

test('a server amount is shown as 10.000 and leaving the field untouched changes nothing', async () => {
  const price = await field('VndAmountInput', { value: vndAmount.vndFromServer('10000.00') });
  assert.equal(price.text(), '10.000');
  price.blur();
  assert.equal(price.text(), '10.000');
  assert.deepEqual(price.emitted, [], 'An untouched field must not report a new value');
});

test('typing keeps the exact text until the field is left, then shows 10.000', async () => {
  const amount = await field('VndAmountInput', { value: 50000 });
  const steps = [['1', 1], ['10', 10], ['10.', NaN], ['10.0', NaN], ['10.00', NaN], ['10.000', 10000]];
  for (const [text, value] of steps) {
    amount.type(text);
    // Changing the text under the caret is what makes it jump; it must stay exactly as typed.
    assert.equal(amount.text(), text);
    assert.ok(Object.is(amount.emitted.at(-1), value), `${text} must report ${value}`);
  }
  amount.blur();
  assert.equal(amount.text(), '10.000');
  assert.equal(amount.blurs(), 1, 'Form.Item needs the blur to validate');
});

test('plain digits are formatted only on blur', async () => {
  const amount = await field('VndAmountInput', { value: null });
  amount.type('30000');
  assert.equal(amount.text(), '30000');
  amount.blur();
  assert.equal(amount.text(), '30.000');
  assert.deepEqual(amount.emitted, [30000]);
});

test('clearing with Backspace leaves an empty field, so typing 30000 gives 30.000', async () => {
  const price = await field('VndAmountInput', { value: 20000 });
  assert.equal(price.text(), '20.000');
  price.type('');
  assert.equal(price.text(), '', 'An emptied field must not turn into 0');
  assert.equal(price.emitted.at(-1), null);
  for (const text of ['3', '30', '300', '3000', '30000']) price.type(text);
  price.blur();
  assert.equal(price.text(), '30.000');
  assert.equal(price.emitted.at(-1), 30000);
});

test('a wrong amount stays in the field after blur instead of quietly going back', async () => {
  const amount = await field('VndAmountInput', { value: 50000 });
  amount.type('1.000,50');
  amount.blur();
  assert.equal(amount.text(), '1.000,50');
  assert.ok(Number.isNaN(amount.emitted.at(-1)), 'A wrong amount is reported as NaN, not as the old value');
});

test('typing 10000.5 or 10000.50 reports NaN and keeps the text, never 100005 or 1000050', async () => {
  for (const typed of ['10000.5', '10000.50']) {
    const amount = await field('VndAmountInput', { value: 50000 });
    amount.type(typed);
    assert.ok(Number.isNaN(amount.emitted.at(-1)), `${typed} is reported as NaN`);
    amount.blur();
    assert.equal(amount.text(), typed);
  }
});

test('pasting 10.000đ reads 10000', async () => {
  const amount = await field('VndAmountInput', { value: 50000 });
  amount.type('10.000đ');
  assert.equal(amount.emitted.at(-1), 10000);
  amount.blur();
  assert.equal(amount.text(), '10.000');
});

test('a value set by the parent replaces the text, an echoed value does not', async () => {
  const amount = await field('VndAmountInput', { value: 50000 });
  amount.type('30000');
  assert.equal(amount.text(), '30000', 'The echoed 30000 must not reformat the text while typing');
  amount.setProps({ value: 100000 });
  assert.equal(amount.text(), '100.000', 'A preset or reset from the parent shows the new amount');
  amount.setProps({ value: null });
  assert.equal(amount.text(), '');
});

test('the browser does not get its own number parsing', async () => {
  const amount = await field('VndAmountInput', { value: 10000, id: 'price', placeholder: '20.000' });
  const props = amount.input();
  assert.notEqual(props.type, 'number', 'type=number lets the browser read 10.000 as ten');
  assert.equal(props.inputMode, 'numeric');
  assert.equal(props.id, 'price', 'Form.Item finds the field by id');
  assert.equal(props.placeholder, '20.000');
});

test('an error shows only after the field is left or the form asks for it', async () => {
  const amount = await field('VndAmountInput', { value: 500, error: 'Số tiền tối thiểu là 1.000đ.' });
  assert.equal(amount.alert(), null, 'No error while the cashier has not finished');
  assert.equal(amount.input().status, undefined);
  amount.blur();
  assert.equal(amount.input().status, 'error');
  assert.equal(amount.alert().props.children, 'Số tiền tối thiểu là 1.000đ.');

  const untouched = await field('VndAmountInput', { value: null, error: 'Vui lòng nhập số tiền.', showError: true });
  assert.equal(untouched.input().status, 'error');
  assert.equal(untouched.alert().props.children, 'Vui lòng nhập số tiền.');

  const fine = await field('VndAmountInput', { value: 30000, error: null, showError: true });
  assert.equal(fine.alert(), null);
  assert.equal(fine.input().status, undefined);
});

test('the minutes field uses the same rules without a currency sign', async () => {
  const minutes = await field('WholeNumberInput', { value: 300 });
  assert.equal(minutes.text(), '300');
  minutes.type('15');
  assert.equal(minutes.emitted.at(-1), 15);
  minutes.type('15đ');
  assert.ok(Number.isNaN(minutes.emitted.at(-1)));
  minutes.type('10');
  minutes.blur();
  assert.equal(minutes.text(), '10', 'A minute count below the limit is not raised quietly');
  assert.equal(minutes.emitted.at(-1), 10);
});
