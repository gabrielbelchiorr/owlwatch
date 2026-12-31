import { useEffect, useState } from 'react';
import { ListSkeleton, PageSkeleton, ServicesSkeleton } from './Skeleton';
import { ExportButton } from './ExportButton';
import { ServiceRows } from './ServiceRows';
import { AvailabilityPanel } from './Availability';
import { ServiceEditor } from './ServiceEditor';
import { ImportServices } from './ImportServices';
import { Timings } from './Probe';
import { address, confirming, monitorKind } from '../../lib/monitors';
import { useLocation, useNavigate, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ops, mutate, type Service } from '../../lib/operations';
import {
  Beacon,
  Button,
  Change,
  Chart,
  date,
  daysLeft,
  Empty,
  environmentNames,
  errorNames,
  ErrorNotice,
  Feedback,
  format,
  Heading,
  MetricCards,
  Panel,
  Status,
  statusNames,
  useAction,
} from './common';
/** Uma frase sobre o estado geral, na ordem do que mais pede atenção. */
export function summary(services: Service[]) {
  if (!services.length) return 'Acompanhe se seus sites e APIs estão respondendo.';
  const count = (...states: string[]) => services.filter((s) => states.includes(s.status)).length;
  const down = count('DOWN'),
    slow = count('DEGRADED', 'RECOVERING'),
    // Uma tarefa que nunca sinalizou ainda está sendo configurada.
    unknown = services.filter(
      (s) => s.status === 'UNKNOWN' && (s.lastCheckAt || s.endpoint !== 'heartbeat'),
    ).length;
  if (down) return `${down} ${down === 1 ? 'serviço fora do ar' : 'serviços fora do ar'} agora.`;
  const checking = services.filter(confirming).length;
  if (slow) return `${slow} ${slow === 1 ? 'serviço pede' : 'serviços pedem'} atenção.`;
  if (checking)
    return `Confirmando falha em ${checking} ${checking === 1 ? 'serviço' : 'serviços'}.`;
  if (unknown)
    return `${unknown} ${unknown === 1 ? 'serviço está' : 'serviços estão'} sem checagem recente.`;
  if (count('PAUSED') === services.length) return 'Todos os monitoramentos estão pausados.';
  return 'Tudo respondendo normalmente.';
}
const order: Record<string, number> = { DOWN: 0, DEGRADED: 1, RECOVERING: 2, UNKNOWN: 3, UP: 4 };
const tagsOf = (s: Service) =>
  s.tags
    .split(',')
    .map((t) => t.trim())
    .filter(Boolean);
