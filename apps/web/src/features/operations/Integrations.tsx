import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { mutate, type AlertChannel, type IntegrationToken, ops } from '../../lib/operations';
import { Button, date, deliveryNames, Empty, ErrorNotice, Feedback, Panel } from './common';

const providers: Record<string, string> = { DISCORD: 'Discord', SLACK: 'Slack' };

export function AlertChannels() {
  const client = useQueryClient();
  const channels = useQuery({ queryKey: ['ops', 'channels'], queryFn: ops.channels });
  const create = useMutation({
    mutationFn: ({ body }: { body: Record<string, unknown>; form: HTMLFormElement }) =>
      mutate('/api/v1/notifications/channels', body),
    onSuccess: (_, { form }) => {
      // A URL é uma credencial: não fica no campo depois de salva.
      form.reset();
      void client.invalidateQueries({ queryKey: ['ops', 'channels'] });
    },
  });
  return (
    <Panel title="Canais de alerta">
      <p className="op-footnote">
        Aberturas, escalonamentos e recuperações chegam ao Discord ou ao Slack com a causa observada
        e o link do incidente. Silenciamentos também valem para os canais.
      </p>
      {channels.error && <ErrorNotice>{channels.error.message}</ErrorNotice>}
      {channels.data?.map((c) => (
        <Channel key={c.id} channel={c} />
      ))}
      {channels.data?.length === 0 && <Empty>Nenhum canal cadastrado.</Empty>}
      <form
        className="op-form op-form-grid"
        onSubmit={(e) => {
          e.preventDefault();
          if (create.isPending) return;
          const f = new FormData(e.currentTarget);
          create.mutate({ body: Object.fromEntries(f), form: e.currentTarget });
        }}
      >
        <label>
          Provedor
          <select name="kind">
            {Object.entries(providers).map(([value, label]) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </select>
        </label>
        <label>
          Nome do canal
          <input name="name" required minLength={2} maxLength={60} placeholder="Ex.: Plantão" />
        </label>
        <label className="op-full">
          URL do webhook
          <input
            name="url"
            type="password"
            required
            maxLength={300}
            autoComplete="off"
            placeholder="https://discord.com/api/webhooks/…"
          />
          <small>
            No Discord: Configurações do canal → Integrações → Webhooks. O endereço é guardado
            cifrado e não volta a ser exibido.
          </small>
        </label>
        <label>
          Alertas enviados
          <select name="minimumSeverity">
            <option value="WARNING">Atenção e crítico</option>
            <option value="CRITICAL">Somente crítico e recuperação</option>
          </select>
        </label>
        <div className="op-full op-form-actions">
          <Button pending={create.isPending}>Adicionar canal</Button>
          <Feedback mutation={create} />
        </div>
      </form>
    </Panel>
  );
}

function Channel({ channel: c }: { channel: AlertChannel }) {
  const client = useQueryClient();
  const refresh = () => void client.invalidateQueries({ queryKey: ['ops', 'channels'] });
  const test = useMutation({
    mutationFn: () => mutate(`/api/v1/notifications/channels/${c.id}/test`),
    onSuccess: () => {
      refresh();
      // A entrega é assíncrona: consulta de novo depois que a fila rodar.
      setTimeout(refresh, 5000);
    },
  });
  const remove = useMutation({
    mutationFn: () => mutate(`/api/v1/notifications/channels/${c.id}`, undefined, 'DELETE'),
    onSuccess: refresh,
  });
  return (
    <article className="op-event">
      <strong>
        {c.name} · {providers[c.kind] ?? c.kind}
      </strong>
      <p>
        {c.minimumSeverity === 'CRITICAL' ? 'Somente crítico e recuperação' : 'Atenção e crítico'} ·
        Última entrega:{' '}
        {c.lastStatus
          ? `${deliveryNames[c.lastStatus] ?? c.lastStatus} (${date(c.lastDeliveryAt)})`
          : 'nenhuma'}
      </p>
      <div className="op-form-actions">
        <Button variant="secondary" pending={test.isPending} onClick={() => test.mutate()}>
          Enviar teste para {c.name}
        </Button>
        <Button variant="ghost" pending={remove.isPending} onClick={() => remove.mutate()}>
          Remover {c.name}
        </Button>
      </div>
      {test.isSuccess && <p role="status">Teste enviado para a fila. Confira o canal.</p>}
      {(test.error || remove.error) && (
        <ErrorNotice>{(test.error ?? remove.error)?.message}</ErrorNotice>
      )}
    </article>
  );
}

export function IntegrationTokens() {
  const client = useQueryClient();
  const [created, setCreated] = useState('');
  const tokens = useQuery({ queryKey: ['ops', 'tokens'], queryFn: ops.tokens });
  const refresh = () => void client.invalidateQueries({ queryKey: ['ops', 'tokens'] });
  const create = useMutation({
    mutationFn: (name: string) =>
      mutate<{ token: string }>('/api/v1/integrations/tokens', { name }),
    onSuccess: (result) => {
      setCreated(result.token);
      refresh();
    },
  });
  return (
    <Panel title="Deploys enviados pelo CI">
      <p className="op-footnote">
        Com um token, o seu pipeline avisa cada deploy. Quando algo falha logo depois, o alerta e o
        incidente mostram qual versão tinha acabado de subir.
      </p>
      {tokens.error && <ErrorNotice>{tokens.error.message}</ErrorNotice>}
      {tokens.data?.map((t) => (
        <Token key={t.id} token={t} onRevoked={refresh} />
      ))}
      {tokens.data?.length === 0 && <Empty>Nenhum token ativo.</Empty>}
      {created && (
        <div className="op-warning">
          <strong>Copie o token agora. Ele não será exibido de novo.</strong>
          <code className="op-secret">{created}</code>
          <Button variant="secondary" onClick={() => setCreated('')}>
            Já copiei o token
          </Button>
        </div>
      )}
      <form
        className="op-form"
        onSubmit={(e) => {
          e.preventDefault();
          if (create.isPending) return;
          create.mutate(String(new FormData(e.currentTarget).get('name')));
        }}
      >
        <label>
          Nome do token
          <input
            name="name"
            required
            minLength={2}
            maxLength={60}
            placeholder="Ex.: GitHub Actions"
          />
        </label>
        <Button pending={create.isPending}>Gerar token</Button>
        {create.error && <ErrorNotice>{create.error.message}</ErrorNotice>}
      </form>
      <details>
        <summary>Exemplo de chamada no pipeline</summary>
        <pre className="op-snippet">{`curl --fail -X POST ${window.location.origin}/api/v1/ingest/deployments \\
  -H "Authorization: Bearer $OWLWATCH_TOKEN" \\
  -H "Content-Type: application/json" \\
  -d '{"serviceId":"ID_DO_SERVICO","version":"v1.4.0","description":"Novo checkout"}'`}</pre>
        <p className="field-hint">
          O ID aparece no endereço da página do serviço. O pipeline precisa alcançar este endereço:
          com o Owlwatch rodando só na sua máquina, use um runner local.
        </p>
      </details>
    </Panel>
  );
}

function Token({ token: t, onRevoked }: { token: IntegrationToken; onRevoked: () => void }) {
  const revoke = useMutation({
    mutationFn: () => mutate(`/api/v1/integrations/tokens/${t.id}`, undefined, 'DELETE'),
    onSuccess: onRevoked,
  });
  return (
    <article className="op-event">
      <strong>{t.name}</strong>
      <p>
        Criado em {date(t.createdAt)} · Último uso: {t.lastUsedAt ? date(t.lastUsedAt) : 'nunca'}
      </p>
      <Button variant="ghost" pending={revoke.isPending} onClick={() => revoke.mutate()}>
        Revogar {t.name}
      </Button>
      {revoke.error && <ErrorNotice>{revoke.error.message}</ErrorNotice>}
    </article>
  );
}
