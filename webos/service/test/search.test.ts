import assert from 'node:assert/strict';
import test from 'node:test';
import { requestSearch } from '../src/innertube';

test('search retries a temporary failure once with unchanged parameters', async () => {
  const params = { query: 'bóng đá', params: 'CAI=' };
  let calls = 0;
  const result = await requestSearch(params, async (endpoint, body) => {
    assert.equal(endpoint, 'search');
    assert.deepEqual(body, params);
    if (++calls === 1) throw new Error('HTTP 503: unavailable');
    return { contents: [] };
  });
  assert.deepEqual(result, { contents: [] });
  assert.equal(calls, 2);
});

test('search never retries rate limits or authorization failures', async () => {
  for (const status of [400, 401, 403, 429]) {
    let calls = 0;
    await assert.rejects(requestSearch({ query: 'abc' }, async () => {
      calls++;
      throw new Error('HTTP ' + status);
    }), new RegExp(String(status)));
    assert.equal(calls, 1);
  }
});
