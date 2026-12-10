import { useCallback, useEffect, useState } from 'react';
import { api, errorMessage } from '../api';
import { copyText, timestamp, toast } from '../format';
import type { CreatedMcpKey, McpKey, McpStatus } from '../types';
import { Modal } from '../components/Modal';
import { Confirm } from '../components/Confirm';

export function McpPage() {
  const [status, setStatus] = useState<McpStatus | null>(null);
  const [creating, setCreating] = useState(false);
  const [name, setName] = useState('agent');
  const [created, setCreated] = useState<CreatedMcpKey | null>(null);
  const [revoking, setRevoking] = useState<McpKey | null>(null);
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    try {
      setStatus(await api.mcp());
    } catch (e) {
      toast(errorMessage(e), 'danger');
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const endpoint = status === null ? '/mcp' : new URL(status.endpoint, window.location.origin).toString();

  const copy = async (value: string, label: string) => {
    try {
      await copyText(value);
      toast(`${label} copied`, 'success');
    } catch (e) {
      toast(errorMessage(e), 'danger');
    }
  };

  const create = async () => {
    setBusy(true);
    try {
      const key = await api.createMcpKey(name);
      setCreating(false);
      setCreated(key);
      await load();
    } catch (e) {
      toast(errorMessage(e), 'danger');
    } finally {
      setBusy(false);
    }
  };

  const revoke = async () => {
    if (revoking === null) {
      return;
    }
    setBusy(true);
    try {
      await api.revokeMcpKey(revoking.id);
      toast(`Revoked ${revoking.name}`, 'success');
      setRevoking(null);
      await load();
    } catch (e) {
      toast(errorMessage(e), 'danger');
    } finally {
      setBusy(false);
    }
  };

  const command = `pi mcp add shadesql --url ${endpoint} --bearer-token-env-var SHADESQL_MCP_TOKEN`;

  return (
    <div className="stack-lg">
      <div className="row">
        <div className="row">
          <span className={`badge ${status?.enabled ? 'success' : ''}`}>
            {status?.enabled ? 'enabled' : 'disabled'}
          </span>
          <span className="badge">
            {status?.keys.length ?? 0} {status?.keys.length === 1 ? 'key' : 'keys'}
          </span>
          <span className="badge info">{endpoint}</span>
        </div>
        <button className="btn btn-primary row-end" onClick={() => setCreating(true)}>
          <i className="fa-solid fa-plus" aria-hidden="true" /> New API key
        </button>
      </div>

      <div className="card">
        <div className="card-header">
          <span className="card-title">API keys</span>
        </div>
        <div className="card-body">
          {status === null ? (
            <span className="faint">Loading...</span>
          ) : status.keys.length === 0 ? (
            <div className="empty">
              MCP is disabled. Create an API key to start the MCP endpoint.
            </div>
          ) : (
            <div className="table-responsive">
              <table className="data-table">
                <thead>
                  <tr>
                    <th>Name</th>
                    <th>Prefix</th>
                    <th>Created</th>
                    <th className="data-table-actions">Actions</th>
                  </tr>
                </thead>
                <tbody>
                  {status.keys.map((key) => (
                    <tr key={key.id}>
                      <td data-label="Name">{key.name}</td>
                      <td data-label="Prefix">
                        <span className="mono">{key.prefix}...</span>
                      </td>
                      <td data-label="Created">{timestamp(key.createdAt)}</td>
                      <td className="data-table-actions">
                        <button
                          className="btn btn-sm btn-danger"
                          onClick={() => setRevoking(key)}
                        >
                          Revoke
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

      <div className="card">
        <div className="card-header">
          <span className="card-title">Usage</span>
          <div className="card-actions">
            <button
              className="btn btn-sm"
              disabled={!status?.enabled}
              onClick={() => copy(command, 'Command')}
            >
              Copy
            </button>
          </div>
        </div>
        <div className="card-body stack">
          <p className="faint">
            MCP is available only while at least one API key exists. Revoking the last key
            disables the endpoint. Tokens are shown once and only their hashes are stored.
          </p>
          <p>
            Set <span className="mono">SHADESQL_MCP_TOKEN</span> to a key token, then add the
            server:
          </p>
          <pre className="pre">{command}</pre>
          <p className="faint">
            For mcp.json, use <span className="mono">{endpoint}</span> with an{' '}
            <span className="mono">Authorization: Bearer ...</span> header. Use{' '}
            <span className="mono">"exposure": "deferred"</span> or{' '}
            <span className="mono">"codemode"</span> to keep the tools searchable.
          </p>
          <p className="faint">
            Temporary database URLs are created on demand, expire after their TTL and are
            revoked when the database restarts.
          </p>
        </div>
      </div>

      <Modal
        open={creating}
        title="New MCP API key"
        onClose={() => setCreating(false)}
        footer={
          <>
            <button className="btn" onClick={() => setCreating(false)}>
              Cancel
            </button>
            <button className="btn btn-primary" disabled={busy || !name.trim()} onClick={create}>
              {busy ? 'Creating...' : 'Create key'}
            </button>
          </>
        }
      >
        <div className="field">
          <label className="field-label" htmlFor="mcp-key-name">
            Name
          </label>
          <input
            className="input"
            id="mcp-key-name"
            value={name}
            onChange={(event) => setName(event.target.value)}
            autoFocus
          />
          <span className="field-hint">
            The token is shown once after creation. Store it in your MCP client configuration.
          </span>
        </div>
      </Modal>

      <Modal
        open={created !== null}
        title="MCP API key created"
        onClose={() => setCreated(null)}
        footer={
          <button className="btn btn-primary" onClick={() => setCreated(null)}>
            Done
          </button>
        }
      >
        <div className="stack">
          <p className="faint">
            Copy this token now. It cannot be shown again; revoke the key and create a new one if
            it is lost.
          </p>
          <input className="input mono" readOnly value={created?.token ?? ''} />
          <button
            className="btn btn-primary"
            onClick={() => created && copy(created.token, 'Token')}
          >
            Copy token
          </button>
        </div>
      </Modal>

      <Confirm
        open={revoking !== null}
        title="Revoke MCP key"
        confirmLabel="Revoke"
        busy={busy}
        onConfirm={revoke}
        onClose={() => setRevoking(null)}
      >
        Revoke <strong>{revoking?.name}</strong>? Clients using this token lose access immediately.
        Revoking the last key disables MCP.
      </Confirm>
    </div>
  );
}
