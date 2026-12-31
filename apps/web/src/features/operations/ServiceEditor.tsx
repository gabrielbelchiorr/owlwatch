import { useRef, useState, type FormEvent } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useFormFocus } from '../../components/accessibility';
import { ops, type Service } from '../../lib/operations';
import {
  kindNames,
  monitorKind,
  newService,
  recordTypes,
  siteUrl,
  type MonitorKind,
} from '../../lib/monitors';
import { Button, ErrorNotice, Panel } from './common';
import { ProbeSummary } from './Probe';

const units = [
  { label: 'minutos', seconds: 60 },
  { label: 'horas', seconds: 3600 },
  { label: 'dias', seconds: 86400 },
];
const text = (form: HTMLFormElement, name: string) =>
  String(new FormData(form).get(name) ?? '').trim();

export function ServiceEditor({
  service,
  endpoint = '',
  close,
}: {
  service: Service | null;
  /** Endereço sugerido para um monitor novo. */
  endpoint?: string;
  close: () => void;
}) {
  const focus = useFormFocus();
  const client = useQueryClient();
  const initial = service ?? newService('', endpoint);
  const [kind, setKind] = useState<MonitorKind>(monitorKind(initial.endpoint));
  const [site, setSite] = useState(kind === 'site' ? initial.endpoint : '');
  const more = useRef<HTMLDetailsElement>(null);
  const [host = '', detail = ''] =
    kind === monitorKind(initial.endpoint) && (kind === 'port' || kind === 'dns')
      ? initial.endpoint.slice(6).split(/[:/]/)
      : [];
  const unit =
    [...units].reverse().find((u) => initial.intervalSeconds % u.seconds === 0) ?? units[0];

  const save = useMutation({
    mutationFn: (body: Parameters<typeof ops.save>[0]) => ops.save(body, service?.id),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['ops'] });
      close();
    },
  });
  const test = useMutation({ mutationFn: ops.check });

  function target(form: HTMLFormElement) {
    if (kind === 'heartbeat') return 'heartbeat';
    const name = text(form, 'host').toLowerCase();
    if (kind === 'port') return `tcp://${name}:${text(form, 'port')}`;
    if (kind === 'dns') return `dns://${name}/${text(form, 'record')}`;
    return siteUrl(site);
  }
  function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    if (save.isPending) return;
    const form = e.currentTarget,
      f = new FormData(form),
      number = (name: string, fallback: number) => (f.has(name) ? Number(f.get(name)) : fallback);
    save.mutate({
      name: text(form, 'name'),
      description: text(form, 'description'),
      endpoint: target(form),
      environment: text(form, 'environment'),
      ownerName: text(form, 'ownerName'),
      tags: text(form, 'tags'),
      criticality: text(form, 'criticality'),
      intervalSeconds:
        kind === 'heartbeat'
          ? Math.round(number('every', 1) * number('unit', 86400))
          : number('intervalSeconds', 60),
      timeoutMs: number('timeoutMs', initial.timeoutMs),
      latencyThresholdMs: number('latencyThresholdMs', initial.latencyThresholdMs),
      expectedStatus: number('expectedStatus', initial.expectedStatus),
      expectedContent: text(form, 'expectedContent'),
      contentMode: text(form, 'contentMode') || 'CONTAINS',
      failureThreshold: number('failureThreshold', initial.failureThreshold),
      graceSeconds: Math.round(number('grace', initial.graceSeconds / 60) * 60),
      runbook: text(form, 'runbook'),
      sloTarget: number('sloTarget', 99),
      enabled: f.has('enabled'),
      publicVisible: f.has('publicVisible'),
    });
  }
  const measures = kind !== 'heartbeat';
  return (
    <Panel title={service ? 'Editar serviço' : 'Novo serviço'}>
      <form
        ref={focus}
        className="op-form op-form-grid"
        onSubmit={submit}
        // Um campo inválido dentro da seção fechada impediria o envio sem explicar por quê.
        onInvalidCapture={(e) => {
          if (more.current?.contains(e.target as Node)) more.current.open = true;
        }}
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
          <input name="name" required maxLength={100} defaultValue={initial.name} />
        </label>
        <label>
          Ambiente
          <select name="environment" defaultValue={initial.environment}>
            <option value="PRODUCTION">Produção</option>
            <option value="STAGING">Homologação</option>
            <option value="DEVELOPMENT">Desenvolvimento</option>
          </select>
        </label>
        <fieldset className="op-full op-choice">
          <legend>O que acompanhar</legend>
          {(Object.keys(kindNames) as MonitorKind[]).map((k) => (
            <label key={k}>
              <input
                type="radio"
                name="kind"
                value={k}
                checked={kind === k}
                onChange={() => {
                  setKind(k);
                  test.reset();
                }}
              />
              {kindNames[k]}
            </label>
          ))}
        </fieldset>
        {kind === 'site' && (
          <label className="op-full">
            Endereço do site
            <input
              name="endpoint"
              required
              maxLength={2048}
              placeholder="exemplo.com.br"
              value={site}
              onChange={(e) => {
                setSite(e.target.value);
                test.reset();
              }}
            />
            <small>
              Site ou API com endereço público. Para treinar sem um site real, use demo:checkout.
            </small>
          </label>
        )}
        {(kind === 'port' || kind === 'dns') && (
          <label>
            {kind === 'port' ? 'Servidor' : 'Domínio'}
            <input
              key={kind}
              name="host"
              required
              maxLength={253}
              placeholder={kind === 'port' ? 'mail.exemplo.com.br' : 'exemplo.com.br'}
              defaultValue={host}
            />
          </label>
        )}
        {kind === 'port' && (
          <label>
            Porta
            <input
              name="port"
              type="number"
              required
              min={1}
              max={65535}
              placeholder="587"
              defaultValue={detail}
            />
          </label>
        )}
        {kind === 'dns' && (
          <label>
            Tipo de registro
            <select name="record" defaultValue={detail || 'A'}>
              {recordTypes.map((r) => (
                <option key={r}>{r}</option>
              ))}
            </select>
          </label>
        )}
        {kind === 'heartbeat' ? (
          <>
            <p className="op-full field-hint">
              Para backups e rotinas agendadas. Ao terminar, a tarefa acessa um endereço que você
              recebe depois de salvar; se o sinal não chegar no prazo, um incidente é aberto.
            </p>
            <div className="op-pair">
              <label>
                A tarefa roda a cada
                <input
                  name="every"
                  type="number"
                  required
                  min={1}
                  max={1000}
                  defaultValue={service ? initial.intervalSeconds / unit.seconds : 1}
                />
              </label>
              <label>
                Unidade
                <select name="unit" defaultValue={service ? unit.seconds : 86400}>
                  {units.map((u) => (
                    <option key={u.seconds} value={u.seconds}>
                      {u.label}
                    </option>
                  ))}
                </select>
              </label>
            </div>
            <label>
              Tolerância de atraso (minutos)
              <input
                name="grace"
                type="number"
                required
                min={0}
                max={1440}
                defaultValue={Math.round(initial.graceSeconds / 60)}
              />
            </label>
          </>
        ) : null}
        {(kind === 'site' || kind === 'dns') && (
          <>
            <label className={kind === 'dns' ? 'op-full' : undefined}>
              {kind === 'site' ? 'Conteúdo esperado na resposta' : 'Valor esperado no registro'}
              <input
                name="expectedContent"
                maxLength={200}
                placeholder="Opcional: trecho exato"
                defaultValue={initial.expectedContent}
              />
            </label>
            {kind === 'site' && (
              <label>
                Esse trecho
                <select name="contentMode" defaultValue={initial.contentMode}>
                  <option value="CONTAINS">precisa aparecer</option>
                  <option value="ABSENT">não pode aparecer</option>
                </select>
              </label>
            )}
          </>
        )}
        {measures && (
          <>
            <label>
              Intervalo (segundos)
              <input
                name="intervalSeconds"
                type="number"
                required
                min={5}
                max={3600}
                defaultValue={Math.min(3600, initial.intervalSeconds)}
              />
            </label>
            <label>
              Falhas seguidas antes de avisar
              <input
                name="failureThreshold"
                type="number"
                required
                min={1}
                max={10}
                defaultValue={initial.failureThreshold}
              />
            </label>
          </>
        )}
        <details className="op-full op-more" ref={more}>
          <summary>Mais opções</summary>
          <div className="op-form op-form-grid">
            {measures && (
              <>
                <label>
                  Timeout total (ms)
                  <input
                    name="timeoutMs"
                    type="number"
                    required
                    min={500}
                    max={10000}
                    defaultValue={initial.timeoutMs}
                  />
                </label>
                <label>
                  Considerar lento a partir de (ms)
                  <input
                    name="latencyThresholdMs"
                    type="number"
                    required
                    min={1}
                    max={10000}
                    defaultValue={initial.latencyThresholdMs}
                  />
                </label>
              </>
            )}
            {kind === 'site' && (
              <label>
                HTTP esperado
                <input
                  name="expectedStatus"
                  type="number"
                  required
                  min={100}
                  max={599}
                  defaultValue={initial.expectedStatus}
                />
              </label>
            )}
            <label>
              Meta de sucesso (%)
              <input
                name="sloTarget"
                type="number"
                required
                min={90}
                max={99.99}
                step="0.01"
                defaultValue={initial.sloTarget}
              />
            </label>
            <label>
              Criticidade
              <select name="criticality" defaultValue={initial.criticality}>
                <option value="LOW">Baixa</option>
                <option value="MEDIUM">Média</option>
                <option value="HIGH">Alta</option>
              </select>
            </label>
            <label>
              Responsável
              <input name="ownerName" maxLength={100} defaultValue={initial.ownerName} />
            </label>
            <label>
              Tags
              <input
                name="tags"
                maxLength={250}
                placeholder="api,pagamentos"
                defaultValue={initial.tags}
              />
            </label>
            <label className="op-full">
              Descrição
              <textarea name="description" maxLength={1000} defaultValue={initial.description} />
            </label>
            <label className="op-full">
              Runbook de investigação
              <textarea
                name="runbook"
                maxLength={10000}
                placeholder="Como investigar, recuperar e confirmar a recuperação"
                defaultValue={initial.runbook}
              />
            </label>
          </div>
        </details>
        <label className="op-check">
          <input name="enabled" type="checkbox" defaultChecked={initial.enabled} /> Monitoramento
          ativo
        </label>
        <label className="op-check">
          <input name="publicVisible" type="checkbox" defaultChecked={initial.publicVisible} />{' '}
          Mostrar na página pública
        </label>
        <div className="op-full op-form-actions">
          <Button type="submit" pending={save.isPending}>
            Salvar serviço
          </Button>
          {measures && (
            <Button
              type="button"
              variant="secondary"
              pending={test.isPending}
              onClick={(e) => {
                const form = e.currentTarget.form!;
                test.mutate({
                  target: target(form),
                  expectedStatus: kind === 'site' ? Number(text(form, 'expectedStatus')) : null,
                  expectedContent: text(form, 'expectedContent'),
                  contentMode: text(form, 'contentMode') || 'CONTAINS',
                });
              }}
            >
              Testar antes de salvar
            </Button>
          )}
          <Button variant="ghost" type="button" onClick={close}>
            Cancelar
          </Button>
        </div>
        {(save.error || test.error) && (
          <div className="op-full">
            <ErrorNotice>{(save.error ?? test.error)?.message}</ErrorNotice>
          </div>
        )}
        {test.data && (
          <div className="op-full" role="status">
            <ProbeSummary
              probe={test.data}
              onFollow={
                kind === 'site'
                  ? () => {
                      setSite(new URL(test.data.result.details!.location!, siteUrl(site)).href);
                      test.reset();
                    }
                  : undefined
              }
            />
          </div>
        )}
      </form>
    </Panel>
  );
}
