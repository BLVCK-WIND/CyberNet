import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createContext, SourceTextModule, SyntheticModule } from 'node:vm';
import React from 'react';
import * as jsxRuntime from 'react/jsx-runtime';
import ts from 'typescript';

// A maintenance toggle must only send the status. It used to send the whole computer, so a screen
// opened before a price change put the old price back.

function transpile(path) {
  return ts.transpileModule(readFileSync(new URL(path, import.meta.url), 'utf8'), {
    compilerOptions: { jsx: ts.JsxEmit.ReactJSX, module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
  }).outputText;
}

async function load(path, mocks) {
  const context = createContext({});
  const module = new SourceTextModule(transpile(path), { context });
  await module.link(async (name) => {
    assert.ok(Object.hasOwn(mocks, name), 'Unexpected module dependency: ' + name);
    const exports = Object.entries(mocks[name]);
    return new SyntheticModule(exports.map(([key]) => key), function () {
      for (const [key, value] of exports) this.setExport(key, value);
    }, { context });
  });
  await module.evaluate();
  return module.namespace;
}

function icons(names) {
  return Object.fromEntries(names.split(' ').map((name) => [name, () => null]));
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
    if (Array.isArray(node)) nodes.push(...node);
    else if (React.isValidElement(node)) {
      if (predicate(node)) return node;
      nodes.push(node.props.children);
    }
  }
  return assert.fail('Required control is missing');
}

// The real API client over a recording transport. JSON copies each body out of the module's own vm context.
async function recordingApi(respond = async () => ({})) {
  const requests = [];
  const record = (method) => (url, body) => {
    requests.push({ method, url, body: JSON.parse(JSON.stringify(body)) });
    return respond();
  };
  const { computerApi } = await load('../src/api/computerApi.ts', {
    './axiosClient': { axiosClient: { put: record('PUT'), patch: record('PATCH'), post: record('POST') } },
  });
  return { computerApi, requests };
}

const machine = { id: 7, code: 'PC-07', pricePerHour: 10000, ipAddress: '10.0.0.7', zone: 'STANDARD', activeSession: null };
// What axiosClient rejects with when the server refuses: the response body itself, so there is no error.response.
const refusal = { status: 400, errorCode: 'ACTIVE_SESSION_EXISTS', message: 'Không thể đổi trạng thái khi máy đang có phiên chơi hoạt động!' };
const useState = (initial) => [typeof initial === 'function' ? initial() : initial, () => {}];

async function drawer(status, respond) {
  const { computerApi, requests } = await recordingApi(respond);
  const errors = [];
  const { ComputerDetailDrawer } = await load('../src/features/staff/components/ComputerDetailDrawer.tsx', {
    react: { default: React, useState },
    'react/jsx-runtime': jsxRuntime,
    antd: {
      Drawer: 'test-drawer', Button: 'test-button', Tag: 'span', Skeleton: 'div', Popconfirm: 'test-popconfirm',
      App: { useApp: () => ({ message: { success() {}, error: (text) => errors.push(text), info() {} } }) },
    },
    'lucide-react': icons('Monitor User Wrench Zap Globe PlayCircle Square ArrowRightLeft CheckCircle2 AlertTriangle History X Phone Coins'),
    dayjs: { default: () => ({ format: () => '' }) },
    '@tanstack/react-query': { useQuery: () => ({ data: undefined, isLoading: false, refetch() {} }) },
    '@/api/sessionApi': { sessionApi: {} },
    '@/api/computerApi': { computerApi },
    '@/components/ui/GlassCard': { GlassCard: 'div' },
    '@/components/common/ZoneBadge': { ZoneBadge: () => null },
    '@/utils/apiError': await load('../src/utils/apiError.ts', {}),
  });
  const view = ComputerDetailDrawer({ open: true, computer: { ...machine, status }, onClose() {} });
  return { view, requests, errors };
}

const button = (label) => (node) => node.type === 'test-button' && textOf(node).includes(label);
const statusOnly = (status) => [{ method: 'PATCH', url: '/api/computers/7/status', body: { status } }];

test('staff send a computer to maintenance without sending its price', async () => {
  const { view, requests } = await drawer('AVAILABLE');
  await find(view, (node) => node.type === 'test-popconfirm').props.onConfirm();
  assert.deepEqual(requests, statusOnly('MAINTENANCE'));
});

