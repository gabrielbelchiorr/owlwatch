import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { AccessAction } from './PublicPages';
import { ServiceDetail } from './Services';
import { duration } from './common';
import { clearCsrf } from '../../lib/api';
import { report, emptyAvailability } from '../../test/operations-fixtures';

let calls: { path: string; method: string; body: Record<string, unknown> }[];
let accountExists: boolean;

function renderWith(node: React.ReactNode, route = '/', path = '*') {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[route]}>
        <Routes>
          <Route path={path} element={node} />
          <Route path="/services" element={<p>Lista de serviços</p>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  clearCsrf();
  calls = [];
  accountExists = false;
  window.history.replaceState(null, '', '/?action=invite#token=invite-token');
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: string, init?: RequestInit) => {
      const path = String(input).split('?')[0],
        method = init?.method ?? 'GET';
      let data: unknown = {};
      if (path.endsWith('/auth/csrf')) data = { headerName: 'X-CSRF-TOKEN', token: 't' };
      else if (method !== 'GET') {
        calls.push({ path, method, body: init?.body ? JSON.parse(String(init.body)) : {} });
        if (path === '/api/v1/access/invite/preview')
          data = {
            email: 'nova@example.test',
            role: 'OPERATOR',
            organizationName: 'Equipe Lab',
            accountExists,
          };
        if (method === 'DELETE') return new Response(null, { status: 204 });
      } else if (path.endsWith('/availability')) data = emptyAvailability;
      else if (path.startsWith('/api/v1/reporting/services/')) data = report;
      else if (path.includes('/checks')) data = [];
      return new Response(JSON.stringify(data), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    }),
  );
});
afterEach(() => {
  vi.unstubAllGlobals();
  clearCsrf();
});

it('formats incident response times for people, not as raw seconds', () => {
  expect(duration(null)).toBe('—');
  expect(duration(42)).toBe('42 s');
  expect(duration(12 * 60 + 5)).toBe('12 min');
  expect(duration(3 * 3600 + 5 * 60)).toBe('3 h 05 min');
  expect(duration(50 * 3600)).toBe('2 d 2 h');
});

it('lets an invited person without an account join; the e-mail comes from the token', async () => {
  renderWith(<AccessAction action="invite" />);
  expect(await screen.findByText(/Equipe Lab/)).toBeVisible();
  expect(window.location.hash).toBe('');
  fireEvent.change(screen.getByLabelText('Seu nome'), { target: { value: 'Nova Pessoa' } });
  fireEvent.change(screen.getByLabelText('Senha'), {
    target: { value: 'uma frase longa exclusiva' },
  });
  fireEvent.click(screen.getByRole('button', { name: 'Criar conta e entrar na equipe' }));
  await screen.findByText(/Conta criada/);
  const created = calls.find((c) => c.path === '/api/v1/access/invite');
  expect(created?.body).toEqual({
    token: 'invite-token',
    displayName: 'Nova Pessoa',
    password: 'uma frase longa exclusiva',
  });
});

it('asks existing accounts to sign in and accept instead of creating a duplicate', async () => {
  accountExists = true;
  renderWith(<AccessAction action="invite" />);
  fireEvent.click(await screen.findByRole('button', { name: 'Aceitar com minha conta' }));
  await waitFor(() =>
    expect(calls.some((c) => c.path === '/api/v1/account/accept-invite')).toBe(true),
  );
  expect(screen.queryByLabelText('Senha')).not.toBeInTheDocument();
});

it('confirms the e-mail from the link without requiring a session', async () => {
  window.history.replaceState(null, '', '/?action=verify#token=verify-token');
  renderWith(<AccessAction action="verify" />);
  fireEvent.click(screen.getByRole('button', { name: 'Confirmar e-mail' }));
  await screen.findByText(/E-mail confirmado/);
  expect(calls.find((c) => c.path === '/api/v1/access/verify')?.body).toEqual({
    token: 'verify-token',
  });
});

it('requires an explicit confirmation before deleting a service and shows nothing to non-admins', async () => {
  const view = renderWith(<ServiceDetail canEdit admin />, '/services/service-1', '/services/:id');
  fireEvent.click(await screen.findByRole('button', { name: 'Excluir' }));
  expect(calls.some((c) => c.method === 'DELETE')).toBe(false);
  fireEvent.click(screen.getByRole('button', { name: 'Confirmar exclusão' }));
  await screen.findByText('Lista de serviços');
  expect(calls.find((c) => c.method === 'DELETE')?.path).toBe('/api/v1/services/service-1');
  view.unmount();
  renderWith(<ServiceDetail canEdit />, '/services/service-1', '/services/:id');
  await screen.findByRole('heading', { name: 'Checkout' });
  expect(screen.queryByRole('button', { name: 'Excluir' })).not.toBeInTheDocument();
});
