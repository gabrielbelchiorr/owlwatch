import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useMutation, useQuery } from '@tanstack/react-query';
import { ops, type Probe } from '../../lib/operations';
import { address, hostOf, monitorKind } from '../../lib/monitors';
import { Beacon, Button, date, daysLeft, ErrorNotice, Heading, Panel } from './common';
import { ProbeSummary } from './Probe';

type Recent = { target: string; up: boolean; at: string };
const STORE = 'owlwatch.checks';
function stored(): Recent[] {
  try {
    const value: unknown = JSON.parse(localStorage.getItem(STORE) ?? '[]');
    return Array.isArray(value) ? (value as Recent[]) : [];
  } catch {
    return [];
  }
}

export function InstantCheck({ canEdit }: { canEdit: boolean }) {
  const navigate = useNavigate();
  const [target, setTarget] = useState('');
  const [recent, setRecent] = useState(stored);
  const check = useMutation({
    mutationFn: (value: string) => ops.check({ target: value }),
    onSuccess: (probe) => {
      const next = [
        { target: probe.target, up: probe.up, at: probe.checkedAt },
        ...recent.filter((r) => r.target !== probe.target),
      ].slice(0, 8);
      setRecent(next);
      try {
        localStorage.setItem(STORE, JSON.stringify(next));
      } catch {
        // Sem armazenamento, o histórico vale só para esta visita.
      }
    },
  });
  const run = (value: string) => {
    setTarget(value);
    check.mutate(value);
  };
  return (
    <>
      <Heading
        title="Está fora do ar?"
        description="Confira qualquer site na hora, sem cadastrar nada."
      />
      <form
        className="check-form"
        role="search"
        onSubmit={(e) => {
          e.preventDefault();
          if (!check.isPending && target.trim()) run(target.trim());
        }}
      >
        <input
          aria-label="Endereço do site"
          value={target}
          onChange={(e) => setTarget(e.target.value)}
          placeholder="exemplo.com.br"
          maxLength={2048}
          autoCapitalize="none"
          spellCheck={false}
          required
        />
        <Button pending={check.isPending}>Verificar</Button>
      </form>
      {check.error && <ErrorNotice>{check.error.message}</ErrorNotice>}
      {check.data && !check.isPending && (
        <Verdict
          probe={check.data}
          onMonitor={
            canEdit
              ? () => navigate('/services', { state: { endpoint: check.data.target } })
              : undefined
          }
        />
      )}
      {!!recent.length && (
        <Panel title="Últimas verificações">
          <ul className="check-recent">
            {recent.map((r) => (
              <li key={r.target}>
                <Beacon status={r.up ? 'UP' : 'DOWN'} />
                <button type="button" onClick={() => run(r.target)} disabled={check.isPending}>
                  {address(r.target)}
                </button>
                <span>
                  {r.up ? 'No ar' : 'Sem resposta válida'} em {date(r.at)}
                </span>
              </li>
            ))}
          </ul>
        </Panel>
      )}
    </>
  );
}

function Verdict({ probe, onMonitor }: { probe: Probe; onMonitor?: () => void }) {
  const local = probe.result.errorCode === 'LOCAL_NETWORK';
  const name = address(probe.target);
  return (
    <section className="panel check-verdict" role="status">
      <div className="heading-title">
        <Beacon status={probe.up ? 'UP' : 'DOWN'} beat={probe.checkedAt} large />
        <h2>
          {local
            ? 'A internet deste computador parece estar fora.'
            : probe.up
              ? `${name} está no ar.`
              : `${name} está com problema.`}
        </h2>
      </div>
      <ProbeSummary probe={probe} />
      {monitorKind(probe.target) === 'site' && probe.target.startsWith('http') && (
        <DomainLine host={hostOf(probe.target)} />
      )}
      {probe.up ? (
        <details>
          <summary>Não abre só para você?</summary>
          <ul>
            <li>Recarregue sem cache com Ctrl + F5.</li>
            <li>Abra em uma janela anônima ou em outro navegador.</li>
            <li>
              No Windows, rode <code>ipconfig /flushdns</code> para limpar o DNS.
            </li>
            <li>Teste pela rede do celular para descartar a sua conexão.</li>
          </ul>
        </details>
      ) : (
        <p className="op-footnote">
          A verificação sai deste computador. Para confirmar que o problema é geral, abra o site
          pela rede do celular.
        </p>
      )}
      {onMonitor && (
        <Button variant="secondary" onClick={onMonitor}>
          Acompanhar este endereço
        </Button>
      )}
    </section>
  );
}

function DomainLine({ host }: { host: string }) {
  const domain = useQuery({
    queryKey: ['domain', host],
    queryFn: () => ops.domain(host),
    staleTime: 3_600_000,
    refetchInterval: false,
    retry: false,
  });
  if (!domain.data?.expiresAt) return null;
  const left = (Date.parse(domain.data.expiresAt) - Date.now()) / 1000;
  return (
    <p className="op-footnote">
      Domínio {domain.data.domain} {left > 0 ? `vence em ${daysLeft(left)}` : 'está vencido'} (
      {date(domain.data.expiresAt)}).
    </p>
  );
}
