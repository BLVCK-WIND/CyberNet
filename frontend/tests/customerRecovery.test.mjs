import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { webcrypto } from 'node:crypto';
import { createContext, SourceTextModule, SyntheticModule } from 'node:vm';
import React from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import * as jsxRuntime from 'react/jsx-runtime';
import { AxiosHeaders } from 'axios';
import ts from 'typescript';

async function load(path, mocks, globals = {}) {
  const source = readFileSync(new URL(path, import.meta.url), 'utf8');
  const { outputText } = ts.transpileModule(source, {
    compilerOptions: {
      jsx: ts.JsxEmit.ReactJSX,
      module: ts.ModuleKind.ESNext,
      target: ts.ScriptTarget.ES2022,
    },
  });
  const context = createContext(globals);
  const module = new SourceTextModule(outputText, {
    context,
    initializeImportMeta(meta) { meta.env = {}; },
  });
  await module.link((name) => {
    assert.ok(Object.hasOwn(mocks, name), 'Unexpected module dependency: ' + name);
    const exports = Object.entries(mocks[name]);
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
    useRef(initial) {
      const index = cursor++;
      if (!(index in states)) states[index] = { current: initial };
      return states[index];
    },
    render(component, props) {
      cursor = 0;
      return component(props);
    },
  };
}

function elementWith(root, predicate) {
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

function noticeLog() {
  const messages = { error: [], success: [], warning: [] };
  const message = Object.fromEntries(Object.entries(messages)
    .map(([kind, list]) => [kind, (d) => list.push(d)]));
  return { messages, App: { useApp: () => ({ message }) } };
}

async function interceptorFixture(refresh) {
  const window = new EventTarget();
  const expirations = [];
  window.addEventListener('auth:expired', (event) => expirations.push(event.detail));
  const credentials = { accessToken: 'fixture-access', refreshToken: 'fixture-refresh' };
  const instance = () => { assert.fail('Failed refresh must not resend the original request'); };
  let onFailure;
  instance.interceptors = {
    request: { use() {} },
    response: { use(_success, failure) { onFailure = failure; } },
  };
  await load('../src/api/axiosClient.ts', {
    axios: { default: { create: () => instance, isAxiosError: (v) => v.isAxiosError === true, post: refresh } },
    '@/utils/storage': { storage: {
      getAccessToken: () => credentials.accessToken,
      getRefreshToken: () => credentials.refreshToken,
      clearAuth() { credentials.accessToken = null; credentials.refreshToken = null; },
    } },
  }, { window, CustomEvent });
  return { onFailure, credentials, expirations };
}

function httpFailure(status, data) {
  return {
    isAxiosError: true,
    config: {
      url: '/api/accounts/me',
      headers: new AxiosHeaders({ Authorization: 'Bearer fixture-access' }),
    },
    response: { status, data },
  };
}

test('an offline API request rejects with NETWORK_ERROR and preserves login', async () => {
  const app = await interceptorFixture(() => assert.fail('Offline response should not rotate tokens'));
  await assert.rejects(app.onFailure({ message: 'Network Error', code: 'ERR_NETWORK' }),
    (error) => error.status === 0 && error.errorCode === 'NETWORK_ERROR');
  assert.equal(app.credentials.refreshToken, 'fixture-refresh');
  assert.deepEqual(app.expirations, []);
});

test('a 503 from a regular API is passed to the caller without expiring login', async () => {
  const app = await interceptorFixture(() => assert.fail('A regular 503 should not rotate tokens'));
  const expected = { status: 503, errorCode: 'PAYMENT_UNAVAILABLE', message: 'VietQR tạm thời chưa sẵn sàng' };
  await assert.rejects(app.onFailure(httpFailure(503, expected)), (error) => error === expected);
  assert.equal(app.credentials.accessToken, 'fixture-access');
  assert.deepEqual(app.expirations, []);
});

test('a refresh rejected as unauthorized clears login and signals expiry', async () => {
  const refreshFailure = httpFailure(401, { errorCode: 'TOKEN_EXPIRED' });
  const app = await interceptorFixture(async () => { throw refreshFailure; });
  await assert.rejects(app.onFailure(httpFailure(401, { errorCode: 'TOKEN_EXPIRED' })),
    (error) => error === refreshFailure);
  assert.equal(app.credentials.refreshToken, null);
  assert.deepEqual(app.expirations, ['TOKEN_EXPIRED']);
});

test('a transient 503 on refresh preserves login for recovery after a backend interruption', async () => {
  const refreshFailure = httpFailure(503, { errorCode: 'INTERNAL_ERROR' });
  const app = await interceptorFixture(async () => { throw refreshFailure; });
  await assert.rejects(app.onFailure(httpFailure(401, { errorCode: 'TOKEN_EXPIRED' })),
    (error) => error === refreshFailure);
  assert.equal(app.credentials.refreshToken, 'fixture-refresh', 'A temporary outage does not invalidate the refresh token');
  assert.deepEqual(app.expirations, []);
});

async function qrFixture(notifyTransferred, navigator = {}) {
  const react = hooks();
  const { App, messages } = noticeLog();
  const { QrPaymentModal } = await load('../src/features/customer/components/QrPaymentModal.tsx', {
    react: { default: React, useState: react.useState },
    'react/jsx-runtime': jsxRuntime,
    antd: { Modal: 'test-modal', Button: 'test-button', Tag: 'span', App },
    'lucide-react': icons('QrCode CheckCircle2 ShieldCheck Copy'),
    '@/api/orderApi': { orderApi: { notifyTransferred } },
  }, { navigator });
  let paid = 0;
  const props = {
    isOpen: true,
    onClose: () => assert.fail('A rejected request should not close the QR modal'),
    order: { id: 42, totalAmount: 20000 },
    vietQr: { qrUrl: 'https://example.invalid/test.svg', bankId: 'TESTBANK', accountNo: 'STAGING001', content: 'ORDER CYBERNET 42' },
    onConfirmPaid: () => { paid++; },
  };
  return { messages, get paid() { return paid; }, render: () => react.render(QrPaymentModal, props) };
}

test('a payment-notification rejection leaves QR open and the action reusable', async () => {
  let calls = 0;
  const app = await qrFixture(async (id) => {
    assert.equal(id, 42);
    calls++;
    if (calls === 1) throw { status: 409, errorCode: 'CONFLICT', message: 'Trạng thái đơn đã thay đổi' };
  });
  const confirm = () => elementWith(app.render(), (node) => node.type === 'test-button').props;
  await confirm().onClick();
  assert.equal(app.paid, 0);
  assert.deepEqual(app.messages.error, ['Trạng thái đơn đã thay đổi']);
  assert.equal(app.render().props.open, true);
  assert.equal(confirm().loading, false);

  await confirm().onClick();
  assert.equal(calls, 2);
  assert.equal(app.paid, 1);
  assert.equal(app.messages.success.length, 1);
});

test('a missing Clipboard API on HTTP LAN leaves QR controls usable', async () => {
  const app = await qrFixture(() => assert.fail('Copy must not notify payment'));
  const copy = elementWith(app.render(), (node) => node.props.title === 'Sao chép nội dung');
  assert.doesNotThrow(() => copy.props.onClick(), 'Unsupported Clipboard API must have a fallback');
  assert.equal(app.render().props.open, true);
});

test('a failed page route renders recovery controls and can request a reload', async () => {
  let reloads = 0;
  const { RouteErrorBoundary } = await load('../src/components/common/ErrorBoundary.tsx', {
    react: { Component: React.Component },
    'react/jsx-runtime': jsxRuntime,
    'react-router-dom': {
      useRouteError: () => new Error('Failed to fetch dynamically imported module'),
      useNavigate: () => () => {},
    },
    antd: { Button: 'button' },
    'lucide-react': icons('AlertOctagon RotateCcw Home'),
  }, { Error, window: { location: { reload() { reloads++; } } } });
  const fallback = RouteErrorBoundary();
  const html = renderToStaticMarkup(fallback);
  assert.match(html, /Đã xảy ra lỗi tải trang/);
  const retry = elementWith(fallback, (node) => node.type === 'button' && node.props.children === 'TẢI LẠI TRANG');
  retry.props.onClick();
  assert.equal(reloads, 1);
});

function checkoutWindow() {
  const entries = new Map();
  return Object.assign(new EventTarget(), {
    sessionStorage: {
      getItem: (key) => entries.get(key) ?? null,
      setItem: (key, value) => entries.set(key, value),
      removeItem: (key) => entries.delete(key),
    },
  });
}

async function cartFixture(createOrder, generateVietQR, findOrders = () => [], options = {}) {
  const react = hooks();
  const { App, messages } = noticeLog();
  const successes = [];
  const contents = options.contents ?? [{ item: { id: 3, name: 'Món thử', price: 20000 }, quantity: 1 }];
  const cart = {
    items: contents, paymentMethod: options.paymentMethod ?? 'QR',
    getTotalAmount: () => 20000, getTotalCount: () => contents.length,
    updateQuantity() {}, removeItem() {}, setPaymentMethod() {}, clearCart() { contents.length = 0; },
    setIsOpen(open) { cart.isOpen = open; },
  };
  const auth = {
    user: { id: options.accountId ?? 42 },
    sessionId: options.sessionId ?? null,
    computerCode: options.computerCode ?? 'PC-DEMO',
  };
  const useAuthStore = Object.assign((selector) => selector(auth), { getState: () => auth });
  const useCartStore = Object.assign(() => cart, { getState: () => cart });
  const window = options.window ?? checkoutWindow();
  const checkout = await load('../src/features/customer/hooks/usePendingCheckout.ts', {
    react: { useSyncExternalStore: (_subscribe, getSnapshot) => getSnapshot() },
  }, { window, crypto: webcrypto, Event });
  const { orderApi } = await load('../src/api/orderApi.ts', {
    './axiosClient': { axiosClient: {
      post(path, body, options) {
        assert.equal(path, '/api/orders');
        return createOrder(body, options);
      },
      async get(path) {
        if (path === '/api/orders/my-orders') return { content: findOrders() };
        const payment = /^\/api\/orders\/(\d+)\/vietqr$/.exec(path);
        assert.ok(payment, 'Unexpected GET ' + path);
        return generateVietQR(Number(payment[1]));
      },
    } },
  });
  const { CartDrawer } = await load('../src/features/customer/components/CartDrawer.tsx', {
    react: { default: React, useState: react.useState, useRef: react.useRef },
    'react/jsx-runtime': jsxRuntime,
    antd: { Drawer: 'test-drawer', Button: 'test-checkout', Divider: 'hr', App },
    'lucide-react': icons('ShoppingBag Trash2 Plus Minus Coins QrCode ArrowRight UtensilsCrossed'),
    '@/store/cartStore': { useCartStore },
    '@/store/authStore': { useAuthStore },
    '@/api/orderApi': { orderApi },
    '../hooks/usePendingCheckout': checkout,
  });
  const { FloatingCartButton } = await load('../src/features/customer/components/FloatingCartButton.tsx', {
    react: { default: React },
    'react/jsx-runtime': jsxRuntime,
    antd: { Badge: 'test-badge' },
    'lucide-react': icons('ShoppingBag'),
    '@/store/cartStore': { useCartStore },
    '@/store/authStore': { useAuthStore },
    '../hooks/usePendingCheckout': checkout,
  });
  let closes = 0;
  const render = () => react.render(CartDrawer, {
    isOpen: true, onClose: () => { closes++; }, onOrderSuccess: (order, qr) => successes.push({ order, qr }),
  });
  return { contents, cart, messages, successes, FloatingCartButton, get closes() { return closes; },
    checkout: () => elementWith(render(), (node) => node.type === 'test-checkout' && node.props.type === 'primary').props,
    editRejected: () => elementWith(render(), (node) => node.type === 'test-checkout' && node.props.children === 'Sửa giỏ hàng').props,
  };
}

test('checkout keeps an already-created QR order when the VietQR link API is unavailable', async () => {
  const order = { id: 17, status: 'PENDING_PAYMENT', paymentMethod: 'QR' };
  const app = await cartFixture(async () => order, async (id) => {
    assert.equal(id, order.id);
    throw { status: 503, errorCode: 'PAYMENT_UNAVAILABLE' };
  });
  await app.checkout().onClick();
  assert.equal(app.closes, 1);
  assert.equal(app.contents.length, 0);
  assert.deepEqual(app.successes, [{ order, qr: null }]);
  assert.equal(app.messages.warning.length, 1);
});

test('retrying customer checkout after a lost create response does not create a second order', async () => {
  const committed = [];
  const byKey = new Map();
  const app = await cartFixture(async (request, options) => {
    assert.equal(request.computerCode, 'PC-DEMO');
    assert.equal(request.items[0].itemId, 3);
    const key = new AxiosHeaders(options?.headers).get('Idempotency-Key');
    if (key && byKey.has(key)) return byKey.get(key);
    const order = { id: committed.length + 1, status: 'PENDING_PAYMENT', paymentMethod: request.paymentMethod };
    committed.push(order);
    if (key) byKey.set(key, order);
    if (committed.length === 1) throw { status: 0, errorCode: 'NETWORK_ERROR', message: 'Response lost after save' };
    return order;
  }, async () => ({}), () => committed);
  await app.checkout().onClick();
  assert.equal(app.closes, 0);
  assert.equal(app.checkout().disabled, false);
  assert.equal(app.contents.length, 1);
  assert.equal(app.messages.error.length, 1);

  await app.checkout().onClick();
  assert.equal(committed.length, 1, 'A user retry should reconcile the existing order');
});

test('checkout restores the original request and key after reload only for the same account', async () => {
  const window = checkoutWindow();
  const requests = [];
  const order = { id: 18, paymentMethod: 'CASH', status: 'PENDING_PAYMENT' };
  const createOrder = async (request, options) => {
    requests.push({
      request: JSON.parse(JSON.stringify(request)),
      key: new AxiosHeaders(options?.headers).get('Idempotency-Key'),
    });
    if (requests.length === 1) throw { status: 503, message: 'Lost after the server saved the order' };
    return order;
  };
  const generateQR = () => assert.fail('A cash order cannot open VietQR');
  const before = await cartFixture(createOrder, generateQR, undefined, {
    window, sessionId: 15, paymentMethod: 'CASH',
  });
  await before.checkout().onClick();
  assert.match(requests[0].key, /^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/);

  const otherAccount = await cartFixture(createOrder, generateQR, undefined, { window, accountId: 99, contents: [] });
  assert.equal(otherAccount.FloatingCartButton(), null);

  const reloaded = await cartFixture(createOrder, generateQR, undefined, {
    window, sessionId: 20, computerCode: 'PC-NEXT', contents: [],
  });
  const openPending = elementWith(reloaded.FloatingCartButton(), (node) => node.type === 'button');
  assert.equal(openPending.props['aria-label'], 'Mở lượt đặt đang chờ');
  openPending.props.onClick();
  assert.equal(reloaded.cart.isOpen, true);
  assert.equal(reloaded.checkout().disabled, false);
  await reloaded.checkout().onClick();

  assert.deepEqual(requests, [requests[0], requests[0]]);
  assert.deepEqual(requests[1].request, {
    sessionId: 15, computerCode: 'PC-DEMO', paymentMethod: 'CASH', items: [{ itemId: 3, quantity: 1 }],
  });
  assert.deepEqual(reloaded.successes, [{ order, qr: null }]);
  assert.equal(reloaded.FloatingCartButton(), null);
});

test('checkout reconciles a confirmed QR order and keeps edits for a new checkout', async () => {
  const requests = [];
  const confirmed = { id: 19, paymentMethod: 'QR', status: 'CONFIRMED' };
  const newOrder = { id: 20, paymentMethod: 'CASH', status: 'PENDING_PAYMENT' };
  const app = await cartFixture(async (request, options) => {
    requests.push({
      request: JSON.parse(JSON.stringify(request)),
      key: new AxiosHeaders(options?.headers).get('Idempotency-Key'),
    });
    if (requests.length === 1) throw { status: 0, errorCode: 'NETWORK_ERROR' };
    return requests.length === 2 ? confirmed : newOrder;
  }, () => assert.fail('Only an order still payable by QR can open VietQR'));
  await app.checkout().onClick();

  app.contents[0].quantity = 2;
  app.cart.paymentMethod = 'CASH';
  await app.checkout().onClick();
  assert.deepEqual(requests[1], requests[0]);
  assert.equal(app.contents[0].quantity, 2);
  assert.deepEqual(app.successes, [{ order: confirmed, qr: null }]);

  await app.checkout().onClick();
  assert.notEqual(requests[2].key, requests[0].key);
  assert.deepEqual(requests[2].request, {
    computerCode: 'PC-DEMO', paymentMethod: 'CASH', items: [{ itemId: 3, quantity: 2 }],
  });
  assert.deepEqual(app.successes[1], { order: newOrder, qr: null });
  assert.equal(app.contents.length, 0);
});

test('checkout retries a rejected request with the same key until the customer chooses to edit', async () => {
  const sent = [];
  const order = { id: 21, paymentMethod: 'CASH', status: 'PENDING_PAYMENT' };
  const createOrder = async (request, options) => {
    sent.push({
      key: new AxiosHeaders(options?.headers).get('Idempotency-Key'),
      quantity: request.items[0].quantity,
    });
    if (sent.length === 1 || sent.length === 3) throw { status: 400, errorCode: 'ORDER_OUT_OF_STOCK' };
    if (sent.length === 2) throw { status: 503, message: 'Response lost during retry' };
    return order;
  };
  const generateQR = () => assert.fail('A cash order cannot open VietQR');
  const options = { window: checkoutWindow(), paymentMethod: 'CASH' };
  const initial = await cartFixture(createOrder, generateQR, undefined, options);
  await initial.checkout().onClick();

  const app = await cartFixture(createOrder, generateQR, undefined, options);
  assert.equal(app.contents[0].quantity, 1);
  assert.equal(app.editRejected().disabled, false);

  await app.checkout().onClick();
  assert.deepEqual(sent[1], sent[0]);
  assert.throws(() => app.editRejected(), /Required control is missing/);

  await app.checkout().onClick();
  assert.deepEqual(sent[2], sent[0]);
  app.editRejected().onClick();
  app.contents[0].quantity = 2;
  await app.checkout().onClick();
  assert.equal(sent.length, 4);
  assert.notEqual(sent[3].key, sent[0].key);
  assert.equal(sent[3].quantity, 2);
  assert.deepEqual(app.successes, [{ order, qr: null }]);
});

test('checkout treats a 4xx as rejected except 401, 408 and 429', async () => {
  const { isRejectedCheckoutStatus } = await load('../src/features/customer/hooks/usePendingCheckout.ts', {
    react: { useSyncExternalStore: (_subscribe, getSnapshot) => getSnapshot() },
  }, { window: checkoutWindow(), crypto: webcrypto, Event });
  for (const status of [400, 403, 404, 405, 409, 415, 422, 499]) {
    assert.equal(isRejectedCheckoutStatus(status), true, `${status} should be rejected`);
  }
  for (const status of [401, 408, 429, 500, 502, 503, 504, 0, 399, 200, undefined, null, '405']) {
    assert.equal(isRejectedCheckoutStatus(status), false, `${String(status)} should keep the attempt`);
  }
});

for (const failure of [
  { status: 405, errorCode: 'METHOD_NOT_ALLOWED' },
  { status: 415, errorCode: 'UNSUPPORTED_MEDIA_TYPE' },
]) {
  test(`checkout offers an edit after a ${failure.status} instead of resending forever`, async () => {
    const keys = [];
    const app = await cartFixture(async (_request, options) => {
      keys.push(new AxiosHeaders(options?.headers).get('Idempotency-Key'));
      throw failure;
    }, () => assert.fail('A rejected checkout cannot open VietQR'), undefined, { paymentMethod: 'CASH' });
    await app.checkout().onClick();
    assert.equal(keys.length, 1);
    assert.equal(app.editRejected().disabled, false);
    app.editRejected().onClick();
    assert.throws(() => app.editRejected(), /Required control is missing/);
  });
}

for (const failure of [
  { status: 401, errorCode: 'UNAUTHORIZED' },
  { status: 408, errorCode: 'REQUEST_TIMEOUT' },
  { status: 429, errorCode: 'RATE_LIMITED' },
  { status: 500, errorCode: 'INTERNAL_ERROR' },
  { status: 503, errorCode: 'SERVICE_UNAVAILABLE' },
  { status: 0, errorCode: 'NETWORK_ERROR' },
]) {
  test(`checkout keeps the attempt and its key after a ${failure.status}`, async () => {
    const keys = [];
    const order = { id: 30, paymentMethod: 'CASH', status: 'PENDING_PAYMENT' };
    const app = await cartFixture(async (_request, options) => {
      keys.push(new AxiosHeaders(options?.headers).get('Idempotency-Key'));
      if (keys.length === 1) throw failure;
      return order;
    }, () => assert.fail('A cash order cannot open VietQR'), undefined, { paymentMethod: 'CASH' });
    await app.checkout().onClick();
    assert.throws(() => app.editRejected(), /Required control is missing/);
    assert.equal(app.closes, 0);

    await app.checkout().onClick();
    assert.equal(keys.length, 2);
    assert.equal(keys[1], keys[0]);
    assert.deepEqual(app.successes, [{ order, qr: null }]);
  });
}
