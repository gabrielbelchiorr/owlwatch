import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter } from 'react-router-dom';
import { address, parseImport, siteUrl } from '../../lib/monitors';
import { clearCsrf } from '../../lib/api';
import { service } from '../../test/operations-fixtures';
import { ImportServices } from './ImportServices';
import { InstantCheck } from './InstantCheck';
import { ServiceEditor } from './ServiceEditor';
import { Services } from './Services';

let calls: { path: string; body: Record<string, unknown> }[];
let answer: (path: string, body: Record<string, unknown>) => [number, unknown];
const show = (component: React.ReactNode) =>
  render(
    <QueryClientProvider
      client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}
    >
      <MemoryRouter>{component}</MemoryRouter>
    </QueryClientProvider>,
  );
const type = (label: string | RegExp, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
const press = (name: string | RegExp) => fireEvent.click(screen.getByRole('button', { name }));

beforeEach(() => {
  clearCsrf();
  localStorage.clear();
  calls = [];
  answer = () => [200, {}];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: string, init?: RequestInit) => {
      const path = String(input).split('?')[0];
      if (path.endsWith('/csrf')) return Response.json({ headerName: 'X-CSRF', token: 't' });
      const body = init?.body ? JSON.parse(String(init.body)) : {};
      if (init?.method) calls.push({ path, body });
      const [status, data] = answer(path, body);
      return Response.json(data, { status });
    }),
  );
});
afterEach(() => vi.unstubAllGlobals());

it('entende endereços como as pessoas digitam e leem', () => {
  expect(siteUrl(' exemplo.com ')).toBe('https://exemplo.com');
  expect(siteUrl('http://exemplo.com')).toBe('http://exemplo.com');
  expect(siteUrl('demo:checkout')).toBe('demo:checkout');
  expect(address('dns://exemplo.com/MX')).toBe('exemplo.com (registro MX)');
  expect(address('tcp://mail.exemplo.com:587')).toBe('mail.exemplo.com:587');
  expect(parseImport('exemplo.com\n\nLoja, SP, https://loja.com/a\nE-mail;tcp://m.com:25')).toEqual(
    [
      { name: 'exemplo.com', endpoint: 'https://exemplo.com' },
      { name: 'Loja, SP', endpoint: 'https://loja.com/a' },
      { name: 'E-mail', endpoint: 'tcp://m.com:25' },
    ],
  );
});

it('cadastra uma tarefa agendada com prazo e tolerância', async () => {
  const close = vi.fn();
  show(<ServiceEditor service={null} close={close} />);
  type('Nome', 'Backup');
  fireEvent.click(screen.getByLabelText('Tarefa agendada'));
  type('A tarefa roda a cada', '6');
  type('Unidade', '3600');
  type('Tolerância de atraso (minutos)', '15');
  press('Salvar serviço');
  await waitFor(() => expect(close).toHaveBeenCalled());
  expect(calls[0].body).toMatchObject({
    endpoint: 'heartbeat',
    intervalSeconds: 21600,
    graceSeconds: 900,
  });
});

it('monta os endereços de porta e DNS e os reabre para edição', async () => {
  const close = vi.fn();
  const { unmount } = show(<ServiceEditor service={null} close={close} />);
  type('Nome', 'E-mail');
  fireEvent.click(screen.getByLabelText('Porta', { selector: '[type=radio]' }));
  type('Servidor', 'Mail.Exemplo.com');
  fireEvent.change(screen.getByRole('spinbutton', { name: 'Porta' }), {
    target: { value: '587' },
  });
  press('Salvar serviço');
  await waitFor(() => expect(close).toHaveBeenCalled());
  expect(calls[0].body.endpoint).toBe('tcp://mail.exemplo.com:587');
  unmount();
  show(<ServiceEditor service={{ ...service, endpoint: 'dns://exemplo.com/MX' }} close={close} />);
  expect(screen.getByLabelText('Domínio')).toHaveValue('exemplo.com');
  expect(screen.getByLabelText('Tipo de registro')).toHaveValue('MX');
});

