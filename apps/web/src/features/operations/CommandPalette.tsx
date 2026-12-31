import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Search } from 'lucide-react';
import { ops } from '../../lib/operations';
import { address } from '../../lib/monitors';
import { statusNames } from './common';

type Item = { to: string; label: string; note: string };
const plain = (text: string) => text.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();

export function CommandPalette({ pages }: { pages: [path: string, label: string][] }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const [open, setOpen] = useState(false);
  useEffect(() => {
    const keydown = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && !e.altKey && !e.shiftKey && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        setOpen((value) => !value);
      }
    };
    document.addEventListener('keydown', keydown);
    return () => document.removeEventListener('keydown', keydown);
  }, []);
  useEffect(() => {
    if (open && !dialog.current?.open) dialog.current?.showModal();
    if (!open && dialog.current?.open) dialog.current.close();
  }, [open]);
  return (
    <>
      <button className="search-button" onClick={() => setOpen(true)} aria-label="Buscar">
        <Search size={16} aria-hidden="true" />
        <span aria-hidden="true">Buscar</span>
        <kbd aria-hidden="true">Ctrl K</kbd>
      </button>
      <dialog
        ref={dialog}
        className="palette"
        aria-label="Busca rápida"
        onClose={() => setOpen(false)}
        onClick={(e) => e.target === e.currentTarget && setOpen(false)}
      >
        {open && <Results pages={pages} close={() => setOpen(false)} />}
      </dialog>
    </>
  );
}

function Results({ pages, close }: { pages: [string, string][]; close: () => void }) {
  const navigate = useNavigate();
  const [query, setQuery] = useState('');
  const [selected, setSelected] = useState(0);
  const services = useQuery({ queryKey: ['ops', 'services'], queryFn: ops.services });
  const active = useQuery({
    queryKey: ['ops', 'incidents', 'palette'],
    queryFn: () => ops.incidents(),
  });
  const items: Item[] = [
    ...(active.data ?? [])
      .filter((i) => i.status !== 'RESOLVED')
      .map((i) => ({ to: '/incidents/' + i.id, label: i.title, note: 'Incidente ativo' })),
    ...(services.data ?? []).map((s) => ({
      to: '/services/' + s.id,
      label: s.name,
      note: `${address(s.endpoint)}, ${(statusNames[s.status] ?? s.status).toLowerCase()}`,
    })),
    ...pages.map(([path, label]) => ({ to: '/' + path, label, note: 'Página' })),
  ];
  const words = plain(query).split(/\s+/).filter(Boolean);
  const found = items
    .filter((i) => words.every((w) => plain(`${i.label} ${i.note}`).includes(w)))
    .slice(0, 12);
  const current = Math.min(selected, found.length - 1);
  const go = (item?: Item) => {
    if (!item) return;
    close();
    void navigate(item.to);
  };
  const move = (step: number) => {
    const next = (current + step + found.length) % Math.max(1, found.length);
    setSelected(next);
    document.getElementById(`palette-${next}`)?.scrollIntoView?.({ block: 'nearest' });
  };
  return (
    <>
      <input
        autoFocus
        role="combobox"
        aria-label="Buscar serviço, incidente ou página"
        aria-expanded="true"
        aria-controls="palette-results"
        aria-activedescendant={found.length ? `palette-${current}` : undefined}
        placeholder="Serviço, incidente ou página"
        value={query}
        onChange={(e) => {
          setQuery(e.target.value);
          setSelected(0);
        }}
        onKeyDown={(e) => {
          if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
            e.preventDefault();
            move(e.key === 'ArrowDown' ? 1 : -1);
          }
          if (e.key === 'Enter') {
            e.preventDefault();
            go(found[current]);
          }
        }}
      />
      <ul id="palette-results" role="listbox" aria-label="Resultados">
        {found.map((item, i) => (
          <li
            key={item.to}
            id={`palette-${i}`}
            role="option"
            aria-selected={i === current}
            onMouseMove={() => setSelected(i)}
            onClick={() => go(item)}
          >
            <span>{item.label}</span>
            <small>{item.note}</small>
          </li>
        ))}
      </ul>
      {!found.length && <p role="status">Nada encontrado para “{query}”.</p>}
    </>
  );
}
