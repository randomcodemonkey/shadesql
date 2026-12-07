import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { api, errorMessage } from '../api';
import type { AnalyticsReport, AnalyticsStatus } from '../types';
import { duration, millis, number, timestamp, toast } from '../format';

export function AnalyticsPage() {
  const [status, setStatus] = useState<AnalyticsStatus | null>(null);
  const [minutes, setMinutes] = useState(5);
  const [selected, setSelected] = useState<string | null>(null);
  const [report, setReport] = useState<AnalyticsReport | null>(null);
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
    if (selected === null) {
      setReport(null);
      return;
    }
    api
      .report(selected)
      .then(setReport)
      .catch((e) => toast(errorMessage(e), 'danger'));
  }, [selected]);

  const start = async () => {
    setBusy(true);
    try {
      setStatus(await api.startAnalytics(minutes));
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

  return (
    <div className="stack-lg">
      <div className="page-split">
        <div className="page-split-side stack-lg">
          <div className="card">
            <div className="card-header">
              <span className="card-title">Analytics mode</span>
              <span className={`badge ${status?.running ? 'success pulse' : ''}`}>
                {status?.running ? 'running' : 'idle'}
              </span>
            </div>
            <div className="card-body stack">
              {status?.running ? (
                <>
                  <p>
                    Collecting since {timestamp(status.startedAt)} across{' '}
                    <strong>{status.databases}</strong> databases.
                  </p>
                  <div>
                    <span className="stat-value">{duration(status.remainingSeconds)}</span>
                    <span className="stat-label">remaining</span>
                  </div>
                  <button className="btn btn-warning" disabled={busy} onClick={stop}>
                    Stop and write report
                  </button>
                </>
              ) : (
                <>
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
                      Reads pg_stat_statements and table/index counters before and after the
                      window. Default is 5 minutes.
                    </span>
                  </div>
                  <button className="btn btn-primary" disabled={busy} onClick={start}>
                    <i className="fa-solid fa-chart-line" aria-hidden="true" /> Start analytics
                  </button>
                </>
              )}
            </div>
          </div>

          <div className="card">
            <div className="card-header">
              <span className="card-title">Reports</span>
              <span className="badge">{status?.reports.length ?? 0}</span>
            </div>
            <div className="card-body">
              {status === null || status.reports.length === 0 ? (
                <span className="faint">No reports yet.</span>
              ) : (
                <div className="list">
                  {status.reports.map((entry) => (
                    <button
                      key={entry.id}
                      className={`list-item ${selected === entry.id ? 'is-active' : ''}`}
                      onClick={() => setSelected(entry.id)}
                    >
                      <span className="list-item-title">{timestamp(entry.startedAt)}</span>
                      <span className="list-item-meta">
                        {entry.minutes} min, {entry.databases} databases,{' '}
                        {millis(entry.totalMs)} query time
                      </span>
                    </button>
                  ))}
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
                  <span className="card-title">
                    Report {timestamp(report.startedAt)} - {timestamp(report.endedAt)}
                  </span>
                  <span className="badge">{report.minutes} min window</span>
                </div>
                <div className="card-body">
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
                  </div>
                </div>
              </div>

              {report.databases.map((database) => (
                <div className="card" key={database.shade}>
                  <div className="card-header">
                    <span className="card-title">
                      <Link className="mono" to={`/shades/${encodeURIComponent(database.shade)}`}>
                        {database.shade}
                      </Link>
                    </span>
                    <span className="badge">pg{database.version}</span>
                  </div>
                  <div className="card-body stack">
                    <div className="row">
                      <span className="badge">{number(database.calls)} statements</span>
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
                      <span className="faint">No statements executed in this window.</span>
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
                            {database.queries.slice(0, 25).map((query, index) => (
                              <tr key={`${database.shade}-${index}`}>
                                <td data-label="Query">
                                  <span className="mono truncate" title={query.query}>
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
                          From EXPLAIN (GENERIC_PLAN): the query scans a table sequentially and no
                          index scan touches that table.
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
                              {database.unindexedQueries.slice(0, 20).map((entry, index) => (
                                <tr key={`${database.shade}-unindexed-${index}`}>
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
                                  <td data-label="Index scans">{number(table.idxScans)}</td>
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
              ))}
            </>
          )}
        </div>
      </div>
    </div>
  );
}
