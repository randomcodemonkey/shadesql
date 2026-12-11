import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { api, errorMessage } from '../api';
import type { AnalyticsReport, AnalyticsStatus, DatabaseReport } from '../types';
import { duration, millis, number, timestamp, toast } from '../format';
import { Modal } from '../components/Modal';
import { Confirm } from '../components/Confirm';

function warningLabels(database: DatabaseReport): string[] {
  const labels: string[] = [];
  if (database.missingIndexes.length > 0) {
    labels.push('missing indexes');
  }
  if ((database.unindexedQueries ?? []).length > 0) {
    labels.push('queries without index use');
  }
  if (database.unusedIndexes.length > 0) {
    labels.push('unused indexes');
  }
  return labels;
}

export function AnalyticsPage() {
  const [status, setStatus] = useState<AnalyticsStatus | null>(null);
  const [minutes, setMinutes] = useState(5);
  const [selected, setSelected] = useState<string | null>(null);
  const [report, setReport] = useState<AnalyticsReport | null>(null);
  const [starting, setStarting] = useState(false);
  const [deleting, setDeleting] = useState<AnalyticsReport | null>(null);
  const [expandedDatabases, setExpandedDatabases] = useState<Set<string>>(new Set());
  const [busy, setBusy] = useState(false);

  const loadStatus = useCallback(async () => {
    try {
      const loaded = await api.analytics();
      setStatus(loaded);
      setSelected((current) => current ?? loaded.reports[0]?.id ?? null);
    } catch (e) {
      toast(errorMessage(e), 'danger');
    }
  }, []);

  useEffect(() => {
    void loadStatus();
    const timer = window.setInterval(() => void loadStatus(), 3000);
    return () => window.clearInterval(timer);
  }, [loadStatus]);

  useEffect(() => {
    setExpandedDatabases(new Set());
    if (selected === null) {
      setReport(null);
      return;
    }
    api
      .report(selected)
      .then(setReport)
      .catch((e) => toast(errorMessage(e), 'danger'));
  }, [selected]);

  const toggleDatabase = (name: string) => {
    setExpandedDatabases((current) => {
      const next = new Set(current);
      if (next.has(name)) {
        next.delete(name);
      } else {
        next.add(name);
      }
      return next;
    });
  };

  const openDatabase = (name: string) => {
    setExpandedDatabases((current) => {
      if (current.has(name)) {
        return current;
      }
      const next = new Set(current);
      next.add(name);
      return next;
    });
  };

  const start = async () => {
    setBusy(true);
    try {
      setStatus(await api.startAnalytics(minutes));
      setStarting(false);
      toast(`Analytics started for ${minutes} minutes`, 'success');
    } catch (e) {
      toast(errorMessage(e), 'danger');
    } finally {
      setBusy(false);
    }
  };

  const stop = async () => {
    setBusy(true);
    try {
      const next = await api.stopAnalytics();
      setStatus(next);
      if (next.reports[0]) {
        setSelected(next.reports[0].id);
      }
      toast('Analytics stopped and report written', 'success');
    } catch (e) {
      toast(errorMessage(e), 'danger');
    } finally {
      setBusy(false);
    }
  };

  const removeReport = async () => {
    if (deleting === null) {
      return;
    }
    setBusy(true);
    try {
      await api.deleteReport(deleting.id);
      const next = await api.analytics();
      setStatus(next);
      setSelected(next.reports[0]?.id ?? null);
      setDeleting(null);
      toast('Report deleted', 'success');
    } catch (e) {
      toast(errorMessage(e), 'danger');
    } finally {
      setBusy(false);
    }
  };

  const warningDatabases =
    report?.databases.filter((database) => warningLabels(database).length > 0) ?? [];

  return (
    <div className="stack-lg">
      <div className="row">
        <div className="row">
          {status?.running ? (
            <>
              <span className="badge success pulse">running</span>
              <span className="badge">{duration(status.remainingSeconds)} remaining</span>
              <span className="badge">{status.databases} databases</span>
            </>
          ) : (
            <span className="badge">{status?.reports.length ?? 0} reports</span>
          )}
        </div>
        {status?.running ? (
          <button className="btn btn-warning row-end" disabled={busy} onClick={stop}>
            <i className="fa-solid fa-stop" aria-hidden="true" />{' '}
            {busy ? 'Stopping...' : 'Stop and write report'}
          </button>
        ) : (
          <button
            className="btn btn-primary row-end"
            disabled={busy || status === null}
            onClick={() => setStarting(true)}
          >
            <i className="fa-solid fa-chart-line" aria-hidden="true" /> Start analytics
          </button>
        )}
      </div>

      <div className="page-split">
        <div className="page-split-side stack-lg">
          <div className="card">
            <div className="card-header">
              <span className="card-title">Previous reports</span>
              <span className="badge">{status?.reports.length ?? 0}</span>
            </div>
            <div className="card-body">
              {status === null ? (
                <span className="faint">Loading...</span>
              ) : status.reports.length === 0 ? (
                <span className="faint">No reports yet.</span>
              ) : (
                <div className="list">
                  {status.reports.map((entry) => {
                    const started = new Date(entry.startedAt);
                    return (
                      <button
                        key={entry.id}
                        className={`list-item ${selected === entry.id ? 'is-active' : ''}`}
                        onClick={() => setSelected(entry.id)}
                      >
                        <span className="list-item-title" title={timestamp(entry.startedAt)}>
                          {started.toLocaleDateString()}
                        </span>
                        <span className="list-item-meta">
                          {started.toLocaleTimeString([], {
                            hour: '2-digit',
                            minute: '2-digit',
                          })}{' '}
                          - {entry.minutes} min, {entry.databases} databases,{' '}
                          {millis(entry.totalMs)} query time
                        </span>
                      </button>
                    );
                  })}
                </div>
              )}
            </div>
          </div>
        </div>

        <div className="page-split-main stack-lg">
          {report === null ? (
            <div className="empty">
              Start analytics to capture query counts, mean, max and total time, plus sequential
              scan candidates for missing indexes.
            </div>
          ) : (
            <>
              <div className="card">
                <div className="card-header">
                  <span className="card-title">Summary</span>
                  <div className="card-actions">
                    <button
                      className="btn btn-sm btn-danger"
                      onClick={() => setDeleting(report)}
                    >
                      Delete report
                    </button>
                  </div>
                </div>
                <div className="card-body stack">
                  <div className="row">
                    <span className="badge">{report.databases.length} databases</span>
                    <span className="badge">
                      {number(
                        report.databases.reduce((total, database) => total + database.calls, 0),
                      )}{' '}
                      statements
                    </span>
                    <span className="badge">
                      {millis(
                        report.databases.reduce((total, database) => total + database.totalMs, 0),
                      )}{' '}
                      total
                    </span>
                    <span className="badge">{report.minutes} min window</span>
                  </div>
                  <span className="faint">
                    {timestamp(report.startedAt)} - {timestamp(report.endedAt)}
                  </span>

                  {warningDatabases.length === 0 ? (
                    <span className="faint">No warning candidates in this report.</span>
                  ) : (
                    <div className="stack">
                      <span className="card-title">Warnings</span>
                      <div className="list">
                        {warningDatabases.map((database) => (
                          <a
                            className="list-item"
                            href={`#report-${report.id}-${database.shade}`}
                            key={database.shade}
                            onClick={() => openDatabase(database.shade)}
                          >
                            <span className="list-item-main">
                              <span className="list-item-title">{database.shade}</span>
                              <span className="list-item-meta">
                                {warningLabels(database).join(', ')}
                              </span>
                            </span>
                            <i className="fa-solid fa-arrow-down" aria-hidden="true" />
                          </a>
                        ))}
                      </div>
                    </div>
                  )}
                </div>
              </div>

              {report.databases.length === 0 ? (
                <span className="faint">No database results in this report.</span>
              ) : (
                report.databases.map((database) => {
                  const open = expandedDatabases.has(database.shade);
                  return (
                    <div
                      className={`card ${open ? '' : 'collapsed'}`}
                      id={`report-${report.id}-${database.shade}`}
                      key={database.shade}
                      style={{ scrollMarginTop: '1rem' }}
                    >
                      <div
                        className="card-header"
                        onClick={() => toggleDatabase(database.shade)}
                      >
                        <span className="card-title">
                          <Link
                            className="mono"
                            to={`/shades/${encodeURIComponent(database.shade)}`}
                            onClick={(event) => event.stopPropagation()}
                          >
                            {database.shade}
                          </Link>
                          <span className="badge">pg{database.version}</span>
                        </span>
                        <div className="card-actions">
                          <span className="badge">{number(database.calls)} statements</span>
                          <button
                            type="button"
                            className="card-caret"
                            aria-expanded={open}
                            aria-label={open ? 'Collapse' : 'Expand'}
                            onClick={(event) => {
                              event.stopPropagation();
                              toggleDatabase(database.shade);
                            }}
                          >
                            <i className="fa-solid fa-chevron-down" aria-hidden="true" />
                          </button>
                        </div>
                      </div>
                      <div className="card-body stack">
                        <div className="row">
                          <span className="badge">{millis(database.totalMs)} total</span>
                          <span className="badge">{millis(database.meanMs)} mean</span>
                          <span className="badge">{database.queries.length} distinct queries</span>
                        </div>

                        {database.missingIndexes.length > 0 && (
                          <div className="alert warning">
                            <strong>Missing index candidates</strong>
                            <ul>
                              {database.missingIndexes.map((entry) => (
                                <li key={entry}>{entry}</li>
                              ))}
                            </ul>
                          </div>
                        )}

                        {database.queries.length === 0 ? (
                          <span className="faint">
                            No statements executed in this window.
                          </span>
                        ) : (
                          <div className="table-responsive">
                            <table className="data-table">
                              <thead>
                                <tr>
                                  <th>Query</th>
                                  <th>Calls</th>
                                  <th>Total</th>
                                  <th>Mean</th>
                                  <th>Max</th>
                                </tr>
                              </thead>
                              <tbody>
                                {database.queries.slice(0, 25).map((query, queryIndex) => (
                                  <tr key={`${database.shade}-${queryIndex}`}>
                                    <td data-label="Query">
                                      <span className="mono" title={query.query}>
                                        {query.query}
                                      </span>
                                    </td>
                                    <td data-label="Calls">{number(query.calls)}</td>
                                    <td data-label="Total">{millis(query.totalMs)}</td>
                                    <td data-label="Mean">{millis(query.meanMs)}</td>
                                    <td data-label="Max">{millis(query.maxMs)}</td>
                                  </tr>
                                ))}
                              </tbody>
                            </table>
                          </div>
                        )}

                        {(database.unindexedQueries?.length ?? 0) > 0 && (
                          <>
                            <h3>Queries without index use</h3>
                            <p className="faint">
                              From EXPLAIN (GENERIC_PLAN): the query scans a table sequentially
                              and no index scan touches that table.
                            </p>
                            <div className="table-responsive">
                              <table className="data-table">
                                <thead>
                                  <tr>
                                    <th>Query</th>
                                    <th>Table</th>
                                    <th>Calls</th>
                                    <th>Total</th>
                                    <th>Mean</th>
                                  </tr>
                                </thead>
                                <tbody>
                                  {database.unindexedQueries
                                    .slice(0, 20)
                                    .map((entry, queryIndex) => (
                                      <tr key={`${database.shade}-unindexed-${queryIndex}`}>
                                        <td data-label="Query">
                                          <span className="mono" title={entry.query}>
                                            {entry.query}
                                          </span>
                                        </td>
                                        <td data-label="Table">
                                          <span className="mono">{entry.table}</span>
                                        </td>
                                        <td data-label="Calls">{number(entry.calls)}</td>
                                        <td data-label="Total">{millis(entry.totalMs)}</td>
                                        <td data-label="Mean">{millis(entry.meanMs)}</td>
                                      </tr>
                                    ))}
                                </tbody>
                              </table>
                            </div>
                          </>
                        )}

                        {database.tables.length > 0 && (
                          <>
                            <h3>Sequential scans</h3>
                            <div className="table-responsive">
                              <table className="data-table">
                                <thead>
                                  <tr>
                                    <th>Table</th>
                                    <th>Rows (est.)</th>
                                    <th>Seq scans</th>
                                    <th>Index scans</th>
                                  </tr>
                                </thead>
                                <tbody>
                                  {database.tables.slice(0, 20).map((table) => (
                                    <tr key={table.table}>
                                      <td data-label="Table">
                                        <span className="mono">{table.table}</span>
                                      </td>
                                      <td data-label="Rows (est.)">{number(table.rows)}</td>
                                      <td data-label="Seq scans">{number(table.seqScans)}</td>
                                      <td data-label="Index scans">
                                        {number(table.idxScans)}
                                      </td>
                                    </tr>
                                  ))}
                                </tbody>
                              </table>
                            </div>
                          </>
                        )}

                        {database.unusedIndexes.length > 0 && (
                          <div className="alert info">
                            <strong>Indexes without reads in this window</strong>
                            <ul>
                              {database.unusedIndexes.slice(0, 20).map((entry) => (
                                <li key={entry} className="mono">
                                  {entry}
                                </li>
                              ))}
                            </ul>
                          </div>
                        )}
                      </div>
                    </div>
                  );
                })
              )}
            </>
          )}
        </div>
      </div>

      <Modal
        open={starting}
        title="Start analytics"
        onClose={() => setStarting(false)}
        footer={
          <>
            <button className="btn" onClick={() => setStarting(false)}>
              Cancel
            </button>
            <button
              className="btn btn-primary"
              disabled={busy || minutes < 1 || minutes > 120}
              onClick={start}
            >
              {busy ? 'Starting...' : 'Start'}
            </button>
          </>
        }
      >
        <div className="field">
          <label className="field-label" htmlFor="analytics-minutes">
            Duration (minutes)
          </label>
          <input
            className="input"
            id="analytics-minutes"
            type="number"
            min={1}
            max={120}
            value={minutes}
            onChange={(event) => setMinutes(Number(event.target.value))}
          />
          <span className="field-hint">
            Reads pg_stat_statements and table/index counters before and after the window.
            Default is 5 minutes.
          </span>
        </div>
      </Modal>

      <Confirm
        open={deleting !== null}
        title="Delete report"
        busy={busy}
        confirmLabel="Delete"
        onConfirm={removeReport}
        onClose={() => setDeleting(null)}
      >
        Delete the report from {deleting === null ? '' : timestamp(deleting.startedAt)}? This
        cannot be undone.
      </Confirm>
    </div>
  );
}
