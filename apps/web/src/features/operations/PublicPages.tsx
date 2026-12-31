import { useEffect, useState } from 'react';
import { ListSkeleton } from './Skeleton';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Brand, Button, ErrorNotice } from '../../components/ui';
import { request } from '../../lib/api';
import { mutate } from '../../lib/operations';
import { date, LoadingState, Panel, Status } from './common';
export function PublicStatus({ slug }: { slug: string }) {
  const data = useQuery({
    queryKey: ['public-status', slug],
    queryFn: () =>
      request<{ title: string; updatedAt: string; services: { name: string; status: string }[] }>(
        `/api/v1/public/status/${encodeURIComponent(slug)}`,
      ),
    refetchInterval: 30000,
  });
  return (
    <main className="op-public">
      <Brand />
      {data.isPending ? (
        <ListSkeleton />
      ) : data.error ? (
        <ErrorNotice>Página indisponível ou não publicada.</ErrorNotice>
      ) : (
        <>
          <h1>{data.data.title}</h1>
          <p>Atualizado em {date(data.data.updatedAt)}</p>
          <Panel title="Estado dos serviços">
            {data.data.services.map((s) => (
              <div className="op-public-row" key={s.name}>
                <strong>{s.name}</strong>
                <Status value={s.status} />
              </div>
            ))}
            {!data.data.services.length && <p>Nenhum serviço público selecionado.</p>}
          </Panel>
        </>
      )}
    </main>
  );
}
const accessPaths: Record<string, string> = {
  recover: '/api/v1/access/recovery',
  reset: '/api/v1/access/reset',
  // Confirmação só com o link: o token de uso único vinculado à conta prova o acesso ao e-mail.
  verify: '/api/v1/access/verify',
};
const accessLabels: Record<string, string> = {
  recover: 'Recuperar acesso',
  reset: 'Definir nova senha',
  verify: 'Confirmar e-mail',
  invite: 'Aceitar convite',
};
export function AccessAction({ action }: { action: string }) {
  const [token] = useState(() => new URLSearchParams(location.hash.slice(1)).get('token') ?? '');
  useEffect(() => {
    if (location.hash) history.replaceState(null, '', location.pathname + location.search);
  }, []);
  const label = accessLabels[action] ?? accessLabels.reset;
  return (
    <main className="op-public op-access">
      <Brand />
      <h1>{label}</h1>
      {action !== 'recover' && !token ? (
        <ErrorNotice>Reabra o link completo recebido no e-mail.</ErrorNotice>
      ) : action === 'invite' ? (
        <InviteAcceptance token={token} />
      ) : (
        <SimpleAccess action={accessPaths[action] ? action : 'reset'} token={token} />
      )}
      <a className="button button-secondary" href="/">
        Voltar ao acesso
      </a>
    </main>
  );
}
function SimpleAccess({ action, token }: { action: string; token: string }) {
  const operation = useMutation({
    mutationFn: (body: unknown) => mutate(accessPaths[action], body),
  });
  return (
    <>
      <p>
        {action === 'recover'
          ? 'Informe seu e-mail para receber as instruções.'
          : action === 'reset'
            ? 'Use uma senha longa e exclusiva. O MFA permanece ativo se já estava configurado.'
            : 'Confirme para habilitar alertas por e-mail e operações que exigem e-mail verificado.'}
      </p>
      <form
        className="op-form"
        onSubmit={(e) => {
          e.preventDefault();
          if (operation.isPending || operation.isSuccess) return;
          const f = new FormData(e.currentTarget);
          operation.mutate(
            action === 'recover'
              ? { email: f.get('email') }
              : action === 'reset'
                ? { token, password: f.get('password') }
                : { token },
          );
        }}
      >
        {action === 'recover' && (
          <label>
            E-mail
            <input name="email" type="email" required maxLength={254} autoComplete="email" />
          </label>
        )}
        {action === 'reset' && (
          <label>
            Nova senha
            <input
              name="password"
              type="password"
              required
              minLength={15}
              maxLength={64}
              autoComplete="new-password"
            />
          </label>
        )}
        <Button pending={operation.isPending} disabled={operation.isSuccess}>
          {accessLabels[action]}
        </Button>
        {operation.error && <ErrorNotice>{operation.error.message}</ErrorNotice>}
        {operation.isSuccess && (
          <p role="status" className="op-success">
            {action === 'recover'
              ? 'Se existir uma conta habilitada, as instruções serão enviadas.'
              : action === 'verify'
                ? 'E-mail confirmado. Você já pode entrar.'
                : 'Senha redefinida. Entre com a nova senha.'}
          </p>
        )}
      </form>
    </>
  );
}
function InviteAcceptance({ token }: { token: string }) {
  const preview = useQuery({
    queryKey: ['invite-preview', token],
    queryFn: () =>
      mutate<{ email: string; role: string; organizationName: string; accountExists: boolean }>(
        '/api/v1/access/invite/preview',
        { token },
      ),
    staleTime: Infinity,
    refetchInterval: false,
  });
  const create = useMutation({
    mutationFn: (body: { displayName: string; password: string }) =>
      mutate('/api/v1/access/invite', { token, ...body }),
  });
  const accept = useMutation({
    mutationFn: () => mutate('/api/v1/account/accept-invite', { token }),
  });
  if (preview.isPending) return <LoadingState label="Validando convite…" />;
  if (preview.error) return <ErrorNotice>{preview.error.message}</ErrorNotice>;
  const invite = preview.data;
  const roles: Record<string, string> = {
    ADMIN: 'administrador',
    OPERATOR: 'operador',
    VIEWER: 'observador',
  };
  return (
    <>
      <p>
        Convite para <strong>{invite.organizationName}</strong> como{' '}
        {roles[invite.role] ?? invite.role}, destinado a <strong>{invite.email}</strong>.
      </p>
      {invite.accountExists ? (
        <div className="op-form">
          <p className="field-hint">
            Já existe uma conta com este e-mail. Entre nesta mesma janela e use o botão abaixo; o
            convite só vale para a conta de {invite.email}.
          </p>
          <Button
            pending={accept.isPending}
            disabled={accept.isSuccess}
            onClick={() => accept.mutate()}
          >
            Aceitar com minha conta
          </Button>
          {accept.error && (
            <ErrorNotice>
              {accept.error.message} Se não estiver conectado, entre em outra aba e tente de novo.
            </ErrorNotice>
          )}
          {accept.isSuccess && (
            <p role="status" className="op-success">
              Convite aceito. Troque de organização em Equipe e segurança.
            </p>
          )}
        </div>
      ) : (
        <form
          className="op-form"
          onSubmit={(e) => {
            e.preventDefault();
            if (create.isPending || create.isSuccess) return;
            const f = new FormData(e.currentTarget);
            create.mutate({
              displayName: String(f.get('displayName') ?? ''),
              password: String(f.get('password') ?? ''),
            });
          }}
        >
          <label>
            Seu nome
            <input name="displayName" required minLength={2} maxLength={100} autoComplete="name" />
          </label>
          <label>
            Senha
            <input
              name="password"
              type="password"
              required
              minLength={15}
              maxLength={64}
              autoComplete="new-password"
              aria-describedby="invite-password-hint"
            />
          </label>
          <p id="invite-password-hint" className="field-hint">
            De 15 a 64 caracteres. O e-mail da conta é o do convite e já fica confirmado.
          </p>
          <Button pending={create.isPending} disabled={create.isSuccess}>
            Criar conta e entrar na equipe
          </Button>
          {create.error && <ErrorNotice>{create.error.message}</ErrorNotice>}
          {create.isSuccess && (
            <p role="status" className="op-success">
              Conta criada. Volte ao acesso e entre com {invite.email}.
            </p>
          )}
        </form>
      )}
    </>
  );
}
