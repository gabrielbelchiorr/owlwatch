import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { mutate, type AlertChannel, type IntegrationToken, ops } from '../../lib/operations';
import { Button, date, deliveryNames, Empty, ErrorNotice, Feedback, Panel } from './common';

const providers: Record<string, string> = {
  DISCORD: 'Discord',
  SLACK: 'Slack',
  NTFY: 'Celular, pelo app ntfy',
  TELEGRAM: 'Telegram',
  GOOGLE_CHAT: 'Google Chat',
};
const webhookHelp: Record<string, { example: string; steps: string }> = {
  DISCORD: {
    example: 'https://discord.com/api/webhooks/…',
    steps: 'No Discord: Configurações do canal → Integrações → Webhooks.',
  },
  SLACK: {
    example: 'https://hooks.slack.com/services/…',
    steps: 'No Slack: crie um app em api.slack.com/apps e ative Incoming Webhooks.',
  },
  GOOGLE_CHAT: {
    example: 'https://chat.googleapis.com/v1/spaces/…',
    steps: 'No Google Chat: nome do espaço → Apps e integrações → Webhooks.',
  },
};
/** Quem conhece o tópico lê os alertas, então ele é sorteado e longo como uma senha. */
export function newTopic() {
  const bytes = crypto.getRandomValues(new Uint8Array(12));
  return 'owlwatch-' + Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
}
export function channelUrl(kind: string, f: FormData, topic: string) {
  if (kind === 'NTFY') return `https://ntfy.sh/${topic}`;
  if (kind === 'TELEGRAM')
    return `https://api.telegram.org/bot${String(f.get('token')).trim()}/sendMessage?chat_id=${String(f.get('chat')).trim()}`;
  return String(f.get('url')).trim();
}

export function AlertChannels() {
  const client = useQueryClient();
  const [kind, setKind] = useState('DISCORD');
  const [topic, setTopic] = useState(newTopic);
  const [subscribed, setSubscribed] = useState('');
  const channels = useQuery({ queryKey: ['ops', 'channels'], queryFn: ops.channels });
  const create = useMutation({
    mutationFn: ({ body }: { body: Record<string, unknown>; form: HTMLFormElement }) =>
      mutate('/api/v1/notifications/channels', body),
    onSuccess: (_, { body, form }) => {
      // O endereço é uma credencial: não fica no campo depois de salvo.
      form.reset();
      setKind('DISCORD');
      if (body.kind === 'NTFY') {
        setSubscribed(topic);
        setTopic(newTopic());
      }
      void client.invalidateQueries({ queryKey: ['ops', 'channels'] });
    },
  });
  const help = webhookHelp[kind];
  return (
    <Panel title="Canais de alerta">
      <p className="op-footnote">
        Aberturas, escalonamentos e recuperações chegam ao canal com a causa observada e o link do
        incidente. Silenciamentos também valem para os canais.
      </p>
      {channels.error && <ErrorNotice>{channels.error.message}</ErrorNotice>}
      {channels.data?.map((c) => (
        <Channel key={c.id} channel={c} />
      ))}
      {channels.data?.length === 0 && <Empty>Nenhum canal cadastrado.</Empty>}
      {subscribed && (
        <div className="op-warning">
          <strong>Assine este tópico no app ntfy. Ele não será exibido de novo.</strong>
          <code className="op-secret">{subscribed}</code>
          <Button variant="secondary" onClick={() => setSubscribed('')}>
            Já assinei o tópico
          </Button>
        </div>
      )}
      <form
        className="op-form op-form-grid"
        onSubmit={(e) => {
          e.preventDefault();
          if (create.isPending) return;
          const f = new FormData(e.currentTarget);
          create.mutate({
            body: {
              kind,
              name: f.get('name'),
              url: channelUrl(kind, f, topic),
              minimumSeverity: f.get('minimumSeverity'),
            },
            form: e.currentTarget,
          });
        }}
      >
        <label>
          Onde receber
          <select name="kind" value={kind} onChange={(e) => setKind(e.target.value)}>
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
        {help && (
          <label className="op-full" key={kind}>
            URL do webhook
            <input
              name="url"
              type="password"
              required
              maxLength={300}
              autoComplete="off"
              placeholder={help.example}
            />
            <small>{help.steps} O endereço é guardado cifrado e não volta a ser exibido.</small>
          </label>
        )}
        {kind === 'NTFY' && (
          <div className="op-full">
            <p>
              Instale o app gratuito ntfy (Android ou iPhone), toque em adicionar e assine o tópico
              abaixo. Não precisa de conta.
            </p>
            <code className="op-secret">{topic}</code>
            <p className="field-hint">
              Os alertas passam pelo servidor público ntfy.sh, e quem souber o tópico consegue
              lê-los. Trate-o como uma senha.
            </p>
          </div>
        )}
        {kind === 'TELEGRAM' && (
          <>
            <label>
              Token do bot
              <input
                name="token"
                type="password"
                required
                maxLength={90}
                pattern="\s*[0-9]{6,15}:[A-Za-z0-9_\-]{30,60}\s*"
                title="Algo como 123456789:AAE…, enviado pelo BotFather"
                autoComplete="off"
              />
            </label>
            <label>
              ID da conversa
              <input
                name="chat"
                required
                maxLength={40}
                pattern="\s*(-?[0-9]{1,20}|@[A-Za-z0-9_]{5,32})\s*"
                title="Um número, ou @nome de um canal público"
                autoComplete="off"
              />
            </label>
            <p className="field-hint op-full">
              No Telegram: crie um bot com o @BotFather e copie o token. Mande qualquer mensagem
              para o seu bot, para ele poder responder. O @userinfobot informa o ID da sua conversa.
              O token é guardado cifrado.
            </p>
          </>
        )}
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
