import { ExportButton } from './ExportButton';
import { DependencyHint } from './Dependencies';
import { ListSkeleton, PageSkeleton } from './Skeleton';
import { PostmortemEditor } from './IncidentReport';
import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ops } from '../../lib/operations';
import {
  Button,
  Change,
  date,
  Empty,
  ErrorNotice,
  eventNames,
  Feedback,
  Heading,
  Panel,
  Status,
  useAction,
} from './common';
export function Incidents({ canEdit = false }: { canEdit?: boolean }) {
  const [status, setStatus] = useState(''),
    [page, setPage] = useState(0),
    [exportHours, setExportHours] = useState(168),
    [opening, setOpening] = useState(false);
  const data = useQuery({
    queryKey: ['ops', 'incidents', status, page],
    queryFn: () => ops.incidents(status, page),
  });
  return (
    <>
      <Heading
        title="Incidentes"
        description="Reconhecimento, investigação e recuperação com histórico auditável."
      >
        {canEdit && (
          <Button variant="secondary" onClick={() => setOpening(!opening)}>
            Abrir incidente manual
          </Button>
        )}
        <select
          aria-label="Filtrar incidentes"
          value={status}
          onChange={(e) => {
            setStatus(e.target.value);
            setPage(0);
          }}
        >
          <option value="">Todos</option>
          <option value="OPEN">Abertos</option>
          <option value="ACKNOWLEDGED">Reconhecidos</option>
          <option value="RESOLVED">Resolvidos</option>
        </select>
      </Heading>
      {opening && <ManualIncident close={() => setOpening(false)} />}
      <Panel
        title="Histórico de incidentes"
        action={
          <div className="op-form-actions">
            <label>
              Período do CSV de incidentes
              <select value={exportHours} onChange={(e) => setExportHours(Number(e.target.value))}>
                <option value={1}>1 hora</option>
                <option value={24}>24 horas</option>
                <option value={168}>7 dias</option>
              </select>
            </label>
            <ExportButton
              key={`${status}-${exportHours}`}
              path={`/api/v1/exports/incidents.csv?hours=${exportHours}&status=${status}`}
              label="Exportar incidentes CSV"
            />
          </div>
        }
      >
        {data.isPending ? (
          <ListSkeleton />
        ) : data.error ? (
          <ErrorNotice>{data.error.message}</ErrorNotice>
        ) : (
          <>
            <div className="table-scroll" tabIndex={0}>
              <table>
                <caption className="sr-only">Incidentes registrados</caption>
                <thead>
                  <tr>
                    <th>Incidente</th>
                    <th>Severidade</th>
                    <th>Estado</th>
                    <th>Aberto em</th>
                  </tr>
                </thead>
                <tbody>
                  {data.data.map((i) => (
                    <tr key={i.id}>
                      <td>
                        <Link to={'/incidents/' + i.id}>{i.title}</Link>
                        <small className="op-cell-note">
                          {i.serviceName}
                          {i.source === 'MANUAL' ? ' · manual' : ''}
                          {i.reopenedCount ? ` · reaberto ${i.reopenedCount}×` : ''}
                        </small>
                      </td>
                      <td>
                        <Status value={i.severity} />
                      </td>
                      <td>
                        <Status value={i.status} />
                      </td>
                      <td>{date(i.openedAt)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            {!data.data.length && <Empty>Nenhum incidente neste filtro.</Empty>}
            <div className="table-pagination">
              <Button variant="ghost" disabled={!page} onClick={() => setPage(page - 1)}>
                Anterior
              </Button>
              <span>Página {page + 1}</span>
              <Button
                variant="ghost"
                disabled={data.data.length < 50}
                onClick={() => setPage(page + 1)}
              >
                Próxima
              </Button>
            </div>
          </>
        )}
      </Panel>
    </>
  );
}
export function IncidentDetail({ canEdit }: { canEdit: boolean }) {
  const { id = '' } = useParams();
  const data = useQuery({ queryKey: ['ops', 'incident', id], queryFn: () => ops.incident(id) }),
    team = useQuery({ queryKey: ['ops', 'team'], queryFn: ops.team });
  const action = useAction(`/api/v1/incidents/${id}/actions`);
  if (data.isPending) return <PageSkeleton />;
  if (data.error) return <ErrorNotice>{data.error.message}</ErrorNotice>;
  const incident = data.data;
  return (
    <>
      <Heading
        title={incident.title}
        description={`${incident.serviceName} · Aberto em ${date(incident.openedAt)}`}
      >
        <div className="op-form-actions">
          <Status value={incident.status} />
          <Link className="button button-secondary" to={`/incidents/${id}/report`}>
            Abrir relatório pós-incidente
          </Link>
        </div>
      </Heading>
      <Feedback mutation={action} />
      {incident.status !== 'RESOLVED' && <DependencyHint />}
      <div className="op-columns">
        <Panel title="Contexto">
          <dl className="op-dl">
            <dt>Severidade</dt>
            <dd>
              <Status value={incident.severity} />
            </dd>
            <dt>Reconhecido em</dt>
            <dd>{date(incident.acknowledgedAt)}</dd>
            <dt>Resolvido em</dt>
            <dd>{date(incident.resolvedAt)}</dd>
            <dt>Responsável</dt>
            <dd>
              {incident.assignedName ??
                team.data?.find((m) => m.id === incident.assignedTo)?.displayName ??
                'Não atribuído'}
            </dd>
            <dt>Origem</dt>
            <dd>
              {incident.source === 'MANUAL'
                ? 'Aberto manualmente (não fecha sozinho)'
                : 'Detecção automática'}
              {incident.reopenedCount ? ` · reaberto ${incident.reopenedCount}×` : ''}
            </dd>
          </dl>
          <Link className="button button-secondary" to={'/services/' + incident.serviceId}>
            Investigar serviço
          </Link>
          {canEdit && incident.status === 'OPEN' && (
            <Button
              pending={action.isPending}
              onClick={() => action.mutate({ action: 'ACKNOWLEDGE' })}
            >
              Reconhecer incidente
            </Button>
          )}
        </Panel>
        <Panel title="Runbook">
          <p className="op-pre">
            {incident.runbook || 'Nenhuma instrução cadastrada para este serviço.'}
          </p>
        </Panel>
      </div>
      {incident.evidence && (
        <Panel title="O que foi observado na falha">
          <pre className="op-snippet">{incident.evidence}</pre>
          <p className="op-footnote">
            Resposta recebida no momento da abertura, guardada como prova. Cookies e outros
            cabeçalhos sensíveis ficam de fora.
          </p>
        </Panel>
      )}
      {!!incident.recentChanges?.length && (
        <Panel title="Mudanças antes do incidente">
          <p className="op-footnote">
            Registradas na hora anterior à abertura. A proximidade é uma pista para investigar, não
            prova de causa.
          </p>
          {incident.recentChanges.map((c) => (
            <Change key={c.id} change={c} />
          ))}
        </Panel>
      )}
      {canEdit && (
        <Panel title="Registrar ação">
          <form
            className="op-form"
            onSubmit={(e) => {
              e.preventDefault();
              const f = new FormData(e.currentTarget);
              action.mutate({
                action: f.get('action'),
                message: f.get('message'),
                assigneeId: f.get('assigneeId') || null,
              });
            }}
          >
            <label>
              Ação
              <select name="action">
                <option value="COMMENT">Comentar investigação</option>
                <option value="ASSIGN">Atribuir responsável</option>
                <option value="RESOLVE">Resolver incidente</option>
              </select>
            </label>
            <label>
              Responsável
              <select name="assigneeId">
                <option value="">Selecione para atribuir</option>
                {team.data
                  ?.filter((m) => m.role !== 'VIEWER')
                  .map((m) => (
                    <option key={m.id} value={m.id}>
                      {m.displayName}
                    </option>
                  ))}
              </select>
            </label>
            <label>
              Comentário ou revisão
              <textarea
                name="message"
                maxLength={10000}
                placeholder="Registre evidências, causa, recuperação e ações preventivas."
              />
            </label>
            <p className="field-hint">
              {incident.source === 'MANUAL'
                ? 'Este incidente foi aberto por uma pessoa: descreva a resolução para encerrá-lo.'
                : 'Para resolver, o serviço precisa de uma checagem saudável recente ou estar pausado.'}{' '}
              Reconhecer não altera o estado do serviço.
            </p>
            <Button pending={action.isPending}>Registrar ação</Button>
          </form>
        </Panel>
      )}
      {canEdit && incident.status === 'RESOLVED' && <PostmortemEditor incident={incident} />}
      <Panel title="Linha do tempo">
        {incident.events?.map((e) => (
          <article className="op-event" key={e.id}>
            <strong>{eventNames[e.eventType] ?? e.eventType}</strong>
            <p className="op-pre">{e.message}</p>
            <small>
              {date(e.occurredAt)} · {e.actorName ?? 'Owlwatch'}
            </small>
          </article>
        ))}
      </Panel>
      {incident.postmortem && (
        <Panel title="Revisão pós-incidente">
          <p className="op-pre">{incident.postmortem}</p>
        </Panel>
      )}
    </>
  );
}
export function Notifications({ readOnly = false }: { readOnly?: boolean }) {
  const data = useQuery({ queryKey: ['ops', 'notifications'], queryFn: ops.notifications });
  const all = useAction('/api/v1/notifications/read-all');
  return (
    <>
      <Heading
        title="Notificações"
        description="Aberturas, escalonamentos, certificados e recuperação dos seus serviços."
      >
        {!readOnly && data.data?.some((n) => !n.readAt) && (
          <Button variant="secondary" pending={all.isPending} onClick={() => all.mutate(undefined)}>
            Marcar todas como lidas
          </Button>
        )}
      </Heading>
      {all.error && <ErrorNotice>{all.error.message}</ErrorNotice>}
      {data.isPending ? (
        <ListSkeleton />
      ) : data.error ? (
        <ErrorNotice>{data.error.message}</ErrorNotice>
      ) : (
        <Panel title="Central de notificações">
          {data.data.map((n) => (
            <Notice key={n.id} notice={n} readOnly={readOnly} />
          ))}
          {!data.data.length && <Empty>Sem notificações no momento.</Empty>}
        </Panel>
      )}
    </>
  );
}
function Notice({
  notice: n,
  readOnly,
}: {
  notice: import('../../lib/operations').Notice;
  readOnly: boolean;
}) {
  const mark = useAction(`/api/v1/notifications/${n.id}/read`);
  return (
    <article className={`op-event ${n.readAt ? 'op-read' : ''}`}>
      <Status value={n.severity} />
      <h3>{n.linkPath ? <Link to={n.linkPath}>{n.title}</Link> : n.title}</h3>
      <p>{n.message}</p>
      <small>{date(n.createdAt)}</small>
      {!n.readAt && !readOnly && (
        <Button variant="ghost" pending={mark.isPending} onClick={() => mark.mutate(undefined)}>
          Marcar como lida
        </Button>
      )}
      <Feedback mutation={mark} />
    </article>
  );
}
function ManualIncident({ close }: { close: () => void }) {
  const client = useQueryClient();
  const services = useQuery({ queryKey: ['ops', 'services'], queryFn: ops.services });
  const open = useMutation({
    mutationFn: ops.openIncident,
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['ops'] });
      close();
    },
  });
  return (
    <Panel title="Abrir incidente manual">
      <form
        className="op-form op-form-grid"
        onSubmit={(e) => {
          e.preventDefault();
          if (open.isPending) return;
          const f = new FormData(e.currentTarget);
          open.mutate({
            serviceId: String(f.get('serviceId')),
            severity: String(f.get('severity')),
            title: String(f.get('title')),
            message: String(f.get('message') ?? ''),
          });
        }}
      >
        <label>
          Serviço afetado
          <select name="serviceId" required>
            {services.data?.map((s) => (
              <option key={s.id} value={s.id}>
                {s.name}
              </option>
            ))}
          </select>
        </label>
        <label>
          Severidade
          <select name="severity" defaultValue="WARNING">
            <option value="WARNING">Atenção</option>
            <option value="CRITICAL">Crítico</option>
          </select>
        </label>
        <label className="op-full">
          Título
          <input
            name="title"
            required
            maxLength={200}
            placeholder="Ex.: clientes relatam erro no pagamento"
          />
        </label>
        <label className="op-full">
          Contexto inicial
          <textarea
            name="message"
            maxLength={10000}
            placeholder="Sintomas, quem reportou, impacto conhecido"
          />
        </label>
        <p className="field-hint op-full">
          Use para problemas que as checagens não enxergam. Incidentes manuais só são encerrados por
          uma pessoa.
        </p>
        <div className="op-full op-form-actions">
          <Button pending={open.isPending} disabled={!services.data?.length}>
            Abrir incidente
          </Button>
          <Button variant="ghost" type="button" onClick={close}>
            Cancelar
          </Button>
        </div>
        {open.error && <ErrorNotice>{open.error.message}</ErrorNotice>}
      </form>
    </Panel>
  );
}
