import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { service } from '../../test/operations-fixtures';
import { clearCsrf } from '../../lib/api';
import type { UptimeReport } from '../../lib/operations';
import { percent } from './common';
import { AlertChannels, channelUrl, newTopic } from './Integrations';
import { change, headline, Reports } from './Reports';
import { PublicStatus, verdict, type PublicView } from './PublicStatus';
import { Dependencies, DependencyHint } from './Dependencies';
import { CommandPalette } from './CommandPalette';
import { useDesktopAlerts } from './useDesktopAlerts';

const report: UptimeReport = {
  days: 30,
  from: '2026-12-01T00:00:00Z',
  to: '2026-12-31T00:00:00Z',
  uptime: 99.996,
  checks: 43000,
  incidents: 1,
  downtimeSeconds: 720,
  services: [
    {
      id: 's1',
      name: 'Loja',
      endpoint: 'https://loja.example/',
      enabled: true,
      sloTarget: 99,
      total: 43000,
      failures: 2,
      meanLatencyMs: 212.4,
      uptime: 98.2,
      previousUptime: 99.7,
      incidents: 1,
      downtimeSeconds: 720,
      longestSeconds: 720,
    },
  ],
};
const view: PublicView = {
  title: 'Estado da Loja',
  updatedAt: '2026-12-31T12:00:00Z',
  days: 90,
  services: [
    {
      name: 'Loja',
      status: 'UP',
      uptime: 99.5,
      daily: [{ day: '2026-12-31', total: 200, failures: 1 }],
    },
  ],
  incidents: [
    {
      service: 'Loja',
      severity: 'CRITICAL',
      openedAt: '2026-12-30T10:00:00Z',
      resolvedAt: '2026-12-30T10:12:00Z',
    },
  ],
  maintenance: [],
  posts: [
    {
      id: 'p',
      title: 'Troca de servidor',
      message: 'No domingo.',
      createdAt: '2026-12-31T08:00:00Z',
    },
  ],
};
const github = {
  id: 'github',
  name: 'GitHub',
  category: 'Desenvolvimento',
  page: 'https://www.githubstatus.com',
  watched: true,
  indicator: 'major',
  checkedAt: '2026-12-31T12:00:00Z',
  changedAt: '2026-12-31T11:00:00Z',
  incidents: [{ name: 'Actions atrasado', status: 'investigating', link: '', updatedAt: '' }],
};
const npm = { id: 'npm', name: 'npm', category: 'Desenvolvimento', page: 'x', watched: false };

let calls: { method: string; path: string; body: Record<string, unknown> | null }[];
let answers: Record<string, unknown>;
const show = (component: React.ReactNode, client = new QueryClient()) => {
  client.setDefaultOptions({ queries: { retry: false, staleTime: Infinity } });
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <Routes>
          <Route path="/services/:id" element={<p>Página do serviço</p>} />
          <Route path="*" element={component} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
  return client;
};
beforeEach(() => {
  clearCsrf();
  calls = [];
  answers = {
    '/api/v1/auth/csrf': { token: 't' },
    '/api/v1/reporting/uptime': report,
    '/api/v1/public/status/loja': view,
    '/api/v1/dependencies': [github, npm],
    '/api/v1/services': [{ ...service, id: 's1', name: 'Operação Loja', status: 'DOWN' }],
  };
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: string, init?: RequestInit) => {
      const path = String(input).split('?')[0],
        method = init?.method ?? 'GET';
      if (method !== 'GET')
        calls.push({ method, path, body: init?.body ? JSON.parse(String(init.body)) : null });
      return new Response(JSON.stringify(answers[path] ?? []), { status: 200 });
    }),
  );
});
afterEach(() => vi.unstubAllGlobals());

