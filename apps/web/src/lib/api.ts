export type CurrentUser = {
  id: string;
  displayName: string;
  email: string;
  organizationId: string;
  organizationName: string;
  role: 'ADMIN' | 'OPERATOR' | 'VIEWER';
  /** Definido pelo servidor (conta de demonstração somente leitura). */
  readOnly?: boolean;
};

export type AuditItem = {
  id: string;
  actorId: string | null;
  actorName?: string | null;
  action: string;
  resourceId: string;
  occurredAt: string;
};
export type AuditPage = { items: AuditItem[]; page: number; size: number; total: number };

export class ApiError extends Error {
  constructor(
    public readonly status: number,
    message: string,
    public readonly correlationId?: string,
  ) {
    super(message);
    this.name = 'ApiError';
  }
}

let csrf: { headerName: string; token: string } | undefined;
export function clearCsrf() {
  csrf = undefined;
}

export async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers);
  if (init.method && !['GET', 'HEAD', 'OPTIONS'].includes(init.method.toUpperCase())) {
    if (!csrf) csrf = await request('/api/v1/auth/csrf');
    headers.set(csrf!.headerName, csrf!.token);
  }
  let response: Response;
  try {
    response = await fetch(path, { ...init, headers, credentials: 'same-origin' });
  } catch {
    throw new ApiError(0, 'Não foi possível conectar ao servidor. Tente novamente.');
  }
  if (!response.ok) {
    const problem = (await response.json().catch(() => ({}))) as {
      detail?: string;
      title?: string;
    };
    if (response.status === 403) clearCsrf();
    throw new ApiError(
      response.status,
      problem.detail ?? problem.title ?? 'Não foi possível concluir a solicitação.',
      response.headers.get('X-Correlation-ID') ?? undefined,
    );
  }
  if (response.status === 204) return undefined as T;
  const text = await response.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

export const api = {
  me: () => request<CurrentUser>('/api/v1/auth/me'),
  health: () => request<{ status: string }>('/actuator/health/readiness'),
  platform: () => request<{ name: string; version: string; stage: string }>('/api/v1/platform'),
  audit: (page = 0) => request<AuditPage>(`/api/v1/audit?page=${page}&size=10`),
  async login(email: string, password: string, code = '') {
    try {
      await request('/api/v1/auth/login', {
        method: 'POST',
        body: new URLSearchParams({ email, password, code }),
        headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      });
    } finally {
      clearCsrf();
    }
  },
  register: (data: {
    displayName: string;
    email: string;
    password: string;
    organizationName: string;
  }) =>
    request('/api/v1/auth/register', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(data),
    }),
  async logout() {
    try {
      await request('/api/v1/auth/logout', { method: 'POST' });
    } finally {
      clearCsrf();
    }
  },
};
