import { useParams, Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { ops, type Incident } from '../../lib/operations';
import { saveFile } from '../../lib/downloads';
import {
  Button,
  date,
  Heading,
  Panel,
  Status,
  LoadingState,
  ErrorNotice,
  Feedback,
  useAction,
} from './common';

export function incidentDuration(incident: Incident) {
  if (!incident.resolvedAt) return null;
  const seconds = Math.max(
    0,
    Math.round((Date.parse(incident.resolvedAt) - Date.parse(incident.openedAt)) / 1000),
  );
  return `${Math.floor(seconds / 60)} min ${seconds % 60} s`;
}

export function incidentReportText(incident: Incident) {
  return [
    'Owlwatch · Relatório de incidente',
    `Referência: ${incident.id}`,
    `Serviço: ${incident.serviceName}`,
    `Título: ${incident.title}`,
    `Severidade: ${incident.severity}`,
    `Estado: ${incident.status}`,
    `Aberto em: ${incident.openedAt}`,
    `Reconhecido em: ${incident.acknowledgedAt ?? 'Não registrado'}`,
    `Resolvido em: ${incident.resolvedAt ?? 'Ainda ativo'}`,
    `Duração: ${incidentDuration(incident) ?? 'Em andamento'}`,
    '',
    'RESOLUÇÃO',
    incident.resolutionNote || 'Não registrada.',
    '',
    'IMPACTO, CAUSA E AÇÕES PREVENTIVAS',
    incident.postmortem ||
      'Revisão ainda não registrada. Não inferir impacto ou causa a partir das checagens.',
    '',
    'EVIDÊNCIAS DA LINHA DO TEMPO',
    ...(incident.events ?? []).map((e) => `${e.occurredAt} · ${e.eventType}\n${e.message}`),
    '',
    'O relatório contém informações internas da organização. Revisar antes de compartilhar.',
  ].join('\n');
}

export function IncidentReport() {
  const { id = '' } = useParams();
  const query = useQuery({ queryKey: ['ops', 'incident', id], queryFn: () => ops.incident(id) });
  if (query.isPending) return <LoadingState />;
  if (query.error) return <ErrorNotice>{query.error.message}</ErrorNotice>;
  const incident = query.data;
  return (
    <article className="incident-report">
      <Heading
        title="Relatório pós-incidente"
        description={`${incident.serviceName} · ${incident.id}`}
      >
        <div className="op-form-actions report-actions">
          <Link className="button button-ghost" to={'/incidents/' + id}>
            Voltar ao incidente
          </Link>
          <Button
            variant="secondary"
            onClick={() =>
              saveFile(
                new Blob([incidentReportText(incident)], { type: 'text/plain;charset=utf-8' }),
                `incident-${incident.id}.txt`,
              )
            }
          >
            Baixar relatório TXT
          </Button>
          <Button onClick={() => window.print()}>Imprimir / salvar PDF</Button>
        </div>
      </Heading>
      <Panel title={incident.title}>
        <Status value={incident.status} /> <Status value={incident.severity} />
        <dl className="op-dl">
          <dt>Início</dt>
          <dd>{date(incident.openedAt)}</dd>
          <dt>Reconhecimento</dt>
          <dd>{date(incident.acknowledgedAt)}</dd>
          <dt>Recuperação</dt>
          <dd>{date(incident.resolvedAt)}</dd>
          <dt>Duração</dt>
          <dd>{incidentDuration(incident) ?? 'Em andamento'}</dd>
        </dl>
        <p className="op-pre">{incident.resolutionNote || 'Resolução ainda não registrada.'}</p>
      </Panel>
      <Panel title="Impacto, causa e ações preventivas">
        <p className="op-pre">
          {incident.postmortem ||
            'Revisão ainda não registrada. O monitoramento não determina sozinho o impacto para usuários nem a causa raiz.'}
        </p>
      </Panel>
      <Panel title="Evidências e sequência dos eventos">
        {incident.events?.map((event) => (
          <article className="op-event" key={event.id}>
            <strong>{event.eventType}</strong>
            <p className="op-pre">{event.message}</p>
            <time dateTime={event.occurredAt}>{date(event.occurredAt)}</time>
          </article>
        ))}
      </Panel>
      <p className="field-hint">
        Documento interno. Revise os comentários e dados da organização antes de compartilhar. O PDF
        é gerado pela impressão do navegador.
      </p>
    </article>
  );
}

export function PostmortemEditor({ incident }: { incident: Incident }) {
  const save = useAction(`/api/v1/incidents/${incident.id}/actions`);
  return (
    <Panel title="Preparar revisão pós-incidente">
      <p>
        Registre impacto observado, causa comprovada e ações com responsável e prazo. Esta revisão
        substitui o texto anterior e deixa uma entrada na auditoria.
      </p>
      <form
        className="op-form"
        onSubmit={(e) => {
          e.preventDefault();
          const f = new FormData(e.currentTarget);
          save.mutate({
            action: 'POSTMORTEM',
            message: `IMPACTO OBSERVADO\n${f.get('impact')}\n\nCAUSA E EVIDÊNCIAS\n${f.get('cause')}\n\nAÇÕES PREVENTIVAS, RESPONSÁVEL E PRAZO\n${f.get('actions')}`,
          });
        }}
      >
        <label>
          Impacto observado
          <textarea name="impact" required maxLength={2000} />
        </label>
        <label>
          Causa e evidências
          <textarea name="cause" required maxLength={3000} />
        </label>
        <label>
          Ações preventivas, responsável e prazo
          <textarea name="actions" required maxLength={3000} />
        </label>
        {incident.postmortem && (
          <label className="op-check">
            <input type="checkbox" required />
            Confirmo a substituição da revisão existente.
          </label>
        )}
        <Button pending={save.isPending}>Salvar revisão estruturada</Button>
        <Feedback mutation={save} />
      </form>
    </Panel>
  );
}
