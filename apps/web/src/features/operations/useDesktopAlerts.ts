import { useEffect, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { tabTitle } from '../../components/accessibility';
import { ops } from '../../lib/operations';

const STORE = 'owlwatch.desktop-alerts';
const supported = () => 'Notification' in window;
const enabled = () => {
  try {
    return (
      supported() && Notification.permission === 'granted' && localStorage.getItem(STORE) === 'on'
    );
  } catch {
    return false;
  }
};

/** Preferência deste navegador: a permissão pertence a ele, não à conta. */
export function useDesktopPreference() {
  const [on, setOn] = useState(enabled);
  const [denied, setDenied] = useState(false);
  const change = async (next: boolean) => {
    const allowed = !next || (await Notification.requestPermission()) === 'granted';
    setDenied(!allowed);
    try {
      localStorage.setItem(STORE, next && allowed ? 'on' : 'off');
    } catch {
      // Sem armazenamento a preferência não pode ser guardada.
    }
    setOn(enabled());
  };
  return { supported: supported(), on, denied, change };
}

/** Título da aba com o que está fora do ar e aviso do sistema para cada novidade. */
export function useDesktopAlerts() {
  const services = useQuery({ queryKey: ['ops', 'services'], queryFn: ops.services });
  const notices = useQuery({ queryKey: ['ops', 'notifications'], queryFn: ops.notifications });
  const down = services.data?.filter((s) => s.status === 'DOWN').length ?? 0;
  useEffect(() => {
    tabTitle({ alert: down ? `(${down} fora do ar) ` : '' });
    return () => tabTitle({ alert: '' });
  }, [down]);
  // A primeira leitura é o ponto de partida: o que já estava lá não é novidade.
  const seen = useRef<Set<string>>(undefined);
  useEffect(() => {
    if (!notices.data) return;
    const known = seen.current;
    seen.current = new Set([...(known ?? []), ...notices.data.map((n) => n.id)]);
    if (!known || !enabled()) return;
    for (const n of notices.data
      .filter((item) => !known.has(item.id) && !item.readAt)
      .slice(0, 3)) {
      try {
        // A mesma etiqueta em várias abas mostra um aviso só.
        const alert = new Notification(n.title, { body: n.message, tag: n.id, icon: '/icon.svg' });
        alert.onclick = () => {
          window.focus();
          alert.close();
        };
      } catch {
        // Alguns celulares só aceitam avisos por service worker.
      }
    }
  }, [notices.data]);
  return { unread: notices.data?.filter((n) => !n.readAt).length ?? 0 };
}
