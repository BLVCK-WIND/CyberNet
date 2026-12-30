import { test } from 'node:test';
import assert from 'node:assert/strict';
import { webcrypto } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { createContext, SourceTextModule, SyntheticModule } from 'node:vm';
import React from 'react';
import * as jsxRuntime from 'react/jsx-runtime';
import ts from 'typescript';

// Pure helpers the forms may import are loaded from source instead of being mocked.
const realModules = { '@/utils/vndAmount': '../src/utils/vndAmount.ts' };

// The amount fields themselves are tested in vndAmountInput.test.mjs. Here they stand in as plain
// components whose onChange receives what the real field reports: a number, null when empty, NaN when wrong.
const VndAmountInput = function VndAmountInput() { return null; };
const WholeNumberInput = function WholeNumberInput() { return null; };
const amountFields = { '@/components/common/VndAmountInput': { VndAmountInput, WholeNumberInput } };

function transpile(path) {
  return ts.transpileModule(readFileSync(new URL(path, import.meta.url), 'utf8'), {
    compilerOptions: { jsx: ts.JsxEmit.ReactJSX, module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
  }).outputText;
}

async function load(path, mocks, globals = {}) {
  const context = createContext(globals);
  const module = new SourceTextModule(transpile(path), { context });
  const available = { ...amountFields, ...mocks };
  await module.link(async (name) => {
    let exports;
    if (name in realModules) {
      exports = Object.entries(await import('data:text/javascript,' + encodeURIComponent(transpile(realModules[name]))));
    } else {
      assert.ok(Object.hasOwn(available, name), 'Unexpected module dependency: ' + name);
      exports = Object.entries(available[name]);
    }
    return new SyntheticModule(exports.map(([key]) => key), function () {
      for (const [key, value] of exports) this.setExport(key, value);
    }, { context });
  });
  await module.evaluate();
  return module.namespace;
}

const { parseVnd, toFieldNumber } = await import('data:text/javascript,' + encodeURIComponent(transpile(realModules['@/utils/vndAmount'])));

// What VndAmountInput reports when this text is typed: the same parse its onChange runs.
// vndAmountInput.test.mjs checks the real field reports exactly this.
const typedAmount = (text) => toFieldNumber(parseVnd(text));

// The money and minutes fields must be the shared text fields. The antd mocks below also leave out
// InputNumber, so a form that goes back to it fails to load instead of passing on look-alike props.
function expectType(node, type) {
  const found = typeof node?.type === 'string' ? node.type : node?.type?.name;
  assert.equal(node?.type, type, `Expected ${type.name}, found ${found}`);
  return node;
}

function hooks() {
  const states = [];
  const effects = [];
  let cursor = 0;
  let effectCursor = 0;
  return {
    useState(initial) {
      const index = cursor++;
      if (!(index in states)) states[index] = typeof initial === 'function' ? initial() : initial;
      return [states[index], (value) => {
        states[index] = typeof value === 'function' ? value(states[index]) : value;
      }];
    },
    useEffect(effect, deps) {
      const index = effectCursor++;
      const previous = effects[index];
      if (!previous || !deps || deps.some((dep, i) => !Object.is(dep, previous[i]))) {
        effects[index] = deps ?? [];
        effect();
      }
    },
    render(component, props) {
      cursor = 0;
      effectCursor = 0;
      return component(props);
    },
  };
}

function textOf(node) {
  if (typeof node === 'string' || typeof node === 'number') return String(node);
  if (Array.isArray(node)) return node.map(textOf).join('');
  return React.isValidElement(node) ? textOf(node.props.children) : '';
}

function all(root, predicate) {
  const found = [];
  const nodes = [root];
  while (nodes.length) {
    const node = nodes.pop();
    if (Array.isArray(node)) {
      nodes.push(...node);
    } else if (React.isValidElement(node)) {
      if (predicate(node)) found.push(node);
      nodes.push(node.props.children, node.props.footer);
    }
  }
  return found;
}

function find(root, predicate) {
  const [node] = all(root, predicate);
  assert.ok(node, 'Required control is missing');
  return node;
}

// The control right after a <label> with this text, whatever component it is.
function labelled(root, text) {
  const isLabel = (child) => React.isValidElement(child) && child.type === 'label' && textOf(child).includes(text);
  const box = find(root, (node) => Array.isArray(node.props.children) && node.props.children.some(isLabel));
  return box.props.children.find((child) => React.isValidElement(child) && !isLabel(child));
}

function icons(names) {
  return Object.fromEntries(names.split(' ').map((name) => [name, () => null]));
}

function notices() {
  const messages = { error: [], success: [], warning: [], info: [] };
  const message = Object.fromEntries(Object.keys(messages).map((kind) => [kind, (text) => messages[kind].push(text)]));
  const dialogs = [];
  return { messages, dialogs, App: { useApp: () => ({ message, modal: { success: (config) => dialogs.push(config) } }) } };
}

function saleHooks(submissions) {
  return {
    usePendingTimePurchase: () => null,
    async submitTimePurchaseSale(_actorId, draft) {
      submissions.push(draft);
      return { purchase: { ...draft, id: 1, status: 'CONFIRMED', accountName: 'Khách POS', createdAt: '' } };
    },
    cancelTimePurchaseSale: () => assert.fail('Cancel is not part of this flow'),
    confirmTimePurchaseWithRecovery: () => assert.fail('QR confirmation is not part of this flow'),
    finishTimePurchaseSale() {},
    invalidateTimePurchaseQueries: async () => {},
  };
}

const customer = { id: 8, name: 'Khách POS', phone: '0900000008', remainingMinutes: 0 };

async function sellTimeForm(overrides = {}) {
  const react = hooks();
  const { App, messages } = notices();
  const submissions = [];
  const { SellTimeModal } = await load('../src/features/staff/components/SellTimeModal.tsx', {
    react: { default: React, useState: react.useState, useEffect: react.useEffect },
    'react/jsx-runtime': jsxRuntime,
    antd: { Modal: 'test-modal', Button: 'test-button', Tag: 'span', App },
    'lucide-react': icons('ClockPlus Coins QrCode Banknote CheckCircle2 Printer User ShieldCheck Monitor UserPlus'),
    '@tanstack/react-query': { useQueryClient: () => ({ invalidateQueries: async () => {} }) },
    dayjs: { default: () => ({ format: () => '' }) },
    '@/components/common/CustomerSelect': { CustomerSelect: () => null },
    '@/hooks/useAccountDirectory': { useCustomerAccount: () => ({ data: customer }) },
    '@/store/authStore': { useAuthStore: (select) => select({ user: { id: 4 } }) },
    '@/utils/apiError': { getApiErrorMessage: (error, fallback) => error?.message ?? fallback },
    '@/components/ui/GlassCard': { GlassCard: 'div' },
    '@/components/common/ZoneBadge': { ZoneBadge: () => null },
    './RegisterCustomerModal': { RegisterCustomerModal: () => null },
    '../hooks/useTimePurchaseSale': saleHooks(submissions),
    ...overrides,
  });
  const props = { open: true, initialAccountId: 8, targetComputer: null, onClose() {}, onSuccess() {} };
  const render = () => react.render(SellTimeModal, props);
  return {
    messages,
    submissions,
    amountInput: () => expectType(find(render(), (node) => node.props.suffix === 'đ'), VndAmountInput),
    minutesInput: () => expectType(find(render(), (node) => node.props.suffix === 'phút'), WholeNumberInput),
    submit: () => find(render(), (node) => node.type === 'test-button' && node.props.type === 'primary').props.onClick(),
  };
}

async function sellTimePage(overrides = {}) {
  const react = hooks();
  const { App, messages } = notices();
  const submissions = [];
  const queries = [];
  const listRequests = [];
  const dayjs = Object.assign(() => ({ fromNow: () => '', format: () => '' }), { extend() {}, locale() {} });
  const { SellTimePage } = await load('../src/features/staff/pages/SellTimePage.tsx', {
    react: { default: React, useState: react.useState, useEffect: react.useEffect },
    'react/jsx-runtime': jsxRuntime,
    antd: { Button: 'test-button', Tag: 'span', Skeleton: 'div', App, Modal: 'test-modal' },
    'lucide-react': icons('Coins QrCode Banknote User RefreshCw Monitor Calendar Check X UserPlus'),
    '@tanstack/react-query': {
      useQuery: (options) => {
        queries.push(options);
        return { data: undefined, isLoading: false, isFetching: false, refetch() {} };
      },
      useQueryClient: () => ({ invalidateQueries: async () => {} }),
    },
    dayjs: { default: dayjs },
    'dayjs/plugin/relativeTime': { default: {} },
    'dayjs/locale/vi': {},
    '@/utils/vietnamTime': { vietnamTimestamp: (value) => value },
    '@/api/timePurchaseApi': {
      timePurchaseApi: {
        async getTimePurchases(params) {
          listRequests.push(params);
          return { content: [], totalElements: 0 };
        },
      },
    },
    '@/api/sessionApi': { sessionApi: {} },
    '@/api/orderApi': { orderApi: {} },
    '@/components/common/CustomerSelect': { CustomerSelect: () => null },
    '@/hooks/useAccountDirectory': { useCustomerAccount: () => ({ data: customer }) },
    '@/store/authStore': { useAuthStore: (select) => select({ user: { id: 4 } }) },
    '@/utils/apiError': { getApiErrorMessage: (error, fallback) => error?.message ?? fallback },
    '@/components/ui/GlassCard': { GlassCard: 'div' },
    '../components/RegisterCustomerModal': { RegisterCustomerModal: () => null },
    '../hooks/useTimePurchaseSale': saleHooks(submissions),
    '@/hooks/useDocumentTitle': { useDocumentTitle() {} },
    ...overrides,
  });
  const render = () => react.render(SellTimePage, {});
  return {
    messages,
    submissions,
    listRequests,
    amountInput: () => expectType(labelled(render(), 'Số tiền thanh toán'), VndAmountInput),
    minutesInput: () => expectType(labelled(render(), 'Quy đổi số phút'), WholeNumberInput),
    submit: () => find(render(), (node) => node.type === 'test-button' && node.props.size === 'large').props.onClick(),
    click: (label) => find(render(), (node) => node.type === 'test-button' && textOf(node).includes(label)).props.onClick(),
    // The purchase list query of the latest render.
    recentQuery() {
      render();
      return queries.filter((options) => options.queryKey[0] === 'staff-recent-time-purchases').at(-1);
    },
  };
}

async function registrationForm() {
  const react = hooks();
  const { App, messages, dialogs } = notices();
  const registrations = [];
  const qrRequests = [];
  const confirmations = [];
  const cancellations = [];
  const successes = [];
  const Input = Object.assign(function Input() { return null; }, { Password: function Password() { return null; } });
  const { RegisterCustomerModal } = await load('../src/features/staff/components/RegisterCustomerModal.tsx', {
    react: { default: React, useState: react.useState },
    'react/jsx-runtime': jsxRuntime,
    antd: {
      Modal: 'test-modal', Input, Button: 'test-button', Checkbox: 'test-checkbox', App, Tag: 'span',
      Radio: { Group: 'test-radio-group', Button: 'test-radio-button' },
    },
    'lucide-react': icons('UserPlus Phone User Lock Coins Clock Banknote QrCode Sparkles CheckCircle2 RefreshCw'),
    '@tanstack/react-query': { useQueryClient: () => ({ invalidateQueries: async () => {} }) },
    '@/api/accountApi': {
      accountApi: {
        // Like the API: cash is credited at once, a QR deposit waits until a cashier sees the money arrive.
        async registerWithDeposit(request) {
          registrations.push(request);
          const minutes = Math.round((request.initialDeposit * 60) / 10000);
          const pending = request.paymentMethod === 'QR';
          return {
            account: { id: 9, name: request.name, phone: request.phone, remainingMinutes: pending ? 0 : minutes },
            initialPurchase: {
              id: 31, accountId: 9, accountName: request.name, accountPhone: request.phone, minutes,
              amount: request.initialDeposit, paymentMethod: request.paymentMethod,
              status: pending ? 'PENDING_PAYMENT' : 'CONFIRMED',
            },
            initialPassword: '5678',
          };
        },
      },
    },
    '@/api/orderApi': {
      orderApi: {
        async generateTimePurchaseVietQR(id) {
          qrRequests.push(id);
          return { qrUrl: `https://qr.test/${id}.png`, amount: '30000', content: `NAP GIO ${id}`, bankId: 'TESTBANK', accountNo: 'STAGING001' };
        },
      },
    },
    '../hooks/useTimePurchaseSale': {
      async confirmTimePurchaseWithRecovery(id) {
        confirmations.push(id);
        return { id, accountId: 9, minutes: 180, amount: 30000, paymentMethod: 'QR', status: 'CONFIRMED' };
      },
      async cancelTimePurchaseWithRecovery(id) {
        cancellations.push(id);
        return { id, accountId: 9, minutes: 180, amount: 30000, paymentMethod: 'QR', status: 'CANCELLED' };
      },
      invalidateTimePurchaseQueries: async () => {},
    },
    '@/utils/apiError': { getApiErrorMessage: (error, fallback) => error?.message ?? fallback },
    '@/utils/accountQueries': { invalidateAccountQueries: async () => {} },
    '@/components/ui/GlassCard': { GlassCard: 'div' },
  });
  const props = { open: true, onCancel() {}, onSuccess: (account, password) => successes.push({ account, password }) };
  const render = () => react.render(RegisterCustomerModal, props);
  const depositInput = () => expectType(find(render(), (node) => /Nhập số tiền nạp/.test(node.props.placeholder ?? '')), VndAmountInput);
  return {
    messages,
    dialogs,
    registrations,
    qrRequests,
    confirmations,
    cancellations,
    successes,
    depositInput,
    fill({ phone, name, deposit }) {
      find(render(), (node) => node.props.id === 'reg-phone').props.onChange({ target: { value: phone } });
      find(render(), (node) => node.props.id === 'reg-name').props.onChange({ target: { value: name } });
      find(render(), (node) => node.type === 'button' && textOf(node).includes('Số khác')).props.onClick();
      depositInput().props.onChange(deposit);
    },
    payBy: (method) => find(render(), (node) => node.type === 'test-radio-group').props.onChange({ target: { value: method } }),
    submit: () => find(render(), (node) => node.type === 'form').props.onSubmit({ preventDefault() {} }),
    text: () => textOf(render()),
    click: (label) => find(render(), (node) => node.type === 'test-button' && textOf(node).includes(label)).props.onClick(),
    // The modal's own close button (X).
    close: () => find(render(), (node) => node.type === 'test-modal').props.onCancel(),
  };
}

// A stand-in for antd Form: it keeps the values Form.Item would hold and runs the rules on submit.
async function itemForm(item) {
  const react = hooks();
  const { App, messages } = notices();
  const store = {};
  const saved = [];
  let tree = null;
  const FormItem = function FormItem() { return null; };
  const form = {
    setFieldsValue: (values) => Object.assign(store, values),
    setFieldValue: (name, value) => { store[name] = value; },
    resetFields: () => { for (const name of Object.keys(store)) delete store[name]; },
    getFieldValue: (name) => store[name],
    async validateFields() {
      const errorFields = [];
      for (const field of all(tree, (node) => node.type === FormItem && typeof node.props.name === 'string')) {
        const value = store[field.props.name];
        for (const rule of field.props.rules ?? []) {
          let error = null;
          if (rule.required && (value == null || value === '')) error = rule.message;
          else if (rule.validator) await rule.validator(rule, value).catch((e) => { error = e.message; });
          else if (rule.type === 'number' && typeof value !== 'number') error = rule.message;
          else if (rule.min != null && typeof value === 'number' && value < rule.min) error = rule.message;
          if (error) { errorFields.push({ name: [field.props.name], errors: [error] }); break; }
        }
      }
      if (errorFields.length) throw { errorFields };
      return { ...store };
    },
  };
  const Form = Object.assign(function Form() { return null; }, { Item: FormItem, useForm: () => [form] });
  const Input = function Input() { return null; };
  const { ItemFormModal } = await load('../src/features/admin/components/ItemFormModal.tsx', {
    react: { default: { ...React, useRef: () => ({ current: null }) }, useState: react.useState, useEffect: react.useEffect },
    'react/jsx-runtime': jsxRuntime,
    antd: {
      Modal: 'test-modal', Form, Input, Select: 'test-select', Switch: 'test-switch',
      Button: 'test-button', App, Spin: 'test-spin',
    },
    'lucide-react': icons('Utensils Coffee Sparkles Gamepad2 UploadCloud Image X AlertCircle'),
    '@/api/itemApi': {
      itemApi: {
        async updateItem(id, payload) { saved.push({ id, payload }); return { id, ...payload }; },
        async createItem(payload) { saved.push({ payload }); return { id: 99, ...payload }; },
        uploadItemImage: () => assert.fail('No upload in this flow'),
      },
    },
  });
  const props = { open: true, item, onClose() {}, onSuccess() {} };
  const render = () => { tree = react.render(ItemFormModal, props); return tree; };
  render();
  return {
    messages,
    saved,
    store,
    priceField: () => find(render(), (node) => node.type === FormItem && node.props.name === 'price'),
    // What Form.Item stores when the price field reports a value.
    enterPrice: (value) => { store.price = value; },
    save: async () => {
      await find(render(), (node) => node.type === 'test-button' && textOf(node).includes(item ? 'Lưu Thay Đổi' : 'Mở Bán')).props.onClick();
    },
  };
}

const NOT_A_WHOLE_NUMBER = /số nguyên/;
// Word for word the server's message, so the cashier reads the same reason from either side.
const BELOW_MINIMUM = 'Mua giờ tối thiểu là 15 phút (2.500đ).';

test('POS sale flags 10000.5, typed or reported as a number, and does not submit it', async () => {
  assert.ok(Number.isNaN(typedAmount('10000.5')), 'Typed 10000.5 must not be read as 10000.5 or 100005');
  for (const reported of [typedAmount('10000.5'), 10000.5]) {
    const form = await sellTimeForm();
    form.amountInput().props.onChange(reported);

    await form.submit();
    assert.deepEqual(form.submissions, [], `${reported} must not reach the API`);
    assert.match(form.messages.error.join('\n'), NOT_A_WHOLE_NUMBER);
    assert.match(form.amountInput().props.error ?? '', NOT_A_WHOLE_NUMBER);
    assert.equal(form.amountInput().props.showError, true);
    assert.ok(Object.is(form.amountInput().props.value, reported), 'The amount must not be changed behind the cashier');
  }
});

test('POS sale submits a whole amount unchanged', async () => {
  const form = await sellTimeForm();
  form.amountInput().props.onChange(30000);
  assert.equal(form.amountInput().props.error ?? null, null);
  await form.submit();
  assert.equal(form.submissions.length, 1);
  assert.equal(form.submissions[0].amount, 30000);
  assert.equal(form.submissions[0].minutes, 180);
  assert.deepEqual(form.messages.error, []);
});

test('POS sale tells an empty amount apart from a wrong one and sends neither', async () => {
  const form = await sellTimeForm();
  form.amountInput().props.onChange(null);
  await form.submit();
  assert.deepEqual(form.submissions, []);
  assert.match(form.messages.error.join('\n'), /Vui lòng nhập số tiền/);
  assert.doesNotMatch(form.messages.error.join('\n'), NOT_A_WHOLE_NUMBER);
});

test('POS sale keeps the 2.500đ minimum as a message instead of raising the amount', async () => {
  const form = await sellTimeForm();
  form.amountInput().props.onChange(500);
  await form.submit();
  assert.deepEqual(form.submissions, [], '500đ must not be sent');
  assert.deepEqual(form.messages.error, [BELOW_MINIMUM]);
  assert.equal(form.amountInput().props.value, 500, 'The amount must not be changed behind the cashier');
});

test('POS sale keeps the 15-minute minimum as a message instead of raising the minutes', async () => {
  const form = await sellTimeForm();
  form.minutesInput().props.onChange(10);
  await form.submit();
  assert.deepEqual(form.submissions, [], '10 minutes must not be sent');
  assert.match(form.messages.error.join('\n'), /tối thiểu là 15/);
  assert.equal(form.minutesInput().props.value, 10);
  assert.equal(form.amountInput().props.value, 1667, 'The amount follows the typed minutes, not a raised 15');
});

test('POS page keeps the 2.500đ minimum as a message', async () => {
  const page = await sellTimePage();
  page.amountInput().props.onChange(500);
  await page.submit();
  assert.deepEqual(page.submissions, []);
  assert.deepEqual(page.messages.error, [BELOW_MINIMUM]);
});

test('POS page tells empty and wrong amounts apart and sends neither', async () => {
  const page = await sellTimePage();
  page.amountInput().props.onChange(null);
  await page.submit();
  page.amountInput().props.onChange(typedAmount('10000.5'));
  await page.submit();
  assert.deepEqual(page.submissions, []);
  const [empty, wrong] = page.messages.error;
  assert.match(empty, /Vui lòng nhập số tiền/);
  assert.match(wrong, NOT_A_WHOLE_NUMBER);
});

test('POS page submits a whole amount unchanged', async () => {
  const page = await sellTimePage();
  page.amountInput().props.onChange(30000);
  await page.submit();
  assert.equal(page.submissions.length, 1);
  assert.equal(page.submissions[0].amount, 30000);
  assert.equal(page.submissions[0].minutes, 180);
});

test('POS page "Chờ tiền" lists every purchase still waiting for money, oldest first', async () => {
  const page = await sellTimePage();
  await page.recentQuery().queryFn();
  page.click('Chờ tiền');
  const pending = page.recentQuery();
  // The page runs in its own vm context: copy its arrays and objects into this one before comparing them.
  // Same key prefix, so everything that refreshes the recent list also refreshes this view.
  assert.deepEqual([...pending.queryKey], ['staff-recent-time-purchases', 'PENDING']);
  await pending.queryFn();
  assert.deepEqual(page.listRequests.map((params) => ({ ...params })), [
    { size: 10, sort: 'createdAt,desc' },
    { status: 'PENDING_PAYMENT', size: 50, sort: 'createdAt,asc' },
  ]);
});

test('registration flags a 10000.50 deposit, typed or reported as a number, and does not submit it', async () => {
  assert.ok(Number.isNaN(typedAmount('10000.50')), 'Typed 10000.50 must not be read as 10000.5 or 1000050');
  for (const reported of [typedAmount('10000.50'), 10000.5]) {
    const form = await registrationForm();
    form.fill({ phone: '0912345678', name: 'Khách Nạp Lẻ', deposit: reported });

    await form.submit();
    assert.deepEqual(form.registrations, [], `${reported} must not be sent`);
    assert.match(form.messages.warning.join('\n'), NOT_A_WHOLE_NUMBER);
    assert.match(form.depositInput().props.error ?? '', NOT_A_WHOLE_NUMBER);
    assert.equal(form.depositInput().props.showError, true);
    assert.ok(Object.is(form.depositInput().props.value, reported), 'The deposit must not be changed behind the cashier');
  }
});

test('registration submits a whole custom deposit unchanged', async () => {
  const form = await registrationForm();
  form.fill({ phone: '0912345678', name: 'Khách Nạp Chẵn', deposit: 30000 });
  assert.equal(form.depositInput().props.error ?? null, null);
  await form.submit();
  assert.equal(form.registrations.length, 1);
  assert.equal(form.registrations[0].initialDeposit, 30000);
  assert.deepEqual(form.messages.warning, []);
});

// The real sale hook over a fake browser tab and the given purchase API. An unfinished sale from an earlier try
// can already be saved in the tab.
async function realSaleHook(timePurchaseApi, unfinished) {
  const saved = new Map(unfinished ? [['pos:time-purchase:4', JSON.stringify(unfinished)]] : []);
  const window = Object.assign(new EventTarget(), {
    sessionStorage: {
      getItem: (key) => saved.get(key) ?? null,
      setItem: (key, value) => saved.set(key, value),
      removeItem: (key) => saved.delete(key),
    },
  });
  const hook = await load('../src/features/staff/hooks/useTimePurchaseSale.ts', {
    react: { useSyncExternalStore: (_subscribe, getSnapshot) => getSnapshot() },
    '@/api/orderApi': { orderApi: {} },
    '@/api/timePurchaseApi': { timePurchaseApi },
    '@/utils/accountQueries': { invalidateAccountQueries: async () => {} },
  }, { window, crypto: webcrypto, Event });
  return { hook, saved };
}

// 10.250đ is exactly 61.5 minutes. The server rounds half up and refuses a sale that says 61.
for (const [name, open] of [['POS sale', sellTimeForm], ['POS page', sellTimePage]]) {
  test(`${name} converts 10.250đ to 62 minutes, as the server does`, async () => {
    const form = await open();
    form.amountInput().props.onChange(typedAmount('10.250'));
    await form.submit();
    assert.equal(form.submissions.length, 1);
    assert.equal(form.submissions[0].amount, 10250);
    assert.equal(form.submissions[0].minutes, 62);
  });

  test(`${name} shows the server's own message when it refuses the minutes`, async () => {
    // The real sale hook and the real message reader, so nothing between the API client and the screen is assumed.
    // axiosClient rejects with the server's ErrorResponse body, not with an Axios error.
    const refusal = {
      status: 400, errorCode: 'VALIDATION_ERROR', timestamp: '2026-12-30T10:00:00',
      message: 'Số phút (61) không khớp số tiền 10250đ: 10.000đ = 60 phút, nên phải là 62 phút.',
    };
    const requests = [];
    const { hook, saved } = await realSaleHook({
      async createTimePurchase(draft) { requests.push(draft); throw refusal; },
    });
    const form = await open({
      '../hooks/useTimePurchaseSale': hook,
      '@/utils/apiError': await load('../src/utils/apiError.ts', {}),
    });

    await form.submit();

    assert.equal(requests.length, 1);
    assert.deepEqual(form.messages.error, [refusal.message]);
    assert.deepEqual(form.messages.success, []);
    assert.equal(saved.size, 0, 'A refused sale must not leave the cashier stuck on an unfinished one');
  });

  test(`${name} refuses 14 minutes and gives the minimum in minutes and in money`, async () => {
    const form = await open();
    form.minutesInput().props.onChange(14);
    await form.submit();
    assert.deepEqual(form.submissions, [], '14 minutes must not be sent');
    assert.deepEqual(form.messages.error, [BELOW_MINIMUM]);
    assert.equal(form.minutesInput().props.error, 'Số phút tối thiểu là 15.');
    assert.equal(form.minutesInput().props.value, 14, 'The minutes must not be raised behind the cashier');
    assert.equal(form.amountInput().props.value, 2333);
  });

  test(`${name} refuses 2.417đ, although it rounds to 15 minutes`, async () => {
    const form = await open();
    form.amountInput().props.onChange(typedAmount('2.417'));
    assert.equal(form.minutesInput().props.value, 15);
    await form.submit();
    assert.deepEqual(form.submissions, [], '2.417đ must not be sent');
    assert.deepEqual(form.messages.error, [BELOW_MINIMUM]);
    assert.equal(form.amountInput().props.error, BELOW_MINIMUM);
  });

  test(`${name} sells exactly 15 minutes for 2.500đ`, async () => {
    const form = await open();
    form.minutesInput().props.onChange(15);
    await form.submit();
    assert.deepEqual(form.messages.error, []);
    assert.equal(form.submissions.length, 1);
    assert.equal(form.submissions[0].minutes, 15);
    assert.equal(form.submissions[0].amount, 2500);
  });

  test(`${name} still finishes a sale below the minimum that was started before the rule`, async () => {
    const key = '3f0c2f5e-6f0b-4c55-9d35-0f6a3f0d8a11';
    const draft = { accountId: 8, minutes: 8, amount: 1333, paymentMethod: 'CASH' };
    const purchase = { ...draft, id: 21, status: 'PENDING_PAYMENT', accountName: 'Khách POS', createdAt: '' };
    const requests = [];
    const confirmations = [];
    const { hook, saved } = await realSaleHook({
      async createTimePurchase(sent, sentKey) { requests.push({ ...sent, key: sentKey }); return purchase; },
      async confirmTimePurchase(id) { confirmations.push(id); return { ...purchase, status: 'CONFIRMED' }; },
    }, { key, draft });
    const form = await open({ '../hooks/useTimePurchaseSale': hook });

    await form.submit();

    assert.deepEqual(form.messages.error, []);
    assert.deepEqual(requests, [{ ...draft, key }], 'The same sale is sent again with its own key');
    assert.deepEqual(confirmations, [21]);
    assert.equal(saved.size, 0);
  });
}

test('registration shows 62 minutes for a 10.250đ deposit, as the server credits', async () => {
  const form = await registrationForm();
  form.fill({ phone: '0912345671', name: 'Khách Nạp 10250', deposit: typedAmount('10.250') });
  assert.match(form.text(), /\b62 phút/);
  assert.doesNotMatch(form.text(), /\b61 phút/);
});

test('registration accepts 12.000đ: there is no multiple-of-5.000 rule', async () => {
  const form = await registrationForm();
  form.fill({ phone: '0912345670', name: 'Khách Nạp 12k', deposit: 12000 });
  await form.submit();
  assert.equal(form.registrations.length, 1);
  assert.equal(form.registrations[0].initialDeposit, 12000);
});

test('registration tells an empty deposit apart from a small one and sends neither', async () => {
  const empty = await registrationForm();
  empty.fill({ phone: '0912345671', name: 'Khách Trống', deposit: null });
  await empty.submit();
  assert.deepEqual(empty.registrations, []);
  assert.match(empty.messages.warning.join('\n'), /Vui lòng nhập số tiền/);

  const small = await registrationForm();
  small.fill({ phone: '0912345672', name: 'Khách Ít', deposit: 5000 });
  await small.submit();
  assert.deepEqual(small.registrations, []);
  assert.match(small.messages.warning.join('\n'), /tối thiểu là 10\.000/);
});

async function qrRegistration(phone, name) {
  const form = await registrationForm();
  form.fill({ phone, name, deposit: 30000 });
  form.payBy('QR');
  await form.submit();
  return form;
}

test('a QR registration shows the transfer code and the password, and does not report the deposit as paid', async () => {
  const form = await qrRegistration('0912345673', 'Khách Chuyển Khoản');
  assert.equal(form.registrations.length, 1);
  assert.equal(form.registrations[0].paymentMethod, 'QR');
  assert.deepEqual(form.qrRequests, [31], 'The QR must be for the purchase the registration created');
  const shown = form.text();
  assert.match(shown, /NAP GIO 31/);
  assert.match(shown, /5678/, 'The cashier still has to tell the customer the password');
  assert.match(shown, /có 0 phút/);
  assert.deepEqual(form.dialogs, [], 'No "registered and topped up" dialog before the money arrives');
  assert.deepEqual(form.successes, [], 'The caller must not move on while the QR is on screen');
  assert.deepEqual(form.confirmations, []);
  assert.deepEqual(form.cancellations, []);
});

test('confirming the transfer goes through the shared purchase confirmation, then hands the account back', async () => {
  const form = await qrRegistration('0912345674', 'Khách Đã Chuyển');
  await form.click('Khách đã chuyển khoản');
  assert.deepEqual(form.confirmations, [31]);
  assert.deepEqual(form.cancellations, []);
  assert.equal(form.successes.length, 1);
  assert.equal(form.successes[0].account.id, 9);
  assert.equal(form.successes[0].password, '5678');
  assert.equal(form.dialogs.length, 1);
  assert.match(textOf(form.dialogs[0].content), /180 phút/, 'Minutes come from the confirmed purchase');
});

test('cancelling an unpaid QR deposit keeps the new account and says so', async () => {
  const form = await qrRegistration('0912345675', 'Khách Bỏ Ngang');
  await form.click('Hủy phiếu');
  assert.deepEqual(form.cancellations, [31]);
  assert.deepEqual(form.confirmations, []);
  assert.match([...form.messages.info, ...form.messages.success].join('\n'), /vẫn được giữ/);
  assert.deepEqual(form.messages.error, []);
  assert.equal(form.successes.length, 1);
  assert.deepEqual(form.dialogs, []);
});

test('leaving the QR for later, by button or by closing, keeps the purchase pending and says where to find it', async () => {
  for (const leave of [(form) => form.click('Để sau'), (form) => form.close()]) {
    const form = await qrRegistration('0912345676', 'Khách Chưa Chuyển');
    await leave(form);
    assert.deepEqual(form.confirmations, []);
    assert.deepEqual(form.cancellations, []);
    assert.equal(form.successes.length, 1);
    assert.match([...form.messages.info, ...form.messages.warning].join('\n'), /Bán giờ chơi/);
  }
});

test('a cash registration still reports the deposit at once and never asks for a QR', async () => {
  const form = await registrationForm();
  form.fill({ phone: '0912345677', name: 'Khách Tiền Mặt', deposit: 30000 });
  await form.submit();
  assert.equal(form.registrations[0].paymentMethod, 'CASH');
  assert.deepEqual(form.qrRequests, []);
  assert.equal(form.dialogs.length, 1);
  assert.match(textOf(form.dialogs[0].content), /nạp thành công/);
  assert.equal(form.successes.length, 1);
});

test('opening a saved item and saving it again keeps its price', async () => {
  // A JSON number, as the API sends 10000.00, and a string, in case a proxy or cache ever sends one.
  for (const price of [10000, '10000.00']) {
    const form = await itemForm({ id: 3, name: 'Mì tôm', type: 'FOOD', price, available: true, imageUrl: '' });
    assert.equal(form.priceField().props.children.type, VndAmountInput);
    await form.save();
    assert.deepEqual(form.messages.error, []);
    assert.equal(form.saved.length, 1, `price ${JSON.stringify(price)} must save`);
    assert.equal(form.saved[0].id, 3);
    assert.equal(form.saved[0].payload.price, 10000);
  }
});

test('item price: empty and wrong are told apart and neither is saved; 0 is still allowed', async () => {
  const cases = [[null, /Vui lòng nhập giá bán/], [Number.NaN, NOT_A_WHOLE_NUMBER]];
  for (const [value, expected] of cases) {
    const form = await itemForm(null);
    form.store.name = 'Món thử';
    form.enterPrice(value);
    await form.save();
    assert.deepEqual(form.saved, [], `${value} must not be saved`);
    const rule = form.priceField().props.rules.find((r) => r.validator);
    const error = await rule.validator(rule, value).then(() => null, (e) => e.message);
    assert.match(error ?? '', expected);
  }
  const free = await itemForm(null);
  free.store.name = 'Nước lọc miễn phí';
  free.enterPrice(0);
  await free.save();
  assert.equal(free.saved.length, 1);
  assert.equal(free.saved[0].payload.price, 0);
});
