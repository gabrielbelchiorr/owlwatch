import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { ops, type UptimeReport } from '../../lib/operations';
import { address } from '../../lib/monitors';
import {
  Button,
  date,
  duration,
  Empty,
  ErrorNotice,
  format,
  Heading,
  Panel,
  percent,
} from './common';
import { ListSkeleton } from './Skeleton';

type Row = UptimeReport['services'][number];
/** Diferença em pontos percentuais; variações menores que o arredondamento não aparecem. */
export function change(row: Pick<Row, 'uptime' | 'previousUptime'>) {
  if (row.uptime == null || row.previousUptime == null) return null;
  const delta = Math.round((row.uptime - row.previousUptime) * 100) / 100;
  return delta === 0
    ? 'igual'
    : `${delta > 0 ? '+' : '−'}${new Intl.NumberFormat('pt-BR').format(Math.abs(delta))} p.p.`;
}
export function headline(report: UptimeReport) {
  if (report.uptime == null) return 'Ainda não há checagens neste período.';
  const { incidents, downtimeSeconds } = report;
  const events =
    incidents === 0
      ? 'nenhum incidente'
      : `${incidents} ${incidents === 1 ? 'incidente' : 'incidentes'}`;
  return `${percent(report.uptime)} das checagens responderam, com ${events}${
    downtimeSeconds ? ` e ${duration(downtimeSeconds)} fora do ar` : ''
  }.`;
}

export function Reports() {
  const [days, setDays] = useState(30);
  const data = useQuery({ queryKey: ['ops', 'uptime', days], queryFn: () => ops.uptime(days) });
  return (
    <article className="incident-report">
      <Heading
        title="Relatórios"
        description={
          data.data
            ? `De ${date(data.data.from)} até ${date(data.data.to)}`
            : 'Quanto tempo cada serviço ficou no ar.'
        }
      >
        <div className="op-form-actions report-actions">
          <select
            aria-label="Período do relatório"
            value={days}
            onChange={(e) => setDays(+e.target.value)}
          >
            <option value={7}>7 dias</option>
            <option value={30}>30 dias</option>
            <option value={90}>90 dias</option>
          </select>
          <Button variant="secondary" onClick={() => window.print()}>
            Imprimir / salvar PDF
          </Button>
        </div>
      </Heading>
      {data.isPending ? (
        <ListSkeleton />
      ) : data.isError ? (
        <ErrorNotice>{data.error.message}</ErrorNotice>
      ) : (
        <>
          <p className="report-headline">{headline(data.data)}</p>
          <Panel title="Por serviço">
            {data.data.services.length ? (
              <div
                className="table-scroll"
                tabIndex={0}
                role="region"
                aria-label="Tabela de disponibilidade"
              >
                <table>
                  <caption className="sr-only">Disponibilidade por serviço</caption>
                  <thead>
                    <tr>
                      <th scope="col">Serviço</th>
                      <th scope="col">No ar</th>
                      {days < 90 && <th scope="col">Período anterior</th>}
                      <th scope="col">Incidentes</th>
                      <th scope="col">Fora do ar</th>
                      <th scope="col">Maior queda</th>
                      <th scope="col">Resposta média</th>
                    </tr>
                  </thead>
                  <tbody>
                    {data.data.services.map((s) => (
                      <tr key={s.id}>
                        <td>
                          <Link to={'/services/' + s.id}>{s.name}</Link>
                          <small className="op-cell-note">
                            {address(s.endpoint)}
                            {s.enabled ? '' : ' (pausado)'}
                          </small>
                        </td>
                        <td>
                          <strong
                            className={
                              s.uptime != null && s.uptime < s.sloTarget ? 'below-target' : ''
                            }
                          >
                            {percent(s.uptime)}
                          </strong>
                          <small className="op-cell-note">meta de {percent(s.sloTarget)}</small>
                        </td>
                        {days < 90 && <td>{change(s) ?? '—'}</td>}
                        <td>{s.incidents}</td>
                        <td>{s.downtimeSeconds ? duration(s.downtimeSeconds) : 'nada'}</td>
                        <td>{s.longestSeconds ? duration(s.longestSeconds) : '—'}</td>
                        <td>{format(s.meanLatencyMs && Math.round(s.meanLatencyMs), ' ms')}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            ) : (
              <Empty>
                Cadastre um serviço em <Link to="/services">Serviços</Link> para ter o que medir.
              </Empty>
            )}
            <p className="op-footnote">
              Uma resposta lenta ainda conta como no ar. O tempo fora do ar vem dos incidentes
              críticos; checagens em manutenção entram no cálculo. Toda segunda-feira um resumo dos
              últimos 7 dias chega às notificações.
            </p>
          </Panel>
        </>
      )}
    </article>
  );
}
