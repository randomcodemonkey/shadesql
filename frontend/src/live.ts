import { useEffect, useState } from 'react';

export type StreamStatus = 'idle' | 'streaming' | 'closed' | 'error';

/** Follows one SSE log stream, aborting the request when the url changes or the hook unmounts. */
export function useLogStream(url: string | null): { lines: string[]; status: StreamStatus } {
  const [lines, setLines] = useState<string[]>([]);
  const [status, setStatus] = useState<StreamStatus>('idle');

  useEffect(() => {
    setLines([]);
    if (url === null) {
      setStatus('idle');
      return;
    }
    const controller = new AbortController();
    let stopped = false;

    const read = async () => {
      setStatus('streaming');
      try {
        const response = await fetch(url, {
          credentials: 'same-origin',
          headers: { Accept: 'text/event-stream' },
          signal: controller.signal,
        });
        if (!response.ok || response.body === null) {
          throw new Error(`log stream unavailable (${response.status})`);
        }
        const reader = response.body.getReader();
        const decoder = new TextDecoder();
        let buffer = '';
        while (!stopped) {
          const { value, done } = await reader.read();
          if (done) {
            break;
          }
          buffer += decoder.decode(value, { stream: true }).replace(/\r\n/g, '\n');
          let split = buffer.indexOf('\n\n');
          while (split >= 0) {
            const frame = buffer.slice(0, split);
            buffer = buffer.slice(split + 2);
            for (const line of frame.split('\n')) {
              if (line.startsWith('data:')) {
                const text = line.slice(5).replace(/^ /, '');
                setLines((previous) => {
                  const next = [...previous, text];
                  return next.length > 2000 ? next.slice(next.length - 2000) : next;
                });
              }
            }
            split = buffer.indexOf('\n\n');
          }
        }
        if (!stopped) {
          setStatus('closed');
        }
      } catch {
        if (!stopped) {
          setStatus('error');
        }
      }
    };
    void read();

    return () => {
      stopped = true;
      controller.abort();
    };
  }, [url]);

  return { lines, status };
}