it('never rounds a failure up to 100%', () => {
  expect(percent(99.996)).toBe('99,99%');
  expect(percent(100)).toBe('100%');
  expect(percent(null)).toBe('—');
});
it('summarises the period and compares it with the previous one', async () => {
  expect(headline(report)).toBe(
    '99,99% das checagens responderam, com 1 incidente e 12 min fora do ar.',
  );
  expect(headline({ ...report, uptime: null })).toMatch(/Ainda não há checagens/);
  expect(change(report.services[0])).toBe('−1,5 p.p.');
  expect(change({ uptime: 99, previousUptime: 99.001 })).toBe('igual');
  expect(change({ uptime: 99, previousUptime: null })).toBeNull();
  show(<Reports />);
  expect(await screen.findByText('98,2%')).toHaveClass('below-target');
  expect(screen.getByText('212 ms')).toBeInTheDocument();
});
it('answers the visitor first and hides nothing public', async () => {
  const service = (status: string, name = 'API') => ({ name, status, uptime: null, daily: [] });
  expect(verdict(view).text).toBe('Tudo funcionando');
  expect(verdict({ ...view, services: [service('DOWN'), service('UP')] }).text).toBe(
    'API fora do ar',
  );
  expect(
    verdict({ ...view, services: [service('DEGRADED'), service('RECOVERING', 'Loja')] }).text,
  ).toBe('Instabilidade em API e Loja');
  expect(
    verdict({
      ...view,
      maintenance: [
        { service: 'API', startsAt: '2026-12-31T11:00:00Z', endsAt: '2026-12-31T13:00:00Z' },
      ],
    }).text,
  ).toBe('Manutenção em API');
  expect(verdict({ ...view, services: [] }).text).toBe('Sem checagens recentes');
  show(<PublicStatus slug="loja" />);
  expect(await screen.findByText('99,5% no ar em 1 dia com dados.')).toBeInTheDocument();
  expect(screen.getByText('Troca de servidor')).toBeInTheDocument();
  expect(screen.getByText(/resolvido em 12 min/)).toBeInTheDocument();
  expect(screen.getByRole('link', { name: 'Acompanhar por RSS' })).toHaveAttribute(
    'href',
    '/api/v1/public/status/loja/feed.xml',
  );
});
it('creates a phone channel with a random topic and shows it once', async () => {
  expect(newTopic()).toMatch(/^owlwatch-[0-9a-f]{24}$/);
  expect(newTopic()).not.toBe(newTopic());
  show(<AlertChannels />);
  fireEvent.change(screen.getByLabelText('Onde receber'), { target: { value: 'NTFY' } });
  fireEvent.change(screen.getByLabelText('Nome do canal'), { target: { value: 'Meu celular' } });
  const topic = screen.getByText(/^owlwatch-/).textContent;
  fireEvent.click(screen.getByRole('button', { name: 'Adicionar canal' }));
  await screen.findByText(/Assine este tópico/);
  expect(calls[0].body).toEqual({
    kind: 'NTFY',
    name: 'Meu celular',
    url: 'https://ntfy.sh/' + topic,
    minimumSeverity: 'WARNING',
  });
  expect(screen.getByText(topic!)).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: 'Já assinei o tópico' }));
  expect(screen.queryByText(topic!)).not.toBeInTheDocument();
});
it('builds the Telegram address from the token and the chat', () => {
  const f = new FormData();
  f.set('token', ' 123456:abc ');
  f.set('chat', '-100200');
  expect(channelUrl('TELEGRAM', f, '')).toBe(
    'https://api.telegram.org/bot123456:abc/sendMessage?chat_id=-100200',
  );
});
it('follows official status pages and points to them during an incident', async () => {
  const client = show(<Dependencies canEdit />);
  expect(await screen.findByText('1 dependência informa problema agora.')).toBeInTheDocument();
  expect(screen.getByText(/Problema grave/)).toBeInTheDocument();
  expect(screen.getByText('Actions atrasado')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: 'Acompanhar npm' }));
  await waitFor(() =>
    expect(calls[0]).toMatchObject({ method: 'PUT', path: '/api/v1/dependencies/npm' }),
  );
  fireEvent.click(screen.getByRole('button', { name: 'Remover GitHub' }));
  await waitFor(() =>
    expect(calls[1]).toMatchObject({ method: 'DELETE', path: '/api/v1/dependencies/github' }),
  );
  show(<DependencyHint />, client);
  expect(await screen.findByText(/GitHub também informa um problema/)).toBeInTheDocument();
});
it('hides the catalogue from read-only members', async () => {
  show(<Dependencies canEdit={false} />);
  await screen.findByText('GitHub');
  expect(screen.queryByRole('button')).not.toBeInTheDocument();
});
it('finds a service by keyboard, ignoring accents', async () => {
  HTMLDialogElement.prototype.showModal ??= function (this: HTMLDialogElement) {
    this.open = true;
  };
  HTMLDialogElement.prototype.close ??= function (this: HTMLDialogElement) {
    this.open = false;
  };
  show(<CommandPalette pages={[['reports', 'Relatórios']]} />);
  fireEvent.keyDown(document, { key: 'k', ctrlKey: true });
  const input = await screen.findByRole('combobox');
  fireEvent.change(input, { target: { value: 'relatorios' } });
  expect(await screen.findByRole('option', { name: /Relatórios/ })).toBeInTheDocument();
  fireEvent.change(input, { target: { value: 'nada disso' } });
  expect(screen.getByText(/Nada encontrado/)).toBeInTheDocument();
  fireEvent.change(input, { target: { value: 'operacao' } });
  await screen.findByRole('option', { name: /Operação Loja/ });
  fireEvent.keyDown(input, { key: 'Enter' });
  expect(await screen.findByText('Página do serviço')).toBeInTheDocument();
});
it('warns on the computer only about news and only when allowed', async () => {
  const shown: string[] = [];
  class FakeNotification {
    static permission = 'granted';
    onclick = null;
    constructor(title: string) {
      shown.push(title);
    }
  }
  vi.stubGlobal('Notification', FakeNotification);
  localStorage.setItem('owlwatch.desktop-alerts', 'on');
  const notice = (id: string) => ({ id, title: 'Aviso ' + id, message: '', readAt: null });
  answers['/api/v1/notifications'] = [notice('1')];
  function Probe() {
    return <p>{useDesktopAlerts().unread} novas</p>;
  }
  const client = show(<Probe />);
  await screen.findByText('1 novas');
  await waitFor(() => expect(document.title).toMatch(/^\(1 fora do ar\) Owlwatch/));
  expect(shown).toEqual([]);
  answers['/api/v1/notifications'] = [notice('2'), notice('1')];
  await client.invalidateQueries({ queryKey: ['ops', 'notifications'] });
  await screen.findByText('2 novas');
  expect(shown).toEqual(['Aviso 2']);
  localStorage.setItem('owlwatch.desktop-alerts', 'off');
  answers['/api/v1/notifications'] = [notice('3'), notice('2'), notice('1')];
  await client.invalidateQueries({ queryKey: ['ops', 'notifications'] });
  await screen.findByText('3 novas');
  expect(shown).toEqual(['Aviso 2']);
  localStorage.clear();
});
