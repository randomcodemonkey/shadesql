export interface UserInfo {
  authenticated: boolean;
  name?: string;
  roles?: string[];
}

export interface ShadeView {
  name: string;
  version: number;
  status: 'running' | 'stopped';
  backend: string;
  username: string;
  password: string;
  url: string;
  createdAt: string;
  forkOf: string | null;
  bytes: number;
  activeConnections: number;
}

export interface Snapshot {
  name: string;
  createdAt: number;
}

export interface TableInfo {
  schema: string;
  table: string;
  rows: number;
  totalBytes: number;
  heapBytes: number;
  indexBytes: number;
}

export interface IndexInfo {
  schema: string;
  table: string;
  name: string;
  bytes: number;
  unique: boolean;
  primary: boolean;
  definition: string;
}

export interface ForeignKeyInfo {
  name: string;
  table: string;
  referencedTable: string;
  definition: string;
}

export interface SchemaInfo {
  tables: TableInfo[];
  indexes: IndexInfo[];
  foreignKeys: ForeignKeyInfo[];
}

export interface UserView {
  name: string;
  superuser: boolean;
  canLogin: boolean;
}

export interface CreatedUser {
  name: string;
  password: string;
}

export interface QueryStat {
  query: string;
  calls: number;
  totalMs: number;
  meanMs: number;
  maxMs: number;
}

export interface TableStat {
  table: string;
  rows: number;
  seqScans: number;
  idxScans: number;
}

export interface UnindexedQuery {
  query: string;
  table: string;
  calls: number;
  totalMs: number;
  meanMs: number;
  maxMs: number;
}

export interface DatabaseReport {
  shade: string;
  version: number;
  calls: number;
  totalMs: number;
  meanMs: number;
  queries: QueryStat[];
  tables: TableStat[];
  missingIndexes: string[];
  unusedIndexes: string[];
  unindexedQueries: UnindexedQuery[];
}

export interface ReportSummary {
  id: string;
  startedAt: string;
  endedAt: string;
  minutes: number;
  databases: number;
  totalMs: number;
}

export interface AnalyticsReport {
  id: string;
  startedAt: string;
  endedAt: string;
  minutes: number;
  databases: DatabaseReport[];
}

export interface AnalyticsStatus {
  running: boolean;
  startedAt: string | null;
  endsAt: string | null;
  minutes: number;
  remainingSeconds: number;
  databases: number;
  reports: ReportSummary[];
}

export interface McpKey {
  id: string;
  name: string;
  prefix: string;
  createdAt: string;
}

export interface McpStatus {
  enabled: boolean;
  endpoint: string;
  keys: McpKey[];
}

export interface CreatedMcpKey extends McpKey {
  token: string;
}
