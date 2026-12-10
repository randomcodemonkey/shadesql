import { useEffect, useState } from 'react';
import { NavLink, Navigate, Outlet, Route, Routes, useLocation } from 'react-router-dom';
import { api } from './api';
import { commit, version } from './version';
import type { UserInfo } from './types';
import { LoginPage } from './pages/Login';
import { ShadesPage } from './pages/Shades';
import { ShadeDetailPage } from './pages/ShadeDetail';
import { AnalyticsPage } from './pages/Analytics';
import { McpPage } from './pages/Mcp';

const THEMES: { value: string; label: string }[] = [
  { value: 'system', label: 'System' },
  { value: 'dawn', label: 'Dawn' },
  { value: 'day', label: 'Day' },
  { value: 'dusk', label: 'Dusk' },
  { value: 'night', label: 'Night' },
];

function ThemeItems() {
  const [theme, setTheme] = useState(
    () => localStorage.getItem('aurora-theme') ?? 'system',
  );
  const apply = (value: string) => {
    setTheme(value);
    localStorage.setItem('aurora-theme', value);
    const root = document.documentElement;
    if (value === 'system') {
      delete root.dataset.theme;
    } else {
      root.dataset.theme = value;
    }
  };

  return (
    <>
      <span className="dropdown-label">Theme</span>
      {THEMES.map((entry) => (
        <button
          key={entry.value}
          className={`dropdown-item ${entry.value === theme ? 'is-active' : ''}`}
          onClick={(event) => {
            apply(entry.value);
            event.currentTarget.closest('.dropdown')?.classList.remove('is-open');
          }}
        >
          {entry.label}
        </button>
      ))}
    </>
  );
}

function pageMeta(pathname: string): { title: string; desc: string } {
  if (pathname.startsWith('/shades/')) {
    return {
      title: decodeURIComponent(pathname.split('/')[2] ?? ''),
      desc: 'Tables, logs, snapshots, users and forks',
    };
  }
  switch (pathname) {
    case '/analytics':
      return { title: 'Analytics', desc: 'Query and table statistics for a time window' };
    case '/mcp-keys':
      return { title: 'MCP', desc: 'Model Context Protocol endpoint and API keys' };
    default:
      return { title: 'Databases', desc: 'PostgreSQL databases backed by copy-on-write snapshots' };
  }
}

function Chrome({ user }: { user: UserInfo }) {
  const location = useLocation();
  const { title, desc } = pageMeta(location.pathname);

  return (
    <div className="chrome chrome--mobile-header">
      <div className="chrome-top">
        <header className="chrome-header">
          <button
            className="chrome-menu-btn"
            data-chrome-toggle
            aria-label="Open menu"
            aria-expanded="false"
          >
            &#9776;
          </button>
          <a className="chrome-brand" href="/shades">
            <img className="chrome-logo" src="/logo.svg" alt="" />
            <span className="chrome-brand-text">ShadeSQL</span>
          </a>
          <span className="chrome-bar-title">{title}</span>
          <div className="chrome-actions">
            <div className="dropdown">
              <button
                className="chrome-action dropdown-toggle"
                data-dropdown-toggle
                aria-expanded="false"
                aria-haspopup="true"
              >
                {user.name ?? 'account'} <span aria-hidden="true">&#9662;</span>
              </button>
              <div className="dropdown-menu">
                <span className="dropdown-label">Signed in as {user.name}</span>
                <button className="dropdown-item" onClick={() => api.logout()}>
                  Sign out
                </button>
                <div className="dropdown-sep"></div>
                <ThemeItems />
              </div>
            </div>
          </div>
        </header>

        <div className="chrome-nav-region">
          <button className="chrome-drawer-close" data-chrome-close aria-label="Close menu">
            &times;
          </button>
          <div className="chrome-context">
            <div className="chrome-context-main">
              <h1 className="chrome-context-title">{title}</h1>
              <p className="chrome-context-desc">{desc}</p>
            </div>
          </div>
          <nav className="chrome-nav" aria-label="Primary">
            <NavLink
              className={({ isActive }) => `chrome-tab${isActive ? ' is-active' : ''}`}
              to="/shades"
            >
              Databases
            </NavLink>
            <NavLink
              className={({ isActive }) => `chrome-tab${isActive ? ' is-active' : ''}`}
              to="/analytics"
            >
              Analytics
            </NavLink>
            <NavLink
              className={({ isActive }) => `chrome-tab${isActive ? ' is-active' : ''}`}
              to="/mcp-keys"
            >
              MCP
            </NavLink>
          </nav>
        </div>
      </div>

      <main className="chrome-main">
        <div className="chrome-content">
          <Outlet />
        </div>
      </main>

      <footer className="chrome-footer">
        <span>ShadeSQL</span>
        <span className="chrome-footer-end">
          {version} ({commit})
        </span>
      </footer>

      <div className="chrome-scrim" data-chrome-close />
    </div>
  );
}

export function App() {
  const [user, setUser] = useState<UserInfo | null>(null);
  const [checking, setChecking] = useState(true);

  useEffect(() => {
    api
      .me()
      .then(setUser)
      .catch(() => setUser(null))
      .finally(() => setChecking(false));
    const unauthorized = () => setUser(null);
    window.addEventListener('shadesql:unauthorized', unauthorized);
    return () => window.removeEventListener('shadesql:unauthorized', unauthorized);
  }, []);

  if (checking) {
    return (
      <div className="loading-block">
        <span className="spinner spinner--lg" /> Loading...
      </div>
    );
  }

  if (user?.authenticated !== true) {
    return <LoginPage onLogin={setUser} />;
  }

  return (
    <Routes>
      <Route element={<Chrome user={user} />}>
        <Route index element={<Navigate to="/shades" replace />} />
        <Route path="shades" element={<ShadesPage />} />
        <Route path="shades/:name" element={<ShadeDetailPage />} />
        <Route path="shades/:name/:tab" element={<ShadeDetailPage />} />
        <Route path="analytics" element={<AnalyticsPage />} />
        <Route path="mcp-keys" element={<McpPage />} />
        <Route path="*" element={<Navigate to="/shades" replace />} />
      </Route>
    </Routes>
  );
}
