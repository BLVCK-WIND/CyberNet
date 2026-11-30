import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { SourceTextModule, SyntheticModule } from 'node:vm';
import ts from 'typescript';

async function load(relativePath, dependencies) {
  const source = readFileSync(new URL(relativePath, import.meta.url), 'utf8');
  const { outputText } = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
  });
  const module = new SourceTextModule(outputText);
  await module.link((name) => {
    const dependency = dependencies[name];
    assert.ok(dependency, `Unexpected dependency: ${name}`);
    return new SyntheticModule(Object.keys(dependency), function () {
      for (const [key, value] of Object.entries(dependency)) this.setExport(key, value);
    });
  });
  await module.evaluate();
  return module.namespace;
}

async function fixture({ failSecondSessionPage = false } = {}) {
  const calls = [];
  const computers = Array.from({ length: 125 }, (_, index) => {
    const id = index + 1;
    return { id, code: `PC-${id}`, zone: id === 125 ? 'VIP' : 'STANDARD',
      status: id <= 104 || id === 125 ? 'IN_USE' : 'AVAILABLE' };
  });
  const sessions = computers.filter((computer) => computer.status === 'IN_USE').map((computer, index) => ({
    id: index + 1, computerId: computer.id, computerCode: computer.id === 125 ? 'OLD-CODE' : computer.code,
    accountName: `Test Customer ${index + 1}`,
  }));
  const axiosClient = {
    async get(uri, { params, signal }) {
      calls.push({ uri, params, signal });
      if (failSecondSessionPage && uri === '/api/sessions' && params.page === 1) {
        throw new Error('Second page unavailable');
      }
      const rows = uri === '/api/computers' ? computers : sessions;
      const offset = params.page * params.size;
      return { content: rows.slice(offset, offset + params.size), totalPages: Math.ceil(rows.length / params.size) };
    },
  };
  const computerApi = await load('../src/api/computerApi.ts', { './axiosClient': { axiosClient } });
  const sessionApi = await load('../src/api/sessionApi.ts', { './axiosClient': { axiosClient } });
  let query;
  let data;
  const { useFloorMap: readFloorMap } = await load('../src/features/staff/hooks/useFloorMap.ts', {
    react: { useMemo: (compute) => compute() },
    '@tanstack/react-query': { useQuery: (options) => { query = options; return { data }; } },
    '@/api/computerApi': computerApi,
    '@/api/sessionApi': sessionApi,
  });
  return { calls, readFloorMap, async fetch(signal) {
    readFloorMap();
    data = await query.queryFn({ signal });
  } };
}

test('floor map reads every page, joins by stable machine id and includes page two in totals', async () => {
  const { calls, fetch, readFloorMap } = await fixture();
  const signal = new AbortController().signal;
  await fetch(signal);
  const { allComputers, computers, stats } = readFloorMap({ zoneFilter: 'vip', searchKeyword: 'customer 105' });
  assert.equal(stats.total, 125);
  assert.equal(stats.availableCount, 20);
  assert.equal(stats.inUseCount, 105);
  assert.equal(stats.zoneCounts.VIP, 1);
  assert.equal(allComputers[123].activeSession, null);
  assert.equal(computers.length, 1);
  assert.equal(computers[0].activeSession.id, 105);
  for (const uri of ['/api/computers', '/api/sessions']) {
    const requests = calls.filter((call) => call.uri === uri);
    assert.deepEqual(requests.map((call) => call.params.page), [0, 1]);
    assert.ok(requests.every((call) => call.params.sort === 'id,asc' && call.params.size === 100));
    assert.ok(requests.every((call) => call.signal === signal));
  }
  assert.ok(calls.filter((call) => call.uri === '/api/sessions').every((call) => call.params.status === 'ACTIVE'));
});

test('a failure on a later page rejects the query instead of returning partial totals', async () => {
  const { fetch } = await fixture({ failSecondSessionPage: true });
  await assert.rejects(fetch(new AbortController().signal), /Second page unavailable/);
});
