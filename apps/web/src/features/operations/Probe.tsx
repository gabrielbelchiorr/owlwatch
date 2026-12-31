import type { Probe } from '../../lib/operations';
import { date, errorNames, format, Status } from './common';

type Steps = {
  dnsMs?: number | null;
  connectMs?: number | null;
  tlsMs?: number | null;
  firstByteMs?: number | null;
  latencyMs?: number | null;
};

/** Etapas de uma requisição em cascata, como na aba Rede do navegador. */
export function Timings({ steps }: { steps: Steps }) {
  const { dnsMs, connectMs, tlsMs, firstByteMs, latencyMs } = steps;
  if (connectMs == null && firstByteMs == null) return null;
  const known = (connectMs ?? 0) + (tlsMs ?? 0) + (firstByteMs ?? 0);
  const rows = [
    { label: 'Encontrar o servidor (DNS)', ms: dnsMs },
    { label: 'Conectar', ms: connectMs },
    { label: 'Conexão segura (TLS)', ms: tlsMs },
    { label: 'Servidor preparar a resposta', ms: firstByteMs },
    {
      label: 'Baixar o conteúdo',
      ms: firstByteMs == null || latencyMs == null ? null : Math.max(0, latencyMs - known),
    },
  ].filter((r): r is { label: string; ms: number } => r.ms != null);
  const total = Math.max(
    1,
    rows.reduce((sum, r) => sum + r.ms, 0),
  );
  let start = 0;
  return (
    <ul className="timings" aria-label="Tempo de cada etapa">
      {rows.map((r) => {
        const left = (100 * start) / total;
        start += r.ms;
        return (
          <li key={r.label}>
            <span>{r.label}</span>
            <span className="timings-track" aria-hidden="true">
              <span style={{ marginLeft: `${left}%`, width: `${(100 * r.ms) / total}%` }} />
            </span>
            <strong>{format(r.ms, ' ms')}</strong>
          </li>
        );
      })}
    </ul>
  );
}

export function ProbeSummary({ probe, onFollow }: { probe: Probe; onFollow?: () => void }) {
  const { result } = probe;
  const details = result.details;
  return (
    <div className="probe">
      <p className="op-inline-state">
        <Status value={probe.up ? 'HEALTHY' : 'FAILED'} />
        {result.httpStatus != null && <span>HTTP {result.httpStatus}</span>}
        {result.latencyMs != null && <span>{format(result.latencyMs, ' ms')}</span>}
        {details?.address && <span>{details.address}</span>}
      </p>
      {result.errorCode && <p>{errorNames[result.errorCode] ?? result.errorCode}.</p>}
      {details?.location && (
        <p>
          O endereço redireciona para <strong>{details.location}</strong>.{' '}
          {onFollow && (
            <button type="button" className="link-button" onClick={onFollow}>
              Usar o endereço final
            </button>
          )}
        </p>
      )}
      <Timings steps={{ ...details, latencyMs: result.latencyMs }} />
      {result.certificateExpiresAt && (
        <p className="op-footnote">Certificado válido até {date(result.certificateExpiresAt)}.</p>
      )}
      {details?.evidence && (
        <details>
          <summary>Ver o que o servidor respondeu</summary>
          <pre className="op-snippet">{details.evidence}</pre>
        </details>
      )}
    </div>
  );
}