test('staff bring a computer back from maintenance without sending its price', async () => {
  const { view, requests } = await drawer('MAINTENANCE');
  await find(view, button('KHÔI PHỤC HOẠT ĐỘNG')).props.onClick();
  assert.deepEqual(requests, statusOnly('AVAILABLE'));
});

test('staff release a computer stuck in use without sending its price', async () => {
  const { view, requests } = await drawer('IN_USE');
  await find(view, button('GIẢI PHÓNG MÁY')).props.onClick();
  assert.deepEqual(requests, statusOnly('AVAILABLE'));
});

test('the staff drawer shows why the server refused a status change', async () => {
  const { view, errors } = await drawer('AVAILABLE', async () => { throw refusal; });
  await find(view, (node) => node.type === 'test-popconfirm').props.onConfirm();
  assert.deepEqual(errors, [refusal.message]);
});

test('the staff drawer keeps its own message when the server gives no reason', async () => {
  const { view, errors } = await drawer('MAINTENANCE', async () => { throw { status: 500 }; });
  await find(view, button('KHÔI PHỤC HOẠT ĐỘNG')).props.onClick();
  assert.deepEqual(errors, ['Cập nhật trạng thái máy thất bại!']);
});

async function adminPage(respond) {
  const { computerApi, requests } = await recordingApi(respond);
  const errors = [];
  const settled = [];
  const Form = Object.assign(() => null, { Item: () => null, useForm: () => [{ resetFields() {}, setFieldsValue() {} }] });
  const { ManageComputersPage } = await load('../src/features/admin/pages/ManageComputersPage.tsx', {
    react: { default: React, useState, useMemo: (compute) => compute() },
    'react/jsx-runtime': jsxRuntime,
    antd: {
      Table: 'test-table', Button: 'test-button', Tag: 'span', Modal: 'test-modal', Form, Input: 'test-input',
      Select: 'test-select', Tooltip: 'test-tooltip',
      App: {
        useApp: () => ({
          message: { success() {}, warning() {}, error: (text) => errors.push(text) },
          modal: { confirm: (config) => config.onOk() },
        }),
      },
    },
    'lucide-react': icons('Monitor Plus RefreshCw Edit3 Trash2 Search Wrench CheckCircle2 Sparkles Wifi Radio'),
    '@tanstack/react-query': {
      useQuery: () => ({ data: undefined, isLoading: false, isFetching: false, refetch() {} }),
      useQueryClient: () => ({ invalidateQueries() {} }),
      useMutation: ({ mutationFn, onSuccess, onError }) => ({
        isPending: false,
        mutate: (variables) => { settled.push(mutationFn(variables).then(onSuccess, onError)); },
      }),
    },
    '@/api/computerApi': { computerApi },
    '@/api/zoneApi': { zoneApi: {} },
    '@/components/common/ZoneBadge': { ZoneBadge: () => null },
    '@/components/common/VndAmountInput': { VndAmountInput: () => null },
    '@/hooks/useDocumentTitle': { useDocumentTitle() {} },
    '@/utils/vndAmount': { vndFormRule: () => ({}), vndFromServer: Number },
    '@/utils/apiError': await load('../src/utils/apiError.ts', {}),
  });
  const table = find(ManageComputersPage({}), (node) => node.type === 'test-table');
  const actions = table.props.columns.find((column) => column.key === 'actions');
  return {
    requests,
    errors,
    async toggle(status) {
      const tooltip = status === 'MAINTENANCE' ? 'Đưa về sẵn sàng' : 'Chuyển sang bảo trì';
      const control = find(actions.render(null, { ...machine, status }), (node) => node.props.title === tooltip);
      control.props.children.props.onClick();
      await Promise.all(settled);
    },
  };
}

test('the admin maintenance toggle does not send the price the list was loaded with', async () => {
  const page = await adminPage(async () => ({ ...machine, status: 'MAINTENANCE' }));
  await page.toggle('AVAILABLE');
  await page.toggle('MAINTENANCE');
  assert.deepEqual(page.requests, [...statusOnly('MAINTENANCE'), ...statusOnly('AVAILABLE')]);
  assert.deepEqual(page.errors, []);
});

test('the admin maintenance toggle shows why the server refused it', async () => {
  const page = await adminPage(async () => { throw refusal; });
  await page.toggle('AVAILABLE');
  assert.deepEqual(page.errors, [refusal.message]);
});
