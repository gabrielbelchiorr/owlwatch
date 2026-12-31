import { useState } from 'react';
import { PageSkeleton } from './Skeleton';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api, clearCsrf, request } from '../../lib/api';
import { ops, mutate } from '../../lib/operations';
import { AlertChannels, IntegrationTokens } from './Integrations';
import {
  Button,
  date,
  deliveryNames,
  ErrorNotice,
  Feedback,
  Heading,
  Panel,
  useAction,
} from './common';
export function Settings({
  admin,
  readOnlyDemo = false,
}: {
  admin: boolean;
  readOnlyDemo?: boolean;
}) {
  const client = useQueryClient();
  const account = useQuery({ queryKey: ['account'], queryFn: ops.account }),
    team = useQuery({ queryKey: ['ops', 'team'], queryFn: ops.team }),
    prefs = useQuery({ queryKey: ['ops', 'preferences'], queryFn: ops.preferences }),
    orgs = useQuery({
      queryKey: ['account', 'organizations'],
      queryFn: () =>
        request<{ id: string; name: string; role: string }[]>('/api/v1/account/organizations'),
    });
  const verification = useAction('/api/v1/account/verification'),
    revoke = useMutation({
      mutationFn: () => mutate('/api/v1/account/revoke-sessions'),
      onSuccess: () => {
        client.setQueryData(['session'], null);
        client.removeQueries({ predicate: (q) => q.queryKey[0] !== 'session' });
      },
    }),
    preference = useAction('/api/v1/notifications/preferences', 'PUT'),
    invite = useAction('/api/v1/account/invites');
  const switchOrg = useMutation({
    mutationFn: async (id: string) => {
      await mutate(`/api/v1/account/organizations/${id}/switch`);
      clearCsrf();
      return api.me();
    },
    onSuccess: (user) => {
      client.setQueryData(['session'], user);
      client.removeQueries({ predicate: (q) => q.queryKey[0] !== 'session' });
    },
  });
  if (account.isPending) return <PageSkeleton />;
  if (account.error) return <ErrorNotice>{account.error.message}</ErrorNotice>;
  if (readOnlyDemo)
    return (
      <>
        <Heading title="Conta de demonstração" description="Este acesso é somente leitura." />
        <Panel title="Explore com segurança">
          <p>
            Serviços, gráficos e incidentes estão disponíveis para consulta. Para configurar sua
            própria equipe, saia da demonstração e crie uma conta com dados fictícios.
          </p>
        </Panel>
      </>
    );
  return (
    <>
      <Heading
        title="Equipe e segurança"
        description="Acesso, confirmação de e-mail, notificações e proteção da conta."
      />
      <Panel title="Minha conta">
        <p>
          <strong>{account.data.displayName}</strong> · {account.data.email}
        </p>
        <p className="op-footnote">
          {account.data.emailVerified
            ? 'E-mail confirmado.'
            : 'Confirme o e-mail para habilitar notificações e operações em produção.'}
        </p>
        {!account.data.emailVerified && (
          <Button pending={verification.isPending} onClick={() => verification.mutate(undefined)}>
            Enviar confirmação de e-mail
          </Button>
        )}
        <Feedback mutation={verification} />
        <div className="op-form-actions">
          <Button variant="secondary" pending={revoke.isPending} onClick={() => revoke.mutate()}>
            Encerrar todas as minhas sessões
          </Button>
        </div>
        <Feedback mutation={revoke} />
      </Panel>
      <Panel title="Organizações">
        <form
          className="op-form"
          onSubmit={(e) => {
            e.preventDefault();
            switchOrg.mutate(String(new FormData(e.currentTarget).get('organization')));
          }}
        >
          <label>
            Selecionar organização
            <select name="organization">
              {orgs.data?.map((o) => (
                <option key={o.id} value={o.id}>
                  {o.name} · {roleLabels[o.role] ?? o.role}
                </option>
              ))}
            </select>
          </label>
          <Button pending={switchOrg.isPending}>Abrir organização</Button>
          <Feedback mutation={switchOrg} />
        </form>
      </Panel>
      <MfaPanel enabled={account.data.mfaEnabled} available={account.data.mfaAvailable} />
      <Panel title="Preferências de alerta">
        {prefs.data && (
          <form
            className="op-form"
            key={`${prefs.data.emailEnabled}-${prefs.data.minimumSeverity}`}
            onSubmit={(e) => {
              e.preventDefault();
              const f = new FormData(e.currentTarget);
              preference.mutate({
                emailEnabled: f.has('email'),
                minimumSeverity: f.get('severity'),
              });
            }}
          >
            <label className="op-check">
              <input
                type="checkbox"
                name="email"
                defaultChecked={prefs.data.emailEnabled}
                disabled={!account.data.emailVerified}
              />{' '}
              Receber alertas por e-mail
            </label>
            <label>
              Severidade mínima
              <select name="severity" defaultValue={prefs.data.minimumSeverity}>
                <option value="WARNING">Atenção e crítico</option>
                <option value="CRITICAL">Somente crítico e recuperação</option>
              </select>
            </label>
            <Button pending={preference.isPending}>Salvar preferências</Button>
            <Feedback mutation={preference} />
          </form>
        )}
      </Panel>
      <Panel title="Membros da equipe">
        <div className="table-scroll" tabIndex={0}>
          <table>
            <caption className="sr-only">Equipe e configurações</caption>
            <thead>
              <tr>
                <th>Nome</th>
                <th>E-mail</th>
                <th>Papel</th>
                {admin && <th>Alterar</th>}
              </tr>
            </thead>
            <tbody>
              {team.data?.map((m) => (
                <tr key={m.id}>
                  <td>{m.displayName}</td>
                  <td>{m.email}</td>
                  <td>{roleLabels[m.role] ?? m.role}</td>
                  {admin && (
                    <td>
                      <MemberEditor id={m.id} role={m.role} name={m.displayName} />
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {admin && (
          <form
            className="op-form op-form-grid"
            onSubmit={(e) => {
              e.preventDefault();
              const f = new FormData(e.currentTarget);
              invite.mutate({ email: f.get('email'), role: f.get('role') });
            }}
          >
            <label>
              E-mail do convidado
              <input name="email" type="email" required maxLength={254} />
            </label>
            <label>
              Papel
              <select name="role">
                {Object.entries(roleLabels).map(([value, label]) => (
                  <option key={value} value={value}>
                    {label}
                  </option>
                ))}
              </select>
            </label>
            <Button pending={invite.isPending}>Enviar convite</Button>
            <Feedback mutation={invite} />
          </form>
        )}
      </Panel>
      {admin && (
        <>
          <AlertChannels />
          <IntegrationTokens />
          <StatusPageSettings />
          <DeliveryLog />
          <DemoControl />
        </>
      )}
    </>
  );
}
const roleLabels: Record<string, string> = {
  VIEWER: 'Observador',
  OPERATOR: 'Operador',
  ADMIN: 'Administrador',
};
function MemberEditor({ id, role, name }: { id: string; role: string; name: string }) {
  const action = useAction(`/api/v1/account/team/${id}`, 'PUT');
  const [selected, setSelected] = useState(role);
  const removing = selected === 'REMOVE';
  return (
    <form
      className="op-form-actions"
      onSubmit={(e) => {
        e.preventDefault();
        if (action.isPending) return;
        action.mutate({ role: removing ? role : selected, remove: removing });
      }}
    >
      <select
        name="role"
        value={selected}
        onChange={(e) => setSelected(e.target.value)}
        aria-label={`Novo papel de ${name}`}
      >
        {Object.entries(roleLabels).map(([value, label]) => (
          <option key={value} value={value}>
            {label}
          </option>
        ))}
        <option value="REMOVE">Remover da organização</option>
      </select>
      <Button variant="secondary" pending={action.isPending} disabled={selected === role}>
        {removing ? `Confirmar remoção de ${name}` : 'Aplicar'}
      </Button>
      <Feedback mutation={action} />
    </form>
  );
}
function MfaPanel({ enabled, available }: { enabled: boolean; available: boolean }) {
  const [setup, setSetup] = useState<{ secret: string; uri: string } | null>(null),
    [codes, setCodes] = useState<string[]>([]);
  const client = useQueryClient();
  const begin = useMutation({
    mutationFn: (password: string) =>
      mutate<{ secret: string; uri: string }>('/api/v1/account/mfa/begin', { password }),
    onSuccess: setSetup,
  });
  const confirm = useMutation({
    mutationFn: async (code: string) => {
      const result = await mutate<{ recoveryCodes: string[] }>('/api/v1/account/mfa/confirm', {
        code,
      });
      clearCsrf();
      return result;
    },
    onSuccess: (result) => {
      setCodes(result.recoveryCodes);
      setSetup(null);
      void client.invalidateQueries({ queryKey: ['account'] });
    },
  });
  const disable = useMutation({
    mutationFn: (data: { password: string; code: string }) =>
      mutate('/api/v1/account/mfa/disable', data),
    onSuccess: () => client.setQueryData(['session'], null),
  });
  return (
    <Panel title="Autenticação em dois fatores">
      <p>
        {enabled
          ? 'MFA está ativo. Use seu aplicativo autenticador ao entrar.'
          : 'Proteja o acesso com um código temporário de um aplicativo autenticador.'}
      </p>
      {!available && (
        <p className="op-warning">
          A configuração de MFA precisa ser habilitada pelo operador da plataforma.
        </p>
      )}
      {!enabled && available && !setup && (
        <form
          className="op-form"
          onSubmit={(e) => {
            e.preventDefault();
            begin.mutate(String(new FormData(e.currentTarget).get('password')));
          }}
        >
          <label>
            Confirme sua senha
            <input name="password" type="password" required autoComplete="current-password" />
          </label>
          <Button pending={begin.isPending}>Configurar autenticador</Button>
          <Feedback mutation={begin} />
        </form>
      )}
      {setup && (
        <div className="op-form">
          <p>
            Adicione manualmente a chave ao aplicativo autenticador e confirme um código. Trate esta
            chave como uma senha.
          </p>
          <code className="op-secret">{setup.secret}</code>
          <form
            className="op-form"
            onSubmit={(e) => {
              e.preventDefault();
              confirm.mutate(String(new FormData(e.currentTarget).get('code')));
            }}
          >
            <label>
              Código de seis dígitos
              <input
                name="code"
                inputMode="numeric"
                pattern="[0-9]{6}"
                required
                autoComplete="one-time-code"
              />
            </label>
            <Button pending={confirm.isPending}>Ativar MFA</Button>
            <Feedback mutation={confirm} />
          </form>
        </div>
      )}
      {codes.length > 0 && (
        <div className="op-warning">
          <strong>Salve seus códigos de recuperação agora.</strong>
          <p>São exibidos uma única vez e cada código só pode ser usado uma vez.</p>
          <pre className="op-secret">{codes.join('\n')}</pre>
          <Button variant="secondary" onClick={() => setCodes([])}>
            Já salvei os códigos
          </Button>
        </div>
      )}
      {enabled && (
        <form
          className="op-form"
          onSubmit={(e) => {
            e.preventDefault();
            const f = new FormData(e.currentTarget);
            disable.mutate({ password: String(f.get('password')), code: String(f.get('code')) });
          }}
        >
          <label>
            Senha atual
            <input name="password" type="password" required autoComplete="current-password" />
          </label>
          <label>
            Código atual ou de recuperação
            <input name="code" required autoComplete="one-time-code" />
          </label>
          <Button variant="secondary" pending={disable.isPending}>
            Desativar MFA e encerrar sessões
          </Button>
          <Feedback mutation={disable} />
        </form>
      )}
    </Panel>
  );
}
function StatusPageSettings() {
  const page = useQuery({
    queryKey: ['ops', 'status-page'],
    queryFn: () =>
      request<{ slug: string; title: string; enabled: boolean }>('/api/v1/status-page'),
  });
  const save = useAction('/api/v1/status-page', 'PUT');
  return (
    <Panel title="Página pública de status">
      {page.data && (
        <form
          className="op-form"
          key={page.data.slug}
          onSubmit={(e) => {
            e.preventDefault();
            const f = new FormData(e.currentTarget);
            save.mutate({ slug: f.get('slug'), title: f.get('title'), enabled: f.has('enabled') });
          }}
        >
          <label>
            Identificador público
            <input
              name="slug"
              required
              pattern="[a-z0-9][a-z0-9-]{2,59}"
              defaultValue={page.data.slug}
            />
          </label>
          <label>
            Título
            <input name="title" required maxLength={100} defaultValue={page.data.title} />
          </label>
          <label className="op-check">
            <input type="checkbox" name="enabled" defaultChecked={page.data.enabled} /> Habilitar
            página
          </label>
          <p className="field-hint">
            Apenas nome e estado dos serviços marcados como públicos serão exibidos.
          </p>
          <Button pending={save.isPending}>Salvar página</Button>
          {page.data.enabled && (
            <a href={'/status/' + page.data.slug} target="_blank" rel="noreferrer">
              Abrir página pública
            </a>
          )}
          <Feedback mutation={save} />
        </form>
      )}
    </Panel>
  );
}
function DeliveryLog() {
  const data = useQuery({
    queryKey: ['ops', 'deliveries'],
    queryFn: () =>
      request<
        { id: string; subject: string; status: string; attempts: number; createdAt: string }[]
      >('/api/v1/notifications/deliveries'),
  });
  return (
    <Panel title="Entregas de e-mail">
      <div className="table-scroll" tabIndex={0}>
        <table>
          <caption className="sr-only">Entregas de e-mail</caption>
          <thead>
            <tr>
              <th>Assunto</th>
              <th>Estado</th>
              <th>Tentativas</th>
              <th>Criado em</th>
            </tr>
          </thead>
          <tbody>
            {data.data?.map((d) => (
              <tr key={d.id}>
                <td>{d.subject}</td>
                <td>{deliveryNames[d.status] ?? d.status}</td>
                <td>{d.attempts}</td>
                <td>{date(d.createdAt)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </Panel>
  );
}
function DemoControl() {
  const config = useQuery({ queryKey: ['demo-config'], queryFn: ops.config }),
    mode = useAction('/api/v1/demo/scenario');
  if (!config.data?.demoEnabled) return null;
  return (
    <Panel title="Cenários do simulador isolado">
      <form
        className="op-form"
        onSubmit={(e) => {
          e.preventDefault();
          mode.mutate({ mode: new FormData(e.currentTarget).get('mode') });
        }}
      >
        <label>
          Cenário
          <select name="mode">
            <option value="scenario">Saudável → lento → indisponível → recuperado</option>
            <option value="healthy">Saudável</option>
            <option value="degraded">Alta latência</option>
            <option value="down">HTTP 500</option>
            <option value="timeout">Timeout</option>
            <option value="intermittent">Intermitência</option>
            <option value="burst">Pico local limitado</option>
          </select>
        </label>
        <p className="field-hint">
          Afeta apenas o alvo fixo do ambiente de demonstração. Não envia carga para serviços reais.
        </p>
        <Button pending={mode.isPending}>Executar cenário</Button>
        <Feedback mutation={mode} />
      </form>
    </Panel>
  );
}
