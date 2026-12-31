import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Plus } from 'lucide-react';
import { mutate, ops, type Dependency } from '../../lib/operations';
import { Beacon, Button, date, Empty, ErrorNotice, Heading, Panel } from './common';
import { ListSkeleton } from './Skeleton';

const states: Record<string, { label: string; tone: string }> = {
  none: { label: 'Funcionando', tone: 'up' },
  maintenance: { label: 'Em manutenção', tone: 'recovering' },
  minor: { label: 'Problema parcial', tone: 'degraded' },
  major: { label: 'Problema grave', tone: 'down' },
  critical: { label: 'Fora do ar', tone: 'down' },
};
export const troubled = (d: Dependency) =>
  d.watched && ['minor', 'major', 'critical'].includes(d.indicator ?? '');
const useDependencies = () =>
  useQuery({ queryKey: ['ops', 'dependencies'], queryFn: ops.dependencies });

export function Dependencies({ canEdit }: { canEdit: boolean }) {
  const data = useDependencies();
  const [search, setSearch] = useState('');
  const all = data.data ?? [];
  const watched = all.filter((d) => d.watched);
  const text = search.trim().toLowerCase();
  const available = all.filter((d) => !d.watched && d.name.toLowerCase().includes(text));
  const categories = [...new Set(available.map((d) => d.category))];
  const problems = watched.filter(troubled).length;
  return (
    <>
      <Heading
        title="Dependências"
        description={
          !data.data || !watched.length
            ? 'Saiba quando o problema está em um serviço que o seu site usa.'
            : problems
              ? `${problems} ${problems === 1 ? 'dependência informa' : 'dependências informam'} problema agora.`
              : 'Nenhuma dependência informa problema agora.'
        }
      />
      {data.isPending ? (
        <ListSkeleton />
      ) : data.isError ? (
        <ErrorNotice>{data.error.message}</ErrorNotice>
      ) : (
        <>
          <Panel title="Acompanhadas" flush>
            {watched.length ? (
              <ul className="dependency-rows">
                {watched.map((d) => (
                  <Watched key={d.id} dependency={d} canEdit={canEdit} />
                ))}
              </ul>
            ) : (
              <Empty>
                {canEdit
                  ? 'Escolha abaixo os serviços de que o seu site depende.'
                  : 'Nenhuma dependência acompanhada.'}
              </Empty>
            )}
          </Panel>
          {canEdit && (
            <Panel title="Adicionar">
              <p className="op-footnote">
                O Owlwatch lê a página oficial de status de cada empresa a cada 5 minutos e avisa
                quando ela informa um problema ou volta ao normal.
              </p>
              <div className="op-toolbar">
                <input
                  type="search"
                  aria-label="Buscar dependência"
                  placeholder="Buscar: Cloudflare, Mercado Pago, GitHub"
                  value={search}
                  onChange={(e) => setSearch(e.target.value)}
                />
              </div>
              {categories.map((category) => (
                <div className="dependency-group" key={category}>
                  <h3>{category}</h3>
                  <div>
                    {available
                      .filter((d) => d.category === category)
                      .map((d) => (
                        <Toggle key={d.id} dependency={d} />
                      ))}
                  </div>
                </div>
              ))}
              {!available.length && <Empty>Nenhum serviço encontrado com esse nome.</Empty>}
            </Panel>
          )}
        </>
      )}
    </>
  );
}

function useToggle(d: Dependency) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: () =>
      mutate(`/api/v1/dependencies/${d.id}`, undefined, d.watched ? 'DELETE' : 'PUT'),
    onSuccess: () => client.invalidateQueries({ queryKey: ['ops', 'dependencies'] }),
  });
}
function Toggle({ dependency: d }: { dependency: Dependency }) {
  const toggle = useToggle(d);
  return (
    <span>
      <Button
        variant="secondary"
        pending={toggle.isPending}
        onClick={() => toggle.mutate()}
        aria-label={`Acompanhar ${d.name}`}
      >
        <Plus size={15} aria-hidden="true" /> {d.name}
      </Button>
      {toggle.error && <ErrorNotice>{toggle.error.message}</ErrorNotice>}
    </span>
  );
}
function Watched({ dependency: d, canEdit }: { dependency: Dependency; canEdit: boolean }) {
  const toggle = useToggle(d);
  const state = states[d.indicator ?? ''] ?? { label: 'Aguardando a primeira leitura', tone: '' };
  return (
    <li>
      <Beacon status={state.tone} beat={d.changedAt} />
      <div>
        <strong>{d.name}</strong>
        <p>
          {state.label}
          {d.checkedAt && `. Lido em ${date(d.checkedAt)}`}
        </p>
        {d.incidents?.map((i) => (
          <p key={i.name + i.updatedAt}>
            {i.link ? (
              <a className="text-link" href={i.link} target="_blank" rel="noreferrer">
                {i.name}
              </a>
            ) : (
              i.name
            )}
          </p>
        ))}
        {toggle.error && <ErrorNotice>{toggle.error.message}</ErrorNotice>}
      </div>
      <div className="op-form-actions">
        <a
          className="button button-ghost"
          href={d.page}
          target="_blank"
          rel="noreferrer"
          aria-label={`Página oficial de ${d.name}`}
        >
          Página oficial
        </a>
        {canEdit && (
          <Button
            variant="ghost"
            pending={toggle.isPending}
            onClick={() => toggle.mutate()}
            aria-label={`Remover ${d.name}`}
          >
            Remover
          </Button>
        )}
      </div>
    </li>
  );
}

/** No meio de um incidente, a primeira dúvida é se o problema é nosso. */
export function DependencyHint() {
  const problems = useDependencies().data?.filter(troubled) ?? [];
  if (!problems.length) return null;
  return (
    <div role="status" className="op-warning">
      {problems.map((d) => d.name).join(', ')}{' '}
      {problems.length === 1 ? 'também informa um problema' : 'também informam problemas'} agora e
      pode haver relação com este incidente. <Link to="/dependencies">Ver dependências</Link>
    </div>
  );
}
