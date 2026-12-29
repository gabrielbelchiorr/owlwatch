import { beforeEach, afterEach, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter, Routes, Route } from 'react-router-dom';
import { Services, ServiceDetail } from './Services';
import { IncidentDetail } from './Incidents';
import { Settings } from './Settings';
import { DemoGuide, demoEvidence } from './DemoGuide';
import { AvailabilityStrip, availabilityDays } from './Availability';
import { Chart, Status } from './common';
import { clearCsrf } from '../../lib/api';
import { service, report, incident, emptyAvailability } from '../../test/operations-fixtures';
import type { Point } from '../../lib/operations';

let calls: { path: string; body: Record<string, unknown> }[];
let rejectSave: boolean;
let mfa: boolean;
const clients: QueryClient[] = [];
function page(component: React.ReactNode, route = '/services', path = '*') {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, staleTime: Infinity }, mutations: { retry: false } },
  });
  clients.push(client);
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[route]}>
        <Routes>
          <Route path={path} element={component} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}
beforeEach(() => {
  clearCsrf();
  calls = [];
  rejectSave = false;
  mfa = false;
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: string, init?: RequestInit) => {
      const path = String(input).split('?')[0],
        method = init?.method ?? 'GET';
      let data: unknown = [];
      if (method !== 'GET') {
        const body = init?.body ? JSON.parse(String(init.body)) : {};
        calls.push({ path, body });
        if (path === '/api/v1/services' && rejectSave)
          return new Response(JSON.stringify({ detail: 'Destino não autorizado.' }), {
            status: 400,
          });
        if (path === '/api/v1/services') data = { ...service, ...body };
        if (path.endsWith('/mfa/begin'))
          data = { secret: 'TESTONLYSECRET', uri: 'otpauth://totp/lab' };
        if (path.endsWith('/integrations/tokens')) data = { token: 'owl_test-only' };
        if (path.endsWith('/mfa/confirm')) {
          mfa = true;
          data = { recoveryCodes: Array.from({ length: 10 }, (_, i) => `recovery-${i}`) };
        }
      } else if (path.endsWith('/auth/csrf'))
        data = { headerName: 'X-CSRF-TOKEN', token: 'test-csrf' };
      else if (path === '/api/v1/services') data = [service];
      else if (path.endsWith('/availability')) data = emptyAvailability;
      else if (path.startsWith('/api/v1/reporting/services/')) data = report;
      else if (path === '/api/v1/account')
        data = {
          id: 'user',
          displayName: 'Gabriel',
          email: 'lab@example.test',
          emailVerified: true,
          mfaEnabled: mfa,
          mfaAvailable: true,
        };
      else if (path.endsWith('/account/organizations'))
        data = [{ id: 'org', name: 'Lab', role: 'ADMIN' }];
      else if (path.endsWith('/account/team'))
        data = [
          {
            id: 'user',
            displayName: 'Gabriel',
            email: 'lab@example.test',
            role: 'ADMIN',
            emailVerified: true,
          },
        ];
      else if (path.endsWith('/notifications/preferences'))
        data = { emailEnabled: false, minimumSeverity: 'WARNING' };
      else if (path.endsWith('/status-page')) data = { slug: '', title: '', enabled: false };
      else if (path === '/api/v1/public/config') data = { demoEnabled: true };
      else if (path.startsWith('/api/v1/incidents/')) data = incident;
      return new Response(JSON.stringify(data), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    }),
  );
});
afterEach(() => {
  for (const c of clients) c.clear();
  clients.length = 0;
  vi.unstubAllGlobals();
  clearCsrf();
});

