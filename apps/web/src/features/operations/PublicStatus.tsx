import { useEffect } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Brand, ErrorNotice } from '../../components/ui';
import { request } from '../../lib/api';
import type { StatusPost } from '../../lib/operations';
import { fillDays, UptimeBars } from './Availability';
import { Beacon, date, duration, Panel, percent, Status } from './common';
import { ListSkeleton } from './Skeleton';

type Day = { day: string; total: number; failures: number };
export type PublicView = {
  title: string;
  updatedAt: string;
  days: number;
  services: { name: string; status: string; uptime: number | null; daily: Day[] }[];
  incidents: { service: string; severity: string; openedAt: string; resolvedAt: string | null }[];
  maintenance: { service: string; startsAt: string; endsAt: string }[];
  posts: StatusPost[];
};
const join = (names: string[]) => new Intl.ListFormat('pt-BR').format(names);

/** A resposta que quem abriu a página veio buscar, em uma frase. */
export function verdict({ services, maintenance, updatedAt }: PublicView) {
  const named = (...states: string[]) =>
    services.filter((s) => states.includes(s.status)).map((s) => s.name);
  const down = named('DOWN'),
    slow = named('DEGRADED', 'RECOVERING');
  const working = maintenance.filter((m) => Date.parse(m.startsAt) <= Date.parse(updatedAt));
  if (down.length) return { status: 'DOWN', text: `${join(down)} fora do ar` };
  if (slow.length) return { status: 'DEGRADED', text: `Instabilidade em ${join(slow)}` };
  if (working.length)
    return {
      status: 'RECOVERING',
      text: `Manutenção em ${join([...new Set(working.map((m) => m.service))])}`,
    };
  if (named('UP').length) return { status: 'UP', text: 'Tudo funcionando' };
  return { status: 'UNKNOWN', text: 'Sem checagens recentes' };
}

export function PublicStatus({ slug }: { slug: string }) {
  const path = `/api/v1/public/status/${encodeURIComponent(slug)}`;
  const data = useQuery({
    queryKey: ['public-status', slug],
    queryFn: () => request<PublicView>(path),
    refetchInterval: 30000,
  });
  const title = data.data?.title;
  useEffect(() => {
    if (title) document.title = title;
  }, [title]);
  if (data.isPending || data.error)
    return (
      <main className="op-public">
        <Brand />
        {data.isPending ? (
          <ListSkeleton />
        ) : (
          <ErrorNotice>Página indisponível ou não publicada.</ErrorNotice>
        )}
      </main>
    );
  const view = data.data,
    now = verdict(view);
  return (
    <main className="op-public">
      <h1>{view.title}</h1>
      <div className="public-verdict" role="status">
        <Beacon status={now.status} beat={view.updatedAt} large />
        <strong>{now.text}</strong>
      </div>
      <p>Atualizado em {date(view.updatedAt)}</p>
      {!!view.posts.length && (
        <Panel title="Avisos">
          {view.posts.map((p) => (
            <article className="op-event" key={p.id}>
              <strong>{p.title}</strong>
              <p className="op-pre">{p.message}</p>
              <small>{date(p.createdAt)}</small>
            </article>
          ))}
        </Panel>
      )}
      <Panel title="Estado dos serviços">
        {view.services.map((s) => (
          <div className="public-service" key={s.name}>
            <div>
              <strong>{s.name}</strong>
              <Status value={s.status} />
            </div>
            <UptimeBars
              days={fillDays(firstDay(view), view.days, s.daily, (d) => d.total - d.failures)}
              target={99}
            />
            <p className="op-footnote">
              {s.uptime == null
                ? 'Ainda sem histórico.'
                : `${percent(s.uptime)} no ar em ${s.daily.length} ${s.daily.length === 1 ? 'dia' : 'dias'} com dados.`}
            </p>
          </div>
        ))}
        {!view.services.length && <p>Nenhum serviço público selecionado.</p>}
      </Panel>
      {!!view.maintenance.length && (
        <Panel title="Manutenções">
          {view.maintenance.map((m) => (
            <article className="op-event" key={m.service + m.startsAt}>
              <strong>{m.service}</strong>
              <p>
                De {date(m.startsAt)} até {date(m.endsAt)}
              </p>
            </article>
          ))}
        </Panel>
      )}
      <Panel title="Incidentes dos últimos 14 dias">
        {view.incidents.map((i) => (
          <article className="op-event" key={i.service + i.openedAt}>
            <strong>
              {i.severity === 'CRITICAL' ? 'Queda' : 'Instabilidade'} em {i.service}
            </strong>
            <p>
              {date(i.openedAt)}
              {i.resolvedAt
                ? `, resolvido em ${duration((Date.parse(i.resolvedAt) - Date.parse(i.openedAt)) / 1000)}`
                : ', em andamento'}
            </p>
          </article>
        ))}
        {!view.incidents.length && <p>Nenhum incidente.</p>}
      </Panel>
      <footer className="public-footer">
        <a className="text-link" href={path + '/feed.xml'}>
          Acompanhar por RSS
        </a>
        <span>Monitorado com Owlwatch</span>
      </footer>
    </main>
  );
}
const firstDay = (view: PublicView) =>
  new Date(Date.parse(view.updatedAt) - (view.days - 1) * 86_400_000).toISOString().slice(0, 10);
