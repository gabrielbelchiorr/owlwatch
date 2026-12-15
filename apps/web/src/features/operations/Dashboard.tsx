import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { ops } from '../../lib/operations';
import {
  Chart,
  date,
  duration,
  Empty,
  ErrorNotice,
  Heading,
  LoadingState,
  MetricCards,
  Panel,
  Status,
  statusNames,
} from './common';
export function Dashboard({ name }: { name: string }) {
  const [hours, setHours] = useState(24),
    [environment, setEnvironment] = useState(''),
    [status, setStatus] = useState('');
  const data = useQuery({
    queryKey: ['ops', 'dashboard', hours, environment, status],
    queryFn: () => ops.dashboard(hours, environment, status),
    refetchInterval: 30000,
  });
  return (
    <>
      <Heading
        title="Sua operação, em perspectiva."
        description={`Bem-vindo, ${name.split(' ')[0]}. Acompanhe os sinais da sua equipe.`}
      >
        <div className="op-filters">
          <label>
            Período
            <select value={hours} onChange={(e) => setHours(+e.target.value)}>
              <option value="1">Última hora</option>
              <option value="24">24 horas</option>
              <option value="168">7 dias</option>
            </select>
          </label>
          <label>
            Ambiente
            <select value={environment} onChange={(e) => setEnvironment(e.target.value)}>
              <option value="">Todos</option>
              <option value="PRODUCTION">Produção</option>
              <option value="STAGING">Homologação</option>
              <option value="DEVELOPMENT">Desenvolvimento</option>
            </select>
          </label>
          <label>
            Status
            <select value={status} onChange={(e) => setStatus(e.target.value)}>
              <option value="">Todos</option>
              {['UP', 'RECOVERING', 'DEGRADED', 'DOWN', 'UNKNOWN', 'PAUSED'].map((s) => (
                <option key={s} value={s}>
                  {statusNames[s]}
                </option>
              ))}
            </select>
          </label>
        </div>
      </Heading>
      {data.isPending ? (
        <LoadingState />
      ) : data.isError ? (
        <ErrorNotice>{data.error.message}</ErrorNotice>
      ) : (
        <>
          <div className="op-status-cards">
            {Object.entries(data.data.counts).map(([key, value]) => (
              <div className="op-metric" key={key}>
                <Status value={key} />
                <strong>{value}</strong>
              </div>
            ))}
            <div className="op-metric">
              <span>Incidentes ativos</span>
              <strong>{data.data.activeIncidents}</strong>
            </div>
          </div>
          <MetricCards metrics={data.data.metrics} />
          <p className="op-footnote">
            Taxa de sucesso das checagens elegíveis. {data.data.metrics.coverageNote} Atualizado:{' '}
            {date(data.data.generatedAt)}.
          </p>
          {(data.data.engine.stale > 0 || data.data.engine.overdue > 0) && (
            <div role="status" className="op-warning">
              {data.data.engine.stale} serviço(s) sem dados recentes · {data.data.engine.overdue}{' '}
              agendamento(s) atrasados. Falta de coleta exige investigação.
            </div>
          )}
          <Panel title="Desempenho observado">
            <Chart points={data.data.series} />
          </Panel>
          <Panel title="Serviços">
            <div
              className="table-scroll"
              tabIndex={0}
              role="region"
              aria-label="Serviços monitorados"
            >
              <table>
                <thead>
                  <tr>
                    <th>Serviço</th>
                    <th>Ambiente</th>
                    <th>Status</th>
                    <th>Última coleta</th>
                  </tr>
                </thead>
                <tbody>
                  {data.data.services.map((s) => (
                    <tr key={s.id}>
                      <td>
                        <Link to={'/services/' + s.id}>{s.name}</Link>
                      </td>
                      <td>{s.environment}</td>
                      <td>
                        <Status value={s.status} />
                      </td>
                      <td>{date(s.lastCheckAt)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            {!data.data.services.length && (
              <Empty>
                Cadastre um serviço autorizado em <Link to="/services">Serviços</Link> para iniciar
                as checagens.
              </Empty>
            )}
          </Panel>
          <div className="op-columns">
            <Panel title="Linha do tempo">
              {data.data.timeline.length ? (
                data.data.timeline.map((e) => (
                  <article className="op-event" key={e.id}>
                    <strong>{e.serviceName}</strong>
                    <p>{e.message}</p>
                    <small>{date(e.occurredAt)}</small>
                  </article>
                ))
              ) : (
                <Empty>Nenhum evento de incidente registrado.</Empty>
              )}
            </Panel>
            <Panel title="Resposta da equipe">
              <dl className="op-dl">
                <dt>Tempo médio até reconhecimento</dt>
                <dd>{duration(data.data.incidentMetrics.mttaSeconds)}</dd>
                <dt>Tempo médio até resolução</dt>
                <dd>{duration(data.data.incidentMetrics.mttrSeconds)}</dd>
                <dt>Incidentes abertos no período</dt>
                <dd>{data.data.incidentMetrics.incidentCount}</dd>
              </dl>
              <p className="op-footnote">
                Médias calculadas sobre incidentes abertos no período e com o respectivo evento
                registrado.
              </p>
            </Panel>
          </div>
        </>
      )}
    </>
  );
}