it('creates a service through its labelled form and sends typed monitoring settings', async () => {
  page(<Services canEdit />);
  await screen.findByRole('link', { name: 'Checkout' });
  fireEvent.click(screen.getByRole('button', { name: 'Cadastrar serviço' }));
  expect(screen.getByLabelText('Nome')).toHaveFocus();
  fireEvent.change(screen.getByLabelText('Nome'), { target: { value: 'Payments' } });
  fireEvent.change(screen.getByLabelText(/Endpoint autorizado/), {
    target: { value: 'demo:checkout' },
  });
  fireEvent.click(screen.getByRole('button', { name: 'Salvar serviço' }));
  await waitFor(() =>
    expect(calls.find((c) => c.path === '/api/v1/services')?.body).toMatchObject({
      name: 'Payments',
      intervalSeconds: 30,
      expectedStatus: 200,
      enabled: true,
      publicVisible: false,
    }),
  );
  await waitFor(() =>
    expect(screen.queryByRole('heading', { name: 'Novo serviço' })).not.toBeInTheDocument(),
  );
});
it('preserves values on API rejection and exposes the error accessibly', async () => {
  rejectSave = true;
  page(<Services canEdit />);
  await screen.findByRole('link', { name: 'Checkout' });
  fireEvent.click(screen.getByRole('button', { name: 'Cadastrar serviço' }));
  fireEvent.change(screen.getByLabelText('Nome'), { target: { value: 'Meu serviço' } });
  fireEvent.change(screen.getByLabelText(/Endpoint autorizado/), {
    target: { value: 'https://blocked.example/health' },
  });
  fireEvent.click(screen.getByRole('button', { name: 'Salvar serviço' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('Destino não autorizado.');
  expect(screen.getByLabelText('Nome')).toHaveValue('Meu serviço');
});
it('loads editable values, submits an update and lets Escape close the editor', async () => {
  page(<Services canEdit />);
  const button = await screen.findByRole('button', { name: 'Editar Checkout' });
  button.focus();
  fireEvent.click(button);
  expect(screen.getByLabelText('Nome')).toHaveValue('Checkout');
  fireEvent.change(screen.getByLabelText('Nome'), { target: { value: 'Checkout v2' } });
  fireEvent.click(screen.getByRole('button', { name: 'Salvar serviço' }));
  await waitFor(() =>
    expect(calls.find((c) => c.path.endsWith('/services/service-1'))?.body.name).toBe(
      'Checkout v2',
    ),
  );
  await waitFor(() => expect(screen.queryByLabelText('Nome')).not.toBeInTheDocument());
  fireEvent.click(button);
  fireEvent.keyDown(screen.getByLabelText('Nome'), { key: 'Escape' });
  expect(screen.queryByLabelText('Nome')).not.toBeInTheDocument();
  expect(button).toHaveFocus();
});
it('omits editing controls for a viewer', async () => {
  page(<Services canEdit={false} />);
  await screen.findByRole('link', { name: 'Checkout' });
  expect(screen.queryByRole('button', { name: /Cadastrar|Editar/ })).not.toBeInTheDocument();
});
it('submits maintenance dates and reason without altering monitoring settings', async () => {
  page(<ServiceDetail canEdit />, '/services/service-1', '/services/:id');
  await screen.findByRole('heading', { name: 'Checkout' });
  fireEvent.change(screen.getByLabelText('Motivo'), { target: { value: 'Release controlado' } });
  fireEvent.change(screen.getByLabelText('Início'), { target: { value: '2026-11-04T12:00' } });
  fireEvent.change(screen.getByLabelText('Fim'), { target: { value: '2026-11-04T13:00' } });
  fireEvent.click(screen.getByRole('button', { name: 'Agendar janela' }));
  await waitFor(() =>
    expect(calls.find((c) => c.path.endsWith('/windows'))?.body).toMatchObject({
      kind: 'MAINTENANCE',
      reason: 'Release controlado',
      startsAt: expect.stringMatching(/Z$/),
      endsAt: expect.stringMatching(/Z$/),
    }),
  );
});
it('records a structured postmortem only on a resolved incident', async () => {
  page(<IncidentDetail canEdit />, '/incidents/incident-1', '/incidents/:id');
  await screen.findByRole('heading', { name: 'Falha no Checkout' });
  fireEvent.change(screen.getByLabelText('Impacto observado'), {
    target: { value: 'Laboratório, sem usuários reais' },
  });
  fireEvent.change(screen.getByLabelText('Causa e evidências'), {
    target: { value: 'HTTP 500 do simulador' },
  });
  fireEvent.change(screen.getByLabelText('Ações preventivas, responsável e prazo'), {
    target: { value: 'Gabriel: verificar timeout amanhã' },
  });
  fireEvent.click(screen.getByRole('button', { name: 'Salvar revisão estruturada' }));
  await waitFor(() =>
    expect(calls.find((c) => c.body.action === 'POSTMORTEM')?.body.message).toContain(
      'HTTP 500 do simulador',
    ),
  );
  expect(screen.getByRole('link', { name: 'Abrir relatório pós-incidente' })).toHaveAttribute(
    'href',
    '/incidents/incident-1/report',
  );
});
it('sends invitations and completes MFA enrollment through labelled controls', async () => {
  page(<Settings admin />);
  await screen.findByRole('heading', { name: 'Equipe e segurança' });
  fireEvent.change(screen.getByLabelText('E-mail do convidado'), {
    target: { value: 'operador@example.test' },
  });
  fireEvent.change(screen.getByLabelText('Papel', { exact: true }), {
    target: { value: 'OPERATOR' },
  });
  fireEvent.click(screen.getByRole('button', { name: 'Enviar convite' }));
  await waitFor(() =>
    expect(calls.find((c) => c.path.endsWith('/invites'))?.body).toEqual({
      email: 'operador@example.test',
      role: 'OPERATOR',
    }),
  );
  fireEvent.change(screen.getByLabelText('Confirme sua senha'), {
    target: { value: 'frase de teste segura' },
  });
  fireEvent.click(screen.getByRole('button', { name: 'Configurar autenticador' }));
  await screen.findByText('TESTONLYSECRET');
  fireEvent.change(screen.getByLabelText('Código de seis dígitos'), {
    target: { value: '123456' },
  });
  fireEvent.click(screen.getByRole('button', { name: 'Ativar MFA' }));
  await screen.findByText('Salve seus códigos de recuperação agora.');
  expect(screen.getByText(/recovery-9/)).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: 'Já salvei os códigos' }));
  expect(screen.queryByText(/recovery-9/)).not.toBeInTheDocument();
});
it('adds an alert channel without keeping the webhook URL on screen', async () => {
  page(<Settings admin />);
  const url = await screen.findByLabelText(/URL do webhook/);
  fireEvent.change(screen.getByLabelText('Nome do canal'), { target: { value: 'Plantão' } });
  fireEvent.change(url, { target: { value: 'https://discord.com/api/webhooks/1/x' } });
  fireEvent.click(screen.getByRole('button', { name: 'Adicionar canal' }));
  await waitFor(() =>
    expect(calls.find((c) => c.path.endsWith('/notifications/channels'))?.body).toEqual({
      kind: 'DISCORD',
      name: 'Plantão',
      url: 'https://discord.com/api/webhooks/1/x',
      minimumSeverity: 'WARNING',
    }),
  );
  await waitFor(() => expect(url).toHaveValue(''));
});
it('shows a new integration token once', async () => {
  page(<Settings admin />);
  fireEvent.change(await screen.findByLabelText('Nome do token'), {
    target: { value: 'GitHub Actions' },
  });
  fireEvent.click(screen.getByRole('button', { name: 'Gerar token' }));
  await screen.findByText('owl_test-only');
  fireEvent.click(screen.getByRole('button', { name: 'Já copiei o token' }));
  expect(screen.queryByText('owl_test-only')).not.toBeInTheDocument();
});
it('hides integrations from members who are not administrators', async () => {
  page(<Settings admin={false} />);
  await screen.findByRole('heading', { name: 'Equipe e segurança' });
  expect(screen.queryByText('Canais de alerta')).not.toBeInTheDocument();
  expect(screen.queryByText('Deploys enviados pelo CI')).not.toBeInTheDocument();
});
it('shows what changed right before the incident opened', async () => {
  page(<IncidentDetail canEdit />, '/incidents/incident-1', '/incidents/:id');
  await screen.findByRole('heading', { name: 'Mudanças antes do incidente' });
  expect(screen.getByText('Deploy · v1.4.0')).toBeInTheDocument();
});
it('marks only the deploys inside the charted period', () => {
  const point = { total: 1, healthy: 1, failures: 0, meanLatencyMs: 10, p95: 10 };
  const deploy = (id: string, version: string, occurredAt: string) => ({
    id,
    version,
    occurredAt,
    kind: 'DEPLOY',
    message: '',
  });
  const view = render(
    <Chart
      points={[
        { ...point, bucket: '2026-11-04T10:00:00Z' },
        { ...point, bucket: '2026-11-04T10:05:00Z' },
      ]}
      deploys={[
        deploy('a', 'v1', '2026-11-04T10:02:00Z'),
        deploy('b', 'v0', '2026-11-04T09:00:00Z'),
      ]}
    />,
  );
  expect(view.container.querySelectorAll('.op-deploy-mark')).toHaveLength(1);
  expect(screen.getByText(/1 deploy no período: v1/)).toBeInTheDocument();
});
it('offers no identity mutations to the shared demo visitor', async () => {
  page(<Settings admin={false} readOnlyDemo />);
  await screen.findByRole('heading', { name: 'Conta de demonstração' });
  expect(screen.queryByRole('button')).not.toBeInTheDocument();
});
it('does not turn elapsed time into fabricated demo evidence or expose controls to viewers', async () => {
  expect(demoEvidence([], []).every((e) => !e.done)).toBe(true);
  page(<DemoGuide admin={false} />);
  await screen.findByText(/Somente um administrador/);
  expect(screen.queryByRole('button', { name: 'Iniciar cenário guiado' })).not.toBeInTheDocument();
});
it('supports chart navigation by keyboard controls, a table, gaps and smaller data sets', () => {
  const points: Point[] = [
    {
      bucket: '2026-11-04T10:00:00Z',
      total: 1,
      healthy: 1,
      failures: 0,
      meanLatencyMs: 10,
      p95: 10,
    },
    {
      bucket: '2026-11-04T10:05:00Z',
      total: 1,
      healthy: 0,
      failures: 1,
      meanLatencyMs: 20,
      p95: 20,
    },
  ];
  const view = render(<Chart points={points} />);
  expect(screen.getByRole('button', { name: 'Anterior' })).toBeDisabled();
  fireEvent.click(screen.getByRole('button', { name: 'Próxima' }));
  expect(screen.getByRole('button', { name: 'Próxima' })).toBeDisabled();
  fireEvent.click(screen.getByText('Ver dados em tabela'));
  expect(within(screen.getByRole('table')).getAllByRole('row')).toHaveLength(3);
  expect(view.container.querySelector('path')?.getAttribute('d')?.match(/M/g)).toHaveLength(2);
  view.rerender(<Chart points={[points[0]]} />);
  expect(screen.getByRole('button', { name: 'Anterior' })).toBeDisabled();
  expect(screen.getByRole('button', { name: 'Próxima' })).toBeDisabled();
});

