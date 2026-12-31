import { useLayoutEffect, useRef } from 'react';

const tab = { page: '', alert: '' };
/** A página dá o nome e os alertas entram na frente; cada parte muda sozinha. */
export function tabTitle(part: Partial<typeof tab>) {
  Object.assign(tab, part);
  document.title = `${tab.alert}Owlwatch · ${tab.page}`;
}
/** Devolve foco ao controle que abriu o formulário; evita roubar foco ao navegar. */
export function useFormFocus() {
  const ref = useRef<HTMLFormElement>(null);
  useLayoutEffect(() => {
    const previous = document.activeElement;
    const form = ref.current;
    form?.querySelector<HTMLElement>('input, select, textarea')?.focus();
    return () => {
      if (
        form?.contains(document.activeElement) &&
        previous instanceof HTMLElement &&
        previous.isConnected
      )
        previous.focus();
    };
  }, []);
  return ref;
}

/** Foco e título acompanham a navegação da SPA, inclusive dados carregados depois. */
export function useRouteFocus(pathname: string) {
  useLayoutEffect(() => {
    const main = document.getElementById('main-content');
    if (!main) return;
    const focus = () => {
      const heading = main.querySelector('h1');
      if (!heading) return false;
      heading.tabIndex = -1;
      heading.focus({ preventScroll: true });
      tabTitle({ page: heading.textContent });
      return true;
    };
    if (focus()) return;
    const observer = new MutationObserver(() => {
      if (focus()) observer.disconnect();
    });
    observer.observe(main, { childList: true, subtree: true });
    return () => observer.disconnect();
  }, [pathname]);
}

export function useMobileMenu(open: boolean, close: () => void) {
  useLayoutEffect(() => {
    if (!open || !window.matchMedia('(max-width: 760px)').matches) return;
    const sidebar = document.querySelector<HTMLElement>('.sidebar');
    const previous = document.activeElement;
    const main = document.querySelector<HTMLElement>('.app-main');
    if (!sidebar || !main) return;
    const wasInert = main.inert;
    main.inert = true;
    const controls = () =>
      Array.from(
        sidebar.querySelectorAll<HTMLElement>('button:not(:disabled), a[href], select'),
      ).filter((e) => e.getClientRects().length > 0);
    controls()[0]?.focus();
    function keydown(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        event.preventDefault();
        close();
      }
      if (event.key !== 'Tab') return;
      const elements = controls();
      const first = elements[0],
        last = elements.at(-1);
      if (event.shiftKey && document.activeElement === first) {
        event.preventDefault();
        last?.focus();
      } else if (!event.shiftKey && document.activeElement === last) {
        event.preventDefault();
        first?.focus();
      }
    }
    sidebar.addEventListener('keydown', keydown);
    return () => {
      main.inert = wasInert;
      sidebar.removeEventListener('keydown', keydown);
      if (
        previous instanceof HTMLElement &&
        previous.isConnected &&
        sidebar.contains(document.activeElement)
      )
        previous.focus();
    };
  }, [open, close]);
}

/** Posiciona o marcador do menu sobre a página atual; a primeira posição não anima. */
export function useNavIndicator(pathname: string) {
  const ref = useRef<HTMLElement>(null);
  useLayoutEffect(() => {
    const marker = ref.current?.querySelector<HTMLElement>('.nav-indicator');
    const active = ref.current?.querySelector<HTMLElement>('a.active');
    if (!marker) return;
    marker.style.height = `${active?.offsetHeight ?? 0}px`;
    if (active) marker.style.transform = `translateY(${active.offsetTop}px)`;
    const frame = requestAnimationFrame(() => (marker.dataset.ready = ''));
    return () => cancelAnimationFrame(frame);
  }, [pathname]);
  return ref;
}
