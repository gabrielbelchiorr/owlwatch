import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, expect, it, vi } from 'vitest';
import type { Service } from '../../lib/operations';
import { ServiceRows } from './ServiceRows';
import { summary } from './Services';

const service = (id: string, status: string) =>
  ({
    id,
    name: `Serviço ${id}`,
    endpoint: `https://${id}.exemplo.com/`,
    environment: 'STAGING',
    enabled: true,
    status,
    lastCheckAt: null,
  }) as Service;

afterEach(() => vi.unstubAllGlobals());

it('mostra o pulso de cada serviço e avisa quando ainda não há checagem', async () => {
  const beat = { serviceId: 'a', latencyMs: 120, outcome: 'HEALTHY' };
  vi.stubGlobal(
    'fetch',
    vi.fn(async () =>
      Response.json([
        { ...beat, checkedAt: '2026-12-31T10:00:00Z' },
        { ...beat, checkedAt: '2026-12-31T10:01:00Z', latencyMs: null, outcome: 'FAILED' },
        { ...beat, checkedAt: '2026-12-31T10:02:00Z', latencyMs: 250 },
      ]),
    ),
  );
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter>
        <ServiceRows services={[service('a', 'UP'), service('b', 'UNKNOWN')]} label="Serviços" />
      </MemoryRouter>
    </QueryClientProvider>,
  );
  expect(screen.queryByText('Aguardando a primeira checagem')).not.toBeInTheDocument();
  expect(
    await screen.findByRole('img', { name: 'Últimas 3 checagens, 1 com falha.' }),
  ).toBeVisible();
  expect(screen.getByText('250 ms')).toBeVisible();
  expect(screen.getByText('Aguardando a primeira checagem')).toBeVisible();
  expect(screen.getByRole('link', { name: 'Serviço a' })).toHaveAttribute('href', '/services/a');
});

it('resume o estado geral pelo que mais pede atenção', () => {
  expect(summary([service('a', 'UP'), service('b', 'DOWN'), service('c', 'DEGRADED')])).toBe(
    '1 serviço fora do ar agora.',
  );
  expect(summary([service('a', 'UP'), service('b', 'UNKNOWN')])).toBe(
    '1 serviço está sem checagem recente.',
  );
  expect(summary([service('a', 'UP')])).toBe('Tudo respondendo normalmente.');
});
