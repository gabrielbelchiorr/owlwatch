import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { afterEach, expect, it, vi } from 'vitest';
import { AuthPage } from './AuthPage';
import { api, ApiError } from '../../lib/api';

afterEach(() => vi.restoreAllMocks());
function setup() {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  render(
    <QueryClientProvider client={client}>
      <AuthPage />
    </QueryClientProvider>,
  );
  return client;
}

it('offers labeled inputs and allows toggling password visibility', () => {
  setup();
  expect(screen.getByLabelText('E-mail')).toHaveAttribute('type', 'email');
  expect(screen.getByLabelText('Senha')).toHaveAttribute('type', 'password');
  fireEvent.click(screen.getByRole('button', { name: 'Mostrar senha' }));
  expect(screen.getByLabelText('Senha')).toHaveAttribute('type', 'text');
});

it('announces invalid credentials and keeps the session unauthenticated', async () => {
  vi.spyOn(api, 'login').mockRejectedValue(new ApiError(401, 'Credenciais inválidas'));
  const client = setup();
  fireEvent.change(screen.getByLabelText('E-mail'), { target: { value: 'user@example.test' } });
  fireEvent.change(screen.getByLabelText('Senha'), { target: { value: 'wrong password' } });
  fireEvent.submit(screen.getByRole('form', { name: 'Entrar' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('E-mail ou senha inválidos');
  expect(client.getQueryData(['session'])).toBeUndefined();
});

it('registers then authenticates and stores only the current user in query cache', async () => {
  const me = {
    id: 'user',
    displayName: 'Gabriel',
    email: 'user@example.test',
    organizationId: 'org',
    organizationName: 'Team',
    role: 'ADMIN' as const,
  };
  const register = vi.spyOn(api, 'register').mockResolvedValue({});
  vi.spyOn(api, 'login').mockResolvedValue();
  vi.spyOn(api, 'me').mockResolvedValue(me);
  const client = setup();
  fireEvent.click(screen.getByRole('button', { name: 'Criar workspace' }));
  fireEvent.change(screen.getByLabelText('Seu nome'), { target: { value: 'Gabriel' } });
  fireEvent.change(screen.getByLabelText('Organização'), { target: { value: 'Team' } });
  fireEvent.change(screen.getByLabelText('E-mail'), { target: { value: 'user@example.test' } });
  fireEvent.change(screen.getByLabelText('Senha'), {
    target: { value: 'an exclusive test passphrase' },
  });
  fireEvent.submit(screen.getByRole('form', { name: 'Criar conta' }));
  await waitFor(() => expect(client.getQueryData(['session'])).toEqual(me));
  expect(register).toHaveBeenCalledTimes(1);
});
