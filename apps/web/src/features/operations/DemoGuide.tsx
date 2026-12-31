import { useState } from 'react';
import { ListSkeleton } from './Skeleton';
import { Link } from 'react-router-dom';
import { useMutation, useQuery } from '@tanstack/react-query';
import { mutate, ops, type Check, type Incident, type Service } from '../../lib/operations';
import { Button, Heading, Panel, ErrorNotice, Status } from './common';

export function demoEvidence(checks: Check[], incidents: Incident[]) {
  return [
    {
      title: 'Serviço saudável',
      done: checks.some((c) => c.outcome === 'HEALTHY'),
      help: 'Uma resposta válida e abaixo do limite comprova o início saudável.',
    },
    {
      title: 'Degradação observada',
      done: checks.some((c) => c.outcome === 'DEGRADED'),
      help: 'O alvo aumenta a latência; compare a resposta HTTP com o tempo medido.',
    },
    {
      title: 'Indisponibilidade observada',
      done: checks.some((c) => c.outcome === 'FAILED'),
      help: 'O alvo retorna HTTP 500. A checagem registra a falha.',
    },
    {
      title: 'Incidente registrado',
      done: incidents.length > 0,
      help: 'Falhas ou degradação persistente abrem um incidente único. Ele pode surgir antes do HTTP 500; reconhecer não significa recuperar.',
    },
    {
      title: 'Recuperação confirmada',
      done: incidents.some((i) => i.status === 'RESOLVED'),
      help: 'Dois sucessos consecutivos encerram o incidente e preservam a timeline.',
    },
  ];
}

// Incidentes reabertos mantêm o id (janela de 30 min), então a linha de base guarda também quantas vezes cada um foi reaberto.
type Run = {
  serviceId: string;
  baselineChecks: Set<string>;
  baselineIncidents: Map<string, number>;
};
const demoInput: Omit<Service, 'id' | 'status' | 'lastCheckAt'> = {
  name: 'Checkout · demonstração',
  description: 'Alvo isolado para demonstração guiada.',
  endpoint: 'demo:checkout',
  environment: 'STAGING',
  ownerName: 'Laboratório',
  tags: 'demo',
  criticality: 'HIGH',
  intervalSeconds: 5,
  timeoutMs: 2500,
  latencyThresholdMs: 500,
  expectedStatus: 200,
  expectedContent: 'ok',
  runbook: 'Conferir HTTP, latência, timeline e duas checagens de recuperação.',
  sloTarget: 99,
  enabled: true,
  publicVisible: false,
};

