import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, expect, it, vi } from 'vitest';
import { App } from './App';
import { api } from './lib/api';

afterEach(() => vi.restoreAllMocks());

it('logout updates the mounted session observer and removes private query data', async () => {
  vi.spyOn(api, 'health').mockResolvedValue({ status: 'UP' });
  vi.spyOn(api, 'logout').mockResolvedValue();
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, staleTime: Infinity } },
  });
  client.setQueryData(['session'], {
    id: 'user',
    displayName: 'Gabriel',
    email: 'demo@example.test',
    organizationId: 'org',
    organizationName: 'Interview Lab',
    role: 'ADMIN',
  });
  client.setQueryData(['audit', 0], { items: ['private activity'] });
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={['/overview']}>
        <App />
      </MemoryRouter>
    </QueryClientProvider>,
  );
  expect(screen.getByRole('heading', { name: 'Sua operação, em perspectiva.' })).toBeVisible();
  fireEvent.click(screen.getByRole('button', { name: 'Sair da conta' }));
  expect(await screen.findByRole('heading', { name: 'Bom ter você por aqui.' })).toBeVisible();
  await waitFor(() => expect(client.getQueryData(['audit', 0])).toBeUndefined());
  expect(client.getQueryData(['session'])).toBeNull();
});
