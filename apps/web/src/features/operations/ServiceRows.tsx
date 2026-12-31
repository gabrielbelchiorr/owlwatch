import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { ops, type Beat, type Service } from '../../lib/operations';
import { address, confirming, monitorKind } from '../../lib/monitors';
import { Beacon, Button, duration, environmentNames, format, Pulse, Status } from './common';
import { PulseSkeleton } from './Skeleton';

/** "há 12 s", atualizado enquanto a tela está aberta. */
function useNow() {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 5000);
    return () => clearInterval(timer);
  }, []);
  return now;
}

export function ServiceRows({
  services,
  label,
  onEdit,
}: {
  services: Service[];
  label: string;
  onEdit?: (service: Service) => void;
}) {
  const now = useNow();
  const pulse = useQuery({ queryKey: ['ops', 'pulse'], queryFn: ops.pulse });
  const beats = useMemo(() => {
    const groups = new Map<string, Beat[]>();
    for (const beat of pulse.data ?? []) {
      const group = groups.get(beat.serviceId);
      if (group) group.push(beat);
      else groups.set(beat.serviceId, [beat]);
    }
    return groups;
  }, [pulse.data]);
  return (
    <ul className="service-rows" aria-label={label}>
      {services.map((s) => {
        const recent = beats.get(s.id) ?? [];
        const heartbeat = monitorKind(s.endpoint) === 'heartbeat';
        const ago = s.lastCheckAt
          ? `há ${duration((now - Date.parse(s.lastCheckAt)) / 1000)}`
          : 'sem checagem';
        return (
          <li className="service-row" key={s.id}>
            <div className="service-identity">
              <Beacon status={s.status} beat={s.lastCheckAt} />
              <div>
                <Link to={'/services/' + s.id}>{s.name}</Link>
                <small>{address(s.endpoint)}</small>
              </div>
            </div>
            {recent.length ? (
              <Pulse beats={recent} />
            ) : pulse.isPending ? (
              <PulseSkeleton />
            ) : (
              <span className="pulse-waiting">
                {!s.enabled
                  ? 'Monitoramento pausado'
                  : heartbeat
                    ? 'Aguardando o primeiro sinal da tarefa'
                    : 'Aguardando a primeira checagem'}
              </span>
            )}
            <div className="service-latency">
              {heartbeat ? (
                <>
                  <strong>{s.lastCheckAt ? ago : '—'}</strong>
                  <small>último sinal</small>
                </>
              ) : (
                <>
                  <strong>{format(recent.at(-1)?.latencyMs, ' ms')}</strong>
                  <small>{ago}</small>
                </>
              )}
            </div>
            <div>
              <Status value={s.status} label={confirming(s) ? 'Confirmando falha' : undefined} />
              <small>{environmentNames[s.environment] ?? s.environment}</small>
            </div>
            {onEdit && (
              <Button variant="ghost" onClick={() => onEdit(s)} aria-label={`Editar ${s.name}`}>
                Editar
              </Button>
            )}
          </li>
        );
      })}
    </ul>
  );
}