export function DemoGuide({ admin }: { admin: boolean }) {
  const [run, setRun] = useState<Run | null>(null);
  const config = useQuery({ queryKey: ['demo-config'], queryFn: ops.config });
  const checks = useQuery({
    queryKey: ['ops', 'guided-checks', run?.serviceId],
    queryFn: () => ops.checks(run!.serviceId, 1),
    enabled: !!run,
    refetchInterval: 5000,
  });
  const incidents = useQuery({
    queryKey: ['ops', 'guided-incidents'],
    queryFn: () => ops.incidents(),
    enabled: !!run,
    refetchInterval: 5000,
  });
  const start = useMutation({
    mutationFn: async () => {
      const services = await ops.services();
      const matching = services.find(
        (s) => s.endpoint === 'demo:checkout' && s.name === demoInput.name,
      );
      // Nunca altera um monitor existente: a configuração acelerada é exclusiva deste roteiro.
      const valid =
        matching &&
        matching.enabled &&
        matching.intervalSeconds === 5 &&
        matching.timeoutMs === 2500 &&
        matching.latencyThresholdMs === 500 &&
        matching.expectedStatus === 200 &&
        matching.expectedContent === 'ok';
      if (matching && !valid)
        throw new Error(
          'O serviço da demonstração foi alterado. Revise sua configuração em Serviços antes de iniciar.',
        );
      const service = matching ?? (await ops.save(demoInput));
      const [beforeChecks, beforeIncidents] = await Promise.all([
        ops.checks(service.id, 1),
        ops.incidents(),
      ]);
      await mutate('/api/v1/demo/scenario', { mode: 'scenario' });
      return {
        serviceId: service.id,
        baselineChecks: new Set(beforeChecks.map((c) => c.id)),
        baselineIncidents: new Map(beforeIncidents.map((i) => [i.id, i.reopenedCount ?? 0])),
      };
    },
    onSuccess: setRun,
  });
  const healthy = useMutation({
    mutationFn: () => mutate('/api/v1/demo/scenario', { mode: 'healthy' }),
    onSuccess: () => setRun(null),
  });
  const observedChecks = (checks.data ?? []).filter((c) => !run?.baselineChecks.has(c.id));
  const observedIncidents = (incidents.data ?? []).filter(
    (i) =>
      i.serviceId === run?.serviceId &&
      (!run.baselineIncidents.has(i.id) ||
        (i.reopenedCount ?? 0) > (run.baselineIncidents.get(i.id) ?? 0)),
  );
  const evidence = demoEvidence(observedChecks, observedIncidents);
  return (
    <>
      <Heading
        title="Demonstração guiada"
        description="Um roteiro baseado nas checagens e nos incidentes reais do laboratório."
      />
      {config.isPending ? (
        <ListSkeleton />
      ) : config.error ? (
        <ErrorNotice>{config.error.message}</ErrorNotice>
      ) : !config.data.demoEnabled ? (
        <Panel title="Laboratório necessário">
          <p>
            Este roteiro exige o ambiente de demonstração isolado. Consulte o guia de instalação
            para ativá-lo localmente.
          </p>
        </Panel>
      ) : (
        <>
          <Panel title="Iniciar o roteiro">
            <p>
              O cenário leva cerca de dois minutos: saudável, latência alta, HTTP 500 e recuperação.
              Apenas o alvo fixo do laboratório é usado. Outros monitores desse mesmo simulador
              também verão a mudança.
            </p>
            <p>
              A barra de etapas só avança com evidências retornadas pela API. Se a coleta estiver
              atrasada ou indisponível, a etapa permanece pendente.
            </p>
            {admin ? (
              <div className="op-form-actions">
                <Button
                  pending={start.isPending}
                  disabled={!!run && !evidence.every((e) => e.done)}
                  onClick={() => start.mutate()}
                >
                  Iniciar cenário guiado
                </Button>
                <Button
                  variant="secondary"
                  pending={healthy.isPending}
                  onClick={() => healthy.mutate()}
                >
                  Interromper e recuperar simulador
                </Button>
              </div>
            ) : (
              <p>
                Somente um administrador pode iniciar ou interromper o cenário. Seu acesso permite
                consultar os resultados em Serviços e Incidentes.
              </p>
            )}
            {(start.error || healthy.error) && (
              <ErrorNotice>{(start.error ?? healthy.error)?.message}</ErrorNotice>
            )}
            {healthy.isSuccess && (
              <p role="status">
                Recuperação solicitada. Aguarde a confirmação pelas próximas checagens.
              </p>
            )}
          </Panel>
          {run && (
            <Panel title="Evidências desta execução">
              {(checks.error || incidents.error) && (
                <ErrorNotice>
                  Não foi possível atualizar as evidências. A conclusão das etapas está suspensa até
                  a conexão retornar.
                </ErrorNotice>
              )}
              <ol className="demo-steps" aria-label="Etapas observadas">
                {evidence.map((e) => (
                  <li key={e.title}>
                    <strong>{e.title}</strong>
                    <span>{e.done ? 'Confirmado por dados' : 'Aguardando evidência'}</span>
                    <p>{e.help}</p>
                  </li>
                ))}
              </ol>
              <p role="status" aria-live="polite">
                {evidence.filter((e) => e.done).length} de {evidence.length} etapas confirmadas.
              </p>
              <div className="op-form-actions">
                <Link className="button button-secondary" to={'/services/' + run.serviceId}>
                  Investigar o serviço
                </Link>
                {observedIncidents.map((i) => (
                  <Link key={i.id} className="button button-ghost" to={'/incidents/' + i.id}>
                    <Status value={i.status} /> Abrir incidente
                  </Link>
                ))}
              </div>
              <p className="field-hint">
                Acompanhamento desta execução fica nesta tela; recarregar reinicia o roteiro visual.
                O histórico e os incidentes continuam salvos no banco. Janelas de manutenção podem
                impedir abertura de incidente; o roteiro não as remove.
              </p>
            </Panel>
          )}
        </>
      )}
    </>
  );
}