it('shows a recovering service distinctly from a confirmed healthy one', () => {
  render(<Status value="RECOVERING" />);
  const badge = screen.getByText('Em recuperação');
  expect(badge).toHaveClass('status-recovering');
  expect(screen.queryByText('Saudável')).toBeNull();
});

const availability = {
  days: 30,
  from: '2026-11-15T00:00:00Z',
  total: 300,
  healthy: 290,
  successRate: (100 * 290) / 300,
  daily: [
    { day: '2026-11-15', total: 100, healthy: 100, failures: 0 },
    { day: '2026-12-01', total: 100, healthy: 90, failures: 10 },
    { day: '2026-12-14', total: 100, healthy: 100, failures: 0 },
  ],
};

it('fills every day of the availability period, including days without data', () => {
  const days = availabilityDays(availability);
  expect(days).toHaveLength(30);
  expect(days[0]).toEqual({ day: '2026-11-15', total: 100, rate: 100 });
  expect(days[1].rate).toBeNull();
  expect(days[29].day).toBe('2026-12-14');
});

it('summarizes availability and lists the days below the target', () => {
  render(<AvailabilityStrip data={availability} target={99} />);
  expect(screen.getByText('96,7%')).toBeInTheDocument();
  expect(screen.getByText(/1 dia abaixo da meta de 99%: 01\/12\/2026 \(90%\)/)).toBeInTheDocument();
});
