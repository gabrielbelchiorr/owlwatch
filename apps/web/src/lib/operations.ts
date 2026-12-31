import { request } from './api';
import type { ServiceInput } from './monitors';
export type Service = {
  id: string;
  name: string;
  description: string;
  endpoint: string;
  environment: string;
  ownerName: string;
  tags: string;
  criticality: string;
  intervalSeconds: number;
  timeoutMs: number;
  latencyThresholdMs: number;
  expectedStatus: number;
  expectedContent: string;
  contentMode: string;
  failureThreshold: number;
  graceSeconds: number;
  runbook: string;
  sloTarget: number;
  enabled: boolean;
  publicVisible: boolean;
  status: string;
  lastCheckAt: string | null;
  failures?: number;
  domainName?: string | null;
  domainExpiresAt?: string | null;
};
export type Check = {
  id: string;
  checkedAt: string;
  httpStatus: number | null;
  latencyMs: number | null;
  outcome: string;
  errorCode: string | null;
  dnsMs?: number | null;
  connectMs?: number | null;
  tlsMs?: number | null;
  firstByteMs?: number | null;
};
/** Verificação avulsa: nada é gravado no servidor. */
export type Probe = {
  target: string;
  checkedAt: string;
  up: boolean;
  result: {
    httpStatus: number | null;
    latencyMs: number | null;
    outcome: string;
    errorCode: string | null;
    certificateExpiresAt: string | null;
    details?: {
      dnsMs: number | null;
      connectMs: number | null;
      tlsMs: number | null;
      firstByteMs: number | null;
      address: string | null;
      location: string | null;
      evidence: string;
    };
  };
};
export type Beat = {
  serviceId: string;
  checkedAt: string;
  latencyMs: number | null;
  outcome: string;
};
export type Metrics = {
  total: number;
  eligible: number;
  healthy: number;
  failures: number;
  timeouts: number;
  meanLatencyMs: number | null;
  p50: number | null;
  p95: number | null;
  successRate: number | null;
  estimatedCoverage: number | null;
  coverageNote: string;
};
export type Point = {
  bucket: string;
  total: number;
  healthy: number;
  failures: number;
  meanLatencyMs: number | null;
  p95: number | null;
};
export type Incident = {
  id: string;
  serviceId: string;
  serviceName: string;
  status: string;
  severity: string;
  title: string;
  openedAt: string;
  acknowledgedAt: string | null;
  resolvedAt: string | null;
  assignedTo: string | null;
  assignedName?: string | null;
  source?: 'AUTOMATIC' | 'MANUAL';
  reopenedCount?: number;
  resolutionNote: string;
  postmortem: string;
  runbook?: string;
  evidence?: string;
  recentChanges?: Annotation[];
  events?: {
    id: string;
    eventType: string;
    message: string;
    occurredAt: string;
    actorName?: string | null;
  }[];
};
export type Notice = {
  id: string;
  severity: string;
  title: string;
  message: string;
  linkPath?: string;
  createdAt: string;
  readAt: string | null;
};
export type MaintenanceWindow = {
  id: string;
  kind: string;
  startsAt: string;
  endsAt: string;
  reason: string;
  cancelledAt?: string;
};
export type Annotation = {
  id: string;
  kind: string;
  message: string;
  version?: string | null;
  occurredAt: string;
};
export type DeploymentHealth = {
  days: number;
  total: number;
  followedByIncident: number;
  rate: number | null;
};
export type AlertChannel = {
  id: string;
  kind: string;
  name: string;
  minimumSeverity: string;
  lastStatus: string | null;
  lastDeliveryAt: string | null;
};
export type IntegrationToken = {
  id: string;
  name: string;
  createdAt: string;
  lastUsedAt: string | null;
};
export type Member = {
  id: string;
  displayName: string;
  email: string;
  role: string;
  emailVerified: boolean;
};
export type Slo = {
  target: number;
  windowDays: number;
  samples: number;
  successRate: number | null;
  budgetRemainingPercent: number | null;
  burn1h: number | null;
  burn5m: number | null;
  burn6h: number | null;
  burn30m: number | null;
  sufficientData: boolean;
};
export type Dashboard = {
  services: Service[];
  counts: Record<string, number>;
  activeIncidents: number;
  metrics: Metrics;
  series: Point[];
  engine: { overdue: number; stale: number; offline?: boolean };
  generatedAt: string;
  timeline: {
    id: string;
    eventType: string;
    message: string;
    occurredAt: string;
    serviceName: string;
  }[];
  incidentMetrics: {
    mttaSeconds: number | null;
    mttrSeconds: number | null;
    incidentCount: number;
  };
};
export type ServiceReport = {
  service: Service;
  metrics: Metrics;
  series: Point[];
  slo: Slo;
  annotations: Annotation[];
  deployments?: DeploymentHealth;
  windows: MaintenanceWindow[];
  certificateExpiresAt: { certificateExpiresAt: string }[];
};
export type Availability = {
  days: number;
  from: string;
  total: number;
  healthy: number;
  successRate: number | null;
  daily: { day: string; total: number; healthy: number; failures: number }[];
};
export type UptimeReport = {
  days: number;
  from: string;
  to: string;
  uptime: number | null;
  checks: number;
  incidents: number;
  downtimeSeconds: number;
  services: {
    id: string;
    name: string;
    endpoint: string;
    enabled: boolean;
    sloTarget: number;
    total: number;
    failures: number;
    meanLatencyMs: number | null;
    uptime: number | null;
    previousUptime: number | null;
    incidents: number;
    downtimeSeconds: number;
    longestSeconds: number;
  }[];
};
/** Página oficial de status de outra empresa. O estado só vem nas acompanhadas. */
export type Dependency = {
  id: string;
  name: string;
  category: string;
  page: string;
  watched: boolean;
  indicator?: string;
  checkedAt?: string;
  changedAt?: string;
  incidents?: { name: string; status: string; link: string; updatedAt: string }[];
};
export type StatusPost = { id: string; title: string; message: string; createdAt: string };
export function mutate<T = void>(path: string, body?: unknown, method = 'POST') {
  return request<T>(path, {
    method,
    headers: { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
}
export const ops = {
  dashboard: (hours: number, environment = '', status = '') =>
    request<Dashboard>(
      `/api/v1/reporting/dashboard?${new URLSearchParams({ hours: String(hours), environment, status })}`,
    ),
  services: () => request<Service[]>('/api/v1/services'),
  pulse: () => request<Beat[]>('/api/v1/services/pulse'),
  service: (id: string, hours: number) =>
    request<ServiceReport>(`/api/v1/reporting/services/${id}?hours=${hours}`),
  availability: (id: string, days: number) =>
    request<Availability>(`/api/v1/reporting/services/${id}/availability?days=${days}`),
  uptime: (days: number) => request<UptimeReport>(`/api/v1/reporting/uptime?days=${days}`),
  dependencies: () => request<Dependency[]>('/api/v1/dependencies'),
  checks: (id: string, hours: number, page = 0) =>
    request<Check[]>(`/api/v1/services/${id}/checks?hours=${hours}&page=${page}`),
  check: (body: {
    target: string;
    expectedStatus?: number | null;
    expectedContent?: string;
    contentMode?: string;
  }) => mutate<Probe>('/api/v1/tools/check', body),
  domain: (host: string) =>
    request<{ domain: string; expiresAt: string | null }>(
      `/api/v1/tools/domain?host=${encodeURIComponent(host)}`,
    ),
  checkNow: (id: string) => mutate(`/api/v1/services/${id}/check`),
  heartbeat: (id: string) => request<{ token: string }>(`/api/v1/services/${id}/heartbeat`),
  save: (data: ServiceInput, id?: string) =>
    mutate<Service>(`/api/v1/services${id ? '/' + id : ''}`, data, id ? 'PUT' : 'POST'),
  incidents: (status = '', page = 0) =>
    request<Incident[]>(`/api/v1/incidents?${new URLSearchParams({ status, page: String(page) })}`),
  openIncident: (body: { serviceId: string; severity: string; title: string; message: string }) =>
    mutate<{ id: string }>('/api/v1/incidents', body),
  deleteService: (id: string) =>
    mutate(`/api/v1/services/${encodeURIComponent(id)}`, undefined, 'DELETE'),
  incident: (id: string) => request<Incident>(`/api/v1/incidents/${id}`),
  notifications: () => request<Notice[]>('/api/v1/notifications'),
  channels: () => request<AlertChannel[]>('/api/v1/notifications/channels'),
  tokens: () => request<IntegrationToken[]>('/api/v1/integrations/tokens'),
  team: () => request<Member[]>('/api/v1/account/team'),
  account: () =>
    request<{
      id: string;
      displayName: string;
      email: string;
      emailVerified: boolean;
      mfaEnabled: boolean;
      mfaAvailable: boolean;
    }>('/api/v1/account'),
  preferences: () =>
    request<{ emailEnabled: boolean; minimumSeverity: string; weeklySummary: boolean }>(
      '/api/v1/notifications/preferences',
    ),
  config: () => request<{ demoEnabled: boolean }>('/api/v1/public/config'),
};
