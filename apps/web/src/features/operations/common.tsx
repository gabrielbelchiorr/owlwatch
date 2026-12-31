import { useEffect, useState, useId, type ReactNode } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Button, ErrorNotice, LoadingState } from '../../components/ui';
import { mutate, type Annotation, type Beat, type Metrics, type Point } from '../../lib/operations';
export { Button, ErrorNotice, LoadingState };
export const format = (value: number | null | undefined, suffix = '') =>
  value == null
    ? '—'
    : `${new Intl.NumberFormat('pt-BR', { maximumFractionDigits: 1 }).format(value)}${suffix}`;
/** Arredonda para baixo: 99,996% não pode aparecer como 100%. */
export const percent = (value: number | null | undefined) =>
  value == null
    ? '—'
    : `${new Intl.NumberFormat('pt-BR', { maximumFractionDigits: 2, roundingMode: 'floor' } as Intl.NumberFormatOptions).format(value)}%`;
export const date = (value: string | null | undefined) =>
  value ? new Date(value).toLocaleString('pt-BR') : '—';
/** Durações legíveis para MTTA/MTTR e incidentes: "45 s", "12 min", "3 h 05 min", "2 d 4 h". */
export function duration(seconds: number | null | undefined) {
  if (seconds == null || !Number.isFinite(seconds)) return '—';
  const total = Math.max(0, Math.round(seconds));
  if (total < 60) return `${total} s`;
  const minutes = Math.floor(total / 60);
  if (minutes < 60) return `${minutes} min`;
  const hours = Math.floor(minutes / 60);
  if (hours < 48) return `${hours} h ${String(minutes % 60).padStart(2, '0')} min`;
  return `${Math.floor(hours / 24)} d ${hours % 24} h`;
}
/** Prazos longos em dias; as horas só importam nos últimos. */
export const daysLeft = (seconds: number) =>
  seconds >= 172800 ? `${Math.floor(seconds / 86400)} dias` : duration(seconds);
