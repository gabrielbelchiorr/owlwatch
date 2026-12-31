import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { request } from '../../lib/api';
import { mutate, type StatusPost } from '../../lib/operations';
import { Button, date, ErrorNotice, Feedback, Panel, useAction } from './common';

export function StatusPageSettings() {
  const page = useQuery({
    queryKey: ['ops', 'status-page'],
    queryFn: () =>
      request<{ slug: string; title: string; enabled: boolean }>('/api/v1/status-page'),
  });
  const save = useAction('/api/v1/status-page', 'PUT');
  const badge = page.data && `/api/v1/public/status/${page.data.slug}/badge.svg`;
  return (
    <>
      <Panel title="Página pública de status">
        {page.data && (
          <form
            className="op-form"
            key={page.data.slug}
            onSubmit={(e) => {
              e.preventDefault();
              const f = new FormData(e.currentTarget);
              save.mutate({
                slug: f.get('slug'),
                title: f.get('title'),
                enabled: f.has('enabled'),
              });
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
              Mostra nome, estado, histórico, incidentes e manutenções dos serviços marcados como
              públicos. Endereços, causas e comentários internos nunca aparecem.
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
        {page.data?.enabled && badge && (
          <details>
            <summary>Selo para o seu site ou README</summary>
            <p>
              <img src={badge} alt="Selo com o estado atual" height={20} />
            </p>
            <pre className="op-snippet">{`[![status](${location.origin}${badge})](${location.origin}/status/${page.data.slug})`}</pre>
            <p className="field-hint">
              O selo só aparece para quem consegue acessar este endereço do Owlwatch.
            </p>
          </details>
        )}
      </Panel>
      {page.data?.enabled && <StatusPosts />}
    </>
  );
}

function StatusPosts() {
  const client = useQueryClient();
  const refresh = () => void client.invalidateQueries({ queryKey: ['ops', 'status-posts'] });
  const posts = useQuery({
    queryKey: ['ops', 'status-posts'],
    queryFn: () => request<StatusPost[]>('/api/v1/status-page/posts'),
  });
  const publish = useMutation({
    mutationFn: ({ body }: { body: Record<string, unknown>; form: HTMLFormElement }) =>
      mutate('/api/v1/status-page/posts', body),
    onSuccess: (_, { form }) => {
      form.reset();
      refresh();
    },
  });
  const remove = useMutation({
    mutationFn: (id: string) => mutate(`/api/v1/status-page/posts/${id}`, undefined, 'DELETE'),
    onSuccess: refresh,
  });
  return (
    <Panel title="Avisos na página pública">
      <form
        className="op-form"
        onSubmit={(e) => {
          e.preventDefault();
          if (publish.isPending) return;
          publish.mutate({
            body: Object.fromEntries(new FormData(e.currentTarget)),
            form: e.currentTarget,
          });
        }}
      >
        <label>
          Título do aviso
          <input
            name="title"
            required
            maxLength={120}
            placeholder="Ex.: Loja em manutenção no domingo"
          />
        </label>
        <label>
          Texto do aviso
          <textarea name="message" required maxLength={2000} />
        </label>
        <Button pending={publish.isPending}>Publicar aviso</Button>
        <Feedback mutation={publish} />
      </form>
      {posts.error && <ErrorNotice>{posts.error.message}</ErrorNotice>}
      {remove.error && <ErrorNotice>{remove.error.message}</ErrorNotice>}
      {posts.data?.map((p) => (
        <article className="op-event" key={p.id}>
          <strong>{p.title}</strong>
          <p className="op-pre">{p.message}</p>
          <small>{date(p.createdAt)}</small>
          <div>
            <Button
              variant="ghost"
              pending={remove.isPending && remove.variables === p.id}
              onClick={() => remove.mutate(p.id)}
              aria-label={`Remover aviso ${p.title}`}
            >
              Remover aviso
            </Button>
          </div>
        </article>
      ))}
    </Panel>
  );
}
