import type {
  AnalyticsReport,
  AnalyticsStatus,
  CreatedMcpKey,
  CreatedUser,
  McpStatus,
  SchemaInfo,
  ShadeView,
  Snapshot,
  UserInfo,
  UserView,
} from './types';

export class ApiError extends Error {
  readonly status: number;

  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers);
  if (init.body !== undefined && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }
  const response = await fetch(path, { ...init, headers, credentials: 'same-origin' });

  if (response.status === 401) {
    window.dispatchEvent(new Event('shadesql:unauthorized'));
    throw new ApiError(401, 'Not signed in');
  }
  if (!response.ok) {
    let message = response.statusText || `Request failed (${response.status})`;
    try {
      const body = (await response.json()) as { message?: string };
      message = body.message ?? message;
    } catch {
      // non JSON error body
    }
    throw new ApiError(response.status, message);
  }
  if (response.status === 204) {
    return undefined as T;
  }
  return (await response.json()) as T;
}

export function errorMessage(error: unknown): string {
  return error instanceof Error ? error.message : String(error);
}

export const api = {
  me: () => request<UserInfo>('/api/v1/user'),
  login: async (username: string, password: string) => {
    const body = new URLSearchParams({ username, password });
    const response = await fetch('/login', {
      method: 'POST',
      credentials: 'same-origin',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: body.toString(),
    });
    if (!response.ok) {
      throw new ApiError(response.status, 'Invalid username or password');
    }
    return (await response.json()) as UserInfo;
  },
  logout: () => {
    window.location.href = '/logout';
  },

  shades: () => request<ShadeView[]>('/api/shades'),
  shade: (name: string) => request<ShadeView>(`/api/shades/${encodeURIComponent(name)}`),
  createShade: (name: string, version: number) =>
    request<ShadeView>('/api/shades', { method: 'POST', body: JSON.stringify({ name, version }) }),
  importShade: (source: {
    name: string;
    host: string;
    port: number;
    database: string;
    username: string;
    password: string;
  }) =>
    request<ShadeView>('/api/shades/import', {
      method: 'POST',
      body: JSON.stringify(source),
    }),
  removeShade: (name: string) =>
    request<void>(`/api/shades/${encodeURIComponent(name)}`, { method: 'DELETE' }),
  shadeAction: (name: string, action: 'start' | 'stop' | 'restart') =>
    request<ShadeView>(`/api/shades/${encodeURIComponent(name)}/${action}`, { method: 'POST' }),
  schema: (name: string) =>
    request<SchemaInfo>(`/api/shades/${encodeURIComponent(name)}/schema`),

  snapshots: (name: string) =>
    request<Snapshot[]>(`/api/shades/${encodeURIComponent(name)}/snapshots`),
  createSnapshot: (name: string, label?: string) =>
    request<Snapshot>(`/api/shades/${encodeURIComponent(name)}/snapshots`, {
      method: 'POST',
      body: JSON.stringify({ name: label ?? null }),
    }),
  deleteSnapshot: (name: string, snapshot: string) =>
    request<void>(
      `/api/shades/${encodeURIComponent(name)}/snapshots/${encodeURIComponent(snapshot)}`,
      { method: 'DELETE' },
    ),
  fork: (name: string, forkName: string, snapshot?: string) =>
    request<ShadeView>(`/api/shades/${encodeURIComponent(name)}/fork`, {
      method: 'POST',
      body: JSON.stringify({ name: forkName, snapshot: snapshot ?? null }),
    }),
  promote: (name: string) =>
    request<ShadeView>(`/api/shades/${encodeURIComponent(name)}/promote`, { method: 'POST' }),

  users: (name: string) =>
    request<UserView[]>(`/api/shades/${encodeURIComponent(name)}/users`),
  createUser: (name: string, username: string, password?: string) =>
    request<CreatedUser>(`/api/shades/${encodeURIComponent(name)}/users`, {
      method: 'POST',
      body: JSON.stringify({ username, password: password ?? null }),
    }),
  setUserPassword: (name: string, user: string, password: string) =>
    request<void>(`/api/shades/${encodeURIComponent(name)}/users/${encodeURIComponent(user)}`, {
      method: 'PUT',
      body: JSON.stringify({ password }),
    }),
  deleteUser: (name: string, user: string) =>
    request<void>(`/api/shades/${encodeURIComponent(name)}/users/${encodeURIComponent(user)}`, {
      method: 'DELETE',
    }),

  mcp: () => request<McpStatus>('/api/mcp'),
  createMcpKey: (name: string) =>
    request<CreatedMcpKey>('/api/mcp/keys', {
      method: 'POST',
      body: JSON.stringify({ name }),
    }),
  revokeMcpKey: (id: string) =>
    request<void>(`/api/mcp/keys/${encodeURIComponent(id)}`, { method: 'DELETE' }),

  analytics: () => request<AnalyticsStatus>('/api/analytics'),
  startAnalytics: (minutes: number) =>
    request<AnalyticsStatus>('/api/analytics', {
      method: 'POST',
      body: JSON.stringify({ minutes }),
    }),
  stopAnalytics: () => request<AnalyticsStatus>('/api/analytics/stop', { method: 'POST' }),
  report: (id: string) =>
    request<AnalyticsReport>(`/api/analytics/reports/${encodeURIComponent(id)}`),
  deleteReport: (id: string) =>
    request<void>(`/api/analytics/reports/${encodeURIComponent(id)}`, { method: 'DELETE' }),
};
