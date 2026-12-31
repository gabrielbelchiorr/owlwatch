import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook } from '@testing-library/react';
import type { ReactNode } from 'react';
import { afterEach, expect, it, vi } from 'vitest';
import { useLiveRefresh } from './common';

class FakeStream {
  static CLOSED = 2;
  static all: FakeStream[] = [];
  readyState = 0;
  onopen = () => {};
  onerror = () => {};
  addEventListener = vi.fn();
  close = vi.fn();
  constructor() {
    FakeStream.all.push(this);
  }
}

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

it('reabre o stream recusado pelo servidor e para de tentar ao sair da tela', () => {
  vi.useFakeTimers();
  vi.stubGlobal('EventSource', FakeStream);
  const client = new QueryClient();
  const { result, unmount } = renderHook(useLiveRefresh, {
    wrapper: ({ children }: { children: ReactNode }) => (
      <QueryClientProvider client={client}>{children}</QueryClientProvider>
    ),
  });
  const refuse = () =>
    act(() => {
      const stream = FakeStream.all.at(-1)!;
      stream.readyState = FakeStream.CLOSED;
      stream.onerror();
    });

  refuse();
  expect(result.current).toBe(false);
  act(() => void vi.advanceTimersByTime(5000));
  expect(FakeStream.all).toHaveLength(2);
  act(() => FakeStream.all[1].onopen());
  expect(result.current).toBe(true);

  refuse();
  unmount();
  vi.advanceTimersByTime(60000);
  expect(FakeStream.all).toHaveLength(2);
});
