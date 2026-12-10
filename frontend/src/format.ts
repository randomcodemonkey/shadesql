export function bytes(value: number): string {
  if (!value || value <= 0) {
    return '0 B';
  }
  const units = ['B', 'KiB', 'MiB', 'GiB', 'TiB'];
  let index = 0;
  let size = value;
  while (size >= 1024 && index < units.length - 1) {
    size /= 1024;
    index += 1;
  }
  return `${size.toFixed(size >= 10 || index === 0 ? 0 : 1)} ${units[index]}`;
}

export function millis(value: number): string {
  if (!value || value <= 0) {
    return '0 ms';
  }
  if (value < 1000) {
    return `${value.toFixed(value >= 10 ? 0 : 1)} ms`;
  }
  return `${(value / 1000).toFixed(value >= 10000 ? 0 : 1)} s`;
}

export function number(value: number): string {
  return value.toLocaleString();
}

export function timestamp(value: string | null | undefined): string {
  if (!value) {
    return '-';
  }
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString();
}

export function timestampMs(value: number | null | undefined): string {
  if (!value) {
    return '-';
  }
  return new Date(value).toLocaleString();
}

export function duration(seconds: number): string {
  const safe = Math.max(0, Math.floor(seconds));
  const minutes = Math.floor(safe / 60);
  return `${minutes}:${String(safe % 60).padStart(2, '0')}`;
}

export function toast(
  message: string,
  variant?: 'success' | 'danger' | 'warning' | 'info',
  title?: string,
): void {
  window.aurora?.toast(message, { variant, title });
}

export async function copyText(value: string): Promise<void> {
  if (navigator.clipboard && window.isSecureContext) {
    try {
      await navigator.clipboard.writeText(value);
      return;
    } catch {
      // fall back to execCommand when the clipboard permission is denied
    }
  }
  const area = document.createElement('textarea');
  area.value = value;
  area.setAttribute('readonly', '');
  area.style.position = 'fixed';
  area.style.opacity = '0';
  document.body.appendChild(area);
  area.focus();
  area.select();
  area.setSelectionRange(0, value.length);
  try {
    if (!document.execCommand('copy')) {
      throw new Error('Copy failed');
    }
  } finally {
    area.remove();
  }
}
