import { afterEach, describe, expect, it, vi } from 'vitest';
import { api, ApiError, clearCsrf, request } from './api';

afterEach(() => {
  vi.unstubAllGlobals();
  clearCsrf();
});
const json = (data: unknown, status = 200) =>
  new Response(JSON.stringify(data), { status, headers: { 'Content-Type': 'application/json' } });

describe('API session client', () => {
  it('obtains CSRF before mutation, sends same-origin credentials and clears it after login', async () => {
    const fetch = vi
      .fn()
      .mockResolvedValueOnce(json({ headerName: 'X-CSRF-TOKEN', token: 'first' }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(json({ headerName: 'X-CSRF-TOKEN', token: 'second' }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    vi.stubGlobal('fetch', fetch);
    await api.login('user@example.test', 'long exclusive passphrase');
    await api.logout();
    expect(fetch.mock.calls[1][1].headers.get('X-CSRF-TOKEN')).toBe('first');
    expect(fetch.mock.calls[1][1].credentials).toBe('same-origin');
    expect(fetch.mock.calls[3][1].headers.get('X-CSRF-TOKEN')).toBe('second');
    expect(fetch.mock.calls[0][0]).toBe('/api/v1/auth/csrf');
  });
  it('preserves a useful error and correlation ID without retrying mutations', async () => {
    const fetch = vi.fn().mockResolvedValue(
      new Response(JSON.stringify({ title: 'Acesso negado' }), {
        status: 403,
        headers: { 'X-Correlation-ID': 'request-test' },
      }),
    );
    vi.stubGlobal('fetch', fetch);
    await expect(request('/api/v1/audit')).rejects.toMatchObject({
      status: 403,
      message: 'Acesso negado',
      correlationId: 'request-test',
    });
    expect(fetch).toHaveBeenCalledTimes(1);
  });
  it('maps a network failure to a retryable user message', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('network')));
    await expect(api.me()).rejects.toBeInstanceOf(ApiError);
  });
});