export function Services({ canEdit }: { canEdit: boolean }) {
  const { state } = useLocation() as { state: { endpoint?: string } | null };
  const navigate = useNavigate();
  const [suggested] = useState(state?.endpoint);
  // O endereço vale uma vez: recarregar a página não deve reabrir o formulário.
  useEffect(() => {
    if (state?.endpoint) void navigate('.', { replace: true, state: null });
  }, [state, navigate]);
  const [editing, setEditing] = useState<Service | null | undefined>(
    canEdit && suggested ? null : undefined,
  );
  const [importing, setImporting] = useState(false);
  const [search, setSearch] = useState(''),
    [status, setStatus] = useState(''),
    [tag, setTag] = useState(''),
    [sort, setSort] = useState('added');
  const data = useQuery({ queryKey: ['ops', 'services'], queryFn: ops.services });
  const all = data.data ?? [];
  const tags = [...new Set(all.flatMap(tagsOf))].sort((a, b) => a.localeCompare(b, 'pt-BR'));
  const query = search.trim().toLowerCase();
  const shown = all.filter(
    (s) =>
      (!query || `${s.name} ${s.endpoint} ${s.tags}`.toLowerCase().includes(query)) &&
      (!status || s.status === status) &&
      (!tag || tagsOf(s).includes(tag)),
  );
  if (sort === 'name') shown.sort((a, b) => a.name.localeCompare(b.name, 'pt-BR'));
  if (sort === 'status') shown.sort((a, b) => (order[a.status] ?? 9) - (order[b.status] ?? 9));
  return (
    <>
      <Heading
        title="Serviços"
        description={data.data ? summary(data.data) : 'Buscando as últimas checagens…'}
      >
        {canEdit && (
          <div className="op-form-actions">
            <Button variant="secondary" onClick={() => setImporting(!importing)}>
              Importar vários
            </Button>
            <Button onClick={() => setEditing(null)}>Cadastrar serviço</Button>
          </div>
        )}
      </Heading>
      {importing && <ImportServices close={() => setImporting(false)} />}
      {editing !== undefined && (
        <ServiceEditor
          key={editing?.id ?? 'new'}
          service={editing}
          endpoint={suggested}
          close={() => setEditing(undefined)}
        />
      )}
      {data.isPending ? (
        <ServicesSkeleton />
      ) : data.isError ? (
        <ErrorNotice>{data.error.message}</ErrorNotice>
      ) : (
        <>
          {all.length > 1 && (
            <div className="op-toolbar">
              <input
                type="search"
                aria-label="Buscar serviço"
                placeholder="Buscar por nome, endereço ou tag"
                value={search}
                onChange={(e) => setSearch(e.target.value)}
              />
              <select
                aria-label="Filtrar por estado"
                value={status}
                onChange={(e) => setStatus(e.target.value)}
              >
                <option value="">Todos os estados</option>
                {['UP', 'DOWN', 'DEGRADED', 'RECOVERING', 'UNKNOWN', 'PAUSED'].map((v) => (
                  <option key={v} value={v}>
                    {statusNames[v]}
                  </option>
                ))}
              </select>
              {!!tags.length && (
                <select
                  aria-label="Filtrar por tag"
                  value={tag}
                  onChange={(e) => setTag(e.target.value)}
                >
                  <option value="">Todas as tags</option>
                  {tags.map((t) => (
                    <option key={t}>{t}</option>
                  ))}
                </select>
              )}
              <select aria-label="Ordenar" value={sort} onChange={(e) => setSort(e.target.value)}>
                <option value="added">Ordem de cadastro</option>
                <option value="status">Problemas primeiro</option>
                <option value="name">Nome</option>
              </select>
            </div>
          )}
          <section className="panel" aria-label="Catálogo de serviços">
            <ServiceRows
              services={shown}
              label="Serviços cadastrados"
              onEdit={canEdit ? setEditing : undefined}
            />
            {!shown.length && (
              <Empty>
                {all.length ? (
                  'Nenhum serviço com esses filtros.'
                ) : (
                  <>
                    Nenhum serviço ainda.
                    {canEdit && ' Cadastre o primeiro site ou API que você quer acompanhar.'}
                  </>
                )}
              </Empty>
            )}
          </section>
        </>
      )}
    </>
  );
}
function Expiry({ label, at }: { label: string; at: string }) {
  const left = (Date.parse(at) - Date.now()) / 1000;
  return (
    <>
      <dt>{label}</dt>
      <dd title={date(at)}>{left > 0 ? `vence em ${daysLeft(left)}` : `venceu em ${date(at)}`}</dd>
    </>
  );
}
export function ServiceDetail({ canEdit, admin = false }: { canEdit: boolean; admin?: boolean }) {
  const { id = '' } = useParams();
  const navigate = useNavigate();
  const [hours, setHours] = useState(24),
    [page, setPage] = useState(0),
    [editing, setEditing] = useState(false),
    [confirmDelete, setConfirmDelete] = useState(false);
  const data = useQuery({
      queryKey: ['ops', 'service', id, hours],
      queryFn: () => ops.service(id, hours),
    }),
    checks = useQuery({
      queryKey: ['ops', 'checks', id, hours, page],
      queryFn: () => ops.checks(id, hours, page),
    });
  const enabled = useAction<{ enabled: boolean }>(`/api/v1/services/${id}/enabled`),
    schedule = useAction(`/api/v1/services/${id}/windows`),
    annotation = useAction(`/api/v1/services/${id}/annotations`);
  const client = useQueryClient();
  const cancel = useMutation({
    mutationFn: (windowId: string) =>
      mutate(`/api/v1/services/${id}/windows/${windowId}`, undefined, 'DELETE'),
    onSuccess: () => void client.invalidateQueries({ queryKey: ['ops'] }),
  });
  const checkNow = useMutation({ mutationFn: () => ops.checkNow(id) });
  const remove = useMutation({
    mutationFn: () => ops.deleteService(id),
    onSuccess: () => {
      client.removeQueries({ queryKey: ['ops', 'service', id] });
      void client.invalidateQueries({ queryKey: ['ops'] });
      navigate('/services', { replace: true });
    },
  });
  if (data.isPending) return <PageSkeleton metrics />;
  if (data.isError) return <ErrorNotice>{data.error.message}</ErrorNotice>;
  const s = data.data.service,
    slo = data.data.slo,
    kind = monitorKind(s.endpoint),
    latest = page === 0 ? checks.data?.[0] : undefined,
    certificate = data.data.certificateExpiresAt[0]?.certificateExpiresAt;
  return (
    <>
      <Heading
        title={s.name}
        description={kind === 'site' ? s.endpoint : address(s.endpoint)}
        beacon={<Beacon status={s.status} beat={s.lastCheckAt} large />}
      >
        <div className="op-form-actions">
          <select
            aria-label="Período do serviço"
            value={hours}
            onChange={(e) => {
              setHours(+e.target.value);
              setPage(0);
            }}
          >
            <option value={1}>1 hora</option>
            <option value={24}>24 horas</option>
            <option value={168}>7 dias</option>
          </select>
          {canEdit && (
            <>
              {kind !== 'heartbeat' && s.enabled && (
                <Button
                  variant="secondary"
                  pending={checkNow.isPending}
                  onClick={() => checkNow.mutate()}
                >
                  Verificar agora
                </Button>
              )}
              <Button variant="secondary" onClick={() => setEditing(!editing)}>
                Editar
              </Button>
              <Button
                variant="secondary"
                pending={enabled.isPending}
                onClick={() => enabled.mutate({ enabled: !s.enabled })}
              >
                {s.enabled ? 'Pausar' : 'Retomar'}
              </Button>
            </>
          )}
          {admin && !confirmDelete && (
            <Button variant="ghost" onClick={() => setConfirmDelete(true)}>
              Excluir
            </Button>
          )}
        </div>
      </Heading>
      {confirmDelete && (
        <div className="op-warning" role="alertdialog" aria-labelledby="delete-title">
          <strong id="delete-title">Excluir {s.name} definitivamente?</strong>
          <p>
            Checagens, incidentes, janelas e anotações deste serviço serão removidos. O registro de
            auditoria é mantido. Para interromper sem perder histórico, use Pausar.
          </p>
          <div className="op-form-actions">
            <Button pending={remove.isPending} onClick={() => remove.mutate()}>
              Confirmar exclusão
            </Button>
            <Button variant="ghost" onClick={() => setConfirmDelete(false)}>
              Cancelar
            </Button>
          </div>
          {remove.error && <ErrorNotice>{remove.error.message}</ErrorNotice>}
        </div>
      )}
      <Feedback mutation={enabled} />
      {checkNow.error && <ErrorNotice>{checkNow.error.message}</ErrorNotice>}
      {checkNow.isSuccess && (
        <p role="status" className="op-success">
          Checagem pedida. O resultado aparece aqui em instantes.
        </p>
      )}
      {editing && <ServiceEditor service={s} close={() => setEditing(false)} />}
      <p className="op-inline-state">
        <Status value={s.status} label={confirming(s) ? 'Confirmando falha' : undefined} />
        <span>
          {kind === 'heartbeat' ? 'Último sinal' : 'Última checagem'}: {date(s.lastCheckAt)}
        </span>
        <span>{environmentNames[s.environment] ?? s.environment}</span>
        {s.ownerName && <span>Responsável: {s.ownerName}</span>}
      </p>
      <MetricCards metrics={data.data.metrics} latency={kind !== 'heartbeat'} />
      {kind === 'heartbeat' ? (
        canEdit && <HeartbeatPanel id={id} />
      ) : (
        <Panel title="Latência e observações">
          <Chart
            points={data.data.series}
            deploys={data.data.annotations.filter((a) => a.kind === 'DEPLOY')}
          />
        </Panel>
      )}
      {latest?.connectMs != null && (
        <Panel title="Onde o tempo foi gasto">
          <Timings steps={latest} />
        </Panel>
      )}
      <div className="op-columns">
        <Panel title="Meta de confiabilidade">
          <dl className="op-dl">
            <dt>SLO de checagens · {slo.windowDays} dias</dt>
            <dd>{format(slo.target, '%')}</dd>
            <dt>Sucesso observado</dt>
            <dd>{format(slo.successRate, '%')}</dd>
            <dt>Orçamento restante</dt>
            <dd>{format(slo.budgetRemainingPercent, '%')}</dd>
            <dt>Burn rate · 1 hora / 6 horas</dt>
            <dd>
              {format(slo.burn1h, '×')} / {format(slo.burn6h, '×')}
            </dd>
          </dl>
          <p className="op-footnote">
            {slo.sufficientData
              ? 'Há amostras e cobertura estimada suficientes para avaliar alertas de consumo.'
              : 'Amostragem/cobertura insuficiente para alertas de consumo.'}{' '}
            Esta meta descreve checagens, não uptime contínuo.
          </p>
        </Panel>
        <Panel title="Runbook e validades">
          <p className="op-pre">
            {s.runbook || 'Adicione instruções de investigação e recuperação ao editar o serviço.'}
          </p>
          {(certificate || s.domainExpiresAt) && (
            <dl className="op-dl">
              {certificate && <Expiry label="Certificado de segurança" at={certificate} />}
              {s.domainExpiresAt && (
                <Expiry label={`Domínio ${s.domainName}`} at={s.domainExpiresAt} />
              )}
            </dl>
          )}
        </Panel>
      </div>
      <AvailabilityPanel serviceId={id} target={slo.target} />
      <Panel
        title="Histórico de checagens"
        action={
          <ExportButton
            path={`/api/v1/exports/services/${id}/checks.csv?hours=${hours}`}
            label="Exportar checagens CSV"
          />
        }
      >
        {checks.error ? (
          <ErrorNotice>{checks.error.message}</ErrorNotice>
        ) : (
          <>
            <div className="table-scroll" tabIndex={0}>
              <table>
                <caption className="sr-only">Histórico de checagens</caption>
                <thead>
                  <tr>
                    <th>Horário</th>
                    <th>Resultado</th>
                    <th>HTTP</th>
                    <th>Latência</th>
                    <th>Detalhe</th>
                  </tr>
                </thead>
                <tbody>
                  {checks.data?.map((c) => (
                    <tr key={c.id}>
                      <td>{date(c.checkedAt)}</td>
                      <td>
                        <Status value={c.outcome} />
                      </td>
                      <td>{c.httpStatus ?? '—'}</td>
                      <td>{format(c.latencyMs, ' ms')}</td>
                      <td>{c.errorCode ? (errorNames[c.errorCode] ?? c.errorCode) : '—'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <div className="table-pagination">
              <Button variant="ghost" disabled={page === 0} onClick={() => setPage(page - 1)}>
                Anterior
              </Button>
              <span>Página {page + 1}</span>
              <Button
                variant="ghost"
                disabled={(checks.data?.length ?? 0) < 100}
                onClick={() => setPage(page + 1)}
              >
                Próxima
              </Button>
            </div>
          </>
        )}
      </Panel>
      <Panel title="Janelas de manutenção e silenciamento">
        {data.data.windows.map((w) => (
          <article className="op-event" key={w.id}>
            <strong>{w.kind === 'MAINTENANCE' ? 'Manutenção' : 'Silenciamento'}</strong>
            <p>
              {w.reason}
              {w.cancelledAt ? ' · Cancelada' : ''}
            </p>
            <small>
              {date(w.startsAt)} — {date(w.endsAt)}
            </small>
            {canEdit && !w.cancelledAt && new Date(w.endsAt) > new Date() && (
              <Button
                variant="ghost"
                pending={cancel.isPending}
                onClick={() => cancel.mutate(w.id)}
              >
                Encerrar janela
              </Button>
            )}
          </article>
        ))}
        {!data.data.windows.length && <Empty>Sem janelas cadastradas.</Empty>}
        {canEdit && (
          <form
            className="op-form op-form-grid"
            onSubmit={(e) => {
              e.preventDefault();
              const f = new FormData(e.currentTarget);
              schedule.mutate({
                kind: f.get('kind'),
                startsAt: new Date(String(f.get('start'))).toISOString(),
                endsAt: new Date(String(f.get('end'))).toISOString(),
                reason: f.get('reason'),
              });
            }}
          >
            <label>
              Tipo
              <select name="kind">
                <option value="MAINTENANCE">
                  Manutenção: preserva coleta, suspende abertura e exclui amostras do SLO
                </option>
                <option value="SILENCE">Silenciamento: suspende notificações</option>
              </select>
            </label>
            <label>
              Motivo
              <input name="reason" required maxLength={500} />
            </label>
            <label>
              Início
              <input name="start" type="datetime-local" required />
            </label>
            <label>
              Fim
              <input name="end" type="datetime-local" required />
            </label>
            <Button pending={schedule.isPending}>Agendar janela</Button>
            <Feedback mutation={schedule} />
          </form>
        )}
      </Panel>
      <Panel title="Deploys e alterações">
        {!!data.data.deployments?.total && (
          <p className="op-footnote">
            Últimos {data.data.deployments.days} dias: {data.data.deployments.total} deploys,{' '}
            {data.data.deployments.followedByIncident} seguidos de incidente automático em até 60
            minutos ({format(data.data.deployments.rate, '%')}). A proximidade é uma pista, não
            prova de causa.
          </p>
        )}
        {data.data.annotations.map((a) => (
          <Change key={a.id} change={a} />
        ))}
        {!data.data.annotations.length && <Empty>Nenhum deploy ou alteração registrado.</Empty>}
        {canEdit && (
          <form
            className="op-form"
            onSubmit={(e) => {
              e.preventDefault();
              const f = new FormData(e.currentTarget);
              annotation.mutate({ kind: f.get('kind'), message: f.get('message') });
            }}
          >
            <label>
              Tipo
              <select name="kind">
                <option value="DEPLOY">Deploy</option>
                <option value="CHANGE">Alteração</option>
                <option value="NOTE">Observação</option>
              </select>
            </label>
            <label>
              Anotação
              <textarea name="message" required maxLength={1000} />
            </label>
            <Button pending={annotation.isPending}>Registrar anotação</Button>
            <Feedback mutation={annotation} />
          </form>
        )}
      </Panel>
    </>
  );
}

/** Endereço secreto que a tarefa acessa ao terminar. */
function HeartbeatPanel({ id }: { id: string }) {
  const data = useQuery({ queryKey: ['ops', 'heartbeat', id], queryFn: () => ops.heartbeat(id) });
  const [copied, setCopied] = useState(false);
  if (!data.data)
    return data.error ? <ErrorNotice>{data.error.message}</ErrorNotice> : <ListSkeleton />;
  const url = `${window.location.origin}/api/v1/ping/${data.data.token}`;
  return (
    <Panel
      title="Endereço do sinal"
      action={
        <Button
          variant="secondary"
          onClick={() =>
            void navigator.clipboard.writeText(url).then(
              () => setCopied(true),
              () => setCopied(false),
            )
          }
        >
          {copied ? 'Copiado' : 'Copiar endereço'}
        </Button>
      }
    >
      <p className="op-footnote">
        Acesse este endereço no fim da tarefa. Quem o conhece pode enviar sinais, então trate-o como
        uma senha.
      </p>
      <pre className="op-snippet">{url}</pre>
      <details>
        <summary>Exemplos de uso</summary>
        <p className="field-hint">Linux ou macOS, avisando também quando a tarefa falha:</p>
        <pre className="op-snippet">{`./backup.sh && curl -fsS ${url} || curl -fsS ${url}/fail`}</pre>
        <p className="field-hint">Agendador de Tarefas do Windows (PowerShell):</p>
        <pre className="op-snippet">{`Invoke-RestMethod ${url}`}</pre>
      </details>
    </Panel>
  );
}
