import { useState } from 'react';
import { ListSkeleton } from './Skeleton';
import { useQuery } from '@tanstack/react-query';
import { ops, type Availability } from '../../lib/operations';
import { ErrorNotice, Panel, format, percent } from './common';

const DAY = 86_400_000;
const dayLabel = (day: string) =>
  new Date(`${day}T00:00:00Z`).toLocaleDateString('pt-BR', { timeZone: 'UTC' });

/** Um item por dia do período, inclusive os dias sem dados consolidados. */
export function fillDays<T extends { day: string; total: number }>(
  from: string,
  count: number,
  daily: T[],
  good: (row: T) => number,
) {
  const byDay = new Map(daily.map((d) => [d.day, d]));
  const start = Date.parse(from);
  return Array.from({ length: count }, (_, i) => {
    const day = new Date(start + i * DAY).toISOString().slice(0, 10);
    const row = byDay.get(day);
    return {
      day,
      total: row ? Number(row.total) : 0,
      rate: row && Number(row.total) > 0 ? (100 * good(row)) / Number(row.total) : null,
    };
  });
}
export const availabilityDays = (data: Availability) =>
  fillDays(data.from, data.days, data.daily, (d) => Number(d.healthy));

/** Decorativo para o leitor de tela: quem usa descreve o período em texto ao lado. */
export function UptimeBars({
  days,
  target,
}: {
  days: ReturnType<typeof availabilityDays>;
  target: number;
}) {
  const tone = (rate: number | null) =>
    rate == null
      ? 'uptime-empty'
      : rate >= target
        ? 'uptime-ok'
        : rate >= 90
          ? 'uptime-warn'
          : 'uptime-bad';
  return (
    <>
      <div className="op-uptime" aria-hidden="true">
        {days.map((d) => (
          <span
            key={d.day}
            className={tone(d.rate)}
            title={`${dayLabel(d.day)}: ${d.rate == null ? 'sem dados' : percent(d.rate)}`}
          />
        ))}
      </div>
      <div className="op-uptime-axis" aria-hidden="true">
        <span>{dayLabel(days[0].day)}</span>
        <span>Hoje</span>
      </div>
    </>
  );
}

export function AvailabilityStrip({ data, target }: { data: Availability; target: number }) {
  const days = availabilityDays(data);
  const below = days.filter((d) => d.rate != null && d.rate < target);
  return (
    <>
      <p className="op-uptime-summary">
        <strong>{format(data.successRate, '%')}</strong> das checagens saudáveis em {data.days} dias
        {data.total > 0 ? ` (${format(data.total)} checagens)` : ' · ainda sem dados consolidados'}
      </p>
      <UptimeBars days={days} target={target} />
      <p className="op-footnote">
        {below.length === 0
          ? `Nenhum dia abaixo da meta de ${format(target, '%')}.`
          : `${below.length} ${below.length === 1 ? 'dia' : 'dias'} abaixo da meta de ${format(target, '%')}: ${below
              .slice(0, 5)
              .map((d) => `${dayLabel(d.day)} (${format(d.rate, '%')})`)
              .join(', ')}${below.length > 5 ? ` e mais ${below.length - 5}` : ''}.`}{' '}
        Consolidado de hora em hora em UTC; inclui janelas de manutenção, ao contrário do SLO.
      </p>
    </>
  );
}

export function AvailabilityPanel({ serviceId, target }: { serviceId: string; target: number }) {
  const [days, setDays] = useState(30);
  const data = useQuery({
    queryKey: ['ops', 'availability', serviceId, days],
    queryFn: () => ops.availability(serviceId, days),
  });
  return (
    <Panel
      title="Disponibilidade diária"
      action={
        <select
          aria-label="Período de disponibilidade"
          value={days}
          onChange={(e) => setDays(+e.target.value)}
        >
          <option value={30}>30 dias</option>
          <option value={90}>90 dias</option>
        </select>
      }
    >
      {data.isPending ? (
        <ListSkeleton />
      ) : data.isError ? (
        <ErrorNotice>{data.error.message}</ErrorNotice>
      ) : (
        <AvailabilityStrip data={data.data} target={target} />
      )}
    </Panel>
  );
}