it('testa antes de salvar e oferece o destino de um redirecionamento', async () => {
  answer = () => [
    200,
    {
      target: 'https://exemplo.com',
      checkedAt: '2026-12-31T10:00:00Z',
      up: false,
      result: {
        httpStatus: 301,
        latencyMs: 90,
        outcome: 'FAILED',
        errorCode: 'HTTP_STATUS',
        certificateExpiresAt: null,
        details: {
          dnsMs: 5,
          connectMs: 20,
          tlsMs: 30,
          firstByteMs: 35,
          address: '93.184.216.34',
          location: 'https://www.exemplo.com/',
          evidence: 'HTTP 301',
        },
      },
    },
  ];
  show(<ServiceEditor service={null} close={() => {}} />);
  type(/Endereço do site/, 'exemplo.com');
  press('Testar antes de salvar');
  expect(await screen.findByText('HTTP 301', { selector: 'span' })).toBeVisible();
  expect(calls[0].body).toMatchObject({ target: 'https://exemplo.com', expectedStatus: 200 });
  expect(screen.getByRole('list', { name: 'Tempo de cada etapa' })).toHaveTextContent('5 ms');
  press('Usar o endereço final');
  expect(screen.getByLabelText(/Endereço do site/)).toHaveValue('https://www.exemplo.com/');
});

it('importa em lote e mantém no campo só o que falhou', async () => {
  answer = (_, body) =>
    body.endpoint === 'https://ruim.local'
      ? [400, { detail: 'Destino não permitido.' }]
      : [201, {}];
  show(<ImportServices close={() => {}} />);
  type(/Um endereço por linha/, 'bom.com\nRuim, ruim.local');
  press('Importar 2 endereços');
  expect(await screen.findByText('1 de 2 cadastrados.')).toBeVisible();
  expect(screen.getByText('Ruim: Destino não permitido.')).toBeVisible();
  await waitFor(() =>
    expect(screen.getByLabelText(/Um endereço por linha/)).toHaveValue('Ruim, https://ruim.local'),
  );
});

it('verifica um site avulso e lembra das últimas consultas', async () => {
  answer = (path) =>
    path.endsWith('/domain')
      ? [404, {}]
      : [
          200,
          {
            target: 'https://exemplo.com',
            checkedAt: '2026-12-31T10:00:00Z',
            up: true,
            result: { httpStatus: 200, latencyMs: 80, outcome: 'HEALTHY', errorCode: null },
          },
        ];
  show(<InstantCheck canEdit />);
  type('Endereço do site', 'exemplo.com');
  press('Verificar');
  expect(await screen.findByText('exemplo.com está no ar.')).toBeVisible();
  expect(screen.getByRole('button', { name: 'exemplo.com' })).toBeVisible();
  expect(localStorage.getItem('owlwatch.checks')).toContain('https://exemplo.com');
});

it('filtra os serviços por texto, estado e tag', async () => {
  answer = (path) =>
    path.endsWith('/pulse')
      ? [200, []]
      : [
          200,
          [
            { ...service, id: '1', name: 'Loja', tags: 'vendas, site', status: 'UP' },
            { ...service, id: '2', name: 'Blog', tags: 'site', status: 'DOWN' },
          ],
        ];
  show(<Services canEdit={false} />);
  await screen.findByRole('link', { name: 'Loja' });
  type('Filtrar por tag', 'vendas');
  expect(screen.queryByRole('link', { name: 'Blog' })).not.toBeInTheDocument();
  type('Filtrar por tag', '');
  type('Buscar serviço', 'blog');
  expect(screen.queryByRole('link', { name: 'Loja' })).not.toBeInTheDocument();
  type('Filtrar por estado', 'UP');
  expect(screen.getByText('Nenhum serviço com esses filtros.')).toBeVisible();
});
