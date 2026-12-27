import { test } from 'node:test';
import assert from 'node:assert/strict';
import { webcrypto } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { SourceTextModule, SyntheticModule, createContext } from 'node:vm';
import ts from 'typescript';

const source = readFileSync(new URL('../src/features/staff/hooks/useTimePurchaseSale.ts', import.meta.url), 'utf8');
const { outputText } = ts.transpileModule(source, { compilerOptions: {
  module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022,
} });
const cashier = 4;
const draft = { accountId: 8, minutes: 60, amount: 10000, paymentMethod: 'CASH' };

// Pure helpers the hook may import are loaded from source instead of being mocked.
const realModules = { '@/utils/vndAmount': '../src/utils/vndAmount.ts' };
async function loadRealModule(path) {
  const code = ts.transpileModule(readFileSync(new URL(path, import.meta.url), 'utf8'), { compilerOptions: {
    module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022,
  } }).outputText;
  return import('data:text/javascript,' + encodeURIComponent(code));
}

async function fixture() {
  const store = new Map();
  const window = Object.assign(new EventTarget(), {
    sessionStorage: {
      getItem: (key) => store.get(key) ?? null,
      setItem: (key, value) => store.set(key, value),
      removeItem: (key) => store.delete(key),
    },
  });
  const context = createContext({ window, crypto: webcrypto, Event });
  const purchases = new Map();
  const requests = [];
  let nextId = 1;
  let credits = 0;
  let dropCreate = false;
  let dropConfirm = false;
  let dropRead = false;
  let dropQr = false;
  let failCancel = false;

  const timePurchaseApi = {
    async createTimePurchase(data, key) {
      requests.push(['create', key]);
      if (!purchases.has(key)) {
        purchases.set(key, { ...data, id: nextId++, status: 'PENDING_PAYMENT' });
      }
      if (dropCreate) throw new Error('Response lost after creating');
      return purchases.get(key);
    },
    async confirmTimePurchase(id) {
      requests.push(['confirm', id]);
      const [key, purchase] = [...purchases.entries()].find(([, value]) => value.id === id);
      assert.equal(purchase.status, 'PENDING_PAYMENT');
      credits += purchase.minutes;
      const receipt = { ...purchase, status: 'CONFIRMED', appliedMachineMinutes: 30, appliedSessionId: 2 };
      purchases.set(key, receipt);
      if (dropConfirm) throw new Error('Response lost after confirming');
      return receipt;
    },
    async getTimePurchaseById(id) {
      requests.push(['read', id]);
      if (dropRead) throw new Error('Reconciliation unavailable');
      return [...purchases.values()].find((value) => value.id === id);
    },
    async cancelTimePurchase(id) {
      requests.push(['cancel', id]);
      if (failCancel) throw new Error('Cancel request failed before reaching the server');
      const [key, purchase] = [...purchases.entries()].find(([, value]) => value.id === id);
      assert.equal(purchase.status, 'PENDING_PAYMENT');
      const canceled = { ...purchase, status: 'CANCELLED' };
      purchases.set(key, canceled);
      return canceled;
    },
  };
  const orderApi = {
    async generateTimePurchaseVietQR(id) {
      requests.push(['qr', id]);
      if (dropQr) throw new Error('QR generation unavailable');
      return { content: `NAPGIO ${id}` };
    },
  };
  const mocks = {
    react: { useSyncExternalStore: (_subscribe, getSnapshot) => getSnapshot() },
    '@/api/orderApi': { orderApi },
    '@/api/timePurchaseApi': { timePurchaseApi },
    '@/utils/accountQueries': { invalidateAccountQueries: () => Promise.resolve() },
  };
  const module = new SourceTextModule(outputText, { context });
  await module.link(async (name) => {
    const exports = name in realModules ? await loadRealModule(realModules[name]) : mocks[name];
    return new SyntheticModule(Object.keys(exports), function () {
      for (const [key, value] of Object.entries(exports)) this.setExport(key, value);
    }, { context });
  });
  await module.evaluate();
  return {
    ...Object.fromEntries(Object.keys(module.namespace).map((key) => [key, module.namespace[key]])),
    purchases, requests,
    credits: () => credits,
    faults: (options) => ({
      dropCreate = false, dropConfirm = false, dropRead = false, dropQr = false, failCancel = false,
    } = options),
  };
}

