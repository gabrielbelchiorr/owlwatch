import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { useLocation } from 'react-router-dom';
import { AccessAction } from './features/operations/PublicPages';
import { PublicStatus } from './features/operations/PublicStatus';
import { ops, mutate } from './lib/operations';
import { api, ApiError, clearCsrf } from './lib/api';
import { AuthPage } from './features/auth/AuthPage';
import { Workspace } from './features/workspace/Workspace';
import { Button, ErrorNotice, LoadingState } from './components/ui';

export function App() {
  const location = useLocation();
  const client = useQueryClient();
  const action = new URLSearchParams(location.search).get('action');
  const publicPage =
    location.pathname.startsWith('/status/') ||
    location.pathname === '/recover' ||
    ['reset', 'verify', 'invite'].includes(action ?? '');
  const demo = useQuery({ queryKey: ['demo-config'], queryFn: ops.config, enabled: !publicPage });
  const access = useMutation({
    mutationFn: async () => {
      await mutate('/api/v1/demo/access');
      clearCsrf();
      return api.me();
    },
    onSuccess: (user) => {
      client.removeQueries({ predicate: (q) => q.queryKey[0] !== 'session' });
      client.setQueryData(['session'], user);
    },
  });
  const session = useQuery({
    queryKey: ['session'],
    enabled: !publicPage,
    queryFn: async () => {
      try {
        return await api.me();
      } catch (error) {
        if (error instanceof ApiError && error.status === 401) return null;
        throw error;
      }
    },
    refetchOnWindowFocus: true,
  });
  if (location.pathname.startsWith('/status/'))
    return <PublicStatus slug={location.pathname.slice(8)} />;
  if (publicPage)
    return (
      <AccessAction action={location.pathname === '/recover' ? 'recover' : (action ?? 'reset')} />
    );
  if (session.isPending) return <LoadingState />;
  if (session.isError)
    return (
      <main className="connection-error">
        <h1>O workspace está temporariamente indisponível.</h1>
        <ErrorNotice>{session.error.message}</ErrorNotice>
        <Button onClick={() => void session.refetch()}>Tentar novamente</Button>
      </main>
    );
  return session.data ? (
    <Workspace user={session.data} />
  ) : (
    <>
      <AuthPage
        demoEnabled={demo.data?.demoEnabled}
        onDemo={() => access.mutate()}
        demoPending={access.isPending}
      />
      {access.error && <ErrorNotice>{access.error.message}</ErrorNotice>}
    </>
  );
}