/** Rótulos de evento são substantivos para não colidir com os nomes de estado (Reconhecido...). */
export const eventNames: Record<string, string> = {
  OPENED: 'Abertura',
  REOPENED: 'Reabertura',
  ESCALATED: 'Escalonamento',
  RECOVERED: 'Recuperação automática',
  ACKNOWLEDGE: 'Reconhecimento',
  ASSIGN: 'Atribuição de responsável',
  COMMENT: 'Comentário',
  RESOLVE: 'Resolução manual',
  RESOLVED: 'Resolução',
  POSTMORTEM: 'Revisão pós-incidente',
};
export const statusNames: Record<string, string> = {
  UP: 'Saudável',
  DOWN: 'Indisponível',
  RECOVERING: 'Em recuperação',
  DEGRADED: 'Degradado',
  UNKNOWN: 'Sem dados recentes',
  PAUSED: 'Pausado',
  OPEN: 'Aberto',
  ACKNOWLEDGED: 'Reconhecido',
  RESOLVED: 'Resolvido',
  HEALTHY: 'Saudável',
  FAILED: 'Falha',
  WARNING: 'Atenção',
  CRITICAL: 'Crítico',
  RECOVERED: 'Recuperado',
  INFO: 'Informativo',
};
/** O código técnico continua no CSV; na tela, a explicação. */
export const errorNames: Record<string, string> = {
  HTTP_STATUS: 'Código HTTP diferente do esperado',
  TIMEOUT: 'Sem resposta no tempo limite',
  CONTENT_MISMATCH: 'Conteúdo esperado não encontrado',
  BODY_LIMIT: 'Conteúdo não encontrado nos primeiros 32 KB',
  TLS_ERROR: 'Falha na conexão segura (TLS)',
  DESTINATION_BLOCKED: 'Destino não permitido',
  CONNECTION_ERROR: 'Não foi possível conectar',
  CONNECTION_REFUSED: 'O servidor recusou a conexão',
  NO_RECORD: 'O domínio não tem registros desse tipo',
  DNS_ERROR: 'O endereço não foi encontrado no DNS',
  CONTENT_FORBIDDEN: 'Apareceu um trecho que não deveria estar na página',
  HEARTBEAT_MISSED: 'A tarefa não deu sinal no prazo',
  HEARTBEAT_FAILED: 'A tarefa avisou que falhou',
  LOCAL_NETWORK: 'A internet deste computador está fora',
  PROBE_CAPACITY: 'Muitas checagens ao mesmo tempo; tente de novo',
};
export const deliveryNames: Record<string, string> = {
  PENDING: 'Na fila',
  SENT: 'Entregue',
  FAILED: 'Falhou',
};
export const changeNames: Record<string, string> = {
  DEPLOY: 'Deploy',
  CHANGE: 'Alteração',
  NOTE: 'Observação',
};
export function Change({ change }: { change: Annotation }) {
  return (
    <article className="op-event">
      <strong>
        {changeNames[change.kind] ?? change.kind}
        {change.version ? ` · ${change.version}` : ''}
      </strong>
      <p>{change.message}</p>
      <small>{date(change.occurredAt)}</small>
    </article>
  );
}
export function Status({ value, label }: { value: string; label?: string }) {
  return (
    <span className={`op-status status-${label ? 'warning' : value.toLowerCase()}`}>
      <span className="tiny-dot" />
      {label ?? statusNames[value] ?? value}
    </span>
  );
}
export const environmentNames: Record<string, string> = {
  PRODUCTION: 'Produção',
  STAGING: 'Homologação',
  DEVELOPMENT: 'Desenvolvimento',
};
/** O anel se abre de novo quando `beat` muda, ou seja, a cada checagem recebida. */
export function Beacon({
  status,
  beat,
  large = false,
}: {
  status: string;
  beat?: string | null;
  large?: boolean;
}) {
  return (
    <span
      key={beat}
      className={`beacon status-${status.toLowerCase()} ${large ? 'beacon-lg' : ''}`}
      aria-hidden="true"
    />
  );
}
/** Últimas checagens, da mais antiga à mais nova. A altura compara latências entre si. */
export function Pulse({ beats }: { beats: Omit<Beat, 'serviceId'>[] }) {
  const max = Math.max(1, ...beats.map((b) => b.latencyMs ?? 0));
  const failed = beats.filter((b) => b.outcome === 'FAILED').length;
  return (
    <div
      className="pulse"
      role="img"
      aria-label={`Últimas ${beats.length} checagens, ${failed} com falha.`}
    >
      {beats.map((b) => (
        <span
          key={b.checkedAt}
          className={`pulse-${b.outcome.toLowerCase()}`}
          style={{
            height: `${b.outcome === 'FAILED' ? 100 : 25 + (65 * (b.latencyMs ?? 0)) / max}%`,
          }}
          title={`${date(b.checkedAt)}: ${statusNames[b.outcome] ?? b.outcome}${b.latencyMs == null ? '' : `, ${b.latencyMs} ms`}`}
        />
      ))}
    </div>
  );
}
export function Heading({
  title,
  description,
  beacon,
  children,
}: {
  title: string;
  description: string;
  beacon?: ReactNode;
  children?: ReactNode;
}) {
  return (
    <div className="page-heading">
      <div>
        <div className="heading-title">
          {beacon}
          <h1>{title}</h1>
        </div>
        <p>{description}</p>
      </div>
      {children}
    </div>
  );
}
export function Panel({
  title,
  children,
  action,
  flush = false,
}: {
  title: string;
  children: ReactNode;
  action?: ReactNode;
  /** Conteúdo encosta nas bordas, como uma lista de linhas. */
  flush?: boolean;
}) {
  const headingId = useId();
  return (
    <section className="panel op-panel" aria-labelledby={headingId}>
      <div className="panel-heading">
        <h2 id={headingId}>{title}</h2>
        {action}
      </div>
      <div className={flush ? '' : 'op-panel-body'}>{children}</div>
    </section>
  );
}
export function Empty({ children }: { children: ReactNode }) {
  return <div className="op-empty">{children}</div>;
}
export function useAction<T = unknown>(path: string, method = 'POST') {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: T) => mutate(path, body, method),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['ops'] });
      void client.invalidateQueries({ queryKey: ['account'] });
    },
  });
}
export function Feedback({
  mutation,
}: {
  mutation: { isError: boolean; error: Error | null; isSuccess: boolean };
}) {
  return mutation.isError ? (
    <ErrorNotice>{mutation.error?.message}</ErrorNotice>
  ) : mutation.isSuccess ? (
    <p role="status" className="op-success">
      Alteração concluída.
    </p>
  ) : null;
}
export function useLiveRefresh() {
  const client = useQueryClient();
  const [connected, setConnected] = useState(false);
  useEffect(() => {
    if (typeof EventSource === 'undefined') return;
    let stream: EventSource;
    let retry: ReturnType<typeof setTimeout>;
    const refresh = () => {
      setConnected(true);
      void client.invalidateQueries({ queryKey: ['ops'] });
    };
    const connect = () => {
      stream = new EventSource('/api/v1/events');
      stream.addEventListener('refresh', refresh);
      stream.onopen = refresh;
      stream.onerror = () => {
        setConnected(false);
        // Uma resposta de erro (429 após recarregar várias vezes, por exemplo) encerra o
        // EventSource de vez; quedas de rede ele mesmo retoma.
        if (stream.readyState === EventSource.CLOSED) retry = setTimeout(connect, 5000);
      };
    };
    connect();
    return () => {
      clearTimeout(retry);
      stream.close();
    };
  }, [client]);
  return connected;
}
export function MetricCards({ metrics, latency = true }: { metrics: Metrics; latency?: boolean }) {
  return (
    <div className={latency ? 'op-metrics' : 'op-metrics op-metrics-4'}>
      {[
        ['Sucesso das checagens', format(metrics.successRate, '%')],
        ...(latency
          ? [
              ['Latência p50', format(metrics.p50, ' ms')],
              ['Latência p95', format(metrics.p95, ' ms')],
              ['Timeouts', format(metrics.timeouts)],
            ]
          : [['Falhas', format(metrics.failures)]]),
        ['Cobertura estimada', format(metrics.estimatedCoverage, '%')],
        ['Amostras', format(metrics.total)],
      ].map(([label, value]) => (
        <div className="op-metric" key={label}>
          <span>{label}</span>
          <strong>{value}</strong>
        </div>
      ))}
    </div>
  );
}
export function Chart({ points, deploys = [] }: { points: Point[]; deploys?: Annotation[] }) {
  const [index, setIndex] = useState(0);
  const [showP95, setShowP95] = useState(true);
  const gradient = useId();
  useEffect(() => setIndex((i) => Math.min(i, Math.max(0, points.length - 1))), [points.length]);
  if (!points.length) return <Empty>Sem amostras de desempenho neste período.</Empty>;
  const selected = points[Math.min(index, points.length - 1)],
    start = Date.parse(points[0].bucket),
    end = Date.parse(points[points.length - 1].bucket);
  const max = Math.max(1, ...points.flatMap((p) => [p.meanLatencyMs ?? 0, p.p95 ?? 0]));
  const at = (time: number) => 40 + ((time - start) / Math.max(60000, end - start)) * 720,
    x = (p: Point) => at(Date.parse(p.bucket)),
    y = (n: number) => 175 - (n / max) * 145;
  // O último balde cobre o minuto inteiro; um deploy dentro dele ainda pertence ao gráfico.
  const marks = deploys.filter((d) => {
    const time = Date.parse(d.occurredAt);
    return time >= start && time < end + 60000;
  });
  /** Um polígono por trecho contínuo: a lacuna de coleta também fica sem preenchimento. */
  function area() {
    const segments: Point[][] = [];
    let previous = 0;
    for (const p of points) {
      const time = Date.parse(p.bucket);
      if (p.meanLatencyMs == null) previous = 0;
      else {
        if (previous && time - previous <= 90000) segments[segments.length - 1].push(p);
        else segments.push([p]);
        previous = time;
      }
    }
    return segments
      .map(
        (part) =>
          `M${x(part[0])},${y(0)} ${part.map((p) => `L${x(p)},${y(p.meanLatencyMs!)}`).join(' ')} L${x(part[part.length - 1])},${y(0)} Z`,
      )
      .join(' ');
  }
  function line(field: 'meanLatencyMs' | 'p95') {
    let previous = 0;
    return points
      .map((p) => {
        const time = Date.parse(p.bucket),
          value = p[field];
        const segment =
          value == null
            ? ''
            : `${previous && time - previous <= 90000 ? 'L' : 'M'}${x(p)},${y(value)} `;
        previous = value == null ? 0 : time;
        return segment;
      })
      .join('');
  }
  return (
    <div className="op-chart">
      <div className="op-chart-tools">
        <span>Latência por minuto observado · ms</span>
        <label>
          <input type="checkbox" checked={showP95} onChange={(e) => setShowP95(e.target.checked)} />{' '}
          Mostrar p95
        </label>
      </div>
      <svg
        viewBox="0 0 800 205"
        role="img"
        aria-label="Gráfico de latência média e p95; interrupções na linha representam lacunas de coleta. Triângulos na base marcam deploys."
        onPointerMove={(e) => {
          const box = e.currentTarget.getBoundingClientRect();
          const target = ((e.clientX - box.x) / box.width) * 800;
          let closest = 0;
          for (let i = 1; i < points.length; i++)
            if (Math.abs(x(points[i]) - target) < Math.abs(x(points[closest]) - target))
              closest = i;
          setIndex(closest);
        }}
      >
        {[0, 0.5, 1].map((f) => (
          <g key={f}>
            <line x1="40" x2="760" y1={y(max * f)} y2={y(max * f)} className="op-chart-grid" />
            <text x="4" y={y(max * f) - 5}>
              {Math.round(max * f)}
            </text>
          </g>
        ))}
        <path
          d={line('meanLatencyMs')}
          fill="none"
          stroke="#aab8ff"
          strokeWidth="2"
          strokeLinejoin="round"
        />
        <defs>
          <linearGradient id={gradient} x1="0" x2="0" y1="0" y2="1">
            <stop offset="0" stopColor="#aab8ff" stopOpacity="0.26" />
            <stop offset="1" stopColor="#aab8ff" stopOpacity="0" />
          </linearGradient>
        </defs>
        <path d={area()} fill={`url(#${gradient})`} />
        {showP95 && (
          <path
            d={line('p95')}
            fill="none"
            stroke="#9ea7bd"
            strokeWidth="1.5"
            strokeDasharray="5 3"
          />
        )}
        {marks.map((d) => {
          const position = Math.min(760, at(Date.parse(d.occurredAt)));
          return (
            <g key={d.id} className="op-deploy-mark">
              <title>{`Deploy ${d.version ?? d.message} · ${date(d.occurredAt)}`}</title>
              <line x1={position} x2={position} y1="25" y2="180" stroke="#f0bf6a" />
              <path
                d={`M${position - 5},192 L${position + 5},192 L${position},182 Z`}
                fill="#f0bf6a"
              />
            </g>
          );
        })}
        <line
          x1={x(selected)}
          x2={x(selected)}
          y1="25"
          y2="180"
          stroke="#eceff8"
          strokeDasharray="3 4"
        />
      </svg>
      {marks.length > 0 && (
        <p className="field-hint">
          ▲ {marks.length} {marks.length === 1 ? 'deploy' : 'deploys'} no período:{' '}
          {marks
            .slice(0, 5)
            .map((d) => d.version ?? date(d.occurredAt))
            .join(', ')}
          {marks.length > 5 ? '…' : ''}
        </p>
      )}
      <div className="op-chart-selection">
        <Button
          variant="ghost"
          disabled={index === 0}
          onClick={() => setIndex(Math.max(0, index - 1))}
        >
          Anterior
        </Button>
        <span aria-live="polite" aria-atomic="true">
          {date(selected.bucket)} · Média {format(selected.meanLatencyMs, ' ms')} · p95{' '}
          {format(selected.p95, ' ms')} · {selected.total} checagens
        </span>
        <Button
          variant="ghost"
          disabled={index >= points.length - 1}
          onClick={() => setIndex(Math.min(points.length - 1, index + 1))}
        >
          Próxima
        </Button>
      </div>
      <details>
        <summary>Ver dados em tabela</summary>
        <div className="table-scroll" tabIndex={0} role="region" aria-label="Dados do gráfico">
          <table>
            <caption className="sr-only">Latência e falhas por minuto observado</caption>
            <thead>
              <tr>
                <th>Minuto</th>
                <th>Média</th>
                <th>p95</th>
                <th>Falhas</th>
              </tr>
            </thead>
            <tbody>
              {points.slice(-100).map((p) => (
                <tr key={p.bucket}>
                  <td>{date(p.bucket)}</td>
                  <td>{format(p.meanLatencyMs, ' ms')}</td>
                  <td>{format(p.p95, ' ms')}</td>
                  <td>{p.failures}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        <p className="field-hint">
          Até 100 minutos recentes na tabela; o gráfico usa todas as amostras do período.
        </p>
      </details>
    </div>
  );
}
