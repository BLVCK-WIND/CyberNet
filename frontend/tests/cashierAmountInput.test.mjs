import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createContext, SourceTextModule, SyntheticModule } from 'node:vm';
import React from 'react';
import * as jsxRuntime from 'react/jsx-runtime';
import ts from 'typescript';

// Pure helpers the forms may import are loaded from source instead of being mocked.
const realModules = { '@/utils/vndAmount': '../src/utils/vndAmount.ts' };

function transpile(path) {
  return ts.transpileModule(readFileSync(new URL(path, import.meta.url), 'utf8'), {
    compilerOptions: { jsx: ts.JsxEmit.ReactJSX, module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
  }).outputText;
}

async function load(path, mocks) {
  const context = createContext({});
  const module = new SourceTextModule(transpile(path), { context });
  await module.link(async (name) => {
    let exports;
    if (name in realModules) {
      exports = Object.entries(await import('data:text/javascript,' + encodeURIComponent(transpile(realModules[name]))));
    } else {
      assert.ok(Object.hasOwn(mocks, name), 'Unexpected module dependency: ' + name);
      exports = Object.entries(mocks[name]);
    }
    return new SyntheticModule(exports.map(([key]) => key), function () {
      for (const [key, value] of exports) this.setExport(key, value);
    }, { context });
  });
  await module.evaluate();
  return module.namespace;
}

function hooks() {
  const states = [];
  let cursor = 0;
  return {
    useState(initial) {
      const index = cursor++;
      if (!(index in states)) states[index] = initial;
      return [states[index], (value) => { states[index] = value; }];
    },
    render(component, props) {
      cursor = 0;
      return component(props);
    },
  };
}

function textOf(node) {
  if (typeof node === 'string' || typeof node === 'number') return String(node);
  if (Array.isArray(node)) return node.map(textOf).join('');
  return React.isValidElement(node) ? textOf(node.props.children) : '';
}

function find(root, predicate) {
  const nodes = [root];
  while (nodes.length) {
    const node = nodes.pop();
    if (Array.isArray(node)) {
      nodes.push(...node);
    } else if (React.isValidElement(node)) {
      if (predicate(node)) return node;
      nodes.push(node.props.children, node.props.footer);
    }
  }
  assert.fail('Required control is missing');
}

function icons(names) {
  return Object.fromEntries(names.split(' ').map((name) => [name, () => null]));
}

function notices() {
  const messages = { error: [], success: [], warning: [], info: [] };
  const message = Object.fromEntries(Object.keys(messages).map((kind) => [kind, (text) => messages[kind].push(text)]));
  return { messages, App: { useApp: () => ({ message, modal: { success() {} } }) } };
}

async function sellTimeForm() {
  const react = hooks();
  const { App, messages } = notices();
  const submissions = [];
  const InputNumber = function InputNumber() { return null; };
  const { SellTimeModal } = await load('../src/features/staff/components/SellTimeModal.tsx', {
    react: { default: React, useState: react.useState, useEffect() {} },
    'react/jsx-runtime': jsxRuntime,
    antd: { Modal: 'test-modal', Button: 'test-button', Tag: 'span', InputNumber, App },
    'lucide-react': icons('ClockPlus Coins QrCode Banknote CheckCircle2 Printer User ShieldCheck Monitor UserPlus'),
    '@tanstack/react-query': { useQueryClient: () => ({}) },
    dayjs: { default: () => ({ format: () => '' }) },
    '@/components/common/CustomerSelect': { CustomerSelect: () => null },
    '@/hooks/useAccountDirectory': {
      useCustomerAccount: () => ({ data: { id: 8, name: 'Khách POS', phone: '0900000008', remainingMinutes: 0 } }),
    },
    '@/store/authStore': { useAuthStore: (select) => select({ user: { id: 4 } }) },
    '@/utils/apiError': { getApiErrorMessage: (error, fallback) => error?.message ?? fallback },
    '@/components/ui/GlassCard': { GlassCard: 'div' },
    '@/components/common/ZoneBadge': { ZoneBadge: () => null },
    './RegisterCustomerModal': { RegisterCustomerModal: () => null },
    '../hooks/useTimePurchaseSale': {
      usePendingTimePurchase: () => null,
      async submitTimePurchaseSale(_actorId, draft) {
        submissions.push(draft);
        return { purchase: { ...draft, id: 1, status: 'CONFIRMED', accountName: 'Khách POS' } };
      },
      cancelTimePurchaseSale: () => assert.fail('Cancel is not part of this flow'),
      confirmTimePurchaseWithRecovery: () => assert.fail('QR confirmation is not part of this flow'),
      finishTimePurchaseSale() {},
      invalidateTimePurchaseQueries: async () => {},
    },
  });
  const props = { open: true, initialAccountId: 8, targetComputer: null, onClose() {}, onSuccess() {} };
  const render = () => react.render(SellTimeModal, props);
  return {
    messages,
    submissions,
    amountInput: () => find(render(), (node) => node.type === InputNumber && node.props.addonAfter === 'đ'),
    submit: () => find(render(), (node) => node.type === 'test-button' && node.props.type === 'primary').props.onClick(),
  };
}

async function registrationForm() {
  const react = hooks();
  const { App, messages } = notices();
  const registrations = [];
  const Input = Object.assign(function Input() { return null; }, { Password: function Password() { return null; } });
  const { RegisterCustomerModal } = await load('../src/features/staff/components/RegisterCustomerModal.tsx', {
    react: { default: React, useState: react.useState },
    'react/jsx-runtime': jsxRuntime,
    antd: {
      Modal: 'test-modal', Input, Button: 'test-button', Checkbox: 'test-checkbox', App, Tag: 'span',
      Radio: { Group: 'test-radio-group', Button: 'test-radio-button' },
    },
    'lucide-react': icons('UserPlus Phone User Lock Coins Clock Banknote QrCode Sparkles'),
    '@tanstack/react-query': { useQueryClient: () => ({ invalidateQueries: async () => {} }) },
    '@/api/accountApi': {
      accountApi: {
        async registerWithDeposit(request) {
          registrations.push(request);
          return { account: { id: 9, name: request.name, phone: request.phone }, initialPassword: '5678' };
        },
      },
    },
    '@/utils/accountQueries': { invalidateAccountQueries: async () => {} },
    '@/components/ui/GlassCard': { GlassCard: 'div' },
  });
  const props = { open: true, onCancel() {}, onSuccess() {} };
  const render = () => react.render(RegisterCustomerModal, props);
  const depositInput = () => find(render(), (node) => node.type === Input && node.props.type === 'number');
  return {
    messages,
    registrations,
    depositInput,
    fill({ phone, name, deposit }) {
      find(render(), (node) => node.props.id === 'reg-phone').props.onChange({ target: { value: phone } });
      find(render(), (node) => node.props.id === 'reg-name').props.onChange({ target: { value: name } });
      find(render(), (node) => node.type === 'button' && textOf(node).includes('Số khác')).props.onClick();
      depositInput().props.onChange({ target: { value: deposit } });
    },
    submit: () => find(render(), (node) => node.type === 'form').props.onSubmit({ preventDefault() {} }),
  };
}

test('POS sale keeps a typed fractional amount unchanged, flags it and does not submit it', async () => {
  const form = await sellTimeForm();
  form.amountInput().props.onChange(10000.5);
  assert.equal(form.amountInput().props.value, 10000.5, 'The typed amount must not be changed');
  assert.equal(form.amountInput().props.precision, undefined, 'precision={0} rounds 10000.5 to 10001 on blur');

  await form.submit();
  assert.deepEqual(form.submissions, [], 'A fractional amount must not reach the API');
  assert.match(form.messages.error.join('\n'), /số nguyên/);
  assert.equal(form.amountInput().props.status, 'error');
  assert.equal(form.amountInput().props.value, 10000.5);
});

test('POS sale submits a whole amount unchanged', async () => {
  const form = await sellTimeForm();
  form.amountInput().props.onChange(30000);
  assert.equal(form.amountInput().props.status, undefined);
  await form.submit();
  assert.equal(form.submissions.length, 1);
  assert.equal(form.submissions[0].amount, 30000);
  assert.equal(form.submissions[0].minutes, 180);
  assert.deepEqual(form.messages.error, []);
});

test('registration keeps a typed fractional deposit, flags it and does not submit it', async () => {
  const form = await registrationForm();
  form.fill({ phone: '0912345678', name: 'Khách Nạp Lẻ', deposit: '10000.50' });

  await form.submit();
  assert.deepEqual(form.registrations, [], 'A fractional deposit must not be truncated and sent');
  assert.match(form.messages.warning.join('\n'), /số nguyên/);
  assert.equal(form.depositInput().props.status, 'error');
  assert.equal(form.depositInput().props.value, '10000.50');
});

test('registration submits a whole custom deposit unchanged', async () => {
  const form = await registrationForm();
  form.fill({ phone: '0912345678', name: 'Khách Nạp Chẵn', deposit: '30000' });
  assert.equal(form.depositInput().props.status, undefined);
  await form.submit();
  assert.equal(form.registrations.length, 1);
  assert.equal(form.registrations[0].initialDeposit, 30000);
  assert.deepEqual(form.messages.warning, []);
});
