import { useState, type FormEvent } from 'react';
import { PageSkeleton, ServicesSkeleton } from './Skeleton';
import { ExportButton } from './ExportButton';
import { ServiceRows } from './ServiceRows';
import { AvailabilityPanel } from './Availability';
import { useFormFocus } from '../../components/accessibility';
import { useNavigate, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ops, mutate, type Service } from '../../lib/operations';
import {
  Beacon,
  Button,
  Change,
  Chart,
  date,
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
  useAction,
} from './common';
/** Uma frase sobre o estado geral, na ordem do que mais pede atenção. */
export function summary(services: Service[]) {
  if (!services.length) return 'Acompanhe se seus sites e APIs estão respondendo.';
  const count = (...states: string[]) => services.filter((s) => states.includes(s.status)).length;
  const down = count('DOWN'),
    slow = count('DEGRADED', 'RECOVERING'),
    unknown = count('UNKNOWN');
  if (down) return `${down} ${down === 1 ? 'serviço fora do ar' : 'serviços fora do ar'} agora.`;
  if (slow) return `${slow} ${slow === 1 ? 'serviço pede' : 'serviços pedem'} atenção.`;
  if (unknown)
    return `${unknown} ${unknown === 1 ? 'serviço está' : 'serviços estão'} sem checagem recente.`;
  if (count('PAUSED') === services.length) return 'Todos os monitoramentos estão pausados.';
  return 'Tudo respondendo normalmente.';
}
export function Services({ canEdit }: { canEdit: boolean }) {
  const [editing, setEditing] = useState<Service | null | undefined>(undefined);
  const data = useQuery({ queryKey: ['ops', 'services'], queryFn: ops.services });
  return (
    <>
      <Heading
        title="Serviços"
        description={data.data ? summary(data.data) : 'Buscando as últimas checagens…'}
      >
        {canEdit && <Button onClick={() => setEditing(null)}>Cadastrar serviço</Button>}
      </Heading>
      {editing !== undefined && (
        <ServiceEditor service={editing} close={() => setEditing(undefined)} />
      )}
      {data.isPending ? (
        <ServicesSkeleton />
      ) : data.isError ? (
        <ErrorNotice>{data.error.message}</ErrorNotice>
      ) : (
        <section className="panel" aria-label="Catálogo de serviços">
          <ServiceRows
            services={data.data}
            label="Serviços cadastrados"
            onEdit={canEdit ? setEditing : undefined}
          />
          {!data.data.length && (
            <Empty>
              Nenhum serviço ainda.
              {canEdit && ' Cadastre o primeiro site ou API que você quer acompanhar.'}
            </Empty>
          )}
        </section>
      )}
    </>
  );
}
function ServiceEditor({ service, close }: { service: Service | null; close: () => void }) {
  const focus = useFormFocus();
  const client = useQueryClient();
  const save = useMutation({
    mutationFn: (body: Omit<Service, 'id' | 'status' | 'lastCheckAt'>) =>
      ops.save(body, service?.id),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['ops'] });
      close();
    },
  });
  function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const f = new FormData(e.currentTarget),
      str = (k: string) => String(f.get(k) ?? '');
    save.mutate({
      name: str('name'),
      description: str('description'),
      endpoint: str('endpoint'),
      environment: str('environment'),
      ownerName: str('ownerName'),
      tags: str('tags'),
      criticality: str('criticality'),
      intervalSeconds: +str('intervalSeconds'),
      timeoutMs: +str('timeoutMs'),
      latencyThresholdMs: +str('latencyThresholdMs'),
      expectedStatus: +str('expectedStatus'),
      expectedContent: str('expectedContent'),
      runbook: str('runbook'),
      sloTarget: +str('sloTarget'),
      enabled: f.has('enabled'),
      publicVisible: f.has('publicVisible'),
    });
  }
  return (
    <Panel title={service ? 'Editar serviço' : 'Novo serviço'}>
      <form
        ref={focus}
        className="op-form op-form-grid"
        onSubmit={submit}
        key={service?.id ?? 'new'}
        onKeyDown={(e) => {
          if (e.key === 'Escape') {
            e.preventDefault();
            close();
          }
        }}
      >
        <label>
          Nome
          <input name="name" required maxLength={100} defaultValue={service?.name} />
        </label>
        <label>
          Ambiente
          <select name="environment" defaultValue={service?.environment ?? 'STAGING'}>
            <option value="PRODUCTION">Produção</option>
            <option value="STAGING">Homologação</option>
            <option value="DEVELOPMENT">Desenvolvimento</option>
          </select>
        </label>
        <label className="op-full">
          Endpoint autorizado
          <input
            name="endpoint"
            required
            maxLength={2048}
            placeholder="https://servico.autorizado.com/health ou demo:checkout"
            defaultValue={service?.endpoint}
          />
          <small>
            Apenas portas padrão, sem credenciais nem query string. O host precisa estar aprovado
            pelo operador (ou o modo internet pública estar ativo) e resolver para IPs públicos.
            demo:checkout exige o ambiente de demonstração.
          </small>
        </label>
        <label>
          Responsável
          <input name="ownerName" maxLength={100} defaultValue={service?.ownerName} />
        </label>
        <label>
          Tags
          <input
            name="tags"
            maxLength={250}
            placeholder="api,pagamentos"
            defaultValue={service?.tags}
          />
        </label>
        <label>
          Criticidade
          <select name="criticality" defaultValue={service?.criticality ?? 'HIGH'}>
            <option value="LOW">Baixa</option>
            <option value="MEDIUM">Média</option>
            <option value="HIGH">Alta</option>
          </select>
        </label>
        {[
          { key: 'intervalSeconds', label: 'Intervalo (segundos)', value: 30, min: 5, max: 3600 },
          { key: 'timeoutMs', label: 'Timeout total (ms)', value: 2500, min: 500, max: 10000 },
          {
            key: 'latencyThresholdMs',
            label: 'Limite de latência (ms)',
            value: 500,
            min: 1,
            max: 10000,
          },
          { key: 'expectedStatus', label: 'HTTP esperado', value: 200, min: 200, max: 299 },
          { key: 'sloTarget', label: 'Meta de sucesso (%)', value: 99, min: 90, max: 99.99 },
        ].map((v) => (
          <label key={v.key}>
            {v.label}
            <input
              name={v.key}
              type="number"
              required
              min={v.min}
              max={v.max}
              step={v.key === 'sloTarget' ? '0.01' : '1'}
              defaultValue={service ? String(service[v.key as keyof Service]) : v.value}
            />
          </label>
        ))}
        <label className="op-full">
          Conteúdo esperado na resposta
          <input
            name="expectedContent"
            maxLength={200}
            placeholder="Opcional: trecho exato, sem dados sensíveis"
            defaultValue={service?.expectedContent}
          />
        </label>
        <label className="op-full">
          Descrição
          <textarea name="description" maxLength={1000} defaultValue={service?.description} />
        </label>
        <label className="op-full">
          Runbook de investigação
          <textarea
            name="runbook"
            maxLength={10000}
            placeholder="Como investigar, recuperar e confirmar a recuperação"
            defaultValue={service?.runbook}
          />
        </label>
        <label className="op-check">
          <input name="enabled" type="checkbox" defaultChecked={service?.enabled ?? true} />{' '}
          Monitoramento ativo
        </label>
        <label className="op-check">
          <input
            name="publicVisible"
            type="checkbox"
            defaultChecked={service?.publicVisible ?? false}
          />{' '}
          Permitir nome/status na página pública
        </label>
        <div className="op-full op-form-actions">
          <Button type="submit" pending={save.isPending}>
            Salvar serviço
          </Button>
          <Button variant="ghost" type="button" onClick={close}>
            Cancelar
          </Button>
        </div>
        {save.error && <ErrorNotice>{save.error.message}</ErrorNotice>}
      </form>
    </Panel>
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
    slo = data.data.slo;
  return (
    <>
      <Heading
        title={s.name}
        description={s.endpoint}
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
      {editing && <ServiceEditor service={s} close={() => setEditing(false)} />}
      <p className="op-inline-state">
        <Status value={s.status} />
        <span>Última checagem: {date(s.lastCheckAt)}</span>
        <span>{environmentNames[s.environment] ?? s.environment}</span>
        {s.ownerName && <span>Responsável: {s.ownerName}</span>}
      </p>
      <MetricCards metrics={data.data.metrics} />
      <Panel title="Latência e observações">
        <Chart
          points={data.data.series}
          deploys={data.data.annotations.filter((a) => a.kind === 'DEPLOY')}
        />
      </Panel>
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
        <Panel title="Runbook e certificado">
          <p className="op-pre">
            {s.runbook || 'Adicione instruções de investigação e recuperação ao editar o serviço.'}
          </p>
          <p className="op-footnote">
            Certificado observado: {date(data.data.certificateExpiresAt[0]?.certificateExpiresAt)}
          </p>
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
