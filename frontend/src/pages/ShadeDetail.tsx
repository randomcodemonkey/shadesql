import { Fragment, useCallback, useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { api, errorMessage } from '../api';
import { useLogStream } from '../live';
import type {
  CreatedUser,
  SchemaInfo,
  ShadeView,
  Snapshot,
  UserView,
} from '../types';
import { bytes, copyText, timestamp, timestampMs, toast } from '../format';
import { Modal } from '../components/Modal';
import { Confirm } from '../components/Confirm';

const TABS = ['overview', 'logs', 'tables', 'snapshots', 'users'] as const;
type Tab = (typeof TABS)[number];

export function ShadeDetailPage() {
  const { name = '', tab: tabParam } = useParams();
  const navigate = useNavigate();
  const [shade, setShade] = useState<ShadeView | null>(null);
  const tab: Tab = TABS.includes(tabParam as Tab) ? (tabParam as Tab) : 'overview';
  const [busy, setBusy] = useState<string | null>(null);

  const [schema, setSchema] = useState<SchemaInfo | null>(null);
  const [tableFilter, setTableFilter] = useState('');
  const [expandedTables, setExpandedTables] = useState<Set<string>>(new Set());
  const [snapshots, setSnapshots] = useState<Snapshot[]>([]);
  const [users, setUsers] = useState<UserView[]>([]);

  const [logOn, setLogOn] = useState(true);
  const logsRef = useRef<HTMLPreElement>(null);

  const [forkOpen, setForkOpen] = useState(false);
  const [forkName, setForkName] = useState('');
  const [forkSnapshot, setForkSnapshot] = useState<string | null>(null);
  const [snapshotOpen, setSnapshotOpen] = useState(false);
  const [snapshotLabel, setSnapshotLabel] = useState('');
  const [deleteShade, setDeleteShade] = useState(false);
  const [deleteSnapshot, setDeleteSnapshot] = useState<Snapshot | null>(null);
  const [createUserOpen, setCreateUserOpen] = useState(false);
  const [newUser, setNewUser] = useState('');
  const [newUserPassword, setNewUserPassword] = useState('');
  const [createdUser, setCreatedUser] = useState<CreatedUser | null>(null);
  const [passwordUser, setPasswordUser] = useState<UserView | null>(null);
  const [passwordValue, setPasswordValue] = useState('');
  const [deleteUser, setDeleteUser] = useState<UserView | null>(null);
  const [promoteOpen, setPromoteOpen] = useState(false);

  const load = useCallback(async () => {
    try {
      setShade(await api.shade(name));
    } catch (e) {
      toast(errorMessage(e), 'danger');
    }
  }, [name]);

  useEffect(() => {
    void load();
    const timer = window.setInterval(() => void load(), 5000);
    return () => window.clearInterval(timer);
  }, [load]);

  const loadSchema = useCallback(async () => {
    try {
      setSchema(await api.schema(name));
    } catch (e) {
      toast(errorMessage(e), 'danger');
    }
  }, [name]);

  const loadSnapshots = useCallback(async () => {
    try {
      setSnapshots(await api.snapshots(name));
    } catch (e) {
      toast(errorMessage(e), 'danger');
    }
  }, [name]);

  const loadUsers = useCallback(async () => {
    try {
      setUsers(await api.users(name));
    } catch (e) {
      toast(errorMessage(e), 'danger');
    }
  }, [name]);

  useEffect(() => {
    void loadSnapshots();
  }, [loadSnapshots]);

  useEffect(() => {
    if (tab === 'tables') {
      void loadSchema();
    }
    if (tab === 'snapshots') {
      void loadSnapshots();
    }
    if (tab === 'users') {
      void loadUsers();
    }
  }, [tab, loadSchema, loadSnapshots, loadUsers]);

  const logUrl = tab === 'logs' && logOn ? `/api/shades/${encodeURIComponent(name)}/logs` : null;
  const { lines, status } = useLogStream(logUrl);

  useEffect(() => {
    const element = logsRef.current;
    if (element !== null) {
      element.scrollTop = element.scrollHeight;
    }
  }, [lines]);

  const act = async (action: 'start' | 'stop' | 'restart') => {
    setBusy(action);
    try {
      setShade(await api.shadeAction(name, action));
      toast(`${name}: ${action} done`, 'success');
    } catch (e) {
      toast(errorMessage(e), 'danger');
    } finally {
      setBusy(null);
    }
  };

  const removeShade = async () => {
    setBusy('remove');
    try {
      await api.removeShade(name);
      toast(`Removed ${name}`, 'success');
      navigate('/shades');
    } catch (e) {
      toast(errorMessage(e), 'danger');
    } finally {
      setBusy(null);
    }
  };

  const fork = async () => {
    setBusy('fork');
    try {
      const created = await api.fork(name, forkName, forkSnapshot ?? undefined);
      toast(`Forked ${created.name}`, 'success');
      setForkOpen(false);
      navigate(`/shades/${encodeURIComponent(created.name)}`);
    } catch (e) {
      toast(errorMessage(e), 'danger');
    } finally {
      setBusy(null);
    }
  };

  const promote = async () => {
    setBusy('promote');
    try {
      const promoted = await api.promote(name);
      toast(`${name} promoted into ${promoted.name}`, 'success');
      navigate(`/shades/${encodeURIComponent(promoted.name)}`);
    } catch (e) {
      toast(errorMessage(e), 'danger');
    } finally {
      setBusy(null);
    }
  };

  const snapshot = async () => {
    setBusy('snapshot');
    try {
      await api.createSnapshot(name, snapshotLabel || undefined);
      toast('Snapshot created', 'success');
      setSnapshotOpen(false);
      setSnapshotLabel('');
      await loadSnapshots();
    } catch (e) {
      toast(errorMessage(e), 'danger');
    } finally {
      setBusy(null);
    }
  };

  const removeSnapshot = async () => {
    if (deleteSnapshot === null) {
      return;
    }
    setBusy('remove-snapshot');
    try {
      await api.deleteSnapshot(name, deleteSnapshot.name);
      toast('Snapshot deleted', 'success');
      setDeleteSnapshot(null);
      await loadSnapshots();
    } catch (e) {
      toast(errorMessage(e), 'danger');
    } finally {
      setBusy(null);
    }
  };

  const createUser = async () => {
    setBusy('create-user');
    try {
      const created = await api.createUser(name, newUser, newUserPassword || undefined);
      setCreatedUser(created);
      setNewUser('');
      setNewUserPassword('');
      await loadUsers();
    } catch (e) {
      toast(errorMessage(e), 'danger');
    } finally {
      setBusy(null);
    }
  };

  const resetPassword = async () => {
    if (passwordUser === null) {
      return;
    }
    setBusy('password');
    try {
      await api.setUserPassword(name, passwordUser.name, passwordValue);
      toast(`Password updated for ${passwordUser.name}`, 'success');
      setPasswordUser(null);
      setPasswordValue('');
    } catch (e) {
      toast(errorMessage(e), 'danger');
    } finally {
      setBusy(null);
    }
  };

  const removeUser = async () => {
    if (deleteUser === null) {
      return;
    }
    setBusy('remove-user');
    try {
      await api.deleteUser(name, deleteUser.name);
      toast(`Dropped ${deleteUser.name}`, 'success');
      setDeleteUser(null);
      await loadUsers();
    } catch (e) {
      toast(errorMessage(e), 'danger');
    } finally {
      setBusy(null);
    }
  };

  const copy = async (value: string, label: string) => {
    try {
      await copyText(value);
      toast(`${label} copied`, 'success');
    } catch {
      toast('Clipboard is not available', 'danger');
    }
  };

  if (shade === null) {
    return (
      <div className="loading-block">
        <span className="spinner spinner--lg" /> Loading {name}...
      </div>
    );
  }

  const tabs: { id: Tab; label: string }[] = [
    { id: 'overview', label: 'Overview' },
    { id: 'logs', label: 'Logs' },
    { id: 'tables', label: 'Tables' },
    { id: 'snapshots', label: `Snapshots (${snapshots.length})` },
    { id: 'users', label: 'Users' },
  ];

  const match = (value: string, filter: string) =>
    value.toLowerCase().includes(filter.trim().toLowerCase());
  const indexesByTable = new Map<string, SchemaInfo['indexes']>();
  for (const index of schema?.indexes ?? []) {
    const key = `${index.schema}.${index.table}`;
    const list = indexesByTable.get(key);
    if (list === undefined) {
      indexesByTable.set(key, [index]);
    } else {
      list.push(index);
    }
  }
  const foreignKeysByTable = new Map<string, SchemaInfo['foreignKeys']>();
  for (const key of schema?.foreignKeys ?? []) {
    const list = foreignKeysByTable.get(key.table);
    if (list === undefined) {
      foreignKeysByTable.set(key.table, [key]);
    } else {
      list.push(key);
    }
  }
  const filteredTables = (schema?.tables ?? []).filter((table) => {
    const key = `${table.schema}.${table.table}`;
    const haystack = [
      key,
      ...(indexesByTable.get(key) ?? []).map((index) => `${index.name} ${index.definition}`),
      ...(foreignKeysByTable.get(key) ?? []).map(
        (foreignKey) =>
          `${foreignKey.name} ${foreignKey.referencedTable} ${foreignKey.definition}`,
      ),
    ].join(' ');
    return match(haystack, tableFilter);
  });
  const toggleTable = (key: string) => {
    setExpandedTables((current) => {
      const next = new Set(current);
      if (next.has(key)) {
        next.delete(key);
      } else {
        next.add(key);
      }
      return next;
    });
  };

  return (
    <div className="stack-lg">
      <nav className="crumbs" aria-label="Breadcrumb">
        <Link to="/shades">databases</Link>
        <span aria-current="page">{shade.name}</span>
      </nav>

      <div className="row">
        <span className={`badge ${shade.status === 'running' ? 'success' : 'warning'}`}>
          {shade.status}
        </span>
        <span className="badge">pg{shade.version}</span>
        <span className="badge info">{shade.backend} storage</span>
        {shade.forkOf && (
          <span className="badge">
            fork of{' '}
            <Link className="mono" to={`/shades/${encodeURIComponent(shade.forkOf)}`}>
              {shade.forkOf}
            </Link>
          </span>
        )}
        <span className="badge">{bytes(shade.bytes)}</span>
      </div>

      <div className="tabs">
        {tabs.map((entry) => (
          <Link
            key={entry.id}
            className={`tab ${tab === entry.id ? 'is-active' : ''}`}
            aria-current={tab === entry.id ? 'page' : undefined}
            to={`/shades/${encodeURIComponent(name)}/${entry.id}`}
          >
            {entry.label}
          </Link>
        ))}
      </div>

      {tab === 'overview' && (
        <div className="page-split">
          <div className="page-split-side stack-lg">
            <div className="card">
              <div className="card-header">
                <span className="card-title">Actions</span>
              </div>
              <div className="card-body btn-group btn-group--vertical">
                <button
                  className="btn btn-primary"
                  disabled={busy !== null}
                  onClick={() => act(shade.status === 'running' ? 'stop' : 'start')}
                >
                  <i
                    className={`fa-solid ${
                      shade.status === 'running' ? 'fa-stop' : 'fa-play'
                    }`}
                    aria-hidden="true"
                  />{' '}
                  {shade.status === 'running' ? 'Stop' : 'Start'}
                </button>
                <button
                  className="btn"
                  disabled={busy !== null}
                  onClick={() => act('restart')}
                >
                  <i className="fa-solid fa-rotate-right" aria-hidden="true" /> Restart
                </button>
                <button
                  className="btn"
                  disabled={busy !== null}
                  onClick={() => {
                    setForkSnapshot(null);
                    setForkName(`${name}_fork`);
                    setForkOpen(true);
                  }}
                >
                  <i className="fa-solid fa-code-branch" aria-hidden="true" /> Fork
                </button>
                {shade.forkOf && (
                  <button
                    className="btn btn-warning"
                    disabled={busy !== null}
                    onClick={() => setPromoteOpen(true)}
                  >
                    <i className="fa-solid fa-arrow-up" aria-hidden="true" /> Promote into{' '}
                    {shade.forkOf}
                  </button>
                )}
                <button
                  className="btn btn-danger"
                  disabled={busy !== null}
                  onClick={() => setDeleteShade(true)}
                >
                  <i className="fa-solid fa-trash" aria-hidden="true" /> Delete
                </button>
              </div>
            </div>

            <div className="card">
              <div className="card-header">
                <span className="card-title">Details</span>
              </div>
              <div className="card-body">
                <div className="detail-row">
                  <span className="detail-key">Created</span>
                  <span className="detail-val">{timestamp(shade.createdAt)}</span>
                </div>
                <div className="detail-row">
                  <span className="detail-key">Fork of</span>
                  <span className="detail-val mono">{shade.forkOf ?? '-'}</span>
                </div>
                <div className="detail-row">
                  <span className="detail-key">Storage</span>
                  <span className="detail-val">{shade.backend}</span>
                </div>
                <div className="detail-row">
                  <span className="detail-key">Size</span>
                  <span className="detail-val">{bytes(shade.bytes)}</span>
                </div>
                <div className="detail-row">
                  <span className="detail-key">Active connections</span>
                  <span className="detail-val">{shade.activeConnections}</span>
                </div>
              </div>
            </div>
          </div>

          <div className="page-split-main stack-lg">
            <div className="card">
              <div className="card-header">
                <span className="card-title">Connection</span>
                <div className="card-actions">
                  <button className="btn btn-sm" onClick={() => copy(shade.url, 'URL')}>
                    Copy URL
                  </button>
                </div>
              </div>
              <div className="card-body stack">
                <div className="field">
                  <label className="field-label">Database URL</label>
                  <pre className="pre mono">{shade.url}</pre>
                  <span className="field-hint">
                    The database name in the URL selects this instance. Any user you create here
                    can connect through the proxy.
                  </span>
                </div>
                <div className="detail-row">
                  <span className="detail-key">User</span>
                  <span className="detail-val mono">{shade.username}</span>
                </div>
                <div className="detail-row">
                  <span className="detail-key">Password</span>
                  <span className="detail-val mono">{shade.password}</span>
                </div>
              </div>
            </div>

            <div className="card">
              <div className="card-header">
                <span className="card-title">Snapshots</span>
                <div className="card-actions">
                  <button
                    className="btn btn-sm"
                    onClick={() =>
                      navigate(`/shades/${encodeURIComponent(name)}/snapshots`)
                    }
                  >
                    Open snapshots
                  </button>
                </div>
              </div>
              <div className="card-body">
                <span className="faint">
                  Snapshot and fork operations briefly stop this database for a consistent copy.
                  Forks share blocks with the snapshot until they diverge.
                </span>
              </div>
            </div>
          </div>
        </div>
      )}

      {tab === 'logs' && (
        <div className="card">
          <div className="card-header">
            <span className="card-title">
              Logs{' '}
              <span className={`badge ${status === 'streaming' ? 'success' : ''}`}>{status}</span>
            </span>
            <div className="card-actions">
              <button className="btn btn-sm" onClick={() => setLogOn((on) => !on)}>
                {logOn ? 'Pause' : 'Resume'}
              </button>
            </div>
          </div>
          <div className="card-body">
            <pre
              className="pre mono"
              ref={logsRef}
              style={{ maxHeight: '32rem', overflow: 'auto' }}
            >
              {lines.length === 0 ? 'Waiting for log output...' : lines.join('\n')}
            </pre>
          </div>
        </div>
      )}

      {tab === 'tables' && (
        <div className="stack-lg">
          <div className="row">
            <span className="badge">{schema?.tables.length ?? 0} tables</span>
            <span className="badge">{schema?.indexes.length ?? 0} indexes</span>
            <span className="badge">{schema?.foreignKeys.length ?? 0} foreign keys</span>
            <button className="btn btn-sm row-end" onClick={() => void loadSchema()}>
              Refresh
            </button>
          </div>

          <div className="card">
            <div className="card-header">
              <span className="card-title">Tables</span>
              <div className="card-actions">
                <input
                  className="input input--sm"
                  type="search"
                  placeholder="Filter tables"
                  value={tableFilter}
                  onChange={(event) => setTableFilter(event.target.value)}
                />
              </div>
            </div>
            <div className="card-body">
              {schema === null ? (
                <span className="faint">Loading...</span>
              ) : schema.tables.length === 0 ? (
                <span className="faint">No user tables.</span>
              ) : filteredTables.length === 0 ? (
                <span className="faint">No matching tables.</span>
              ) : (
                <div className="table-responsive">
                  <table className="data-table">
                    <thead>
                      <tr>
                        <th>Table</th>
                        <th>Rows (est.)</th>
                        <th>Total</th>
                        <th>Heap</th>
                        <th>Indexes</th>
                      </tr>
                    </thead>
                    <tbody>
                      {filteredTables.map((table) => {
                        const key = `${table.schema}.${table.table}`;
                        const open = expandedTables.has(key);
                        const indexes = indexesByTable.get(key) ?? [];
                        const foreignKeys = foreignKeysByTable.get(key) ?? [];
                        return (
                          <Fragment key={key}>
                            <tr
                              aria-expanded={open}
                              tabIndex={0}
                              onClick={() => toggleTable(key)}
                              onKeyDown={(event) => {
                                if (event.key === 'Enter' || event.key === ' ') {
                                  event.preventDefault();
                                  toggleTable(key);
                                }
                              }}
                            >
                              <td data-label="Table">
                                <span className="row">
                                  <i
                                    className={`fa-solid ${open ? 'fa-chevron-down' : 'fa-chevron-right'}`}
                                    aria-hidden="true"
                                  />
                                  <span className="mono">{key}</span>
                                </span>
                              </td>
                              <td data-label="Rows (est.)">{table.rows.toLocaleString()}</td>
                              <td data-label="Total">{bytes(table.totalBytes)}</td>
                              <td data-label="Heap">{bytes(table.heapBytes)}</td>
                              <td data-label="Indexes">{bytes(table.indexBytes)}</td>
                            </tr>
                            {open && (
                              <tr>
                                <td colSpan={5}>
                                  <div className="stack-lg">
                                    <div className="stack">
                                      <span className="card-title">
                                        Indexes ({indexes.length})
                                      </span>
                                      {indexes.length === 0 ? (
                                        <span className="faint">No indexes.</span>
                                      ) : (
                                        <div className="table-responsive">
                                          <table className="data-table">
                                            <thead>
                                              <tr>
                                                <th>Index</th>
                                                <th>Size</th>
                                                <th>Flags</th>
                                                <th>Definition</th>
                                              </tr>
                                            </thead>
                                            <tbody>
                                              {indexes.map((index) => (
                                                <tr key={index.name}>
                                                  <td data-label="Index">
                                                    <span className="mono">{index.name}</span>
                                                  </td>
                                                  <td data-label="Size">
                                                    {bytes(index.bytes)}
                                                  </td>
                                                  <td data-label="Flags">
                                                    {index.primary && (
                                                      <span className="badge">primary</span>
                                                    )}{' '}
                                                    {index.unique && (
                                                      <span className="badge">unique</span>
                                                    )}
                                                  </td>
                                                  <td data-label="Definition">
                                                    <span className="mono">
                                                      {index.definition}
                                                    </span>
                                                  </td>
                                                </tr>
                                              ))}
                                            </tbody>
                                          </table>
                                        </div>
                                      )}
                                    </div>
                                    <div className="stack">
                                      <span className="card-title">
                                        Foreign keys ({foreignKeys.length})
                                      </span>
                                      {foreignKeys.length === 0 ? (
                                        <span className="faint">No foreign keys.</span>
                                      ) : (
                                        <div className="table-responsive">
                                          <table className="data-table">
                                            <thead>
                                              <tr>
                                                <th>Name</th>
                                                <th>References</th>
                                                <th>Definition</th>
                                              </tr>
                                            </thead>
                                            <tbody>
                                              {foreignKeys.map((foreignKey) => (
                                                <tr key={foreignKey.name}>
                                                  <td data-label="Name">
                                                    <span className="mono">
                                                      {foreignKey.name}
                                                    </span>
                                                  </td>
                                                  <td data-label="References">
                                                    <span className="mono">
                                                      {foreignKey.referencedTable}
                                                    </span>
                                                  </td>
                                                  <td data-label="Definition">
                                                    <span className="mono">
                                                      {foreignKey.definition}
                                                    </span>
                                                  </td>
                                                </tr>
                                              ))}
                                            </tbody>
                                          </table>
                                        </div>
                                      )}
                                    </div>
                                  </div>
                                </td>
                              </tr>
                            )}
                          </Fragment>
                        );
                      })}
                    </tbody>
                  </table>
                </div>
              )}
            </div>
          </div>
        </div>
      )}

      {tab === 'snapshots' && (
        <div className="stack-lg">
          <div className="row">
            <span className="badge">{snapshots.length} snapshots</span>
            <button
              className="btn btn-primary row-end"
              disabled={busy !== null}
              onClick={() => setSnapshotOpen(true)}
            >
              <i className="fa-solid fa-camera" aria-hidden="true" /> New snapshot
            </button>
          </div>

          <div className="card">
            <div className="card-header">
              <span className="card-title">Snapshots</span>
            </div>
            <div className="card-body">
              {snapshots.length === 0 ? (
                <span className="faint">No snapshots yet.</span>
              ) : (
                <div className="table-responsive">
                  <table className="data-table">
                    <thead>
                      <tr>
                        <th>Snapshot</th>
                        <th>Created</th>
                        <th className="data-table-actions">Actions</th>
                      </tr>
                    </thead>
                    <tbody>
                      {snapshots.map((entry) => (
                        <tr key={entry.name}>
                          <td data-label="Snapshot">
                            <span className="mono">{entry.name}</span>
                          </td>
                          <td data-label="Created">{timestampMs(entry.createdAt)}</td>
                          <td data-label="Actions" className="data-table-actions">
                            <button
                              className="btn btn-sm"
                              disabled={busy !== null}
                              onClick={() => {
                                setForkSnapshot(entry.name);
                                setForkName(`${name}_${entry.name}`);
                                setForkOpen(true);
                              }}
                            >
                              Fork
                            </button>
                            <button
                              className="btn btn-sm btn-danger"
                              disabled={busy !== null}
                              onClick={() => setDeleteSnapshot(entry)}
                            >
                              Delete
                            </button>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </div>
          </div>
        </div>
      )}

      {tab === 'users' && (
        <div className="stack-lg">
          <div className="row">
            <span className="badge">{users.length} login roles</span>
            <button
              className="btn btn-primary row-end"
              disabled={busy !== null}
              onClick={() => {
                setCreatedUser(null);
                setCreateUserOpen(true);
              }}
            >
              <i className="fa-solid fa-user-plus" aria-hidden="true" /> New user
            </button>
          </div>

          {createdUser && (
            <div className="alert success">
              <strong>Created {createdUser.name}</strong>
              <div>
                Password: <span className="mono">{createdUser.password}</span>{' '}
                <button
                  className="btn btn-sm"
                  onClick={() => copy(createdUser.password, 'Password')}
                >
                  Copy
                </button>
              </div>
            </div>
          )}

          <div className="card">
            <div className="card-header">
              <span className="card-title">Users</span>
            </div>
            <div className="card-body">
              {users.length === 0 ? (
                <span className="faint">No users.</span>
              ) : (
                <div className="table-responsive">
                  <table className="data-table">
                    <thead>
                      <tr>
                        <th>User</th>
                        <th>Flags</th>
                        <th className="data-table-actions">Actions</th>
                      </tr>
                    </thead>
                    <tbody>
                      {users.map((user) => (
                        <tr key={user.name}>
                          <td data-label="User">
                            <span className="mono">{user.name}</span>
                          </td>
                          <td data-label="Flags">
                            {user.superuser && <span className="badge warning">superuser</span>}{' '}
                            {user.canLogin && <span className="badge">login</span>}
                          </td>
                          <td data-label="Actions" className="data-table-actions">
                            <button
                              className="btn btn-sm"
                              disabled={busy !== null || user.name === 'postgres'}
                              onClick={() => {
                                setPasswordUser(user);
                                setPasswordValue('');
                              }}
                            >
                              Password
                            </button>
                            <button
                              className="btn btn-sm btn-danger"
                              disabled={
                                busy !== null ||
                                user.name === shade.username ||
                                user.name === 'postgres'
                              }
                              onClick={() => setDeleteUser(user)}
                            >
                              Drop
                            </button>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </div>
          </div>
        </div>
      )}

      <Modal
        open={forkOpen}
        title={`Fork ${name}`}
        onClose={() => setForkOpen(false)}
        footer={
          <>
            <button className="btn" onClick={() => setForkOpen(false)}>
              Cancel
            </button>
            <button
              className="btn btn-primary"
              disabled={busy !== null || forkName === ''}
              onClick={fork}
            >
              {busy === 'fork' ? 'Forking...' : 'Fork'}
            </button>
          </>
        }
      >
        <div className="field">
          <label className="field-label" htmlFor="detail-fork-name">
            Fork name
          </label>
          <input
            className="input mono"
            id="detail-fork-name"
            autoFocus
            value={forkName}
            onChange={(event) => setForkName(event.target.value)}
          />
        </div>
        <div className="field">
          <label className="field-label">Source</label>
          <div className="mono">{forkSnapshot ?? 'current data'}</div>
          <span className="field-hint">
            {forkSnapshot
              ? 'The fork is cloned from this snapshot.'
              : 'The database is briefly stopped, snapshotted, then both instances start.'}
          </span>
        </div>
      </Modal>

      <Modal
        open={snapshotOpen}
        title={`Snapshot ${name}`}
        onClose={() => setSnapshotOpen(false)}
        footer={
          <>
            <button className="btn" onClick={() => setSnapshotOpen(false)}>
              Cancel
            </button>
            <button
              className="btn btn-primary"
              disabled={busy !== null}
              onClick={snapshot}
            >
              {busy === 'snapshot' ? 'Snapshotting...' : 'Create'}
            </button>
          </>
        }
      >
        <div className="field">
          <label className="field-label" htmlFor="snapshot-label">
            Label
          </label>
          <input
            className="input mono"
            id="snapshot-label"
            placeholder="before-migration"
            value={snapshotLabel}
            onChange={(event) => setSnapshotLabel(event.target.value)}
          />
          <span className="field-hint">Optional. A UTC timestamp is used when empty.</span>
        </div>
      </Modal>

      <Modal
        open={createUserOpen}
        title="New user"
        onClose={() => setCreateUserOpen(false)}
        footer={
          <>
            <button className="btn" onClick={() => setCreateUserOpen(false)}>
              Cancel
            </button>
            <button
              className="btn btn-primary"
              disabled={busy !== null || newUser === ''}
              onClick={createUser}
            >
              {busy === 'create-user' ? 'Creating...' : 'Create'}
            </button>
          </>
        }
      >
        <div className="field">
          <label className="field-label" htmlFor="user-name">
            Username
          </label>
          <input
            className="input mono"
            id="user-name"
            autoFocus
            value={newUser}
            onChange={(event) => setNewUser(event.target.value)}
          />
        </div>
        <div className="field">
          <label className="field-label" htmlFor="user-password">
            Password
          </label>
          <input
            className="input mono"
            id="user-password"
            value={newUserPassword}
            onChange={(event) => setNewUserPassword(event.target.value)}
            placeholder="leave empty to generate"
          />
        </div>
      </Modal>

      <Modal
        open={passwordUser !== null}
        title={`Password for ${passwordUser?.name ?? ''}`}
        onClose={() => setPasswordUser(null)}
        footer={
          <>
            <button className="btn" onClick={() => setPasswordUser(null)}>
              Cancel
            </button>
            <button
              className="btn btn-primary"
              disabled={busy !== null || passwordValue === ''}
              onClick={resetPassword}
            >
              {busy === 'password' ? 'Saving...' : 'Set password'}
            </button>
          </>
        }
      >
        <div className="field">
          <label className="field-label" htmlFor="reset-password">
            New password
          </label>
          <input
            className="input mono"
            id="reset-password"
            autoFocus
            value={passwordValue}
            onChange={(event) => setPasswordValue(event.target.value)}
          />
        </div>
      </Modal>

      <Confirm
        open={deleteShade}
        title={`Delete ${name}`}
        busy={busy === 'remove'}
        onConfirm={removeShade}
        onClose={() => setDeleteShade(false)}
      >
        This deletes the data directory, all snapshots and the connection route. Forks must be
        deleted first.
      </Confirm>

      <Confirm
        open={deleteSnapshot !== null}
        title={`Delete snapshot ${deleteSnapshot?.name ?? ''}`}
        busy={busy === 'remove-snapshot'}
        onConfirm={removeSnapshot}
        onClose={() => setDeleteSnapshot(null)}
      >
        Forks that were cloned from this snapshot keep their own data.
      </Confirm>

      <Confirm
        open={deleteUser !== null}
        title={`Drop user ${deleteUser?.name ?? ''}`}
        busy={busy === 'remove-user'}
        onConfirm={removeUser}
        onClose={() => setDeleteUser(null)}
      >
        The role is dropped from the database. Owned objects must be reassigned first.
      </Confirm>

      <Confirm
        open={promoteOpen}
        title={`Promote ${name} into ${shade.forkOf ?? ''}`}
        busy={busy === 'promote'}
        confirmLabel="Promote"
        onConfirm={promote}
        onClose={() => setPromoteOpen(false)}
      >
        The fork's data becomes the master database. The current master is archived and this fork
        container is removed. Connections to {shade.forkOf} continue to work.
      </Confirm>
    </div>
  );
}
