import { useState, type FormEvent } from 'react';
import { api, errorMessage } from '../api';
import type { UserInfo } from '../types';
import { commit, version } from '../version';

export function LoginPage({ onLogin }: { onLogin: (user: UserInfo) => void }) {
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      onLogin(await api.login(username, password));
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="login">
      <main className="login-main">
        <header className="login-header">
          <h1 className="login-title">Sign in to ShadeSQL</h1>
          <p className="login-desc">PostgreSQL databases with snapshots, forks and promotion.</p>
        </header>
        <form className="card login-box" onSubmit={submit}>
          {error !== null && <div className="alert danger">{error}</div>}
          <div className="field">
            <label className="field-label" htmlFor="username">
              Username
            </label>
            <input
              className="input"
              id="username"
              autoComplete="username"
              autoFocus
              value={username}
              onChange={(event) => setUsername(event.target.value)}
            />
          </div>
          <div className="field">
            <label className="field-label" htmlFor="password">
              Password
            </label>
            <input
              className="input"
              id="password"
              type="password"
              autoComplete="current-password"
              value={password}
              onChange={(event) => setPassword(event.target.value)}
            />
          </div>
          <div className="login-actions">
            <button className="btn btn-primary btn-block" disabled={busy}>
              {busy ? 'Signing in...' : 'Sign in'}
            </button>
          </div>
        </form>
      </main>
      <footer className="chrome-footer">
        <span>ShadeSQL</span>
        <span className="chrome-footer-end">
          {version} ({commit})
        </span>
      </footer>
    </div>
  );
}
