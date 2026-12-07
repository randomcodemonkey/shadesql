import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { api, errorMessage } from '../api';
import type { ShadeView } from '../types';
import { bytes, timestamp, toast } from '../format';
import { Modal } from '../components/Modal';
import { Confirm } from '../components/Confirm';

export function ShadesPage() {
  const [shades, setShades] = useState<ShadeView[]>([]);
  const [loading, setLoading] = useState(true);
  const [creating, setCreating] = useState(false);
  const [mode, setMode] = useState<'new' | 'import'>('new');
  const [formError, setFormError] = useState<string | null>(null);
  const [name, setName] = useState('');
  const [version, setVersion] = useState(17);
  const [host, setHost] = useState('localhost');
  const [port, setPort] = useState(5432);
  const [remoteDb, setRemoteDb] = useState('');
  const [remoteUser, setRemoteUser] = useState('');
  const [remotePassword, setRemotePassword] = useState('');
  const [busy, setBusy] = useState<string | null>(null);
  const [removing, setRemoving] = useState<ShadeView | null>(null);
  const [forking, setForking] = useState<ShadeView | null>(null);
  const [forkName, setForkName] = useState('');

  const load = useCallback(async () => {
    try {
      setShades(await api.shades());
    } catch (e) {
      toast(errorMessage(e), 'danger');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
    const timer = window.setInterval(() => void load(), 5000);
    return () => window.clearInterval(timer);
  }, [load]);

  const openCreate = () => {
    setMode('new');
    setFormError(null);
    setName('');
    setVersion(17);
    setHost('localhost');
    setPort(5432);
    setRemoteDb('');
    setRemoteUser('');
    setRemotePassword('');
    setCreating(true);
  };

  const create = async () => {
    setBusy('create');
    setFormError(null);
    try {
      const created = await api.createShade(name, version);
      toast(`Created ${created.name} (pg${created.version})`, 'success');
      setCreating(false);
      setName('');
      await load();
    } catch (e) {
      setFormError(errorMessage(e));
    } finally {
      setBusy(null);
    }
  };

  const importDatabase = async () => {
    setBusy('import');
    setFormError(null);
    try {
      const created = await api.importShade({
        name,
        host,
        port,
        database: remoteDb,
        username: remoteUser,
        password: remotePassword,
      });
      toast(`Imported ${created.name} (pg${created.version})`, 'success');
      setCreating(false);
      setName('');
      await load();
    } catch (e) {
      setFormError(errorMessage(e));
    } finally {
      setBusy(null);
    }
  };

  const act = async (shade: ShadeView, action: 'start' | 'stop' | 'restart') => {
    setBusy(`${action}-${shade.name}`);
    try {
      await api.shadeAction(shade.name, action);
      toast(`${shade.name}: ${action} done`, 'success');
      await load();
    } catch (e) {
      toast(errorMessage(e), 'danger');
    } finally {
      setBusy(null);
    }
  };

  const remove = async () => {
    if (removing === null) {
      return;
    }
    setBusy('remove');
    try {
      await api.removeShade(removing.name);
      toast(`Removed ${removing.name}`, 'success');
      setRemoving(null);
      await load();
    } catch (e) {
      toast(errorMessage(e), 'danger');
    } finally {
      setBusy(null);
    }
  };

  const fork = async () => {
    if (forking === null) {
      return;
    }
    setBusy('fork');
    try {
      const created = await api.fork(forking.name, forkName);
      toast(`Forked ${created.name} from ${forking.name}`, 'success');
      setForking(null);
      setForkName('');
      await load();
    } catch (e) {
      toast(errorMessage(e), 'danger');
    } finally {
      setBusy(null);
    }
  };

  return (
    <div className="stack-lg">
      <div className="row">
        <div className="row">
          <span className="badge">{shades.length} databases</span>
          <span className="badge">{shades.filter((shade) => shade.status === 'running').length} running</span>
          {shades[0] && <span className="badge info">{shades[0].backend} storage</span>}
        </div>
        <button className="btn btn-primary row-end" onClick={openCreate}>
          <i className="fa-solid fa-plus" aria-hidden="true" /> New database
        </button>
      </div>

      <div className="card">
        <div className="card-header">
          <span className="card-title">Databases</span>
          <span className="faint">connect with the database name in the URL</span>
        </div>
        <div className="card-body">
          {loading ? (
            <div className="loading-block">
              <span className="spinner" /> Loading...
            </div>
          ) : shades.length === 0 ? (
            <div className="empty">
              No databases yet. Create one to get a PostgreSQL 16, 17 or 18 instance with
              timescaledb and pg_partman.
            </div>
          ) : (
            <div className="table-responsive">
              <table className="data-table">
                <thead>
                  <tr>
                    <th>Database</th>
                    <th>Version</th>
                    <th>Status</th>
                    <th>Fork of</th>
                    <th>Size</th>
                    <th>Created</th>
                    <th className="data-table-actions">Actions</th>
                  </tr>
                </thead>
                <tbody>
                  {shades.map((shade) => (
                    <tr key={shade.name}>
                      <td data-label="Database">
                        <Link className="mono" to={`/shades/${encodeURIComponent(shade.name)}`}>
                          {shade.name}
                        </Link>
                      </td>
                      <td data-label="Version">
                        <span className="badge">pg{shade.version}</span>
                      </td>
                      <td data-label="Status">
                        <span className={`badge ${shade.status === 'running' ? 'success' : 'warning'}`}>
                          {shade.status}
                        </span>
                      </td>
                      <td data-label="Fork of">
                        {shade.forkOf ? (
                          <Link className="mono" to={`/shades/${encodeURIComponent(shade.forkOf)}`}>
                            {shade.forkOf}
                          </Link>
                        ) : (
                          <span className="faint">-</span>
                        )}
                      </td>
                      <td data-label="Size">{bytes(shade.bytes)}</td>
                      <td data-label="Created">{timestamp(shade.createdAt)}</td>
                      <td data-label="Actions" className="data-table-actions">
                        <button
                          className="btn btn-sm"
                          disabled={busy !== null}
                          onClick={() =>
                            act(shade, shade.status === 'running' ? 'stop' : 'start')
                          }
                        >
                          {shade.status === 'running' ? 'Stop' : 'Start'}
                        </button>
                        <button
                          className="btn btn-sm"
                          disabled={busy !== null}
                          onClick={() => {
                            setForking(shade);
                            setForkName(`${shade.name}_fork`);
                          }}
                        >
                          Fork
                        </button>
                        <button
                          className="btn btn-sm btn-danger"
                          disabled={busy !== null}
                          onClick={() => setRemoving(shade)}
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

      <Modal
        open={creating}
        title={mode === 'new' ? 'New database' : 'Import database'}
        onClose={() => setCreating(false)}
        footer={
          <>
            <button className="btn" onClick={() => setCreating(false)}>
              Cancel
            </button>
            <button
              className="btn btn-primary"
              disabled={
                busy !== null ||
                name === '' ||
                (mode === 'import' &&
                  (host.trim() === '' || remoteDb.trim() === '' || remoteUser.trim() === ''))
              }
              onClick={mode === 'new' ? create : importDatabase}
            >
              {busy === 'create'
                ? 'Creating...'
                : busy === 'import'
                  ? 'Importing... this can take a while'
                  : mode === 'new'
                    ? 'Create'
                    : 'Import'}
            </button>
          </>
        }
      >
        <div className="tabs">
          <button
            className={`tab ${mode === 'new' ? 'is-active' : ''}`}
            onClick={() => {
              setMode('new');
              setFormError(null);
            }}
          >
            New database
          </button>
          <button
            className={`tab ${mode === 'import' ? 'is-active' : ''}`}
            onClick={() => {
              setMode('import');
              setFormError(null);
            }}
          >
            Import existing
          </button>
        </div>

        {formError !== null && <div className="alert danger">{formError}</div>}

        <div className="field">
          <label className="field-label" htmlFor="new-name">
            {mode === 'new' ? 'Database name' : 'Local database name'}
          </label>
          <input
            className="input mono"
            id="new-name"
            autoFocus
            placeholder="orders"
            value={name}
            onChange={(event) => setName(event.target.value)}
          />
          <span className="field-hint">
            Lowercase letters, digits and underscore. This is the name in the connection URL.
          </span>
        </div>

        {mode === 'new' ? (
          <div className="field">
            <label className="field-label" htmlFor="new-version">
              PostgreSQL version
            </label>
            <select
              className="select"
              id="new-version"
              value={version}
              onChange={(event) => setVersion(Number(event.target.value))}
            >
              <option value={16}>16</option>
              <option value={17}>17</option>
              <option value={18}>18</option>
            </select>
            <span className="field-hint">
              timescaledb and pg_partman are installed on every version.
            </span>
          </div>
        ) : (
          <>
            <div className="row">
              <div className="field" style={{ flex: 1 }}>
                <label className="field-label" htmlFor="remote-host">
                  Remote host
                </label>
                <input
                  className="input mono"
                  id="remote-host"
                  placeholder="db.example.com"
                  value={host}
                  onChange={(event) => setHost(event.target.value)}
                />
              </div>
              <div className="field" style={{ width: '7rem' }}>
                <label className="field-label" htmlFor="remote-port">
                  Port
                </label>
                <input
                  className="input mono"
                  id="remote-port"
                  type="number"
                  min={1}
                  max={65535}
                  value={port}
                  onChange={(event) => setPort(Number(event.target.value))}
                />
              </div>
            </div>
            <div className="field">
              <label className="field-label" htmlFor="remote-db">
                Remote database
              </label>
              <input
                className="input mono"
                id="remote-db"
                placeholder="production"
                value={remoteDb}
                onChange={(event) => setRemoteDb(event.target.value)}
              />
            </div>
            <div className="field">
              <label className="field-label" htmlFor="remote-user">
                Username
              </label>
              <input
                className="input mono"
                id="remote-user"
                autoComplete="off"
                value={remoteUser}
                onChange={(event) => setRemoteUser(event.target.value)}
              />
            </div>
            <div className="field">
              <label className="field-label" htmlFor="remote-password">
                Password
              </label>
              <input
                className="input mono"
                id="remote-password"
                type="password"
                autoComplete="new-password"
                value={remotePassword}
                onChange={(event) => setRemotePassword(event.target.value)}
              />
            </div>
            <p className="faint">
              The remote PostgreSQL major version is detected automatically (16, 17 or 18).
              Schema and data are copied with pg_dump; owners and grants are not copied, the
              local owner role owns the imported objects.
            </p>
          </>
        )}
      </Modal>

      <Modal
        open={forking !== null}
        title={`Fork ${forking?.name ?? ''}`}
        onClose={() => setForking(null)}
        footer={
          <>
            <button className="btn" onClick={() => setForking(null)}>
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
          <label className="field-label" htmlFor="fork-name">
            Fork name
          </label>
          <input
            className="input mono"
            id="fork-name"
            autoFocus
            value={forkName}
            onChange={(event) => setForkName(event.target.value)}
          />
          <span className="field-hint">
            The fork gets its own postgres instance and shares every block with the source.
          </span>
        </div>
      </Modal>

      <Confirm
        open={removing !== null}
        title={`Delete ${removing?.name ?? ''}`}
        busy={busy === 'remove'}
        onConfirm={remove}
        onClose={() => setRemoving(null)}
      >
        This deletes the database and its data. Snapshots and forks of it must be deleted first.
      </Confirm>
    </div>
  );
}
