import type { Service } from './operations';

/** O tipo do monitor vem do endereço, como no servidor. */
export type MonitorKind = 'site' | 'port' | 'dns' | 'heartbeat';
export const monitorKind = (endpoint: string): MonitorKind =>
  endpoint === 'heartbeat'
    ? 'heartbeat'
    : endpoint.startsWith('tcp://')
      ? 'port'
      : endpoint.startsWith('dns://')
        ? 'dns'
        : 'site';
export const kindNames: Record<MonitorKind, string> = {
  site: 'Site ou API',
  port: 'Porta',
  dns: 'DNS',
  heartbeat: 'Tarefa agendada',
};
export const recordTypes = ['A', 'AAAA', 'CNAME', 'MX', 'NS', 'TXT'];

/** Endereço como as pessoas leem: sem protocolo e sem barra final. */
export function address(endpoint: string) {
  const kind = monitorKind(endpoint);
  if (kind === 'heartbeat') return 'Tarefa agendada';
  if (kind === 'port') return endpoint.slice(6);
  if (kind === 'dns') {
    const [host, type] = endpoint.slice(6).split('/');
    return `${host} (registro ${type})`;
  }
  return endpoint.replace(/^https?:\/\//, '').replace(/\/$/, '');
}

/** Aceita o que se digita no navegador: "exemplo.com" vira https://exemplo.com. */
export function siteUrl(text: string) {
  const value = text.trim();
  return !value || value.startsWith('demo:') || /^[a-z][a-z0-9+.-]*:\/\//i.test(value)
    ? value
    : `https://${value}`;
}
export const hostOf = (endpoint: string) => {
  try {
    return new URL(siteUrl(endpoint)).hostname;
  } catch {
    return '';
  }
};

/** Já falhou, mas ainda não o bastante para abrir um incidente. */
export const confirming = (s: Service) =>
  s.status === 'UNKNOWN' &&
  !!s.failures &&
  !!s.lastCheckAt &&
  Date.now() - Date.parse(s.lastCheckAt) < s.intervalSeconds * 3000;

export type ServiceInput = Omit<
  Service,
  'id' | 'status' | 'lastCheckAt' | 'domainName' | 'domainExpiresAt' | 'failures'
>;
/** Valores iniciais de um monitor novo, usados pelo formulário e pela importação. */
export const newService = (name: string, endpoint: string): ServiceInput => ({
  name,
  endpoint,
  description: '',
  environment: 'PRODUCTION',
  ownerName: '',
  tags: '',
  criticality: 'HIGH',
  intervalSeconds: 60,
  timeoutMs: 8000,
  latencyThresholdMs: 2000,
  expectedStatus: 200,
  expectedContent: '',
  contentMode: 'CONTAINS',
  failureThreshold: 3,
  graceSeconds: 300,
  runbook: '',
  sloTarget: 99,
  enabled: true,
  publicVisible: false,
});

/** Uma linha por monitor: "endereço" ou "nome, endereço". */
export function parseImport(text: string) {
  return text
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean)
    .map((line) => {
      const cut = line.search(/[,;\t][^,;\t]*$/);
      const endpoint = siteUrl(cut < 0 ? line : line.slice(cut + 1));
      const name = cut < 0 ? address(endpoint) : line.slice(0, cut).trim();
      return { name: (name || address(endpoint)).slice(0, 100), endpoint };
    });
}