// The pending QR deposit a registration creates: no Idempotency-Key and no saved sale attempt.
function registrationDeposit(pos) {
  const deposit = { accountId: 9, minutes: 120, amount: 20000, paymentMethod: 'QR', id: 41, status: 'PENDING_PAYMENT' };
  pos.purchases.set('registration-41', deposit);
  return deposit.id;
}

test('a lost create response reuses the saved UUID and original sale details', async () => {
  const pos = await fixture();
  pos.faults({ dropCreate: true });
  await assert.rejects(pos.submitTimePurchaseSale(cashier, draft), /Response lost after creating/);
  const attempt = pos.usePendingTimePurchase(cashier);
  assert.match(attempt.key, /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
  assert.equal(pos.usePendingTimePurchase(cashier + 1), null);

  pos.faults({});
  const { purchase } = await pos.submitTimePurchaseSale(cashier, { ...draft, accountId: 99 }, attempt.key);
  assert.equal(purchase.accountId, draft.accountId);
  assert.equal(pos.purchases.size, 1);
  assert.equal(pos.credits(), 60);
  assert.equal(pos.usePendingTimePurchase(cashier), null);
  assert.equal(pos.requests[0][1], pos.requests[1][1]);

  await pos.submitTimePurchaseSale(cashier, draft);
  assert.equal(pos.purchases.size, 2);
});

test('a fractional amount is rejected before a sale attempt is saved or sent', async () => {
  const pos = await fixture();
  for (const paymentMethod of ['CASH', 'QR']) {
    await assert.rejects(pos.submitTimePurchaseSale(cashier, { ...draft, amount: 10000.5, paymentMethod }), /số nguyên/);
  }
  assert.equal(pos.usePendingTimePurchase(cashier), null);
  assert.deepEqual(pos.requests, []);
  assert.equal(pos.purchases.size, 0);
});

test('if confirmation commits before the response is lost, reconciliation returns the server receipt', async () => {
  const pos = await fixture();
  pos.faults({ dropConfirm: true });
  const { purchase } = await pos.submitTimePurchaseSale(cashier, draft);
  assert.equal(purchase.status, 'CONFIRMED');
  assert.equal(purchase.appliedMachineMinutes, 30);
  assert.equal(pos.purchases.size, 1);
  assert.equal(pos.credits(), 60);
  assert.deepEqual(pos.requests.map(([step]) => step), ['create', 'confirm', 'read']);
});

test('a repeated attempt recovers a confirmed sale even if the first reconciliation failed', async () => {
  const pos = await fixture();
  pos.faults({ dropConfirm: true, dropRead: true });
  await assert.rejects(pos.submitTimePurchaseSale(cashier, draft), /Response lost after confirming/);
  const attempt = pos.usePendingTimePurchase(cashier);
  const { purchase } = await pos.submitTimePurchaseSale(cashier, draft, attempt.key);
  assert.equal(purchase.status, 'CONFIRMED');
  assert.equal(pos.purchases.size, 1);
  assert.equal(pos.credits(), 60);
  assert.deepEqual(pos.requests.map(([step]) => step), ['create', 'confirm', 'read', 'create']);
});

test('QR generation can be retried against the original stored purchase', async () => {
  const pos = await fixture();
  const qrDraft = { ...draft, paymentMethod: 'QR' };
  pos.faults({ dropQr: true });
  await assert.rejects(pos.submitTimePurchaseSale(cashier, qrDraft), /QR generation unavailable/);
  const attempt = pos.usePendingTimePurchase(cashier);
  pos.faults({});
  const { purchase, qr } = await pos.submitTimePurchaseSale(cashier, qrDraft, attempt.key);
  assert.equal(qr.content, `NAPGIO ${purchase.id}`);
  assert.equal(pos.purchases.size, 1);
  assert.equal(pos.credits(), 0);
  assert.deepEqual(pos.requests.filter(([step]) => step === 'qr').map(([, id]) => id), [purchase.id, purchase.id]);
});

test('a displayed QR stays recoverable until the cashier parks it or finishes the sale', async () => {
  const pos = await fixture();
  const qrDraft = { ...draft, paymentMethod: 'QR' };
  const first = await pos.submitTimePurchaseSale(cashier, qrDraft);
  const pending = pos.usePendingTimePurchase(cashier);
  const reopened = await pos.submitTimePurchaseSale(cashier, qrDraft, pending.key);
  assert.equal(reopened.purchase.id, first.purchase.id);
  assert.equal(pos.purchases.size, 1);

  pos.finishTimePurchaseSale(cashier, first.operationKey);
  assert.equal(pos.usePendingTimePurchase(cashier), null);
  pos.faults({ dropCreate: true });
  await assert.rejects(pos.submitTimePurchaseSale(cashier, qrDraft), /Response lost after creating/);
  const next = pos.usePendingTimePurchase(cashier);
  pos.finishTimePurchaseSale(cashier, first.operationKey);
  assert.equal(pos.usePendingTimePurchase(cashier).key, next.key);
});

test('cancel reconciles a lost create response without crediting the pending sale', async () => {
  const pos = await fixture();
  pos.faults({ dropCreate: true });
  await assert.rejects(pos.submitTimePurchaseSale(cashier, draft), /Response lost after creating/);
  const attempt = pos.usePendingTimePurchase(cashier);
  pos.faults({});

  const canceled = await pos.cancelTimePurchaseSale(cashier, attempt.key);
  assert.equal(canceled.status, 'CANCELLED');
  assert.equal(pos.usePendingTimePurchase(cashier), null);
  assert.equal(pos.purchases.size, 1);
  assert.equal(pos.credits(), 0);
  assert.deepEqual(pos.requests.map(([step]) => step), ['create', 'create', 'cancel']);
});

test('cancel reports a sale that had already committed without canceling it', async () => {
  const pos = await fixture();
  pos.faults({ dropConfirm: true, dropRead: true });
  await assert.rejects(pos.submitTimePurchaseSale(cashier, draft), /Response lost after confirming/);
  const attempt = pos.usePendingTimePurchase(cashier);
  const current = await pos.cancelTimePurchaseSale(cashier, attempt.key);
  assert.equal(current.status, 'CONFIRMED');
  assert.equal(pos.usePendingTimePurchase(cashier), null);
  assert.equal(pos.credits(), 60);
  assert.deepEqual(pos.requests.map(([step]) => step), ['create', 'confirm', 'read', 'create']);
});

test('a pending registration deposit is cancelled without crediting it', async () => {
  const pos = await fixture();
  const id = registrationDeposit(pos);
  const canceled = await pos.cancelTimePurchaseWithRecovery(id);
  assert.equal(canceled.status, 'CANCELLED');
  assert.equal(pos.credits(), 0);
  assert.deepEqual(pos.requests, [['cancel', id]]);
});

test('a cancel that loses to a confirmation returns the confirmed deposit, credited once', async () => {
  const pos = await fixture();
  const id = registrationDeposit(pos);
  await pos.confirmTimePurchaseWithRecovery(id); // another cashier saw the money first
  const current = await pos.cancelTimePurchaseWithRecovery(id);
  assert.equal(current.status, 'CONFIRMED');
  assert.equal(pos.credits(), 120);
  assert.deepEqual(pos.requests.map(([step]) => step), ['confirm', 'cancel', 'read']);
});

test('a cancel that fails while the deposit is still pending is reported, not hidden', async () => {
  const pos = await fixture();
  const id = registrationDeposit(pos);
  pos.faults({ failCancel: true });
  await assert.rejects(pos.cancelTimePurchaseWithRecovery(id), /Cancel request failed/);
  assert.equal(pos.purchases.get('registration-41').status, 'PENDING_PAYMENT');
  assert.equal(pos.credits(), 0);
  assert.deepEqual(pos.requests.map(([step]) => step), ['cancel', 'read']);
});
